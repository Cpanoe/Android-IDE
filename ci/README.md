# CI：按自定义前缀编译 Android 工具链

APK 里要带 clang / CPython / JDK / LLDB，这些二进制里**写死了安装前缀**。
Termux 官方包的路径是 `/data/data/com.termux/files/usr`，我们的应用是
`/data/data/com.cpanoe.androidide/files/usr`（更长），没法原地改字符串，
所以必须用 [termux-packages](https://github.com/termux/termux-packages) 的构建系统
按我们的包名重新编一遍。

## 怎么触发

改 `ci/build-packages.txt`（一行一个包名）然后 push 到 `main` 即可，
`.github/workflows/toolchain.yml` 会自动跑。也可以在 Actions 页面手动
`workflow_dispatch`，用 `packages` 输入临时指定。

## 产出

GitHub Release `toolchain` 下：

- `prefix-<slug>.tar.gz`：解压出来是 `usr/...`，就是 APK 里要带的那棵树
- `manifest-<slug>.json`：包列表、termux-packages 提交号、sha256、大小

## 为什么只改一行

`termux-packages/scripts/properties.sh` 里所有路径都由
`TERMUX_APP__PACKAGE_NAME` 派生：

```
TERMUX_APP__DATA_DIR=/data/data/$TERMUX_APP__PACKAGE_NAME
TERMUX__ROOTFS=$TERMUX_APP__DATA_DIR/files
TERMUX__PREFIX=$TERMUX__ROOTFS/usr
```

官方文档明确列了这些变量“允许 fork 时修改”。工作流里会断言
派生出来的前缀确实等于 `/data/data/com.cpanoe.androidide/files/usr`，
不等于就直接失败，避免编出一堆路径不对的包。

## 注意

- **不要**加 `-i` / `-I` 参数：那会从 Termux 仓库下载 `com.termux` 前缀的依赖包。
  不加时依赖会一起从源码编译，慢但路径正确。
- 一次编译的依赖树很大（openjdk-21 会连带编几十个包），单次要几十分钟到几小时，
  所以先用 `zlib` 验证流水线，再逐个上大包。
