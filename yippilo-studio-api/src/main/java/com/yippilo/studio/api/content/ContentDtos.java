package com.yippilo.studio.api.content;

import com.yippilo.studio.application.content.PromptTemplateService;
import com.yippilo.studio.application.content.ScriptService;
import com.yippilo.studio.application.content.SeriesService;
import com.yippilo.studio.domain.content.ContentSeries;
import com.yippilo.studio.domain.content.Niche;
import com.yippilo.studio.domain.content.PlatformMetadata;
import com.yippilo.studio.domain.content.PromptTemplateVersion;
import com.yippilo.studio.domain.content.Script;
import com.yippilo.studio.domain.content.ScriptScene;
import com.yippilo.studio.domain.content.ScriptVersion;
import com.yippilo.studio.domain.content.Topic;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Request/response DTOs for niches, series, topics and scripts (OpenAPI Content schemas). */
public final class ContentDtos {

  private ContentDtos() {}

  public record NicheRequest(
      @NotBlank @Size(max = 120) String name, @Size(max = 2000) String description) {}

  public record NicheResponse(UUID id, String name, String description) {

    public static NicheResponse from(Niche niche) {
      return new NicheResponse(niche.id(), niche.name(), niche.description());
    }
  }

  public record CreateSeriesRequest(
      @Size(max = 160) String name,
      @NotBlank @Size(max = 120) String nicheName,
      @NotBlank @Size(max = 64) String language,
      @NotBlank @Size(max = 80) String tone,
      @NotBlank @Size(max = 200) String audience,
      @NotNull @Min(10) @Max(3600) Integer targetDurationSeconds,
      @NotBlank @Pattern(regexp = "9:16|16:9|1:1") String aspectRatio,
      @NotBlank @Size(max = 200) String visualStyle,
      @Size(max = 160) String narrationVoice,
      List<String> backgroundMusic,
      String captionStyle,
      List<String> visualEffects,
      @NotBlank String approvalMode,
      Map<String, Object> schedule,
      Map<String, Object> budget,
      @Pattern(regexp = "SERIES|ONE_TIME") String mode,
      Boolean brandingEnabled,
      @Size(max = 80) String brandName,
      UUID brandLogoAssetId,
      Boolean brandIntroEnabled) {}

  public record UpdateSeriesRequest(
      @Size(min = 1, max = 160) String name,
      @Size(min = 1, max = 64) String language,
      @Size(min = 1, max = 80) String tone,
      @Size(max = 200) String audience,
      @Min(10) @Max(3600) Integer targetDurationSeconds,
      @Pattern(regexp = "9:16|16:9|1:1") String aspectRatio,
      @Size(min = 1, max = 200) String visualStyle,
      @Size(max = 160) String narrationVoice,
      List<String> backgroundMusic,
      String captionStyle,
      List<String> visualEffects,
      Boolean automationEnabled,
      String approvalMode,
      Map<String, Object> schedule,
      Map<String, Object> budget,
      Boolean brandingEnabled,
      @Size(max = 80) String brandName,
      UUID brandLogoAssetId,
      Boolean brandIntroEnabled) {}

  public record SeriesResponse(
      UUID id,
      UUID userId,
      String name,
      UUID nicheId,
      String nicheName,
      String language,
      String tone,
      String audience,
      int targetDurationSeconds,
      String aspectRatio,
      String visualStyle,
      String narrationVoice,
      List<String> backgroundMusic,
      String captionStyle,
      List<String> visualEffects,
      boolean automationEnabled,
      String approvalMode,
      Map<String, Object> schedule,
      Map<String, Object> budget,
      String mode,
      boolean brandingEnabled,
      String brandName,
      UUID brandLogoAssetId,
      boolean brandIntroEnabled,
      Instant createdAt) {

    public static SeriesResponse from(ContentSeries series) {
      return new SeriesResponse(
          series.id(),
          series.userId(),
          series.name(),
          series.nicheId(),
          series.nicheName(),
          series.language(),
          series.tone(),
          series.audience(),
          series.targetDurationSeconds(),
          series.aspectRatio().value(),
          series.visualStyle(),
          series.narrationVoice(),
          series.backgroundMusic(),
          series.captionStyle(),
          series.visualEffects(),
          series.automationEnabled(),
          series.approvalMode().name(),
          series.schedule().toMap(),
          series.budget().toMap(),
          series.mode().name(),
          series.branding().enabled(),
          series.branding().name(),
          series.branding().logoAssetId(),
          series.branding().opensWithWelcomeFrame(),
          series.createdAt());
    }
  }

  public record TopicResponse(
      UUID id,
      UUID seriesId,
      UUID userId,
      String title,
      String angle,
      int score,
      String status,
      Instant createdAt) {

    public static TopicResponse from(Topic topic) {
      return new TopicResponse(
          topic.id(),
          topic.seriesId(),
          topic.userId(),
          topic.title(),
          topic.angle(),
          topic.score(),
          topic.status().name(),
          topic.createdAt());
    }
  }

  public record GenerateTopicsRequest(
      @NotNull UUID seriesId,
      @Min(1) @Max(10) Integer count,
      @Size(max = 120) String idempotencyKey) {}

