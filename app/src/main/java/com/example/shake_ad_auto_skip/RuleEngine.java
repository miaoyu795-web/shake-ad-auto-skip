package com.example.shake_ad_auto_skip;

import android.content.res.AssetManager;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONException;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.PatternSyntaxException;

public final class RuleEngine {
    private final Map<Integer, Rule> rules = new LinkedHashMap<>();
    final String loadReport;

    public RuleEngine(AssetManager assets) {
        StringBuilder errors = new StringBuilder();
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
                    rules.put(i + 1, new Rule(entries.getJSONObject(i)));
                } catch (JSONException | PatternSyntaxException e) {
                    errors.append("\n规则 #").append(i + 1).append(" 无效：").append(e.getMessage());
                    Log.w("RuleEngine", "Invalid rule #" + (i + 1), e);
                }
            }
        } catch (IOException | JSONException e) {
            rules.clear();
            errors.append("\n读取或解析失败：").append(e.getMessage());
            Log.e("RuleEngine", "Cannot load rules.json", e);
        }
        StringBuilder report = new StringBuilder("已加载 ").append(rules.size())
                .append(" 条规则 · 全屏证据扫描已启用 · assets/rules.json").append(errors);
        rules.forEach((id, rule) -> report.append("\n#").append(id).append(" ")
                .append(rule.packageName).append(" / ").append(rule.activity.pattern()));
        loadReport = report.toString();
        Log.i("RuleEngine", loadReport);
    }

    // 入口按包名确定时限和关键词。类名仅辅助判断页面，不授予点击权限。
    Rule forPackage(String pkg) {
        for (Rule rule : rules.values()) {
            if (rule.packageName.equals(pkg)) {
                return rule;
            }
        }
        return rules.isEmpty() ? null : new Rule(pkg);
    }

    public Rule match(String pkg, String cls) {
        return match(pkg, cls, new StringBuilder());
    }

    Rule match(String pkg, String cls, StringBuilder details) {
        if (pkg == null || cls == null) {
            return null;
        }
        Rule first = null;
        int otherPackages = 0;
        for (Map.Entry<Integer, Rule> item : rules.entrySet()) {
            Rule rule = item.getValue();
            if (!rule.packageName.equals(pkg)) {
                otherPackages++;
                continue;
            }
            boolean matches = rule.activity.matcher(cls).matches();
            details.append("\n#").append(item.getKey()).append(" ").append(rule.activity.pattern())
                    .append(matches ? " 匹配成功" : " 匹配失败（类名不符）");
            if (matches && first == null) {
                first = rule;
            }
        }
        if (rules.isEmpty()) {
            details.append("\n没有可用规则");
        } else if (otherPackages == rules.size()) {
            details.append("\n未配置此包名");
        }
        return first;
    }
}
