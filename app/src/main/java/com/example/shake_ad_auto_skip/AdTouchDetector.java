package com.example.shake_ad_auto_skip;

import android.accessibilityservice.AccessibilityService;
import android.graphics.Point;
import android.graphics.Rect;
import android.os.SystemClock;
import android.util.DisplayMetrics;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 单轮检测。节点只在本次扫描和同步发送点击时使用，跨轮仅保留倒计时数值。 */
final class AdTouchDetector {
    private static final Pattern TIMER = Pattern.compile("(?:跳过\\s*)?(\\d{1,2})\\s*([秒sS]?)");
    private static final Pattern MARKER = Pattern.compile("^(?:互动广告|广告(?:详情|创意|推广)?|点击跳转.{0,20}|赞助(?:商|内容)?|推广广告|广告[ ·|丨-].{0,12})$");
    private static final Pattern HINT = Pattern.compile("close|dismiss|cancel|skip_ad|ad_close|关闭|跳过", Pattern.CASE_INSENSITIVE);
    // download_close 和 upload_close 不是广告控件，不能用简单的包含判断。
    private static final Pattern SKIP_ID = Pattern.compile("(?:^|_)skip_ad(?:vertisement)?(?:_|$)");
    private static final Pattern AD_ID = Pattern.compile(
            "(?:^|_)(?:skip_ad(?:vertisement)?|ad_close|close_ad)(?:_|$)");
    private static final Pattern OTHER = Pattern.compile(
            "跳过(?:登录|验证|支付|绑定|注册|更新|教程|设置|引导)|skip\\s*(login|payment|verification|track)"
            + "|广告详情|点击跳转|去看看|立即下载|了解更多|立即打开|领取|购买|安装|同意|授权|允许", Pattern.CASE_INSENSITIVE);
    private static final Pattern SPLASH = Pattern.compile("Splash|Launcher|Init|Welcome|riding_splash|Ad(?:Activity|Screen|Page|Dialog|$)");
    private static final Pattern HOME = Pattern.compile("Main|Home|Chat|Dashboard|Feed|Index");
    private static final Pattern SKIP_TEXT = Pattern.compile(
            "(?:点击|立即|轻触|点此)?(?:[(（]?\\d{1,2}\\s*[s秒]?[)）]?\\s*)?(?:跳过广告|跳过|关闭广告|skip(?: (?:this )?ads?)?)"
                    + "(?:按钮)?(?:[\\s·|丨:：()（）-]*\\d{1,2}\\s*[s秒]?[)）]?)?", Pattern.CASE_INSENSITIVE);

    // 只有入选的具体节点可携带点击证据。页面标记本身只能参与同窗关联。
    private enum Evidence {
        TEXT("A 明确跳过文字", 1000), SECONDS("A 秒数倒计时", 780),
        DECREASING("B 角落数字递减", 800), ICON("C 关闭图标", 850),
        CORNER("C 广告同窗角落控件", 810), ANCHOR("D 广告右侧控件", 900),
        NATIVE("E 原生跳过控件", 1100), SPLASH_CONTROL("F 启动页角落控件", 650);

        final String label;
        final int score;

        Evidence(String label, int score) {
            this.label = label;
            this.score = score;
        }
    }
    private static final int MAX_SUMMARIES = 15;

    static final class History {
        private static final class Sample {
            int value;
            int scan;
            long changed;
            boolean decreasing;
        }
        private final Map<String, Sample> timers = new HashMap<>();
        private int scan;

        boolean decreased(String key, int value, long now) {
            Sample previous = timers.get(key);
            if (previous != null && previous.scan == scan) {
                return false;
            }
            if (previous == null || previous.scan + 1 != scan) {
                previous = new Sample();
                timers.put(key, previous);
                previous.changed = now;
                previous.value = value;
            } else if (previous.value != value) {
                previous.decreasing = previous.value == value + 1 && now - previous.changed <= 2000;
                previous.value = value;
                previous.changed = now;
            }
            previous.scan = scan;
            return previous.decreasing && now - previous.changed <= 2000;
        }
    }

