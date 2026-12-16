package com.smartcut.license;

import com.smartcut.core.Fixtures;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class LicenseVectorsTest {

    @Test
    public void testVectors() throws Exception {
        JSONObject doc = new JSONObject(Fixtures.read("license/test-vectors.json"));
        String mid = doc.getString("machineId");
        String today = doc.getString("today");
        JSONArray cases = doc.getJSONArray("cases");
        assertTrue(cases.length() >= 5);
        for (int i = 0; i < cases.length(); i++) {
            JSONObject c = cases.getJSONObject(i);
            String m = c.has("machineId") ? c.getString("machineId") : mid;
            LicenseStatus st = LicenseVerifier.verify(c.getString("token"), m, today);
            assertEquals(c.getString("name"), c.getString("expect"), st.state);
            if (c.has("type")) assertEquals(c.getString("name") + " type", c.getString("type"), st.type);
        }
    }

    @Test
    public void embeddedKeyMatchesSharedFile() throws Exception {
        assertEquals(Fixtures.read("license/smartcut_public.b64").trim(), LicenseVerifier.PUBLIC_KEY_B64);
    }

    @Test
    public void validLifetimeDetails() throws Exception {
        JSONObject doc = new JSONObject(Fixtures.read("license/test-vectors.json"));
        LicenseStatus st = LicenseVerifier.verify(doc.getJSONArray("cases").getJSONObject(0).getString("token"),
                "bc4f-7d29-91a6-e3f2", "2026-12-16");
        assertEquals(LicenseStatus.VALID, st.state); // machine id compare is case-insensitive
        assertEquals("Test Company", st.licensedTo);
        assertEquals("Lifetime", st.validUntil);
    }

    @Test
    public void machineIdFormat() {
        String id = LicenseVerifier.machineIdForAndroidId("9774d56d682e549c");
        assertTrue(id, id.matches("[0-9A-F]{4}-[0-9A-F]{4}-[0-9A-F]{4}-[0-9A-F]{4}"));
        assertEquals(id, LicenseVerifier.machineIdForAndroidId("9774d56d682e549c"));
        // Same hashing as the desktop formatMachineId: sha256 hex, first 16 chars, grouped.
        assertEquals("E3B0-C442-98FC-1C14", LicenseVerifier.formatMachineId(""));
    }

    @Test
    public void base64RoundTrip() {
        byte[] b = {0, 1, 2, (byte) 250, (byte) 255, 7, 8};
        for (int n = 0; n <= b.length; n++) {
            byte[] s = java.util.Arrays.copyOf(b, n);
            String enc = Base64Url.encode(s);
            org.junit.Assert.assertArrayEquals(s, Base64Url.decode(enc));
            org.junit.Assert.assertArrayEquals(s, Base64Url.decode(enc.replace('+', '-').replace('/', '_').replace("=", "")));
        }
    }
}
