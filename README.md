# Android IDE

一个**完全离线、本地运行**的 Android IDE：Java / C / C++ / Python 的代码编辑、编译、运行与调试都在手机上完成，
不需要联网、不需要用户自己装 JDK / GCC / Python，最终以单个 arm64-v8a APK 分发。

![项目列表](docs/screenshots/01-projects.png)

## 现状（2026-12-09）

**已经能用、并且在 Android 12 模拟器上实测过的部分**：

| 能力 | 状态 | 证据 |
| --- | --- | --- |
| IDEA Darcula 风格界面（启动页 / 项目页 / 工具栏 / 文件树 / 标签页 / 状态栏 / 运行窗口 / 调试面板） | ✅ | `docs/screenshots/01~05` |
| 编辑器：TextMate 高亮（Java/C/C++/Python）、行号、自动缩进、括号配对、多标签、自动保存、光标行列号、查找替换 | ✅ | 编辑器截图、替换后落盘校验 |
| 项目管理：新建（四语言模板）、删除、文件树（可折叠）、新建/重命名/删除文件与目录、zip 导入/导出 | ✅ | 新建 `Util.java`、`src/main/Foo.java` 等实测 |
| 在项目中查找：全项目纯文本搜索（跳过 build 与二进制），结果可点击跳转 | ✅ | 搜 `print` 得到 `1 处匹配 · main.py:2` |
| 设置页：字号 / Tab 宽度 / 自动换行 / 行号，改完即时生效并持久化 | ✅ | 调到 20 sp 后编辑器字号变大 |
| 运行引擎：编译/运行命令、工具链环境变量、stdout/stderr 实时输出、停止、stdin、退出码与耗时 | ✅ | 运行窗口截图 |
| CPython 3.14 本地运行 | ✅ | `Hello from PyDemo (Python)`、`退出码 0，用时 417 ms` |
| 工具链管理：tar.gz 解包（保留执行位与软链）、sha256 校验、多镜像下载、离线导入 | ✅ | `usr/lib/libz.so.1.4`、`usr/bin/python3` 实测 |
| LSP 客户端（JSON-RPC 分帧、进程管理、诊断波浪线、补全弹窗、跳转到定义、查找引用） | ✅ | 四项能力先用假服务器验证；**真 clangd 21.1.8 与真 pylsp 1.15.0 都已在设备上跑通**（状态栏 `智能提示：clangd` / `智能提示：python-lsp-server`，故意写错的代码出现波浪线） |
| **C 编译运行**（clang 21.1.8，IDE 内一键：编译→执行→输出） | ✅ | `Hello from CDemo (C)`、`退出码 0，用时 1184 ms`，见 [截图](docs/screenshots/07-run-c.png) |
| **C++ 编译运行**（clang++ 21.1.8 + libc++ + 线程） | ✅ | `Hello from CppDemo (C++)`、`退出码 0`，见 [截图](docs/screenshots/08-run-cpp.png) |
| DAP 客户端（协议层、debugpy 启动器、断点/单步/变量/调用栈/求值 UI） | 🟡（失败路径验证） | 面板显示「No module named debugpy」 |
| CI：用 termux-packages 按 `com.cpanoe.androidide` 前缀交叉编译工具链 | ✅ | Release 里有 `prefix-zlib.tar.gz`、`prefix-python.tar.gz(36.5MB)`、`prefix-llvm.tar.gz(419.9MB)` |
| APK 内置工具链（单 APK 离线安装路径） | ✅ 代码就绪（等 java 组） | `-PbundledToolchain` 复制任务实测、`installFromAssets` 编译通过，见 [docs/07](docs/07-单APK打包指南.md) |

![项目页](docs/screenshots/02-workspace.png)
![运行窗口](docs/screenshots/03-run-console.png)

**还没有的部分**（界面里不会假装可用，会明确显示"缺少什么"）：

