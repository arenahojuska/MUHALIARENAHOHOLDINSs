package com.tcm.service;

/** A sign-in problem. status is the HTTP status to answer with (401 not signed in / wrong password, 429 locked). */
public class AuthException extends RuntimeException {
    private final int status;

    public AuthException(int status, String message) {
        super(message);
        this.status = status;
    }

    public int getStatus() { return status; }
}
