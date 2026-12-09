TERMUX_PKG_HOMEPAGE=https://github.com/python-lsp/python-lsp-server
TERMUX_PKG_DESCRIPTION="Python language server and debug adapter bundled for Android IDE"
TERMUX_PKG_LICENSE="MIT"
TERMUX_PKG_MAINTAINER="@cpanoe"
TERMUX_PKG_VERSION=1.0
TERMUX_PKG_SKIP_SRC_EXTRACT=true
TERMUX_PKG_DEPENDS="python"
TERMUX_PKG_PLATFORM_INDEPENDENT=false

termux_step_make_install() {
	# pip 不随 termux 的 python 预装，但 ensurepip 里带了 pip 的 wheel；
	# 用一个驱动脚本把它插进 sys.path 再调用 pip。
	local driver="$TERMUX_PKG_TMPDIR/pipmain.py"
	cat > "$driver" <<'PYEOF'
import glob, sys
prefix = sys.argv[1]
wheels = glob.glob(prefix + "/lib/python3.14/ensurepip/_bundled/pip-*.whl")
if not wheels:
    raise SystemExit("ensurepip has no pip wheel")
sys.path.insert(0, wheels[0])
from pip._internal.cli.main import main
sys.exit(main(sys.argv[2:]))
PYEOF

	# ujson / debugpy 都带 C 扩展，用 termux 构建环境里的 clang 编译。
	export CFLAGS="-O2 -fPIC -I$TERMUX_PREFIX/include"
	export CXXFLAGS="$CFLAGS"
	export LDFLAGS="-L/system/lib64/arm64 -L$TERMUX_PREFIX/lib"
	export LDSHARED="$CC -shared -L/system/lib64/arm64 -L$TERMUX_PREFIX/lib"
	export TMPDIR="$TERMUX_PREFIX/tmp"
	mkdir -p "$TMPDIR"

	"$TERMUX_PREFIX/bin/python3" "$driver" "$TERMUX_PREFIX" install \
		--no-input --no-cache-dir --no-warn-script-location \
		python-lsp-server pyflakes pycodestyle debugpy
}