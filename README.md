# shake-ad-auto-skip

本工具不申请网络权限；

内置规则以明文 JSON 放在 APK 的 assets/rules.json 内，可先读再装；

只做一件事：在开屏窗口出现时替用户点击“跳过”按钮，不屏蔽广告内容。

只扫描内置 32 个包名和本机已保存、已启用的学习规则包名。名单外的应用（例如未添加的 QQ 和微信）不会启动扫描或点击。学习模式同样遵守白名单。名单内的应用也需要找到广告关闭触点，不使用固定坐标兜底。

收到点击或滑动事件、切换应用或熄屏时停止。普通应用最多扫描 12 秒，知乎最多 20 秒，顽鹿运动最多 10 秒。DeepSeek 主页只观察，不点击。文字、倒计时和图标仍可能被误判，请先阅读[检测条件](docs/rules.md)。执行日志可能包含页面文字、控件 ID 和位置，复制前请检查。

## 安装前检查

用解压工具打开 APK，查看 `assets/rules.json`，与[源码规则](app/src/main/assets/rules.json)对照。也可以用 Android Studio 的 APK Analyzer 查看合并后的 `AndroidManifest.xml`，确认没有 `android.permission.INTERNET`。

## 安装和开启

1. 使用 Android 7.0 或更高版本。在 Android Studio 打开含 `gradlew.bat` 的项目根目录，连接手机或启动模拟器，选择 `app` 并运行。
2. 也可以在 Windows 项目根目录执行 `.\gradlew.bat :app:assembleDebug`，将生成的 `app/build/outputs/apk/debug/app-debug.apk` 复制到手机，检查后安装。
3. 在手机设置中搜索“无障碍”，进入“已安装的应用”或“已下载的服务”，选择 **shake-ad-auto-skip**。阅读系统提示，确认信任后开启。要停用时，在同一位置关闭。
4. 打开目标应用，再回到本工具查看执行日志。查看证据、点击方式、坐标和停止原因。系统接受点击不代表广告已关闭。

## 采集开屏窗口

先确认启动记录显示“已加载 32 条规则 · 严格白名单已启用”，再冷启动白名单内的目标应用。回到本工具，按时间查看包名、窗口类名及匹配结果。系统报告的类名有时是对话框或控件，未必是 Activity。可多次启动对照，避免把普通页面加进规则。清空日志后重新连接服务可再次查看加载记录。

列表只保留最近 100 条，同一会话的扫描结果合并显示。点“复制全部日志”会把列表文字放入系统剪贴板，分享前请删去无关记录。Android Studio 的 Logcat 可选择目标设备，用 `tag:SkipService level:INFO` 查看服务调试信息。

## 规则示例

```json
[
  {
    "package": "com.deepseek.chat",
    "activity": ".*(Splash|Welcome|Ad)Activity.*",
    "keywords": ["跳过", "Skip", "跳过广告", "关闭广告", "跳"],
    "delayMs": 0,
    "windowMs": 12000
  }
]
```

修改 `app/src/main/assets/rules.json` 后重新构建、安装并重新连接服务。规则范围过宽可能误点普通按钮。详见[规则说明](docs/rules.md)和[隐私说明](docs/privacy.md)。

## 荣耀等国产 ROM 的后台设置

如果锁屏后服务经常停止，先确认无障碍开关仍开启。荣耀手机可在“设置 → 应用 → 应用启动管理”中找到本工具，关闭自动管理，按需允许后台活动、自启动和关联启动。参见[荣耀官方说明](https://www.honor.com/cn/support/content/zh-cn00458250/)。

其他系统可在设置中搜索“自启动”或“后台耗电管理”，仅调整本应用。菜单随版本变化，放宽限制可能增加耗电，也不能保证服务一直运行。服务正常时无需调整。

## 许可证

采用 [MIT 许可证](LICENSE)，版权归 miaoyu795-web 所有。允许使用、修改和分发，分发副本或实质部分时须保留版权和许可声明。软件按原样提供，不作担保。
