package com.yippilo.studio.application.video;

import com.yippilo.studio.application.content.ScriptService;
import com.yippilo.studio.application.content.ScriptTextAnalyzer;
import com.yippilo.studio.application.content.port.ContentSeriesRepository;
import com.yippilo.studio.application.media.NarrationTimings;
import com.yippilo.studio.application.media.port.MediaAssetRepository;
import com.yippilo.studio.application.media.port.ObjectStorageException;
import com.yippilo.studio.application.media.port.ObjectStoragePort;
import com.yippilo.studio.application.shared.ApplicationException;
import com.yippilo.studio.application.shared.port.AuditEntry;
import com.yippilo.studio.application.shared.port.AuditPort;
import com.yippilo.studio.application.shared.port.IdGenerator;
import com.yippilo.studio.application.shared.port.TransactionRunner;
import com.yippilo.studio.application.video.port.QualityOverrideRepository;
import com.yippilo.studio.application.video.port.VideoProjectRepository;
import com.yippilo.studio.application.video.port.VideoRenderRepository;
import com.yippilo.studio.application.video.port.VideoSceneRepository;
import com.yippilo.studio.domain.content.AspectRatio;
import com.yippilo.studio.domain.content.Branding;
import com.yippilo.studio.domain.content.ContentSeries;
import com.yippilo.studio.domain.content.ScriptScene;
import com.yippilo.studio.domain.media.MediaAsset;
import com.yippilo.studio.domain.media.MediaKind;
import com.yippilo.studio.domain.video.CaptionStyleCatalog;
import com.yippilo.studio.domain.video.MotionEffect;
import com.yippilo.studio.domain.video.QualityOverride;
import com.yippilo.studio.domain.video.RenderStatus;
import com.yippilo.studio.domain.video.SubtitleStyle;
import com.yippilo.studio.domain.video.TransitionKind;
import com.yippilo.studio.domain.video.VideoProductionStatus;
import com.yippilo.studio.domain.video.VideoProject;
import com.yippilo.studio.domain.video.VideoRender;
import com.yippilo.studio.domain.video.VideoResolution;
import com.yippilo.studio.domain.video.VideoScene;
import com.yippilo.studio.domain.video.VisualType;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Video project and timeline manifest use cases (FR-VID-001..010, FR-VID-013..016). The scene
 * manifest is the rendering source of truth; every manifest/settings mutation bumps {@code
 * manifestRevision}, enforces user asset ownership, and requires the matching revision for
 * optimistic concurrency. Project creation is gated on script approval.
 */
public final class VideoProjectService {

  /** Project with its ordered scene manifest and immutable render history. */
  public record ProjectDetail(
      VideoProject project, List<VideoScene> scenes, List<VideoRender> renders) {}

  /** Create a project from an approved script (title defaults to the script title). */
  public record CreateVideoCommand(UUID scriptId, String title) {}

  /** Partial project settings update; track flags distinguish "set" from "clear". */
  public record UpdateSettingsCommand(
      String title,
      String aspectRatio,
      String resolution,
      Integer fps,
      String subtitleStyle,
      /** Named caption style id ({@code ""} resets to the default look; {@code null} keeps it). */
      String captionStyle,
      Boolean brandWatermark,
      UUID musicTrackId,
      boolean clearMusicTrack,
      UUID narrationTrackId,
      boolean clearNarrationTrack,
      Boolean brandingEnabled,
      String brandName,
      UUID brandLogoAssetId,
      /** Open with the two-second welcome frame instead of story-first; null keeps the current. */
      Boolean brandIntroEnabled) {}

  /** One scene entry of a full manifest replacement. */
  public record ManifestSceneCommand(
      UUID id,
      BigDecimal durationSeconds,
      String visualType,
      UUID assetId,
      String motionEffect,
      String transition,
      String narration,
      String subtitle) {}

  /** Full scene manifest replacement guarded by {@code revision}. */
  public record UpdateManifestCommand(
      Integer revision,
      String aspectRatio,
      String resolution,
      Integer fps,
      List<ManifestSceneCommand> scenes) {}

  public record AddSceneCommand(UUID assetId, BigDecimal durationSeconds, String subtitle) {}

  public record UpdateSceneCommand(
      BigDecimal durationSeconds,
      UUID assetId,
      String motionEffect,
      String transition,
      String narration,
      String subtitle) {}

  private static final BigDecimal DEFAULT_ADDED_SCENE_DURATION = new BigDecimal("6.00");

