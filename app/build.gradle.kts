import java.util.Properties

plugins {
    id("com.android.application")
}

val signingProps = Properties().apply {
    val f = rootProject.file("keystore.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}

android {
    namespace = "com.appreplacer.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.appreplacer.app"
        minSdk = 26
        targetSdk = 34
        versionCode = 170
        versionName = "3.0.0"
    }

    signingConfigs {
        create("release") {
            storeFile = rootProject.file("keys/release.jks")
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
            resValue("string", "app_name", "替换应用 Preview")
        }
    }

    sourceSets {
        // 仅预览通道需要的 MCP 调试源码与其单测，不进 release 变体。
        getByName("preview") {
            kotlin.srcDir("src/preview/kotlin")
            jniLibs.srcDir("src/preview/jniLibs")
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
