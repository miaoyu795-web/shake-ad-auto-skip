package com.example.shake_ad_auto_skip;

import android.content.res.AssetManager;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONException;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.PatternSyntaxException;

public final class RuleEngine {
    private final List<Rule> rules = new ArrayList<>();

    public RuleEngine(AssetManager assets) {
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                assets.open("rules.json"), StandardCharsets.UTF_8))) {
            StringBuilder text = new StringBuilder();
            String line;
            while ((line = reader.readLine()) != null) {
                text.append(line).append('\n');
            }

            JSONArray entries = new JSONArray(text.toString());
            for (int i = 0; i < entries.length(); i++) {
                try {
                    rules.add(new Rule(entries.getJSONObject(i)));
                } catch (JSONException | PatternSyntaxException e) {
                    Log.w("RuleEngine", "Invalid rule at index " + i, e);
                }
            }
        } catch (IOException | JSONException e) {
            rules.clear();
            Log.e("RuleEngine", "Cannot load rules.json", e);
        }
    }

    public Rule match(String pkg, String cls) {
        if (pkg == null || cls == null) {
            return null;
        }
        for (Rule rule : rules) {
            if (rule.packageName.equals(pkg) && rule.activity.matcher(cls).matches()) {
                return rule;
            }
        }
        return null;
    }
}
