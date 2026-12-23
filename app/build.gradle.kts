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

android {
    namespace = "cn.zhangheng.shuqi"
    compileSdk = 36
    buildToolsVersion = "36.1.0"

    defaultConfig {
        applicationId = "cn.zhangheng.shuqi"
        minSdk = 29
        targetSdk = 36
        versionCode = 29
        versionName = "1.1.18"
        manifestPlaceholders["amapKey"] = amapKey
        buildConfigField("String", "AMAP_KEY", "\"$amapKey\"")
        // 只打 64 位：现在在用的手机都是 arm64，光这一条就能把高德那几份 so 砍掉 3 份
        // （x86_64 那 14MB 是给模拟器留的，也一起去掉）
        ndk {
            abiFilters += "arm64-v8a"
        }
    }

    buildTypes {
        release {
            // 分享用的包也从 debug 签名，但代码该压还是要压：
            // dex 从 32MB 压到几 MB，冷启动也会快一点
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName("debug")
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
    implementation("com.amap.api:3dmap:9.8.3")
    implementation("com.amap.api:search:9.7.1")
    // 局域网扫码同步：CameraX 取预览 + ZXing 解二维码
    implementation("androidx.camera:camera-core:1.3.4")
    implementation("androidx.camera:camera-camera2:1.3.4")
    implementation("androidx.camera:camera-lifecycle:1.3.4")
    implementation("androidx.camera:camera-view:1.3.4")
    implementation("com.google.zxing:core:3.5.3")
    debugImplementation("androidx.compose.ui:ui-tooling")
}
