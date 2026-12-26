package com.sentinel.cases.service;

/** Business-rule failures. The web layer maps each to an HTTP status in one place (ApiExceptionHandler). */
public final class ApiExceptions {

    private ApiExceptions() {
    }

    /** 404 */
    public static class NotFoundException extends RuntimeException {
        public NotFoundException(String message) { super(message); }
    }

    /** 409. {@code code} tells clients why: STALE_VERSION, INVALID_TRANSITION, CASE_EXISTS. */
    public static class ConflictException extends RuntimeException {
        private final String code;
        public ConflictException(String code, String message) { super(message); this.code = code; }
        public String code() { return code; }
    }

    /** 400 for rule violations a JSON schema can't express (e.g. closing without a disposition). */
    public static class InvalidRequestException extends RuntimeException {
        public InvalidRequestException(String message) { super(message); }
    }
}