    private final AccessibilityService service;
    private final Rule rule;
    private final DisplayMetrics dm;
    private final long deadline;
    private final long now = SystemClock.elapsedRealtime();
    private final History history;
    private final boolean splash;
    private final boolean home;
    private final boolean knownPage;
    private final boolean deepSeek;
    private final boolean observeOnly;
    private Evidence evidence;
    private int layoutHash = 1;
    private final boolean restricted;
    private final boolean wechat;
    private final boolean syllabus;
    private final boolean onelap;
    boolean nativeTextVisible;
    boolean startupLayer;
    boolean behindWindow;
    private int activeWindow;
    String countdown;
    private final List<String> summaries = new ArrayList<>();
    private int windowId = -1;
    private Rect box;
    private int bestScore;
    private boolean marker;
    private boolean visibleSkip;
    int count;
    String info;
    AccessibilityNodeInfo action;

    AdTouchDetector(AccessibilityService service, Rule rule, long deadline,
                    String page, History history, boolean sensitive) {
        this.service = service;
        this.rule = rule;
        this.deadline = deadline;
        this.history = history;
        dm = service.getResources().getDisplayMetrics();
        restricted = sensitive;
        wechat = "com.tencent.mm".equals(rule.packageName);
        syllabus = SkipFinder.SYLLABUS.equals(rule.packageName);
        onelap = SkipFinder.ONELAP.equals(rule.packageName);
        String type = page.substring(page.lastIndexOf('.') + 1);
        knownPage = type.endsWith("Activity") || type.endsWith("Screen");
        home = HOME.matcher(type).find();
        splash = !home && SPLASH.matcher(type).find();
        deepSeek = "com.deepseek.chat".equals(rule.packageName);
        // 未确认页面身份时，DeepSeek 也按主页保护，防止先到的内容事件绕过限制。
        observeOnly = deepSeek && (home || (!splash && !type.endsWith("Activity")));
    }

    void scan(AccessibilityNodeInfo active) {
        activeWindow = active.getWindowId();
        history.scan++;
        visit(active);
        for (AccessibilityWindowInfo window : service.getWindows()) {
            if (SystemClock.elapsedRealtime() >= deadline) {
                break;
            }
            if (window.getType() != AccessibilityWindowInfo.TYPE_APPLICATION) {
                continue;
            }
            AccessibilityNodeInfo root = window.getRoot();
            if (SkipFinder.allowed(rule.packageName, root) && !root.equals(active)) {
                visit(root);
            }
        }
    }

    // 广度优先遍历整棵树，锚点和待评分控件按窗口隔离，遍历顺序不影响关联。
    private void visit(AccessibilityNodeInfo root) {
        ArrayDeque<AccessibilityNodeInfo> queue = new ArrayDeque<>();
        List<Rect> anchors = new ArrayList<>();
        List<AccessibilityNodeInfo> controls = new ArrayList<>();
        List<Rect> layers = onelap ? new ArrayList<>() : null;
        AccessibilityNodeInfo nativeText = null;
        String timer = null;
        queue.add(root);
        while (!queue.isEmpty() && SystemClock.elapsedRealtime() < deadline) {
            AccessibilityNodeInfo node = queue.removeFirst();
            if (!SkipFinder.allowed(rule.packageName, node)) {
                continue;
            }
            if (node.isVisibleToUser() && !node.isPassword() && !node.isEditable()) {
                Rect r = SkipFinder.boundsOf(node);
                String text = value(node.getText());
                String desc = value(node.getContentDescription());
                layoutHash = 31 * layoutHash + r.left + 7 * r.top + 13 * r.right + 17 * r.bottom;
                layoutHash = 31 * layoutHash + text.hashCode() + desc.hashCode();
                if (!r.isEmpty() && r.bottom > 0 && r.right > 0 && r.left < dm.widthPixels
                        && r.top < dm.heightPixels && (isAd(text) || isAd(desc))) {
                    anchors.add(r);
                    marker = true;
                }
                if (onelap && isStartupLayer(node, r)) layers.add(r);
                if (onelap && small(r)) {
                    String id = resourceId(node);
                    if ("tv_skip_advertisement_splash".equals(id)) {
                        nativeText = node;
                    } else if ("tv_countdown_time_advertisement_splash".equals(id)
                            && text.matches("[0-9]{1,2}")) {
                        timer = text;
                    }
                } else if (!onelap && small(r)) {
                    // 复查时即使控件临时禁用，也不能把仍可见的跳过文字记为消失。
                    visibleSkip |= !observeOnly && (explicit(text) || explicit(desc));
                    if (node.isEnabled()) {
                        controls.add(node);
                    }
                }
            }
            int children = node.getChildCount();
            for (int i = 0; i < children && SystemClock.elapsedRealtime() < deadline; i++) {
                AccessibilityNodeInfo child = node.getChild(i);
                if (child != null) {
                    queue.addLast(child);
                }
            }
        }
        if (onelap) {
            if (nativeText != null && !nativeTextVisible) {
                inspectOnelap(nativeText, timer);
                behindWindow = nativeText.getWindowId() != activeWindow;
                Rect target = SkipFinder.boundsOf(nativeText);
                for (Rect layer : layers) {
                    if (layer.contains(target.centerX(), target.centerY())) startupLayer = true;
                }
            } else if (root.getWindowId() == activeWindow && !layers.isEmpty()) {
                startupLayer = true;
            }
            return;
        }
        for (AccessibilityNodeInfo node : controls) {
            if (SystemClock.elapsedRealtime() >= deadline) {
                return;
            }
            score(node, anchors);
        }
    }

