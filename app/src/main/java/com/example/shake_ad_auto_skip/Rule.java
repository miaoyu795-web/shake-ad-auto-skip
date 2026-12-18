package com.example.shake_ad_auto_skip;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.regex.Pattern;

public final class Rule {
    final String packageName;
    final Pattern activity;
    final String[] keywords;
    final int delayMs;

    Rule(JSONObject json) throws JSONException {
        packageName = requireText(json.get("package"));
        activity = Pattern.compile(requireText(json.get("activity")));

        JSONArray words = json.getJSONArray("keywords");
        if (words.length() == 0) {
            throw new JSONException("keywords must not be empty");
        }
        keywords = new String[words.length()];
        for (int i = 0; i < words.length(); i++) {
            keywords[i] = requireText(words.get(i));
        }

        Object delay = json.get("delayMs");
        if (!(delay instanceof Integer) || (Integer) delay < 0) {
            throw new JSONException("delayMs must be a non-negative integer");
        }
        delayMs = (Integer) delay;
    }

    private static String requireText(Object value) throws JSONException {
        if (!(value instanceof String) || ((String) value).trim().isEmpty()) {
            throw new JSONException("Expected a non-empty string");
        }
        return (String) value;
    }
}
