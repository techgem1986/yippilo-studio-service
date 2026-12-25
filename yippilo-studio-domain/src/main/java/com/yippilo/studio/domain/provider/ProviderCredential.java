package com.yippilo.studio.domain.provider;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Workspace-scoped encrypted provider credential (SRS §6.2 provider_credentials). The plaintext API
 * key never lives in this record: only ciphertext, its key version and the masked view are stored.
 */
public record ProviderCredential(
    UUID id,
    UUID workspaceId,
    UUID providerId,
    String credentialName,
    BillingMode billingMode,
    byte[] encryptedSecret,
    String maskedSecret,
    String encryptionKeyVersion,
    ValidationStatus validationStatus,
    Instant lastValidatedAt,
    boolean enabled,
    UUID createdBy,
    Instant createdAt,
    Instant updatedAt) {

  public ProviderCredential {
    Objects.requireNonNull(id, "id");
    Objects.requireNonNull(workspaceId, "workspaceId");
    Objects.requireNonNull(providerId, "providerId");
    if (credentialName == null
        || credentialName.isBlank()
        || credentialName.trim().length() > 120) {
      throw new IllegalArgumentException("credentialName must be 1..120 characters");
    }
    credentialName = credentialName.trim();
    Objects.requireNonNull(billingMode, "billingMode");
    if (encryptedSecret == null || encryptedSecret.length == 0) {
      throw new IllegalArgumentException("encryptedSecret must not be empty");
    }
    encryptedSecret = encryptedSecret.clone();
    if (maskedSecret == null || maskedSecret.isBlank()) {
      throw new IllegalArgumentException("maskedSecret must not be blank");
    }
    if (encryptionKeyVersion == null || encryptionKeyVersion.isBlank()) {
      throw new IllegalArgumentException("encryptionKeyVersion must not be blank");
    }
    Objects.requireNonNull(validationStatus, "validationStatus");
    Objects.requireNonNull(createdAt, "createdAt");
    Objects.requireNonNull(updatedAt, "updatedAt");
  }

  @Override
  public byte[] encryptedSecret() {
    return encryptedSecret.clone();
  }

  public ProviderCredential withValidation(
      ValidationStatus status, Instant validatedAt, Instant now) {
    return new ProviderCredential(
        id,
        workspaceId,
        providerId,
        credentialName,
        billingMode,
        encryptedSecret,
        maskedSecret,
        encryptionKeyVersion,
        status,
        validatedAt,
        enabled,
        createdBy,
        createdAt,
        now);
  }

  public ProviderCredential withEnabled(boolean newEnabled, Instant now) {
    return new ProviderCredential(
        id,
        workspaceId,
        providerId,
        credentialName,
        billingMode,
        encryptedSecret,
        maskedSecret,
        encryptionKeyVersion,
        validationStatus,
        lastValidatedAt,
        newEnabled,
        createdBy,
        createdAt,
        now);
  }

  public ProviderCredential reencrypted(byte[] newCiphertext, String newKeyVersion, Instant now) {
    return new ProviderCredential(
        id,
        workspaceId,
        providerId,
        credentialName,
        billingMode,
        newCiphertext,
        maskedSecret,
        newKeyVersion,
        validationStatus,
        lastValidatedAt,
        enabled,
        createdBy,
        createdAt,
        now);
  }
}
