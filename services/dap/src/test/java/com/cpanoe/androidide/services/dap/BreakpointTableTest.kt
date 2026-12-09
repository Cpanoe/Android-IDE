package com.cpanoe.androidide.services.dap

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 断点表是调试功能里唯一纯逻辑的部分，其余都要真实 debugpy 才能验证。
 *
 * 约定（和 DAP 不同）：表里的行号是**从 0 开始**（编辑器坐标），
 * 发 setBreakpoints 时才 +1 转成 DAP 的 1 基行号。这个转换在 DapClient 里，
 * 这里只保证表本身的语义：切换、按文件取、清空。
 */
class BreakpointTableTest {

    private val fileA = "/data/user/0/com.cpanoe.androidide/files/projects/1/main.py"
    private val fileB = "/data/user/0/com.cpanoe.androidide/files/projects/1/util/helper.py"

    @Test
    fun `空表里任何文件都没有断点`() {
        val table = BreakpointTable(emptyMap())
        assertTrue(table.linesOf(fileA).isEmpty())
        assertFalse(0 in table.linesOf(fileA))
    }

    @Test
    fun `toggle 一次加上、再一次去掉`() {
        val once = BreakpointTable(emptyMap()).toggle(fileA, 3)
        assertEquals(setOf(3), once.linesOf(fileA))

        val twice = once.toggle(fileA, 3)
        assertEquals(emptySet<Int>(), twice.linesOf(fileA))
        // 去掉最后一个断点后，这个文件的 key 应该整条消失，避免表里堆空集合
        assertFalse(twice.lines.containsKey(fileA))
    }

    @Test
    fun `同一个文件可以有多个断点且与顺序无关`() {
        val table = BreakpointTable(emptyMap())
            .toggle(fileA, 10)
            .toggle(fileA, 2)
            .toggle(fileA, 7)
        assertEquals(setOf(2, 7, 10), table.linesOf(fileA))
    }

    @Test
    fun `不同文件的断点互不影响`() {
        val table = BreakpointTable(emptyMap()).toggle(fileA, 1).toggle(fileB, 1)
        assertEquals(setOf(1), table.linesOf(fileA))
        assertEquals(setOf(1), table.linesOf(fileB))
        assertEquals(1, table.toggle(fileA, 1).linesOf(fileB).size)
    }

    @Test
    fun `clear 清空全部文件`() {
        val table = BreakpointTable(emptyMap()).toggle(fileA, 1).toggle(fileB, 2).clear()
        assertTrue(table.lines.isEmpty())
        assertTrue(table.linesOf(fileA).isEmpty())
    }

    @Test
    fun `第一个断点的行号可以是 0`() {
        // 行号 0 在 Kotlin 里容易被当成"没有"，这条用例盯着这个边界
        val table = BreakpointTable(emptyMap()).toggle(fileA, 0)
        assertTrue(0 in table.linesOf(fileA))
        assertEquals(setOf(0), table.linesOf(fileA))
    }
@Test
    fun `condition is stored for an existing breakpoint`() {
        val table = BreakpointTable(emptyMap()).toggle("/a.py", 3).setCondition("/a.py", 3, "len(name) == 3")
        assertEquals("len(name) == 3", table.conditionOf("/a.py", 3))
    }

    @Test
    fun `blank condition clears it`() {
        val table = BreakpointTable(emptyMap())
            .toggle("/a.py", 3)
            .setCondition("/a.py", 3, "x > 1")
            .setCondition("/a.py", 3, "  ")
        assertNull(table.conditionOf("/a.py", 3))
    }

    @Test
    fun `condition is dropped when breakpoint is removed`() {
        val table = BreakpointTable(emptyMap())
            .toggle("/a.py", 3)
            .setCondition("/a.py", 3, "x > 1")
            .toggle("/a.py", 3)
        assertNull(table.conditionOf("/a.py", 3))
        assertTrue(table.conditions.isEmpty())
    }
}