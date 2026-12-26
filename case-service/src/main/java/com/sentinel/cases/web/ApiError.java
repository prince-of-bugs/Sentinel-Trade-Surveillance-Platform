package com.sentinel.cases.web;

import java.time.Instant;
import java.util.List;

/** The one error shape every endpoint returns. {@code code} is machine-readable, {@code message} is for humans. */
public record ApiError(Instant timestamp, int status, String code, String message, List<String> details) {

    public static ApiError of(int status, String code, String message) {
        return new ApiError(Instant.now(), status, code, message, List.of());
    }

    public static ApiError of(int status, String code, String message, List<String> details) {
        return new ApiError(Instant.now(), status, code, message, details);
    }
}
