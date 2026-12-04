package com.oop.backend.api;

import org.springframework.http.HttpStatus;

import java.util.Map;

public class ApiError extends RuntimeException {
    final HttpStatus status;
    final String code;
    final Map<String, String> fields;

    private ApiError(HttpStatus status, String code, String message, Map<String, String> fields) {
        super(message);
        this.status = status;
        this.code = code;
        this.fields = fields;
    }

    public static ApiError invalid(String field, String message) {
        return new ApiError(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", message, Map.of(field, message));
    }

    public static ApiError missing(String resource) {
        return new ApiError(HttpStatus.NOT_FOUND, "NOT_FOUND", resource + " not found", Map.of());
    }

    public static ApiError conflict(String message) {
        return new ApiError(HttpStatus.CONFLICT, "CONFLICT", message, Map.of());
    }

    public static ApiError infeasible(String message) {
        return new ApiError(HttpStatus.UNPROCESSABLE_ENTITY, "MODEL_INFEASIBLE", message, Map.of());
    }

    public static ApiError mapUnavailable(String message) {
        return new ApiError(HttpStatus.SERVICE_UNAVAILABLE, "MAP_UNAVAILABLE", message, Map.of());
    }
}
