package com.cpanoe.androidide.services.dap

/**
 * JDWP 的高层封装：把命令常数/字节读写收在一起，对外返回 Kotlin 数据结构。
 *
 * 只实现调试需要的命令（断点、单步、线程/栈帧/变量、字符串、类结构、求值支撑）。
 * 所有命令都走 [JdwpConnection.request]，在协程中调用。
 */
internal class JdwpClient(private val connection: JdwpConnection) {

    var sizes: IdSizes = IdSizes()
        private set

    suspend fun version(): String {
        val body = connection.request(Jdwp.CS_VM, Jdwp.VM_VERSION)
        val reader = Jdwp.Reader(body)
        val description = reader.readString()
        reader.readInt() // major
        reader.readInt() // minor
        val vmVersion = reader.readString()
        val vmName = reader.readString()
        return "$vmName $vmVersion（$description）"
    }

    suspend fun readIdSizes(): IdSizes {
        val body = connection.request(Jdwp.CS_VM, Jdwp.VM_ID_SIZES)
        val reader = Jdwp.Reader(body)
        sizes = IdSizes(
            fieldId = reader.readInt(),
            methodId = reader.readInt(),
            objectId = reader.readInt(),
            refTypeId = reader.readInt(),
            frameId = reader.readInt(),
        )
        return sizes
    }

    suspend fun allThreads(): List<Long> {
        val reader = Jdwp.Reader(connection.request(Jdwp.CS_VM, Jdwp.VM_ALL_THREADS))
        val count = reader.readInt()
        return List(count) { reader.readId(sizes.objectId) }
    }

    suspend fun suspendVm() {
        connection.request(Jdwp.CS_VM, Jdwp.VM_SUSPEND)
    }

    suspend fun resumeVm() {
        connection.request(Jdwp.CS_VM, Jdwp.VM_RESUME)
    }

    suspend fun exitVm(code: Int) {
        val writer = Jdwp.Writer().apply { writeInt(code) }
        connection.request(Jdwp.CS_VM, Jdwp.VM_EXIT, writer.toByteArray())
    }

    suspend fun dispose() {
        connection.request(Jdwp.CS_VM, Jdwp.VM_DISPOSE)
    }

    suspend fun threadName(threadId: Long): String {
        val writer = Jdwp.Writer().apply { writeId(threadId, sizes.objectId) }
        val reader = Jdwp.Reader(connection.request(Jdwp.CS_THREAD_REFERENCE, Jdwp.TR_NAME, writer.toByteArray()))
        return reader.readString()
    }

    suspend fun threadSuspended(threadId: Long): Boolean {
        val writer = Jdwp.Writer().apply { writeId(threadId, sizes.objectId) }
        val reader = Jdwp.Reader(connection.request(Jdwp.CS_THREAD_REFERENCE, Jdwp.TR_STATUS, writer.toByteArray()))
        reader.readInt() // thread status
        return reader.readInt() and 1 != 0
    }

    suspend fun frames(threadId: Long, start: Int = 0, length: Int = -1): List<JdwpFrame> {
        val writer = Jdwp.Writer().apply {
            writeId(threadId, sizes.objectId)
            writeInt(start)
            writeInt(length)
        }
        val reader = Jdwp.Reader(connection.request(Jdwp.CS_THREAD_REFERENCE, Jdwp.TR_FRAMES, writer.toByteArray()))
        val count = reader.readInt()
        return List(count) {
            JdwpFrame(
                frameId = reader.readId(sizes.frameId),
                location = reader.readLocation(sizes),
            )
        }
    }

    suspend fun frameCount(threadId: Long): Int {
        val writer = Jdwp.Writer().apply { writeId(threadId, sizes.objectId) }
        val reader = Jdwp.Reader(connection.request(Jdwp.CS_THREAD_REFERENCE, Jdwp.TR_FRAME_COUNT, writer.toByteArray()))
        return reader.readInt()
    }

    suspend fun referenceTypeSignature(refTypeId: Long): String {
        val writer = Jdwp.Writer().apply { writeId(refTypeId, sizes.refTypeId) }
        val reader = Jdwp.Reader(connection.request(Jdwp.CS_REFERENCE_TYPE, Jdwp.RT_SIGNATURE, writer.toByteArray()))
        return reader.readString()
    }

