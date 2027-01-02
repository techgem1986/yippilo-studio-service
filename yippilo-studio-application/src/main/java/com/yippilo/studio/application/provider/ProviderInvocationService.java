package com.yippilo.studio.application.provider;

import com.yippilo.studio.application.provider.ai.CredentialContext;
import com.yippilo.studio.application.provider.ai.ImageAnalysisProvider;
import com.yippilo.studio.application.provider.ai.ImageGenerationProvider;
import com.yippilo.studio.application.provider.ai.MusicGenerationProvider;
import com.yippilo.studio.application.provider.ai.ProviderAdapter;
import com.yippilo.studio.application.provider.ai.ProviderAdapterRegistry;
import com.yippilo.studio.application.provider.ai.ProviderCallException;
import com.yippilo.studio.application.provider.ai.ProviderFailureType;
import com.yippilo.studio.application.provider.ai.SpeechGenerationProvider;
import com.yippilo.studio.application.provider.ai.SpeechRecognitionProvider;
import com.yippilo.studio.application.provider.ai.TextGenerationProvider;
import com.yippilo.studio.application.provider.ai.TokenUsage;
import com.yippilo.studio.application.provider.ai.VideoGenerationProvider;
import com.yippilo.studio.application.provider.port.CredentialRepository;
import com.yippilo.studio.application.provider.port.EndpointGuard;
import com.yippilo.studio.application.provider.port.ManagedBillingGateway;
import com.yippilo.studio.application.provider.port.SecretCipher;
import com.yippilo.studio.application.provider.port.SecretCipherUnavailableException;
import com.yippilo.studio.application.shared.ApplicationException;
import com.yippilo.studio.application.shared.ErrorCategory;
import com.yippilo.studio.application.shared.port.IdGenerator;
import com.yippilo.studio.domain.content.SpeechVoiceCatalog;
import com.yippilo.studio.domain.provider.BillingMode;
import com.yippilo.studio.domain.provider.Capability;
import com.yippilo.studio.domain.provider.CostCalculator;
import com.yippilo.studio.domain.provider.CostType;
import com.yippilo.studio.domain.provider.Provider;
import com.yippilo.studio.domain.provider.ProviderCredential;
import com.yippilo.studio.domain.provider.ProviderModel;
import com.yippilo.studio.domain.provider.ReservationState;
import com.yippilo.studio.domain.provider.TaskMapping;
import com.yippilo.studio.domain.provider.TaskType;
import com.yippilo.studio.domain.provider.UsageSource;
import com.yippilo.studio.domain.provider.ValidationStatus;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Executes text generation through the configured task route with bounded retries, explicit
 * fallback, pre-call spend admission and usage reconciliation (FR-AI-007..012, FR-BILL-004..008).
 * The same {@link ProviderAdmissionService} gate is reused by Phase 4/5 content and media use cases
 * so no paid call can bypass ceilings or budgets.
 */
public final class ProviderInvocationService {

  /** Ceiling for one retry wait, even when a provider asks for a longer {@code Retry-After}. */
  private static final Duration MAX_RETRY_BACKOFF = Duration.ofSeconds(30);

  /** Command for a text generation call routed through the task mappings. */
  public record TextGenerationCommand(
      UUID userId,
      UUID actorUserId,
      TaskType task,
      String systemPrompt,
      String prompt,
      Integer maxOutputTokens,
      String idempotencyKey,
      UUID seriesId,
      String requestId) {}

  /** Result plus routing/cost metadata for callers and audit trails. */
  public record TextInvocationOutcome(
      TextGenerationProvider.TextGenerationResult result,
      UUID providerId,
      UUID modelId,
      boolean fallbackUsed,
      CostType costType,
      BigDecimal cost,
      String currency,
      UUID reservationId) {}

  /**
   * Result plus cost metadata for a media capability call (image/video/speech/music/transcribe).
   */
  public record MediaInvocationOutcome<T>(
      T result,
      UUID providerId,
      UUID modelId,
      boolean fallbackUsed,
      CostType costType,
      BigDecimal cost,
      String currency,
      UUID reservationId) {}

  /** Command for image generation (FR-MEDIA-002). */
  public record GenerateImageCommand(
      UUID userId,
      UUID actorUserId,
      String prompt,
      Integer width,
      Integer height,
      String idempotencyKey,
      UUID seriesId,
      String requestId) {}

  /** Command for AI video clip generation (FR-MEDIA-003). */
  public record GenerateVideoClipCommand(
      UUID userId,
      UUID actorUserId,
      String prompt,
      Integer durationSeconds,
      String aspectRatio,
      String idempotencyKey,
      UUID seriesId,
      String requestId) {}

  /** Command for narration speech generation (FR-MEDIA-005). */
  public record GenerateSpeechCommand(
      UUID userId,
      UUID actorUserId,
      String text,
      String voice,
      /** Studio language label or code (for example {@code Spanish} / {@code es}). */
      String language,
      String idempotencyKey,
      UUID seriesId,
      String requestId) {}

