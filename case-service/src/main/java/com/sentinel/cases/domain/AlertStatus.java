package com.sentinel.cases.domain;

/** OPEN when raised, IN_REVIEW once a case is opened for it, CLOSED when that case closes. */
public enum AlertStatus {
    OPEN, IN_REVIEW, CLOSED
}
