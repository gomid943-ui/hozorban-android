import java.io.ByteArrayOutputStream
import java.io.FileOutputStream
import kotlin.math.sin

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val generatedAlertResDir = layout.buildDirectory.dir("generated/res/alertSound")
android {
    namespace = "com.hozorban.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.hozorban.app"
        minSdk = 26
        targetSdk = 35
        versionCode = providers.environmentVariable("GITHUB_RUN_NUMBER").orNull?.toIntOrNull() ?: 241
        versionName = "2.3.3"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    sourceSets.getByName("main").res.srcDir(generatedAlertResDir)

    signingConfigs {
        create("release") {
            val ks = System.getenv("KEYSTORE_FILE")
            if (ks != null && file(ks).exists()) {
                storeFile = file(ks)
                storePassword = System.getenv("KEYSTORE_PASSWORD")
                keyAlias = System.getenv("KEY_ALIAS")
                keyPassword = System.getenv("KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            if (System.getenv("KEYSTORE_FILE") != null) {
                signingConfig = signingConfigs.getByName("release")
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

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

val generateAlertSound = tasks.register("generateAlertSound") {
    val outputFile = generatedAlertResDir.map { it.file("raw/hozorban_alert.wav") }
    outputs.file(outputFile)
    doLast {
        val sampleRate = 44100
        val pcm = ByteArrayOutputStream()
        val notes = listOf(880 to 150, 1175 to 150, 1568 to 240)
        notes.forEachIndexed { noteIndex, note ->
            val (frequency, durationMs) = note
            val count = sampleRate * durationMs / 1000
            for (i in 0 until count) {
                val edge = minOf(1.0, i / 2205.0, (count - i) / 2205.0)
                val envelope = edge.coerceAtLeast(0.0)
                val sample = (sin(2.0 * Math.PI * frequency * i / sampleRate) *
                    envelope * 0.38 * Short.MAX_VALUE).toInt()
                pcm.write(sample and 0xff)
                pcm.write((sample shr 8) and 0xff)
            }
            if (noteIndex != notes.lastIndex) {
                repeat(sampleRate * 45 / 1000) {
                    pcm.write(0)
                    pcm.write(0)
                }
            }
        }
        val data = pcm.toByteArray()
        val file = outputFile.get().asFile
        file.parentFile.mkdirs()
        FileOutputStream(file).use { out ->
            fun writeIntLE(value: Int) {
                out.write(value and 0xff)
                out.write((value shr 8) and 0xff)
                out.write((value shr 16) and 0xff)
                out.write((value shr 24) and 0xff)
            }
            fun writeShortLE(value: Int) {
                out.write(value and 0xff)
                out.write((value shr 8) and 0xff)
            }
            out.write("RIFF".toByteArray(Charsets.US_ASCII))
            writeIntLE(36 + data.size)
            out.write("WAVE".toByteArray(Charsets.US_ASCII))
            out.write("fmt ".toByteArray(Charsets.US_ASCII))
            writeIntLE(16)
            writeShortLE(1)
            writeShortLE(1)
            writeIntLE(sampleRate)
            writeIntLE(sampleRate * 2)
            writeShortLE(2)
            writeShortLE(16)
            out.write("data".toByteArray(Charsets.US_ASCII))
            writeIntLE(data.size)
            out.write(data)
        }
    }
}

tasks.named("preBuild").configure {
    dependsOn(generateAlertSound)
}

dependencies {
    implementation("androidx.core:core:1.15.0")
    implementation("androidx.work:work-runtime-ktx:2.10.1")
    implementation("com.airbnb.android:lottie:6.6.7")
    testImplementation("junit:junit:4.13.2")
}
