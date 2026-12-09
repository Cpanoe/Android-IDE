package com.cpanoe.androidide.feature.code

import android.content.Context
import android.util.Log
import io.github.rosemoe.sora.langs.textmate.registry.FileProviderRegistry
import io.github.rosemoe.sora.langs.textmate.registry.GrammarRegistry
import io.github.rosemoe.sora.langs.textmate.registry.ThemeRegistry
import io.github.rosemoe.sora.langs.textmate.registry.model.ThemeModel
import io.github.rosemoe.sora.langs.textmate.registry.provider.AssetsFileResolver
import org.eclipse.tm4e.core.registry.IThemeSource
import java.nio.charset.StandardCharsets

/**
 * TextMate 全局初始化：语法注册表 + 主题只允许装载一次（Sora 内部是单例）。
 *
 * 语法文件和主题都打包在 app 模块的 assets 里：
 * - assets/textmate/languages.json           语法清单（四条语言定义）
 * - assets/textmate/themes/ayu-dark.json     暗色主题
 */
object TextMateSetup {
    private const val TAG = "TextMateSetup"
    private const val LANGUAGES_JSON = "textmate/languages.json"
    private const val THEME_PATH = "textmate/themes/ayu-dark.json"

    private var themeLoaded = false
    private var grammarsLoaded = false

    @Synchronized
    fun ensureLoaded(context: Context) {
        val assets = context.assets
        if (!grammarsLoaded) {
            try {
                FileProviderRegistry.getInstance().addFileProvider(AssetsFileResolver(assets))
                val grammars = GrammarRegistry.getInstance().loadGrammars(LANGUAGES_JSON)
                grammarsLoaded = true
                Log.i(TAG, "TextMate 语法加载完成，共 ${grammars.size} 条")
            } catch (e: Exception) {
                Log.e(TAG, "TextMate 语法加载失败：$LANGUAGES_JSON", e)
            }
        }
        if (!themeLoaded) {
            try {
                val source = IThemeSource.fromInputStream(
                    assets.open(THEME_PATH),
                    THEME_PATH,
                    StandardCharsets.UTF_8,
                )
                val model = ThemeModel(source).apply {
                    setDark(true)
                    load()
                }
                ThemeRegistry.getInstance().loadTheme(model)
                ThemeRegistry.getInstance().setTheme(model)
                themeLoaded = true
                Log.i(TAG, "TextMate 主题加载完成：$THEME_PATH")
            } catch (e: Exception) {
                Log.e(TAG, "TextMate 主题加载失败：$THEME_PATH", e)
            }
        }
    }
}
