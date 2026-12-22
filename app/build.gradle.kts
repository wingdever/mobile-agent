plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("com.google.devtools.ksp")
    id("org.jetbrains.kotlin.plugin.serialization")
}

android {
    namespace = "com.wing.mobileagent"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.wing.mobileagent"
        minSdk = 26
        targetSdk = 35
        versionCode = (System.getenv("VERSION_CODE") ?: "1").toInt()
        versionName = System.getenv("VERSION_NAME") ?: "0.1.0"
    }

    signingConfigs {
        create("release") {
            val keystoreFile = System.getenv("KEYSTORE_FILE")
            if (keystoreFile != null) {
                storeFile = file(keystoreFile)
                storePassword = System.getenv("KEYSTORE_PASSWORD")
                keyAlias = System.getenv("KEY_ALIAS")
                keyPassword = System.getenv("KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            if (System.getenv("KEYSTORE_FILE") != null) {
                signingConfig = signingConfigs.getByName("release")
            }
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    // F-Droid: no Google-encrypted dependency list in the APK.
    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }

    // JSch and BouncyCastle both ship OSGi manifests under META-INF/versions; Android needs neither.
    packaging {
        resources.excludes += "META-INF/versions/*/OSGI-INF/MANIFEST.MF"
    }
}

// Room writes each schema version to app/schemas/, so future migrations can be
// checked against the exact previous schema (starting from version 11).
ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.activity:activity-ktx:1.9.2")
    implementation("androidx.documentfile:documentfile:1.0.1")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.4")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.1")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    // QR scanning for pairing with a computer's agent (works without Google Play services).
    implementation("com.journeyapps:zxing-android-embedded:4.3.0")
    // Settings › SSH and the ssh_* tools: pure-Java SSH2, no other dependencies.
    implementation("com.github.mwiede:jsch:2.28.9")
    // Lets JSch use Ed25519 keys and curve25519 key exchange (Android has neither built in).
    implementation("org.bouncycastle:bcprov-jdk18on:1.87")

    implementation("androidx.room:room-runtime:2.6.1")
    implementation("androidx.room:room-ktx:2.6.1")
    ksp("androidx.room:room-compiler:2.6.1")

    testImplementation("junit:junit:4.13.2")
}

// SpecFixturesTest reads the shared contract vectors from agent-specs (next to
// this repo, or AGENT_SPECS_DIR): rerun the tests when they change.
tasks.withType<Test>().configureEach {
    val specs = System.getenv("AGENT_SPECS_DIR") ?: rootProject.file("../agent-specs").path
    inputs.property("agentSpecsDir", specs)
    inputs.files(fileTree(specs) { include("fixtures/**") }).withPropertyName("agentSpecsFixtures")
}
