package com.example.shake_ad_auto_skip;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.graphics.Path;
import android.graphics.Point;
import android.graphics.Rect;
import android.os.SystemClock;
import android.text.TextUtils;
import android.util.DisplayMetrics;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/** 一轮查找。节点对象只在本轮使用，重试时重新获取。 */
final class SkipFinder {
    private static final int MAX_SUMMARIES = 15;
    private static final Pattern COUNTDOWN = Pattern.compile("跳过\\s*\\d+|\\d+\\s*秒");
    private static final Pattern SHORT_SKIP = Pattern.compile("跳\\s*\\d*");

    private final AccessibilityService service;
    private final Rule rule;
    private final long deadline;
    private final List<Candidate> candidates = new ArrayList<>();
    private final StringBuilder summary = new StringBuilder();
    private int lines;
    Point center;

    private static final class Candidate {
        final AccessibilityNodeInfo node;
        final String keyword;
        final Rect bounds;
        final int rank;

        Candidate(AccessibilityNodeInfo node, String keyword, Rect bounds, int rank) {
            this.node = node;
            this.keyword = keyword;
            this.bounds = bounds;
            this.rank = rank;
        }
    }

    SkipFinder(AccessibilityService service, Rule rule, long deadline) {
        this.service = service;
        this.rule = rule;
        this.deadline = deadline;
    }

    static AccessibilityNodeInfo foreground(AccessibilityService service) {
        AccessibilityNodeInfo active = service.getRootInActiveWindow();
        if (active != null && !TextUtils.isEmpty(active.getPackageName())) {
            return active;
        }
        for (AccessibilityWindowInfo window : service.getWindows()) {
            if (window.isActive() || (window.isFocused()
                    && window.getType() == AccessibilityWindowInfo.TYPE_APPLICATION)) {
                AccessibilityNodeInfo root = window.getRoot();
                if (root != null && !TextUtils.isEmpty(root.getPackageName())) {
                    return root;
                }
            }
        }
        return null;
    }

    private boolean allowed(AccessibilityNodeInfo node) {
        return node != null && TextUtils.equals(rule.packageName, node.getPackageName())
                && !SkipService.isProtected(node.getPackageName(), node.getClassName());
    }

    void scan(AccessibilityNodeInfo active) {
        if (!allowed(active)) {
            return;
        }
        visit(active);
        for (AccessibilityWindowInfo window : service.getWindows()) {
            if (SystemClock.elapsedRealtime() >= deadline) {
                break;
            }
            AccessibilityNodeInfo root = window.getRoot();
            if (allowed(root) && !root.equals(active)) {
                visit(root);
            }
        }
    }

    private void visit(AccessibilityNodeInfo root) {
        ArrayDeque<AccessibilityNodeInfo> nodes = new ArrayDeque<>();
        nodes.add(root);
        while (!nodes.isEmpty() && SystemClock.elapsedRealtime() < deadline) {
            AccessibilityNodeInfo node = nodes.removeFirst();
            if (node.isVisibleToUser() && allowed(node) && !node.isPassword() && !node.isEditable()) {
                CharSequence text = node.getText();
                CharSequence desc = node.getContentDescription();
                Rect bounds = new Rect();
                node.getBoundsInScreen(bounds);
                if (lines < MAX_SUMMARIES) {
                    summary.append("\ntext=").append(brief(text))
                            .append(" contentDescription=").append(brief(desc))
                            .append(" className=").append(brief(node.getClassName()))
                            .append(" bounds=").append(bounds.toShortString());
                    lines++;
                }
                if (node.isEnabled()) {
                    String word = match(text, desc);
                    if (word != null) {
                        int rank = word.equals("跳") || word.equals("倒计时") ? 0 : 2;
                        if (rule.packageName.equals(ZhihuSplash.PACKAGE)) {
                            DisplayMetrics dm = service.getResources().getDisplayMetrics();
                            if (bounds.centerX() > dm.widthPixels * 0.65f
                                    && bounds.centerY() < dm.heightPixels * 0.25f) {
                                rank++;
                            }
                        }
                        candidates.add(new Candidate(node, word, bounds, rank));
                    }
                }
            }
            int count = node.getChildCount();
            for (int i = 0; i < count && SystemClock.elapsedRealtime() < deadline; i++) {
                AccessibilityNodeInfo child = node.getChild(i);
                if (child != null) {
                    nodes.addLast(child);
                }
            }
        }
    }

    private String match(CharSequence text, CharSequence desc) {
        String a = text == null ? "" : text.toString().trim();
        String b = desc == null ? "" : desc.toString().trim();
        for (String keyword : rule.keywords) {
            if ("跳".equals(keyword)) {
                // 不把“跳转到支付”等普通操作当成跳过按钮。
                if (SHORT_SKIP.matcher(a).matches() || SHORT_SKIP.matcher(b).matches()) {
                    return keyword;
                }
            } else if (a.contains(keyword) || b.contains(keyword)) {
                return keyword;
            }
        }
        return COUNTDOWN.matcher(a).matches() || COUNTDOWN.matcher(b).matches() ? "倒计时" : null;
    }

    String clickNode() {
        // 稳定排序，B 站等应用原来的强关键词仍按主窗口广度优先顺序尝试。
        candidates.sort((a, b) -> Integer.compare(b.rank, a.rank));
        for (Candidate item : candidates) {
            AccessibilityNodeInfo target = item.node;
            while (allowed(target) && !target.isClickable() && SystemClock.elapsedRealtime() < deadline) {
                target = target.getParent();
            }
            if (allowed(target) && target.isClickable() && target.isVisibleToUser() && target.isEnabled()) {
                if (!canAct()) {
                    return null;
                }
                if (target.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                    return item.keyword;
                }
            } else if (center == null && !item.bounds.isEmpty()) {
                center = new Point(item.bounds.centerX(), item.bounds.centerY());
            }
        }
        return null;
    }

    private boolean canAct() {
        return allowed(foreground(service)) && SystemClock.elapsedRealtime() < deadline;
    }

    boolean tap(Point point, AccessibilityService.GestureResultCallback callback) {
        DisplayMetrics dm = service.getResources().getDisplayMetrics();
        if (point.x < 0 || point.y < 0 || point.x >= dm.widthPixels || point.y >= dm.heightPixels) {
            return false;
        }
        Rect area = new Rect();
        for (AccessibilityWindowInfo window : service.getWindows()) {
            window.getBoundsInScreen(area);
            if (area.contains(point.x, point.y)) {
                if (!allowed(window.getRoot())) {
                    return false;
                }
                break;
            }
        }
        Path path = new Path();
        path.moveTo(point.x, point.y);
        GestureDescription gesture = new GestureDescription.Builder()
                .addStroke(new GestureDescription.StrokeDescription(path, 0, 60)).build();
        return canAct() && service.dispatchGesture(gesture, callback, null);
    }

    String failureDetails() {
        return "可见节点摘要 " + lines + " 条" + summary;
    }

    private static String brief(CharSequence value) {
        if (value == null) {
            return "null";
        }
        String s = value.toString().replace('\n', ' ').replace('\r', ' ');
        return s.length() > 80 ? s.substring(0, 80) + "…" : s;
    }
}
