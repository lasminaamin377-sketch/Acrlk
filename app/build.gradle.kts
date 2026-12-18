plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Biner native (hasil native/build_native.sh ke folder bin/) dimasukkan ke APK sebagai lib<nama>.so.
// Jika folder bin/ tidak ada, APK tetap jadi, tetapi fitur root/ALSA memberi tahu bahwa biner belum ada.
val nativeDir = layout.buildDirectory.dir("generated/jniLibs").get().asFile
val copyNative by tasks.registering(Copy::class) {
    from(rootProject.file("bin")) { rename { "lib$it.so" } }
    into(File(nativeDir, "arm64-v8a"))
}
tasks.configureEach {
    if (name.contains("JniLibFolders")) dependsOn(copyNative)
}

android {
    namespace = "com.acor.audio"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.acor.audio"
        minSdk = 26
        targetSdk = 34
        versionCode = 18
        versionName = "0.8.0"
        ndk { abiFilters.add("arm64-v8a") }
    }
    sourceSets {
        getByName("main") { jniLibs.srcDir(nativeDir) }
    }
    packaging {
        jniLibs { useLegacyPackaging = true }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")
}