  /** Command for background music generation (FR-MEDIA-006). */
  public record GenerateMusicCommand(
      UUID userId,
      UUID actorUserId,
      String prompt,
      Integer durationSeconds,
      String idempotencyKey,
      UUID seriesId,
      String requestId) {}

  /** Command for image analysis / OCR of a generated picture (P2.3, REQ-VQ-03). */
  public record AnalyseImageCommand(
      UUID userId,
      UUID actorUserId,
      byte[] imageBytes,
      String mimeType,
      String languageHint,
      String idempotencyKey,
      UUID seriesId,
      String requestId) {}

  /** Command for audio transcription (FR-MEDIA-007). */
  public record TranscribeCommand(
      UUID userId,
      UUID actorUserId,
      byte[] audioBytes,
      String mimeType,
      String language,
      String idempotencyKey,
      UUID seriesId,
      String requestId) {}

  /** Cost/usage plan computed per resolved model (pricing comes from the model snapshot). */
  private record MediaPlan(
      long inputTokensEstimate,
      int maxOutputTokens,
      BigDecimal estimatedCost,
      boolean costKnown,
      String currency,
      BigDecimal quantity,
      String unit) {}

  @FunctionalInterface
  private interface MediaCall<T> {
    T call(ProviderAdapter adapter, ProviderModel model, CredentialContext context);
  }

  private record CallContext(
      Provider provider,
      ProviderModel model,
      ProviderCredential credential,
      TaskMapping mapping,
      TextGenerationCommand command,
      int maxOutputTokens,
      String idempotencyKey) {}

  private final ModelRoutingService routingService;
  private final CredentialRepository credentialRepository;
  private final SecretCipher secretCipher;
  private final EndpointGuard endpointGuard;
  private final ProviderAdapterRegistry adapterRegistry;
  private final ProviderAdmissionService admissionService;
  private final ManagedBillingGateway managedBillingGateway;
  private final ProviderLimits limits;
  private final IdGenerator idGenerator;

  public ProviderInvocationService(
      ModelRoutingService routingService,
      CredentialRepository credentialRepository,
      SecretCipher secretCipher,
      EndpointGuard endpointGuard,
      ProviderAdapterRegistry adapterRegistry,
      ProviderAdmissionService admissionService,
      ManagedBillingGateway managedBillingGateway,
      ProviderLimits limits,
      IdGenerator idGenerator,
      Clock clock) {
    this.routingService = routingService;
    this.credentialRepository = credentialRepository;
    this.secretCipher = secretCipher;
    this.endpointGuard = endpointGuard;
    this.adapterRegistry = adapterRegistry;
    this.admissionService = admissionService;
    this.managedBillingGateway = managedBillingGateway;
    this.limits = limits;
    this.idGenerator = idGenerator;
  }

  public TextInvocationOutcome generateText(TextGenerationCommand command) {
    if (command.task() == null || command.task().requiredCapability() != Capability.TEXT) {
      throw ApplicationException.validation(
          "TASK_NOT_TEXT", "generateText only accepts text-capable tasks.");
    }
    if (command.prompt() == null || command.prompt().isBlank()) {
      throw ApplicationException.validation("INVALID_PROMPT", "Prompt must not be blank.");
    }
    ModelRoutingService.ResolvedRoute route =
        routingService.resolve(command.userId(), command.task());
    try {
      return invokeTarget(route.mapping(), route.primary(), command, false);
    } catch (ApplicationException primaryFailure) {
      if (route.fallback() == null || !ProviderErrors.isFallbackEligible(primaryFailure)) {
        throw primaryFailure;
      }
      try {
        return invokeTarget(route.mapping(), route.fallback(), command, true);
      } catch (ApplicationException fallbackFailure) {
        fallbackFailure.addSuppressed(primaryFailure);
        throw fallbackFailure;
      }
    }
  }

  public MediaInvocationOutcome<ImageGenerationProvider.ImageGenerationResult> generateImage(
      GenerateImageCommand command) {
    String prompt = requirePrompt(command.prompt(), 4000);
    int width = command.width() == null ? 1024 : command.width();
    int height = command.height() == null ? 1024 : command.height();
    if (width < 64 || width > 4096 || height < 64 || height > 4096) {
      throw ApplicationException.validation(
          "INVALID_IMAGE_SIZE", "width and height must be between 64 and 4096.");
    }
    return invokeWithFallback(
        command.userId(),
        TaskType.IMAGE_GENERATION,
        Capability.IMAGE,
        command.seriesId(),
        command.requestId(),
        command.idempotencyKey(),
        model ->
            mediaPlan(
                CostCalculator.estimateImage(model.pricing(), 1), model, BigDecimal.ONE, "image"),
        (adapter, model, context) ->
            imageProvider(adapter)
                .generate(
                    new ImageGenerationProvider.ImageGenerationRequest(
                        context,
                        model.externalModelId(),
                        prompt,
                        width,
                        height,
                        command.requestId())));
  }

