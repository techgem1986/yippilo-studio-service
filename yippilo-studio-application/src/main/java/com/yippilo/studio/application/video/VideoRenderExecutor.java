package com.yippilo.studio.application.video;

import com.yippilo.studio.application.jobs.JobService;
import com.yippilo.studio.application.media.ForcedAligner;
import com.yippilo.studio.application.media.MediaObjectKeys;
import com.yippilo.studio.application.media.NarrationTimings;
import com.yippilo.studio.application.media.SceneTextQaService;
import com.yippilo.studio.application.media.port.MediaAssetRepository;
import com.yippilo.studio.application.media.port.ObjectStorageException;
import com.yippilo.studio.application.media.port.ObjectStoragePort;
import com.yippilo.studio.application.provider.ai.SpeechRecognitionProvider;
import com.yippilo.studio.application.provider.ai.SpeechRecognitionProvider.WordTiming;
import com.yippilo.studio.application.shared.port.AuditEntry;
import com.yippilo.studio.application.shared.port.AuditPort;
import com.yippilo.studio.application.shared.port.TransactionRunner;
import com.yippilo.studio.application.video.port.MediaRenderer;
import com.yippilo.studio.application.video.port.RenderException;
import com.yippilo.studio.application.video.port.VideoProjectRepository;
import com.yippilo.studio.application.video.port.VideoRenderRepository;
import com.yippilo.studio.application.video.port.VideoSceneRepository;
import com.yippilo.studio.domain.content.AspectRatio;
import com.yippilo.studio.domain.content.Branding;
import com.yippilo.studio.domain.media.AssetSource;
import com.yippilo.studio.domain.media.MediaAsset;
import com.yippilo.studio.domain.media.MediaAssetVersion;
import com.yippilo.studio.domain.media.MediaKind;
import com.yippilo.studio.domain.video.CaptionStyleCatalog;
import com.yippilo.studio.domain.video.MotionEffect;
import com.yippilo.studio.domain.video.RenderStatus;
import com.yippilo.studio.domain.video.TransitionKind;
import com.yippilo.studio.domain.video.VideoProductionStatus;
import com.yippilo.studio.domain.video.VideoProject;
import com.yippilo.studio.domain.video.VideoRender;
import com.yippilo.studio.domain.video.VideoScene;
import com.yippilo.studio.domain.video.VisualType;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;

/**
 * Executes a queued render attempt (T044): stages the manifest's assets from object storage into a
 * per-render work directory, generates subtitle/watermark overlay PNGs, runs the FFmpeg renderer
 * (which validates the MP4 with ffprobe), stores the MP4 and thumbnail back in object storage and
 * drives the render/job/project state machines. Failures are recorded on the attempt with a bounded
 * code+reason; a successful output is never overwritten.
 */
public final class VideoRenderExecutor {

  /** Length of the branded welcome frame and of the branded "Like & Follow" closing frame. */
  static final BigDecimal BRAND_INTRO_SECONDS = new BigDecimal("2.0");

  static final BigDecimal BRAND_OUTRO_SECONDS = new BigDecimal("2.0");

  private record AssetSnapshot(MediaAsset asset, MediaAssetVersion version) {}

  private record SceneSnapshot(VideoScene scene, MediaAsset asset, MediaAssetVersion version) {}

  private record RenderSnapshot(
      VideoRender render,
      VideoProject project,
      List<SceneSnapshot> scenes,
      AssetSnapshot music,
      AssetSnapshot narration) {}

  /** Internal failure carrying an application error code and a bounded, secret-free message. */
  private static final class RenderFailure extends RuntimeException {
    private final String code;

    RenderFailure(String code, String message) {
      super(message);
      this.code = code;
    }
  }

  private final VideoProjectRepository projectRepository;
  private final VideoSceneRepository sceneRepository;
  private final VideoRenderRepository renderRepository;
  private final MediaAssetRepository assetRepository;
  private final ObjectStoragePort storage;
  private final MediaRenderer mediaRenderer;
  private final TextOverlayRenderer textOverlayRenderer;
  private final JobService jobService;
  private final AuditPort auditPort;
  private final TransactionRunner transactions;
  private final Clock clock;
  private final Path workDirRoot;

  /** Optional OCR of generated stills (P2.3); null when the operator has not enabled it. */
  private final SceneTextQaService sceneTextQa;

  public VideoRenderExecutor(
      VideoProjectRepository projectRepository,
      VideoSceneRepository sceneRepository,
      VideoRenderRepository renderRepository,
      MediaAssetRepository assetRepository,
      ObjectStoragePort storage,
      MediaRenderer mediaRenderer,
      TextOverlayRenderer textOverlayRenderer,
      JobService jobService,
      AuditPort auditPort,
      TransactionRunner transactions,
      Clock clock,
      Path workDirRoot) {
    this(
        projectRepository,
        sceneRepository,
        renderRepository,
        assetRepository,
        storage,
        mediaRenderer,
        textOverlayRenderer,
        jobService,
        auditPort,
        transactions,
        clock,
        workDirRoot,
        null);
  }

