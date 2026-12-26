package com.yippilo.studio.application.media;

import com.yippilo.studio.application.media.port.MalwareScanPort;
import com.yippilo.studio.application.media.port.MediaAssetRepository;
import com.yippilo.studio.application.media.port.ObjectStorageException;
import com.yippilo.studio.application.media.port.ObjectStoragePort;
import com.yippilo.studio.application.shared.ApplicationException;
import com.yippilo.studio.application.shared.port.AuditEntry;
import com.yippilo.studio.application.shared.port.AuditPort;
import com.yippilo.studio.application.shared.port.IdGenerator;
import com.yippilo.studio.application.shared.port.TransactionRunner;
import com.yippilo.studio.application.workspace.WorkspaceService;
import com.yippilo.studio.domain.media.AssetSource;
import com.yippilo.studio.domain.media.MediaAsset;
import com.yippilo.studio.domain.media.MediaAssetVersion;
import com.yippilo.studio.domain.media.MediaKind;
import com.yippilo.studio.domain.provider.CostType;
import com.yippilo.studio.domain.shared.PageResult;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.SequenceInputStream;
import java.math.BigDecimal;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Media library use cases: validated uploads to object storage with provenance (FR-MEDIA-004/011),
 * listing/filtering, immutable version history (FR-MEDIA-010), short-lived signed downloads and
 * ADMIN-only deletion with object cleanup. Only metadata is stored in PostgreSQL.
 */
public final class MediaAssetService {

  /** Command for a validated external upload (FR-MEDIA-004). */
  public record UploadCommand(
      String fileName,
      String declaredContentType,
      String requestedKind,
      String label,
      String license,
      String attribution,
      long sizeBytes,
      InputStream content) {}

  /** Authorised download descriptor: short-lived signed URL and the version it points at. */
  public record DownloadLink(
      URI uri, Instant expiresAt, MediaAsset asset, MediaAssetVersion version) {}

  private static final int MAX_PAGE_SIZE = 200;

  private final MediaAssetRepository assetRepository;
  private final ObjectStoragePort storage;
  private final MalwareScanPort malwareScanner;
  private final MediaContentPolicy contentPolicy;
  private final WorkspaceService workspaceService;
  private final AuditPort auditPort;
  private final TransactionRunner transactions;
  private final IdGenerator idGenerator;
  private final Clock clock;
  private final Duration signedUrlTtl;

  public MediaAssetService(
      MediaAssetRepository assetRepository,
      ObjectStoragePort storage,
      MalwareScanPort malwareScanner,
      MediaContentPolicy contentPolicy,
      WorkspaceService workspaceService,
      AuditPort auditPort,
      TransactionRunner transactions,
      IdGenerator idGenerator,
      Clock clock,
      Duration signedUrlTtl) {
    this.assetRepository = assetRepository;
    this.storage = storage;
    this.malwareScanner = malwareScanner;
    this.contentPolicy = contentPolicy;
    this.workspaceService = workspaceService;
    this.auditPort = auditPort;
    this.transactions = transactions;
    this.idGenerator = idGenerator;
    this.clock = clock;
    this.signedUrlTtl = signedUrlTtl;
  }

  public PageResult<MediaAsset> list(
      UUID actorUserId,
      UUID workspaceId,
      String kind,
      UUID seriesId,
      UUID scriptId,
      String query,
      int page,
      int size) {
    MediaAccess.requireMember(workspaceService, workspaceId, actorUserId);
    MediaKind parsedKind = null;
    if (kind != null && !kind.isBlank()) {
      parsedKind =
          MediaKind.parse(kind)
              .orElseThrow(() ->
                  ApplicationException.validation(
                      "INVALID_MEDIA_KIND",
                      "Kind must be IMAGE, VIDEO_CLIP, AUDIO, MUSIC or SUBTITLE."));
    }
    String normalizedQuery = query == null || query.isBlank() ? null : query.trim();
    return assetRepository.listByWorkspace(
        workspaceId,
        parsedKind,
        seriesId,
        scriptId,
        normalizedQuery,
        Math.max(0, page),
        Math.min(Math.max(1, size), MAX_PAGE_SIZE));
  }

  public MediaAsset get(UUID actorUserId, UUID workspaceId, UUID assetId) {
    MediaAccess.requireMember(workspaceService, workspaceId, actorUserId);
    return MediaAccess.requireAsset(assetRepository, workspaceId, assetId);
  }

  public List<MediaAssetVersion> versions(UUID actorUserId, UUID workspaceId, UUID assetId) {
    MediaAccess.requireMember(workspaceService, workspaceId, actorUserId);
    MediaAsset asset = MediaAccess.requireAsset(assetRepository, workspaceId, assetId);
    return assetRepository.listVersions(asset.id());
  }