    suspend fun sourceFile(refTypeId: Long): String? {
        val writer = Jdwp.Writer().apply { writeId(refTypeId, sizes.refTypeId) }
        val reader = Jdwp.Reader(connection.request(Jdwp.CS_REFERENCE_TYPE, Jdwp.RT_SOURCE_FILE, writer.toByteArray()))
        return reader.readString().ifBlank { null }
    }

    suspend fun superclass(refTypeId: Long): Long? {
        val writer = Jdwp.Writer().apply { writeId(refTypeId, sizes.refTypeId) }
        val reader = Jdwp.Reader(connection.request(Jdwp.CS_CLASS_TYPE, Jdwp.CT_SUPERCLASS, writer.toByteArray()))
        val value = reader.readId(sizes.refTypeId)
        return value.takeIf { it != 0L }
    }

    suspend fun fields(refTypeId: Long): List<JdwpField> {
        val writer = Jdwp.Writer().apply { writeId(refTypeId, sizes.refTypeId) }
        val reader = Jdwp.Reader(connection.request(Jdwp.CS_REFERENCE_TYPE, Jdwp.RT_FIELDS, writer.toByteArray()))
        val count = reader.readInt()
        return List(count) {
            val fieldId = reader.readId(sizes.fieldId)
            val name = reader.readString()
            val signature = reader.readString()
            val modBits = reader.readInt()
            JdwpField(fieldId = fieldId, name = name, signature = signature, isStatic = modBits and 0x0008 != 0)
        }
    }

    suspend fun methods(refTypeId: Long): List<JdwpMethod> {
        val writer = Jdwp.Writer().apply { writeId(refTypeId, sizes.refTypeId) }
        val reader = Jdwp.Reader(connection.request(Jdwp.CS_REFERENCE_TYPE, Jdwp.RT_METHODS, writer.toByteArray()))
        val count = reader.readInt()
        return List(count) {
            JdwpMethod(
                methodId = reader.readId(sizes.methodId),
                name = reader.readString(),
                signature = reader.readString(),
            ).also { reader.readInt() } // modbits
        }
    }

    suspend fun lineTable(refTypeId: Long, methodId: Long): List<JdwpLineEntry> {
        val writer = Jdwp.Writer().apply {
            writeId(refTypeId, sizes.refTypeId)
            writeId(methodId, sizes.methodId)
        }
        val reader = Jdwp.Reader(connection.request(Jdwp.CS_METHOD, Jdwp.M_LINE_TABLE, writer.toByteArray()))
        reader.readLong() // start
        reader.readLong() // end
        val lines = reader.readInt()
        return List(lines) {
            JdwpLineEntry(index = reader.readLong(), line = reader.readInt())
        }
    }

    suspend fun variableTable(refTypeId: Long, methodId: Long): List<JdwpLocalVar> {
        val writer = Jdwp.Writer().apply {
            writeId(refTypeId, sizes.refTypeId)
            writeId(methodId, sizes.methodId)
        }
        val reader = Jdwp.Reader(connection.request(Jdwp.CS_METHOD, Jdwp.M_VARIABLE_TABLE, writer.toByteArray()))
        reader.readInt() // argCnt
        // 第二个 int 就是局部变量条目数（JDWP 规范里的 slots，不是「行数」）
        val count = reader.readInt()
        return List(count) {
            val codeIndex = reader.readLong()
            val name = reader.readString()
            val signature = reader.readString()
            val length = reader.readInt()
            val slot = reader.readInt()
            JdwpLocalVar(name, signature, slot, codeIndex, length)
        }
    }

    suspend fun fieldValues(refTypeId: Long, fieldIds: List<Long>): Map<Long, JdwpValue> {
        val writer = Jdwp.Writer().apply {
            writeId(refTypeId, sizes.refTypeId)
            writeInt(fieldIds.size)
            fieldIds.forEach { writeId(it, sizes.fieldId) }
        }
        val reader = Jdwp.Reader(connection.request(Jdwp.CS_REFERENCE_TYPE, Jdwp.RT_GET_VALUES, writer.toByteArray()))
        val count = reader.readInt()
        val result = LinkedHashMap<Long, JdwpValue>()
        repeat(count) { index ->
            result[fieldIds.getOrElse(index) { -1L }] = reader.readValue(sizes)
        }
        return result
    }