  public VideoRenderExecutor(
      VideoProjectRepository projectRepository,
      VideoSceneRepository sceneRepository,
      VideoRenderRepository renderRepository,
      MediaAssetRepository assetRepository,
      ObjectStoragePort storage,
      MediaRenderer mediaRenderer,
      TextOverlayRenderer textOverlayRenderer,
      JobService jobService,
      AuditPort auditPort,
      TransactionRunner transactions,
      Clock clock,
      Path workDirRoot,
      SceneTextQaService sceneTextQa) {
    this.projectRepository = projectRepository;
    this.sceneRepository = sceneRepository;
    this.renderRepository = renderRepository;
    this.assetRepository = assetRepository;
    this.storage = storage;
    this.mediaRenderer = mediaRenderer;
    this.textOverlayRenderer = textOverlayRenderer;
    this.jobService = jobService;
    this.auditPort = auditPort;
    this.transactions = transactions;
    this.clock = clock;
    this.workDirRoot = workDirRoot.toAbsolutePath().normalize();
    this.sceneTextQa = sceneTextQa;
  }

  /** Runs one render attempt; never throws, all failures are persisted on render/job/project. */
  public void execute(UUID jobId, UUID renderId, UUID projectId, UUID userId) {
    VideoRender existing = renderRepository.findById(renderId).orElse(null);
    if (existing == null
        || existing.status().isTerminal()
        || !existing.projectId().equals(projectId)
        || !existing.userId().equals(userId)) {
      return;
    }
    Path workDir = workDirRoot.resolve("render-" + renderId);
    boolean claimed = false;
    try {
      RenderSnapshot snapshot = claimRunning(renderId, projectId, userId);
      if (snapshot == null) {
        return;
      }
      claimed = true;
      runPipeline(jobId, renderId, projectId, userId, workDir, snapshot);
    } catch (RenderFailure failure) {
      markFailed(jobId, renderId, projectId, userId, failure.code + ": " + safeMessage(failure));
    } catch (RenderException failure) {
      markFailed(
          jobId,
          renderId,
          projectId,
          userId,
          failure.code() + ": " + safeMessage(failure.getMessage()));
    } catch (com.yippilo.studio.application.shared.ApplicationException failure) {
      markFailed(
          jobId,
          renderId,
          projectId,
          userId,
          failure.code() + ": " + safeMessage(failure.getMessage()));
    } catch (RuntimeException failure) {
      markFailed(
          jobId,
          renderId,
          projectId,
          userId,
          "RENDER_UNEXPECTED: " + safeMessage(failure.getMessage()));
    } finally {
      if (claimed) {
        deleteWorkDir(workDir);
      }
    }
  }

  /**
   * Claims the attempt and captures all render inputs while the project row is locked. Manifest
   * edits made while the message was queued invalidate the attempt rather than producing output
   * whose contents disagree with its recorded revision.
   */
  private RenderSnapshot claimRunning(UUID renderId, UUID projectId, UUID userId) {
    return transactions.inTransaction(() -> {
      VideoRender locked = renderRepository.findByIdForUpdate(renderId).orElse(null);
      if (locked == null || locked.status() != RenderStatus.QUEUED) {
        return null;
      }
      VideoProject project =
          projectRepository
              .findByIdForUpdate(projectId)
              .filter(candidate -> candidate.userId().equals(userId))
              .orElseThrow(() ->
                  new RenderFailure(
                      "VIDEO_PROJECT_NOT_FOUND", "The video project no longer exists."));
      if (project.manifestRevision() != locked.manifestRevision()) {
        throw new RenderFailure(
            "MANIFEST_REVISION_CHANGED",
            "The project changed after this render was queued; queue a new render.");
      }
      List<VideoScene> scenes = sceneRepository.listByProject(projectId);
      if (scenes.isEmpty()) {
        throw new RenderFailure("TIMELINE_REQUIRES_SCENE", "The timeline has no scenes.");
      }
      List<SceneSnapshot> sceneSnapshots = new ArrayList<>();
      for (int index = 0; index < scenes.size(); index++) {
        VideoScene scene = scenes.get(index);
        AssetSnapshot asset =
            requireAssetSnapshot(
                scene.assetId(),
                userId,
                "Scene " + (index + 1),
                "SCENE_ASSET_REQUIRED",
                "Scene " + (index + 1) + " has no owned visual asset.");
        if (VideoManifestSupport.visualTypeFor(asset.asset()) != scene.visualType()) {
          throw new RenderFailure(
              "SCENE_ASSET_KIND_MISMATCH",
              "Scene " + (index + 1) + " asset does not match its visual type.");
        }
        sceneSnapshots.add(new SceneSnapshot(scene, asset.asset(), asset.version()));
      }
      AssetSnapshot music =
          project.musicTrackId() == null
              ? null
              : requireTrackSnapshot(
                  project.musicTrackId(),
                  userId,
                  List.of(MediaKind.MUSIC, MediaKind.AUDIO),
                  "musicTrackId");
      AssetSnapshot narration =
          project.narrationTrackId() == null
              ? null
              : requireTrackSnapshot(
                  project.narrationTrackId(), userId, List.of(MediaKind.AUDIO), "narrationTrackId");
      Instant now = clock.instant();
      VideoRender running = locked.running(now);
      renderRepository.update(running);
      if (project.productionStatus() != VideoProductionStatus.RENDERING) {
        projectRepository.update(project.withStatus(VideoProductionStatus.RENDERING, now));
      }
      return new RenderSnapshot(running, project, List.copyOf(sceneSnapshots), music, narration);
    });
  }