  /**
   * Reads the text in a generated picture (P2.3, REQ-VQ-03). Routed through {@code VISUAL_CHECK} so
   * it takes its own budget reservation and usage row, and a model that does not advertise {@code
   * VISION} can never be selected for it.
   */
  public MediaInvocationOutcome<ImageAnalysisProvider.ImageAnalysisResult> analyseImage(
      AnalyseImageCommand command) {
    if (command.imageBytes() == null || command.imageBytes().length == 0) {
      throw ApplicationException.validation(
          "INVALID_IMAGE", "imageBytes is required to analyse a picture.");
    }
    String mimeType =
        command.mimeType() == null || command.mimeType().isBlank()
            ? "image/png"
            : command.mimeType().trim();
    return invokeWithFallback(
        command.userId(),
        TaskType.VISUAL_CHECK,
        Capability.VISION,
        command.seriesId(),
        command.requestId(),
        command.idempotencyKey(),
        model ->
            mediaPlan(
                CostCalculator.estimateImage(model.pricing(), 1), model, BigDecimal.ONE, "image"),
        (adapter, model, context) ->
            analysisProvider(adapter)
                .analyse(
                    new ImageAnalysisProvider.ImageAnalysisRequest(
                        context,
                        model.externalModelId(),
                        command.imageBytes(),
                        mimeType,
                        command.languageHint(),
                        command.requestId())));
  }

  private static ImageAnalysisProvider analysisProvider(ProviderAdapter adapter) {
    if (adapter instanceof ImageAnalysisProvider analysis) {
      return analysis;
    }
    throw new ProviderCallException(
        ProviderFailureType.CAPABILITY_NOT_SUPPORTED,
        "Provider adapter does not support image analysis.");
  }

  public MediaInvocationOutcome<VideoGenerationProvider.VideoGenerationResult> generateVideoClip(
      GenerateVideoClipCommand command) {
    String prompt = requirePrompt(command.prompt(), 4000);
    int duration = command.durationSeconds() == null ? 5 : command.durationSeconds();
    if (duration < 1 || duration > 300) {
      throw ApplicationException.validation(
          "INVALID_VIDEO_DURATION", "durationSeconds must be between 1 and 300.");
    }
    return invokeWithFallback(
        command.userId(),
        TaskType.VIDEO_GENERATION,
        Capability.VIDEO,
        command.seriesId(),
        command.requestId(),
        command.idempotencyKey(),
        model ->
            mediaPlan(
                CostCalculator.estimateVideo(model.pricing(), duration),
                model,
                BigDecimal.valueOf(duration),
                "second"),
        (adapter, model, context) ->
            videoProvider(adapter)
                .generate(
                    new VideoGenerationProvider.VideoGenerationRequest(
                        context,
                        model.externalModelId(),
                        prompt,
                        duration,
                        command.aspectRatio(),
                        command.requestId())));
  }

  public MediaInvocationOutcome<SpeechGenerationProvider.SpeechGenerationResult> generateSpeech(
      GenerateSpeechCommand command) {
    String text = requirePrompt(command.text(), 5000);
    String voice = command.voice() == null ? null : command.voice().trim();
    String language = command.language() == null ? null : command.language().trim();
    return invokeWithFallback(
        command.userId(),
        TaskType.VOICE_GENERATION,
        Capability.SPEECH,
        command.seriesId(),
        command.requestId(),
        command.idempotencyKey(),
        model ->
            mediaPlan(
                CostCalculator.estimateSpeech(model.pricing(), text.length()),
                model,
                BigDecimal.valueOf(text.length()),
                "character"),
        (adapter, model, context) -> {
          // Studio voice presets are provider-agnostic; each provider's catalogue row decides the
          // concrete voice id (or model, for providers that encode the voice in the model).
          SpeechVoiceCatalog.Selection selection =
              SpeechVoiceCatalog.resolve(adapter.providerCode(), voice, language);
          String providerVoice = selection.voice() != null ? selection.voice() : voice;
          String modelId =
              selection.modelOverride() != null
                  ? selection.modelOverride()
                  : model.externalModelId();
          return speechProvider(adapter)
              .generate(
                  new SpeechGenerationProvider.SpeechGenerationRequest(
                      context,
                      modelId,
                      text,
                      providerVoice,
                      SpeechVoiceCatalog.languageCode(language).orElse(null),
                      command.requestId()));
        });
  }

  public MediaInvocationOutcome<MusicGenerationProvider.MusicGenerationResult> generateMusic(
      GenerateMusicCommand command) {
    String prompt = requirePrompt(command.prompt(), 4000);
    int duration = command.durationSeconds() == null ? 30 : command.durationSeconds();
    if (duration < 1 || duration > 300) {
      throw ApplicationException.validation(
          "INVALID_MUSIC_DURATION", "durationSeconds must be between 1 and 300.");
    }
    return invokeWithFallback(
        command.userId(),
        TaskType.MUSIC_GENERATION,
        Capability.MUSIC,
        command.seriesId(),
        command.requestId(),
        command.idempotencyKey(),
        model ->
            mediaPlan(
                CostCalculator.estimateMinutes(
                    model.pricing(),
                    BigDecimal.valueOf(duration)
                        .divide(BigDecimal.valueOf(60), 4, RoundingMode.HALF_UP)),
                model,
                BigDecimal.valueOf(duration),
                "second"),
        (adapter, model, context) ->
            musicProvider(adapter)
                .generate(
                    new MusicGenerationProvider.MusicGenerationRequest(
                        context, model.externalModelId(), prompt, duration, command.requestId())));
  }

