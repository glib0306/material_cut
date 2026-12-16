package com.smartcut.data;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** org.json helpers that turn the (Android-checked) JSONException into a runtime error. */
public final class Json {
    private Json() {}

    public static JSONObject obj(String s) {
        try {
            return new JSONObject(s);
        } catch (JSONException e) {
            throw new UserError("Invalid JSON: " + e.getMessage());
        }
    }

    public static JSONArray arr(String s) {
        try {
            return new JSONArray(s);
        } catch (JSONException e) {
            throw new UserError("Invalid JSON: " + e.getMessage());
        }
    }

    public static JSONObject put(JSONObject o, String k, Object v) {
        try {
            o.put(k, v == null ? JSONObject.NULL : v);
            return o;
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    public static JSONObject copy(JSONObject o) {
        return obj(o.toString());
    }
}
