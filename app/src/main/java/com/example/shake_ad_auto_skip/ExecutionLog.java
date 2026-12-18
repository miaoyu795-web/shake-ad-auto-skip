package com.example.shake_ad_auto_skip;

import android.content.Context;
import android.content.SharedPreferences;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

final class ExecutionLog {
    static final int LIMIT = 100;
    private static final String NEXT = "next";
    private final SharedPreferences prefs;

    ExecutionLog(Context context) {
        prefs = context.getSharedPreferences("execution_log", Context.MODE_PRIVATE);
    }

    // 服务和界面均在主线程访问。写满后循环覆盖最早的一条。
    String recordMatch(String pkg, String cls, String pattern) {
        int slot = prefs.getInt(NEXT, 0);
        String key = "entry_" + slot;
        String time = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT).format(new Date());
        String entry = time + "  ·  命中规则 " + pattern + "\n" + pkg + "\n" + cls;
        prefs.edit().putString(key, entry).putInt(NEXT, (slot + 1) % LIMIT).apply();
        return key;
    }

    void recordClick(String key, String keyword) {
        String entry = prefs.getString(key, null);
        if (entry != null) {
            prefs.edit().putString(key, entry + "\n已点击「" + keyword + "」").apply();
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
        prefs.edit().clear().apply();
    }
}
