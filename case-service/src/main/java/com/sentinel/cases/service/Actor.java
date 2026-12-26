package com.sentinel.cases.service;

/** Who is calling, as far as business rules care: a username and whether they hold SUPERVISOR or ADMIN. */
public record Actor(String username, boolean privileged) {
}
