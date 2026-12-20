import java.util.Properties

plugins {
    id("com.android.application")
}

val ncnnVersion = "20261020"
val ndkVersionValue = "28.2.13676358"
val cmakeVersionValue = "3.22.1"
val pythonCommand = System.getenv("PYTHON") ?: "python3"

val localProperties = Properties()
val localPropertiesFile = rootProject.file("local.properties")
if (localPropertiesFile.isFile) {
    localPropertiesFile.inputStream().use { localProperties.load(it) }
}
val configuredNcnnDir = localProperties.getProperty("ncnn.dir")
        ?: System.getenv("NCNN_DIR") ?: ""
val sdkDir = localProperties.getProperty("sdk.dir")
        ?: System.getenv("ANDROID_HOME")
        ?: System.getenv("ANDROID_SDK_ROOT")
        ?: ""
val ncnnCacheRoot = rootProject.layout.projectDirectory.dir(".gradle/qrkeep-tools").asFile
val autoNcnnRoot = File(ncnnCacheRoot, ncnnVersion)
val ncnnDir = configuredNcnnDir.ifBlank {
    File(autoNcnnRoot, "toolchain").absolutePath
}

fun ncnnAbiFiles(abi: String): List<File> {
    val root = File(autoNcnnRoot, "toolchain/$abi")
    return listOf(
        "include/ncnn/net.h",
        "lib/libncnn.a",
        "lib/libglslang.a",
        "lib/libglslang-default-resource-limits.a",
        "lib/libMachineIndependent.a",
        "lib/libOSDependent.a",
        "lib/libGenericCodeGen.a",
        "lib/libSPIRV.a",
        "lib/cmake/ncnn/ncnnConfig.cmake",
    ).map { File(root, it) }
}

android {
    namespace = "com.noonomyen.qrcodekeeper"
    compileSdk = 36
    compileSdkMinor = 1
    ndkVersion = ndkVersionValue

    defaultConfig {
        applicationId = "com.noonomyen.qrcodekeeper"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "1.0"

        ndk {
            abiFilters += listOf("arm64-v8a", "x86_64")
        }
        externalNativeBuild {
            cmake {
                arguments += listOf(
                    "-DANDROID_STL=c++_static",
                    "-DNCNN_ROOT=$ncnnDir",
                    "-DCMAKE_BUILD_TYPE=Release",
                )
            }
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = cmakeVersionValue
        }
    }

    packaging {
        jniLibs {
            useLegacyPackaging = true
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

val prepareNcnn = tasks.register<Exec>("prepareNcnn") {
    group = "build setup"
    description = "Fetch and build pinned ncnn $ncnnVersion libraries"
    val script = rootProject.file("scripts/prepare_ncnn.py")
    inputs.file(script)
    inputs.property("ncnnVersion", ncnnVersion)
    inputs.property("ndkVersion", ndkVersionValue)
    inputs.property("cmakeVersion", cmakeVersionValue)
    inputs.property("sdkDir", sdkDir)
    outputs.dir(File(autoNcnnRoot, "toolchain"))
    outputs.upToDateWhen {
        configuredNcnnDir.isNotBlank() || (
            listOf(
                "third_party/ncnn/CMakeLists.txt",
                "third_party/ncnn/glslang/CMakeLists.txt",
                "third_party/PaddleOCR-ncnn-CPP/CMakeLists.txt",
                "third_party/pp-OCRv5-6-ncnn/README.md",
            ).all { rootProject.file(it).isFile }
                && listOf("arm64-v8a", "x86_64").all {
                    ncnnAbiFiles(it).all { file -> file.isFile }
                }
            )
    }
    onlyIf { configuredNcnnDir.isBlank() }
    doFirst {
        if (sdkDir.isBlank()) {
            throw GradleException("Android SDK not found: set sdk.dir in local.properties or ANDROID_HOME")
        }
    }
    commandLine(
        pythonCommand,
        script.absolutePath,
        "--version", ncnnVersion,
        "--cache-root", ncnnCacheRoot.absolutePath,
        "--sdk", sdkDir,
        "--ndk-version", ndkVersionValue,
        "--cmake-version", cmakeVersionValue,
    )
}

tasks.matching {
    it.name.startsWith("configureCMake") || it.name.startsWith("buildCMake")
}.configureEach {
    dependsOn(prepareNcnn)
}

val generateQrFixtures = tasks.register<Exec>("generateQrFixtures") {
    group = "verification"
    description = "Generate QR unit test fixtures"
    val script = rootProject.file("scripts/generate_qr_fixtures.py")
    inputs.file(script)
    outputs.dir(layout.projectDirectory.dir("src/test/resources/qr"))
    commandLine(pythonCommand, script.absolutePath)
}

tasks.matching {
    it.name.endsWith("UnitTestJavaRes") || it.name.endsWith("UnitTest")
}.configureEach {
    dependsOn(generateQrFixtures)
}

dependencies {
    implementation("com.google.zxing:core:3.5.4")
    testImplementation("junit:junit:4.13.2")
}