  /** Converts API commands into the application service commands. */
  public static SeriesService.CreateSeriesCommand toCommand(CreateSeriesRequest body) {
    return new SeriesService.CreateSeriesCommand(
        body.name(),
        body.nicheName(),
        body.language(),
        body.tone(),
        body.audience(),
        body.targetDurationSeconds(),
        body.aspectRatio(),
        body.visualStyle(),
        body.narrationVoice(),
        body.backgroundMusic(),
        body.captionStyle(),
        body.visualEffects(),
        body.approvalMode(),
        body.schedule(),
        body.budget(),
        body.mode(),
        body.brandingEnabled(),
        body.brandName(),
        body.brandLogoAssetId(),
        body.brandIntroEnabled());
  }

  public static SeriesService.UpdateSeriesCommand toCommand(UpdateSeriesRequest body) {
    return new SeriesService.UpdateSeriesCommand(
        body.name(),
        body.language(),
        body.tone(),
        body.audience(),
        body.targetDurationSeconds(),
        body.aspectRatio(),
        body.visualStyle(),
        body.narrationVoice(),
        body.backgroundMusic(),
        body.captionStyle(),
        body.visualEffects(),
        body.automationEnabled(),
        body.approvalMode(),
        body.schedule(),
        body.budget(),
        body.brandingEnabled(),
        body.brandName(),
        body.brandLogoAssetId(),
        body.brandIntroEnabled());
  }

  public record SceneResponse(
      UUID id, int index, String narration, String visualPrompt, int durationSeconds) {

    public static SceneResponse from(ScriptScene scene) {
      return new SceneResponse(
          scene.id(),
          scene.index(),
          scene.narration(),
          scene.visualPrompt(),
          scene.durationSeconds());
    }
  }

  public record ScriptVersionResponse(
      UUID id,
      int version,
      String note,
      int wordCount,
      int estimatedDurationSeconds,
      String body,
      Instant createdAt) {

    public static ScriptVersionResponse from(ScriptVersion version) {
      return new ScriptVersionResponse(
          version.id(),
          version.version(),
          version.note(),
          version.wordCount(),
          version.estimatedDurationSeconds(),
          version.body(),
          version.createdAt());
    }
  }

  public record ScriptResponse(
      UUID id,
      UUID userId,
      UUID seriesId,
      UUID topicId,
      String title,
      String body,
      int version,
      String status,
      int wordCount,
      int estimatedDurationSeconds,
      List<SceneResponse> scenes,
      List<ScriptVersionResponse> versions,
      List<String> notices,
      Instant createdAt,
      Instant updatedAt) {

    public static ScriptResponse from(ScriptService.ScriptDetail detail) {
      Script script = detail.script();
      return new ScriptResponse(
          script.id(),
          script.userId(),
          script.seriesId(),
          script.topicId(),
          script.title(),
          script.body(),
          script.version(),
          script.status().name(),
          script.wordCount(),
          script.estimatedDurationSeconds(),
          detail.scenes().stream().map(SceneResponse::from).toList(),
          detail.versions().stream().map(ScriptVersionResponse::from).toList(),
          detail.notices(),
          script.createdAt(),
          script.updatedAt());
    }
  }

  public record GenerateScriptRequest(
      @NotNull UUID topicId, @Size(max = 120) String idempotencyKey) {}

  public record UpdateScriptRequest(@NotBlank @Size(max = 50000) String body) {}

  public record SaveVersionRequest(@NotBlank @Size(max = 200) String note) {}

  public record HookResponse(String hook) {}

  public record PlatformMetadataResponse(
      UUID scriptId,
      Map<String, Object> youtube,
      Map<String, Object> facebook,
      Map<String, Object> instagram) {

    public static PlatformMetadataResponse from(PlatformMetadata metadata) {
      return new PlatformMetadataResponse(
          metadata.scriptId(), metadata.youtube(), metadata.facebook(), metadata.instagram());
    }
  }

  public record PromptTemplateVersionResponse(
      UUID id, int version, String content, UUID createdBy, Instant createdAt) {

    public static PromptTemplateVersionResponse from(PromptTemplateVersion version) {
      return new PromptTemplateVersionResponse(
          version.id(),
          version.version(),
          version.content(),
          version.createdBy(),
          version.createdAt());
    }
  }

  public record PromptTemplateRequest(
      @NotBlank @Pattern(regexp = "^[a-z0-9_\\-]{2,80}$") String templateKey,
      @NotBlank String kind,
      @NotBlank @Size(max = 20000) String content) {}

  public record PromptTemplateResponse(
      UUID id,
      String templateKey,
      String kind,
      int activeVersion,
      String content,
      List<PromptTemplateVersionResponse> versions) {

    public static PromptTemplateResponse from(PromptTemplateService.View view) {
      return new PromptTemplateResponse(
          view.template().id(),
          view.template().templateKey(),
          view.template().kind().name(),
          view.template().activeVersion(),
          view.content(),
          view.versions().stream().map(PromptTemplateVersionResponse::from).toList());
    }
  }
}
