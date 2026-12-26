package com.yippilo.studio.application.video.port;

/**
 * Failure raised by a {@link MediaRenderer}. {@code code} is a stable application error code
 * ({@code FFMPEG_NOT_AVAILABLE}, {@code FFMPEG_FAILED}, {@code FFMPEG_TIMEOUT}, {@code
 * RENDER_VALIDATION_FAILED}); the message must not contain secrets or unbounded process output.
 */
public class RenderException extends RuntimeException {

  private final String code;

  public RenderException(String code, String message) {
    super(message);
    this.code = code;
  }

  public RenderException(String code, String message, Throwable cause) {
    super(message, cause);
    this.code = code;
  }

  public String code() {
    return code;
  }
}
