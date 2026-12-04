package com.oop.backend.api;

import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.HttpMediaTypeNotAcceptableException;
import org.springframework.web.ErrorResponse;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.LinkedHashMap;
import java.util.Map;

@RestControllerAdvice
class ApiExceptionHandler {
    @ExceptionHandler(ApiError.class)
    ResponseEntity<Map<String, Object>> apiError(ApiError error) {
        return response(error.status.value(), error.code, error.getMessage(), error.fields);
    }

    @ExceptionHandler(DataIntegrityViolationException.class)
    ResponseEntity<Map<String, Object>> integrity(DataIntegrityViolationException error) {
        if (error.getMostSpecificCause() instanceof java.sql.SQLException sql) {
            if ("23505".equals(sql.getSQLState())) {
                return apiError(ApiError.conflict("A record with the same key already exists"));
            }
            if ("23503".equals(sql.getSQLState())) {
                return apiError(ApiError.conflict("A related record is in use or changed concurrently"));
            }
        }
        return apiError(ApiError.invalid("body", "The supplied values violate a data constraint"));
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<Map<String, Object>> body(HttpMessageNotReadableException error) {
        String message = error.getMostSpecificCause() instanceof IllegalArgumentException cause
                ? cause.getMessage() : "Malformed or missing request body";
        return apiError(ApiError.invalid("body", message));
    }

    @ExceptionHandler(HttpMediaTypeNotAcceptableException.class)
    ResponseEntity<Void> notAcceptable() {
        return ResponseEntity.status(406).build();
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<Map<String, Object>> unexpected(Exception error, HttpServletRequest request) {
        if (error instanceof ErrorResponse webError) {
            int status = webError.getStatusCode().value();
            String code = status == 404 ? "NOT_FOUND" : status >= 500 ? "INTERNAL_ERROR" : "VALIDATION_FAILED";
            return response(status, code, webError.getBody().getDetail(), Map.of());
        }
        LoggerFactory.getLogger(getClass()).error("Request failed: {}", request.getRequestURI(), error);
        return response(500, "INTERNAL_ERROR", "The request could not be completed", Map.of());
    }

    private ResponseEntity<Map<String, Object>> response(int status, String error, String message,
                                                        Map<String, String> fields) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("status", status);
        body.put("error", error);
        body.put("message", message);
        if (!fields.isEmpty()) body.put("fields", fields);
        return ResponseEntity.status(status).body(body);
    }
}