  public MediaInvocationOutcome<SpeechRecognitionProvider.TranscriptionResult> transcribe(
      TranscribeCommand command) {
    if (command.audioBytes() == null || command.audioBytes().length == 0) {
      throw ApplicationException.validation(
          "EMPTY_AUDIO", "Audio content is required for transcription.");
    }
    BigDecimal minutes = estimateAudioMinutes(command.audioBytes().length);
    String mimeType =
        command.mimeType() == null || command.mimeType().isBlank()
            ? "audio/wav"
            : command.mimeType().trim();
    String language = command.language() == null ? null : command.language().trim();
    return invokeWithFallback(
        command.userId(),
        TaskType.SPEECH_TO_TEXT,
        Capability.TRANSCRIBE,
        command.seriesId(),
        command.requestId(),
        command.idempotencyKey(),
        model ->
            mediaPlan(
                CostCalculator.estimateMinutes(model.pricing(), minutes),
                model,
                minutes.setScale(4, RoundingMode.HALF_UP),
                "minute"),
        (adapter, model, context) ->
            transcribeProvider(adapter)
                .transcribe(
                    new SpeechRecognitionProvider.TranscriptionRequest(
                        context,
                        model.externalModelId(),
                        command.audioBytes(),
                        mimeType,
                        language,
                        command.requestId())));
  }

  private <T> MediaInvocationOutcome<T> invokeWithFallback(
      UUID userId,
      TaskType task,
      Capability capability,
      UUID seriesId,
      String requestId,
      String idempotencyKey,
      Function<ProviderModel, MediaPlan> planFactory,
      MediaCall<T> call) {
    ModelRoutingService.ResolvedRoute route = routingService.resolve(userId, task);
    try {
      return invokeMediaTarget(
          route.mapping(),
          route.primary(),
          false,
          userId,
          task,
          capability,
          seriesId,
          requestId,
          idempotencyKey,
          planFactory,
          call);
    } catch (ApplicationException primaryFailure) {
      if (route.fallback() == null || !ProviderErrors.isFallbackEligible(primaryFailure)) {
        throw primaryFailure;
      }
      try {
        return invokeMediaTarget(
            route.mapping(),
            route.fallback(),
            true,
            userId,
            task,
            capability,
            seriesId,
            requestId,
            idempotencyKey,
            planFactory,
            call);
      } catch (ApplicationException fallbackFailure) {
        fallbackFailure.addSuppressed(primaryFailure);
        throw fallbackFailure;
      }
    }
  }

