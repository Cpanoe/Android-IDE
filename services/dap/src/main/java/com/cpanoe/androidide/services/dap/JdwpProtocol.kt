package com.cpanoe.androidide.services.dap

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream

/**
 * JDWP（Java Debug Wire Protocol）常量与小工具。
 *
 * 数值全部来自 OpenJDK `jdk.jdi` 的 `com.sun.tools.jdi.JDWP`，不要随手改。
 */
internal object Jdwp {
    const val HANDSHAKE = "JDWP-Handshake"

    // 命令集
    const val CS_VM = 1
    const val CS_REFERENCE_TYPE = 2
    const val CS_CLASS_TYPE = 3
    const val CS_METHOD = 6
    const val CS_OBJECT_REFERENCE = 9
    const val CS_STRING_REFERENCE = 10
    const val CS_THREAD_REFERENCE = 11
    const val CS_EVENT_REQUEST = 15
    const val CS_STACK_FRAME = 16
    const val CS_EVENT = 64

    // VirtualMachine
    const val VM_VERSION = 1
    const val VM_CLASSES_BY_SIGNATURE = 2
    const val VM_ALL_CLASSES = 3
    const val VM_ALL_THREADS = 4
    const val VM_DISPOSE = 6
    const val VM_ID_SIZES = 7
    const val VM_SUSPEND = 8
    const val VM_RESUME = 9
    const val VM_EXIT = 10
    const val VM_CREATE_STRING = 11

    // ReferenceType
    const val RT_SIGNATURE = 1
    const val RT_CLASS_LOADER = 2
    const val RT_MODIFIERS = 3
    const val RT_FIELDS = 4
    const val RT_METHODS = 5
    const val RT_GET_VALUES = 6
    const val RT_SOURCE_FILE = 7
    const val RT_STATUS = 9

    // ClassType
    const val CT_SUPERCLASS = 1

    // Method
    const val M_LINE_TABLE = 1
    const val M_VARIABLE_TABLE = 2

    // ObjectReference
    const val OR_REFERENCE_TYPE = 1
    const val OR_GET_VALUES = 2
    const val OR_IS_COLLECTED = 9

    // StringReference
    const val SR_VALUE = 1

    // ThreadReference
    const val TR_NAME = 1
    const val TR_SUSPEND = 2
    const val TR_RESUME = 3
    const val TR_STATUS = 4
    const val TR_FRAMES = 6
    const val TR_FRAME_COUNT = 7

    // StackFrame
    const val SF_GET_VALUES = 1
    const val SF_THIS_OBJECT = 3

    // EventRequest
    const val ER_SET = 1
    const val ER_CLEAR = 2
    const val ER_CLEAR_ALL_BREAKPOINTS = 3

    // 事件类型
    const val EK_SINGLE_STEP = 1
    const val EK_BREAKPOINT = 2
    const val EK_THREAD_START = 6
    const val EK_THREAD_DEATH = 7
    const val EK_CLASS_PREPARE = 8
    const val EK_VM_START = 90
    const val EK_VM_DEATH = 99

    // 暂停策略
    const val SUSPEND_NONE = 0
    const val SUSPEND_ALL = 2

    // Location 里的类型标签：类
    const val TYPE_TAG_CLASS = 1

    // 请求修饰符
    const val MOD_COUNT = 1
    const val MOD_THREAD_ONLY = 3
    const val MOD_CLASS_ONLY = 4
    const val MOD_CLASS_MATCH = 5
    const val MOD_LOCATION_ONLY = 7
    const val MOD_STEP = 10

    // 单步
    const val STEP_SIZE_LINE = 1
    const val STEP_INTO = 0
    const val STEP_OVER = 1
    const val STEP_OUT = 2

    // 值标签
    const val TAG_ARRAY = 91
    const val TAG_BYTE = 66
    const val TAG_CHAR = 67
    const val TAG_DOUBLE = 68
    const val TAG_FLOAT = 70
    const val TAG_INT = 73
    const val TAG_LONG = 74
    const val TAG_OBJECT = 76
    const val TAG_SHORT = 83
    const val TAG_VOID = 86
    const val TAG_BOOLEAN = 90
    const val TAG_STRING = 115
    const val TAG_THREAD = 116
    const val TAG_THREAD_GROUP = 103
    const val TAG_CLASS_LOADER = 108
    const val TAG_CLASS_OBJECT = 99

