package com.example.shake_ad_auto_skip;

import android.accessibilityservice.AccessibilityService;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.TextUtils;
import android.util.Log;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;

import java.util.Locale;

public class SkipService extends AccessibilityService {
    private static final String SETTINGS_PACKAGE = "com.android.settings";
    private static final long CLICK_COOLDOWN_MS = 1500L;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private RuleEngine ruleEngine;
    private ExecutionLog executionLog;
    private Rule pendingRule;
    private int pendingWindowId;
    private long lastClickTime = -CLICK_COOLDOWN_MS;

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        if (event == null) {
            return;
        }

        int type = event.getEventType();
        if (type != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
                && type != AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED) {
            return;
        }

        CharSequence packageName = event.getPackageName();
        CharSequence className = event.getClassName();
        String pkg = packageName == null ? null : packageName.toString();
        String cls = className == null ? null : className.toString();
        Log.d("SkipService", "window: " + pkg + " / " + cls);

        Rule rule = ruleEngine == null ? null : ruleEngine.match(pkg, cls);
        if (rule == null || isProtected(pkg, cls) || inCooldown()) {
            cancelPending();
            return;
        }

        int windowId = event.getWindowId();
        if (pendingRule == rule && pendingWindowId == windowId) {
            return;
        }
        cancelPending();
        pendingRule = rule;
        pendingWindowId = windowId;
        String logKey = executionLog.recordMatch(pkg, cls, rule.activity.pattern());
        handler.postDelayed(() -> {
            pendingRule = null;
            AccessibilityNodeInfo root = getRootInActiveWindow();
            if (root == null || root.getWindowId() != windowId
                    || !TextUtils.equals(rule.packageName, root.getPackageName())
                    || isProtected(root.getPackageName(), root.getClassName())) {
                return;
            }
            String keyword = clickSkip(root, rule.keywords);
            if (keyword != null) {
                executionLog.recordClick(logKey, keyword);
            }
        }, rule.delayMs);
    }

    private boolean isProtected(CharSequence pkg, CharSequence cls) {
        return TextUtils.equals(SETTINGS_PACKAGE, pkg)
                || (cls != null && cls.toString().toLowerCase(Locale.ROOT).contains("accessibility"));
    }

    private boolean inCooldown() {
        return SystemClock.elapsedRealtime() - lastClickTime < CLICK_COOLDOWN_MS;
    }

    private void cancelPending() {
        if (pendingRule != null) {
            handler.removeCallbacksAndMessages(null);
            pendingRule = null;
        }
    }

    private String clickSkip(AccessibilityNodeInfo root, String[] keywords) {
        if (inCooldown()) {
            return null;
        }

        for (String keyword : keywords) {
            for (AccessibilityNodeInfo node : root.findAccessibilityNodeInfosByText(keyword)) {
                if (node == null || !node.isVisibleToUser() || !node.isEnabled()) {
                    continue;
                }

                AccessibilityNodeInfo target = node;
                while (target != null && !target.isClickable()) {
                    target = target.getParent();
                }

                if (target == null || !target.isVisibleToUser() || !target.isEnabled()) {
                    continue;
                }

                if (target.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                    lastClickTime = SystemClock.elapsedRealtime();
                    Log.d("SkipService", "clicked: " + keyword);
                    return keyword;
                }
            }
        }
        Log.d("SkipService", "no skip button clicked");
        return null;
    }

    @Override
    public void onInterrupt() {
        cancelPending();
    }

    @Override
    public boolean onUnbind(Intent intent) {
        cancelPending();
        ruleEngine = null;
        return super.onUnbind(intent);
    }

    @Override
    protected void onServiceConnected() {
        cancelPending();
        ruleEngine = new RuleEngine(getAssets());
        executionLog = new ExecutionLog(this);
        Log.d("SkipService", "service connected");
    }
}
