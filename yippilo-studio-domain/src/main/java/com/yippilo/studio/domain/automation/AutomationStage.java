package com.yippilo.studio.domain.automation;

/**
 * Last workflow step an automation run reached. Persisted so a run that stopped at an approval or
 * budget boundary is diagnosable and can be resumed by a person (FR-AUTO-007).
 */
public enum AutomationStage {
  TOPIC_GENERATION,
  SCRIPT_GENERATION,
  SCRIPT_APPROVAL,
  VIDEO_PROJECT,
  MEDIA_GENERATION,
  VIDEO_APPROVAL,
  RENDERING,
  PUBLISHING,
  COMPLETED;
}