    // 大图可能只是广告背景。仅把大面积且覆盖目标的图层作为启动动画线索。
    private boolean isStartupLayer(AccessibilityNodeInfo node, Rect r) {
        int w = dm.widthPixels, h = dm.heightPixels;
        int width = Math.min(w, r.right) - Math.max(0, r.left);
        int height = Math.min(h, r.bottom) - Math.max(0, r.top);
        if (width <= 0 || height <= 0 || (long) width * height < .55 * w * h) return false;
        String cls = value(node.getClassName()).toLowerCase(Locale.ROOT);
        String id = resourceId(node);
        return cls.endsWith("imageview") || cls.contains("lottie") || cls.contains("animation")
                || cls.contains("splashscreen") || cls.contains("videoview")
                || id.contains("anim") || id.contains("lottie") || id.contains("startup")
                || id.contains("splash_logo") || id.contains("splash_overlay")
                || id.contains("splash_container") || id.contains("launch_screen");
    }

    private boolean small(Rect r) {
        return !r.isEmpty() && r.left >= 0 && r.top >= 0 && r.right <= dm.widthPixels
                && r.bottom <= dm.heightPixels && r.width() < dm.widthPixels * .35f
                && r.height() < dm.heightPixels * .12f;
    }

    private String region(Rect r) {
        String x = r.centerX() < dm.widthPixels * .35f ? "左" : r.centerX() > dm.widthPixels * .65f ? "右" : "";
        String y = r.centerY() < dm.heightPixels * .25f ? "上" : r.centerY() > dm.heightPixels * .75f ? "下" : "";
        return x.isEmpty() && y.isEmpty() ? "中部" : x + y;
    }

    private static boolean isAd(String s) {
        return s.length() <= 24 && MARKER.matcher(s).matches();
    }

    private static String value(CharSequence s) {
        return s == null ? "" : s.toString().trim();
    }

    private boolean explicit(String s) {
        if (s.isEmpty() || s.length() > 24 || !SKIP_TEXT.matcher(s).matches()) {
            return false;
        }
        for (String keyword : rule.keywords) {
            if (!"跳".equals(keyword) && (s.contains(keyword)
                    || ("Skip".equals(keyword) && s.toLowerCase(Locale.ROOT).contains("skip")))) {
                return true;
            }
        }
        return false;
    }

    private boolean isSkip(String s) {
        return explicit(s) && (s.contains("跳过") || s.toLowerCase(Locale.ROOT).contains("skip"));
    }

    private boolean rightOf(Rect r, List<Rect> anchors) {
        for (Rect label : anchors) {
            int gap = r.left - label.right;
            if (gap >= 0 && gap <= 48 * dm.density
                    && Math.abs(r.top - label.top) <= Math.max(8 * dm.density, label.height() / 3f)
                    && r.height() <= label.height() * 2 && r.height() * 2 >= label.height()
                    && r.top < label.bottom && r.bottom > label.top) {
                return true;
            }
        }
        return false;
    }

    private static String resourceId(AccessibilityNodeInfo node) {
        String id = value(node.getViewIdResourceName());
        return id.substring(id.lastIndexOf('/') + 1).toLowerCase(Locale.ROOT);
    }