    suspend fun objectFieldValues(objectId: Long, fieldIds: List<Long>): Map<Long, JdwpValue> {
        val writer = Jdwp.Writer().apply {
            writeId(objectId, sizes.objectId)
            writeInt(fieldIds.size)
            fieldIds.forEach { writeId(it, sizes.fieldId) }
        }
        val reader = Jdwp.Reader(connection.request(Jdwp.CS_OBJECT_REFERENCE, Jdwp.OR_GET_VALUES, writer.toByteArray()))
        val count = reader.readInt()
        val result = LinkedHashMap<Long, JdwpValue>()
        repeat(count) { index ->
            result[fieldIds.getOrElse(index) { -1L }] = reader.readValue(sizes)
        }
        return result
    }

    suspend fun objectReferenceType(objectId: Long): Pair<Int, Long> {
        val writer = Jdwp.Writer().apply { writeId(objectId, sizes.objectId) }
        val reader = Jdwp.Reader(connection.request(Jdwp.CS_OBJECT_REFERENCE, Jdwp.OR_REFERENCE_TYPE, writer.toByteArray()))
        val tag = reader.readByte()
        val typeId = reader.readId(sizes.refTypeId)
        return tag to typeId
    }

    suspend fun stringValue(objectId: Long): String {
        val writer = Jdwp.Writer().apply { writeId(objectId, sizes.objectId) }
        val reader = Jdwp.Reader(connection.request(Jdwp.CS_STRING_REFERENCE, Jdwp.SR_VALUE, writer.toByteArray()))
        return reader.readString()
    }

    suspend fun frameValues(threadId: Long, frameId: Long, slots: List<JdwpSlot>): List<JdwpValue> {
        val writer = Jdwp.Writer().apply {
            writeId(threadId, sizes.objectId)
            writeId(frameId, sizes.frameId)
            writeInt(slots.size)
            slots.forEach {
                writeInt(it.slot)
                writeByte(it.sigByte)
            }
        }
        val reader = Jdwp.Reader(connection.request(Jdwp.CS_STACK_FRAME, Jdwp.SF_GET_VALUES, writer.toByteArray()))
        val count = reader.readInt()
        return List(count) { reader.readValue(sizes) }
    }

    suspend fun thisObject(threadId: Long, frameId: Long): JdwpValue {
        val writer = Jdwp.Writer().apply {
            writeId(threadId, sizes.objectId)
            writeId(frameId, sizes.frameId)
        }
        val reader = Jdwp.Reader(connection.request(Jdwp.CS_STACK_FRAME, Jdwp.SF_THIS_OBJECT, writer.toByteArray()))
        return reader.readValue(sizes)
    }

    suspend fun classesBySignature(signature: String): List<Pair<Long, Int>> {
        val writer = Jdwp.Writer().apply { writeString(signature) }
        val reader = Jdwp.Reader(connection.request(Jdwp.CS_VM, Jdwp.VM_CLASSES_BY_SIGNATURE, writer.toByteArray()))
        val count = reader.readInt()
        return List(count) {
            reader.readByte() // refTypeTag
            val id = reader.readId(sizes.refTypeId)
            val status = reader.readInt()
            id to status
        }
    }

    suspend fun setEventRequest(
        eventKind: Int,
        suspendPolicy: Int,
        modifiers: List<EventModifier>,
    ): Int {
        val writer = Jdwp.Writer().apply {
            writeByte(eventKind)
            writeByte(suspendPolicy)
            writeInt(modifiers.size)
            modifiers.forEach { modifier ->
                when (modifier) {
                    is EventModifier.Count -> {
                        writeByte(Jdwp.MOD_COUNT)
                        writeInt(modifier.count)
                    }
                    is EventModifier.ThreadOnly -> {
                        writeByte(Jdwp.MOD_THREAD_ONLY)
                        writeId(modifier.threadId, sizes.objectId)
                    }
                    is EventModifier.ClassOnly -> {
                        writeByte(Jdwp.MOD_CLASS_ONLY)
                        writeId(modifier.classId, sizes.refTypeId)
                    }
                    is EventModifier.ClassMatch -> {
                        writeByte(Jdwp.MOD_CLASS_MATCH)
                        writeString(modifier.pattern)
                    }
                    is EventModifier.LocationOnly -> {
                        writeByte(Jdwp.MOD_LOCATION_ONLY)
                        writeLocation(modifier.location, sizes)
                    }
                }
            }
        }
        val reader = Jdwp.Reader(connection.request(Jdwp.CS_EVENT_REQUEST, Jdwp.ER_SET, writer.toByteArray()))
        return reader.readInt()
    }

