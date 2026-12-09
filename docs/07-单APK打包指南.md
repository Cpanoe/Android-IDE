# 07 · 单 APK 打包指南（工具链随包分发）

本文说明「把编译好的工具链塞进 APK」这条路怎么走、体积是多少、哪些坑已经踩过。
目标产物：**一个 arm64-v8a 的 APK，装完就能离线编译运行 Java / C / C++ / Python**。

## 1. 现在的状态

- 代码侧已经打通：`ToolchainInstaller.bundledAsset()` / `installFromAssets()` 会优先从
  `assets/toolchain/prefix-*.targz`（或 `.tar.gz` / `.tar`）安装；找不到才回退到网络下载。
- 构建侧有一个显式开关 `-PbundledToolchain=<目录>`，把归档复制进 `app/src/main/assets/toolchain/`
  再打包（见 `app/build.gradle.kts` 末尾的 `copyBundledToolchain` 任务）。
- 默认**不打**工具链：带 LLVM + JDK 的 APK 会到 600 MB+，不适合每轮调试都装。

## 2. 三组工具链（CI 产出）

| 组 | 归档 | 大小 | 内容 | 状态 |
| --- | --- | --- | --- | --- |
| `python` | `prefix-python.tar.gz` | 36.5 MB | CPython 3.14.10 + openssl/sqlite/xz/zstd/readline | ✅ 已产出 |
| `llvm` | `prefix-llvm.tar.gz` | 419.9 MB | LLVM 21.1.8：clang / clang-tools-extra（clangd）/ lld / lldb（含 Python 绑定） | ✅ 已产出 |
| `java` | `prefix-java.tar.gz` | 约 180–260 MB | OpenJDK 21.0.13.1 + javac + JVM | ⏳ 修复 alsa-plugins 依赖后重编中 |

三份加起来约 640–720 MB，解压后约 1.6–1.8 GB。

## 3. 打包步骤

```powershell
# 1) 拉取（会自动走 ghfast.top 镜像，GitHub 直连经常超时）
.\tools\fetch-toolchains.ps1                 # 默认下载到 .tmp\toolchains
# 也可以指定：.\tools\fetch-toolchains.ps1 -OutDir D:\ide-toolchains -Components python,llvm

# 2) 打进 APK
$env:JAVA_HOME='D:\Develop\Android\jdk21'; $env:ANDROID_HOME='D:\Develop\Android\sdk'
.\gradlew.bat :app:assembleDebug -PbundledToolchain=".tmp\toolchains"

# 3) 确认 assets 真的进去了
tar -tzf app\build\outputs\apk\debug\app-debug.apk | Select-String 'assets/toolchain'
```

装到设备后打开「工具链」页，每组显示「未安装 / 下载安装」，点一下就会走
`installFromAssets`（日志里会写「使用 APK 内置工具链 …」），全程不联网。

## 4. 体积与设备要求

- APK：约 15 MB（不带工具链）→ **650 MB 左右**（三组全带）。
- 解压后占用：`filesDir/usr` 约 1.7 GB；加上项目文件、build 产物，建议设备留 **3 GB 以上**。
- 安装方式：`adb install -r app-debug.apk`；部分系统对 >500 MB 的 APK 安装较慢，属正常现象。
- 如果想压体积，可以先只带 `python`（36.5 MB）验证链路，再逐步加 `llvm`、`java`。

## 5. 已知坑

1. **AAPT2 会把 `assets/` 里以 `.tar.gz` 结尾的文件自动解压成裸 tar 并改名**（实测：`prefix-python.tar.gz`
   36.5 MB → APK 里变成 `assets/toolchain/prefix-python.tar` 124.4 MB，体积翻三倍；LLVM 那种包更夸张）。
   所以 `copyBundledToolchain` 复制时把后缀改成 `.targz`，AAPT2 就不动它了 —— 实测 APK 里是
   `assets/toolchain/prefix-python.targz` 38.2 MB，整包 50.5 MB。
   代码侧读资产时按 `.targz` → `.tar.gz` → `.tar` 顺序找，三种命名都能用；
   `TarGzExtractor.extractArchive()` 靠魔数 `1F 8B` 区分 gzip / 裸 tar。
2. **`-PbundledToolchain` 的相对路径按仓库根解析**：Gradle 的 `from(String)` 默认相对 `app/`，
   找不到目录时 Copy 任务静默成功（也不报错）。代码里已改成 `rootProject.file(dir)`。
2. **不要把这些归档提交进仓库**：`.gitignore` 已经忽略 `app/src/main/assets/toolchain/*.tar.gz`；
   用 `tools/fetch-toolchains.ps1` 在本地拉取即可。
3. **解压需要可执行权限**：`TarGzExtractor` 会按 tar 头里的 mode 调 `Os.chmod`，
   并且保留符号链接（`libz.so -> libz.so.1.4` 这类），否则 `clang` / `javac` 起不来。
