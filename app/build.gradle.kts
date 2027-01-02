plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.hilt)
    alias(libs.plugins.ksp)
}

// 本机签名配置（local.properties，不入库；缺失时回退 debug 签名便于开发构建）
import java.util.Properties
import java.security.MessageDigest

val signingProps = Properties().apply {
    val f = rootProject.file("local.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}

// Normal Android builds always include the QNN provider. Runtime admission is
// determined by capabilities, not a product name. Lab flags remain diagnostic.
val htpDir=providers.gradleProperty("nlinkHtp14Dir").orNull?.let { file(it) }
val htpLab=htpDir!=null
// Non-ARM libraries are opt-in for emulator and internal test builds only.
val dualAbiLab = providers.gradleProperty("nlink11DualAbi").orNull == "true"
val includeTestAbis = dualAbiLab || providers.gradleProperty("nlinkArm64Only")
    .map { !it.toBooleanStrict() }.getOrElse(false)
val acceleratorDir=providers.gradleProperty("nlinkPreviewHtp190Dir").orNull?.let { file(it) } ?: file("libs")
val daily249=!htpLab && (providers.gradleProperty("nlinkDailyHtp249").orNull?.toBooleanStrict() ?: true)
// Prefer a verified offline mirror when provided. A fresh checkout resolves the same
// artifacts from Maven Central. Neither path relies on a post-install code download.
fun pinnedRuntime256(local: File, module: String, expected: String): File {
    val archive = if (local.isFile) local else configurations.detachedConfiguration(
        dependencies.create("$module@aar")
    ).apply { isTransitive = false }.singleFile
    val digest = MessageDigest.getInstance("SHA-256")
    archive.inputStream().buffered().use { input ->
        val bytes = ByteArray(65536)
        while (true) {
            val count = input.read(bytes)
            if (count < 0) break
            digest.update(bytes, 0, count)
        }
    }
    check(digest.digest().joinToString("") { "%02x".format(it) } == expected) {
        "Unexpected runtime artifact: $module"
    }
    return archive
}
val qnn256 = if (htpLab) htpDir!!.resolve("qnn-runtime-2.42.0.aar") else pinnedRuntime256(
    acceleratorDir.resolve("qnn-runtime-2.42.0.aar"), "com.qualcomm.qti:qnn-runtime:2.42.0",
    "ecb69bd6a7b1be4717ef10805199fb49ec6b60ca3f481d3068ed9605fba91d5b")
val ortQnn256 = if (htpLab) htpDir!!.resolve("onnxruntime-android-qnn-1.24.3.aar") else pinnedRuntime256(
    acceleratorDir.resolve("onnxruntime-android-qnn-1.24.3.aar"),
    "com.microsoft.onnxruntime:onnxruntime-android-qnn:1.24.3",
    "54008718839a66465534b06eb102de58b7278f8c0704c0b14c1b9b1ce3778598")
val qnnLegal256 = layout.buildDirectory.dir("generated/nlinkQnnNotices")
val collectQnnLegal256 = tasks.register<Sync>("collectQnnLegal256") {
    from(zipTree(qnn256)) {
        include("LICENSE.pdf", "NOTICE.txt")
        into("licenses/qnn-runtime-2.42.0")
    }
    into(qnnLegal256)
}
val cpuOrt255 by lazy {
    pinnedRuntime256(file("libs/onnxruntime-android-1.24.3.aar"),
        "com.microsoft.onnxruntime:onnxruntime-android:1.24.3",
        "67397e4a970e75617f765d2015ceaf911917e1d822276cfb5792744e8085cbce")
}
// Microsoft ships the QNN Android AAR for arm64 only. The same-version
// standard AAR has identical Java classes. Add just its other JNI binaries.
val cpuJni255=layout.buildDirectory.dir("generated/nlinkCpuJni255")
val prepareCpu255=tasks.register<Sync>("prepareCpuJni255") {
    from(zipTree(cpuOrt255)) {
        include("jni/x86_64/*.so","jni/x86/*.so","jni/armeabi-v7a/*.so")
        eachFile { path=path.removePrefix("jni/") }
        includeEmptyDirs=false
    }
    into(cpuJni255)
    doFirst {
        check(MessageDigest.getInstance("SHA-256").digest(cpuOrt255.readBytes()).joinToString(""){"%02x".format(it)}==
            "67397e4a970e75617f765d2015ceaf911917e1d822276cfb5792744e8085cbce") { "Unexpected CPU JNI runtime" }
    }
}
if(htpLab) {
    check(providers.gradleProperty("nlinkIsolatedPerfLab").orNull=="true" &&
        providers.gradleProperty("nlink12Fresh42051Scope").orNull=="true")
}

// One tree, two independent distribution policies. Assets must never leak from a full build.
val directModels = providers.gradleProperty("nlinkDirect").orNull?.toBooleanStrict()
    ?: !file("src/main/assets/lutformer/lutformer_five.onnx").isFile
val directAssets = layout.buildDirectory.dir("generated/directModelAssets")
val stageDirectAssets = tasks.register<Sync>("stageDirectAssets") {
    from("src/main/assets") { exclude("**/*.onnx", "**/*.pth", "**/*.tflite", "**/*.nlmodel") }
    from("src/direct/assets")
    into(directAssets)
    doLast {
        val rows = destinationDir.resolve("first-run/sources.tsv").readLines().map { it.split('\t') }
        check(rows.size==22 && rows.map{it.first()}.distinct().size==22)
        for (r in rows) {
            check(r.size==6 && r.last().startsWith("https://"))
            if(r[2]!=r[4]) check(destinationDir.resolve("first-run/"+r[0]+".layout.bin").isFile)
        }
        for (s in destinationDir.resolve("ai-default/index.tsv").readLines())
            check(rows.any { listOf(it[0],it[3],it[4])==s.split('\t') })
        check(destinationDir.walk().none { it.extension.lowercase() in setOf("onnx","pth","tflite","nlmodel") })
    }
}
val offlineAi258 = file("src/main/assets/ai-default")
val checkOfflineAi258 = tasks.register("checkOfflineAi258") {
    inputs.dir(offlineAi258)
    val fixed = mapOf(
        file("src/main/assets/faceid282/face_recognition_sface_2021dec_int8.onnx") to "2b0e941e6f16cc048c20aee0c8e31f569118f65d702914540f7bfdc14048d78a",
        file("src/main/assets/lutformer/lutformer_five.onnx") to "5661192963f19c47e90e14832d44a5a0ccf2f274756f19b2c9680edbefe6c466",
        file("src/main/assets/lumen/subject/u2netp.onnx") to "309c8469258dda742793dce0ebea8e6dd393174f89934733ecc8b14c76f4ddd8"
    )
    inputs.files(fixed.keys)
    doLast {
        for ((model, hash) in fixed) {
            check(MessageDigest.getInstance("SHA-256").digest(model.readBytes()).joinToString(""){"%02x".format(it)} == hash) {
                "Missing or unexpected fixed model: ${model.name}"
            }
        }
        val files = offlineAi258.resolve("index.tsv").readLines().map { line ->
            val (id, size, hash) = line.split('\t')
            check(id.matches(Regex("[a-z0-9_-]+")))
            val model = offlineAi258.resolve("$id.onnx")
            check(model.isFile && model.length() == size.toLong()) { "Missing model data for $id. See MODEL_VERSIONS.md." }
            val digest = MessageDigest.getInstance("SHA-256")
            model.inputStream().use { input ->
                val buf = ByteArray(131072)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    digest.update(buf,0,n)
                }
            }
            check(digest.digest().joinToString("") { "%02x".format(it) } == hash) { "Unexpected model $id" }
            model.name
        }
        check(files.size == 19 && files.toSet() == offlineAi258.listFiles()!!.filter { it.extension=="onnx" }.map { it.name }.toSet())
    }
}
if (directModels) tasks.matching { it.name=="preBuild" || it.name.contains("lint",ignoreCase=true) }.configureEach {
    dependsOn(stageDirectAssets)
}
tasks.matching { it.name.startsWith("merge") && it.name.endsWith("Assets") }.configureEach {
    if (directModels) dependsOn(stageDirectAssets) else dependsOn(checkOfflineAi258)
}

android {
    namespace = "com.nikonlink.app"
    if (directModels) sourceSets.getByName("main").assets.setSrcDirs(listOf(directAssets))
    compileSdk = 35

    defaultConfig {
        applicationId = "com.nikonlink.app"
        buildConfigField("boolean","NLINK_DIRECT",directModels.toString())
        manifestPlaceholders["nlinkTestTarget"] = "com.nikonlink.app" +
            (if (providers.gradleProperty("nlink12Fresh42051Scope").orNull=="true") ".p12raw42051" else if (providers.gradleProperty("nlink20EpochScope").orNull=="true") ".p20epochlab" else if (providers.gradleProperty("nlink24TurnScope").orNull=="true") ".p24turnlab"
            else if (providers.gradleProperty("nlink24ManualScope").orNull == "true") ".p24masklab"
            else if (providers.gradleProperty("nlink11Combined").orNull == "true") ".p11lab"
            else if (providers.gradleProperty("nlinkIsolatedPerfLab").orNull == "true") ".p4lab" else ".debug")
        minSdk = 29 // Android 10 - PRD requirement: BLE 5.0 full support
        targetSdk = 35
        versionCode = 51
        versionName = "3.5.0"
        buildConfigField("boolean", "NLINK_HTP14", "false")
        buildConfigField("boolean", "NLINK_RGB_HTP190", (!htpLab).toString())
        buildConfigField("boolean","NLINK_DAILY_HTP249",daily249.toString())
        buildConfigField("boolean", "NLINK_GPU_CANDIDATE", "false")
        buildConfigField("boolean", "NLINK_RAW12_PRODUCT", "false")
        buildConfigField("boolean", "NLINK_RAW12_NATIVE_DEFAULT", "false")
        buildConfigField("boolean", "NLINK_GPU_LOCAL_QUALIFIED", "true")
        buildConfigField("boolean", "NLINK_GPU_LIVE_DEFAULT", "true")
        // Reuse the parsed, SHA-checked cube within one eligible JPEG export only.
        buildConfigField("boolean", "NLINK_JPEG_CUBE_ONE_READ", "true")
        buildConfigField("boolean", "NLINK_11_GPU_OWNER", "false")
        buildConfigField("boolean", "NLINK_GPU_DEFER_ADMISSION", "false")

        if (dualAbiLab) {
            check(providers.gradleProperty("nlink11Combined").orNull == "true")
            ndk { abiFilters += listOf("arm64-v8a","x86_64") }
        } else if (!includeTestAbis) {
            ndk { abiFilters += "arm64-v8a" }
        }

        testInstrumentationRunner = providers.gradleProperty("nlinkStudioTestRunner")
            .orElse("androidx.test.runner.AndroidJUnitRunner").get()
    }

    sourceSets.getByName(if (htpLab) "debug" else "main").assets.srcDir(qnnLegal256)
    tasks.matching { it.name == "preBuild" || (it.name.startsWith("merge") && it.name.endsWith("Assets")) }
        .configureEach { dependsOn(collectQnnLegal256) }
    if(htpLab) {
        packaging.jniLibs.useLegacyPackaging=true
        sourceSets["debug"].manifest.srcFile("src/htpLab/AndroidManifest.xml")
    }
    if(!htpLab) {
        packaging.jniLibs.useLegacyPackaging=true
        if (includeTestAbis) {
            sourceSets.getByName("main").jniLibs.srcDir(cpuJni255)
            tasks.matching { it.name=="preBuild" || it.name.endsWith("JniLibFolders") }.configureEach {
                dependsOn(prepareCpu255)
            }
        }
    }
    signingConfigs {
        create("release") {
            if (signingProps.containsKey("RELEASE_STORE_FILE")) {
                storeFile = rootProject.file(signingProps.getProperty("RELEASE_STORE_FILE"))
                storePassword = signingProps.getProperty("RELEASE_STORE_PASSWORD")
                keyAlias = signingProps.getProperty("RELEASE_KEY_ALIAS")
                keyPassword = signingProps.getProperty("RELEASE_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            ndk { abiFilters += "arm64-v8a" }
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = if (signingProps.containsKey("RELEASE_STORE_FILE")) {
                signingConfigs.getByName("release")
            } else {
                signingConfigs.getByName("debug")
            }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
        debug {
            buildConfigField("boolean","NLINK_HTP14",htpLab.toString())
            isDebuggable = true
            applicationIdSuffix = if (providers.gradleProperty("nlink12Fresh42051Scope").orNull=="true") ".p12raw42051" else if (providers.gradleProperty("nlink20EpochScope").orNull=="true") ".p20epochlab" else if (providers.gradleProperty("nlink24TurnScope").orNull=="true") ".p24turnlab"
            else if (providers.gradleProperty("nlink24ManualScope").orNull == "true") ".p24masklab"
                else if (providers.gradleProperty("nlink11Combined").orNull == "true") ".p11lab"
                else if (providers.gradleProperty("nlinkIsolatedPerfLab").orNull == "true") ".p4lab" else ".debug"
            versionNameSuffix = "-debug"
            // A locally requested perf lab build only; never activate for an ordinary debug/release APK.
            if (providers.gradleProperty("nlinkIsolatedPerfLab").orNull == "true" &&
                providers.gradleProperty("nlinkGpuCandidate").orNull == "true") {
                buildConfigField("boolean", "NLINK_GPU_CANDIDATE", "true")
                if (providers.gradleProperty("nlink12RawProduct").orNull == "true" &&
                    providers.gradleProperty("nlink11Combined").orNull == "true")
                    buildConfigField("boolean", "NLINK_RAW12_PRODUCT", "true")
                if (providers.gradleProperty("nlink12RawNativeDefault").orNull == "true" &&
                    providers.gradleProperty("nlink12RawProduct").orNull == "true" &&
                    providers.gradleProperty("nlink11Combined").orNull == "true")
                    buildConfigField("boolean", "NLINK_RAW12_NATIVE_DEFAULT", "true")
                if (providers.gradleProperty("nlinkGpuLocalQualified").orNull == "true")
                    buildConfigField("boolean", "NLINK_GPU_LOCAL_QUALIFIED", "true")
                buildConfigField("boolean", "NLINK_GPU_LIVE_DEFAULT", (providers.gradleProperty("nlinkGpuLiveDefault").orNull == "true").toString())
                if (providers.gradleProperty("nlinkJpegCubeOneRead").orNull == "false")
                    buildConfigField("boolean", "NLINK_JPEG_CUBE_ONE_READ", "false")
                if (providers.gradleProperty("nlink11GpuOwner").orNull == "true")
                    buildConfigField("boolean", "NLINK_11_GPU_OWNER", "true")
                if (providers.gradleProperty("nlinkGpuDeferAdmission").orNull == "true") {
                    buildConfigField("boolean", "NLINK_GPU_DEFER_ADMISSION", "true")
                }
            }
        }
        // Install over the existing field-test build without affecting the upstream app.
        create("preview") {
            initWith(getByName("debug"))
            buildConfigField("boolean","NLINK_HTP14","false")
            buildConfigField("boolean","NLINK_RGB_HTP190",(!htpLab).toString())
            buildConfigField("boolean","NLINK_DAILY_HTP249",daily249.toString())
            isDebuggable = false
            if (directModels) applicationIdSuffix = ".debug.direct"
            versionNameSuffix = if (directModels) "-preview.20270102.283-direct" else "-preview.20270102.283"
            buildConfigField("boolean", "NLINK_RAW12_NATIVE_DEFAULT", "false")
            buildConfigField("boolean", "NLINK_RAW12_PRODUCT", "false")
            buildConfigField("boolean", "NLINK_GPU_CANDIDATE", "false")
            // initWith(debug) must never inherit any perf-lab properties in a mixed build.
            buildConfigField("boolean", "NLINK_GPU_DEFER_ADMISSION", "false")
            buildConfigField("boolean", "NLINK_GPU_LOCAL_QUALIFIED", "true")
            buildConfigField("boolean", "NLINK_GPU_LIVE_DEFAULT", "true")
            buildConfigField("boolean", "NLINK_JPEG_CUBE_ONE_READ", "true")
            buildConfigField("boolean", "NLINK_11_GPU_OWNER", "false")
            matchingFallbacks += "release"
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
        buildConfig = true
        compose = true
    }

    // Robolectric 需要读取 Android 资源；不开这一项，@Config(sdk=[35]) 的用例会在
    // 资源加载阶段失败。仅影响单元测试，不进 APK。
    testOptions {
        unitTests.isIncludeAndroidResources = true
    }
}

dependencies {
    val standardOrt=files("libs/onnxruntime-android-1.23.2.aar")
    if(htpDir!=null){
        debugImplementation(files(htpDir.resolve("onnxruntime-android-qnn-1.24.3.aar"),htpDir.resolve("qnn-runtime-2.42.0.aar")))
        add("previewImplementation",standardOrt)
        releaseImplementation(standardOrt)
    }else{
        implementation(files(ortQnn256, qnn256))
    }
    // Local AAR dependencies and their AndroidX requirements
    implementation("top.yukonga.miuix.kmp:miuix-android:0.4.6@aar")
    implementation("org.jetbrains.compose.components:components-resources-android:1.8.1@aar")
    implementation("androidx.graphics:graphics-shapes:1.0.1")
    implementation("androidx.window:window:1.5.0")
    // AndroidX Core
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.material)
    implementation(libs.androidx.constraintlayout)
    implementation(libs.androidx.activity.ktx)
    implementation(libs.androidx.fragment.ktx)
    implementation("androidx.swiperefreshlayout:swiperefreshlayout:1.1.0")

    // Lifecycle
    implementation(libs.lifecycle.viewmodel.ktx)
    implementation(libs.lifecycle.livedata.ktx)
    implementation(libs.lifecycle.runtime.ktx)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.lifecycle.service)

    // Jetpack Compose + Material 3 (P1 incremental migration)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.foundation)
    implementation(libs.compose.material3)
    implementation(libs.androidx.activity.compose)
    implementation(libs.navigation.compose)
    debugImplementation(libs.compose.ui.tooling)

    // Coroutines
    implementation(libs.coroutines.core)
    implementation(libs.coroutines.android)

    // Hilt DI
    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    // @HiltWorker 的绑定由 androidx.hilt 的处理器生成；缺它时 HiltWorkerFactory 无法解析 Worker，
    // WorkManager 会回退反射构造并抛 NoSuchMethodException（2026-12-05 模拟器实测）。
    ksp(libs.hilt.work.compiler)

    // Room Database
    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)

    // Navigation
    implementation(libs.navigation.fragment.ktx)
    implementation(libs.navigation.ui.ktx)
    // 照片预览页左右滑动切换上一张/下一张
    implementation(libs.viewpager2)

    // WorkManager
    implementation(libs.work.runtime.ktx)
    implementation(libs.work.hilt)

    // Image Loading

    // EXIF metadata (预览页拍摄信息)
    implementation(libs.androidx.exifinterface)

    // JSON Serialization
    implementation("com.google.code.gson:gson:2.11.0")

    // Logging
    implementation(libs.timber)

    // Testing
    testImplementation(libs.junit)
    testImplementation(libs.coroutines.test)
    testImplementation(libs.mockk)
    testImplementation(libs.robolectric)
}




