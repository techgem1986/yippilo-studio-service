package com.yippilo.studio.application.content;

import com.yippilo.studio.application.shared.ApplicationException;

/** Shared mapping helpers for content use cases. */
public final class ContentErrors {

  private ContentErrors() {}

  /** Maps a domain invariant failure to an explicit validation problem code. */
  public static ApplicationException invalid(String code, IllegalArgumentException exception) {
    String message = exception.getMessage();
    return ApplicationException.validation(
        code, message == null || message.isBlank() ? "Invalid content payload." : message);
  }
}
