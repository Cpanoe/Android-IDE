# Android IDE

一个**完全离线、本地运行**的 Android IDE：Java / C / C++ / Python 的代码编辑、编译、运行与调试都在手机上完成，
不需要联网、不需要用户自己装 JDK / GCC / Python，最终以单个 arm64-v8a APK 分发。

## 现状

当前是可运行的骨架：项目创建 / 列表 / 删除、文件树、只读预览。
编译、运行、调试、LSP、DAP 仍在开发中，**没有实现的功能不会在界面里假装可用**。

详细设计与进度见 `docs/`：

- `docs/01-现状与环境.md` —— 接手时的项目实际情况、本机环境
- `docs/02-架构设计.md` —— 模块划分、工具链集成、执行方案
- `docs/03-可行性验证计划.md` —— 必须实测的技术风险清单
- `docs/04-开发进度.md` —— 已完成 / 未完成 / 踩坑记录

## 环境要求

- Windows + JDK 21（构建用；系统 JDK 26 不行，AGP 8.13 不支持）
- Android SDK：platform 36、build-tools 36.0.0
- 首次准备可执行 `tools/setup-windows.ps1`

## 构建

```powershell
$env:JAVA_HOME='D:\Android\jdk21'
$env:ANDROID_HOME='D:\Android\sdk'
.\gradlew.bat :app:assembleDebug
```

APK 输出：`app/build/outputs/apk/debug/app-debug.apk`

> 构建配置（`settings.gradle.kts`、`gradle/wrapper/gradle-wrapper.properties`）默认走腾讯云镜像，
> 因为国内直连 Gradle / Maven Central 会超时。能直连的话换成官方地址即可。
