@Suppress("DSL_SCOPE_VIOLATION", "UnstableApiUsage")
plugins {
    id("com.android.library")
    id("kotlin-android")
}

android {
    namespace = "com.github.catvod.fastcommic"
    compileSdk = 34

    defaultConfig {
        minSdk = 21
        targetSdk = 34
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        multiDexEnabled = true
    }
    composeOptions {
//        coreLibraryDesugaringEnabled true
        kotlinCompilerExtensionVersion = "1.5.7"
    }

    buildTypes {
        debug {
            isMinifyEnabled = false
        }

        release {
            isMinifyEnabled = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            signingConfig = signingConfigs.getByName("debug")
        }
    }
    buildFeatures {
        compose = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }

    kotlinOptions {
        jvmTarget = "11"
        freeCompilerArgs = freeCompilerArgs + "-Xjvm-default=all"
    }

    sourceSets {
        getByName("main") {
            java.srcDirs("src/main/java")
            kotlin.srcDirs("src/main/kotlin")
            resources.srcDirs("src/main/resources")
        }
        getByName("test").setRoot("src/test/none")
        getByName("androidTest").setRoot("src/androidTest/none")
    }
}

// 版本变量
val gsonVersion = "2.13.2"
val media3Version = "1.4.1"
val okhttpVersion = "4.9.0"
val annotationVersion = "1.3.0"
val jsoupVersion = "1.15.4"

dependencies {
    implementation("org.jetbrains.kotlin:kotlin-stdlib-jdk8")
    api("androidx.media3:media3-common:$media3Version")
    implementation("org.jsoup:jsoup:$jsoupVersion")
    implementation("com.squareup.okhttp3:logging-interceptor:3.5.0")
    api("androidx.annotation:annotation:$annotationVersion")
    api("androidx.preference:preference:1.2.1")
    implementation("com.github.amitshekhariitbhu.Fast-Android-Networking:android-networking:1.0.4")
    api("com.google.code.gson:gson:$gsonVersion")
    api("com.googlecode.juniversalchardet:juniversalchardet:1.0.3")
    api("com.orhanobut:logger:2.2.0")
    api("com.squareup.okhttp3:okhttp:$okhttpVersion")
    api("com.squareup.okhttp3:okhttp-dnsoverhttps:$okhttpVersion")
    implementation("com.github.thegrizzlylabs:sardine-android:0.9")
    implementation("wang.harlon.quickjs:wrapper-android:3.2.3")
    // JS 规则引擎：纯 Java，运行时由主 App 提供（避免插件 dex 里重复打包）
    compileOnly("org.mozilla:rhino:1.7.14")
    compileOnly("cn.wanghaomiao:JsoupXpath:2.5.1")
    compileOnly("com.jayway.jsonpath:json-path:2.7.0")
    implementation("com.hierynomus:smbj:0.14.0")
    implementation("androidx.multidex:multidex:2.0.1")
    implementation ("com.tencent.tbs:tbssdk:44286")
    implementation ("com.blankj:utilcodex:1.31.1")
    implementation ("io.github.alexzhirkevich:qrose:1.0.1")
    implementation( "androidx.core:core-ktx:1.13.0-alpha02")
    implementation( "androidx.compose.runtime:runtime:1.7.0")
    implementation( "androidx.compose.foundation:foundation:1.7.0")
    implementation( "androidx.compose.ui:ui:1.7.0")
    implementation( "androidx.compose.material:material:1.7.0")
    implementation( "androidx.compose.ui:ui-tooling:1.7.0")
    implementation( "androidx.compose.material:material-icons-extended:1.7.0")
    implementation( "androidx.compose.animation:animation:1.7.0")
    implementation( "androidx.compose.ui:ui-test-manifest:1.7.0")
    implementation( "androidx.compose.ui:ui-test-junit4:1.7.0")
    implementation( "androidx.paging:paging-compose:3.3.0-alpha02")
    implementation("com.google.zxing:core:3.5.0")
}

// ===================== 终极修复：规避D8循环引用错误 =====================

/**
 * 步骤1：预编译生成class文件
 */

/**
 * 步骤2：将业务class打包成临时JAR（核心：规避D8直接编译class目录的错误）
 */
/**
 * 步骤2：暴力打包所有class（无任何过滤，确保不漏类）
 */

/**
 * 步骤3：用D8编译临时JAR为dex（核心修复：编译JAR而非class目录）
 */

/**
 * 步骤4：打包dex为最终精简JAR
 */

/**
 * 一键打包任务：预编译 → 临时JAR → 编译dex → 最终JAR
 */

/**
 * 清理任务：重置所有临时文件
 */