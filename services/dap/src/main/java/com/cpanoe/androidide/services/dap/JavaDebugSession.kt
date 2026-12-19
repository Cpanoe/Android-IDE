package com.cpanoe.androidide.services.dap

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/**
 * 基于 JDWP 的 Java 调试后端。
 *
 * JVM 由 [JavaDebugLauncher] 以 `-agentlib:jdwp=transport=dt_socket,server=y,suspend=y`
 * 启动，这里通过 [JdwpConnection] / [JdwpClient] 直接说 JDWP 协议，把它翻译成
 * [DebugBackend] 需要的线程 / 栈帧 / 变量 / 单步操作，UI 不需要知道底下是 JDWP 还是 DAP。
 *
 * 已知限制：
 * - 断点条件表达式不支持（JDWP 本身没有条件断点，需要我们在每次停住后自行求值再自动继续），
 *   设置了条件时会在日志里提示一次，并退化为普通断点；
 * - 实例字段只读取「对象自身类型」声明的字段，不遍历父类。
 */
class JavaDebugSession(
    private val session: JavaDebugLauncher.Session,
    private val projectDir: File,
    /** 附加模式：JVM 不是我们启动的，断开时不要发 exitVm 把外部进程杀掉。 */
    private val attach: Boolean = false,
) : DebugBackend {

    private val connection = JdwpConnection(session.input, session.output, name = "jdwp")
    private val client = JdwpClient(connection)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutex = Mutex()

    override var onState: ((DapState) -> Unit)? = null
    override var onOutput: ((category: String, text: String) -> Unit)? = null
    override var onLog: ((String) -> Unit)? = null

    @Volatile
    private var started = false

    @Volatile
    private var closed = false
    private var warnedCondition = false

    private val threadLock = Any()
    private val uiByThread = mutableMapOf<Long, Int>()
    private val threadByUi = mutableMapOf<Int, Long>()
    private var nextThreadUi = 1

    private val frameLock = Any()
    private val frameByUi = mutableMapOf<Int, FrameRef>()
    private var nextFrameUi = 1

    private data class FrameRef(
        val threadId: Long,
        val frameId: Long,
        val typeId: Long,
        val methodId: Long,
        val index: Long,
    )

    private var wanted: Map<String, Set<Int>> = emptyMap()
    private val loadedClasses = mutableMapOf<Long, String>()
    private val installed = mutableSetOf<Long>()

    private val methodsCache = mutableMapOf<Long, List<JdwpMethod>>()
    private val fieldsCache = mutableMapOf<Long, List<JdwpField>>()
    private val lineTableCache = mutableMapOf<Pair<Long, Long>, List<JdwpLineEntry>>()
    private val variableTableCache = mutableMapOf<Pair<Long, Long>, List<JdwpLocalVar>>()
    private val typePathCache = mutableMapOf<Long, String?>()

    private var classPrepareRequest = 0
    private var stepRequest = 0
    private val events = Channel<ByteArray>(Channel.UNLIMITED)

    /** 握手 + 读取 ID 宽度 + 注册「类准备」事件；必须在 [resume] 之前调用。 */
    suspend fun start() = withContext(Dispatchers.IO) {
        connection.onEvent = { bytes -> events.trySend(bytes) }
        connection.onClosed = { reason ->
            if (!closed) onLog?.invoke("JDWP 连接关闭：${reason ?: "正常"}")
        }
        connection.onLog = { line -> onLog?.invoke(line) }
        scope.launch {
            for (bytes in events) handleEvent(bytes)
        }
        connection.handshake()
        connection.start()
        client.readIdSizes()
        started = true
        onState?.invoke(DapState.Running("已连接 JVM（${session.mainClass}）"))
    }

    /** JVM 用 suspend=y 启动，断点配置完成后调用这里放行到 main。 */
    suspend fun resume() {
        if (closed) return
        runCatching { client.resumeVm() }.onFailure {
            onLog?.invoke("恢复 JVM 失败：${it.message}")
        }
    }

    override suspend fun applyBreakpoints(
        breakpoints: Map<String, Set<Int>>,
        conditions: Map<String, Map<Int, String>>,
    ) = mutex.withLock {
        if (!warnedCondition && conditions.values.any { it.isNotEmpty() }) {
            warnedCondition = true
            onLog?.invoke("Java 断点暂不支持条件表达式，已按普通断点处理")
        }
        wanted = breakpoints.mapKeys { normalize(it.key) }
        installed.clear()
        if (!started || closed) return@withLock
        runCatching { client.clearAllBreakpoints() }
            .onFailure { onLog?.invoke("清除旧断点失败：${it.message}") }
        if (classPrepareRequest != 0) {
            runCatching { client.clearEventRequest(Jdwp.EK_CLASS_PREPARE, classPrepareRequest) }
            classPrepareRequest = 0
        }
        // 只监听设置了断点的类：类加载时挂起整个 VM，把断点装好再恢复，
        // 否则类刚加载就会执行到断点行而错过（ClassPrepare 用 SUSPEND_ALL）。
        val patterns = wanted.keys.mapNotNull { path ->
            signatureForSource(path)?.let { signatureToClassName(it) }
        }.distinct()
        if (patterns.isNotEmpty()) {
            runCatching {
                classPrepareRequest = client.setEventRequest(
                    Jdwp.EK_CLASS_PREPARE,
                    Jdwp.SUSPEND_ALL,
                    patterns.map { EventModifier.ClassMatch(it) },
                )
            }.onFailure { onLog?.invoke("注册类加载事件失败：${it.message}") }
        }
        for ((path, _) in wanted) {
            val signature = signatureForSource(path) ?: continue
            val classes = runCatching { client.classesBySignature(signature) }
                .getOrDefault(emptyList())
            for ((typeId, _) in classes) {
                loadedClasses[typeId] = path
                runCatching { installForType(typeId, path) }
                    .onFailure { onLog?.invoke("安装断点失败：${it.message}") }
            }
        }
    }

    private fun signatureToClassName(signature: String): String {
        val inner = signature.removePrefix("L").removeSuffix(";")
        return inner.replace('/', '.').replace('$', '.')
    }

    override suspend fun threads(): List<DapThread> = withContext(Dispatchers.IO) {
        val ids = runCatching { client.allThreads() }.getOrElse {
            onLog?.invoke("读取线程列表失败：${it.message}")
            return@withContext emptyList()
        }
        ids.map { tid ->
            DapThread(
                id = uiThreadId(tid),
                name = runCatching { client.threadName(tid) }.getOrDefault("Thread $tid"),
            )
        }
    }

    override suspend fun stackTrace(threadId: Int): List<DapStackFrame> = withContext(Dispatchers.IO) {
        val jdwpThread = threadByUi[threadId] ?: return@withContext emptyList()
        val frames = runCatching { client.frames(jdwpThread) }.getOrElse {
            onLog?.invoke("获取调用栈失败：${it.message}")
            return@withContext emptyList()
        }
        frames.map { frame ->
            val loc = frame.location
            val methodName = runCatching {
                methodsOf(loc.classId).firstOrNull { it.methodId == loc.methodId }?.name
            }.getOrNull()
            val table = runCatching { lineTable(loc.classId, loc.methodId) }
                .getOrDefault(emptyList())
            val line = table.lastOrNull { it.index <= loc.index }?.line ?: 1
            val path = runCatching { pathForType(loc.classId) }.getOrNull()
            DapStackFrame(
                id = registerFrame(jdwpThread, frame, loc),
                name = methodName ?: "unknown",
                sourcePath = path,
                line = line,
                column = 1,
            )
        }
    }

    private fun registerFrame(threadId: Long, frame: JdwpFrame, loc: JdwpLocation): Int =
        synchronized(frameLock) {
            val ui = nextFrameUi++
            frameByUi[ui] = FrameRef(
                threadId = threadId,
                frameId = frame.frameId,
                typeId = loc.classId,
                methodId = loc.methodId,
                index = loc.index,
            )
            ui
        }

    override suspend fun locals(frameId: Int): List<DapVariable> = withContext(Dispatchers.IO) {
        val ref = frameByUi[frameId] ?: return@withContext emptyList()
        val result = mutableListOf<DapVariable>()

        runCatching {
            val self = client.thisObject(ref.threadId, ref.frameId)
            if (self is JdwpValue.ObjectRef) {
                val (_, typeId) = client.objectReferenceType(self.id)
                appendObjectFields(result, "this.", self.id, typeId)
            }
        }.onFailure { onLog?.invoke("读取 this 失败：${it.message}") }

        runCatching {
            val table = variableTable(ref.typeId, ref.methodId)
            val visible = table.filter {
                it.name != "this" &&
                    ref.index >= it.codeIndex &&
                    ref.index < it.codeIndex + it.length
            }
            if (visible.isNotEmpty()) {
                val values = client.frameValues(
                    ref.threadId,
                    ref.frameId,
                    visible.map { JdwpSlot(it.slot, it.signature.first().code) },
                )
                visible.forEachIndexed { index, local ->
                    val value = values.getOrNull(index) ?: return@forEachIndexed
                    result += DapVariable(
                        name = local.name,
                        value = formatValue(value),
                        type = prettyType(local.signature),
                        variablesReference = 0,
                    )
                }
            }
        }.onFailure { onLog?.invoke("读取局部变量失败：${it.message}") }

        result
    }

    private suspend fun appendObjectFields(
        out: MutableList<DapVariable>,
        prefix: String,
        objectId: Long,
        typeId: Long,
    ) {
        val fields = fieldsOf(typeId).filter { !it.isStatic }
        if (fields.isEmpty()) return
        val values = client.objectFieldValues(objectId, fields.map { it.fieldId })
        for (field in fields) {
            val value = values[field.fieldId] ?: continue
            out += DapVariable(
                name = prefix + field.name,
                value = formatValue(value),
                type = prettyType(field.signature),
                variablesReference = 0,
            )
        }
    }

    override suspend fun evaluate(expression: String, frameId: Int?): String? =
        withContext(Dispatchers.IO) {
            val expr = expression.trim()
            if (expr.isEmpty()) return@withContext null
            val ref = frameId?.let { frameByUi[it] }
                ?: return@withContext "无法求值：没有选中的栈帧"
            runCatching { evaluateInFrame(expr, ref) }
                .getOrElse { "求值失败：${it.message}" }
        }

    private suspend fun evaluateInFrame(expr: String, ref: FrameRef): String {
        when {
            expr == "null" -> return "null"
            expr == "true" || expr == "false" -> return expr
            INT_REGEX.matches(expr) || DOUBLE_REGEX.matches(expr) -> return expr
            expr.length >= 2 && expr.startsWith("\"") && expr.endsWith("\"") ->
                return expr.substring(1, expr.length - 1)
        }
        val segments = expr.split('.').map { it.trim() }.filter { it.isNotEmpty() }
        if (segments.isEmpty()) return "无法求值：表达式为空"
        val first = segments.first()
        var current: JdwpValue = if (first == "this") {
            client.thisObject(ref.threadId, ref.frameId)
        } else {
            lookupLocal(ref, first) ?: return "无法求值：找不到变量 $first"
        }
        for (fieldName in segments.drop(1)) {
            if (current !is JdwpValue.ObjectRef) {
                return "无法求值：读取 $fieldName 之前的值不是对象"
            }
            val (_, typeId) = client.objectReferenceType(current.id)
            val field = fieldsOf(typeId).firstOrNull { it.name == fieldName }
                ?: return "无法求值：类型中不存在字段 $fieldName"
            val values = client.objectFieldValues(current.id, listOf(field.fieldId))
            current = values[field.fieldId]
                ?: return "无法求值：读取字段 $fieldName 失败"
        }
        return formatValue(current)
    }

    private suspend fun lookupLocal(ref: FrameRef, name: String): JdwpValue? {
        val table = variableTable(ref.typeId, ref.methodId)
        val local = table.firstOrNull {
            it.name == name &&
                ref.index >= it.codeIndex &&
                ref.index < it.codeIndex + it.length
        } ?: return null
        return client.frameValues(
            ref.threadId,
            ref.frameId,
            listOf(JdwpSlot(local.slot, local.signature.first().code)),
        ).firstOrNull()
    }

    override suspend fun continueExecution(threadId: Int?) {
        if (closed) return
        withContext(Dispatchers.IO) {
            clearStepRequest()
            // 先把状态切成「运行中」再恢复 VM，否则事件线程可能已先报告 Paused，这里又把它覆盖掉。
            onState?.invoke(DapState.Running("运行中"))
            runCatching { client.resumeVm() }
                .onFailure { onLog?.invoke("继续运行失败：${it.message}") }
        }
    }

    override suspend fun pause(threadId: Int?) {
        if (closed) return
        withContext(Dispatchers.IO) {
            runCatching { client.suspendVm() }
                .onFailure { onLog?.invoke("暂停失败：${it.message}") }
        }
        onState?.invoke(DapState.Paused("pause", threadId))
    }

    override suspend fun stepOver(threadId: Int?) = step(threadId, Jdwp.STEP_OVER)

    override suspend fun stepInto(threadId: Int?) = step(threadId, Jdwp.STEP_INTO)

    override suspend fun stepOut(threadId: Int?) = step(threadId, Jdwp.STEP_OUT)

    private suspend fun step(threadId: Int?, depth: Int) {
        if (closed) return
        val jdwpThread = threadId?.let { threadByUi[it] }
        if (jdwpThread == null) {
            onLog?.invoke("单步失败：没有选中的线程")
            return
        }
        withContext(Dispatchers.IO) {
            mutex.withLock {
                clearStepRequestLocked()
                try {
                    stepRequest = client.setStepRequest(
                        jdwpThread,
                        Jdwp.STEP_SIZE_LINE,
                        depth,
                        Jdwp.SUSPEND_ALL,
                    )
                    // 先置为运行中再恢复 VM，避免事件线程先报 Paused 后又被这里的 Running 覆盖。
                    onState?.invoke(DapState.Running("单步执行中"))
                    client.resumeVm()
                } catch (e: Exception) {
                    onLog?.invoke("单步失败：${e.message}")
                    return@withLock
                }
            }
        }
    }

    private suspend fun clearStepRequest() {
        if (stepRequest != 0) {
            runCatching { client.clearEventRequest(Jdwp.EK_SINGLE_STEP, stepRequest) }
            stepRequest = 0
        }
    }

    private suspend fun clearStepRequestLocked() {
        if (stepRequest != 0) {
            runCatching { client.clearEventRequest(Jdwp.EK_SINGLE_STEP, stepRequest) }
            stepRequest = 0
        }
    }

    override suspend fun disconnect(terminate: Boolean) {
        if (closed) return
        closed = true
        runCatching { if (started && !attach) client.exitVm(0) }
        runCatching { if (started) client.clearAllBreakpoints() }
        runCatching { connection.close() }
        if (terminate) runCatching { session.close() }
        scope.cancel()
        onState?.invoke(DapState.Terminated(null))
    }

    private suspend fun handleEvent(bytes: ByteArray) {
        val events = runCatching { client.decodeEvent(bytes) }.getOrElse {
            onLog?.invoke("JDWP 事件解析失败：${it.message}")
            return
        }
        for (event in events) {
            when (event.kind) {
                Jdwp.EK_CLASS_PREPARE -> {
                    mutex.withLock {
                        val typeId = event.refTypeId
                        val path = pathForType(typeId)
                        if (path != null) {
                            loadedClasses[typeId] = path
                            if (wanted.containsKey(path)) {
                                runCatching { installForType(typeId, path) }
                                    .onFailure { onLog?.invoke("安装断点失败：${it.message}") }
                            }
                        }
                    }
                    // ClassPrepare 用 SUSPEND_ALL 挂起，断点装好后需要恢复，否则程序会一直停着。
                    runCatching { client.resumeVm() }
                        .onFailure { onLog?.invoke("恢复 JVM 失败：${it.message}") }
                }

                Jdwp.EK_BREAKPOINT, Jdwp.EK_SINGLE_STEP -> {
                    val uiThread = uiThreadId(event.threadId)
                    val reason = if (event.kind == Jdwp.EK_BREAKPOINT) "breakpoint" else "step"
                    onState?.invoke(DapState.Paused(reason, uiThread))
                }

                Jdwp.EK_VM_DEATH -> {
                    if (!closed) onState?.invoke(DapState.Terminated(null))
                }
            }
        }
    }

    private suspend fun installForType(typeId: Long, path: String) {
        if (typeId in installed) return
        val lines = wanted[path] ?: return
        val methods = methodsOf(typeId)
        val locations = mutableListOf<JdwpLocation>()
        for (method in methods) {
            val table = lineTable(typeId, method.methodId)
            if (table.isEmpty()) continue
            for (line in lines) {
                val entry = table.firstOrNull { it.line == line } ?: continue
                locations += JdwpLocation(Jdwp.TYPE_TAG_CLASS, typeId, method.methodId, entry.index)
            }
        }
        if (locations.isEmpty()) return
        for (loc in locations) {
            client.setEventRequest(
                Jdwp.EK_BREAKPOINT,
                Jdwp.SUSPEND_ALL,
                listOf(EventModifier.LocationOnly(loc)),
            )
        }
        installed += typeId
        onLog?.invoke("${File(path).name}：已安装 ${locations.size} 个断点")
    }

    private fun uiThreadId(jdwpId: Long): Int = synchronized(threadLock) {
        uiByThread.getOrPut(jdwpId) {
            val ui = nextThreadUi++
            threadByUi[ui] = jdwpId
            ui
        }
    }

    private suspend fun methodsOf(typeId: Long): List<JdwpMethod> =
        methodsCache.getOrPut(typeId) { client.methods(typeId) }

    private suspend fun fieldsOf(typeId: Long): List<JdwpField> =
        fieldsCache.getOrPut(typeId) { client.fields(typeId) }

    private suspend fun lineTable(typeId: Long, methodId: Long): List<JdwpLineEntry> =
        lineTableCache.getOrPut(typeId to methodId) { client.lineTable(typeId, methodId) }

    private suspend fun variableTable(typeId: Long, methodId: Long): List<JdwpLocalVar> =
        variableTableCache.getOrPut(typeId to methodId) { client.variableTable(typeId, methodId) }

    private suspend fun pathForType(typeId: Long): String? {
        if (typePathCache.containsKey(typeId)) return typePathCache[typeId]
        val signature = runCatching { client.referenceTypeSignature(typeId) }.getOrNull().orEmpty()
        val inner = signature.removePrefix("L").removeSuffix(";")
        val slash = inner.lastIndexOf('/')
        val pkg = if (slash >= 0) inner.substring(0, slash) else ""
        val simple = if (slash >= 0) inner.substring(slash + 1) else inner
        val outer = simple.substringBefore('$')
        val sourceFile = runCatching { client.sourceFile(typeId) }.getOrNull() ?: "$outer.java"
        val relative = if (pkg.isEmpty()) sourceFile else "$pkg/$sourceFile"
        val direct = File(projectDir, relative)
        val found = if (direct.isFile) direct else findSourceFile(relative)
        val path = found?.absolutePath
        typePathCache[typeId] = path
        return path
    }

    private fun findSourceFile(relative: String): File? {
        val suffix = relative.replace('\\', '/')
        return projectDir.walkTopDown().firstOrNull {
            it.isFile && it.relativeTo(projectDir).invariantSeparatorsPath.endsWith(suffix)
        }
    }

    private fun signatureForSource(path: String): String? {
        val file = File(path)
        if (!file.isFile) return null
        val text = runCatching { file.readText() }.getOrNull() ?: return null
        val pkg = PACKAGE_REGEX.find(text)?.groupValues?.get(1)?.trim().orEmpty()
        val simple = file.nameWithoutExtension
        val internal = if (pkg.isEmpty()) simple else pkg.replace('.', '/') + "/" + simple
        return "L$internal;"
    }

    private fun normalize(path: String): String = File(path).absoluteFile.normalize().path

    private suspend fun formatValue(value: JdwpValue): String = when (value) {
        is JdwpValue.Primitive -> value.value
        is JdwpValue.ObjectRef -> when (value.tag) {
            Jdwp.TAG_STRING -> runCatching { "\"${client.stringValue(value.id)}\"" }
                .getOrDefault("String@${value.id}")

            else -> runCatching {
                val (_, typeId) = client.objectReferenceType(value.id)
                val sig = runCatching { client.referenceTypeSignature(typeId) }
                    .getOrDefault("Ljava/lang/Object;")
                "${prettyType(sig)}@${value.id}"
            }.getOrDefault("object@${value.id}")
        }

        JdwpValue.Null -> "null"
    }

    private fun prettyType(signature: String): String {
        if (signature.isEmpty()) return "?"
        var s = signature
        val dims = s.takeWhile { it == '[' }.length
        if (dims > 0) s = s.drop(dims)
        val base = when (s) {
            "Z" -> "boolean"
            "B" -> "byte"
            "C" -> "char"
            "S" -> "short"
            "I" -> "int"
            "J" -> "long"
            "F" -> "float"
            "D" -> "double"
            "V" -> "void"
            else -> if (s.startsWith("L") && s.endsWith(";")) {
                s.substring(1, s.length - 1).substringAfterLast('/').replace('$', '.')
            } else {
                s
            }
        }
        return base + "[]".repeat(dims)
    }

    private companion object {
        val PACKAGE_REGEX = Regex("(?m)^\\s*package\\s+([A-Za-z_][\\w.]*)\\s*;")
        val INT_REGEX = Regex("-?\\d+")
        val DOUBLE_REGEX = Regex("-?\\d+\\.\\d+")
    }
}
