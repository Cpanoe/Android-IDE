package com.cpanoe.androidide.data.model

/**
 * 一个 IDE 项目（用户写的程序，不是 Android 工程）。
 *
 * 磁盘布局：filesDir/projects/<id>/ 下面是项目根目录；
 * filesDir/projects/index.json 保存项目清单。
 *
 * [entryFile] 为空表示用语言默认入口（Main.java / main.c / main.cpp / main.py）；
 * [runArgs] 是运行时追加的命令行参数（按空格切分，暂不支持引号转义）。
 */
data class Project(
    val id: String,
    val name: String,
    val language: ProjectLanguage,
    val createdAt: Long,
    val entryFile: String? = null,
    val runArgs: String = "",
)