  private final VideoProjectRepository projectRepository;
  private final VideoSceneRepository sceneRepository;
  private final VideoRenderRepository renderRepository;
  private final ScriptService scriptService;
  private final ContentSeriesRepository seriesRepository;
  private final MediaAssetRepository assetRepository;
  private final ObjectStoragePort storage;
  private final AuditPort auditPort;
  private final TransactionRunner transactions;
  private final IdGenerator idGenerator;
  private final Clock clock;
  private final QualityOverrideRepository qualityOverrides;
  private final RenderQualityGate qualityGate;

  public VideoProjectService(
      VideoProjectRepository projectRepository,
      VideoSceneRepository sceneRepository,
      VideoRenderRepository renderRepository,
      ScriptService scriptService,
      ContentSeriesRepository seriesRepository,
      MediaAssetRepository assetRepository,
      ObjectStoragePort storage,
      AuditPort auditPort,
      TransactionRunner transactions,
      IdGenerator idGenerator,
      Clock clock,
      QualityOverrideRepository qualityOverrides,
      RenderQualityGate qualityGate) {
    this.projectRepository = projectRepository;
    this.sceneRepository = sceneRepository;
    this.renderRepository = renderRepository;
    this.scriptService = scriptService;
    this.seriesRepository = seriesRepository;
    this.assetRepository = assetRepository;
    this.storage = storage;
    this.auditPort = auditPort;
    this.transactions = transactions;
    this.idGenerator = idGenerator;
    this.clock = clock;
    this.qualityOverrides = qualityOverrides;
    this.qualityGate = qualityGate == null ? RenderQualityGate.reportOnly() : qualityGate;
  }

  /**
   * Records an audited, owner-authorized override of the publication quality gate for one finished
   * render (P3.3, REQ-VQ-09). It is bound to that render attempt and stores the codes it overrode,
   * so the record shows a named human chose to publish a held video — it never pretends the checks
   * passed. Only a render the gate actually holds can be overridden, and a render can carry one
   * override.
   */
  public QualityOverride overrideQualityGate(
      UUID actorUserId, UUID userId, UUID projectId, UUID renderId, String reason) {
    VideoAccess.requireOwner(userId, actorUserId);
    VideoProject project = VideoAccess.requireProject(projectRepository, userId, projectId);
    VideoRender render = VideoAccess.requireRender(renderRepository, projectId, renderId);
    if (render.status() != RenderStatus.SUCCEEDED) {
      throw ApplicationException.conflict(
          "QUALITY_OVERRIDE_NOT_APPLICABLE",
          "Only a finished render can be overridden (this one is " + render.status() + ").");
    }
    RenderQualityGate.Decision decision = qualityGate.check(render);
    if (!decision.holding()) {
      throw ApplicationException.conflict(
          "QUALITY_OVERRIDE_NOT_NEEDED", "The quality gate did not hold this render.");
    }
    if (qualityOverrides.findByRenderId(renderId).isPresent()) {
      throw ApplicationException.conflict(
          "QUALITY_OVERRIDE_EXISTS", "This render has already been overridden.");
    }
    QualityOverride override;
    try {
      override =
          new QualityOverride(
              idGenerator.nextId(),
              userId,
              project.id(),
              renderId,
              String.valueOf(render.qualityReport().getOrDefault("checkVersion", "")),
              RenderQualityGate.holdingCodes(render.qualityReport()),
              reason,
              actorUserId,
              clock.instant());
    } catch (IllegalArgumentException exception) {
      throw ApplicationException.validation("INVALID_QUALITY_OVERRIDE", exception.getMessage());
    }
    transactions.inTransaction(() -> {
      qualityOverrides.insert(override);
      auditPort.record(
          new AuditEntry(
              userId,
              actorUserId,
              "QUALITY_GATE_OVERRIDDEN",
              "video_render",
              renderId.toString(),
              Map.of(
                  "projectId", projectId.toString(),
                  "blockingCodes", override.blockingCodes(),
                  "reason", override.reason())));
      return override;
    });
    return override;
  }

  public List<ProjectDetail> list(UUID actorUserId, UUID userId) {
    VideoAccess.requireOwner(userId, actorUserId);
    return projectRepository.listByUser(userId).stream().map(this::detail).toList();
  }

  public ProjectDetail get(UUID actorUserId, UUID userId, UUID projectId) {
    VideoAccess.requireOwner(userId, actorUserId);
    return detail(VideoAccess.requireProject(projectRepository, userId, projectId));
  }

