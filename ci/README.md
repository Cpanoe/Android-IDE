# CI 相关文件

- `build-packages.txt`：人读的包列表说明（真正生效的列表在 `.github/workflows/toolchain.yml` 的 matrix 里）。
- `sources/`：某些上游源站会对 GitHub Actions 出口 IP 返回 454/403，导致下载失败。把这类源码包放在这里，
  并在工作流里把对应 recipe 的 `TERMUX_PKG_SRCURL` 改写成 `file:///home/builder/termux-packages/ci/sources/<文件名>`。
  sha256 校验仍然按配方里的值，等价于官方源。
  - `libedit-20260512-3.1.tar.gz`：`https://thrysoee.dk/editline/` 对 CI 返回 454（2026-12-09 实测，本机是 200）。

## 三组构建

| 组 | 包 | 产出 |
| --- | --- | --- |
| python | libandroid-support zlib openssl libbz2 libexpat libffi liblzma libsqlite libcrypt gdbm libandroid-posix-semaphore ncurses readline zstd python | `prefix-python.tar.gz` |
| java | libsndfile pulseaudio openjdk-21 | `prefix-java.tar.gz` |
| llvm | libllvm（clang / clangd / lld / lldb 都在里面） | `prefix-llvm.tar.gz` |

## 注意

`-i` 参数会被忽略，日志原文：

```
Ignoring -i option to download dependencies since repo package name (com.termux) does not equal app package name (com.cpanoe.androidide)
```

所以所有依赖都会从源码编，包列表必须把依赖链列全。
