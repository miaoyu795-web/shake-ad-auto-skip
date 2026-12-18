package com.example.shake_ad_auto_skip;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.graphics.Path;
import android.graphics.Point;
import android.graphics.Rect;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.text.TextUtils;
import android.util.Log;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;

import java.util.Locale;

public class SkipService extends AccessibilityService {
    private static final String SETTINGS_PACKAGE = "com.android.settings";
    private static final long POLL_MS = 50;
    private static final int TAP_MS = 50;
    private static final long ONELAP_INTERVAL_MS = 400;
    private static final long QUIET_MS = 1000;
    private static final long STABLE_MS = 3000;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private RuleEngine ruleEngine;
    private ExecutionLog executionLog;
    private Session current;
    private String stoppedPackage;
    private boolean receiverRegistered;
    private PowerManager power;
    private final BroadcastReceiver screenOff = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (Intent.ACTION_SCREEN_OFF.equals(intent.getAction())) {
                stop("熄屏");
            }
        }
    };

    private void stop(String reason) {
        if (current != null) {
            Session old = current;
            current = null;
            stoppedPackage = old.pkg;
            handler.removeCallbacks(old);
            if (old.attempts > 0 && reason.equals("扫描超时") && old.lastCandidates != null) {
                old.log(old.lastCandidates);
            }
            old.log("停止原因=" + reason + " · 扫描 " + old.scans + " 次 · 点击尝试 " + old.attempts + " 次");
            old.flush();
            Log.i("SkipService", old.pkg + " · " + reason);
        }
    }

    private boolean interactive() {
        return power == null || power.isInteractive();
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        if (event == null || ruleEngine == null) {
            return;
        }
        int type = event.getEventType();
        String source = event.getPackageName() == null ? "" : event.getPackageName().toString();
        String cls = event.getClassName() == null ? "" : event.getClassName().toString();
        if (type == AccessibilityEvent.TYPE_VIEW_CLICKED || type == AccessibilityEvent.TYPE_VIEW_SCROLLED) {
            // 点击事件也可能由 ACTION_CLICK 引发。收到即让出控制权，不猜测事件来源。
            if (current == null && stoppedPackage == null && !source.isEmpty()) {
                stoppedPackage = source;
            }
            stop(type == AccessibilityEvent.TYPE_VIEW_CLICKED ? "用户点击" : "用户滑动");
            return;
        }
        boolean state = type == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED;
        boolean windows = type == AccessibilityEvent.TYPE_WINDOWS_CHANGED;
        if (!state && !windows && type != AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED) {
            return;
        }
        if (!interactive()) {
            stop("熄屏");
            return;
        }
        long scanStarted = SystemClock.elapsedRealtime();
        AccessibilityNodeInfo active = SkipFinder.foreground(this);
        String owner = active == null ? "" : active.getPackageName().toString();
        String pkg = state && !source.isEmpty() ? source : owner.isEmpty() ? source : owner;
        String trigger = state ? "状态" : windows ? "窗口" : "内容";
        // 新应用状态通知可能比根节点早到。期间旧桌面的内容刷新不能冲掉新任务。
        if (current != null && !current.confirmed && !state && !current.pkg.equals(owner)) {
            pkg = current.pkg;
        }
        if (pkg.isEmpty()) {
            if (current != null) current.check(trigger, null);
            return;
        }
        if (isProtected(pkg, cls) || getPackageName().equals(pkg)) {
            stop("切包或进入桌面、设置、输入法、权限窗口或本工具：" + pkg);
            if (pkg.equals(owner) && (getPackageName().equals(pkg) || pkg.contains("launcher")
                    || pkg.startsWith(SETTINGS_PACKAGE))) {
                stoppedPackage = null;
            }
            return;
        }

        if (current != null && !current.pkg.equals(pkg)) {
            stop("切包至 " + pkg);
        }
        if (current == null) {
            if (pkg.equals(stoppedPackage) || !isThirdPartyApp(pkg)) {
                return;
            }
            Rule rule = ruleEngine.forPackage(pkg);
            if (rule == null) return;
            current = new Session(rule);
        }
        Session session = current;
        if (state && source.equals(pkg) && !cls.isEmpty() && !cls.startsWith("android.")
                && !cls.startsWith("androidx.") && !session.page.equals(cls)) {
            session.page = cls;
            session.log("窗口 " + cls + (session.rule.activity.matcher(cls).matches()
                    ? " · 符合规则类名" : " · 继续按证据扫描"));
        }
        session.check(trigger, active);
        if (session.onelap && session.events < 10) {
            session.log("顽鹿运动冷启动事件 #" + (++session.events) + " " + pkg + " / " + cls
                    + " eventType=" + type + "(" + trigger + ") 根节点=" + (active == null ? "无" : owner)
                    + " 跳过节点=" + session.detection);
        }
        if (current == session) session.schedule(scanStarted);
        else session.flush();
    }

    private final class Session implements Runnable {
        final Rule rule;
        final String pkg;
        final boolean onelap;
        final boolean slow;
        final boolean sensitive;
        final long started = SystemClock.elapsedRealtime();
        final long deadline;
        final String key;
        final AdTouchDetector.History history = new AdTouchDetector.History();
        final StringBuilder journal = new StringBuilder();
        String page = "";
        String lastReport;
        String lastCandidates;
        String detection;
        long writtenAt;
        long scheduledAt;
        long stableSince = -1;
        long absentSince = -1;
        long nextClick;
        int layout;
        int events;
        int scans;
        int attempts;
        int gestures;
        boolean confirmed;
        boolean sawEvidence;
        boolean inFlight;
        boolean rechecking;
        Point previous;

        Session(Rule rule) {
            this.rule = rule;
            pkg = rule.packageName;
            onelap = SkipFinder.ONELAP.equals(pkg);
            slow = onelap || ZhihuSplash.PACKAGE.equals(pkg);
            sensitive = sensitiveApp(pkg);
            deadline = started + Math.min(rule.windowMs, slow ? 20000 : 12000);
            key = executionLog.append("进入 " + pkg + " · 启动全屏证据扫描 · "
                    + (rule.generic ? "通用检测" : "已配置包名") + " · 上限 " + (deadline - started) + "ms");
        }

        void log(String message) {
            journal.append('\n').append('+').append(SystemClock.elapsedRealtime() - started)
                    .append("ms ").append(message);
        }

        void flush() {
            if (journal.length() > 0) {
                executionLog.recordResult(key, journal.substring(1));
                journal.setLength(0);
                writtenAt = SystemClock.elapsedRealtime();
            }
        }

        // 相邻相同结果共用一份候选详情。保留每次扫描的时间、触发类型、耗时。
        void recordScan(String trigger, long begin, String result) {
            long now = SystemClock.elapsedRealtime();
            scans++;
            if (!result.equals(lastReport) || journal.length() == 0) {
                log("#" + scans + " " + trigger + " " + (now - begin) + "ms " + result);
                lastReport = result;
            } else {
                journal.append(" [").append(begin - started).append('/').append(trigger)
                        .append('/').append(now - begin).append(']');
            }
            if (now - writtenAt >= 500) flush();
        }

        void schedule(long scanStarted) {
            if (current != this) return;
            long now = SystemClock.elapsedRealtime();
            long delay = ZhihuSplash.slowPoll(pkg, now - started, sawEvidence) ? 200 : POLL_MS;
            long due = Math.min(Math.max(scanStarted + delay, now + 1), deadline);
            if (nextClick > now) due = Math.min(due, nextClick);
            if (scheduledAt != 0 && scheduledAt <= due) return;
            handler.removeCallbacks(this);
            scheduledAt = due;
            handler.postDelayed(this, Math.max(0L, due - now));
        }

        @Override
        public void run() {
            scheduledAt = 0;
            if (current != this) return;
            long scanStarted = SystemClock.elapsedRealtime();
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                SkipService.this.clearCache();
            }
            check("轮询", SkipFinder.foreground(SkipService.this));
            schedule(scanStarted);
        }

        void check(String trigger, AccessibilityNodeInfo active) {
            if (current != this) return;
            long now = SystemClock.elapsedRealtime();
            detection = "未查";
            if (!interactive()) {
                stop("熄屏");
                return;
            }
            if (now >= deadline) {
                stop("扫描超时");
                return;
            }
            if (active == null || !TextUtils.equals(active.getPackageName(), pkg)) {
                if (active != null && confirmed) {
                    stop("切包至 " + active.getPackageName());
                    return;
                }
                // 新 Activity 通知可能先于根节点到达。取不到根时不能推断广告已经消失。
                stableSince = absentSince = -1;
                recordScan(trigger, now, "证据未知，等待前台根节点");
                return;
            }
            if (!isApplicationWindow(active) || isProtected(pkg, active.getClassName())) {
                stop("系统或受保护窗口");
                return;
            }
            confirmed = true;
            stoppedPackage = null;
            AdTouchDetector detector = new AdTouchDetector(SkipService.this, rule, deadline,
                    page, history, sensitive, attempts);
            detector.scan(active);
            long end = SystemClock.elapsedRealtime();
            if (end >= deadline) {
                stop("扫描超时");
                return;
            }
            detection = detector.actionable() ? "有" : "无";
            String report = detector.report();
            if (detector.actionable() && !report.equals(lastReport)) {
                lastCandidates = detector.failureDetails();
            }
            recordScan(trigger, now, report);
            if (rechecking && !inFlight && end >= nextClick) {
                log("复查：" + (detector.actionable() ? "触点仍在" : detector.hasEvidence()
                        ? "仍有广告标记" : "触点及广告标记均未发现"));
                rechecking = false;
            }
            if (!detector.hasEvidence()) {
                observeQuietPage(end, detector.layoutHash() * 31 + page.hashCode());
                return;
            }
            sawEvidence = true;
            stableSince = absentSince = -1;
            if (!detector.actionable() || !detector.sameTarget(previous) || inFlight || now < nextClick) {
                return;
            }
            tryClick(detector);
        }

        void observeQuietPage(long now, int hash) {
            if (sawEvidence) {
                if (absentSince < 0) absentSince = now;
                if (now - absentSince >= QUIET_MS) {
                    stop("广告证据消失且连续 1 秒无广告迹象");
                }
            } else if (!slow) {
                if (stableSince < 0 || layout != hash) {
                    layout = hash;
                    stableSince = now;
                } else if (now - stableSince >= STABLE_MS) {
                    stop("页面稳定且连续 3 秒无广告证据");
                }
            }
        }

        private void tryClick(AdTouchDetector detector) {
            if (!interactive() || current != this || !detector.actionable()) return;
            Point point = detector.point();
            if (!onelap && attempts == 0 && detector.action != null) {
                if (!detector.ready(point, deadline, 0)) return;
                Rect target = SkipFinder.boundsOf(detector.action);
                previous = point;
                attempts++;
                boolean accepted = detector.action.performAction(AccessibilityNodeInfo.ACTION_CLICK);
                nextClick = SystemClock.elapsedRealtime() + POLL_MS;
                rechecking = true;
                log("ACTION_CLICK=" + accepted + " · 中心 (" + target.centerX() + ", " + target.centerY()
                        + ") · " + detector.info);
                flush();
                return;
            }
            // 普通控件只补一次手势，专用胶囊保留最多三次的防连点策略。
            int limit = onelap || SkipFinder.SYLLABUS.equals(pkg) ? 3 : 1;
            if (gestures >= limit) return;
            if (!detector.ready(point, deadline, TAP_MS)) return;
            Path path = new Path();
            path.moveTo(point.x, point.y);
            String location = "(" + point.x + ", " + point.y + ")";
            if (onelap) {
                if (!detector.ready(new Point(point.x + 1, point.y), deadline, TAP_MS)) return;
                path.lineTo(point.x + 1, point.y);
                location += " → (" + (point.x + 1) + ", " + point.y + ")";
            }
            GestureDescription gesture = new GestureDescription.Builder()
                    .addStroke(new GestureDescription.StrokeDescription(path, 0, TAP_MS)).build();
            if (current != this || !interactive() || SystemClock.elapsedRealtime() + TAP_MS >= deadline) return;
            previous = point;
            attempts++;
            gestures++;
            nextClick = SystemClock.elapsedRealtime() + (onelap ? ONELAP_INTERVAL_MS
                    : SkipFinder.SYLLABUS.equals(pkg) ? 300 : POLL_MS);
            inFlight = true;
            rechecking = true;
            log((onelap ? "顽鹿原生" : SkipFinder.SYLLABUS.equals(pkg) ? "超级课程表" : "")
                    + " dispatchGesture #" + gestures + " 坐标 " + location + " 时长=50ms · " + detector.info);
            boolean sent = dispatchGesture(gesture, new GestureResultCallback() {
                @Override
                public void onCompleted(GestureDescription gesture) {
                    gestureResult("已完成");
                }

                @Override
                public void onCancelled(GestureDescription gesture) {
                    gestureResult("已取消");
                }
            }, null);
            if (!sent) {
                gestureResult("系统拒绝");
            }
            flush();
        }

        private void gestureResult(String result) {
            if (current != this) return;
            inFlight = false;
            log("手势结果=" + result);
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

    private boolean isThirdPartyApp(String pkg) {
        String name = pkg.toLowerCase(Locale.ROOT);
        if (pkg.equals(getPackageName()) || name.equals("android") || name.contains("launcher")
                || name.contains("systemui") || name.startsWith("com.android.settings")
                || name.startsWith("com.android.providers")) {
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

    private boolean sensitiveApp(String pkg) {
        String name = pkg.toLowerCase(Locale.ROOT);
        if (name.contains("alipay") || name.contains("bank") || name.contains("unionpay")
                || name.contains("icbc") || name.contains("cmbchina") || name.startsWith("com.ccb.")
                || name.startsWith("com.chinamworld.") || name.contains("bocmobile")
                || name.contains("abchina") || name.contains("psbc")) {
            return true;
        }
        try {
            ApplicationInfo app = getPackageManager().getApplicationInfo(pkg, 0);
            return (app.flags & (ApplicationInfo.FLAG_SYSTEM | ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) != 0;
        } catch (PackageManager.NameNotFoundException | SecurityException e) {
            return true;
        }
    }

    static boolean isProtected(CharSequence pkg, CharSequence cls) {
        String name = pkg == null ? "" : pkg.toString().toLowerCase(Locale.ROOT);
        String type = cls == null ? "" : cls.toString().toLowerCase(Locale.ROOT);
        return name.equals("android") || name.contains("systemui") || name.contains("launcher")
                || name.startsWith(SETTINGS_PACKAGE) || name.contains("permissioncontroller")
                || name.contains("packageinstaller") || name.contains("inputmethod")
                || name.contains("keyboard") || name.endsWith(".ime") || name.contains(".ime.")
                || type.contains("accessibility") || type.contains("grantpermissions")
                || type.contains("permissiondialog") || type.contains("inputmethod");
    }

    @Override
    public void onInterrupt() {
        stop("服务中断");
    }

    private void disconnect() {
        stop("服务断开");
        if (receiverRegistered) {
            unregisterReceiver(screenOff);
            receiverRegistered = false;
        }
        ruleEngine = null;
    }

    @Override
    public boolean onUnbind(Intent intent) {
        disconnect();
        return super.onUnbind(intent);
    }

    @Override
    public void onDestroy() {
        disconnect();
        super.onDestroy();
    }

    @Override
    protected void onServiceConnected() {
        disconnect();
        stoppedPackage = null;
        power = getSystemService(PowerManager.class);
        IntentFilter filter = new IntentFilter(Intent.ACTION_SCREEN_OFF);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(screenOff, filter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(screenOff, filter);
        }
        receiverRegistered = true;
        ruleEngine = new RuleEngine(getAssets());
        executionLog = new ExecutionLog(this);
        executionLog.append(ruleEngine.loadReport);
        Log.i("SkipService", "service connected");
    }
}