  private <T> MediaInvocationOutcome<T> invokeMediaTarget(
      TaskMapping mapping,
      ModelRoutingService.RouteTarget target,
      boolean fallbackUsed,
      UUID userId,
      TaskType task,
      Capability capability,
      UUID seriesId,
      String requestId,
      String idempotencyKeyBase,
      Function<ProviderModel, MediaPlan> planFactory,
      MediaCall<T> call) {
    Provider provider = target.provider();
    ProviderModel model = target.model();
    if (!provider.enabled()) {
      throw ApplicationException.conflict(
          "PROVIDER_DISABLED", "Provider " + provider.providerName() + " is disabled.");
    }
    if (!model.enabled()) {
      throw ApplicationException.conflict(
          "MODEL_DISABLED", "Model " + model.externalModelId() + " is disabled.");
    }
    if (!model.supports(capability)) {
      throw ApplicationException.validation(
          "MODEL_CAPABILITY_MISMATCH",
          "Model " + model.externalModelId() + " does not support " + capability + ".");
    }
    ProviderAdapter adapter =
        adapterRegistry
            .find(provider.providerCode())
            .orElseThrow(() ->
                ApplicationException.providerUnavailable(
                    "PROVIDER_ADAPTER_NOT_FOUND",
                    "No adapter is registered for provider code " + provider.providerCode() + "."));
    ProviderCredential credential = pickCredential(userId, provider.id());
    if (credential.validationStatus() == ValidationStatus.INVALID) {
      throw ApplicationException.conflict(
          "CREDENTIAL_INVALID",
          "The credential for "
              + provider.providerName()
              + " was rejected by the provider; validate or replace it.");
    }
    if (credential.billingMode() == BillingMode.MANAGED) {
      throw ApplicationException.serviceUnavailable(
          "MANAGED_MEDIA_UNSUPPORTED",
          "Managed billing for media generation is not available; use a BYOK credential instead.");
    }
    MediaPlan plan = planFactory.apply(model);
    String baseKey =
        idempotencyKeyBase == null || idempotencyKeyBase.isBlank()
            ? "media-" + idGenerator.nextId()
            : idempotencyKeyBase.trim();
    String idempotencyKey = fallbackUsed ? baseKey + ":fallback" : baseKey;
    if (idempotencyKey.length() > 200) {
      throw ApplicationException.validation(
          "INVALID_IDEMPOTENCY_KEY", "Idempotency key must be at most 200 characters.");
    }
    ProviderAdmissionService.AdmissionResult admission =
        admissionService.admit(
            new ProviderAdmissionService.AdmissionRequest(
                userId,
                credential.id(),
                provider.id(),
                model.id(),
                seriesId,
                task,
                credential.billingMode(),
                plan.currency(),
                plan.inputTokensEstimate(),
                plan.maxOutputTokens(),
                plan.estimatedCost(),
                plan.costKnown(),
                idempotencyKey));
    if (admission.state() == ReservationState.DEBITED) {
      throw ApplicationException.conflict(
          "IDEMPOTENCY_KEY_ALREADY_COMPLETED",
          "This idempotency key already completed. Reuse the stored result instead of calling the provider again.");
    }
    T result;
    AtomicInteger attempts = new AtomicInteger();
    try {
      String apiKey = decrypt(provider, credential);
      endpointGuard.validateForCall(toUri(provider.baseUrl()));
      CredentialContext credentialContext =
          new CredentialContext(toUri(provider.baseUrl()), apiKey, mapping.timeoutSeconds());
      result =
          callWithRetries(
              mapping.maxRetries(),
              () -> {
                attempts.incrementAndGet();
                return call.call(adapter, model, credentialContext);
              });
    } catch (ProviderCallException exception) {
      recordFailure(admission.reservationId(), exception.failureType(), attempts.get());
      throw ProviderErrors.toApplicationException(exception);
    } catch (ApplicationException exception) {
      admissionService.release(admission.reservationId(), exception.code(), attempts.get());
      throw exception;
    } catch (RuntimeException exception) {
      admissionService.markUncertain(admission.reservationId());
      throw exception;
    }
    admissionService.settle(
        new ProviderAdmissionService.SettlementCommand(
            admission.reservationId(),
            null,
            null,
            plan.quantity(),
            plan.unit(),
            plan.estimatedCost(),
            null,
            CostType.ESTIMATED,
            // Images and characters are counted exactly; durations are only what was asked for.
            "image".equals(plan.unit()) || "character".equals(plan.unit())
                ? UsageSource.MEASURED
                : UsageSource.ESTIMATED,
            plan.costKnown(),
            attempts.get()));
    return new MediaInvocationOutcome<>(
        result,
        provider.id(),
        model.id(),
        fallbackUsed,
        CostType.ESTIMATED,
        plan.estimatedCost(),
        plan.currency(),
        admission.reservationId());
  }

  private TextInvocationOutcome invokeTarget(
      TaskMapping mapping,
      ModelRoutingService.RouteTarget target,
      TextGenerationCommand command,
      boolean fallbackUsed) {
    Provider provider = target.provider();
    ProviderModel model = target.model();
    if (!provider.enabled()) {
      throw ApplicationException.conflict(
          "PROVIDER_DISABLED", "Provider " + provider.providerName() + " is disabled.");
    }
    if (!model.enabled()) {
      throw ApplicationException.conflict(
          "MODEL_DISABLED", "Model " + model.externalModelId() + " is disabled.");
    }
    if (!model.supports(command.task().requiredCapability())) {
      throw ApplicationException.validation(
          "MODEL_CAPABILITY_MISMATCH",
          "Model " + model.externalModelId() + " does not support the task capability.");
    }
    ProviderAdapter adapter =
        adapterRegistry
            .find(provider.providerCode())
            .orElseThrow(() ->
                ApplicationException.providerUnavailable(
                    "PROVIDER_ADAPTER_NOT_FOUND",
                    "No adapter is registered for provider code " + provider.providerCode() + "."));
    if (!(adapter instanceof TextGenerationProvider textProvider)) {
      throw ApplicationException.validation(
          "CAPABILITY_NOT_SUPPORTED",
          "Provider " + provider.providerName() + " does not implement text generation.");
    }
    ProviderCredential credential = pickCredential(command.userId(), provider.id());
    if (credential.validationStatus() == ValidationStatus.INVALID) {
      throw ApplicationException.conflict(
          "CREDENTIAL_INVALID",
          "The credential for "
              + provider.providerName()
              + " was rejected by the provider; validate or replace it.");
    }
    int maxOutputTokens =
        command.maxOutputTokens() == null
            ? (int) Math.min(limits.maxOutputTokens(), 1024L)
            : command.maxOutputTokens();
    if (maxOutputTokens < 1 || maxOutputTokens > limits.maxOutputTokens()) {
      throw ApplicationException.validation(
          "OUTPUT_TOKEN_CEILING_EXCEEDED",
          "Requested output tokens must be between 1 and " + limits.maxOutputTokens() + ".");
    }
    long inputEstimate = estimateInputTokens(command);
    Optional<BigDecimal> priced =
        CostCalculator.estimateText(model.pricing(), inputEstimate, maxOutputTokens);
    boolean costKnown = priced.isPresent();
    BigDecimal estimated = normalize(priced.orElse(BigDecimal.ZERO));
    String currency = CostCalculator.currencyOf(model.pricing());
    String baseKey =
        command.idempotencyKey() == null || command.idempotencyKey().isBlank()
            ? "gen-" + idGenerator.nextId()
            : command.idempotencyKey().trim();
    String idempotencyKey = fallbackUsed ? baseKey + ":fallback" : baseKey;
    if (idempotencyKey.length() > 200) {
      throw ApplicationException.validation(
          "INVALID_IDEMPOTENCY_KEY", "Idempotency key must be at most 200 characters.");
    }

    ProviderAdmissionService.AdmissionResult admission =
        admissionService.admit(
            new ProviderAdmissionService.AdmissionRequest(
                command.userId(),
                credential.id(),
                provider.id(),
                model.id(),
                command.seriesId(),
                command.task(),
                credential.billingMode(),
                currency,
                inputEstimate,
                maxOutputTokens,
                estimated,
                costKnown,
                idempotencyKey));
    if (admission.state() == ReservationState.DEBITED) {
      throw ApplicationException.conflict(
          "IDEMPOTENCY_KEY_ALREADY_COMPLETED",
          "This idempotency key already completed. Reuse the stored result instead of calling the provider again.");
    }
    return executeAdmitted(
        admission.reservationId(),
        textProvider,
        provider,
        model,
        credential,
        mapping,
        command,
        maxOutputTokens,
        idempotencyKey,
        inputEstimate,
        estimated,
        currency,
        fallbackUsed);
  }

