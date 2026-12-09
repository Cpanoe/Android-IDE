package com.cpanoe.androidide.process

import java.io.File

/**
 * 杀进程树。
 *
 * Android 的 [java.lang.Process] 只有 API 26 那批方法（waitFor / destroyForcibly / isAlive），
 * 没有 Java 9 的 pid() / descendants()，所以这里先反射取 pid，再自己读
 * /proc/<pid>/task/<pid>/children 遍历子孙，最后用 android.os.Process.killProcess 逆序杀。
 */
internal object ProcessKiller {

    /** 先杀子孙（例如 clang 调用 ld、python 产生子进程），再杀自己。 */
    fun killTree(process: Process) {
        val rootPid = pidOf(process)
        if (rootPid != null) {
            val pids = runCatching { collectProcessTree(rootPid) }.getOrDefault(emptyList())
            pids.asReversed().forEach { pid ->
                runCatching { android.os.Process.killProcess(pid) }
            }
        }
        runCatching { process.destroyForcibly() }
    }

    /** 取子进程 pid：先反射 Process.pid()，失败再从 toString()（Process[pid=123, ...]）里抠。 */
    fun pidOf(process: Process): Int? {
        runCatching {
            val method = Process::class.java.getMethod("pid")
            return (method.invoke(process) as Long).toInt()
        }
        return Regex("pid=(\\d+)").find(process.toString())?.groupValues?.getOrNull(1)?.toIntOrNull()
    }

    /** 深度优先收集 rootPid 及其所有子孙 pid，读不到 /proc 时返回已收集到的部分。 */
    private fun collectProcessTree(rootPid: Int): List<Int> {
        val visited = LinkedHashSet<Int>()
        val stack = ArrayDeque<Int>()
        stack.addLast(rootPid)
        while (stack.isNotEmpty()) {
            val pid = stack.removeLast()
            if (!visited.add(pid)) continue
            val childrenFile = File("/proc/$pid/task/$pid/children")
            if (!childrenFile.exists()) continue
            val text = runCatching { childrenFile.readText() }.getOrNull().orEmpty()
            text.split(' ', '\n')
                .filter { it.isNotBlank() }
                .forEach { child -> child.trim().toIntOrNull()?.let(stack::addLast) }
        }
        return visited.toList()
    }

    fun isAlive(process: Process): Boolean = runCatching { process.isAlive }.getOrDefault(false)
}
