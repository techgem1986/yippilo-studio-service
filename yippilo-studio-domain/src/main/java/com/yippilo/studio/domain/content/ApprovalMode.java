package com.yippilo.studio.domain.content;

/** Approval policy for a content series (SRS §11.3, FR-CONT-001). */
public enum ApprovalMode {
  FULLY_CONTROLLED,
  AI_WITH_REVIEW,
  REVIEW_BEFORE_PUBLISH,
  FULLY_AUTOMATED;

  public static ApprovalMode parse(String value) {
    if (value == null || value.isBlank()) {
      throw new IllegalArgumentException("approvalMode is required");
    }
    try {
      return ApprovalMode.valueOf(value.trim().toUpperCase(java.util.Locale.ROOT));
    } catch (IllegalArgumentException exception) {
      throw new IllegalArgumentException(
          "approvalMode must be FULLY_CONTROLLED, AI_WITH_REVIEW, REVIEW_BEFORE_PUBLISH or"
              + " FULLY_AUTOMATED");
    }
  }
}