  public DownloadLink downloadLink(UUID actorUserId, UUID workspaceId, UUID assetId) {
    MediaAccess.requireMember(workspaceService, workspaceId, actorUserId);
    MediaAsset asset = MediaAccess.requireAsset(assetRepository, workspaceId, assetId);
    MediaAssetVersion version =
        assetRepository
            .findVersion(asset.id(), asset.currentVersion())
            .orElseThrow(() ->
                ApplicationException.notFound(
                    "MEDIA_VERSION_NOT_FOUND", "The current media version was not found."));
    URI uri = presign(version.objectKey());
    return new DownloadLink(uri, clock.instant().plus(signedUrlTtl), asset, version);
  }

  public MediaAsset upload(UUID actorUserId, UUID workspaceId, UploadCommand command) {
    MediaAccess.requireMember(workspaceService, workspaceId, actorUserId);
    contentPolicy.validateSize(command.sizeBytes());
    String declared = blankToNullOrTrim(command.declaredContentType());
    byte[] header = readPrefix(command.content());
    MediaContentPolicy.DetectedContent detected = contentPolicy.detect(header, declared);
    MediaKind requestedKind = null;
    if (command.requestedKind() != null && !command.requestedKind().isBlank()) {
      requestedKind =
          MediaKind.parse(command.requestedKind())
              .orElseThrow(() ->
                  ApplicationException.validation(
                      "INVALID_MEDIA_KIND",
                      "Kind must be IMAGE, VIDEO_CLIP, AUDIO, MUSIC or SUBTITLE."));
    }
    MediaKind kind = contentPolicy.resolveKind(requestedKind, detected);
    String sanitized = MediaContentPolicy.sanitizeFileName(command.fileName());
    String label =
        command.label() == null || command.label().isBlank()
            ? MediaContentPolicy.labelFromFileName(sanitized)
            : command.label().trim();
    if (label.length() > MediaAsset.MAX_LABEL_LENGTH) {
      throw ApplicationException.validation(
          "INVALID_MEDIA_LABEL", "label must be at most 160 characters.");
    }
    String license = boundedOptional("license", command.license(), 200);
    String attribution = boundedOptional("attribution", command.attribution(), 500);
    UUID assetId = idGenerator.nextId();
    String objectKey = MediaObjectKeys.forVersion(workspaceId, assetId, 1, detected.extension());
    ObjectStoragePort.StoredObject stored;
    try (InputStream stream =
        new SequenceInputStream(new ByteArrayInputStream(header), command.content())) {
      stored = storage.put(objectKey, stream, command.sizeBytes(), detected.mimeType());
    } catch (ObjectStorageException exception) {
      throw ApplicationException.serviceUnavailable(
          "STORAGE_UNAVAILABLE", "Object storage is unavailable; the upload was not stored.");
    } catch (IOException exception) {
      throw ApplicationException.validation(
          "INVALID_UPLOAD", "The uploaded file could not be read.");
    }
    try {
      MalwareScanPort.ScanResult scan =
          malwareScanner.scan(objectKey, detected.mimeType(), stored.sizeBytes());
      if (scan.status() == MalwareScanPort.ScanStatus.INFECTED) {
        deleteObjectQuietly(objectKey);
        throw ApplicationException.validation(
            "MALWARE_DETECTED", "The uploaded file was rejected by the malware scan.");
      }
      if (scan.status() == MalwareScanPort.ScanStatus.ERROR) {
        deleteObjectQuietly(objectKey);
        throw ApplicationException.serviceUnavailable(
            "MALWARE_SCAN_FAILED",
            "The malware scanner could not complete; the upload was rejected.");
      }
    } catch (ApplicationException exception) {
      throw exception;
    } catch (RuntimeException exception) {
      deleteObjectQuietly(objectKey);
      throw ApplicationException.serviceUnavailable(
          "MALWARE_SCAN_FAILED",
          "The malware scanner could not complete; the upload was rejected.");
    }
    Instant now = clock.instant();
    String provenance =
        truncate(
            "Uploaded file "
                + sanitized
                + "; source: user upload; license: "
                + (license == null ? "unspecified" : license),
            2000);
    Map<String, Object> metadata = new LinkedHashMap<>();
    metadata.put("originalFileName", sanitized);
    metadata.put("declaredContentType", declared == null ? "" : declared);
    metadata.put("uploadedBy", actorUserId.toString());
    MediaAsset asset;
    MediaAssetVersion version;
    try {
      asset =
          new MediaAsset(
              assetId,
              workspaceId,
              kind,
              label,
              "",
              null,
              null,
              AssetSource.UPLOAD,
              license,
              attribution,
              provenance,
              detected.mimeType(),
              stored.sizeBytes(),
              null,
              null,
              null,
              BigDecimal.ZERO,
              CostType.ESTIMATED,
              1,
              null,
              null,
              null,
              actorUserId,
              now,
              now);
      version =
          new MediaAssetVersion(
              idGenerator.nextId(),
              assetId,
              1,
              objectKey,
              detected.mimeType(),
              stored.sizeBytes(),
              stored.checksumSha256(),
              provenance,
              license,
              attribution,
              metadata,
              actorUserId,
              now);
    } catch (IllegalArgumentException exception) {
      deleteObjectQuietly(objectKey);
      throw ApplicationException.validation("INVALID_MEDIA", exception.getMessage());
    }
    try {
      return transactions.inTransaction(() -> {
        assetRepository.insert(asset);
        assetRepository.insertVersion(version);
        auditPort.record(
            new AuditEntry(
                workspaceId,
                actorUserId,
                "MEDIA_UPLOADED",
                "media_asset",
                assetId.toString(),
                Map.of(
                    "kind", kind.name(),
                    "contentType", detected.mimeType(),
                    "sizeBytes", stored.sizeBytes(),
                    "fileName", sanitized)));
        return asset;
      });
    } catch (RuntimeException exception) {
      deleteObjectQuietly(objectKey);
      throw exception;
    }
  }

