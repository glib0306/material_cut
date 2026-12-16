package com.smartcut.data;

/** An error whose message is meant for the user (validation, state rules). */
public class UserError extends RuntimeException {
    public UserError(String message) {
        super(message);
    }
}
