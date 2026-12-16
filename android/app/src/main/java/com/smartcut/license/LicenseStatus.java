package com.smartcut.license;

/** Result of a license check (LICENSE_FORMAT.md). */
public final class LicenseStatus {
    public static final String VALID = "valid";
    public static final String MALFORMED = "malformed";
    public static final String BAD_SIGNATURE = "bad-signature";
    public static final String WRONG_MACHINE = "wrong-machine";
    public static final String EXPIRED = "expired";
    public static final String NONE = "none";

    public final String state;
    public final String machineId;
    public final String type;
    public final String licensedTo;
    /** "Lifetime" or YYYY-MM-DD. */
    public final String validUntil;
    public final String message;

    public LicenseStatus(String state, String machineId, String type, String licensedTo, String validUntil, String message) {
        this.state = state;
        this.machineId = machineId;
        this.type = type;
        this.licensedTo = licensedTo;
        this.validUntil = validUntil;
        this.message = message;
    }

    public boolean isValid() {
        return VALID.equals(state);
    }
}
