package com.sentinel.cases.domain;

/** Case workflow: OPEN -> IN_PROGRESS -> CLOSED (OPEN -> CLOSED allowed). Reopening is CLOSED -> IN_PROGRESS. */
public enum CaseStatus {
    OPEN, IN_PROGRESS, CLOSED
}
