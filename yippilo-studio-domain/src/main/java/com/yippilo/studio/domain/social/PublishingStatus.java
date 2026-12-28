package com.yippilo.studio.domain.social;

/** Publishing job lifecycle (FR-SOC-012..015, OpenAPI PublishingJob.status). */
public enum PublishingStatus {
  DRAFT,
  SCHEDULED,
  APPROVAL_REQUIRED,
  PUBLISHING,
  PUBLISHED,
  FAILED,
  CANCELLED
}