  private AssetSnapshot requireAssetSnapshot(
      UUID assetId, UUID userId, String field, String missingCode, String missingMessage) {
    MediaAsset asset =
        assetRepository
            .findById(assetId)
            .filter(candidate -> candidate.userId().equals(userId))
            .orElseThrow(() -> new RenderFailure(missingCode, missingMessage));
    MediaAssetVersion version =
        assetRepository
            .findVersion(asset.id(), asset.currentVersion())
            .orElseThrow(() ->
                new RenderFailure("ASSET_VERSION_NOT_FOUND", field + " asset version is missing."));
    return new AssetSnapshot(asset, version);
  }

  private AssetSnapshot requireTrackSnapshot(
      UUID assetId, UUID userId, List<MediaKind> allowedKinds, String field) {
    AssetSnapshot snapshot =
        requireAssetSnapshot(
            assetId,
            userId,
            field,
            "INVALID_AUDIO_TRACK",
            field + " asset was not found in this user.");
    MediaAsset asset = snapshot.asset();
    if (!allowedKinds.contains(asset.kind())) {
      throw new RenderFailure(
          "INVALID_AUDIO_TRACK", field + " asset has an incompatible kind (" + asset.kind() + ").");
    }
    return snapshot;
  }

  private void runPipeline(
      UUID jobId,
      UUID renderId,
      UUID projectId,
      UUID userId,
      Path workDir,
      RenderSnapshot snapshot) {
    jobService.progress(jobId, 20, "Preparing render inputs");
    VideoRender render = snapshot.render();
    VideoProject project = snapshot.project();
    try {
      Files.createDirectories(workDir);
    } catch (IOException exception) {
      throw new RenderFailure("RENDER_USER_ERROR", "Could not create the render work directory.");
    }
    int width = render.resolution().width(render.aspectRatio());
    int height = render.resolution().height(render.aspectRatio());
    Path musicFile = stageTrack(snapshot.music(), workDir, "music");
    Path narrationFile = stageTrack(snapshot.narration(), workDir, "narration");
    // A branded render keeps the brand as a top-right watermark and closes with a "Like & Follow"
    // frame. It opens with the two-second welcome frame only when the series asked for it: the
    // default for new series is story-first, so the first story beat is visible from the first
    // frame (REQ-VQ-07). Narration delay, caption anchors and the title window are all derived from
    // the intro length, so switching the policy moves the whole timeline with it.
    Branding branding = project.branding();
    BigDecimal introSeconds =
        branding.opensWithWelcomeFrame() ? BRAND_INTRO_SECONDS : BigDecimal.ZERO;
    BigDecimal outroSeconds = branding.enabled() ? BRAND_OUTRO_SECONDS : BigDecimal.ZERO;
    List<BigDecimal> plannedDurations = new ArrayList<>();
    List<TransitionKind> transitions = new ArrayList<>();
    for (SceneSnapshot sceneSnapshot : snapshot.scenes()) {
      plannedDurations.add(sceneSnapshot.scene().durationSeconds());
      transitions.add(sceneSnapshot.scene().transition());
    }
    List<SpeechRecognitionProvider.WordTiming> wordTimings =
        snapshot.narration() == null
            ? List.of()
            : NarrationTimings.read(snapshot.narration().version().metadata());
    NarrationTiming timing =
        NarrationTiming.plan(
            snapshot.scenes().stream().map(s -> s.scene().narration()).toList(), wordTimings);
    AlignedNarration aligned =
        alignToNarration(plannedDurations, transitions, narrationFile, timing.cutSeconds());
    List<BigDecimal> durations = aligned.durations();
    String timingIssue = mergeIssue(timing.issue(), aligned.issue());
    // One clock for everything the renderer lays out: the same overlap arithmetic the FFmpeg
    // command builder uses for its xfade offsets decides where each scene starts and where the
    // next one becomes visible. A scene's captions may not run past that moment (REQ-VQ-06).
    List<BigDecimal> sceneStarts = NarrationTimeline.sceneStarts(durations, transitions);
    int sceneCount = snapshot.scenes().size();
    CaptionStyleCatalog.CaptionStyleSpec captionStyle =
        CaptionStyleCatalog.resolve(project.captionStyle(), project.subtitleStyle());
    List<MediaRenderer.SceneInput> sceneInputs = new ArrayList<>();
    List<AssSubtitleWriter.TimedCue> timedCues = new ArrayList<>();
    List<RenderQualityCheck.ImageText> imageTextResults = new ArrayList<>();
    if (branding.opensWithWelcomeFrame()) {
      Path introFile = workDir.resolve("brand-intro.png");
      writeFile(
          introFile,
          textOverlayRenderer.brandIntroPng(
              width, height, branding.name(), brandLogoBytes(userId, branding, workDir)));
      sceneInputs.add(
          new MediaRenderer.SceneInput(
              introFile,
              VisualType.IMAGE,
              introSeconds,
              MotionEffect.NONE,
              TransitionKind.CUT,
              List.of(),
              true));
    }
    for (int index = 0; index < snapshot.scenes().size(); index++) {
      SceneSnapshot sceneSnapshot = snapshot.scenes().get(index);
      int sceneNumber = index + 1;
      VideoScene scene = sceneSnapshot.scene();
      MediaAssetVersion version = sceneSnapshot.version();
      Path inputFile =
          workDir.resolve(
              "scene-"
                  + sceneNumber
                  + "."
                  + MediaObjectKeys.extensionForContentType(version.contentType()));
      copyObject(version.objectKey(), inputFile);
      // Lettering check (P2.3, REQ-VQ-03): only stills this pipeline generated are ever read, and
      // only when the operator turned the visual check on. Uploaded media is never sent out.
      if (sceneTextQa != null && shouldCheckLettering(sceneSnapshot)) {
        imageTextResults.add(
            checkLettering(userId, project, sceneSnapshot, inputFile, sceneNumber));
      }
      BigDecimal duration = durations.get(index);
      // Word timings are relative to the narration, which starts after the welcome frame, so the
      // frame's length is added to every video-time position. A scene's caption window ends where
      // the next scene becomes visible; with a cross-fade that is before this scene's own clip
      // ends, and the next scene's first cue starts inside that overlap.
      BigDecimal sceneStart = introSeconds.add(sceneStarts.get(index));
      BigDecimal narrationStart =
          timing.aligned()
              ? index == 0 ? BigDecimal.ZERO : timing.cutSeconds().get(index - 1)
              : sceneStarts.get(index);
      BigDecimal captionAnchor = timing.aligned() ? introSeconds.add(narrationStart) : sceneStart;
      BigDecimal visibleEnd =
          introSeconds.add(
              index + 1 < sceneCount
                  ? sceneStarts.get(index + 1)
                  : sceneStarts.get(index).add(duration));
      BigDecimal captionDuration = visibleEnd.subtract(captionAnchor).max(BigDecimal.ZERO);
      List<BigDecimal> wordStartSeconds = timing.sceneWordStartSeconds(index, narrationStart);
      for (CaptionPlan.Cue cue :
          captionPlan(scene, captionDuration, width, height, captionStyle, wordStartSeconds)) {
        BigDecimal cueStart = captionAnchor.add(cue.startSeconds());
        BigDecimal cueEnd = captionAnchor.add(cue.endSeconds()).min(visibleEnd);
        if (cueEnd.compareTo(cueStart) <= 0) {
          continue;
        }
        timedCues.add(
            new AssSubtitleWriter.TimedCue(
                cue.text(),
                cueStart,
                cueEnd,
                cue.words().stream()
                    .map(word ->
                        new AssSubtitleWriter.TimedWord(
                            word.text(),
                            captionAnchor.add(word.startSeconds()).min(cueEnd),
                            captionAnchor.add(word.endSeconds()).min(cueEnd)))
                    .toList()));
      }
      boolean lastScene = index == sceneCount - 1;
      sceneInputs.add(
          new MediaRenderer.SceneInput(
              inputFile,
              scene.visualType(),
              duration,
              scene.motionEffect(),
              // The closing brand frame is cut in, never cross-faded from the last scene.
              lastScene && branding.enabled() ? TransitionKind.CUT : scene.transition(),
              List.of(),
              coverCrop(sceneSnapshot, project.aspectRatio())));
    }
    if (branding.enabled()) {
      Path outroFile = workDir.resolve("brand-outro.png");
      writeFile(outroFile, textOverlayRenderer.brandOutroPng(width, height, branding.name()));
      sceneInputs.add(
          new MediaRenderer.SceneInput(
              outroFile,
              VisualType.IMAGE,
              outroSeconds,
              MotionEffect.NONE,
              TransitionKind.CUT,
              List.of(),
              true));
    }
    Path subtitleFile = workDir.resolve("captions.ass");
    Path fontsDir = CaptionFonts.materialize(workDir.resolve("fonts"));
    // The subtitle writer snaps every window to the centisecond grid ASS can store and trims a cue
    // that would still overlap its neighbour. Whatever it had to repair is reported rather than
    // hidden: a non-empty repair list means the timing handed to it was wrong (REQ-VQ-05).
    List<String> captionRepairs =
        AssSubtitleWriter.problems(timedCues).stream()
            .map(AssSubtitleWriter.CueProblem::code)
            .distinct()
            .toList();
    writeFile(
        subtitleFile,
        AssSubtitleWriter.write(
                timedCues,
                captionStyle,
                width,
                height,
                project.title(),
                introSeconds,
                introSeconds.add(new BigDecimal("2.000")))
            .getBytes(java.nio.charset.StandardCharsets.UTF_8));
    RenderQualityCheck.Report qualityReport =
        RenderQualityCheck.evaluate(
            project.aspectRatio(),
            snapshot.scenes().stream()
                .map(sceneSnapshot -> {
                  Map<String, Object> metadata = sceneSnapshot.version().metadata();
                  Object luma = metadata.get("meanLuma");
                  int sceneNumber = sceneSnapshot.scene().sceneNumber();
                  return new RenderQualityCheck.Scene(
                      sceneNumber,
                      sceneSnapshot.scene().durationSeconds(),
                      sceneSnapshot.scene().narration(),
                      sceneSnapshot.scene().subtitle(),
                      sceneSnapshot.asset().width(),
                      sceneSnapshot.asset().height(),
                      luma instanceof Number number ? number.doubleValue() : null,
                      // The duration the picture really has on screen and which asset it is: pacing
                      // and repeated stills are judged on what was rendered, not on the authored
                      // numbers (REQ-VQ-08).
                      durations.get(sceneNumber - 1),
                      sceneSnapshot.scene().assetId() == null
                          ? null
                          : sceneSnapshot.scene().assetId().toString());
                })
                .toList(),
            narrationFile != null,
            !timing.aligned(),
            null,
            timingIssue);
    // Checked on the cue windows the renderer produced, before the writer repairs them: an overlap
    // here is a timeline bug and blocks the publish, not something the writer may quietly fix.
    qualityReport =
        RenderQualityCheck.withCaptionWindows(
            qualityReport,
            timedCues.stream()
                .map(cue ->
                    new RenderQualityCheck.CueWindow(
                        cue.startSeconds(), cue.endSeconds(), cue.text()))
                .toList());
    qualityReport = RenderQualityCheck.withCaptionRepairs(qualityReport, captionRepairs);
    if (!imageTextResults.isEmpty()) {
      qualityReport = RenderQualityCheck.withImageTextFindings(qualityReport, imageTextResults);
    }
    BigDecimal expectedDuration =
        introSeconds.add(NarrationTimeline.totalDuration(durations, transitions)).add(outroSeconds);
    renderAudioAndOutput(
        jobId,
        render,
        project,
        projectId,
        userId,
        renderId,
        workDir,
        width,
        height,
        sceneInputs,
        musicFile,
        narrationFile,
        subtitleFile,
        fontsDir,
        qualityReport,
        expectedDuration);
  }

