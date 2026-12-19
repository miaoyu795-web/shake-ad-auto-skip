package com.example.shake_ad_auto_skip;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.AtomicFile;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

/** 服务和界面在同一进程。只在加载或保存时更新索引，窗口事件不读磁盘。 */
final class LearnedRules {
    private static final String LEGACY_KEY = "learned_rules";
    private static Map<String, Rule> enabled = Collections.emptyMap();
    private final AtomicFile file;
    private boolean readOnly;

    LearnedRules(Context context) {
        file = new AtomicFile(new File(context.getFilesDir(), "learned_rules.json"));
    }

    static Rule forPackage(String pkg) {
        return enabled.get(pkg);
    }

    JSONArray load(Context context) {
        enabled = Collections.emptyMap();
        try {
            SharedPreferences old = context.getSharedPreferences("dashboard_local", Context.MODE_PRIVATE);
            JSONArray records;
            if (file.getBaseFile().exists() || new File(file.getBaseFile() + ".bak").exists()) {
                records = new JSONArray(new String(file.readFully(), StandardCharsets.UTF_8));
                enabled = index(records);
            } else if (old.contains(LEGACY_KEY)) {
                records = new JSONArray(old.getString(LEGACY_KEY, "[]"));
                save(records);
            } else {
                return new JSONArray();
            }
            // 仅在文件可用后移除旧副本，禁用或清空后不能从旧偏好恢复授权。
            if (old.contains(LEGACY_KEY)) old.edit().remove(LEGACY_KEY).apply();
            return records;
        } catch (IOException | JSONException | ClassCastException e) {
            readOnly = true;
            Log.w("LearnedRules", "学习规则读取失败，本次仅使用内置规则", e);
            return new JSONArray();
        }
    }

    private static Map<String, Rule> index(JSONArray records) throws JSONException {
        Map<String, Rule> result = new HashMap<>();
        for (int i = 0; i < records.length(); i++) {
            JSONObject row = records.getJSONObject(i);
            Object pkg = row.opt("package");
            if (pkg instanceof String && !((String) pkg).isEmpty()
                    && Boolean.TRUE.equals(row.opt("enabled"))) {
                result.put((String) pkg, new Rule((String) pkg));
            }
        }
        return result;
    }

    void save(JSONArray records) throws IOException, JSONException {
        if (readOnly) throw new IOException("原学习记录不可读，已保留");
        Map<String, Rule> updated = index(records);
        byte[] bytes = records.toString().getBytes(StandardCharsets.UTF_8);
        FileOutputStream out = file.startWrite();
        try {
            out.write(bytes);
            file.finishWrite(out);
        } catch (IOException e) {
            file.failWrite(out);
            throw e;
        }
        enabled = updated;
    }
}
