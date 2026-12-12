## Android IDE v0.1.0（arm64 单 APK）

完全离线、在 Android 本机编译运行的多语言 IDE（Java / C / C++ / Python），单个 arm64-v8a APK。

### 本版可用

- **C / C++ / Python 编译运行**（Clang 21.1.8、CPython 3.14.0）；**Java 编译运行**在真机可用
- 编辑器：TextMate 高亮（四种语言）、行号、自动缩进、括号配对、多标签、自动保存、查找替换、跳转到行、编译报错可点击跳转
- 智能提示：clangd / python-lsp-server 真实补全与诊断；跳转到定义、查找引用
- 内置代码模板（`sout` / `psvm` / `main` / `fori` / `pdbg`），回车确认补全或展开模板
- 项目管理：新建 / 删除 / 导入导出 zip / 运行配置 / 在项目中查找；项目树默认收起，可随时展开
- **三套工具链内置在 APK 里**，装完即可离线使用（也可从 GitHub Release 下载 `prefix-*.tar.gz` 离线导入）

### 已知限制

- **调试功能尚未完善**：
  - C/C++ 调试受 Android 应用沙箱限制（`personality`/ptrace 被拒，`lldb`、`lldb-dap` 启动目标进程失败），暂不可用；
  - Java 调试（JDI）尚未实现；
  - 目前只有 **Python 调试（debugpy）** 全流程可用：断点、条件断点、单步、调用栈、变量、线程、表达式求值。
- Java 智能提示（jdtls）尚未打包，Java 目前只有高亮与模板补全
- 无代码折叠；无 instrumentation 测试

### 安装

安装包约 **734 MB**（Python 36 MB + OpenJDK 21 272 MB + LLVM 420 MB），支持 Android 8.0+ / arm64-v8a。

首次打开后进入「工具链」页，点「下载安装」即可从 APK 内置包离线安装。

### 反馈

问题与建议请开 issue：https://github.com/Cpanoe/Android-IDE/issues