  /**
   * True when the lettering check applies to this scene: a still the pipeline generated itself. A
   * creator's own upload is never sent to a third-party detector (REQ-VQ-03 privacy boundary).
   */
  private static boolean shouldCheckLettering(SceneSnapshot snapshot) {
    return snapshot.asset().source() == AssetSource.AI
        && snapshot.asset().kind() == MediaKind.IMAGE
        && snapshot.version().contentType() != null
        && snapshot.version().contentType().startsWith("image/");
  }

  /**
   * Reads one generated still through the routed vision model. A check that could not run comes
   * back as an unknown finding; nothing here throws, so an unavailable detector never fails a
   * render.
   */
  private RenderQualityCheck.ImageText checkLettering(
      UUID userId, VideoProject project, SceneSnapshot snapshot, Path file, int sceneNumber) {
    String assetId = snapshot.asset().id().toString();
    byte[] bytes;
    try {
      bytes = Files.readAllBytes(file);
    } catch (IOException exception) {
      return RenderQualityCheck.ImageText.unavailable(
          sceneNumber, assetId, "the picture could not be read");
    }
    SceneTextQaService.Result result =
        sceneTextQa.check(
            userId,
            project.seriesId(),
            bytes,
            snapshot.version().contentType(),
            SceneTextQaService.idempotencyKey(
                snapshot.asset().id(),
                snapshot.version().version(),
                RenderQualityCheck.CHECK_VERSION),
            "visual-check-" + assetId);
    if (result.unavailable()) {
      return RenderQualityCheck.ImageText.unavailable(sceneNumber, assetId, result.detail());
    }
    if (result.textFound()) {
      return RenderQualityCheck.ImageText.lettering(
          sceneNumber, assetId, result.text(), result.confidence());
    }
    return RenderQualityCheck.ImageText.clean(sceneNumber, assetId);
  }