  private TextInvocationOutcome executeAdmitted(
      UUID reservationId,
      TextGenerationProvider textProvider,
      Provider provider,
      ProviderModel model,
      ProviderCredential credential,
      TaskMapping mapping,
      TextGenerationCommand command,
      int maxOutputTokens,
      String idempotencyKey,
      long inputEstimate,
      BigDecimal estimated,
      String currency,
      boolean fallbackUsed) {
    CallContext context =
        new CallContext(
            provider, model, credential, mapping, command, maxOutputTokens, idempotencyKey);
    TextGenerationProvider.TextGenerationResult result;
    AtomicInteger attempts = new AtomicInteger();
    try {
      result = callWithRetries(textProvider, context, attempts);
    } catch (ProviderCallException exception) {
      recordFailure(reservationId, exception.failureType(), attempts.get());
      throw ProviderErrors.toApplicationException(exception);
    } catch (ManagedBillingGateway.ManagedGatewayException exception) {
      recordFailure(reservationId, exception.failureType(), attempts.get());
      throw ProviderErrors.toApplicationException(
          new ProviderCallException(
              exception.failureType(), exception.retryable(), exception.getMessage()));
    } catch (ApplicationException exception) {
      admissionService.release(reservationId, exception.code(), attempts.get());
      throw exception;
    } catch (RuntimeException exception) {
      admissionService.markUncertain(reservationId);
      throw exception;
    }

    TokenUsage usage = result.usage();
    int inputTokens =
        usage != null && usage.inputTokens() != null
            ? usage.inputTokens()
            : (int) Math.min(Integer.MAX_VALUE, inputEstimate);
    int outputTokens =
        usage != null && usage.outputTokens() != null
            ? usage.outputTokens()
            : estimateOutputTokens(result.text());
    UsageSource usageSource =
        usage != null
                && usage.source() == UsageSource.PROVIDER_REPORTED
                && usage.inputTokens() != null
                && usage.outputTokens() != null
            ? UsageSource.PROVIDER_REPORTED
            : UsageSource.ESTIMATED;
    BigDecimal estimatedFinal =
        CostCalculator.estimateText(model.pricing(), inputTokens, outputTokens)
            .map(ProviderInvocationService::normalize)
            .orElse(estimated);
    CostType costType;
    BigDecimal actualCost = null;
    BigDecimal settledCost;
    if (result.reportedCostUsd() != null) {
      costType = CostType.ACTUAL;
      actualCost = normalize(result.reportedCostUsd());
      settledCost = actualCost;
    } else {
      costType = CostType.ESTIMATED;
      settledCost = estimatedFinal;
    }
    admissionService.settle(
        new ProviderAdmissionService.SettlementCommand(
            reservationId,
            inputTokens,
            outputTokens,
            null,
            null,
            estimatedFinal,
            actualCost,
            costType,
            usageSource,
            CostCalculator.estimateText(model.pricing(), inputTokens, outputTokens).isPresent(),
            attempts.get()));
    return new TextInvocationOutcome(
        result,
        provider.id(),
        model.id(),
        fallbackUsed,
        costType,
        settledCost,
        currency,
        reservationId);
  }

  private void recordFailure(
      UUID reservationId, ProviderFailureType failureType, int attempts) {
    if (ProviderErrors.outcomeUncertain(failureType)) {
      admissionService.markUncertain(reservationId);
    } else {
      admissionService.release(reservationId, failureType.name(), attempts);
    }
  }

