package com.sentinel.cases.security;

/** The three roles from the architecture. Spring prefixes them with ROLE_ internally. */
public final class Roles {
    public static final String ANALYST = "ANALYST";
    public static final String SUPERVISOR = "SUPERVISOR";
    public static final String ADMIN = "ADMIN";

    private Roles() {
    }
}