- **OpenJDK 21 / javac / JVM**：工具链已装进设备（`usr/lib/jvm/java-21-openjdk`），但 `java -version` 在 **MuMu 模拟器上直接崩溃**：`Internal Error (assembler_aarch64.hpp:245) guarantee(val < (1ULL << nbits)) failed: Field too big for insn`（`-Xint`、关压缩指针、关 SVE 都一样）。MuMu 是 AMD 主机 + ARM 转译，**需要真机复验**，在此之前不声称 Java 可用。
- **LLDB 真调试**：`lldb` / `lldb-server` 能加载目标、设断点，但启动与 attach 都被系统拒绝（`personality set failed: Invalid argument`、`attach failed: Invalid argument`）。原因是 Android 应用域（untrusted_app）禁止 `personality()`/`ptrace`，与工具链无关；同样需要真机或 root 环境再评估。
- ~~真 pylsp~~：**已装进设备并实测**（`python-lsp-server 1.15.0`；设备上现场编出了 `ujson` 的 cp314 aarch64 轮子）。要把它打进工具链归档，需要在 CI 里加 `pip install` 或把 `site-packages` 一起打包。
- **debugpy**：同上，`pip install debugpy` 需要编译器。
- **单 APK 打包**：机制已就绪（[docs/07](docs/07-单APK打包指南.md)），等 `java` 组产出后即可打出约 650 MB 的完整 APK；当前只发 debug APK。
- **代码折叠**（Sora Editor 没有内置折叠，需要自己做折叠区域模型）。

![工具链管理](docs/screenshots/04-toolchain.png)
![调试面板](docs/screenshots/05-debug.png)

## 单 APK（工具链随包分发）

机制已就绪并本地验证过体积：`.\gradlew.bat :app:assembleDebug "-PbundledToolchain=<归档目录>"`。
实测把 `prefix-python.tar.gz`（36.5 MB）打进 debug APK 后整包 **50.5 MB**，
APK 内条目是 `assets/toolchain/prefix-python.targz`（38.2 MB，未被解压）。

踩过一个坑：**AAPT2 会把 assets 里 `.tar.gz` 后缀的文件自动解压成裸 tar 并改名**（同文件会涨到 124 MB），
所以复制时改后缀成 `.targz`；读取侧按 `.targz`/`.tar.gz`/`.tar` 三种名字都试，
解包器靠 gzip 魔数自动区分。详见 [docs/07](docs/07-单APK打包指南.md)。
## 文档

逐项对照原始需求的表格见 [docs/08-需求对照表.md](docs/08-需求对照表.md)（✅ 实测 / 🟡 链路验证 / ❌ 未做）。


- [`docs/01-现状与环境.md`](docs/01-现状与环境.md) —— 接手时的项目实际情况、本机环境
- [`docs/02-架构设计.md`](docs/02-架构设计.md) —— 模块划分、工具链集成、执行方案
- [`docs/03-可行性验证计划.md`](docs/03-可行性验证计划.md) —— 技术风险清单与实测结果（V0/V4 已通过）
- [`docs/04-开发进度.md`](docs/04-开发进度.md) —— 阶段状态、踩坑记录
- [`docs/05-阶段总结-2026-12-09.md`](docs/05-阶段总结-2026-12-09.md) —— 当天完成的事、实测证据、未完成项
- [`docs/06-交接与下一步.md`](docs/06-交接与下一步.md) —— 从哪里继续、怎么验证、有哪些坑

## 模块结构

