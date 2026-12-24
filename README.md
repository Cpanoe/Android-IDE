# Android IDE

一个**完全离线、在 Android 本机编译运行**的多语言 IDE：Java / C / C++ / Python 的编辑、编译、运行都在手机上完成，
不依赖云端、不需要用户自己装 JDK / Clang / Python，最终以**单个 arm64-v8a APK** 分发。

![项目列表](docs/screenshots/01-projects.png)

> 状态：**可用原型**。C / C++ / Python 的编译运行、clangd 与 pylsp 的智能提示、Python 调试（debugpy）、Java 调试（JDWP）都已实测通过；
> **调试功能尚未全部完善**（见文末「已知限制」），Java 智能提示（jdtls）尚未打包。

> 🎨 **界面**：默认是**新版界面**（更简洁的深色风格，见下方「新版界面」）。想用回原来的 IDEA Darcula 风格：
> 首页右上角 `⋮` → 设置 → 滑到底部「界面风格」→ 点「切换旧版 UI」；切回旧版后，同一位置会变成「切换新版 UI」，点一下就能换回来。
> 选择会持久保存，重启 App 后保持不变。

---

## 一、现在能做什么（均在本机实测）

| 能力 | 状态 | 证据 |
| --- | --- | --- |
| IDEA Darcula 风格界面（启动页 / 项目页 / 文件树 / 标签页 / 状态栏 / 运行窗口 / 调试面板） | ✅ | `docs/screenshots/01~05` |
| 编辑器：TextMate 高亮（Java/C/C++/Python）、行号、自动缩进、括号配对、多标签、自动保存、光标行列、查找替换、跳转到行、编译报错可点击跳转 | ✅ | 编辑器截图、替换后落盘校验 |
| 代码补全：clangd / python-lsp-server 真实补全；回车确认；内置模板 `sout`/`psvm`/`main`/`fori`/`pdbg` 回车展开 | ✅ | `20-clangd-completion.png` |
| 语法错误提示：clangd、pylsp 诊断以波浪线显示，点开有消息 | ✅ | `09-clangd-diagnostics.png`、`14-pylsp-diagnostics.png` |
| 跳转到定义 / 查找引用（基于 LSP） | ✅ | 实测跳转到函数定义、引用列表 |
| 项目：新建 / 删除 / 导入导出 zip / 运行配置（入口文件 + 运行参数）/ 在项目中查找 / 项目树可收起 | ✅ | 实测 |
| C 编译运行（Clang 21.1.8 + Bionic） | ✅ | 真机与模拟器输出 `Hello from CDemo (C)` |
| C++ 编译运行（Clang++ + libc++） | ✅ | `Hello from CppDemo (C++)` |
| Python 编译运行（CPython 3.14.0） | ✅ | 真机与模拟器均通过 |
| Java 编译运行（OpenJDK 21） | ✅（真机） | `javac` + `java`，加了兼容性 JVM 参数 |
| Python 调试（debugpy，DAP） | ✅ | 断点、条件断点、单步（步入/步过/步出）、调用栈、变量、线程、表达式求值 |
| C/C++ 调试（LLDB） | ❌ | Android 应用沙箱拒绝 `personality`/ptrace，`lldb-dap` 启动被拒，见「已知限制」 |
| Java 调试（JDWP） | 🟡 | JDWP 协议客户端 + 断点/单步/调用栈/变量/求值已实现；真实 JVM 单元测试通过，并在模拟器内用宿主机 JDK 以 attach 方式实测通过；MuMu 的 ARM 版 JDK 会崩（转译问题），真机待验证 |
| Java 智能提示（jdtls） | ❌ | 未打包（体积与依赖原因） |

<details>
<summary>更多截图</summary>

| 工作区 | 运行窗口 | 工具链管理 |
| --- | --- | --- |
| ![](docs/screenshots/02-workspace.png) | ![](docs/screenshots/03-run-console.png) | ![](docs/screenshots/04-toolchain.png) |

| Python 调试暂停 | 变量 / 调用栈 | 条件断点 |
| --- | --- | --- |
| ![](docs/screenshots/10-debug-paused.png) | ![](docs/screenshots/15-debug-threads.png) | ![](docs/screenshots/17-condition-dialog.png) |
</details>

### 新版界面（2026-12-24）

默认启用。项目首页、新建项目底部弹层、工具链、设置按设计稿的 V2 风格实现；
首页只保留**软件真的有的功能**（没有搜索框）；工具链页会真实读取已安装组件显示「已就绪 / 未安装」。
**代码编辑页**保留旧版的完整布局与全部功能（顶部工具栏、项目树开关、保存、运行、断点、调试、输出折叠、更多菜单、左侧项目树、多标签、底部运行/调试面板、状态栏），位置不变，只换成 V2 深色配色。
以前 IDEA 配色的旧版界面仍可随时切回（首页右上角 `⋮` → 设置 → 页面底部「切换旧版 UI」/旧版设置页底部「切换新版 UI」）。

| 首页 | 新建项目 | 代码编辑器 |
| --- | --- | --- |
| ![](docs/screenshots/30-v2-home.png) | ![](docs/screenshots/31-v2-new-project.png) | ![](docs/screenshots/32-v2-editor.png) |

| 输出面板 | 设置（底部可切换旧版 UI） | 工具链 |
| --- | --- | --- |
| ![](docs/screenshots/33-v2-output.png) | ![](docs/screenshots/34-v2-settings.png) | ![](docs/screenshots/35-v2-toolchain.png) |

---

## 二、安装与首次使用

