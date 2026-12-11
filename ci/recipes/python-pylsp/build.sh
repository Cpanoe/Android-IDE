TERMUX_PKG_HOMEPAGE=https://github.com/python-lsp/python-lsp-server
TERMUX_PKG_DESCRIPTION="Python LSP server and debugger for Android IDE (bundled, offline)"
TERMUX_PKG_LICENSE="MIT"
TERMUX_PKG_MAINTAINER="Android IDE"
TERMUX_PKG_VERSION=1.0
TERMUX_PKG_SKIP_SRC_EXTRACT=true
TERMUX_PKG_DEPENDS="python, python-pip"
TERMUX_PKG_BUILD_IN_SRC=true

# 让 build-package.sh 帮我们搭 crossenv（宿主 python + cross-pip），
# 因为它要在 x86_64 构建机上给 aarch64 装包；直接跑目标 python3.14 会
# 报 `cannot execute binary file: Exec format error`。
TERMUX_PKG_SETUP_PYTHON=true

termux_step_make_install() {
	# python-lsp-server 自带补全/跳转/引用，诊断依赖 pyflakes（1.15.0 起不再硬依赖）。
	# debugpy 是调试适配器（DAP 服务端）；ujson 由 python-lsp-jsonrpc 拉入并被交叉编译。
	cross-pip install \
		--prefix "$TERMUX_PREFIX" \
		--no-cache-dir \
		--no-warn-script-location \
		python-lsp-server \
		pyflakes \
		pycodestyle \
		debugpy

	# 打印实际落点，方便排查（CI 日志里能直接看到）。
	echo "--- site-packages 内容（前 20 条） ---"
	ls -1 "$TERMUX_PREFIX/lib/python${TERMUX_PYTHON_VERSION}/site-packages" 2>/dev/null | head -20
	echo "--- 入口脚本 ---"
	ls -l "$TERMUX_PREFIX/bin" | grep -E 'pylsp|debugpy|pip' || true

	# cross-pip 生成的入口脚本 shebang 可能指向宿主 python，统一改写成我们的前缀。
	local f
	for f in "$TERMUX_PREFIX/bin/pylsp" "$TERMUX_PREFIX/bin/debugpy" "$TERMUX_PREFIX/bin/debugpy-adapter"; do
		if [ -f "$f" ]; then
			sed -i "1s|^#!.*|#!$TERMUX_PREFIX/bin/python${TERMUX_PYTHON_VERSION}|" "$f"
		fi
	done

	# 自检：不执行目标 python（构架不同跑不了），只检查文件是否落地。
	local site_packages="$TERMUX_PREFIX/lib/python${TERMUX_PYTHON_VERSION}/site-packages"
	local missing=""
	for module in pylsp pyflakes pycodestyle debugpy; do
		if ! ls -d "$site_packages/$module" "$site_packages/$module.py" "$site_packages/$module"-*.dist-info >/dev/null 2>&1; then
			missing="$missing $module"
		fi
	done
	if [ -n "$missing" ]; then
		termux_error_exit "python-pylsp 安装不完整，缺少:$missing（site-packages=$site_packages）"
	fi
	if [ ! -x "$TERMUX_PREFIX/bin/pylsp" ]; then
		termux_error_exit "python-pylsp 安装不完整：缺少 $TERMUX_PREFIX/bin/pylsp"
	fi
	echo "python-pylsp 安装完成：pylsp / pyflakes / pycodestyle / debugpy / ujson"
}
