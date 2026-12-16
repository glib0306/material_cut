package com.smartcut.core;

import com.smartcut.data.CoreJson;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/** Loads the shared fixtures directly from ../shared so desktop and Android never drift. */
public final class Fixtures {
    private Fixtures() {}

    public static File sharedDir() {
        String prop = System.getProperty("smartcut.shared");
        if (prop != null && new File(prop).isDirectory()) return new File(prop);
        // Fallbacks: test working directory is android/app (Gradle) or android/.
        for (String c : new String[]{"../../shared", "../shared", "shared"}) {
            File f = new File(c);
            if (new File(f, "fixtures/acceptance.json").isFile()) return f;
        }
        throw new IllegalStateException("Cannot find the shared directory (set -Dsmartcut.shared)");
    }

    public static String read(String rel) throws IOException {
        return new String(Files.readAllBytes(new File(sharedDir(), rel).toPath()), StandardCharsets.UTF_8);
    }

    public static JSONArray cases() throws Exception {
        return new JSONObject(read("fixtures/acceptance.json")).getJSONArray("cases");
    }

    /** shared/fixtures/shapes.json (SH-01..SH-07): same format, extra expectations. */
    public static JSONArray shapeCases() throws Exception {
        return new JSONObject(read("fixtures/shapes.json")).getJSONArray("cases");
    }

    public static JSONObject shapeCaseById(String id) throws Exception {
        JSONArray a = shapeCases();
        for (int i = 0; i < a.length(); i++) if (id.equals(a.getJSONObject(i).getString("id"))) return a.getJSONObject(i);
        throw new IllegalArgumentException(id);
    }

    public static JSONObject caseById(String id) throws Exception {
        JSONArray a = cases();
        for (int i = 0; i < a.length(); i++) if (id.equals(a.getJSONObject(i).getString("id"))) return a.getJSONObject(i);
        throw new IllegalArgumentException(id);
    }

    /** Like toProblem() in run.ts: defaults merged with the case settings. */
    public static Problem toProblem(JSONObject c) throws Exception {
        return CoreJson.problemFromJson(c.getJSONObject("problem"));
    }
}
