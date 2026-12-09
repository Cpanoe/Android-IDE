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
