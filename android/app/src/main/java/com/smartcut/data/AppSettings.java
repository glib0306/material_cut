package com.smartcut.data;

import com.smartcut.core.SolverSettings;

import org.json.JSONObject;

/** App preferences stored in meta.app_settings (JSON). Storage stays in mm; lengthUnit is display only. */
public final class AppSettings {
    public String language = "en";
    public String lengthUnit = "mm";
    public int decimals = 1;
    public String companyName = "";
    /** Solver defaults for new projects (mobile default time limit 5 s). */
    public SolverSettings defaultSolver = new SolverSettings();

    public static AppSettings fromJson(JSONObject o) {
        AppSettings s = new AppSettings();
        if (o == null) return s;
        s.language = o.optString("language", s.language);
        s.lengthUnit = o.optString("lengthUnit", s.lengthUnit);
        s.decimals = o.optInt("decimals", s.decimals);
        s.companyName = o.optString("companyName", s.companyName);
        s.defaultSolver = CoreJson.settingsFromJson(o.optJSONObject("defaultSolver"));
        return s;
    }

    public JSONObject toJson() {
        JSONObject o = new JSONObject();
        Json.put(o, "language", language);
        Json.put(o, "lengthUnit", lengthUnit);
        Json.put(o, "decimals", decimals);
        Json.put(o, "companyName", companyName);
        Json.put(o, "defaultSolver", CoreJson.settingsToJson(defaultSolver));
        return o;
    }
}