  private TextGenerationProvider.TextGenerationResult callWithRetries(
      TextGenerationProvider textProvider, CallContext context, AtomicInteger attempts) {
    if (context.credential().billingMode() == BillingMode.MANAGED) {
      return callManaged(context, attempts);
    }
    String apiKey = decrypt(context.provider(), context.credential());
    endpointGuard.validateForCall(toUri(context.provider().baseUrl()));
    CredentialContext credentialContext =
        new CredentialContext(
            toUri(context.provider().baseUrl()), apiKey, context.mapping().timeoutSeconds());
    TextGenerationProvider.TextGenerationRequest request =
        new TextGenerationProvider.TextGenerationRequest(
            credentialContext,
            context.model().externalModelId(),
            context.command().systemPrompt(),
            context.command().prompt(),
            context.maxOutputTokens(),
            context.command().requestId());
    int attempt = 0;
    while (true) {
      try {
        attempts.incrementAndGet();
        return textProvider.generate(request);
      } catch (ProviderCallException exception) {
        if (ProviderErrors.safeToRetry(exception) && attempt < context.mapping().maxRetries()) {
          attempt++;
          backoff(attempt, exception.retryAfter());
          continue;
        }
        throw exception;
      }
    }
  }

  private TextGenerationProvider.TextGenerationResult callManaged(
      CallContext context, AtomicInteger attempts) {
    ManagedBillingGateway.ManagedGatewayRequest request =
        new ManagedBillingGateway.ManagedGatewayRequest(
            context.command().userId(),
            context.provider().providerCode(),
            context.model().externalModelId(),
            Capability.TEXT.name(),
            context.command().task().name(),
            context.command().systemPrompt(),
            context.command().prompt(),
            context.maxOutputTokens(),
            context.mapping().timeoutSeconds(),
            context.idempotencyKey(),
            context.command().requestId());
    int attempt = 0;
    while (true) {
      try {
        attempts.incrementAndGet();
        ManagedBillingGateway.ManagedGatewayResult response = managedBillingGateway.invoke(request);
        boolean reported = response.inputTokens() != null && response.outputTokens() != null;
        TokenUsage usage =
            new TokenUsage(
                response.inputTokens(),
                response.outputTokens(),
                reported ? UsageSource.PROVIDER_REPORTED : UsageSource.ESTIMATED);
        return new TextGenerationProvider.TextGenerationResult(
            response.outputText(),
            usage,
            response.reportedCostUsd(),
            response.providerRequestId(),
            response.latencyMs());
      } catch (ManagedBillingGateway.ManagedGatewayException exception) {
        if (exception.retryable()
            && exception.failureType() == ProviderFailureType.RATE_LIMITED
            && attempt < context.mapping().maxRetries()) {
          attempt++;
          backoff();
          continue;
        }
        throw exception;
      }
    }
  }

  private static String requirePrompt(String value, int maxLength) {
    if (value == null || value.isBlank()) {
      throw ApplicationException.validation("INVALID_PROMPT", "A prompt or text is required.");
    }
    String trimmed = value.trim();
    if (trimmed.length() > maxLength) {
      throw ApplicationException.validation(
          "INVALID_PROMPT", "Prompt must be at most " + maxLength + " characters.");
    }
    return trimmed;
  }

  private static MediaPlan mediaPlan(
      Optional<BigDecimal> priced, ProviderModel model, BigDecimal quantity, String unit) {
    return new MediaPlan(
        0,
        1,
        normalize(priced.orElse(BigDecimal.ZERO)),
        priced.isPresent(),
        CostCalculator.currencyOf(model.pricing()),
        quantity,
        unit);
  }

  /** Rough audio duration estimate (assuming ~128 kbps) for transcription cost admission. */
  private static BigDecimal estimateAudioMinutes(int audioBytes) {
    double seconds = Math.max(0, audioBytes) * 8.0 / 128_000.0;
    double minutes = Math.max(0.01, seconds / 60.0);
    return BigDecimal.valueOf(minutes);
  }

  private static ImageGenerationProvider imageProvider(ProviderAdapter adapter) {
    if (adapter instanceof ImageGenerationProvider provider) {
      return provider;
    }
    throw capabilityNotSupported(adapter, "image generation");
  }

  private static VideoGenerationProvider videoProvider(ProviderAdapter adapter) {
    if (adapter instanceof VideoGenerationProvider provider) {
      return provider;
    }
    throw capabilityNotSupported(adapter, "video clip generation");
  }

  private static SpeechGenerationProvider speechProvider(ProviderAdapter adapter) {
    if (adapter instanceof SpeechGenerationProvider provider) {
      return provider;
    }
    throw capabilityNotSupported(adapter, "speech generation");
  }

  private static MusicGenerationProvider musicProvider(ProviderAdapter adapter) {
    if (adapter instanceof MusicGenerationProvider provider) {
      return provider;
    }
    throw capabilityNotSupported(adapter, "music generation");
  }

  private static SpeechRecognitionProvider transcribeProvider(ProviderAdapter adapter) {
    if (adapter instanceof SpeechRecognitionProvider provider) {
      return provider;
    }
    throw capabilityNotSupported(adapter, "transcription");
  }

