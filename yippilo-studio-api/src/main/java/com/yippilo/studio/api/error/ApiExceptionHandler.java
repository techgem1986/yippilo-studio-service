package com.yippilo.studio.api.error;

import com.yippilo.studio.application.shared.ApplicationException;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.ErrorResponse;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.async.AsyncRequestNotUsableException;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.NoHandlerFoundException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

/** Maps application and validation failures to RFC 9457 problem details. */
@RestControllerAdvice
public class ApiExceptionHandler {

  private static final Logger log = LoggerFactory.getLogger(ApiExceptionHandler.class);

  @ExceptionHandler(ApplicationException.class)
  public ResponseEntity<ProblemDetail> handleApplication(
      ApplicationException exception, HttpServletRequest request) {
    int status = ProblemDetailsFactory.statusFor(exception.category());
    if (status >= 500) {
      log.error(
          "Application error {} ({}) on {} {}",
          exception.code(),
          exception.category(),
          request.getMethod(),
          request.getRequestURI(),
          exception);
    }
    return respond(
        ProblemDetailsFactory.create(
            status,
            exception.code(),
            ProblemDetailsFactory.titleFor(exception.category()),
            exception.getMessage(),
            request));
  }

  @ExceptionHandler(MethodArgumentNotValidException.class)
  public ResponseEntity<ProblemDetail> handleValidation(
      MethodArgumentNotValidException exception, HttpServletRequest request) {
    List<String> errors =
        exception.getBindingResult().getFieldErrors().stream()
            .map(error ->
                error.getField()
                    + ": "
                    + (error.getDefaultMessage() == null ? "invalid" : error.getDefaultMessage()))
            .sorted()
            .toList();
    // The field list is what support needs to answer "which field?" for a VALIDATION_FAILED.
    log.warn(
        "Validation failed on {} {}: {}",
        request.getMethod(),
        request.getRequestURI(),
        String.join("; ", errors));
    ProblemDetail problem =
        ProblemDetailsFactory.create(
            HttpStatus.BAD_REQUEST.value(),
            "VALIDATION_FAILED",
            "Validation failed",
            "One or more request fields are invalid.",
            request);
    problem.setProperty("errors", errors);
    return respond(problem);
  }

  @ExceptionHandler(HandlerMethodValidationException.class)
  public ResponseEntity<ProblemDetail> handleMethodValidation(
      HandlerMethodValidationException exception, HttpServletRequest request) {
    List<String> errors =
        exception.getAllErrors().stream()
            .map(error -> error.getDefaultMessage() == null ? "invalid" : error.getDefaultMessage())
            .sorted()
            .toList();
    ProblemDetail problem =
        ProblemDetailsFactory.create(
            HttpStatus.BAD_REQUEST.value(),
            "VALIDATION_FAILED",
            "Validation failed",
            "One or more request parameters are invalid.",
            request);
    problem.setProperty("errors", errors);
    return respond(problem);
  }

  /**
   * A unique-constraint collision is a conflict on an existing resource (for example a duplicate
   * credential name in the same user), never an unexpected server failure.
   */
  @ExceptionHandler(DuplicateKeyException.class)
  public ResponseEntity<ProblemDetail> handleDuplicateKey(
      DuplicateKeyException exception, HttpServletRequest request) {
    log.warn("Unique constraint collision on {} {}", request.getMethod(), request.getRequestURI());
    return respond(
        ProblemDetailsFactory.create(
            HttpStatus.CONFLICT.value(),
            "DUPLICATE_RESOURCE",
            "Resource already exists",
            "A resource with the same unique identifier already exists.",
            request));
  }

  /**
   * Spring MVC request errors: missing/invalid parameters, unreadable bodies, unsupported methods
   * or media types and unknown routes are client errors with an explicit problem code, never 500s.
   */
  @ExceptionHandler({
    MissingServletRequestParameterException.class,
    MethodArgumentTypeMismatchException.class,
    HttpMessageNotReadableException.class,
    HttpRequestMethodNotSupportedException.class,
    HttpMediaTypeNotSupportedException.class,
    NoResourceFoundException.class,
    NoHandlerFoundException.class
  })
  public ResponseEntity<ProblemDetail> handleRequestError(
      Exception exception, HttpServletRequest request) {
    int status = HttpStatus.BAD_REQUEST.value();
    if (exception instanceof ErrorResponse errorResponse) {
      status = errorResponse.getStatusCode().value();
    }
    String code =
        switch (status) {
          case 404 -> "NOT_FOUND";
          case 405 -> "METHOD_NOT_ALLOWED";
          case 415 -> "UNSUPPORTED_MEDIA_TYPE";
          default -> "INVALID_REQUEST";
        };
    String detail =
        switch (status) {
          case 404 -> "The requested resource was not found.";
          case 405 -> "The HTTP method is not supported for this endpoint.";
          case 415 -> "The request media type is not supported.";
          default -> "The request is missing a required parameter or contains an invalid value.";
        };
    HttpStatus resolved = HttpStatus.valueOf(status);
    return respond(
        ProblemDetailsFactory.create(status, code, resolved.getReasonPhrase(), detail, request));
  }

  /**
   * A client that closes a streamed response (the video player aborting a preview, a navigating
   * browser) surfaces as an unusable async request. The response is already committed with a
   * non-JSON content type, so writing a problem body only produces a second failure; log the abort
   * at debug level and stop.
   */
  @ExceptionHandler(AsyncRequestNotUsableException.class)
  public ResponseEntity<ProblemDetail> handleAbortedStream(
      AsyncRequestNotUsableException exception, HttpServletRequest request) {
    log.debug(
        "Response stream closed by the client on {} {}: {}",
        request.getMethod(),
        request.getRequestURI(),
        exception.getMessage());
    return null;
  }

  @ExceptionHandler(Exception.class)
  public ResponseEntity<ProblemDetail> handleUnexpected(
      Exception exception, HttpServletRequest request) {
    log.error("Unhandled error on {} {}", request.getMethod(), request.getRequestURI(), exception);
    return respond(
        ProblemDetailsFactory.create(
            HttpStatus.INTERNAL_SERVER_ERROR.value(),
            "INTERNAL_ERROR",
            "Internal server error",
            "An unexpected error occurred. Use the request id when contacting support.",
            request));
  }

  static ResponseEntity<ProblemDetail> respond(ProblemDetail problem) {
    return ResponseEntity.status(problem.getStatus())
        .contentType(MediaType.APPLICATION_PROBLEM_JSON)
        .body(problem);
  }
}
