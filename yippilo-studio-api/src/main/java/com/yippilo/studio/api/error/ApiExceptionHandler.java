package com.yippilo.studio.api.error;

import com.yippilo.studio.application.shared.ApplicationException;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.HandlerMethodValidationException;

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
