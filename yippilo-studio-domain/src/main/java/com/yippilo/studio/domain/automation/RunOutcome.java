package com.yippilo.studio.domain.automation;

/** Terminal or in-flight state of an automation run (OpenAPI AutomationRun.outcome). */
public enum RunOutcome {
  RUNNING,
  SUCCEEDED,
  FAILED;
}
