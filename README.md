# 钥匙串 · Keychain

离线 Android 账号与密码管理应用，使用 Kotlin 和 Android 原生界面开发。
An offline Android credential organizer built with Kotlin and native Android views.

当前源码版本：**1.10.1**（versionCode 14），应用包名：`com.vera.key`。

## 功能

- 按平台、账号、绑定分组及条目管理账号信息、密码与可自定义名称的多条备注；支持搜索、复制和拖动排序（平台详情内可打开三级折叠排序页）。
- 主密码解锁；Android 9 及以上可选用系统支持的强生物识别，仍保留主密码入口。
- 加密编辑草稿、离开应用自动锁定、禁止应用窗口截屏、剪贴板延时清理。
- `.cxb` 加密备份导入导出；授权文件夹后可设置每天或每周自动备份，保留最近 7 份自动备份。
- 主题、字号、圆角和颜色设置。

应用未声明 `INTERNET` 权限，无内置云服务或统计 SDK。
通过系统文件选择器选定的存储提供方可能自行同步文件；备份位置由用户控制。
自动备份由 Android JobScheduler 调度，实际执行时间受系统省电策略影响。

## 构建

| 项目 | 版本 |
| --- | --- |
| Android 最低版本 | Android 8.0 / API 26 |
| compileSdk / targetSdk | 35 / 35 |
| Android Gradle Plugin | 8.7.3 |
| Kotlin | 2.0.21 |
| Gradle Wrapper | 8.9 |
| 构建 JDK | 17 或 21，字节码目标为 17 |

安装上述 JDK、Android SDK Platform 35 和 Build Tools 34.0.0。
Windows 下请将工程放在不含中文或其他非 ASCII 字符的路径中。
使用 Android Studio 打开仓库根目录并配置 Gradle JDK；SDK 路径可由 IDE 写入本地的
`local.properties`，也可以通过 `ANDROID_HOME` 环境变量指定。该本地配置不应提交。
首次构建需要联网下载 Gradle 和构建依赖。

Windows：

```powershell
.\gradlew.bat :app:assembleDebug :app:lintDebug --no-daemon
```

macOS / Linux：

```sh
./gradlew :app:assembleDebug :app:lintDebug --no-daemon
```

调试 APK 位于 `app/build/outputs/apk/debug/`。发布包需要开发者自行配置签名；
仓库不包含签名私钥、密码或预编译 APK。覆盖已有安装需要相同签名，
请先在应用内备份，避免通过卸载来处理签名冲突而丢失数据。

## 数据与安全边界

源码使用 AES-256-GCM 加密数据，并使用 PBKDF2-HMAC-SHA256（310,000 次迭代）
从主密码派生包装密钥；可选生物识别路径使用 Android Keystore。
这些是实现说明，不代表经过独立安全审计。主密码遗失无法通过生物识别找回。
请妥善保存主密码及加密备份，不要在公开 Issue 中提供真实账号、密码、备份或敏感日志。

旧版单条备注自动读取为名称“备注”的记录。可无损表示为旧单备注的数据仍采用解密内容格式 2；
自定义名称、多条备注等无法由旧格式表示的数据使用格式 3，旧版本会拒绝读取而非忽略新增内容。
加密备份外层仍为格式 1。更新前请导出加密备份；包含格式 3 的保险库及备份需要支持该格式的应用版本。

Android 系统备份在清单中关闭，并设置了数据提取排除规则；应用自行导出的 `.cxb`
文件仍需由用户保管。剪贴板、系统文件提供方和已被攻破的设备不在应用可完全控制的范围内。

## 目录

```text
app/src/main/java/com/vera/key/  应用界面、数据模型、加密存储与备份
app/src/main/res/               主题、文字及矢量图标
gradle/wrapper/                 已校验的 Gradle 启动文件
third_party/                   第三方工具的许可及声明
docs/PUBLICATION_REVIEW.md      公开发布整理记录与验证边界
```

## 验证状态

本次整理的构建检查结果见 [公开发布整理记录](docs/PUBLICATION_REVIEW.md)。
新增针对单备注迁移、多备注往返、草稿及条目排序的 JVM 单元测试（`./gradlew :app:testDebugUnitTest`）；尚不构成完整自动化测试套件。
原交付说明中提及的额外测试脚本未随本次 ZIP 提供，不能作为本仓库可复现的测试结果。
生物识别、备份恢复和真实设备交互需要进一步实机验证。

## 许可证

自有代码、文档及本次新绘制的几何图标采用 [MIT License](LICENSE)。
Gradle Wrapper 及其启动脚本保留上游许可证，详见 [第三方声明](THIRD_PARTY_NOTICES.md)。
