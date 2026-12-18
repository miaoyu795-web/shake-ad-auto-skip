package com.example.shake_ad_auto_skip;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.graphics.Point;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.TextUtils;
import android.util.Log;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;

import java.util.Locale;

public class SkipService extends AccessibilityService {
    private static final String SETTINGS_PACKAGE = "com.android.settings";
    private static final long CLICK_COOLDOWN_MS = 1500L;
    private static final long RETRY_MS = 500L;
    private static final int MAX_RETRIES = 10;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private RuleEngine ruleEngine;
    private ExecutionLog executionLog;
    private WindowTask current;
    private long stateVersion;
    private long lastClickTime = -CLICK_COOLDOWN_MS;

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        if (event == null || ruleEngine == null || TextUtils.isEmpty(event.getPackageName())) {
            return;
        }
        int type = event.getEventType();
        if (type != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
                && type != AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED) {
            return;
        }
        String pkg = event.getPackageName().toString();
        CharSequence name = event.getClassName();
        String cls = name == null ? "" : name.toString();
        Log.i("SkipService", "window: " + pkg + " / " + cls);

        // 后台控件刷新不代表前台切换。只用状态事件识别 Activity。
        if (type == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED) {
            return;
        }
        long age = Math.max(0L, SystemClock.uptimeMillis() - event.getEventTime());
        handleState(pkg, cls, SystemClock.elapsedRealtime() - age, ++stateVersion, 0);
    }

    private void handleState(String pkg, String cls, long started, long version, int checks) {
        if (version != stateVersion || ruleEngine == null) {
            return;
        }
        if (SETTINGS_PACKAGE.equals(pkg)) {
            leavePackage("进入系统设置");
            return;
        }
        if (checks > 0 || (current != null && !current.rule.packageName.equals(pkg))) {
            AccessibilityNodeInfo active = SkipFinder.foreground(this);
            if (active == null || !TextUtils.equals(pkg, active.getPackageName())
                    || !isApplicationWindow(active)) {
                // 切换应用时，事件可能比新窗口的根节点先到。核实前保留旧任务。
                if (checks < 2) {
                    handler.postDelayed(() -> handleState(pkg, cls, started, version, checks + 1), 120L);
                }
                return;
            }
            leavePackage("前台已切换到 " + pkg);
        }
        if (cls.isEmpty() || getPackageName().equals(pkg)) {
            return;
        }
        boolean protectedPage = isProtected(pkg, cls);
        if (current != null) {
            current.protectedPage = protectedPage;
            if (cls.endsWith("Activity") || cls.contains("LauncherActivity")) {
                current.launcher = cls.contains("LauncherActivity");
            }
        }
        if (protectedPage) {
            return;
        }

        StringBuilder details = new StringBuilder();
        Rule rule = ruleEngine.match(pkg, cls, details);
        if (rule == null) {
            if (current == null && isThirdPartyApp(pkg)) {
                executionLog.recordWindow(pkg, cls, null, details.toString());
            }
            return;
        }
        if (current != null) {
            if (!cls.equals(current.cls)) {
                current.cls = cls;
                String note = current.finished ? "本次开屏已结束，不重复点击" : "同包命中，复用查找任务";
                executionLog.recordResult(current.key, note + " · " + cls + details);
            }
            return;
        }

        String key = executionLog.recordWindow(pkg, cls, rule.activity.pattern(), details.toString());
        current = new WindowTask(rule, cls, key, started);
        current.schedule(Math.max(0L, started + rule.delayMs - SystemClock.elapsedRealtime()));
    }

    // 同一包只保留一次开屏机会。切换 Activity、弹窗或重复命中均不延长截止时间。
    private final class WindowTask implements Runnable {
        final Rule rule;
        final String key;
        final long started;
        final long deadline;
        String cls;
        String summary = "可见节点摘要 0 条";
        int attempts;
        boolean launcher;
        boolean protectedPage;
        boolean fallbackSent;
        boolean finished;

        WindowTask(Rule rule, String cls, String key, long started) {
            this.rule = rule;
            this.cls = cls;
            this.key = key;
            this.started = started;
            deadline = started + rule.windowMs;
            launcher = cls.contains("LauncherActivity");
        }

        void schedule(long delay) {
            if (finished || current != this) {
                return;
            }
            if (attempts > MAX_RETRIES || SystemClock.elapsedRealtime() + delay >= deadline) {
                notFound();
            } else {
                handler.postDelayed(this, delay);
            }
        }

        void notFound() {
            finish("命中但未找到跳过按钮（共 " + attempts + " 次查找）\n" + summary);
        }

        void finish(String result) {
            if (!finished) {
                finished = true;
                handler.removeCallbacks(this);
                executionLog.recordResult(key, result);
                summary = "";
                Log.i("SkipService", rule.packageName + " / " + cls + " · " + result.split("\n", 2)[0]);
            }
        }

        @Override
        public void run() {
            if (finished || current != this) {
                return;
            }
            long now = SystemClock.elapsedRealtime();
            if (now >= deadline) {
                notFound();
                return;
            }
            long cooldown = CLICK_COOLDOWN_MS - (now - lastClickTime);
            if (cooldown > 0) {
                schedule(cooldown);
                return;
            }

            AccessibilityNodeInfo active = SkipFinder.foreground(SkipService.this);
            if (active == null) {
                schedule(RETRY_MS);
                return;
            }
            CharSequence owner = active.getPackageName();
            if (!TextUtils.equals(rule.packageName, owner)) {
                if (SETTINGS_PACKAGE.contentEquals(owner) || isApplicationWindow(active)) {
                    leavePackage("前台已切换到 " + owner);
                } else {
                    schedule(RETRY_MS);
                }
                return;
            }
            if (protectedPage || isProtected(owner, active.getClassName())) {
                schedule(RETRY_MS);
                return;
            }

            attempts++;
            SkipFinder finder = new SkipFinder(SkipService.this, rule, deadline);
            finder.scan(active);
            summary = finder.failureDetails();
            String keyword = finder.clickNode();
            if (keyword != null) {
                clicked(keyword);
                return;
            }
            if (finder.center != null && sendTap(finder, finder.center, false)) {
                return;
            }
            if (rule.fallbackTopRight && launcher && !fallbackSent
                    && SystemClock.elapsedRealtime() - started >= ZhihuSplash.WAIT_MS) {
                fallbackSent = true;
                if (sendTap(finder, ZhihuSplash.topRight(SkipService.this), true)) {
                    return;
                }
                executionLog.recordResult(key, "知乎右上角兜底点击未发送（遮挡或系统拒绝）");
            }
            schedule(RETRY_MS);
        }

        private boolean sendTap(SkipFinder finder, Point point, boolean fallback) {
            String label = "坐标 (" + point.x + ", " + point.y + ")"
                    + (fallback ? " · 知乎右上角兜底点击" : " · 节点中心");
            return finder.tap(point, new GestureResultCallback() {
                @Override
                public void onCompleted(GestureDescription gesture) {
                    if (!finished && current == WindowTask.this) {
                        clicked(label);
                    }
                }

                @Override
                public void onCancelled(GestureDescription gesture) {
                    if (!finished && current == WindowTask.this) {
                        executionLog.recordResult(key, "手势已取消：" + label);
                        schedule(RETRY_MS);
                    }
                }
            });
        }

        private void clicked(String label) {
            lastClickTime = SystemClock.elapsedRealtime();
            finish("已点击：" + label + "（第 " + attempts + " 次查找）");
        }
    }

    private boolean isApplicationWindow(AccessibilityNodeInfo active) {
        for (AccessibilityWindowInfo window : getWindows()) {
            if (window.getId() == active.getWindowId()) {
                return window.getType() == AccessibilityWindowInfo.TYPE_APPLICATION;
            }
        }
        // 部分 ROM 不返回窗口列表，此时使用活动根节点的包名。
        return true;
    }

    private void leavePackage(String reason) {
        if (current != null) {
            current.finish("已停止：" + reason);
            current = null;
        }
    }

    private boolean isThirdPartyApp(String pkg) {
        String name = pkg.toLowerCase(Locale.ROOT);
        if (pkg.equals(getPackageName()) || name.equals("android") || name.contains("launcher")
                || name.contains("systemui") || name.startsWith("com.android.settings")
                || name.startsWith("com.android.providers") || name.startsWith("com.hihonor")) {
            return false;
        }

        PackageManager pm = getPackageManager();
        try {
            ApplicationInfo app = pm.getApplicationInfo(pkg, 0);
            if ((app.flags & (ApplicationInfo.FLAG_SYSTEM | ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) != 0) {
                return false;
            }
            Intent home = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).setPackage(pkg);
            return pm.queryIntentActivities(home, 0).isEmpty();
        } catch (PackageManager.NameNotFoundException | SecurityException e) {
            return false;
        }
    }

    static boolean isProtected(CharSequence pkg, CharSequence cls) {
        return TextUtils.equals(SETTINGS_PACKAGE, pkg)
                || (cls != null && cls.toString().toLowerCase(Locale.ROOT).contains("accessibility"));
    }

    @Override
    public void onInterrupt() {
        // 中断反馈不等于解除服务绑定。
    }

    @Override
    public boolean onUnbind(Intent intent) {
        leavePackage("服务已断开");
        ruleEngine = null;
        return super.onUnbind(intent);
    }

    @Override
    public void onDestroy() {
        leavePackage("服务已断开");
        ruleEngine = null;
        super.onDestroy();
    }

    @Override
    protected void onServiceConnected() {
        stateVersion++;
        ruleEngine = new RuleEngine(getAssets());
        executionLog = new ExecutionLog(this);
        executionLog.append(ruleEngine.loadReport);
        Log.i("SkipService", "service connected");
    }
}
