import java.net.URI
import java.security.MessageDigest

plugins {
    id("com.android.library")
}

android {
    namespace = "dev.openstream.subtitles"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }
    defaultConfig {
        minSdk = 26
        // sherpa-onnx is only shipped for 64-bit ARM; every phone this app is used on is one.
        ndk { abiFilters += "arm64-v8a" }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    // Media3's audio processors touch android.* only for logging, which the JVM tests can let return nothing.
    testOptions {
        unitTests.isReturnDefaultValues = true
        // LiveTranscribeTest runs the real recogniser on this computer when these are given.
        unitTests.all { test ->
            listOf("subsLive", "subsName", "subsTag", "subsJni").forEach { key ->
                (project.findProperty(key) as String?)?.let { test.systemProperty(key, it) }
            }
            (project.findProperty("subsJni") as String?)?.let { test.systemProperty("java.library.path", it) }
            test.testLogging.showStandardStreams = true
            test.maxHeapSize = "2g"
        }
    }
}

// sherpa-onnx's native libraries come from its release archive at build time instead of living in git.
val sherpaVersion = "2.0.3"
val sherpaSha256 = "2a30b222abae6d5cf544df4a1c27944279449c25dbb9c755097189cb45db1df0"
val sherpaArchive = layout.buildDirectory.file("sherpa/sherpa-onnx-v$sherpaVersion-android.tar.bz2")
val sherpaLibs = layout.projectDirectory.dir("src/main/jniLibs/arm64-v8a")

val fetchSherpa by tasks.registering {
    outputs.dir(sherpaLibs)
    doLast {
        val archive = sherpaArchive.get().asFile
        fun sha256(): String = MessageDigest.getInstance("SHA-256").digest(archive.readBytes()).joinToString("") { "%02x".format(it) }
        if (!archive.exists() || sha256() != sherpaSha256) {
            archive.parentFile.mkdirs()
            val url = "https://github.com/k2-fsa/sherpa-onnx/releases/download/v$sherpaVersion/sherpa-onnx-v$sherpaVersion-android.tar.bz2"
            URI(url).toURL().openStream().use { input -> archive.outputStream().use { input.copyTo(it) } }
            check(sha256() == sherpaSha256) { "sherpa-onnx archive checksum mismatch" }
        }
        val names = setOf("libonnxruntime.so", "libsherpa-onnx-jni.so")
        project.copy {
            from(project.tarTree(project.resources.bzip2(archive)))
            include("**/jniLibs/arm64-v8a/*.so")
            eachFile { if (name in names) path = name else exclude() }
            includeEmptyDirs = false
            into(sherpaLibs)
        }
    }
}
tasks.named("preBuild") { dependsOn(fetchSherpa) }

dependencies {
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.13.0")
    implementation("androidx.media3:media3-common:1.11.1")
    implementation("androidx.work:work-runtime-ktx:2.12.0")
    testImplementation("junit:junit:4.13.2")
}
