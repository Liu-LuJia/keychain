# 第三方组件及素材说明

## 随仓库分发的构建工具

Gradle Wrapper 8.9（`gradle/wrapper/gradle-wrapper.jar`、`gradlew`、`gradlew.bat`）
来自 [Gradle 官方 v8.9.0 源码](https://github.com/gradle/gradle/tree/v8.9.0)。
启动脚本保留原始版权头；附带上游 [LICENSE](third_party/GRADLE-LICENSE.txt)
与 [NOTICE](third_party/GRADLE-NOTICE.txt)。Gradle 自身使用 Apache-2.0 许可；
完整上游许可文件还列有其包含组件的独立条款，不由本仓库 MIT 许可覆盖。

Wrapper JAR SHA-256：`498495120a03b9a6ab5d155f5de3c8f0d986a449153702fb80fc80e134484f17`。
已与 [Gradle 官方校验值](https://services.gradle.org/distributions/gradle-8.9-wrapper.jar.sha256) 核对。
Gradle 发行包 SHA-256 已写入 Wrapper 配置。

## 构建时获取的依赖

Android Gradle Plugin 8.7.3、Kotlin Gradle Plugin 2.0.21 及 Kotlin 标准库由配置的
Google Maven / Maven Central / Gradle Plugin Portal 获取；仓库不内置这些库的二进制文件。
Android SDK、JDK 也不随仓库分发。分发应用二进制或新增依赖时应另行核对其许可证要求。
应用没有显式引入其他第三方运行时 UI、云服务或统计库。

## 素材

原 ZIP 没有给图标提供作者或授权信息，因此没有将原图标声明为 MIT 授权。
公开版本删除旧 WebP 启动图标和未使用的模板背景，重新以基础几何路径绘制了操作图标及锁形启动图标。
这些新矢量资源未使用第三方图标包、字体、照片或音视频素材，并随项目采用 MIT 许可。