  private static ApplicationException capabilityNotSupported(
      ProviderAdapter adapter, String capability) {
    return ApplicationException.validation(
        "CAPABILITY_NOT_SUPPORTED",
        "Provider " + adapter.providerCode() + " does not implement " + capability + ".");
  }

  private <T> T callWithRetries(int maxRetries, Supplier<T> call) {
    int attempt = 0;
    while (true) {
      try {
        return call.get();
      } catch (ProviderCallException exception) {
        if (ProviderErrors.safeToRetry(exception) && attempt < maxRetries) {
          attempt++;
          backoff(attempt, exception.retryAfter());
          continue;
        }
        throw exception;
      }
    }
  }

  private ProviderCredential pickCredential(UUID userId, UUID providerId) {
    List<ProviderCredential> enabled =
        credentialRepository.listByProvider(providerId).stream()
            .filter(ProviderCredential::enabled)
            .toList();
    if (enabled.isEmpty()) {
      throw ApplicationException.validation(
          "CREDENTIAL_REQUIRED", "Add and validate an enabled credential for this provider first.");
    }
    // A validated BYOK credential is preferred over a MANAGED one: managed credentials need the
    // hosted billing gateway (not configured in the local build) and would otherwise block every
    // generation with MANAGED_BILLING_UNAVAILABLE even when a usable BYOK key exists.
    List<ProviderCredential> byok =
        enabled.stream().filter(c -> c.billingMode() == BillingMode.BYOK).toList();
    List<ProviderCredential> preferred = byok.isEmpty() ? enabled : byok;
    Optional<ProviderCredential> valid =
        preferred.stream()
            .filter(credential -> credential.validationStatus() == ValidationStatus.VALID)
            .max(
                Comparator.comparing(
                    ProviderCredential::lastValidatedAt,
                    Comparator.nullsFirst(Comparator.naturalOrder())));
    if (valid.isPresent()) {
      return valid.get();
    }
    return preferred.stream()
        .filter(credential -> credential.validationStatus() == ValidationStatus.UNVALIDATED)
        .findFirst()
        .orElseThrow(() ->
            ApplicationException.conflict(
                "CREDENTIAL_INVALID",
                "No valid credential is available for this provider; validate or replace it."));
  }

  private String decrypt(Provider provider, ProviderCredential credential) {
    try {
      return secretCipher.decrypt(
          credential.encryptedSecret(),
          credential.encryptionKeyVersion(),
          CredentialAad.forCredential(credential, provider.id()));
    } catch (SecretCipherUnavailableException exception) {
      throw exception;
    } catch (RuntimeException exception) {
      throw new ApplicationException(
          "CREDENTIAL_DECRYPTION_FAILED",
          ErrorCategory.INTERNAL,
          "Stored credential could not be decrypted with the configured key material.",
          exception);
    }
  }

  private void backoff() {
    backoff(1, null);
  }

  /**
   * Waits before the next attempt: exponential from the configured base (attempt 1 = base × 2,
   * doubling up to {@link #MAX_RETRY_BACKOFF}), extended when the provider asked for a longer wait
   * through {@code Retry-After}. A zero base disables waiting entirely (used by tests).
   */
  private void backoff(int attempt, Duration retryAfter) {
    if (limits.retryBackoff().isZero()) {
      return;
    }
    Duration wait = limits.retryBackoff().multipliedBy(1L << Math.min(Math.max(attempt, 0), 5));
    if (wait.compareTo(MAX_RETRY_BACKOFF) > 0) {
      wait = MAX_RETRY_BACKOFF;
    }
    if (retryAfter != null && retryAfter.compareTo(wait) > 0) {
      wait = retryAfter.compareTo(MAX_RETRY_BACKOFF) > 0 ? MAX_RETRY_BACKOFF : retryAfter;
    }
    if (wait.isZero() || wait.isNegative()) {
      return;
    }
    try {
      Thread.sleep(wait.toMillis());
    } catch (InterruptedException exception) {
      Thread.currentThread().interrupt();
      throw new ProviderCallException(
          com.yippilo.studio.application.provider.ai.ProviderFailureType.UNAVAILABLE,
          "Interrupted while waiting before a provider retry.");
    }
  }

  private static long estimateInputTokens(TextGenerationCommand command) {
    long characters =
        (command.systemPrompt() == null ? 0 : command.systemPrompt().length())
            + command.prompt().length();
    return Math.max(1, (long) Math.ceil(characters / 4.0));
  }

  private static int estimateOutputTokens(String text) {
    if (text == null || text.isEmpty()) {
      return 0;
    }
    return (int) Math.max(1, Math.ceil(text.length() / 4.0));
  }

  private static BigDecimal normalize(BigDecimal value) {
    return value.setScale(6, RoundingMode.HALF_UP);
  }

  private static URI toUri(String value) {
    try {
      return URI.create(value);
    } catch (IllegalArgumentException exception) {
      throw ApplicationException.validation("INVALID_PROVIDER", "Invalid provider URL.");
    }
  }
}