    /** 读 JDWP 数据的游标；id 宽度来自 IDSizes，不能假设 8 字节。 */
    class Reader(bytes: ByteArray) {
        val input = DataInputStream(ByteArrayInputStream(bytes))
        fun readByte(): Int = input.readUnsignedByte()
        fun readBoolean(): Boolean = input.readUnsignedByte() != 0
        fun readInt(): Int = input.readInt()
        fun readLong(): Long = input.readLong()
        fun readString(): String {
            val length = input.readInt()
            val bytes = ByteArray(length)
            input.readFully(bytes)
            return String(bytes, Charsets.UTF_8)
        }
        fun readId(size: Int): Long = when (size) {
            4 -> input.readInt().toLong() and 0xFFFFFFFFL
            8 -> input.readLong()
            else -> error("意外的 JDWP id 宽度：$size")
        }

        fun readLocation(sizes: IdSizes): JdwpLocation = JdwpLocation(
            typeTag = readByte(),
            classId = readId(sizes.refTypeId),
            methodId = readId(sizes.methodId),
            index = readLong(),
        )

        fun readValue(sizes: IdSizes): JdwpValue {
            val tag = readByte()
            return when (tag) {
                TAG_BOOLEAN -> JdwpValue.Primitive(tag, (readByte() != 0).toString())
                TAG_BYTE -> JdwpValue.Primitive(tag, readByte().toByte().toString())
                TAG_CHAR -> JdwpValue.Primitive(tag, readInt().toChar().toString())
                TAG_SHORT -> JdwpValue.Primitive(tag, input.readShort().toString())
                TAG_INT -> JdwpValue.Primitive(tag, readInt().toString())
                TAG_LONG -> JdwpValue.Primitive(tag, readLong().toString())
                TAG_FLOAT -> JdwpValue.Primitive(tag, input.readFloat().toString())
                TAG_DOUBLE -> JdwpValue.Primitive(tag, input.readDouble().toString())
                TAG_VOID -> JdwpValue.Primitive(tag, "void")
                else -> {
                    val id = readId(sizes.objectId)
                    if (id == 0L) JdwpValue.Null else JdwpValue.ObjectRef(tag, id)
                }
            }
        }
    }

    class Writer {
        private val buffer = ByteArrayOutputStream()
        val output = DataOutputStream(buffer)
        fun writeByte(value: Int) = output.writeByte(value)
        fun writeBoolean(value: Boolean) = output.writeBoolean(value)
        fun writeInt(value: Int) = output.writeInt(value)
        fun writeLong(value: Long) = output.writeLong(value)
        fun writeString(value: String) {
            val bytes = value.toByteArray(Charsets.UTF_8)
            output.writeInt(bytes.size)
            output.write(bytes)
        }

        fun writeId(id: Long, size: Int) {
            when (size) {
                4 -> output.writeInt(id.toInt())
                8 -> output.writeLong(id)
                else -> error("意外的 JDWP id 宽度：$size")
            }
        }

        fun writeLocation(location: JdwpLocation, sizes: IdSizes) {
            writeByte(location.typeTag)
            writeId(location.classId, sizes.refTypeId)
            writeId(location.methodId, sizes.methodId)
            writeLong(location.index)
        }

        fun toByteArray(): ByteArray {
            output.flush()
            return buffer.toByteArray()
        }
    }
}

/** JDWP 命令返回了非 0 错误码。 */
internal class JdwpException(val errorCode: Int, message: String? = null) :
    Exception(message ?: "JDWP 错误码 $errorCode")

internal data class IdSizes(
    val fieldId: Int = 8,
    val methodId: Int = 8,
    val objectId: Int = 8,
    val refTypeId: Int = 8,
    val frameId: Int = 8,
)

internal data class JdwpLocation(
    val typeTag: Int,
    val classId: Long,
    val methodId: Long,
    val index: Long,
)

internal sealed interface JdwpValue {
    data class Primitive(val tag: Int, val value: String) : JdwpValue
    data class ObjectRef(val tag: Int, val id: Long) : JdwpValue
    data object Null : JdwpValue
}

internal data class JdwpField(
    val fieldId: Long,
    val name: String,
    val signature: String,
    val isStatic: Boolean = false,
)

internal data class JdwpMethod(val methodId: Long, val name: String, val signature: String)

internal data class JdwpLineEntry(val index: Long, val line: Int)

internal data class JdwpLocalVar(
    val name: String,
    val signature: String,
    val slot: Int,
    val codeIndex: Long = 0L,
    val length: Int = Int.MAX_VALUE,
)

/**
 * StackFrame.GetValues 请求里的一个槽位：
 * slot 是局部变量表里的槽位号，sigByte 是变量签名首字符（JDWP Tag，如 'I'、'L'、'['）。
 * 协议要求每个槽位都带上这个签名字节，只发 slot 号 JVM 会回 INVALID_TAG(500)。
 */
internal data class JdwpSlot(val slot: Int, val sigByte: Int)

internal data class JdwpFrame(val frameId: Long, val location: JdwpLocation)