4. **不要用静态链接的二进制**：Android 的 Bionic 会拒绝 `TLS segment is underaligned` 的静态 ELF（见 docs/03 §6.2），
   所以工具链必须是动态链接（termux 的包本来就是）。
5. **前缀必须匹配**：二进制里写死了 `/data/data/com.cpanoe.androidide/files/usr`，
   所以只能用我们自己 CI 编的包，不能拿 com.termux 的 .deb 直接用（见 docs/02 决策 D2）。

## 6. 还没做的部分

- `java` 组还没成功产出，Java 的端到端（javac + JVM）要等它。
- `jdtls`（Eclipse JDT Language Server）与 `pylsp` / `debugpy` 还没打进任何一组，
  所以 LSP/DAP 的真实语言服务器仍缺失（代码链路已用假服务器验证）。
- 单 APK 的「release 签名 + 版本号」还没做，目前只产出 debug APK。

### 附：归档体积（2026-12-10 更新）

| 归档 | 解压后 | 压缩包 |
| --- | --- | --- |
| `prefix-python.tar.gz` | ~120 MB | 36.46 MB |
| `prefix-java.tar.gz` | ~700 MB | 272.46 MB |
| `prefix-llvm.tar.gz` | ~1.2 GB | 419.92 MB |

三个都打进 APK 时，APK 约 **730 MB**，解压后约 **2 GB**（设备建议留 3 GB 以上）。也可以只带 python + llvm（约 460 MB），Java 单独按需下载。
## 实测：733.6 MB 单 APK（三件套全内置）

2026-12-10 00:10 在 MuMu（Android 12）上完整走了一遍：

```powershell
# 1) 三个归档放进一个目录
.tmp\toolchains-all\{prefix-python.tar.gz, prefix-java.tar.gz, prefix-llvm.tar.gz}
# 2) 构建（44 秒）
.\gradlew.bat :app:assembleDebug "-PbundledToolchain=.tmp\toolchains-all"
# 3) APK 内容核对
```

结果：

| 项 | 数值 |
| --- | --- |
| APK 体积 | **733.6 MB** |
| APK 内条目 | `assets/toolchain/prefix-python.targz` 36.5 MB、`prefix-java.targz` 272.5 MB、`prefix-llvm.targz` 419.9 MB（AAPT2 没有解压，说明 `.targz` 改名规避生效） |
| `adb install` 耗时 | **27.5 秒** |
| 清空工具链后从 APK 安装 | Python ≈50 s、OpenJDK ≈150 s、LLVM ≈240 s，日志显示「使用 APK 内置工具链 toolchain/prefix-xxx.targz」，全程**不联网** |
| 装完后跑 C 项目 | `clang` 来自 APK 内置归档，编译+运行 `退出码 0，用时 791 ms` |

顺手抓到两个只有「清空工具链重装」才会暴露的 bug，已修：

1. `ToolchainPaths.javaHomeDir` 原来是 `val`（构造时算一次）→ 后装的 JDK 永远识别不到。改成 `get()` 每次探测。
2. 归档里不含 `usr/tmp`，重装后 clang 报 `unable to make temporary file: No such file or directory`。现在安装完成后、以及每次运行/LSP/DAP 启动前都会 `ensureDirectories()`。
## 让 LSP / DAP 也随包分发：`python-pylsp` 配方

Python 的智能提示与调试分别依赖 `python-lsp-server` 和 `debugpy`，它们不是 termux 官方包，早期只能在设备上手工 `pip install`（还卡在 cp314 没有 ujson 轮子）。现在改成 **在 CI 里把它们装进 python 前缀**：

- 配方：`ci/recipes/python-pylsp/build.sh`（`TERMUX_PKG_DEPENDS="python"`，`termux_step_make_install` 里用 python 自带的 ensurepip wheel 调 pip 安装 `python-lsp-server debugpy`，`ujson`/`debugpy` 的 C 扩展用构建环境的 clang 现场编译）。
- workflow：`ci/recipes/*` 会被复制进 `termux-packages/packages/`，python 组的包列表在 `python` 之后追加 `python-pylsp`。
- 这样 `prefix-python.tar.gz` 里就自带 `usr/bin/pylsp`、`usr/bin/debugpy` 和它们的依赖，装好 python 工具链即可用 LSP/DAP，不需要联网、不需要设备上有编译器。

> 状态：配方已提交（`ci(python): python-pylsp ...`），等待 CI 跑通后把新的 python 归档重新打进 APK 复验。
### 补充：pylsp 的诊断依赖 `pyflakes`

`python-lsp-server 1.15.0` 不再把 `pyflakes` 作为硬依赖，只在装了 `pyflakes` 时才会对「未使用导入 / 未定义名字」发诊断。本仓库的配方已经改成：

```sh
python3 PIP_ARGS install python-lsp-server pyflakes pycodestyle debugpy
```

判断有没有装上：在设备上 `python3 -c "import pyflakes; print(pyflakes.__version__)"`；没有就会看到 `ModuleNotFoundError`，此时编辑器不会出现波浪线但补全/跳转仍然正常（容易误判成「LSP 没工作」）。