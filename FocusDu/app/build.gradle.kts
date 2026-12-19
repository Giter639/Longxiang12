import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("com.google.devtools.ksp") // Room 编译期代码生成
}

android {
    namespace = "com.focusdu.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.focusdu.app"
        minSdk = 26
        targetSdk = 35
        // 版本号规则见 docs/协作规范.md：1.0.D<天数>，每天发版 +1
        versionCode = 13
        versionName = "1.0.D13"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    // X06 签名打包：keystore.properties 不入库（见 .gitignore），
    // 只有 R1 的发版机上有；其他机器没有该文件时 release 退回未签名，不影响日常构建。
    val keystorePropsFile = rootProject.file("keystore/keystore.properties")
    if (keystorePropsFile.exists()) {
        val keystoreProps = Properties().apply {
            keystorePropsFile.inputStream().use { load(it) }
        }
        signingConfigs {
            create("release") {
                storeFile = rootProject.file(keystoreProps["storeFile"] as String)
                storePassword = keystoreProps["storePassword"] as String
                keyAlias = keystoreProps["keyAlias"] as String
                keyPassword = keystoreProps["keyPassword"] as String
            }
        }
        buildTypes {
            release {
                isMinifyEnabled = false
                proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
                signingConfig = signingConfigs.getByName("release")
            }
        }
    } else {
        buildTypes {
            release {
                isMinifyEnabled = false
                proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    buildFeatures {
        viewBinding = true
    }
}

dependencies {
    // UI 基础（单 Activity + Fragment 导航）
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.constraintlayout:constraintlayout:2.2.0")
    implementation("androidx.activity:activity-ktx:1.9.3")
    implementation("androidx.fragment:fragment-ktx:1.8.5")

    // 生命周期 + 协程（统一状态容器的地基）
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.8.7")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")

    // Navigation：X02 规定的单 Activity + Fragment 导航
    implementation("androidx.navigation:navigation-fragment-ktx:2.8.5")
    implementation("androidx.navigation:navigation-ui-ktx:2.8.5")

    // Room：T7-03 本地数据存储与离线
    implementation("androidx.room:room-runtime:2.6.1")
    implementation("androidx.room:room-ktx:2.6.1")
    ksp("androidx.room:room-compiler:2.6.1")

    // CameraX：R3（X11 取流适配）的依赖提前铺好，R3 只写实现
    implementation("androidx.camera:camera-core:1.4.1")
    implementation("androidx.camera:camera-camera2:1.4.1")
    implementation("androidx.camera:camera-lifecycle:1.4.1")

    // R4 真引擎（X00 选型定稿：MediaPipe Tasks Vision，模型资产 assets/face_landmarker.task）
    implementation("com.google.mediapipe:tasks-vision:0.10.14")
    // X63 主用户身份过滤：MobileFaceNet + OSNet 端侧 TFLite 推理
    implementation("com.google.ai.edge.litert:litert:1.4.2")
    implementation("androidx.camera:camera-view:1.4.1")

    // 单元测试（验收标准的自动化锚点）
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.8.1")
    testImplementation("org.json:json:20240303")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test.espresso:espresso-core:3.6.1")
}
// X83：离线模型量化评测（测试源集，不参与生产判定；复用 debug 单测 classpath）
tasks.register<JavaExec>("modelEvaluation") {
    group = "verification"
    description = "离线模型量化评测（读取 docs/评测/datasets 与 docs/评测/models/manifest.json）"
    dependsOn("compileDebugUnitTestKotlin")
    classpath = files(
        layout.buildDirectory.dir("tmp/kotlin-classes/debugUnitTest"),
        layout.buildDirectory.dir("intermediates/javac/debugUnitTest/classes"),
    ) + configurations.getByName("debugUnitTestRuntimeClasspath")
    mainClass.set("com.focusdu.app.evaluation.ModelEvaluationMainKt")
    workingDir = rootProject.projectDir
}
