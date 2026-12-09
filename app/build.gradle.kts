plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.cpanoe.androidide"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.cpanoe.androidide"
        minSdk = 26
        // 28 而不是 35/36：Android 10+ 的 exec 限制是按 targetSdk 生效的。
        // 详见 docs/02-架构设计.md 决策 D1。
        targetSdk = 28
        versionCode = 1
        versionName = "0.1.0"

        // 产品要求只支持 arm64-v8a：过滤掉依赖库（如 androidx.graphics.path）自带的其它 ABI
        ndk {
            abiFilters += listOf("arm64-v8a")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
    }

    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

/**
 * 可选：把工具链归档打进 APK 的 assets/toolchain/，做到「单 APK、装完就能离线编译」。
 *
 * 用法：
 * ```
 * .\gradlew.bat :app:assembleDebug -PbundledToolchain=D:\path\to\archives
 * ```
 * 目录里放 `prefix-python.tar.gz` / `prefix-java.tar.gz` / `prefix-llvm.tar.gz` 即可；
 * 不加这个参数时 APK 里不带工具链（约 15 MB），首次使用从 Release 下载或离线导入。
 *
 * 为什么复制时要把 `.tar.gz` 改名成 `.targz`：AAPT2 会把 assets 里以 `.tar.gz` 结尾的文件
 * **自动解压成裸 tar**（构建产物里实测：python 36.5 MB → 124 MB），体积翻三倍。
 * 改成 `.targz` 后 AAPT2 不认这个后缀，会按普通资源压缩，体积几乎不变。
 */
val bundledToolchainDir: String? = providers.gradleProperty("bundledToolchain").orNull
if (!bundledToolchainDir.isNullOrBlank()) {
    // 注意：这里必须用 rootProject.file(...)，否则相对路径会按 app/ 解析（找不到目录又不报错）
    val bundledToolchainSource = rootProject.file(bundledToolchainDir)
    val copyBundledToolchain = tasks.register<Copy>("copyBundledToolchain") {
        from(bundledToolchainSource)
        include("prefix-*.tar.gz", "manifest-*.json")
        into(layout.projectDirectory.dir("src/main/assets/toolchain"))
        rename { name -> name.replace(".tar.gz", ".targz") }
    }
    tasks.named("preBuild") { dependsOn(copyBundledToolchain) }
}

dependencies {
    implementation(project(":core:data"))
    implementation(project(":core:process"))
    implementation(project(":core:ui"))
    implementation(project(":feature:project"))
    implementation(project(":feature:run"))
    implementation(project(":feature:debug"))
    implementation(project(":feature:toolchain"))
    implementation(project(":feature:settings"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.kotlinx.coroutines.android)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.core)
    debugImplementation(libs.androidx.compose.ui.tooling)
}