  /**
   * Logo bytes for the branded welcome frame, staged into the render work directory. The asset is
   * user-scoped like every other render input; deleting a logo from the media library clears the
   * project's reference (ON DELETE SET NULL), so a missing asset here is a broken reference.
   */
  private byte[] brandLogoBytes(UUID userId, Branding branding, Path workDir) {
    if (!branding.hasLogo()) {
      return null;
    }
    AssetSnapshot logo =
        requireAssetSnapshot(
            branding.logoAssetId(),
            userId,
            "brandLogoAssetId",
            "BRAND_LOGO_NOT_FOUND",
            "The brand logo asset was not found in this user.");
    Path logoFile =
        workDir.resolve(
            "brand-logo." + MediaObjectKeys.extensionForContentType(logo.version().contentType()));
    copyObject(logo.version().objectKey(), logoFile);
    try {
      return Files.readAllBytes(logoFile);
    } catch (IOException exception) {
      throw new RenderFailure("RENDER_USER_ERROR", "Could not read the brand logo.");
    }
  }

  /**
   * True when a still image already matches the project's orientation and should fill the frame
   * (cover-crop) instead of being fitted over a blurred backdrop. Unknown dimensions fall back to
   * the blurred fit so nothing is cropped blindly.
   */
  private static boolean coverCrop(SceneSnapshot snapshot, AspectRatio aspectRatio) {
    if (snapshot.scene().visualType() != VisualType.IMAGE) {
      return false;
    }
    Integer imageWidth = snapshot.asset().width();
    Integer imageHeight = snapshot.asset().height();
    if (imageWidth == null || imageHeight == null || imageWidth <= 0 || imageHeight <= 0) {
      return false;
    }
    double imageAspect = (double) imageWidth / imageHeight;
    double frameAspect =
        aspectRatio == AspectRatio.PORTRAIT
            ? 9.0 / 16.0
            : aspectRatio == AspectRatio.LANDSCAPE ? 16.0 / 9.0 : 1.0;
    return Math.abs(imageAspect - frameAspect) / frameAspect <= 0.2;
  }

