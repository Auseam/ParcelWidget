# 取件码 · ParcelWidget

[English](README.en.md) · Android 10+ · 简体中文界面

将中文快递通知里的取件码按取件点分组，在桌面查看待取包裹。支持手动录入和自定义模板。

**[下载 v1.0.11 APK](https://github.com/Auseam/ParcelWidget/releases/download/v1.0.11/ParcelWidget-v1.0.11.apk)** · [版本说明](https://github.com/Auseam/ParcelWidget/releases/tag/v1.0.11) · [校验文件](https://github.com/Auseam/ParcelWidget/releases/download/v1.0.11/SHA256SUMS.txt)

<p>
  <img src="docs/screenshots/pickups.png" alt="待取件列表 · 虚构消息" width="288">
  <img src="docs/screenshots/preferences.png" alt="小组件样式与权限" width="288">
</p>

待取件列表 · 虚构消息 · 小组件样式与权限

## 安装与首次使用

用手机打开上方 APK 链接，下载后点开文件安装。如果 Android 提示，请仅为本次使用的下载应用授权，安装完成后可关闭该权限。确认文件名是 `ParcelWidget-v1.0.11.apk`。

打开「取件码」，先手动录入虚构消息「【示例物流】包裹已到北门驿站，取件码 A102。」。长按桌面空白处添加横向或竖向小组件。

<details>
<summary>核验下载文件和签名证书</summary>

本项目使用独立发布签名。若同包名的本地构建签名不同，请先保留原有数据，避免直接卸载。

- APK SHA-256  `66eaa5d32d2a4a13a91ff44c47196166f2879fddc083b86711aa8c4ca3bd828f`
- 签名证书 SHA-256  `1204bf9ecb49138b2dd7927937fb80a7e8d19df68ed1e31e7e7972f0ce78cb65`

~~~powershell
Get-FileHash -Algorithm SHA256 .\ParcelWidget-v1.0.11.apk
~~~

</details>

## 日常使用

在待取件列表核对地点和取件码。领取后标记为已取件。在设置中调整小组件背景和深色文字。遇到识别不准的格式，可进入「短信模板」选取示例文字。

<img src="docs/screenshots/widget.png" alt="桌面上的取件码小组件，仅含模拟数据" width="270">

桌面示例中还装有独立的透明日程和四日天气。

## 从源码构建

准备 Android SDK 35 和 JDK 21，首次构建需要联网下载依赖。

~~~sh
./gradlew :app:testDebugUnitTest :app:assembleDebug
~~~

Windows 使用 `.\gradlew.bat`。最低支持 Android 10。项目中的测试短信由合成样例组成。

设备测试会写入测试记录和模板、使用剪贴板。仅在独立模拟器上运行设备测试。上面的本地单元测试命令不会连接手机。

## 权限与局限

- 读取短信、接收短信分别用于扫描已有短信和处理新短信。Android 或安装来源可能限制这些权限。未授权时可以手动添加。
- 可选的通知使用权是系统级授权，范围很广。应用只处理默认短信应用的新通知，适用于部分服务消息，不能补读已清除的通知。
- 应用没有申请联网权限。记录和自定义模板保存在本机，桌面上的取件码会被能看到屏幕的人读到。勿在问题反馈中粘贴真实短信和取件码。
- 解析规则会尝试排除验证码和金融消息，也可能漏识别或误识别，请以原通知为准。

## 许可

原创部分可选择 [MIT](LICENSE-MIT) 或 [Apache-2.0](LICENSE-APACHE)。上游代码、资源和数据按各自的[第三方说明](THIRD_PARTY.md)使用。
