package com.yippilo.studio.domain.jobs;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Durable background job record (SRS §7.5, FR-AUTO-011). Phase 4 executes generation inline and
 * records every transition here; the RabbitMQ worker takes over dispatch in later phases.
 */
public record BackgroundJob(
    UUID id,
    UUID workspaceId,
    String jobType,
    String queue,
    JobStatus status,
    int progress,
    UUID entityId,
    String idempotencyKey,
    String message,
    String errorDetail,
    int attempts,
    Instant createdAt,
    Instant updatedAt) {

  public BackgroundJob {
    Objects.requireNonNull(id, "id");
    Objects.requireNonNull(workspaceId, "workspaceId");
    if (jobType == null || jobType.isBlank() || jobType.length() > 64) {
      throw new IllegalArgumentException("jobType must be 1..64 characters");
    }
    jobType = jobType.trim();
    if (queue == null || queue.isBlank() || queue.length() > 80) {
      throw new IllegalArgumentException("queue must be 1..80 characters");
    }
    queue = queue.trim();
    Objects.requireNonNull(status, "status");
    if (progress < 0 || progress > 100) {
      throw new IllegalArgumentException("progress must be between 0 and 100");
    }
    if (attempts < 0) {
      throw new IllegalArgumentException("attempts must be >= 0");
    }
    if (idempotencyKey != null && idempotencyKey.length() > 200) {
      throw new IllegalArgumentException("idempotencyKey must be at most 200 characters");
    }
    if (errorDetail != null) {
      errorDetail = errorDetail.length() > 1000 ? errorDetail.substring(0, 1000) : errorDetail;
    }
    if (message != null && message.length() > 1000) {
      message = message.substring(0, 1000);
    }
    Objects.requireNonNull(createdAt, "createdAt");
    Objects.requireNonNull(updatedAt, "updatedAt");
  }

  public BackgroundJob withProgress(int newProgress, String newMessage, Instant now) {
    return new BackgroundJob(
        id,
        workspaceId,
        jobType,
        queue,
        status,
        newProgress,
        entityId,
        idempotencyKey,
        newMessage,
        errorDetail,
        attempts,
        createdAt,
        now);
  }

  public BackgroundJob succeeded(UUID newEntityId, String newMessage, Instant now) {
    return new BackgroundJob(
        id,
        workspaceId,
        jobType,
        queue,
        JobStatus.SUCCEEDED,
        100,
        newEntityId == null ? entityId : newEntityId,
        idempotencyKey,
        newMessage,
        null,
        attempts,
        createdAt,
        now);
  }

  public BackgroundJob failed(String newErrorDetail, Instant now) {
    return new BackgroundJob(
        id,
        workspaceId,
        jobType,
        queue,
        JobStatus.FAILED,
        progress,
        entityId,
        idempotencyKey,
        message,
        newErrorDetail,
        attempts,
        createdAt,
        now);
  }
}