  /**
   * Publish quality gate report for a project manifest (FR-VID-015): caption sync, caption text,
   * visual pacing, image orientation, image brightness and audio presence. Used by the automation
   * workflow before it renders (so a failing video stops at {@code VIDEO_APPROVAL}) and stored on
   * every render attempt by the render executor.
   */
  public RenderQualityCheck.Report qualityReport(UUID actorUserId, UUID userId, UUID projectId) {
    VideoAccess.requireOwner(userId, actorUserId);
    VideoProject project = VideoAccess.requireProject(projectRepository, userId, projectId);
    List<VideoScene> scenes = sceneRepository.listByProject(projectId);
    List<RenderQualityCheck.Scene> gateScenes = new ArrayList<>(scenes.size());
    for (VideoScene scene : scenes) {
      Integer imageWidth = null;
      Integer imageHeight = null;
      Double meanLuma = null;
      if (scene.assetId() != null) {
        MediaAsset asset =
            assetRepository
                .findById(scene.assetId())
                .filter(candidate -> candidate.userId().equals(userId))
                .orElse(null);
        if (asset != null) {
          imageWidth = asset.width();
          imageHeight = asset.height();
          Map<String, Object> metadata =
              assetRepository
                  .findVersion(asset.id(), asset.currentVersion())
                  .map(version -> version.metadata())
                  .orElse(Map.of());
          Object luma = metadata.get("meanLuma");
          if (luma instanceof Number number) {
            meanLuma = number.doubleValue();
          }
        }
      }
      gateScenes.add(
          new RenderQualityCheck.Scene(
              scene.sceneNumber(),
              scene.durationSeconds(),
              scene.narration(),
              scene.subtitle(),
              imageWidth,
              imageHeight,
              meanLuma,
              null,
              scene.assetId() == null ? null : scene.assetId().toString()));
    }
    boolean narrationPresent = project.narrationTrackId() != null;
    boolean timingEstimated = true;
    String timingIssue = null;
    if (narrationPresent) {
      Map<String, Object> narrationMetadata =
          assetRepository
              .findById(project.narrationTrackId())
              .filter(asset -> asset.userId().equals(userId))
              .flatMap(asset -> assetRepository.findVersion(asset.id(), asset.currentVersion()))
              .map(version -> version.metadata())
              .orElse(Map.of());
      timingEstimated = !RenderQualityCheck.hasWordTimings(narrationMetadata);
      timingIssue = NarrationTimings.issue(narrationMetadata);
    }
    return RenderQualityCheck.evaluate(
        project.aspectRatio(), gateScenes, narrationPresent, timingEstimated, null, timingIssue);
  }

  /** Creates a video project and initial scene manifest from an approved script (FR-VID-001). */
  public ProjectDetail createFromScript(UUID actorUserId, UUID userId, CreateVideoCommand command) {
    VideoAccess.requireOwner(userId, actorUserId);
    if (command.scriptId() == null) {
      throw ApplicationException.validation("INVALID_SCRIPT", "scriptId is required.");
    }
    ScriptService.ScriptDetail scriptDetail =
        scriptService.requireApproved(actorUserId, userId, command.scriptId());
    if (scriptDetail.scenes() == null || scriptDetail.scenes().isEmpty()) {
      throw ApplicationException.validation(
          "SCRIPT_HAS_NO_SCENES", "The script produced no scenes to build a video project.");
    }
    String title =
        command.title() == null || command.title().isBlank()
            ? scriptDetail.script().title()
            : command.title().trim();
    ContentSeries series =
        scriptDetail.script().seriesId() == null
            ? null
            : seriesRepository
                .findById(scriptDetail.script().seriesId())
                .filter(candidate -> candidate.userId().equals(userId))
                .orElse(null);
    AspectRatio aspectRatio = series == null ? AspectRatio.PORTRAIT : series.aspectRatio();
    // A project created from a script inherits its series' journey caption style (if any), so the
    // burn-in look is right even when the project is rendered outside the automation workflow.
    String captionStyle = series == null ? "" : series.captionStyle();
    SubtitleStyle subtitleStyle =
        CaptionStyleCatalog.resolve(captionStyle, SubtitleStyle.CAPTION_BLOCK).wordByWord()
            ? SubtitleStyle.WORD_BY_WORD
            : SubtitleStyle.CAPTION_BLOCK;
    Instant now = clock.instant();
    UUID projectId = idGenerator.nextId();
    VideoProject project;
    try {
      project =
          new VideoProject(
              projectId,
              userId,
              scriptDetail.script().seriesId(),
              scriptDetail.script().id(),
              title,
              VideoProductionStatus.DRAFT,
              aspectRatio,
              VideoResolution.P1080,
              30,
              1,
              null,
              null,
              subtitleStyle,
              captionStyle,
              false,
              actorUserId,
              now,
              now,
              series == null ? Branding.NONE : series.branding());
    } catch (IllegalArgumentException exception) {
      throw ApplicationException.validation("INVALID_VIDEO", exception.getMessage());
    }
    List<VideoScene> scenes = new ArrayList<>();
    int index = 0;
    for (ScriptScene scriptScene : scriptDetail.scenes()) {
      index++;
      scenes.add(sceneFromScript(projectId, index, scriptScene, now));
    }
    return transactions.inTransaction(() -> {
      projectRepository.insert(project);
      for (VideoScene scene : scenes) {
        sceneRepository.insert(scene);
      }
      auditPort.record(
          new AuditEntry(
              userId,
              actorUserId,
              "VIDEO_PROJECT_CREATED",
              "video_project",
              projectId.toString(),
              Map.of(
                  "scriptId", scriptDetail.script().id().toString(),
                  "scenes", scenes.size(),
                  "aspectRatio", aspectRatio.value())));
      return new ProjectDetail(project, scenes, List.of());
    });
  }

