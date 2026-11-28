package com.hardik.payledger.common;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.lang.Nullable;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/**
 * Renders every error as {@code { "error": { "code", "message" } }}.
 *
 * <p>Extends {@link ResponseEntityExceptionHandler} so Spring MVC's own request
 * errors (unknown route, malformed JSON, bad path variable, missing header, wrong
 * method) keep their correct 4xx status. Without it, the {@code Exception}
 * catch-all below would swallow them as 500s.
 */
@RestControllerAdvice
public class GlobalExceptionHandler extends ResponseEntityExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @ExceptionHandler(PayLedgerException.class)
    public ResponseEntity<ErrorResponse> handlePayLedgerException(PayLedgerException ex) {
        log.warn("{}: {}", ex.getCode(), ex.getMessage());
        return ResponseEntity.status(ex.getCode().status())
                .body(ErrorResponse.of(ex.getCode(), ex.getMessage()));
    }

    /** Safety net: a version conflict on a path that isn't wrapped in OptimisticRetry. */
    @ExceptionHandler(OptimisticLockingFailureException.class)
    public ResponseEntity<ErrorResponse> handleOptimisticLock(OptimisticLockingFailureException ex) {
        log.warn("Version conflict outside OptimisticRetry: {}", ex.getMessage());
        return ResponseEntity.status(ErrorCode.CONCURRENT_MODIFICATION.status())
                .body(ErrorResponse.of(ErrorCode.CONCURRENT_MODIFICATION,
                        "Concurrent update to the same record; retry the request"));
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<ErrorResponse> handleIllegalArgument(IllegalArgumentException ex) {
        return ResponseEntity.status(ErrorCode.VALIDATION_FAILED.status())
                .body(ErrorResponse.of(ErrorCode.VALIDATION_FAILED, ex.getMessage()));
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ErrorResponse> handleUnexpected(Exception ex) {
        log.error("Unhandled exception", ex);
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(ErrorResponse.of(ErrorCode.INTERNAL_ERROR, "Internal error"));
    }

    /** Bean-validation failures: report the first offending field. */
    @Override
    protected ResponseEntity<Object> handleMethodArgumentNotValid(MethodArgumentNotValidException ex,
                                                                  HttpHeaders headers,
                                                                  HttpStatusCode status,
                                                                  WebRequest request) {
        String message = ex.getBindingResult().getFieldErrors().stream()
                .findFirst()
                .map(fe -> fe.getField() + " " + fe.getDefaultMessage())
                .orElse("Validation failed");
        return ResponseEntity.status(ErrorCode.VALIDATION_FAILED.status())
                .body(ErrorResponse.of(ErrorCode.VALIDATION_FAILED, message));
    }

    /** Every other Spring MVC request error: keep Spring's status, swap the body for ours. */
    @Override
    protected ResponseEntity<Object> handleExceptionInternal(Exception ex, @Nullable Object body, HttpHeaders headers,
                                                             HttpStatusCode status, WebRequest request) {
        if (status.is5xxServerError()) {
            log.error("Request failed", ex);
        } else {
            log.debug("Rejected request: {}", ex.getMessage());
        }
        // Spring's ProblemDetail "detail" is a client-safe summary, e.g.
        // "Required header 'Idempotency-Key' is not present." or "No static resource favicon.ico."
        // Most handlers pass body=null and keep the ProblemDetail on the exception itself.
        if (body == null && ex instanceof org.springframework.web.ErrorResponse springError) {
            body = springError.getBody();
        }
        String message = body instanceof ProblemDetail problem && problem.getDetail() != null
                ? problem.getDetail()
                : status.toString();
        return ResponseEntity.status(status)
                .headers(headers)
                .body(ErrorResponse.of(codeFor(status), message));
    }

    private static ErrorCode codeFor(HttpStatusCode status) {
        return switch (status.value()) {
            case 404 -> ErrorCode.NOT_FOUND;
            case 405 -> ErrorCode.METHOD_NOT_ALLOWED;
            case 406, 415 -> ErrorCode.UNSUPPORTED_MEDIA_TYPE;
            default -> status.is4xxClientError() ? ErrorCode.VALIDATION_FAILED : ErrorCode.INTERNAL_ERROR;
        };
    }
}
