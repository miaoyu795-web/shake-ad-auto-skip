package com.example.shake_ad_auto_skip;

import android.accessibilityservice.AccessibilityService;
import android.graphics.Point;
import android.graphics.Rect;
import android.os.SystemClock;
import android.text.TextUtils;
import android.util.DisplayMetrics;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;

/** 所有点击方式共用的窗口、节点和遮挡检查。 */
final class SkipFinder {
    static final String ONELAP = "com.onelap.bls.dear";
    static final String SYLLABUS = "com.xtuone.android.syllabus";

    private SkipFinder() {}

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

    static boolean allowed(String pkg, AccessibilityNodeInfo node) {
        return node != null && TextUtils.equals(pkg, node.getPackageName())
                && !SkipService.isProtected(node.getPackageName(), node.getClassName());
    }

    static Rect boundsOf(AccessibilityNodeInfo node) {
        Rect r = new Rect();
        node.getBoundsInScreen(r);
        return r;
    }

    static String describe(AccessibilityNodeInfo node, Rect bounds) {
        String text = node.isPassword() || node.isEditable() ? "[隐藏]" : brief(node.getText());
        return "text=" + text + " className=" + brief(node.getClassName())
                + " isClickable=" + node.isClickable() + " bounds=" + bounds.toShortString();
    }

    // 点击前重新检查前台和落点上方的窗口，避免穿过系统弹窗或其他覆盖层。
    static boolean ready(AccessibilityService service, String pkg, int windowId,
                         Point point, long until, int duration) {
        DisplayMetrics dm = service.getResources().getDisplayMetrics();
        if (point.x < 0 || point.x >= dm.widthPixels
                || point.y < 0 || point.y >= dm.heightPixels) {
            return false;
        }
        Rect area = new Rect();
        boolean visible = false;
        for (AccessibilityWindowInfo window : service.getWindows()) {
            window.getBoundsInScreen(area);
            if (area.contains(point.x, point.y)) {
                if (window.getType() != AccessibilityWindowInfo.TYPE_APPLICATION
                        || !allowed(pkg, window.getRoot()) || (windowId >= 0 && window.getId() != windowId)) {
                    return false;
                }
                visible = true;
                break;
            }
        }
        AccessibilityNodeInfo active = foreground(service);
        return allowed(pkg, active) && (visible || windowId < 0 || active.getWindowId() == windowId)
                && SystemClock.elapsedRealtime() + duration < until;
    }

    static String brief(CharSequence value) {
        if (value == null) {
            return "null";
        }
        String s = value.toString().replace('\n', ' ').replace('\r', ' ');
        return s.length() > 80 ? s.substring(0, 80) + "…" : s;
    }
}
