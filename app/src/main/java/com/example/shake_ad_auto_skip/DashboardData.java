package com.example.shake_ad_auto_skip;

import android.content.Context;
import android.content.SharedPreferences;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.regex.*;

// 学习记录与服务共用私有 JSON，统计和学习模式开关仍保存在前台偏好文件。
final class DashboardData {
    private final SharedPreferences prefs;
    private final LearnedRules store;
    private final Map<String,String> names = new HashMap<>();
    final JSONArray builtins;
    JSONArray learned;
    final List<Entry> entries = new ArrayList<>();
    Entry pending;
    int today;

    DashboardData(Context context) throws IOException, JSONException {
        prefs = context.getSharedPreferences("dashboard_local", Context.MODE_PRIVATE);
        store = new LearnedRules(context);
        learned = store.load(context);
        try (BufferedReader in = new BufferedReader(new InputStreamReader(
                context.getAssets().open("rules.json"), StandardCharsets.UTF_8))) {
            StringBuilder json = new StringBuilder();
            String line;
            while ((line = in.readLine()) != null) json.append(line);
            builtins = new JSONArray(json.toString());
        }
        names.put("tv.danmaku.bili", "哔哩哔哩");
        names.put("com.zhihu.android", "知乎");
        names.put("com.xingin.xhs", "小红书");
        names.put("com.sina.weibo", "微博");
        names.put("com.deepseek.chat", "DeepSeek");
        names.put("com.ss.android.article.news", "今日头条");
        names.put("com.bilibili.comic", "哔哩哔哩漫画");
        names.put("com.xtuone.android.syllabus", "超级课程表");
        names.put("com.onelap.bls.dear", "顽鹿运动");
        names.put("com.taobao.taobao", "淘宝");
        names.put("com.jingdong.app.mall", "京东");
        names.put("com.xunmeng.pinduoduo", "拼多多");
        names.put("com.ss.android.ugc.aweme", "抖音");
        names.put("com.sankuai.meituan", "美团");
        names.put("com.autonavi.minimap", "高德地图");
        names.put("com.netease.cloudmusic", "网易云音乐");
        names.put("com.eg.android.AlipayGphone", "支付宝");
        names.put("com.taobao.idlefish", "闲鱼");
        names.put("com.shizhuang.duapp", "得物");
        names.put("com.smile.gifmaker", "快手");
        names.put("com.baidu.searchbox", "百度");
        names.put("com.tencent.qqmusic", "QQ音乐");
        names.put("com.qiyi.video", "爱奇艺");
        names.put("com.tencent.qqlive", "腾讯视频");
        names.put("com.youku.phone", "优酷");
        names.put("com.sdu.didi.psnger", "滴滴出行");
        names.put("ctrip.android.view", "携程");
        names.put("com.dianping.v1", "大众点评");
        names.put("me.ele", "饿了么");
        names.put("com.alibaba.android.rimet", "钉钉");
        names.put("com.ss.android.lark", "飞书");
        names.put("com.tencent.wework", "企业微信");
    }

    String name(String pkg) { return names.getOrDefault(pkg, pkg); }

    static final class Entry {
        final String raw, time, pkg, activity, summary, touch;
        String tag;
        Entry(String raw) {
            this.raw = raw;
            time = raw.length() >= 19 ? raw.substring(0,19) : "";
            pkg = field(raw, "进入 ([a-zA-Z0-9_.]+) · (?:启动|未配置包名，已忽略)");
            activity = field(raw, "ms 窗口 ([^\\s]+)");
            String reason = field(raw, "停止原因=([^\\n·]+)");
            boolean sent = raw.contains("ACTION_CLICK=true") || raw.contains("手势结果=已完成");
            String candidate = field(raw, "证据=[A-F] ([^\\n]+?) 候选=\\d+");
            touch = candidate.isEmpty() ? "" : "文字 " + field(candidate,"text=(.*?) className=")
                    + "\nviewId " + field(candidate,"viewId=(\\S+)") + "\n"
                    + field(candidate,"bounds=(\\S+)") + "  " + field(candidate,"区域=(\\S+)");
            if (raw.contains("已学习")) tag = "已学习";
            else if (raw.contains("已跳过成功") || (sent && reason.contains("广告证据消失"))) tag = "已跳过";
            else if (pkg.isEmpty() && raw.contains("已加载")) tag = "服务启动";
            else if (reason.contains("用户") || reason.contains("切包") || reason.contains("熄屏")
                    || reason.contains("断开") || sent) tag = "已停止";
            else if (raw.contains("未配置包名，已忽略") || raw.contains("通用检测") || raw.contains("未匹配")) tag = "未匹配";
            else if (raw.contains("已配置包名") || raw.contains("未找到")) tag = "命中未找到";
            else tag = "已停止";
            summary = raw.endsWith("未配置包名，已忽略") ? "未配置包名，已忽略"
                    : !reason.isEmpty() ? reason.trim() : field(raw,"·\\s*([^\\n]+)");
        }
        static String field(String raw,String regex) {
            Matcher m = Pattern.compile(regex).matcher(raw);
            return m.find() ? m.group(1) : "";
        }
    }

    boolean learning() { return prefs.getBoolean("learning", false); }

    void setLearning(boolean enabled) {
        prefs.edit().putBoolean("learning",enabled).putString("since",stamp("yyyy-MM-dd HH:mm:ss")).apply();
        pending = null;
    }

    private String stamp(String format) {
        return new SimpleDateFormat(format,Locale.ROOT).format(new Date());
    }

    void refresh(List<String> raw) {
        entries.clear();
        pending = null;
        String day = stamp("yyyy-MM-dd");
        Set<String> seen = new HashSet<>();
        if (day.equals(prefs.getString("day",""))) seen.addAll(prefs.getStringSet("seen",Collections.emptySet()));
        for (String text : raw) {
            Entry e = new Entry(text);
            entries.add(e);
            if (e.time.startsWith(day) && "已跳过".equals(e.tag)) seen.add(e.time + e.pkg);
            for(int i=0;i<learned.length();i++){
                JSONObject record=learned.optJSONObject(i);
                if(e.time.equals(record.optString("time")) && e.pkg.equals(record.optString("package"))){
                    e.tag="已学习";
                    break;
                }
            }
            if (learning() && pending == null && !e.pkg.isEmpty() && !e.touch.isEmpty()
                    && e.time.compareTo(prefs.getString("since","")) > 0) pending = e;
        }
        today = seen.size();
        prefs.edit().putString("day",day).putStringSet("seen",seen).apply();
    }

    void confirm() throws JSONException, IOException {
        Entry e = pending;
        if (e == null) return;
        for (int i=0;i<learned.length();i++) {
            JSONObject r=learned.getJSONObject(i);
            if (e.pkg.equals(r.optString("package")) && e.activity.equals(r.optString("activity"))
                    && e.touch.equals(r.optString("touch"))) {
                setLearning(false);
                return;
            }
        }
        JSONArray updated = new JSONArray(learned.toString());
        updated.put(new JSONObject().put("package",e.pkg).put("activity",e.activity)
                .put("touch",e.touch).put("enabled",true).put("time",e.time));
        save(updated);
        setLearning(false);
    }

    void save(JSONArray updated) throws IOException, JSONException {
        store.save(updated);
        learned = updated;
    }
}