  public void delete(UUID actorUserId, UUID workspaceId, UUID assetId) {
    MediaAccess.requireAdmin(workspaceService, workspaceId, actorUserId);
    MediaAsset asset = MediaAccess.requireAsset(assetRepository, workspaceId, assetId);
    List<MediaAssetVersion> versions = assetRepository.listVersions(asset.id());
    // Preflight every object before deleting anything, so metadata is not invalidated and no
    // deletion starts when the storage tier cannot verify the first cleanup batch.
    for (MediaAssetVersion version : versions) {
      try {
        storage.exists(version.objectKey());
      } catch (RuntimeException exception) {
        throw ApplicationException.serviceUnavailable(
            "STORAGE_UNAVAILABLE", "Object storage is unavailable; the asset was not deleted.");
      }
    }
    for (MediaAssetVersion version : versions) {
      try {
        storage.delete(version.objectKey());
      } catch (RuntimeException exception) {
        throw ApplicationException.serviceUnavailable(
            "STORAGE_UNAVAILABLE",
            "Object storage could not complete deletion; database metadata was retained for retry.");
      }
    }
    transactions.inTransaction(() -> {
      assetRepository.deleteById(asset.id());
      auditPort.record(
          new AuditEntry(
              workspaceId,
              actorUserId,
              "MEDIA_ASSET_DELETED",
              "media_asset",
              asset.id().toString(),
              Map.of("kind", asset.kind().name(), "versions", versions.size())));
    });
  }

  private URI presign(String objectKey) {
    try {
      return storage.presignedGetUrl(objectKey, signedUrlTtl);
    } catch (ObjectStorageException exception) {
      throw ApplicationException.serviceUnavailable(
          "STORAGE_UNAVAILABLE", "Object storage is unavailable; no download link was issued.");
    }
  }

  private static byte[] readPrefix(InputStream content) {
    if (content == null) {
      throw ApplicationException.validation("EMPTY_UPLOAD", "The uploaded file is empty.");
    }
    try {
      byte[] header = content.readNBytes(MediaContentPolicy.sniffBytes());
      if (header.length == 0) {
        throw ApplicationException.validation("EMPTY_UPLOAD", "The uploaded file is empty.");
      }
      return header;
    } catch (IOException exception) {
      throw ApplicationException.validation(
          "INVALID_UPLOAD", "The uploaded file could not be read.");
    }
  }

  private static String boundedOptional(String field, String value, int max) {
    String trimmed = blankToNullOrTrim(value);
    if (trimmed != null && trimmed.length() > max) {
      throw ApplicationException.validation(
          "INVALID_MEDIA_" + field.toUpperCase(java.util.Locale.ROOT),
          field + " must be at most " + max + " characters.");
    }
    return trimmed;
  }

  private static String blankToNullOrTrim(String value) {
    if (value == null) {
      return null;
    }
    String trimmed = value.trim();
    return trimmed.isEmpty() ? null : trimmed;
  }

  private static String truncate(String value, int max) {
    return value.length() <= max ? value : value.substring(0, max);
  }

  private void deleteObjectQuietly(String objectKey) {
    try {
      storage.delete(objectKey);
    } catch (RuntimeException ignored) {
      // Best-effort cleanup: the upload already failed, do not mask the original error.
    }
  }
}