  /**
   * Per-scene and per-word timing derived from the narration's stored word timings. Every scene
   * starts on its first spoken word and every caption cue starts on its first spoken word; without
   * stored timings ({@link #aligned()} false) the render falls back to estimated timing and is
   * marked "timing estimated".
   *
   * <p>The stored timings are only trusted when they belong to the narrated text: the same number
   * of words, in narration order, with the same words. A transcription of a different text, a stale
   * timing list or a single-scene project (which used to be rejected outright) is reported through
   * {@link #issue()} instead of being treated as verified timing (REQ-VQ-05, REQ-VQ-06).
   */
  record NarrationTiming(
      List<Integer> sceneWordOffsets,
      List<BigDecimal> cutSeconds,
      List<WordTiming> words,
      boolean aligned,
      String issue) {

    static NarrationTiming plan(List<String> sceneNarrations, List<WordTiming> words) {
      List<List<String>> sceneWords = new ArrayList<>();
      int totalWords = 0;
      for (String narration : sceneNarrations == null ? List.<String>of() : sceneNarrations) {
        List<String> tokens = ForcedAligner.words(narration);
        sceneWords.add(tokens);
        totalWords += tokens.size();
      }
      if (sceneWords.isEmpty()) {
        return unaligned("the timeline has no scenes to align");
      }
      if (words == null || words.isEmpty()) {
        return unaligned("no narration word timings are stored for the narration track");
      }
      if (totalWords == 0) {
        return unaligned("the scenes carry no narration text to align to");
      }
      if (words.size() != totalWords) {
        return unaligned(
            "the narration has "
                + totalWords
                + " word(s) but the stored word timings have "
                + words.size());
      }
      int previousStartMs = -1;
      for (WordTiming word : words) {
        if (word.startMs() < 0) {
          return unaligned("a stored word timing starts before the narration does");
        }
        if (word.startMs() < previousStartMs) {
          return unaligned("the stored word timings are not in narration order");
        }
        previousStartMs = word.startMs();
      }
      int mismatches = 0;
      int cursor = 0;
      for (List<String> tokens : sceneWords) {
        for (String token : tokens) {
          if (!sameWord(token, words.get(cursor).word())) {
            mismatches++;
          }
          cursor++;
        }
      }
      if (mismatches > totalWords / 10) {
        return unaligned(
            mismatches
                + " of "
                + totalWords
                + " stored word timings do not match the narration text");
      }
      List<Integer> offsets = new ArrayList<>();
      List<BigDecimal> cuts = new ArrayList<>();
      int offset = 0;
      for (int index = 0; index < sceneWords.size(); index++) {
        offsets.add(offset);
        if (index > 0) {
          cuts.add(
              BigDecimal.valueOf(words.get(offset).startMs())
                  .divide(BigDecimal.valueOf(1000), 3, RoundingMode.HALF_UP));
        }
        offset += sceneWords.get(index).size();
      }
      return new NarrationTiming(offsets, cuts, words, true, null);
    }

    private static NarrationTiming unaligned(String issue) {
      return new NarrationTiming(List.of(), List.of(), List.of(), false, issue);
    }

    /** Punctuation- and case-insensitive word identity for the timing/text binding check. */
    private static boolean sameWord(String narrationWord, String timedWord) {
      return key(narrationWord).equals(key(timedWord));
    }

    private static String key(String word) {
      if (word == null) {
        return "";
      }
      StringBuilder key = new StringBuilder(word.length());
      for (int index = 0; index < word.length(); index++) {
        char ch = word.charAt(index);
        if (Character.isLetterOrDigit(ch)) {
          key.append(ch);
        }
      }
      return key.toString().toLowerCase(java.util.Locale.ROOT);
    }

    /** Start seconds of every word in a scene, relative to the scene's own start. */
    List<BigDecimal> sceneWordStartSeconds(int sceneIndex, BigDecimal sceneStartSeconds) {
      if (!aligned || sceneIndex < 0 || sceneIndex >= sceneWordOffsets.size()) {
        return null;
      }
      int offset = sceneWordOffsets.get(sceneIndex);
      int end =
          sceneIndex + 1 < sceneWordOffsets.size()
              ? sceneWordOffsets.get(sceneIndex + 1)
              : words.size();
      List<BigDecimal> starts = new ArrayList<>(Math.max(0, end - offset));
      for (int index = offset; index < end; index++) {
        BigDecimal absolute =
            BigDecimal.valueOf(words.get(index).startMs())
                .divide(BigDecimal.valueOf(1000), 3, RoundingMode.HALF_UP);
        BigDecimal relative = absolute.subtract(sceneStartSeconds).max(BigDecimal.ZERO);
        starts.add(relative);
      }
      return starts;
    }
  }

  /**
   * Aligns scene durations with the voiceover: measured cut points (the first word of each shot)
   * when word timings exist, otherwise the planned boundaries scaled to the voice and snapped to
   * speech pauses. Falls back to the authored durations when the narration cannot be probed and
   * records why: an audio probe failure is not verified timing (REQ-VQ-05).
   */
  private AlignedNarration alignToNarration(
      List<BigDecimal> plannedDurations,
      List<TransitionKind> transitions,
      Path narrationFile,
      List<BigDecimal> cutSeconds) {
    if (narrationFile == null) {
      return new AlignedNarration(plannedDurations, null);
    }
    try {
      BigDecimal narrationSeconds = mediaRenderer.audioDurationSeconds(narrationFile);
      List<MediaRenderer.SpeechPause> pauses = mediaRenderer.speechPauses(narrationFile);
      return new AlignedNarration(
          NarrationTimeline.align(
              plannedDurations, transitions, narrationSeconds, pauses, cutSeconds),
          null);
    } catch (RuntimeException failure) {
      return new AlignedNarration(
          plannedDurations,
          "the narration track could not be measured ("
              + safeMessage(failure.getMessage())
              + "), so the authored scene timing was used");
    }
  }