    /** 单步请求（SingleStep 的负载在修饰符之后还有 threadID/size/depth 三个字段）。 */
    suspend fun setStepRequest(
        threadId: Long,
        size: Int,
        depth: Int,
        suspendPolicy: Int = Jdwp.SUSPEND_ALL,
    ): Int {
        val writer = Jdwp.Writer().apply {
            writeByte(Jdwp.EK_SINGLE_STEP)
            writeByte(suspendPolicy)
            writeInt(1) // 一个修饰符 Step
            writeByte(Jdwp.MOD_STEP)
            writeId(threadId, sizes.objectId)
            writeInt(size)
            writeInt(depth)
        }
        val reader = Jdwp.Reader(connection.request(Jdwp.CS_EVENT_REQUEST, Jdwp.ER_SET, writer.toByteArray()))
        return reader.readInt()
    }

    suspend fun clearEventRequest(eventKind: Int, requestId: Int) {
        val writer = Jdwp.Writer().apply {
            writeByte(eventKind)
            writeInt(requestId)
        }
        connection.request(Jdwp.CS_EVENT_REQUEST, Jdwp.ER_CLEAR, writer.toByteArray())
    }

    suspend fun clearAllBreakpoints() {
        connection.request(Jdwp.CS_EVENT_REQUEST, Jdwp.ER_CLEAR_ALL_BREAKPOINTS)
    }

    /** 解析复合事件包（commandSet=64, command=100 的 payload）。 */
    fun decodeEvent(bytes: ByteArray): List<JdwpEvent> {
        val reader = Jdwp.Reader(bytes)
        reader.readByte() // suspendPolicy
        val count = reader.readInt()
        return buildList {
            repeat(count) {
                val kind = reader.readByte()
                when (kind) {
                    Jdwp.EK_BREAKPOINT, Jdwp.EK_SINGLE_STEP -> {
                        val requestId = reader.readInt()
                        val threadId = reader.readId(sizes.objectId)
                        val location = reader.readLocation(sizes)
                        add(JdwpEvent(kind, requestId, threadId, location))
                    }
                    Jdwp.EK_CLASS_PREPARE -> {
                        val requestId = reader.readInt()
                        val threadId = reader.readId(sizes.objectId)
                        reader.readByte() // refTypeTag
                        val refTypeId = reader.readId(sizes.refTypeId)
                        val signature = reader.readString()
                        reader.readInt() // status
                        add(JdwpEvent(kind, requestId, threadId, refTypeId = refTypeId, signature = signature))
                    }
                    Jdwp.EK_THREAD_START, Jdwp.EK_THREAD_DEATH -> {
                        val requestId = reader.readInt()
                        val threadId = reader.readId(sizes.objectId)
                        add(JdwpEvent(kind, requestId, threadId))
                    }
                    Jdwp.EK_VM_START -> {
                        val requestId = reader.readInt()
                        val threadId = reader.readId(sizes.objectId)
                        add(JdwpEvent(kind, requestId, threadId))
                    }
                    Jdwp.EK_VM_DEATH -> {
                        val requestId = reader.readInt()
                        add(JdwpEvent(kind, requestId))
                    }
                    else -> throw IllegalStateException("未支持的 JDWP 事件类型：$kind")
                }
            }
        }
    }
}

internal sealed interface EventModifier {
    data class Count(val count: Int) : EventModifier
    data class ThreadOnly(val threadId: Long) : EventModifier
    data class ClassOnly(val classId: Long) : EventModifier
    data class ClassMatch(val pattern: String) : EventModifier
    data class LocationOnly(val location: JdwpLocation) : EventModifier
}

internal data class JdwpEvent(
    val kind: Int,
    val requestId: Int,
    val threadId: Long = 0L,
    val location: JdwpLocation? = null,
    val refTypeId: Long = 0L,
    val signature: String? = null,
)
