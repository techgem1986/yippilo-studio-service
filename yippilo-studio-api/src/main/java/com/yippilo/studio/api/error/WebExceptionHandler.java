package com.yippilo.studio.api.error;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

/** Maps framework-level request failures to RFC 9457 problem details. */
@RestControllerAdvice
public class WebExceptionHandler {

  @ExceptionHandler({
    HttpMessageNotReadableException.class,
    MethodArgumentTypeMismatchException.class,
    MissingServletRequestParameterException.class
  })
  public ResponseEntity<ProblemDetail> handleMalformedRequest(HttpServletRequest request) {
    return ApiExceptionHandler.respond(
        ProblemDetailsFactory.create(
            HttpStatus.BAD_REQUEST.value(),
            "INVALID_REQUEST",
            "Invalid request",
            "The request could not be parsed or is missing a required parameter.",
            request));
  }

  @ExceptionHandler(NoResourceFoundException.class)
  public ResponseEntity<ProblemDetail> handleNotFound(HttpServletRequest request) {
    return ApiExceptionHandler.respond(
        ProblemDetailsFactory.create(
            HttpStatus.NOT_FOUND.value(),
            "ROUTE_NOT_FOUND",
            "Resource not found",
            "No endpoint matches this request.",
            request));
  }

  @ExceptionHandler(AccessDeniedException.class)
  public ResponseEntity<ProblemDetail> handleAccessDenied(HttpServletRequest request) {
    return ApiExceptionHandler.respond(
        ProblemDetailsFactory.create(
            HttpStatus.FORBIDDEN.value(),
            "ACCESS_DENIED",
            "Access denied",
            "You do not have permission to perform this action.",
            request));
  }

  @ExceptionHandler(MaxUploadSizeExceededException.class)
  public ResponseEntity<ProblemDetail> handlePayloadTooLarge(HttpServletRequest request) {
    return ApiExceptionHandler.respond(
        ProblemDetailsFactory.create(
            HttpStatus.CONTENT_TOO_LARGE.value(),
            "PAYLOAD_TOO_LARGE",
            "Payload too large",
            "The uploaded file exceeds the configured size limit.",
            request));
  }

  @ExceptionHandler(DataIntegrityViolationException.class)
  public ResponseEntity<ProblemDetail> handleDataConflict(HttpServletRequest request) {
    return ApiExceptionHandler.respond(
        ProblemDetailsFactory.create(
            HttpStatus.CONFLICT.value(),
            "DATA_CONFLICT",
            "Conflict",
            "The request conflicts with existing data.",
            request));
  }
}