```
:app                 壳：Application、导航、主题
:core:data           项目模型 / 仓库（文件读写、zip 导入导出）/ 模板 / 工具链路径
:core:process        子进程：一次性命令 + 长驻会话（实时输出、stdin、停止）+ 字节级流
:core:archive        tar.gz 解包（软硬链接、权限位、pax 头）
:core:ui             IDEA Darcula 配色等共享 UI 资源
:feature:project     项目列表、项目工作区、文件树、标签页、状态栏
:feature:code        Sora Editor + TextMate 编辑器封装、查找替换、LSP 诊断/补全接入
:feature:run         运行计划、运行控制、运行控制台
:feature:toolchain   工具链检测 / 下载 / 离线导入
:feature:debug       调试面板（调用栈 / 变量 / 求值 / 控制）
:services:protocol   JSON-RPC 分帧（LSP 与 DAP 共用，可配置 params/result/event 字段名）
:services:lsp        语言服务器：规格、客户端、管理器
:services:dap        DAP：客户端、debugpy 启动器、会话管理
```

## 环境要求

- Windows + JDK 21（构建用；系统 JDK 26 不行，AGP 8.13 不支持）
- Android SDK：platform 36、build-tools 36.0.0、NDK 27.2.12479018（交叉编译探针用）
- 首次准备可执行 `tools/setup-windows.ps1`

## 构建

```powershell
$env:JAVA_HOME='D:\Develop\Android\jdk21'
$env:ANDROID_HOME='D:\Develop\Android\sdk'
.\gradlew.bat :app:assembleDebug
```

APK 输出：`app/build/outputs/apk/debug/app-debug.apk`

单元测试（纯 JVM，不需要设备）：`.\gradlew.bat testDebugUnitTest`，当前 **45 个用例全绿**：
- `:feature:run` 12 个：`RunPlan` 的命令拼装（python/java/c/cpp 四种语言的编译与运行命令、
  `entryFile` / `runArgs` 处理、缺工具链时的报错文案、跳过 `build/` 产物）。
- `:services:protocol` 8 个：`JsonRpcConnection` 的 `Content-Length` 分帧、请求/响应、
  通知、服务端请求默认回复、DAP 的 `arguments/body` 字段名、错误与超时处理。
- `:core:data` 14 个：`ProjectRepository` 的创建/删除、`index.json` 持久化、文件树排序、
  路径越界防护、zip 导入导出（zip-slip 跳过、语言识别、重名加序号）。
- `:services:lsp` 7 个：`LspServers.forLanguage` 的启动参数与「缺 X」失败文案、
  clangd 的 `compile_commands.json` 生成（含 `build/` 跳过、已存在不覆盖、`-std` 不重复）。
  这组测试当场抓到两个真 bug：Windows 路径手拼 JSON 产生非法转义、`-std=-std=c17` 重复前缀。
- `:core:archive` 4 个：tar 解析器（裸 tar / gzip 包装、嵌套目录、`../` 越界跳过、目录条目）。

> 构建配置（`settings.gradle.kts`、`gradle/wrapper/gradle-wrapper.properties`）默认走腾讯云镜像，
> 因为国内直连 Gradle / Maven Central 会超时。能直连的话换成官方地址即可。

## 工具链怎么来

工具链不进仓库，由 CI 按本 APK 的包名前缀编译（`.github/workflows/toolchain.yml`，包列表在 `ci/build-packages.txt`）：

1. GitHub Actions 在 `ghcr.io/termux/package-builder` 里克隆 termux-packages，把 `TERMUX_APP__PACKAGE_NAME` 改成 `com.cpanoe.androidide`。
2. 分三组编译：`python`（依赖从源码编）、`java`（`libsndfile`/`pulseaudio`/`openjdk-21`）、`llvm`（`libllvm`，产出 clang/clangd/lld/lldb）。
3. 打包成 `prefix-<组>.tar.gz` 上传到 Release（tag `toolchain`），构建日志也一起上传，方便离线排查。
4. App 的「工具链管理」页下载并解压到 `filesDir/usr`；也可以把 tar.gz 手动放进 `filesDir/toolchain-import/` 后点「导入」，全程离线。

> 为什么必须自己编：Termux 官方 .deb 里写死了 `/data/data/com.termux/...` 前缀，
> 直接塞进我们的应用目录会让 `sys.prefix`、`OPENSSLDIR` 等路径全部失效。
