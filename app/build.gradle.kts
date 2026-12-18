import java.util.Properties

plugins {
    id("com.android.application")
}

val signingProps = Properties().apply {
    val f = rootProject.file("keystore.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}

android {
    namespace = "com.elegantgeek.appreplacer"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.elegantgeek.appreplacer"
        minSdk = 26
        targetSdk = 34
        versionCode = 173
        versionName = "4.0.1"
    }

    val releaseStoreFile = rootProject.file("keys/release.jks")
    if (!releaseStoreFile.exists() || signingProps.getProperty("storePassword").isNullOrBlank() ||
        signingProps.getProperty("keyPassword").isNullOrBlank()
    ) {
        throw GradleException("缺少签名材料：请先放置 keys/release.jks，并在根目录 keystore.properties 填写 storePassword / keyPassword")
    }

    signingConfigs {
        create("release") {
            storeFile = releaseStoreFile
            storePassword = signingProps.getProperty("storePassword")
            keyAlias = "appreplacer"
            keyPassword = signingProps.getProperty("keyPassword")
        }
    }

    buildTypes {
        getByName("release") {
            signingConfig = signingConfigs.getByName("release")
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            buildConfigField("boolean", "PREVIEW", "false")
            resValue("string", "app_name", "替换应用")
        }
        create("preview") {
            // 预览通道：合并原 debug 的实验 / 调试能力（MCP 端点、可调试），
            // 与 release 共用同一正式签名证书；包名追加 .preview，可与正式版并存。
            signingConfig = signingConfigs.getByName("release")
            applicationIdSuffix = ".preview"
            versionNameSuffix = "-preview.1"
            isDebuggable = true
            isMinifyEnabled = false
            isShrinkResources = false
            buildConfigField("boolean", "PREVIEW", "true")
            resValue("string", "app_name", "替换应用 Preview")
        }
    }

    sourceSets {
        // 仅预览通道需要的源码（MCP、配置导出导入、内嵌反馈页）与其单测，
        // 从 main 中隔离，不进 release 编译。
        getByName("preview") {
            kotlin.srcDir("src/preview/kotlin")
            jniLibs.srcDir("src/preview/jniLibs")
        }
        getByName("release") {
            // release 不包含 src/preview/kotlin；main 里通过 BuildConfig.PREVIEW=false 门控。
        }
        getByName("testPreview") {
            kotlin.srcDir("src/previewTest/kotlin")
        }
    }

    // AGP 9：单元测试组件只为 testBuildType 指定的构建类型创建。
    // 单测挂在预览通道（main + preview 源码集，含 MCP 调试类），release 不跑 JVM 单测。
    testBuildType = "preview"

    buildFeatures {
        aidl = true
        buildConfig = true
        resValues = true
    }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions {
        jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17
    }
}

dependencies {
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.14.1")
}
