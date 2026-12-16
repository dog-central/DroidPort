plugins {
    id("com.android.application") version "9.2.1"
    id("org.jetbrains.kotlin.plugin.compose") version "2.3.10"
}

android {
    namespace = "org.dogcentral.droidport"
    compileSdk { version = release(37) { minorApiLevel = 0 } }
    defaultConfig {
        applicationId = "org.dogcentral.droidport"
        ndk { abiFilters += "arm64-v8a" }
        minSdk = 29
        targetSdk = 36
        versionCode = 5
        versionName = "0.1.0-alpha.5"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    sourceSets["main"].jniLibs.srcDir(layout.buildDirectory.dir("native").get().asFile)
    if (providers.gradleProperty("panelProbe").isPresent) {
        sourceSets["debug"].apply {
            kotlin.srcDir("src/panelProbe/java")
            manifest.srcFile("src/panelProbe/AndroidManifest.xml")
        }
        defaultConfig.ndk.abiFilters += "x86_64"
        buildTypes["debug"].applicationIdSuffix = ".probe"
    } else if (providers.gradleProperty("isolatedTest").isPresent) {
        buildTypes["debug"].applicationIdSuffix = ".isolatedtest"
    }
    packaging.jniLibs {
        useLegacyPackaging = true
        keepDebugSymbols += "**/libtailnode.so"
    }
    buildFeatures { compose = true; aidl = true }
}

dependencies {
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")
    implementation("androidx.activity:activity-compose:1.11.0")
    implementation("androidx.compose.material3:material3:1.4.0")
    implementation("io.github.webrtc-sdk:android:144.7559.15")
    implementation("com.google.zxing:core:3.5.3")

    testImplementation("junit:junit:4.13.2")
    androidTestImplementation("androidx.test:runner:1.7.0")
}

val tailnode = tasks.register<Exec>("buildTailnode") {
    val src = rootProject.file("tailnode")
    val binary = layout.buildDirectory.file("native/arm64-v8a/libtailnode.so").get().asFile
    inputs.files(fileTree(src) { include("*.go", "go.mod", "go.sum") })
    outputs.file(binary)
    workingDir(src)
    val localGo = rootProject.file("build/go/bin/go.exe")
    if (localGo.exists()) {
        environment("GOPATH", rootProject.file("build/gopath").absolutePath)
        environment("GOCACHE", rootProject.file("build/gocache").absolutePath)
    }
    environment("GOOS", "android")
    environment("GOARCH", "arm64")
    environment("CGO_ENABLED", "0")
    commandLine(if (localGo.exists()) localGo.absolutePath else "go", "build", "-trimpath", "-buildvcs=false",
        "-ldflags=-s -w", "-o", binary.absolutePath, ".")
}
tasks.named("preBuild") { dependsOn(tailnode) }
