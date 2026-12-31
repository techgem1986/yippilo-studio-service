package com.yippilo.studio.application.provider;

import com.yippilo.studio.domain.provider.ProviderCredential;
import java.util.UUID;

/**
 * Associated data used to encrypt provider credential secrets. Credentials migrated from the
 * workspace model carry their legacy workspace id in {@code aadScopeId} so existing ciphertext
 * keeps decrypting; new credentials use the global {@code platform} scope.
 */
final class CredentialAad {

  private static final String PLATFORM = "platform";

  private CredentialAad() {}

  /** AAD for a new (platform-wide) credential. */
  static String platform(UUID providerId) {
    return PLATFORM + "|" + providerId;
  }

  /** AAD for an existing credential, honouring a legacy workspace scope when present. */
  static String forCredential(ProviderCredential credential, UUID providerId) {
    UUID scope = credential.aadScopeId();
    return (scope == null ? PLATFORM : scope.toString()) + "|" + providerId;
  }
}
