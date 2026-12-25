package com.yippilo.studio.application.provider.port;

import com.yippilo.studio.application.shared.ApplicationException;

/**
 * Raised when encryption key material is missing or unusable. Services translate it into an
 * explicit configuration error (never a silent plaintext fallback).
 */
public class SecretCipherUnavailableException extends ApplicationException {

  public SecretCipherUnavailableException(String code, String message) {
    super(code, com.yippilo.studio.application.shared.ErrorCategory.SERVICE_UNAVAILABLE, message);
  }
}
