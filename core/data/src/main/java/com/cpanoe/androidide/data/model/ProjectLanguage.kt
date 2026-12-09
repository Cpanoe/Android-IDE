package com.cpanoe.androidide.data.model

/**
 * IDE 支持的语言。id 用于持久化和后续选择工具链，sourceFileName 是新建项目时的入口文件。
 */
enum class ProjectLanguage(
    val id: String,
    val displayName: String,
    val sourceFileName: String,
) {
    JAVA("java", "Java", "Main.java"),
    C("c", "C", "main.c"),
    CPP("cpp", "C++", "main.cpp"),
    PYTHON("python", "Python", "main.py"),
    ;

    /** 列表里用的短标签（模仿 IDEA 的文件类型角标）。 */
    val tag: String
        get() = when (this) {
            JAVA -> "J"
            C -> "C"
            CPP -> "C++"
            PYTHON -> "Py"
        }

    companion object {
        fun fromId(id: String): ProjectLanguage =
            entries.firstOrNull { it.id == id } ?: JAVA
    }
}