  private VideoScene sceneFromScript(
      UUID projectId, int sceneNumber, ScriptScene scriptScene, Instant now) {
    BigDecimal duration =
        BigDecimal.valueOf(Math.max(1, Math.min(600, scriptScene.durationSeconds())));
    try {
      return new VideoScene(
          idGenerator.nextId(),
          projectId,
          sceneNumber,
          VisualType.IMAGE,
          null,
          duration,
          defaultMotion(sceneNumber),
          defaultTransition(sceneNumber),
          scriptScene.narration(),
          ScriptTextAnalyzer.captionFor(scriptScene.narration()),
          now,
          now);
    } catch (IllegalArgumentException exception) {
      throw ApplicationException.validation("INVALID_SCENE", exception.getMessage());
    }
  }

  /**
   * Motion cycles through zoom-in, pan, zoom-out and pan-back so consecutive shots never move the
   * same way; scenes cut hard into each other and only every fourth cut is a short cross-fade as an
   * accent. Both are editable per scene in the editor.
   */
  private static MotionEffect defaultMotion(int sceneNumber) {
    return switch ((sceneNumber - 1) % 4) {
      case 0 -> MotionEffect.SLOW_ZOOM_IN;
      case 1 -> MotionEffect.PAN_RIGHT;
      case 2 -> MotionEffect.SLOW_ZOOM_OUT;
      default -> MotionEffect.PAN_LEFT;
    };
  }

  /** Mostly hard cuts, with a cross-fade every fourth scene as an accent transition. */
  private static TransitionKind defaultTransition(int sceneNumber) {
    return sceneNumber > 1 && sceneNumber % 4 == 0 ? TransitionKind.FADE : TransitionKind.CUT;
  }

  private ProjectDetail detail(VideoProject project) {
    return new ProjectDetail(
        project,
        sceneRepository.listByProject(project.id()),
        renderRepository.listByProject(project.id()));
  }

  public ProjectDetail updateSettings(
      UUID actorUserId, UUID userId, UUID projectId, UpdateSettingsCommand command) {
    VideoAccess.requireOwner(userId, actorUserId);
    Instant now = clock.instant();
    return transactions.inTransaction(() -> {
      VideoProject project = requireProjectForUpdate(userId, projectId);
      String title = project.title();
      if (command.title() != null) {
        if (command.title().isBlank()) {
          throw ApplicationException.validation("INVALID_TITLE", "title must not be blank.");
        }
        title = command.title().trim();
      }
      AspectRatio aspectRatio =
          command.aspectRatio() == null
              ? project.aspectRatio()
              : parseAspectRatio(command.aspectRatio());
      VideoResolution resolution =
          command.resolution() == null
              ? project.resolution()
              : parseResolution(command.resolution());
      int fps = command.fps() == null ? project.fps() : parseFps(command.fps());
      SubtitleStyle subtitleStyle =
          command.subtitleStyle() == null
              ? project.subtitleStyle()
              : parseSubtitleStyle(command.subtitleStyle());
      String captionStyle =
          command.captionStyle() == null
              ? project.captionStyle()
              : parseCaptionStyle(command.captionStyle());
      boolean watermark =
          command.brandWatermark() == null ? project.brandWatermark() : command.brandWatermark();
      UUID musicTrackId = project.musicTrackId();
      if (command.clearMusicTrack()) {
        musicTrackId = null;
      } else if (command.musicTrackId() != null) {
        musicTrackId =
            VideoManifestSupport.requireTrackAsset(
                    assetRepository,
                    userId,
                    command.musicTrackId(),
                    "musicTrackId",
                    List.of(MediaKind.MUSIC, MediaKind.AUDIO))
                .id();
      }
      UUID narrationTrackId = project.narrationTrackId();
      if (command.clearNarrationTrack()) {
        narrationTrackId = null;
      } else if (command.narrationTrackId() != null) {
        narrationTrackId =
            VideoManifestSupport.requireTrackAsset(
                    assetRepository,
                    userId,
                    command.narrationTrackId(),
                    "narrationTrackId",
                    List.of(MediaKind.AUDIO))
                .id();
      }
      VideoProject updated;
      try {
        Branding branding =
            project
                .branding()
                .with(
                    command.brandingEnabled(),
                    command.brandName(),
                    command.brandLogoAssetId(),
                    command.brandIntroEnabled());
        updated =
            new VideoProject(
                project.id(),
                project.userId(),
                project.seriesId(),
                project.scriptId(),
                title,
                project.productionStatus(),
                aspectRatio,
                resolution,
                fps,
                project.manifestRevision() + 1,
                musicTrackId,
                narrationTrackId,
                subtitleStyle,
                captionStyle,
                watermark,
                project.createdBy(),
                project.createdAt(),
                now,
                branding);
      } catch (IllegalArgumentException exception) {
        throw ApplicationException.validation("INVALID_VIDEO", exception.getMessage());
      }
      projectRepository.update(updated);
      auditPort.record(
          new AuditEntry(
              userId,
              actorUserId,
              "VIDEO_SETTINGS_UPDATED",
              "video_project",
              projectId.toString(),
              Map.of(
                  "revision", updated.manifestRevision(),
                  "resolution", resolution.label(),
                  "aspectRatio", aspectRatio.value(),
                  "fps", fps)));
      return detail(updated);
    });
  }

