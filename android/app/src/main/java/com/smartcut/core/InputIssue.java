package com.smartcut.core;

public final class InputIssue {
    public String severity;
    public String code;
    public String message;
    public String itemId;

    public InputIssue(String severity, String code, String message, String itemId) {
        this.severity = severity;
        this.code = code;
        this.message = message;
        this.itemId = itemId;
    }

    public boolean isError() {
        return "error".equals(severity);
    }
}
