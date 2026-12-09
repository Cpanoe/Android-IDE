package com.cpanoe.androidide.data.model

/**
 * 一个 IDE 项目（用户写的程序，不是 Android 工程）。
 *
 * 磁盘布局：filesDir/projects/<id>/ 下面是项目根目录；
 * filesDir/projects/index.json 保存项目清单。
 */
data class Project(
    val id: String,
    val name: String,
    val language: ProjectLanguage,
    val createdAt: Long,
)
