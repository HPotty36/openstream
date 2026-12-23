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

val fetchSherpa = tasks.register("fetchSherpa") {
    inputs.property("version", sherpaVersion)
    inputs.property("sha256", sherpaSha256)
    outputs.dir(sherpaLibs)
    doLast {
        val archive = sherpaArchive.get().asFile
        fun sha256(file: File): String {
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    digest.update(buf, 0, n)
                }
            }
            return digest.digest().joinToString("") { "%02x".format(it) }
        }
        if (!archive.exists() || sha256(archive) != sherpaSha256) {
            archive.parentFile.mkdirs()
            val part = File(archive.parentFile, "${archive.name}.part")
            val url = "https://github.com/k2-fsa/sherpa-onnx/releases/download/v$sherpaVersion/sherpa-onnx-v$sherpaVersion-android.tar.bz2"
            val connection = URI(url).toURL().openConnection().apply {
                connectTimeout = 30_000
                readTimeout = 60_000
            }
            connection.getInputStream().use { input -> part.outputStream().use { input.copyTo(it) } }
            val actual = sha256(part)
            if (actual != sherpaSha256) {
                part.delete()
                error("sherpa-onnx archive checksum mismatch: expected $sherpaSha256, got $actual")
            }
            if (archive.exists()) archive.delete()
            check(part.renameTo(archive)) { "failed to move verified sherpa-onnx archive into place" }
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