  /** Replaces the scene manifest under optimistic revision control (rendering source of truth). */
  public ProjectDetail updateManifest(
      UUID actorUserId, UUID userId, UUID projectId, UpdateManifestCommand command) {
    VideoAccess.requireOwner(userId, actorUserId);
    if (command.revision() == null) {
      throw ApplicationException.validation(
          "INVALID_MANIFEST_REVISION", "The manifest revision is required.");
    }
    if (command.scenes() == null || command.scenes().isEmpty()) {
      throw ApplicationException.validation(
          "TIMELINE_REQUIRES_SCENE", "A timeline must keep at least one scene.");
    }
    Instant now = clock.instant();
    return transactions.inTransaction(() -> {
      VideoProject project = requireProjectForUpdate(userId, projectId);
      if (command.revision() != project.manifestRevision()) {
        throw ApplicationException.conflict(
            "MANIFEST_REVISION_CONFLICT",
            "The manifest changed (current revision "
                + project.manifestRevision()
                + "); reload and retry.");
      }
      List<VideoScene> existing = sceneRepository.listByProject(projectId);
      Map<UUID, VideoScene> byId = new HashMap<>();
      for (VideoScene scene : existing) {
        byId.put(scene.id(), scene);
      }
      List<VideoScene> next = new ArrayList<>();
      Set<UUID> seen = new HashSet<>();
      int number = 0;
      for (ManifestSceneCommand item : command.scenes()) {
        number++;
        if (item == null || item.id() == null) {
          throw ApplicationException.validation(
              "INVALID_SCENE", "Each manifest scene needs its scene id.");
        }
        if (!seen.add(item.id())) {
          throw ApplicationException.validation(
              "DUPLICATE_SCENE", "A scene appears more than once in the manifest.");
        }
        VideoScene current = byId.get(item.id());
        if (current == null) {
          throw ApplicationException.notFound(
              "SCENE_NOT_FOUND", "Scene does not belong to this project.");
        }
        next.add(applyManifestItem(userId, projectId, current, number, item, now));
      }
      for (VideoScene scene : existing) {
        if (!seen.contains(scene.id())) {
          sceneRepository.deleteById(scene.id());
        }
      }
      // Two-phase renumber: move surviving scenes to temporary numbers first so reorders never
      // collide with the unique (project_id, scene_number) index.
      for (VideoScene scene : existing) {
        if (seen.contains(scene.id())) {
          sceneRepository.update(scene.withSceneNumber(scene.sceneNumber() + 1000, now));
        }
      }
      for (VideoScene scene : next) {
        sceneRepository.update(scene);
      }
      AspectRatio aspectRatio =
          command.aspectRatio() == null
              ? project.aspectRatio()
              : parseAspectRatio(command.aspectRatio());
      VideoResolution resolution =
          command.resolution() == null
              ? project.resolution()
              : parseResolution(command.resolution());
      int fps = command.fps() == null ? project.fps() : parseFps(command.fps());
      VideoProject updated;
      try {
        updated =
            new VideoProject(
                project.id(),
                project.userId(),
                project.seriesId(),
                project.scriptId(),
                project.title(),
                project.productionStatus(),
                aspectRatio,
                resolution,
                fps,
                project.manifestRevision() + 1,
                project.musicTrackId(),
                project.narrationTrackId(),
                project.subtitleStyle(),
                project.captionStyle(),
                project.brandWatermark(),
                project.createdBy(),
                project.createdAt(),
                now);
      } catch (IllegalArgumentException exception) {
        throw ApplicationException.validation("INVALID_VIDEO", exception.getMessage());
      }
      projectRepository.update(updated);
      auditPort.record(
          new AuditEntry(
              userId,
              actorUserId,
              "VIDEO_MANIFEST_UPDATED",
              "video_project",
              projectId.toString(),
              Map.of("revision", updated.manifestRevision(), "scenes", next.size())));
      return detail(updated);
    });
  }

