package com.example.shake_ad_auto_skip;

/** 知乎的启动画面可能长时间没有节点。只调整探测频率，不提供固定坐标。 */
final class ZhihuSplash {
    static final String PACKAGE = "com.zhihu.android";

    private ZhihuSplash() {}

    static boolean slowPoll(String pkg, long elapsed, boolean sawEvidence) {
        return PACKAGE.equals(pkg) && elapsed >= 3000 && !sawEvidence;
    }
}
