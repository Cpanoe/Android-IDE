pluginManagement {
    repositories {
        // 腾讯云镜像放在最前面：本机直连 repo.maven.apache.org 会在下载大 jar 时挂住。
        // 不在国内的开发者可以删掉这一行，直接用 google() + mavenCentral()。
        maven("https://mirrors.cloud.tencent.com/nexus/repository/maven-public/")
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        maven("https://mirrors.cloud.tencent.com/nexus/repository/maven-public/")
        mavenCentral()
    }
}

rootProject.name = "Android-IDE"

include(":app")
include(":core:data")
include(":core:process")
include(":core:ui")
include(":core:archive")
include(":feature:project")
include(":feature:code")
include(":feature:run")
include(":feature:toolchain")
include(":feature:settings")
include(":services:lsp")
include(":services:protocol")
include(":services:dap")
include(":feature:debug")
