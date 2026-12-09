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
 * 注意：带上 LLVM（420 MB）和 JDK 之后 APK 会有 600 MB+，超过一些分发渠道的限制，
 * 所以这是个显式开关，不是默认行为。
 */
val bundledToolchainDir: String? = providers.gradleProperty("bundledToolchain").orNull
if (!bundledToolchainDir.isNullOrBlank()) {
    val copyBundledToolchain = tasks.register<Copy>("copyBundledToolchain") {
        from(bundledToolchainDir)
        include("prefix-*.tar.gz", "manifest-*.json")
        into(layout.projectDirectory.dir("src/main/assets/toolchain"))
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
