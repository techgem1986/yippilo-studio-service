package com.yippilo.studio.domain.jobs;

/** Background job lifecycle shared by generation, rendering and publishing work (SRS §11.4). */
public enum JobStatus {
  QUEUED,
  RUNNING,
  SUCCEEDED,
  FAILED,
  CANCELLED
}
