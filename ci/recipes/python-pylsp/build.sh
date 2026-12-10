TERMUX_PKG_HOMEPAGE=https://github.com/python-lsp/python-lsp-server
TERMUX_PKG_DESCRIPTION="Python LSP server and debugger for Android IDE (bundled, offline)"
TERMUX_PKG_LICENSE="MIT"
TERMUX_PKG_MAINTAINER="Android IDE"
TERMUX_PKG_VERSION=1.0
TERMUX_PKG_SKIP_SRC_EXTRACT=true
TERMUX_PKG_DEPENDS="python"
TERMUX_PKG_BUILD_IN_SRC=true

# 为什么不用 target 里的 python3：它是 aarch64 二进制，在 x86_64 构建机上跑不了
# （实测报 `cannot execute binary file: Exec format error`）。termux 的标准做法是用
# termux_setup_python_pip 搭 crossenv：宿主 python + cross-pip 把包装进 $TERMUX_PREFIX。
termux_step_configure() {
	termux_setup_python_pip
}

termux_step_make_install() {
	# python-lsp-server 自带补全/跳转/引用，诊断依赖 pyflakes（1.15.0 起不再硬依赖）。
	# debugpy 是调试适配器（DAP 服务端）。ujson 会被 python-lsp-jsonrpc 拉进来并现场交叉编译。
	cross-pip install \
		--no-cache-dir \
		--no-warn-script-location \
		python-lsp-server \
		pyflakes \
		pycodestyle \
		debugpy

	# cross-pip 装出来的入口脚本 shebang 可能指向宿主 python，统一改写成我们的前缀。
	local f
	for f in "$TERMUX_PREFIX/bin/pylsp" "$TERMUX_PREFIX/bin/debugpy" "$TERMUX_PREFIX/bin/debugpy-adapter"; do
		if [ -f "$f" ]; then
			sed -i "1s|^#!.*|#!$TERMUX_PREFIX/bin/python${TERMUX_PYTHON_VERSION}|" "$f"
		fi
	done

	# 自检：装完必须能找到模块，否则构建直接失败（避免"看起来成功但用不了"）。
	"$TERMUX_PREFIX/bin/python${TERMUX_PYTHON_VERSION}" -c "import pylsp, pyflakes, debugpy; print('pylsp ok')"
}
