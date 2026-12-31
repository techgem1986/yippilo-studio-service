package com.yippilo.studio.application.provider.port;

import com.yippilo.studio.domain.provider.ProviderCredential;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface CredentialRepository {

  List<ProviderCredential> listAll();

  List<ProviderCredential> listByProvider(UUID providerId);

  Optional<ProviderCredential> findById(UUID id);

  /** Locks the credential row for the current transaction (spend admission serialisation point). */
  Optional<ProviderCredential> findByIdForUpdate(UUID id);

  void insert(ProviderCredential credential);

  /** Atomically replaces the ciphertext when the stored key version still matches. */
  boolean updateSecret(
      UUID id,
      String expectedKeyVersion,
      byte[] encryptedSecret,
      String newKeyVersion,
      java.time.Instant now);

  void updateValidation(
      UUID id,
      com.yippilo.studio.domain.provider.ValidationStatus status,
      java.time.Instant validatedAt,
      java.time.Instant now);

  void updateEnabled(UUID id, boolean enabled, java.time.Instant now);

  boolean deleteById(UUID id);

  int deleteByProvider(UUID providerId);

  /**
   * Rewrites a credential whose ciphertext was bound to a legacy AAD scope to the platform scope.
   * Only rows that still carry a legacy scope are updated; returns true when the row changed.
   */
  boolean migrateAadScope(
      UUID id, byte[] encryptedSecret, String newKeyVersion, java.time.Instant now);
}
