package com.sentinel.cases.alerts;

/** The payload can never be processed (bad JSON, failed validation). Retrying won't help, so it skips retries. */
public class InvalidAlertException extends RuntimeException {

    public InvalidAlertException(String message, Throwable cause) {
        super(message, cause);
    }
}
