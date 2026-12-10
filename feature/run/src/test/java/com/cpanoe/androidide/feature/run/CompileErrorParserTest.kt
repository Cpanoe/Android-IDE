package com.cpanoe.androidide.feature.run

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 编译器报错行的解析（决定控制台里哪些行可以点击跳转）。
 */
class CompileErrorParserTest {

    @Test
    fun `parses clang error with column`() {
        val location = CompileErrorParser.parse(
            "/data/user/0/com.cpanoe.androidide/files/projects/x/main.c:2:15: error: expected ';' at end of declaration",
        )
        assertEquals("/data/user/0/com.cpanoe.androidide/files/projects/x/main.c", location?.path)
        assertEquals(2, location?.line)
        assertEquals(15, location?.column)
    }

    @Test
    fun `parses javac error without column`() {
        val location = CompileErrorParser.parse("Main.java:5: error: ';' expected")
        assertEquals("Main.java", location?.path)
        assertEquals(5, location?.line)
        assertEquals(1, location?.column)
    }

    @Test
    fun `parses python traceback`() {
        val location = CompileErrorParser.parse("  File \"/data/user/0/x/main.py\", line 3, in <module>")
        assertEquals("/data/user/0/x/main.py", location?.path)
        assertEquals(3, location?.line)
    }

    @Test
    fun `parses cpp file`() {
        val location = CompileErrorParser.parse("src/main.cpp:10:5: warning: unused variable 'y'")
        assertEquals("src/main.cpp", location?.path)
        assertEquals(10, location?.line)
        assertEquals(5, location?.column)
    }

    @Test
    fun `ignores ordinary program output`() {
        assertNull(CompileErrorParser.parse("Hello from CDemo (C)"))
        assertNull(CompileErrorParser.parse("程序结束：退出码 0，用时 791 ms"))
    }

    @Test
    fun `ignores linenumber without file extension`() {
        assertNull(CompileErrorParser.parse("2 |     int x = 41"))
    }

    @Test
    fun `ignores file without line number`() {
        assertNull(CompileErrorParser.parse("main.c: error: something"))
    }
}
