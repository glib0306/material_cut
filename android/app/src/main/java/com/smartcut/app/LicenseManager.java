package com.smartcut.app;

import android.annotation.SuppressLint;
import android.content.Context;
import android.provider.Settings;

import com.smartcut.license.LicenseStatus;
import com.smartcut.license.LicenseVerifier;

import java.text.SimpleDateFormat;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/** Offline license state. The token is stored in meta.license_token and re-verified on every check. */
public final class LicenseManager {
    /** Features that need a valid license; everything else works without one (LICENSE_FORMAT.md). */
    public static final Set<String> REQUIRES_LICENSE = Collections.unmodifiableSet(new HashSet<>(Arrays.asList("export", "print")));

    private LicenseManager() {}

    @SuppressLint("HardwareIds")
    public static String machineId(Context c) {
        String androidId = Settings.Secure.getString(c.getContentResolver(), Settings.Secure.ANDROID_ID);
        return LicenseVerifier.machineIdForAndroidId(androidId == null ? "" : androidId);
    }

    public static String today() {
        return new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date());
    }

    public static LicenseStatus status(Context c) {
        String token = SmartCutApp.of(c).repo().getMeta("license_token");
        String mid = machineId(c);
        if (token == null) return new LicenseStatus(LicenseStatus.NONE, mid, null, null, null, "Not activated. Export and printing need a license.");
        return LicenseVerifier.verify(token, mid, today());
    }

    /** Verifies and, when valid, stores the token. Returns the verification result either way. */
    public static LicenseStatus activate(Context c, String token) {
        LicenseStatus st = LicenseVerifier.verify(token, machineId(c), today());
        if (st.isValid()) SmartCutApp.of(c).repo().setMeta("license_token", token.trim());
        return st;
    }

    public static void remove(Context c) {
        SmartCutApp.of(c).repo().setMeta("license_token", null);
    }

    public static boolean allowed(Context c, String feature) {
        return !REQUIRES_LICENSE.contains(feature) || status(c).isValid();
    }
}