    // 只接受已核实的原生文字及其同窗父胶囊。倒计时仅供复查，不能独立触发操作。
    private void inspectOnelap(AccessibilityNodeInfo text, String timer) {
        nativeTextVisible = true;
        countdown = timer;
        visibleSkip = true;
        if (!text.isEnabled()) return;
        evidence = Evidence.NATIVE;
        box = SkipFinder.boundsOf(text);
        windowId = text.getWindowId();
        info = "E 顽鹿原生文字 " + describe(text, box) + " 倒计时=" + timer;
        count = 1;
        remember(info);
        AccessibilityNodeInfo parent = text.getParent();
        for (int depth = 0; depth < 4 && SkipFinder.allowed(rule.packageName, parent); depth++) {
            if (parent.getWindowId() != windowId) return;
            if ("ll_skip_advertisement_splash".equals(resourceId(parent))) {
                Rect area = SkipFinder.boundsOf(parent);
                if (parent.isVisibleToUser() && parent.isEnabled() && parent.isClickable()
                        && !parent.isEditable() && !parent.isPassword() && small(area) && area.contains(box)) {
                    action = parent;
                }
                return;
            }
            parent = parent.getParent();
        }
    }

    private void score(AccessibilityNodeInfo node, List<Rect> anchors) {
        Rect r = SkipFinder.boundsOf(node);
        String text = value(node.getText());
        String desc = value(node.getContentDescription());
        String id = resourceId(node);
        String type = value(node.getClassName());
        String region = region(r);
        boolean corner = !"中部".equals(region) && region.length() == 2;
        boolean ad = !anchors.isEmpty();
        boolean blank = text.isEmpty() && desc.isEmpty();
        boolean view = type.equals("android.view.View") || type.endsWith(".ImageView")
                || type.endsWith(".FrameLayout") || type.endsWith(".LinearLayout");
        boolean label = explicit(text) || explicit(desc);
        boolean close = "关闭".equals(text) || "关闭".equals(desc);
        boolean hint = HINT.matcher(id).find() || HINT.matcher(desc).find();
        boolean neighbor = blank && view && rightOf(r, anchors);
        boolean navigation = id.contains("navigation") || id.contains("home_tab")
                || id.contains("download_close") || id.contains("upload_close")
                || id.contains("search") || id.contains("profile") || id.contains("settings")
                || id.contains("camera") || id.contains("menu") || id.contains("back_button");
        if (observeOnly || navigation || OTHER.matcher(text).find() || OTHER.matcher(desc).find()
                || (close && !ad && !label)) {
            return;
        }
        if (isAd(text) || isAd(desc)) {
            return;
        }

        // 普通主页、未知页面和敏感应用不因启动时间、角落位置或单独的叉号获准点击。
        boolean skipLabel = label && (isSkip(text) || isSkip(desc));
        boolean skipId = SKIP_ID.matcher(id).find();
        if (!ad && (home || !knownPage && !splash) && !skipLabel && !skipId) return;
        if (deepSeek && !ad && !skipLabel) return;
        boolean adId = ad ? AD_ID.matcher(id).find() : skipId;
        boolean genericSignal = !deepSeek && !wechat && !restricted && !syllabus;
        boolean symbols = text.isEmpty() || "×".equals(text) || "✕".equals(text) || "X".equalsIgnoreCase(text);
        boolean icon = symbols && (desc.isEmpty() || HINT.matcher(desc).find()) && hint;
        Evidence signal = null;
        if (label && (!syllabus || ad)) {
            signal = Evidence.TEXT;
        } else if (!wechat && neighbor) {
            signal = Evidence.ANCHOR;
        } else if (!wechat && !syllabus && ad && (close || icon) && (!deepSeek || rightOf(r, anchors))) {
            signal = Evidence.ICON;
        } else if (genericSignal && adId && symbols) {
            signal = Evidence.NATIVE;
        } else if (genericSignal && (ad || splash || (!home && knownPage))) {
            Matcher timer = TIMER.matcher(text.isEmpty() ? desc : text);
            boolean number = timer.matches();
            if (number && corner) {
                String key = node.getWindowId() + "/" + id + "/" + type + "/" + r.centerX() / 12 + "/" + r.centerY() / 12;
                if (history.decreased(key, Integer.parseInt(timer.group(1)), now)) {
                    signal = Evidence.DECREASING;
                }
            }
            if (signal == null && number && !timer.group(2).isEmpty()) {
                signal = Evidence.SECONDS;
            }
            if (signal == null && icon && (ad || splash || corner)) {
                signal = Evidence.ICON;
            }
            if (signal == null && ad && corner && blank && view) {
                signal = Evidence.CORNER;
            }
            if (signal == null && splash && corner && view && symbols && desc.isEmpty()
                    && (id.isEmpty() || hint) && node.getChildCount() == 0) {
                signal = Evidence.SPLASH_CONTROL;
            }
        }
        if (signal == null) {
            return;
        }

        AccessibilityNodeInfo clickable = node.isClickable() ? node : null;
        AccessibilityNodeInfo parent = node;
        for (int depth = 0; depth < 4 && SystemClock.elapsedRealtime() < deadline; depth++) {
            parent = parent.getParent();
            if (!SkipFinder.allowed(rule.packageName, parent) || parent.getWindowId() != node.getWindowId()) {
                break;
            }
            Rect area = SkipFinder.boundsOf(parent);
            if (!small(area) || !area.contains(r) || !parent.isVisibleToUser() || !parent.isEnabled()
                    || parent.isPassword() || parent.isEditable()) {
                continue;
            }
            if (OTHER.matcher(value(parent.getText())).find() || OTHER.matcher(value(parent.getContentDescription())).find()) {
                return;
            }
            if (parent.isClickable() && clickable == null) {
                clickable = parent;
                break;
            }
        }
        // 只有明确的跳过文字和已验证的自绘控件允许绕过无障碍点击动作。
        boolean custom = signal == Evidence.TEXT && !restricted && !wechat && !deepSeek;
        if (clickable == null && !custom && !(syllabus && neighbor)
                && signal != Evidence.NATIVE) {
            return;
        }
        int score = signal.score + (hint ? 20 : 0) + (corner ? 5 : 0) + (clickable != null ? 3 : 0);
        String details = signal.label + " " + score + " " + describe(node, r);
        remember(details);
        count++;
        if (score > bestScore) {
            evidence = signal;
            bestScore = score;
            windowId = node.getWindowId();
            box = r;
            info = details;
            action = clickable;
        }
    }

