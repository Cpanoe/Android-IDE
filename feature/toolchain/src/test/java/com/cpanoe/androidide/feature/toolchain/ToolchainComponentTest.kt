package com.cpanoe.androidide.feature.toolchain

import com.cpanoe.androidide.data.ToolchainPaths
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * 只测与平台无关的纯逻辑：文件名映射、打包候选顺序、入口路径。
 *
 * 不测 [ToolchainComponent.isInstalled]：它依赖 [File.canExecute]，
 * 而 Windows 上对没有扩展名的文件返回值与其他平台不一致，测了只会得到假绿/假红。
 */
class ToolchainComponentTest {

    @get:Rule
    val temp = TemporaryFolder()

    private fun paths(): ToolchainPaths = ToolchainPaths(File(temp.root, "usr"))

    @Test
    fun `每个组件都有完整的三件套命名`() {
        for (component in ToolchainComponent.entries) {
            assertEquals("prefix-${component.id}.tar.gz", component.assetName)
            assertEquals("manifest-${component.id}.json", component.manifestName)
            assertTrue(component.displayName.isNotBlank())
        }
    }

    @Test
    fun `打包候选顺序是 targz 优先`() {
        for (component in ToolchainComponent.entries) {
            assertEquals(
                listOf("prefix-${component.id}.targz", "prefix-${component.id}.tar.gz", "prefix-${component.id}.tar"),
                component.bundledAssetNames,
            )
        }
    }

    @Test
    fun `入口路径落在预期位置`() {
        val paths = paths()
        val sep = File.separator

        assertEquals("${temp.root.absolutePath}${sep}usr${sep}bin${sep}python3", ToolchainComponent.PYTHON.entryPoint(paths))
        assertEquals("${temp.root.absolutePath}${sep}usr${sep}bin${sep}clang", ToolchainComponent.LLVM.entryPoint(paths))
        // java 的入口在 opt/openjdk/bin 下，和另外两个不在同一层
        assertEquals("${temp.root.absolutePath}${sep}usr${sep}opt${sep}openjdk${sep}bin${sep}javac", ToolchainComponent.JAVA.entryPoint(paths))
    }

    @Test
    fun `组件 id 唯一且稳定`() {
        assertEquals(listOf("python", "java", "llvm"), ToolchainComponent.entries.map { it.id })
    }
}
