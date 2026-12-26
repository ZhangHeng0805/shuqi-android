import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

// 高德 Key 不进仓库：本机写在 local.properties（已 gitignore），或 -PAMAP_KEY=xxx、环境变量 AMAP_KEY
val localProps = Properties().apply {
    val f = rootProject.file("local.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
val amapKey: String = (
    (localProps.getProperty("AMAP_KEY") ?: "")
        .ifBlank { (project.findProperty("AMAP_KEY") as? String) ?: "" }
        .ifBlank { System.getenv("AMAP_KEY") ?: "" }
        .trim()
    )

// 固定签名：keystore 和密码都不进仓库（见 .gitignore），本机写在 keystore.properties
// 有了它，自己手机和分享给别人的包签名一致，能互相覆盖升级，不用卸载丢数据
val signProps = Properties().apply {
    val f = rootProject.file("keystore.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
val signStore = signProps.getProperty("storeFile")?.let { rootProject.file(it) }
val signReady = signStore != null && signStore.exists()

android {
    namespace = "cn.zhangheng.shuqi"
    compileSdk = 36
    buildToolsVersion = "36.1.0"

    defaultConfig {
        applicationId = "cn.zhangheng.shuqi"
        minSdk = 29
        targetSdk = 36
        versionCode = 36
        versionName = "1.1.25"
        manifestPlaceholders["amapKey"] = amapKey
        buildConfigField("String", "AMAP_KEY", "\"$amapKey\"")
        // 只打 64 位：现在在用的手机都是 arm64，光这一条就能把高德那几份 so 砍掉 3 份
        // （x86_64 那 14MB 是给模拟器留的，也一起去掉）
        ndk {
            abiFilters += "arm64-v8a"
        }
    }

    signingConfigs {
        if (signReady) {
            create("release") {
                storeFile = signStore!!
                storePassword = signProps.getProperty("storePassword")
                keyAlias = signProps.getProperty("keyAlias")
                keyPassword = signProps.getProperty("keyPassword")
                enableV1Signing = true
                enableV2Signing = true
                enableV3Signing = true
            }
        }
    }

    buildTypes {
        debug {
            // debug 包也用同一把固定签名，否则换电脑重编出来的 debug 包签名不同，
            // 装到已有数据的手机上会要求先卸载
            if (signReady) signingConfig = signingConfigs.getByName("release")
        }
        release {
            // 分享用的包也从固定签名，但代码该压还是要压：
            // dex 从 32MB 压到几 MB，冷启动也会快一点
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // keystore 没配好时退回系统 debug 签名，至少还能编译
            signingConfig = if (signReady) signingConfigs.getByName("release") else signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        resources.excludes += setOf("/META-INF/{AL2.0,LGPL2.1}")
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2025.06.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.core:core-ktx:1.16.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.1")
    // 高德：3D 地图 + POI 搜索
    // 用官网 11.3.300 合包（地图+搜索+定位），jar 和 so 放在 libs / jniLibs：
    // 官方 maven 上的 3dmap 最高只到 10.0.600，so 还是 4KB 对齐，Android 16KB 页设备会告警甚至地图加载失败；
    // 11.3.300 的 libAMapSDK_MAP_v11_3_300.so 已是 16KB 对齐
    implementation(fileTree(mapOf("dir" to "libs", "include" to listOf("*.jar"))))
    // 局域网扫码同步：CameraX 取预览 + ZXing 解二维码
    // camera 1.3.x 带的 libimage_processing_util_jni.so 是 4KB 对齐，Android 16KB 页设备会告警，1.7.0 已对齐
    implementation("androidx.camera:camera-core:1.7.0")
    implementation("androidx.camera:camera-camera2:1.7.0")
    implementation("androidx.camera:camera-lifecycle:1.7.0")
    implementation("androidx.camera:camera-view:1.7.0")
    implementation("com.google.zxing:core:3.5.3")
    debugImplementation("androidx.compose.ui:ui-tooling")
}
