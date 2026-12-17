package com.supportos.common.web;

import java.time.Instant;
import java.util.Map;

/**
 * Error body returned by every service, so the frontend handles one shape.
 */
public record ApiError(Instant timestamp, int status, String code, String message, String path,
                       Map<String, String> fieldErrors) {

    public static ApiError of(int status, String code, String message, String path) {
        return new ApiError(Instant.now(), status, code, message, path, Map.of());
    }

    public static ApiError withFieldErrors(int status, String message, String path, Map<String, String> fieldErrors) {
        return new ApiError(Instant.now(), status, "VALIDATION_FAILED", message, path, fieldErrors);
    }
}