  private VideoScene applyManifestItem(
      UUID userId,
      UUID projectId,
      VideoScene current,
      int sceneNumber,
      ManifestSceneCommand item,
      Instant now) {
    BigDecimal duration =
        item.durationSeconds() == null ? current.durationSeconds() : item.durationSeconds();
    UUID assetId = current.assetId();
    VisualType visualType = current.visualType();
    if (item.assetId() != null) {
      MediaAsset asset =
          VideoManifestSupport.requireUserAsset(assetRepository, userId, item.assetId());
      visualType = VideoManifestSupport.visualTypeFor(asset);
      assetId = asset.id();
    } else if (item.visualType() != null) {
      visualType = parseVisualType(item.visualType());
    }
    MotionEffect motion =
        item.motionEffect() == null ? current.motionEffect() : parseMotion(item.motionEffect());
    TransitionKind transition =
        item.transition() == null ? current.transition() : parseTransition(item.transition());
    String narration = item.narration() == null ? current.narration() : item.narration();
    String subtitle = item.subtitle() == null ? current.subtitle() : item.subtitle();
    try {
      return new VideoScene(
          current.id(),
          projectId,
          sceneNumber,
          visualType,
          assetId,
          duration,
          motion,
          transition,
          narration,
          subtitle,
          current.createdAt(),
          now);
    } catch (IllegalArgumentException exception) {
      throw ApplicationException.validation("INVALID_SCENE", exception.getMessage());
    }
  }

  /** Appends a scene built from an owned IMAGE/VIDEO_CLIP asset (FR-VID-002/010). */
  public ProjectDetail addScene(
      UUID actorUserId, UUID userId, UUID projectId, AddSceneCommand command) {
    VideoAccess.requireOwner(userId, actorUserId);
    Instant now = clock.instant();
    return transactions.inTransaction(() -> {
      VideoProject project = requireProjectForUpdate(userId, projectId);
      MediaAsset asset =
          VideoManifestSupport.requireUserAsset(assetRepository, userId, command.assetId());
      VisualType visualType = VideoManifestSupport.visualTypeFor(asset);
      BigDecimal duration =
          command.durationSeconds() == null
              ? DEFAULT_ADDED_SCENE_DURATION
              : command.durationSeconds();
      int sceneNumber = sceneRepository.maxSceneNumber(projectId) + 1;
      VideoScene scene;
      try {
        scene =
            new VideoScene(
                idGenerator.nextId(),
                projectId,
                sceneNumber,
                visualType,
                asset.id(),
                duration,
                defaultMotion(sceneNumber),
                defaultTransition(sceneNumber),
                "",
                command.subtitle() == null ? "" : command.subtitle(),
                now,
                now);
      } catch (IllegalArgumentException exception) {
        throw ApplicationException.validation("INVALID_SCENE", exception.getMessage());
      }
      sceneRepository.insert(scene);
      VideoProject updated = bumpRevision(project, now);
      projectRepository.update(updated);
      auditPort.record(
          new AuditEntry(
              userId,
              actorUserId,
              "VIDEO_SCENE_ADDED",
              "video_scene",
              scene.id().toString(),
              Map.of(
                  "projectId", projectId.toString(),
                  "sceneNumber", sceneNumber,
                  "revision", updated.manifestRevision())));
      return detail(updated);
    });
  }