    private String describe(AccessibilityNodeInfo node, Rect r) {
        return SkipFinder.describe(node, r) + " contentDescription=" + SkipFinder.brief(node.getContentDescription())
                + " viewId=" + SkipFinder.brief(node.getViewIdResourceName()) + " 区域=" + region(r);
    }

    private void remember(String detail) {
        if (summaries.size() < MAX_SUMMARIES) {
            summaries.add(detail);
        }
    }

    String report() {
        String status = observeOnly ? "无可执行证据，DeepSeek 主页或页面未确认，仅观察"
                : marker ? "仅广告标记，无关闭触点" : visibleSkip ? "跳过文字不可用" : "无";
        return "证据=" + (info == null ? status : info) + " 候选=" + count;
    }

    String failureDetails() {
        StringBuilder out = new StringBuilder("全屏候选摘要 ").append(summaries.size()).append(" 条");
        for (String s : summaries) {
            out.append('\n').append(s);
        }
        return out.toString();
    }

    int layoutHash() {
        return layoutHash;
    }

    boolean actionable() {
        return !observeOnly && evidence != null && box != null;
    }

    boolean hasEvidence() {
        return !observeOnly && (marker || visibleSkip || actionable());
    }

    boolean sameTarget(Point previous) {
        return previous == null
                || (box != null && box.contains(previous.x, previous.y));
    }

    Point point() {
        return box == null ? null : new Point(box.centerX(), box.centerY());
    }

    boolean readyParent(Point center, long until) {
        return onelap && action != null && SkipFinder.boundsOf(action).contains(center.x, center.y)
                && SkipFinder.ready(service, rule.packageName, windowId, center, until, 0);
    }

    boolean ready(Point point, long until, int duration) {
        return actionable() && box.contains(point.x, point.y)
                && SkipFinder.ready(service, rule.packageName, windowId, point, until, duration);
    }
}