  /** Scene durations plus why they are only an estimate, when they are. */
  private record AlignedNarration(List<BigDecimal> durations, String issue) {}

  /** Joins the two independent reasons timing may only be an estimate into one bounded note. */
  private static String mergeIssue(String first, String second) {
    boolean hasFirst = first != null && !first.isBlank();
    boolean hasSecond = second != null && !second.isBlank();
    if (hasFirst && hasSecond) {
      return first.strip() + "; " + second.strip();
    }
    if (hasFirst) {
      return first.strip();
    }
    return hasSecond ? second.strip() : null;
  }

  /**
   * Renders one overlay PNG per caption cue and returns the timed cues for the scene. Captions are
   * split against the renderer's real fit check (never ellipsized) and every cue starts on its
   * first spoken word when narration word timings are available.
   */
  private List<CaptionPlan.Cue> captionPlan(
      VideoScene scene,
      BigDecimal duration,
      int width,
      int height,
      CaptionStyleCatalog.CaptionStyleSpec captionStyle,
      List<BigDecimal> wordStartSeconds) {
    CaptionPlan.FitCheck fit =
        text -> textOverlayRenderer.captionFits(width, height, text, captionStyle);
    // WORD_BY_WORD shows one word at a time, timed from the measured word timings when present;
    // the phrase styles show a short 2–5 word cue that the planner has split to fit the frame.
    return captionStyle.wordByWord()
        ? CaptionPlan.wordCues(scene.subtitle(), duration, wordStartSeconds)
        : CaptionPlan.cues(scene.subtitle(), duration, fit, wordStartSeconds);
  }

  private void renderAudioAndOutput(
      UUID jobId,
      VideoRender render,
      VideoProject project,
      UUID projectId,
      UUID userId,
      UUID renderId,
      Path workDir,
      int width,
      int height,
      List<MediaRenderer.SceneInput> sceneInputs,
      Path musicFile,
      Path narrationFile,
      Path subtitleFile,
      Path fontsDir,
      RenderQualityCheck.Report qualityReport,
      BigDecimal expectedDurationSeconds) {
    boolean timingEstimated =
        qualityReport.findings().stream()
            .anyMatch(f -> f.code().equals("CAPTION_TIMING_ESTIMATED"));
    Path watermarkImage = null;
    if (project.branding().enabled() || project.brandWatermark()) {
      watermarkImage = workDir.resolve("watermark.png");
      // Branded renders carry the brand name in the top-right corner; the legacy watermark toggle
      // keeps the studio default label.
      writeFile(
          watermarkImage,
          textOverlayRenderer.watermarkPng(
              width, height, project.branding().enabled() ? project.branding().name() : null));
    }
    BigDecimal narrationDelay =
        project.branding().opensWithWelcomeFrame() ? BRAND_INTRO_SECONDS : BigDecimal.ZERO;
    jobService.progress(jobId, 35, "Rendering with FFmpeg");
    Path outputFile = workDir.resolve("output.mp4");
    Path thumbnailFile = workDir.resolve("thumbnail.jpg");
    MediaRenderer.RenderResult result =
        mediaRenderer.render(
            new MediaRenderer.RenderRequest(
                workDir,
                width,
                height,
                render.fps(),
                render.quality(),
                sceneInputs,
                musicFile,
                narrationFile,
                watermarkImage,
                outputFile,
                thumbnailFile,
                subtitleFile,
                fontsDir,
                narrationDelay));
    jobService.progress(jobId, 80, "Storing render output");
    String outputKey =
        "users/" + userId + "/videos/" + projectId + "/renders/" + renderId + "/output.mp4";
    String thumbnailKey =
        "users/" + userId + "/videos/" + projectId + "/renders/" + renderId + "/thumbnail.jpg";
    // The report is bound to exactly this output and re-checked against the delivered file: a
    // report written for a different render, or for a video that came out a different length than
    // the timeline, cannot authorize publishing it (REQ-VQ-09).
    RenderQualityCheck.Report deliveredReport =
        RenderQualityCheck.withRenderOutput(
            RenderQualityCheck.withMeasuredLoudness(qualityReport, result.integratedLoudness()),
            renderId.toString(),
            outputKey,
            result.durationSeconds(),
            expectedDurationSeconds);
    ObjectStoragePort.StoredObject stored = putFile(outputKey, result.outputFile(), "video/mp4");
    ObjectStoragePort.StoredObject storedThumbnail =
        putFile(thumbnailKey, result.thumbnailFile(), "image/jpeg");
    Instant finished = clock.instant();
    transactions.inTransaction(() -> {
      VideoRender locked =
          renderRepository
              .findByIdForUpdate(renderId)
              .orElseThrow(() ->
                  new RenderFailure("RENDER_NOT_FOUND", "The render attempt no longer exists."));
      VideoRender succeeded =
          locked
              .succeeded(
                  outputKey,
                  thumbnailKey,
                  "video/mp4",
                  stored.sizeBytes(),
                  result.durationSeconds(),
                  finished)
              .withQualityReport(deliveredReport.toMap());
      renderRepository.update(succeeded);
      projectRepository
          .findByIdForUpdate(projectId)
          .ifPresent(updated ->
              projectRepository.update(updated.withStatus(VideoProductionStatus.READY, finished)));
      auditPort.record(
          new AuditEntry(
              userId,
              locked.createdBy(),
              "VIDEO_RENDER_SUCCEEDED",
              "video_render",
              renderId.toString(),
              Map.of(
                  "projectId", projectId.toString(),
                  "version", locked.version(),
                  "sizeBytes", stored.sizeBytes(),
                  "thumbnailBytes", storedThumbnail.sizeBytes(),
                  "durationSeconds", result.durationSeconds().toPlainString(),
                  "timingSource", timingEstimated ? "ESTIMATED" : "WORD_TIMINGS",
                  "qualityStatus", deliveredReport.status().name(),
                  "qualityBlocking",
                      deliveredReport.blocking().stream()
                          .map(RenderQualityCheck.Finding::code)
                          .collect(java.util.stream.Collectors.joining(",")))));
    });
    jobService.complete(
        jobId,
        renderId,
        "Render v" + render.version() + " ready" + (timingEstimated ? " (timing estimated)" : ""));
  }

