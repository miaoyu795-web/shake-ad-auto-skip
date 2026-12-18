package com.example.shake_ad_auto_skip;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.Arrays;
import java.util.List;
import java.util.regex.Pattern;

public final class Rule {
    private static final List<String> ALLOWED = Arrays.asList("跳过", "Skip", "跳过广告", "关闭广告", "跳");
    final String packageName;
    final Pattern activity;
    final String[] keywords;
    final int delayMs;
    final int windowMs;
    final boolean generic;

    // 未配置的第三方应用只临时观察，不写回规则数组，也不启用专用坐标。
    Rule(String pkg) {
        packageName = pkg;
        activity = Pattern.compile("(?!)");
        keywords = new String[]{"跳过", "Skip", "跳过广告", "关闭广告"};
        delayMs = 0;
        windowMs = 12000;
        generic = true;
    }

    Rule(JSONObject json) throws JSONException {
        packageName = requireText(json.get("package"));
        activity = Pattern.compile(requireText(json.get("activity")));
        generic = false;

        JSONArray words = json.getJSONArray("keywords");
        if (words.length() == 0) {
            throw new JSONException("keywords must not be empty");
        }
        keywords = new String[words.length()];
        for (int i = 0; i < words.length(); i++) {
            keywords[i] = requireText(words.get(i));
            if (!ALLOWED.contains(keywords[i])) {
                throw new JSONException("Unsupported skip keyword");
            }
        }

        Object delay = json.get("delayMs");
        if (!(delay instanceof Integer) || (Integer) delay < 0) {
            throw new JSONException("delayMs must be a non-negative integer");
        }
        delayMs = (Integer) delay;
        Object window = json.has("windowMs") ? json.get("windowMs") : 12000;
        if (!(window instanceof Integer) || (Integer) window <= delayMs) {
            throw new JSONException("windowMs must be an integer greater than delayMs");
        }
        windowMs = (Integer) window;
    }

    private static String requireText(Object value) throws JSONException {
        if (!(value instanceof String) || ((String) value).trim().isEmpty()) {
            throw new JSONException("Expected a non-empty string");
        }
        return (String) value;
    }
}
