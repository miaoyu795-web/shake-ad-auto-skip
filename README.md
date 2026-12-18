# shake-ad-auto-skip

本工具不申请网络权限；

所有规则以明文 JSON 放在 APK 的 assets/rules.json 内，可先读再装；

只做一件事：在开屏窗口出现时替用户点击“跳过”按钮，不屏蔽广告内容。

**当前只附带示例规则。** 只有包名为 `com.example.demo` 且事件类名包含 `Splash` 的窗口才会命中。其他应用没有记录是正常现象。

## 安装前检查

用解压工具打开 APK，查看 `assets/rules.json`，与[源码规则](app/src/main/assets/rules.json)对照。也可以用 Android Studio 的 APK Analyzer 查看合并后的 `AndroidManifest.xml`，确认没有 `android.permission.INTERNET`。

## 安装和开启

1. 使用 Android 7.0 或更高版本。在 Android Studio 打开含 `gradlew.bat` 的项目根目录，连接手机或启动模拟器，选择 `app` 并运行。
2. 也可以在 Windows 项目根目录执行 `.\gradlew.bat :app:assembleDebug`，将生成的 `app/build/outputs/apk/debug/app-debug.apk` 复制到手机，检查后安装。
3. 在手机设置中搜索“无障碍”，进入“已安装的应用”或“已下载的服务”，选择 **shake-ad-auto-skip**。阅读系统提示，确认信任后开启。要停用时，在同一位置关闭。
4. 打开匹配的应用，再回到本工具查看执行日志。“命中规则”表示已安排查找，出现“已点击”才表示系统接受了点击操作。点“清空日志”可删除本机记录。

## 规则示例

```json
[
  {
    "package": "com.example.demo",
    "activity": ".*Splash.*",
    "keywords": ["跳过", "Skip"],
    "delayMs": 300
  }
]
```

修改 `app/src/main/assets/rules.json` 后重新构建、安装并重新连接服务。规则范围过宽可能误点普通按钮。详见[规则说明](docs/rules.md)和[隐私说明](docs/privacy.md)。

## 荣耀等国产 ROM 的后台设置

如果锁屏后服务经常停止，先确认无障碍开关仍开启。荣耀手机可在“设置 → 应用 → 应用启动管理”中找到本工具，关闭自动管理，按需允许后台活动、自启动和关联启动。参见[荣耀官方说明](https://www.honor.com/cn/support/content/zh-cn00458250/)。

其他系统可在设置中搜索“自启动”或“后台耗电管理”，仅调整本应用。菜单随版本变化，放宽限制可能增加耗电，也不能保证服务一直运行。服务正常时无需调整。

## 许可证

采用 [MIT 许可证](LICENSE)，版权归 miaoyu795-web 所有。允许使用、修改和分发，分发副本或实质部分时须保留版权和许可声明。软件按原样提供，不作担保。
