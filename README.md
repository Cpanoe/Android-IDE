# Android IDE

一个**完全离线、本地运行**的 Android IDE：Java / C / C++ / Python 的代码编辑、编译、运行与调试都在手机上完成，
不需要联网、不需要用户自己装 JDK / GCC / Python，最终以单个 arm64-v8a APK 分发。

![项目列表](docs/screenshots/01-projects.png)

## 现状（2026-12-09）

**已经能用的部分**（都在 Android 12 模拟器上实测过）：

- IDEA Darcula 风格的界面：启动页、项目页（工具栏 / 文件树 / 标签页 / 编辑器 / 状态栏 / 运行窗口）。
- 代码编辑器：TextMate 语法高亮（Java / C / C++ / Python）、行号、自动缩进、括号配对与高亮、多标签、600ms 自动保存。
- 项目管理：新建（四语言模板）、删除、文件树、新建文件/目录、重命名、删除、**zip 导入/导出**（系统文件选择器）。
- 运行引擎：按语言生成编译/运行命令、注入工具链环境变量、实时输出 stdout/stderr、可停止、可向程序发送 stdin、显示退出码与耗时。
- 工具链管理：tar.gz 解包（保留可执行权限与软链）、sha256 校验、多镜像下载、离线导入。
- CI：GitHub Actions 用 termux-packages 按 `com.cpanoe.androidide` 前缀交叉编译 Android 工具链。

![项目页](docs/screenshots/02-workspace.png)
![运行窗口](docs/screenshots/03-run-console.png)

**还没有的部分**（不会在界面里假装可用）：

- 真实 CPython / OpenJDK 21 / clang 的运行验证 —— 工具链仍在 CI 编译中。
- clang / clangd / LLDB 的 Android 构建方案（termux-packages master 没有对应 recipe）。
- LSP（补全、跳转定义、查找引用、诊断）与 DAP（断点、单步、变量、调用栈、线程、表达式求值）。

![工具链管理](docs/screenshots/04-toolchain.png)

## 文档

- [`docs/01-现状与环境.md`](docs/01-现状与环境.md) —— 接手时的项目实际情况、本机环境
- [`docs/02-架构设计.md`](docs/02-架构设计.md) —— 模块划分、工具链集成、执行方案
- [`docs/03-可行性验证计划.md`](docs/03-可行性验证计划.md) —— 必须实测的技术风险清单与结果
- [`docs/04-开发进度.md`](docs/04-开发进度.md) —— 阶段状态、踩坑记录
- [`docs/05-阶段总结-2026-12-09.md`](docs/05-阶段总结-2026-12-09.md) —— 当天完成的事、实测证据、未完成项

## 模块结构

```
:app                 壳：Application、导航、主题
:core:data           项目模型 / 仓库（文件读写、zip 导入导出）/ 模板 / 工具链路径
:core:process        子进程：一次性命令 + 长驻会话（实时输出、stdin、停止）
:core:archive        tar.gz 解包（软硬链接、权限位、pax 头）
:core:ui             IDEA Darcula 配色等共享 UI 资源
:feature:project     项目列表、项目工作区、文件树、标签页
:feature:code        Sora Editor + TextMate 编辑器封装
:feature:run         运行计划、运行控制、运行控制台
:feature:toolchain   工具链检测 / 下载 / 离线导入
```

## 环境要求

- Windows + JDK 21（构建用；系统 JDK 26 不行，AGP 8.13 不支持）
- Android SDK：platform 36、build-tools 36.0.0、NDK 27.2.12479018（交叉编译探针用）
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

## 工具链怎么来

工具链不进仓库，由 CI 按本 APK 的包名前缀编译：

1. GitHub Actions 在 `ghcr.io/termux/package-builder` 里克隆 termux-packages，把 `TERMUX_APP__PACKAGE_NAME` 改成 `com.cpanoe.androidide`。
2. 编译并打包成 `prefix-<组>.tar.gz`，上传到 Release（tag `toolchain`）。
3. App 的「工具链管理」页下载并解压到 `filesDir/usr`；也可以把 tar.gz 手动放进 `filesDir/toolchain-import/` 后点「导入」，全程离线。

> 为什么必须自己编：Termux 官方 .deb 里写死了 `/data/data/com.termux/...` 前缀，
> 直接塞进我们的应用目录会让 `sys.prefix`、`OPENSSLDIR` 等路径全部失效。
