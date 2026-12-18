package com.example.shake_ad_auto_skip;

import android.accessibilityservice.AccessibilityService;
import android.graphics.Point;
import android.os.Build;
import android.util.DisplayMetrics;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.WindowMetrics;

final class ZhihuSplash {
    static final String PACKAGE = "com.zhihu.android";
    static final long WAIT_MS = 2500L;

    private ZhihuSplash() {}

    @SuppressWarnings("deprecation")
    static Point topRight(AccessibilityService service) {
        WindowManager wm = service.getSystemService(WindowManager.class);
        float density = service.getResources().getDisplayMetrics().density;
        int width;
        int statusBar;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            WindowMetrics metrics = wm.getCurrentWindowMetrics();
            width = metrics.getBounds().width();
            statusBar = metrics.getWindowInsets()
                    .getInsetsIgnoringVisibility(WindowInsets.Type.statusBars()).top;
        } else {
            DisplayMetrics metrics = new DisplayMetrics();
            wm.getDefaultDisplay().getRealMetrics(metrics);
            width = metrics.widthPixels;
            int id = service.getResources().getIdentifier("status_bar_height", "dimen", "android");
            statusBar = id == 0 ? Math.round(24 * density)
                    : service.getResources().getDimensionPixelSize(id);
        }
        return new Point(Math.round(width * 0.88f), statusBar + Math.round(40 * density));
    }
}
