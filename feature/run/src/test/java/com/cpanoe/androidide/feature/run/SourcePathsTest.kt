package com.cpanoe.androidide.feature.run

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File

class SourcePathsTest {

    private val projectDir = File("/data/user/0/com.cpanoe.androidide/files/projects/abc123")

    @Test
    fun `absolute path inside project becomes relative`() {
        val result = SourcePaths.toProjectRelative(
            projectDir,
            "/data/user/0/com.cpanoe.androidide/files/projects/abc123/src/main.c",
        )
        assertEquals("src/main.c", result)
    }

    @Test
    fun `absolute project path itself is ignored`() {
        assertNull(
            SourcePaths.toProjectRelative(
                projectDir,
                "/data/user/0/com.cpanoe.androidide/files/projects/abc123",
            ),
        )
    }

    @Test
    fun `absolute path outside project is ignored`() {
        assertNull(SourcePaths.toProjectRelative(projectDir, "/system/lib64/libc.so"))
    }

    @Test
    fun `relative path is passed through`() {
        assertEquals("Main.java", SourcePaths.toProjectRelative(projectDir, "Main.java"))
        assertEquals("src/main.cpp", SourcePaths.toProjectRelative(projectDir, "src/main.cpp"))
    }

    @Test
    fun `blank path is ignored`() {
        assertNull(SourcePaths.toProjectRelative(projectDir, "  "))
    }
}
