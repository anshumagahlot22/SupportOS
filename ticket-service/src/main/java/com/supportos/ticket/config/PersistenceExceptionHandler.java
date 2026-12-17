package com.supportos.ticket.config;

import com.supportos.common.web.ApiError;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
@Order(Ordered.HIGHEST_PRECEDENCE)
public class PersistenceExceptionHandler {

    /** Two agents edited the same ticket at once; the second write loses and must reload. */
    @ExceptionHandler(OptimisticLockingFailureException.class)
    public ResponseEntity<ApiError> handleConcurrentUpdate(HttpServletRequest request) {
        return ResponseEntity.status(409).body(ApiError.of(409, "CONCURRENT_UPDATE",
                "The ticket was changed by someone else. Reload and try again.", request.getRequestURI()));
    }
}
