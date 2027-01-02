package com.eventripple.hr.common;

import com.eventripple.producer.common.ApiError;
import jakarta.persistence.OptimisticLockException;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.time.Clock;
import java.time.Instant;
import java.util.List;

@Order(Ordered.HIGHEST_PRECEDENCE)
@RestControllerAdvice(basePackages = "com.eventripple.hr")
public class HrExceptionHandler {

    private final Clock clock;

    public HrExceptionHandler(Clock clock) {
        this.clock = clock;
    }

    @ExceptionHandler(HrForbiddenException.class)
    public ResponseEntity<ApiError> handleForbidden(HrForbiddenException ex) {
        return build(HttpStatus.FORBIDDEN, "FORBIDDEN", ex.getMessage());
    }

    @ExceptionHandler(HrNotFoundException.class)
    public ResponseEntity<ApiError> handleNotFound(HrNotFoundException ex) {
        return build(HttpStatus.NOT_FOUND, "NOT_FOUND", ex.getMessage());
    }

    @ExceptionHandler({
            HrConflictException.class,
            ObjectOptimisticLockingFailureException.class,
            OptimisticLockException.class
    })
    public ResponseEntity<ApiError> handleConflict(RuntimeException ex) {
        String message = ex instanceof HrConflictException
                ? ex.getMessage()
                : "This leave request was updated by another user. Refresh and try again.";
        return build(HttpStatus.CONFLICT, "CONFLICT", message);
    }

    private ResponseEntity<ApiError> build(HttpStatus status, String code, String message) {
        return ResponseEntity.status(status).body(new ApiError(
                Instant.now(clock),
                status.value(),
                code,
                message,
                List.of()
        ));
    }
}
