@file:Suppress("UnstableApiUsage")

plugins {
    alias(libs.plugins.agp.app)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.lsplugin.apksign)
    id("kotlin-parcelize")
}

val androidCompileSdkVersion: Int by rootProject.extra
val androidCompileSdkVersionMinor: Int by rootProject.extra
val androidBuildToolsVersion: String by rootProject.extra
val androidMinSdkVersion: Int by rootProject.extra
val androidTargetSdkVersion: Int by rootProject.extra
val androidSourceCompatibility: JavaVersion by rootProject.extra
val androidTargetCompatibility: JavaVersion by rootProject.extra
val managerVersionCode: Int by rootProject.extra
val managerVersionName: String by rootProject.extra

apksign {
    storeFileProperty = "KEYSTORE_FILE"
    storePasswordProperty = "KEYSTORE_PASSWORD"
    keyAliasProperty = "KEY_ALIAS"
    keyPasswordProperty = "KEY_PASSWORD"
}

android {
    namespace = "com.example.kernelsustyleuikit"
    val isPrBuild = project.findProperty("IS_PR_BUILD")?.toString()?.toBoolean() ?: false

    buildTypes {
        debug {
            // 关闭 debuggable: AGP 会对 debug 构建强制 true 并覆盖 manifest 值,
            // 导致 ART 跳过 AOT 预编译、界面严重卡顿; 此处才是生效开关.
            // 代价: 失去 run-as 等调试便利 (logcat 不受影响).
            isDebuggable = false
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            vcsInfo.include = false
            if (isPrBuild) applicationIdSuffix = ".dev"
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    buildFeatures {
        buildConfig = true
        compose = true
    }

    packaging {
        dex {
            useLegacyPackaging = true
        }
        jniLibs {
            useLegacyPackaging = true
            excludes += "lib/*/libandroidx.graphics.path.so"
        }
    }

    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }

    androidResources {
        generateLocaleConfig = true
    }
    compileSdk {
        version =
            release(androidCompileSdkVersion) {
                minorApiLevel = androidCompileSdkVersionMinor
            }
    }
    buildToolsVersion = androidBuildToolsVersion

    defaultConfig {
        applicationId = "com.tyrvc.mma"
        minSdk = androidMinSdkVersion
        targetSdk = androidTargetSdkVersion
        versionCode = 100296
        versionName = "a0.1.1"

        // 目标设备 (8+ Gen 1 及以上) 全为 arm64, 只打包 arm64-v8a, 避免多 ABI 膨胀
        ndk {
            abiFilters += "arm64-v8a"
        }

        buildConfigField("boolean", "IS_PR_BUILD", isPrBuild.toString())
    }

    lint {
        abortOnError = true
        checkReleaseBuilds = false
    }

    compileOptions {
        sourceCompatibility = androidSourceCompatibility
        targetCompatibility = androidTargetCompatibility
    }

    testOptions {
        unitTests {
            // Robolectric 需要资源/清单 (ConvertViewModelTest 等编排测试)
            isIncludeAndroidResources = true
        }
    }

    // 实验模型 (rvc_whole/core/sin + probe.onnx + shaoyu-xiaoqiu.pth, ≈283MB) 仅内部实验用 —
    // 目标条款: 发布版不自带任何模型。打包需显式 -PwithExperimentalModels (探针/实验构建用);
    // 默认构建不含任何 .onnx/.pth, 缺失时探针 modelPath() 会大声报错 (不会静默降级)。
    // round414: 挂到 debug 源集而非 main — release 即使带旗标构建也【结构性】不携带实验资产
    // (用户指示: .pth 与 rvc_whole.onnx 一样只进 debug 内部, release 不带)。
    if (project.hasProperty("withExperimentalModels")) {
        // srcDir()/srcDirs() 已弃用 → 官方提示的 directories 可变集合 (清零每轮构建的告警)
        sourceSets.getByName("debug").assets.directories.add("src/experimentalAssets")
    }
}

androidComponents {
    onVariants(selector().withBuildType("release")) {
        it.packaging.resources.excludes.addAll(listOf("META-INF/**", "kotlin/**", "**.bin"))
    }
}

base {
    archivesName.set(
        "TyRVC_${managerVersionName}_${managerVersionCode}"
    )
}

// PC端引擎E2E (RvcEngineE2eTest): 单测用 JVM 版 ORT (桌面原生库) 直接跑引擎,
// 排除 android aar 与 QNN 插件避免同一包名类冲突; 不影响主代码编译/打包。
configurations.named("testImplementation") {
    exclude(group = "com.microsoft.onnxruntime", module = "onnxruntime-android")
    exclude(group = "com.qualcomm.qti", module = "onnxruntime-android-qnn")
}

dependencies {
    implementation(libs.androidx.activity.compose)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.tooling.preview)

    debugImplementation(libs.androidx.compose.ui.test.manifest)
    debugImplementation(libs.androidx.compose.ui.tooling)

    testImplementation("junit:junit:4.13.2")
    testImplementation("com.microsoft.onnxruntime:onnxruntime:1.32.0") // PC端引擎E2E (JVM原生)
    testImplementation("org.robolectric:robolectric:4.14.1")           // ConvertViewModel 编排测试
    testImplementation("androidx.test:core-ktx:1.6.1")
    testImplementation("androidx.compose.ui:ui-test-junit4")           // 双UI界面组合冒烟
    testImplementation("androidx.compose.ui:ui-test-manifest")

    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.viewmodel.navigation3)

    implementation(libs.androidx.navigation3.runtime)
    implementation(libs.androidx.navigationevent.compose)

    implementation(libs.kotlinx.coroutines.core)

    implementation(libs.commonmark)
    implementation(libs.commonmark.ext.gfm.tables)
    implementation(libs.commonmark.ext.gfm.strikethrough)
    implementation(libs.commonmark.ext.autolink)
    implementation(libs.commonmark.ext.task.list.items)

    implementation(libs.androidx.webkit)

    implementation(libs.hiddenapibypass)

    implementation(libs.miuix.ui)
    implementation(libs.miuix.icons)
    implementation(libs.miuix.navigation3.ui)
    implementation(libs.miuix.preference)
    implementation(libs.miuix.blur)
    implementation(libs.miuix.glass) // round399: GlassTopAppBar 顶部栏渐变模糊
    implementation(libs.miuix.material) // round325: rc05起blur.sensor/blur.RuntimeShader迁入material

    implementation(platform(libs.okhttp.bom))
    implementation(libs.okhttp)

    implementation(libs.material.color.utilities) // round327: 自建DynamicColor层直依赖mcu (甩material-kolor)

    implementation("com.qualcomm.qti:qnn-runtime:2.53.0")   // 核心 API (round529 升 2.51→2.53: +V85 skel = 骁龙8 Elite Gen6 支持)
    // qnn-tflite-delegate 已停更 (最新仅 2.27.0, 2024-10), 与 runtime 2.51.0 存在 .so 版本冲突风险, 暂时移除;
    // 如需 TFLite/QNN delegate 路线, 改用 onnxruntime-android-qnn:2.7.0 (官方持续维护)
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.32.0")  // ORT 核心 (CPU EP + Java API)
    implementation("com.qualcomm.qti:onnxruntime-android-qnn:2.9.0")        // QNN EP 插件 (HTP/GPU 后端, round529 与 runtime 2.53 对齐)
}

kotlin {
    compilerOptions {
        freeCompilerArgs.addAll(
            "-opt-in=androidx.compose.material3.ExperimentalMaterial3Api",
            "-opt-in=androidx.compose.material3.ExperimentalMaterial3ExpressiveApi",
        )
    }
}