  private Path stageTrack(AssetSnapshot track, Path workDir, String name) {
    if (track == null) {
      return null;
    }
    MediaAssetVersion version = track.version();
    Path target =
        workDir.resolve(
            name + "." + MediaObjectKeys.extensionForContentType(version.contentType()));
    copyObject(version.objectKey(), target);
    return target;
  }

  private void copyObject(String objectKey, Path target) {
    try (InputStream input = storage.openStream(objectKey)) {
      Files.copy(input, target, StandardCopyOption.REPLACE_EXISTING);
    } catch (ObjectStorageException exception) {
      throw new RenderFailure(
          "STORAGE_UNAVAILABLE", "Could not read a source asset from object storage.");
    } catch (IOException exception) {
      throw new RenderFailure("RENDER_USER_ERROR", "Could not stage a render input file.");
    }
  }

  private static void writeFile(Path target, byte[] content) {
    try {
      Files.write(target, content);
    } catch (IOException exception) {
      throw new RenderFailure("RENDER_USER_ERROR", "Could not write a render overlay file.");
    }
  }

  private ObjectStoragePort.StoredObject putFile(String objectKey, Path file, String contentType) {
    try (InputStream input = Files.newInputStream(file)) {
      return storage.put(objectKey, input, Files.size(file), contentType);
    } catch (ObjectStorageException exception) {
      throw new RenderFailure("STORAGE_UNAVAILABLE", "Could not store the render output.");
    } catch (IOException exception) {
      throw new RenderFailure("RENDER_USER_ERROR", "Could not read the render output file.");
    }
  }

  private void markFailed(UUID jobId, UUID renderId, UUID projectId, UUID userId, String failure) {
    Instant now = clock.instant();
    String reason = truncate(failure, 500);
    transactions.inTransaction(() -> {
      VideoRender locked = renderRepository.findByIdForUpdate(renderId).orElse(null);
      if (locked == null || locked.status().isTerminal()) {
        return;
      }
      renderRepository.update(locked.failed(reason, now));
      projectRepository
          .findByIdForUpdate(projectId)
          .ifPresent(project -> {
            if (project.productionStatus() == VideoProductionStatus.RENDERING
                || project.productionStatus() == VideoProductionStatus.RENDER_QUEUED) {
              projectRepository.update(project.withStatus(VideoProductionStatus.FAILED, now));
            }
          });
      auditPort.record(
          new AuditEntry(
              userId,
              locked.createdBy(),
              "VIDEO_RENDER_FAILED",
              "video_render",
              renderId.toString(),
              Map.of("projectId", projectId.toString(), "reason", reason)));
    });
    jobService.fail(jobId, reason);
  }

  private void deleteWorkDir(Path workDir) {
    Path normalized = workDir.toAbsolutePath().normalize();
    if (!normalized.startsWith(workDirRoot) || !Files.exists(normalized)) {
      return;
    }
    try (Stream<Path> paths = Files.walk(normalized)) {
      paths
          .sorted(Comparator.reverseOrder())
          .forEach(path -> {
            try {
              Files.deleteIfExists(path);
            } catch (IOException ignored) {
              // Best-effort cleanup of the per-render scratch directory.
            }
          });
    } catch (IOException ignored) {
      // Best-effort cleanup of the per-render scratch directory.
    }
  }

  private static String safeMessage(Throwable throwable) {
    return safeMessage(throwable == null ? null : throwable.getMessage());
  }

  private static String safeMessage(String message) {
    if (message == null || message.isBlank()) {
      return "Render failed.";
    }
    String flattened = message.replaceAll("\\s+", " ").trim();
    return flattened.length() > 300 ? flattened.substring(0, 300) : flattened;
  }

  private static String truncate(String value, int max) {
    return value == null ? null : value.length() <= max ? value : value.substring(0, max);
  }
}
