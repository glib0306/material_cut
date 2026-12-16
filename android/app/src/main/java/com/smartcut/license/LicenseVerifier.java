package com.smartcut.license;

import org.json.JSONObject;

import java.nio.charset.Charset;
import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.X509EncodedKeySpec;
import java.util.Locale;

/** Offline license check, pure Java (no Android imports) so it runs in JVM tests. */
public final class LicenseVerifier {
    /** SPKI DER, base64: shared/license/smartcut_public.b64. */
    public static final String PUBLIC_KEY_B64 =
            "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEyVFI+s9/Bc1erltTA+mP9jZQD192o+CVcsapMgp6Y/w5MbE99nnWGF1HTqjovVIt7+no2spdka3JZEsuLmShDQ==";

    private static final Charset UTF8 = Charset.forName("UTF-8");
    private static final Charset ASCII = Charset.forName("US-ASCII");

    private LicenseVerifier() {}

    /** XXXX-XXXX-XXXX-XXXX: first 8 bytes of SHA-256("smartcut|android|" + ANDROID_ID), upper-case hex. */
    public static String machineIdForAndroidId(String androidId) {
        return formatMachineId("smartcut|android|" + (androidId == null ? "" : androidId));
    }

    public static String formatMachineId(String seed) {
        try {
            byte[] h = MessageDigest.getInstance("SHA-256").digest(seed.getBytes(UTF8));
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < 8; i++) {
                if (i > 0 && i % 2 == 0) sb.append('-');
                sb.append(String.format(Locale.US, "%02X", h[i] & 0xff));
            }
            return sb.toString();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    public static LicenseStatus verify(String tokenRaw, String machineId, String today) {
        return verify(tokenRaw, machineId, today, PUBLIC_KEY_B64);
    }

    /** Checks in order: format, signature, machine, expiry. {@code today} is the local date YYYY-MM-DD. */
    public static LicenseStatus verify(String tokenRaw, String mid, String today, String publicKeyB64) {
        String token = tokenRaw == null ? "" : tokenRaw.trim();
        String[] parts = token.split("\\.", -1);
        if (parts.length != 3 || !"SC1".equals(parts[0]))
            return bad(LicenseStatus.MALFORMED, mid, "This is not a SmartCut license code.");
        JSONObject payload;
        try {
            payload = new JSONObject(new String(Base64Url.decode(parts[1]), UTF8));
        } catch (Exception e) {
            return bad(LicenseStatus.MALFORMED, mid, "The license code is damaged (payload unreadable).");
        }
        Object v = payload.opt("v");
        Object pmid = payload.opt("mid");
        Object until = payload.opt("until");
        if (!(v instanceof Number) || ((Number) v).doubleValue() != 1 || !(pmid instanceof String) || !(until instanceof String))
            return bad(LicenseStatus.MALFORMED, mid, "The license code is damaged (unknown version).");
        boolean ok;
        try {
            PublicKey key = KeyFactory.getInstance("EC").generatePublic(new X509EncodedKeySpec(Base64Url.decode(publicKeyB64)));
            Signature sig = Signature.getInstance("SHA256withECDSA");
            sig.initVerify(key);
            sig.update((parts[0] + "." + parts[1]).getBytes(ASCII));
            ok = sig.verify(Base64Url.decode(parts[2]));
        } catch (Exception e) {
            ok = false;
        }
        String type = payload.optString("type", "");
        String to = payload.optString("to", "");
        String u = (String) until;
        String validUntil = "lifetime".equals(u) ? "Lifetime" : u;
        if (!ok)
            return bad(LicenseStatus.BAD_SIGNATURE, mid, "The license signature is not valid. The code was changed or not issued by SmartCut.");
        if (!((String) pmid).toUpperCase(Locale.US).equals(mid.toUpperCase(Locale.US)))
            return new LicenseStatus(LicenseStatus.WRONG_MACHINE, mid, type, to, validUntil,
                    "This license is for machine " + pmid + ", not this device (" + mid + ").");
        if (!"lifetime".equals(u) && !(u.compareTo(today) >= 0))
            return new LicenseStatus(LicenseStatus.EXPIRED, mid, type, to, validUntil, "This license expired on " + u + ".");
        return new LicenseStatus(LicenseStatus.VALID, mid, type, to, validUntil, "License activated.");
    }

    private static LicenseStatus bad(String state, String mid, String msg) {
        return new LicenseStatus(state, mid, null, null, null, msg);
    }
}