  /** Edits a single scene: duration, asset replacement, motion, transition, narration, subtitle. */
  public ProjectDetail updateScene(
      UUID actorUserId, UUID userId, UUID projectId, UUID sceneId, UpdateSceneCommand command) {
    VideoAccess.requireOwner(userId, actorUserId);
    Instant now = clock.instant();
    return transactions.inTransaction(() -> {
      VideoProject project = requireProjectForUpdate(userId, projectId);
      VideoScene current = requireScene(projectId, sceneId);
      BigDecimal duration =
          command.durationSeconds() == null ? current.durationSeconds() : command.durationSeconds();
      UUID assetId = current.assetId();
      VisualType visualType = current.visualType();
      if (command.assetId() != null) {
        MediaAsset asset =
            VideoManifestSupport.requireUserAsset(assetRepository, userId, command.assetId());
        visualType = VideoManifestSupport.visualTypeFor(asset);
        assetId = asset.id();
      }
      MotionEffect motion =
          command.motionEffect() == null
              ? current.motionEffect()
              : parseMotion(command.motionEffect());
      TransitionKind transition =
          command.transition() == null
              ? current.transition()
              : parseTransition(command.transition());
      String narration = command.narration() == null ? current.narration() : command.narration();
      String subtitle = command.subtitle() == null ? current.subtitle() : command.subtitle();
      VideoScene updatedScene;
      try {
        updatedScene =
            new VideoScene(
                current.id(),
                projectId,
                current.sceneNumber(),
                visualType,
                assetId,
                duration,
                motion,
                transition,
                narration,
                subtitle,
                current.createdAt(),
                now);
      } catch (IllegalArgumentException exception) {
        throw ApplicationException.validation("INVALID_SCENE", exception.getMessage());
      }
      sceneRepository.update(updatedScene);
      VideoProject updated = bumpRevision(project, now);
      projectRepository.update(updated);
      auditPort.record(
          new AuditEntry(
              userId,
              actorUserId,
              "VIDEO_SCENE_UPDATED",
              "video_scene",
              sceneId.toString(),
              Map.of(
                  "projectId", projectId.toString(),
                  "sceneNumber", updatedScene.sceneNumber(),
                  "revision", updated.manifestRevision())));
      return detail(updated);
    });
  }

  /**
   * Removes a scene; a timeline always keeps at least one scene, remaining scenes are renumbered.
   */
  public ProjectDetail removeScene(UUID actorUserId, UUID userId, UUID projectId, UUID sceneId) {
    VideoAccess.requireOwner(userId, actorUserId);
    Instant now = clock.instant();
    return transactions.inTransaction(() -> {
      VideoProject project = requireProjectForUpdate(userId, projectId);
      List<VideoScene> scenes = sceneRepository.listByProject(projectId);
      VideoScene target = requireScene(projectId, sceneId);
      if (scenes.size() <= 1) {
        throw ApplicationException.conflict(
            "TIMELINE_REQUIRES_SCENE", "A timeline must keep at least one scene.");
      }
      sceneRepository.deleteById(target.id());
      int number = 0;
      for (VideoScene scene : scenes) {
        if (scene.id().equals(target.id())) {
          continue;
        }
        number++;
        if (scene.sceneNumber() != number) {
          sceneRepository.update(scene.withSceneNumber(number, now));
        }
      }
      VideoProject updated = bumpRevision(project, now);
      projectRepository.update(updated);
      auditPort.record(
          new AuditEntry(
              userId,
              actorUserId,
              "VIDEO_SCENE_REMOVED",
              "video_scene",
              sceneId.toString(),
              Map.of(
                  "projectId", projectId.toString(),
                  "sceneNumber", target.sceneNumber(),
                  "revision", updated.manifestRevision())));
      return detail(updated);
    });
  }

  /** Reorders the manifest; {@code sceneIds} must be an exact permutation of the current scenes. */
  public ProjectDetail reorderScenes(
      UUID actorUserId, UUID userId, UUID projectId, List<UUID> sceneIds) {
    VideoAccess.requireOwner(userId, actorUserId);
    Instant now = clock.instant();
    return transactions.inTransaction(() -> {
      VideoProject project = requireProjectForUpdate(userId, projectId);
      List<VideoScene> scenes = sceneRepository.listByProject(projectId);
      List<UUID> requested = sceneIds == null ? List.of() : sceneIds;
      Set<UUID> existingIds = new HashSet<>();
      for (VideoScene scene : scenes) {
        existingIds.add(scene.id());
      }
      Set<UUID> requestedIds = new HashSet<>(requested);
      if (requested.size() != scenes.size()
          || requestedIds.size() != requested.size()
          || !existingIds.equals(requestedIds)) {
        throw ApplicationException.validation(
            "INVALID_SCENE_ORDER", "sceneIds must list every current scene exactly once.");
      }
      Map<UUID, VideoScene> byId = new HashMap<>();
      for (VideoScene scene : scenes) {
        byId.put(scene.id(), scene);
      }
      // Two-phase renumber: move every scene to a temporary number before assigning the final
      // order so a swap can never collide with the unique (project_id, scene_number) index.
      for (VideoScene scene : scenes) {
        sceneRepository.update(scene.withSceneNumber(scene.sceneNumber() + 1000, now));
      }
      int number = 0;
      for (UUID sceneId : requested) {
        number++;
        sceneRepository.update(byId.get(sceneId).withSceneNumber(number, now));
      }
      VideoProject updated = bumpRevision(project, now);
      projectRepository.update(updated);
      auditPort.record(
          new AuditEntry(
              userId,
              actorUserId,
              "VIDEO_SCENES_REORDERED",
              "video_project",
              projectId.toString(),
              Map.of("revision", updated.manifestRevision(), "scenes", scenes.size())));
      return detail(updated);
    });
  }