1. 下载 Release 里的 `app-debug.apk`（约 **734 MB**，arm64-v8a，Android 8.0+）。
2. 安装后在「工具链 → 下载安装」里安装需要的工具链：
   - APK 内已内置三套工具链（Python / OpenJDK 21 / Clang+LLVM），**点「下载安装」会直接使用 APK 内置包解压，无需联网**；
   - 也可以把 `prefix-*.tar.gz` 放到 `filesDir/toolchain-import/` 用「导入」离线安装。
3. 新建项目 → 选语言 → ▶ 运行；输出、报错、退出码都在底部「运行」窗口。

> 首次安装体积大是因为三套工具链（Python 36 MB + JDK 272 MB + LLVM 420 MB）都在 APK 里，装完后完全离线可用。

---

## 三、内置工具链

| 组件 | 版本 | 来源 |
| --- | --- | --- |
| CPython | 3.14.0（含 pip / python-lsp-server / debugpy） | termux-packages recipe 按本应用前缀重编 |
| OpenJDK | 21.0.13.1（javac / java） | 同上 |
| Clang / Clang++ | 21.1.8（含 libc++、clangd、lldb、lldb-dap） | 同上 |

前缀固定为 `/data/user/0/com.cpanoe.androidide/files/usr`（targetSdk 28，允许在该目录执行 ELF），
所有二进制都通过 `LD_LIBRARY_PATH=$PREFIX/lib` 指向本应用私有库，不依赖系统库。

---

## 四、从源码构建

环境：Windows（或 Linux），JDK 21，Android SDK（platform 36、build-tools 36），Gradle 8.14.3（仓库自带 wrapper）。

```bash
# 1) 只编译 APK（不含内置工具链，体积约 15 MB）
./gradlew :app:assembleDebug

# 2) 把三套工具链打进 APK（需要先把 prefix-*.tar.gz 放进 app/src/main/assets/toolchain/）
./gradlew :app:assembleDebug -PbundledToolchain=true

# 3) 单元测试（101 个）
./gradlew test
```

工具链下载脚本：`tools/fetch-toolchains.ps1`（从 GitHub Release 下载到 assets 目录）。

---

## 五、工具链是怎么来的（CI）

`.github/workflows/build-toolchain.yml` 用 GitHub Actions + [termux-packages](https://github.com/termux/termux-packages) 在 Ubuntu 上交叉编译：

- 把 `TERMUX_APP__PACKAGE_NAME` 改成本应用包名、前缀改成本应用私有目录，再用 `build-package.sh` 编 python / openjdk / llvm 三组包及其依赖；
- 产出 `prefix-python.tar.gz` / `prefix-java.tar.gz` / `prefix-llvm.tar.gz`，上传到 GitHub Release；
- 三组包列表见 `ci/packages-*.txt`，踩过的坑（`-i` 被忽略、源站 454、license 检查等）记在 `docs/`。

---

## 六、模块结构

```
app                 壳：Application/DI/导航/主题
core:ui             设计系统（Darcula 配色、通用组件）
core:data           项目模型、JSON 持久化、zip 导入导出、模板、设置
core:process        进程执行（超时、按进程树 kill、流式读取）
core:archive        tar.gz 解压（保留权限/符号链接）
services:protocol   JSON-RPC（LSP/DAP 共用）
services:lsp        LSP 客户端与管理器（clangd / python-lsp-server）
services:dap        DAP 客户端（debugpy）
feature:project     项目列表 / 工作区 / 文件树 / 查找
feature:code        Sora Editor + TextMate 编辑器封装、补全、诊断、模板
feature:run         运行引擎（RunPlan 生成命令、控制台、可点击报错）
feature:debug       调试面板（断点、调用栈、变量、线程、求值）
feature:toolchain   工具链安装/导入
feature:settings    设置页
```

依赖方向单向：`feature:* → core:* / services:*`，`app` 只做组装。

---

## 七、已知限制（重要）

- **调试功能尚未完善**：
  - C/C++ 调试不可用：Android 10+ 的应用沙箱拒绝 `personality()` 与 ptrace，`lldb` / `lldb-dap` 启动目标进程失败（`personality set failed` / `Invalid argument`）；需要在真机上继续验证或给 LLDB 打补丁；
  - Java 调试（JDI）还没实现；
  - 条件断点、单步、变量、线程、求值这些能力目前只在 **Python（debugpy）** 上验证通过。
- Java 智能提示缺失：jdtls 未打包（体积大、依赖多），目前 Java 只有高亮与模板补全。
- 没有代码折叠；断点没有行号旁的红点（用菜单设置断点）。
- 没有 UI/instrumentation 测试，回归靠手动验证；单测 101 个覆盖数据层、运行命令拼装、协议、解压等纯逻辑。
- MuMu / 模拟器上 LLDB 相关能力受限，真机表现待验证。

---

## 八、文档

- `docs/01-现状与环境.md`：开发机环境、SDK/NDK/JDK 版本
- `docs/02-架构设计.md`：模块划分、依赖、运行时设计
- `docs/03-可行性验证计划.md`：Android 执行 ELF、Bionic、ptrace 等关键验证
- `docs/05-阶段总结-2026-12-09.md`：逐阶段实测记录与踩坑
- `docs/06-交接与下一步.md`：现状快照、未完成清单
- `docs/07-单APK打包指南.md`：如何打带工具链的单 APK
- `docs/08-需求对照表.md`：需求 → 实现 → 证据
- `docs/09-实施计划与差距评估.md`：差距、风险与 P0/P1 计划

---

## 九、路线图

1. **P0**：C/C++ 调试（lldb 补丁或真机验证）、jdtls 打包、Java 调试
2. **P1**：代码折叠、断点红点、UI 测试、工具链包完整性校验
3. **P2**：格式化（clang-format / black）、多主题、平板布局、发布流水线（打 tag 自动出 APK）

---

## 十、许可

仓库暂未声明开源许可证；如需使用请先联系作者。
