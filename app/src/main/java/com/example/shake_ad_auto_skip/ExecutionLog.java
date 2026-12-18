package com.example.shake_ad_auto_skip;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.SystemClock;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

final class ExecutionLog {
    static final int LIMIT = 100;
    private static final String NEXT = "next";
    private static final long DEDUP_MS = 2000L;
    private final SharedPreferences prefs;
    private final Map<String, RecentWindow> recent = new HashMap<>();

    private static final class RecentWindow {
        final long time;
        final String key;

        RecentWindow(long time, String key) {
            this.time = time;
            this.key = key;
        }
    }

    ExecutionLog(Context context) {
        prefs = context.getSharedPreferences("execution_log", Context.MODE_PRIVATE);
    }

    // 服务和界面均在主线程访问。写满后循环覆盖最早的一条。
    String recordWindow(String pkg, String cls, String pattern, String details) {
        long now = SystemClock.elapsedRealtime();
        String id = pkg + "/" + cls;
        RecentWindow previous = recent.get(id);
        if (previous != null && now - previous.time < DEDUP_MS && prefs.contains(previous.key)) {
            return previous.key;
        }

        String status = pattern == null ? "未匹配" : "命中规则 " + pattern;
        String key = append(status + "\n" + pkg + "\n" + cls + details);
        recent.values().removeIf(row -> now - row.time >= DEDUP_MS);
        recent.put(id, new RecentWindow(now, key));
        return key;
    }

    String append(String message) {
        int slot = prefs.getInt(NEXT, 0);
        String key = "entry_" + slot;
        recent.values().removeIf(row -> key.equals(row.key));
        String time = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT).format(new Date());
        String entry = time + "  ·  " + message;
        prefs.edit().putString(key, entry).putInt(NEXT, (slot + 1) % LIMIT).apply();
        return key;
    }

    void recordResult(String key, String result) {
        if (key == null) {
            return;
        }
        String entry = prefs.getString(key, null);
        if (entry != null) {
            prefs.edit().putString(key, entry + "\n" + result).apply();
        }
    }

    List<String> latest() {
        List<String> entries = new ArrayList<>();
        int next = prefs.getInt(NEXT, 0);
        for (int i = 1; i <= LIMIT; i++) {
            int slot = (next + LIMIT - i) % LIMIT;
            String entry = prefs.getString("entry_" + slot, null);
            if (entry == null) {
                break;
            }
            entries.add(entry);
        }
        return entries;
    }

    void clear() {
        recent.clear();
        prefs.edit().clear().apply();
    }
}