  /** Deletes a video project (ADMIN) and its stored render outputs/thumbnails. */
  public void deleteProject(UUID actorUserId, UUID userId, UUID projectId) {
    VideoAccess.requireOwner(userId, actorUserId);
    VideoProject project = VideoAccess.requireProject(projectRepository, userId, projectId);
    List<VideoRender> renders = renderRepository.listByProject(project.id());
    for (VideoRender render : renders) {
      deleteObject(render.outputObjectKey());
      deleteObject(render.thumbnailObjectKey());
    }
    transactions.inTransaction(() -> {
      projectRepository.deleteById(project.id());
      auditPort.record(
          new AuditEntry(
              userId,
              actorUserId,
              "VIDEO_PROJECT_DELETED",
              "video_project",
              project.id().toString(),
              Map.of("renders", renders.size())));
    });
  }

  private void deleteObject(String objectKey) {
    if (objectKey == null || objectKey.isBlank()) {
      return;
    }
    try {
      storage.delete(objectKey);
    } catch (ObjectStorageException exception) {
      throw ApplicationException.serviceUnavailable(
          "STORAGE_UNAVAILABLE",
          "Object storage is unavailable; the video project was not deleted.");
    }
  }

  private VideoProject requireProjectForUpdate(UUID userId, UUID projectId) {
    return projectRepository
        .findByIdForUpdate(projectId)
        .filter(candidate -> candidate.userId().equals(userId))
        .orElseThrow(() ->
            ApplicationException.notFound("VIDEO_PROJECT_NOT_FOUND", "Video project not found."));
  }

  private VideoScene requireScene(UUID projectId, UUID sceneId) {
    return sceneRepository
        .findById(sceneId)
        .filter(candidate -> candidate.projectId().equals(projectId))
        .orElseThrow(() -> ApplicationException.notFound("SCENE_NOT_FOUND", "Scene not found."));
  }

  private VideoProject bumpRevision(VideoProject project, Instant now) {
    return project.withRevision(project.manifestRevision() + 1, now);
  }

  private static AspectRatio parseAspectRatio(String value) {
    try {
      return AspectRatio.parse(value);
    } catch (IllegalArgumentException exception) {
      throw ApplicationException.validation("INVALID_ASPECT_RATIO", exception.getMessage());
    }
  }

  private static VideoResolution parseResolution(String value) {
    try {
      return VideoResolution.parse(value);
    } catch (IllegalArgumentException exception) {
      throw ApplicationException.validation("INVALID_RESOLUTION", exception.getMessage());
    }
  }

  private static int parseFps(int fps) {
    if (fps != 24 && fps != 30) {
      throw ApplicationException.validation("INVALID_FPS", "fps must be 24 or 30.");
    }
    return fps;
  }

  private static SubtitleStyle parseSubtitleStyle(String value) {
    return SubtitleStyle.parse(value)
        .orElseThrow(() ->
            ApplicationException.validation(
                "INVALID_SUBTITLE_STYLE", "subtitleStyle must be CAPTION_BLOCK or WORD_BY_WORD."));
  }

  /**
   * Blank clears the named caption style (back to the subtitle-style look); otherwise a known id.
   */
  private static String parseCaptionStyle(String value) {
    if (value == null || value.isBlank()) {
      return "";
    }
    return CaptionStyleCatalog.find(value)
        .map(CaptionStyleCatalog.CaptionStyleSpec::id)
        .orElseThrow(() ->
            ApplicationException.validation(
                "INVALID_CAPTION_STYLE", "captionStyle is not a known caption style."));
  }

  private static MotionEffect parseMotion(String value) {
    return MotionEffect.parse(value)
        .orElseThrow(() ->
            ApplicationException.validation(
                "INVALID_MOTION_EFFECT",
                "motionEffect must be NONE, SLOW_ZOOM_IN, SLOW_ZOOM_OUT, PAN_LEFT or"
                    + " PAN_RIGHT."));
  }

  private static TransitionKind parseTransition(String value) {
    return TransitionKind.parse(value)
        .orElseThrow(() ->
            ApplicationException.validation(
                "INVALID_TRANSITION", "transition must be CUT, FADE or WIPE."));
  }

  private static VisualType parseVisualType(String value) {
    return VisualType.parse(value)
        .orElseThrow(() ->
            ApplicationException.validation(
                "INVALID_VISUAL_TYPE", "visualType must be IMAGE or VIDEO."));
  }
}
