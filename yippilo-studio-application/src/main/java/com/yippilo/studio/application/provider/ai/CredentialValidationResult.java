package com.yippilo.studio.application.provider.ai;

import com.yippilo.studio.domain.provider.ValidationStatus;

/** Result of probing a credential against its provider (FR-AI-004). */
public record CredentialValidationResult(ValidationStatus status, String detail) {

  public static CredentialValidationResult valid(String detail) {
    return new CredentialValidationResult(ValidationStatus.VALID, detail);
  }

  public static CredentialValidationResult invalid(String detail) {
    return new CredentialValidationResult(ValidationStatus.INVALID, detail);
  }

  public static CredentialValidationResult unvalidated(String detail) {
    return new CredentialValidationResult(ValidationStatus.UNVALIDATED, detail);
  }
}
