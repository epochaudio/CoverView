# CoverView

CoverView 是一个面向 Android 8.0+ 的全屏局域网 WebView 显示器，用来长期显示本地 Web 服务提供的 Roon 音乐封面页面。

## 目标

- 首次启动时输入访问地址，例如 `http://192.168.0.134:3666`。
- 保存地址后，后续启动自动全屏打开该地址。
- 不显示地址栏、标签页、工具栏等浏览器界面。
- 开启 JavaScript 和 DOM Storage，保证本地 Web 页面能正常运行。
- 保持屏幕常亮，适合长期作为音乐封面显示器使用。
- 页面手势和键盘控制尽量交给 Web 服务本身处理。
- 支持 Android 8.0 及以上版本。

## 操作方式

首次启动：

1. 输入本地服务地址。
2. 点击“保存并打开”。
3. App 会保存地址并进入全屏显示。

修改地址：

1. 长按屏幕左上角隐藏区域 3 秒。
2. 进入地址设置页面。
3. 输入新地址并保存。

左上角隐藏区域只用于管理入口，避免和页面主体的手势控制冲突。

## 稳定性设计

- WebView 加载失败时显示错误提示。
- 网络或服务暂时不可用时，每 30 秒自动重试。
- WebView 渲染进程崩溃后会自动重建并重新加载当前地址。
- App 回到前台时会重新进入沉浸式全屏。
- 默认拦截非 HTTP/HTTPS 跳转，避免页面把 App 拉到外部应用。

## 局域网 HTTP 访问

目标地址通常是 `http://192.168.x.x:port`。Android 9 以后默认对明文 HTTP 更严格，所以本 App 显式允许明文流量，用于访问局域网服务。

## 构建

项目使用标准 Android Gradle 工程结构。

```bash
gradle assembleDebug
```

调试安装：

```bash
gradle installDebug
```

## 主要结构

- `app/src/main/AndroidManifest.xml`：权限、Activity、明文 HTTP 和全屏主题配置。
- `app/src/main/java/com/epochaudio/viewer/MainActivity.java`：地址设置、全屏 WebView、错误重试、隐藏管理入口。
- `app/src/main/res/values/styles.xml`：无标题栏、黑色背景、全屏窗口样式。
