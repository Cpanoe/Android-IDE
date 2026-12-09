package com.cpanoe.androidide.data.model

/**
 * 项目文件树里的一个节点。path 是相对项目根的路径，统一用 '/' 分隔。
 */
data class ProjectEntry(
    val path: String,
    val name: String,
    val isDirectory: Boolean,
    val sizeBytes: Long,
)
