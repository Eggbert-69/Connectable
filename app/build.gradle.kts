plugins {
    id("com.android.application")
}

android {
    namespace = "com.eggbert.worldwideegg"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.eggbert.worldwideegg"
        minSdk = 31
        targetSdk = 36
        versionCode = (System.getenv("GITHUB_RUN_NUMBER") ?: "1").toInt()
        versionName = "0.31." + (System.getenv("GITHUB_RUN_NUMBER") ?: "0")
        ndk { abiFilters += listOf("arm64-v8a") }
    }

    // Release signing comes from environment variables so no key or password lives in the repo.
    // CI sets these from GitHub Actions secrets (see .github/workflows/build.yml).
    // Without them (e.g. a local build), the release APK is built unsigned.
    val releaseKeystore = System.getenv("SIGNING_KEYSTORE_PATH")
    signingConfigs {
        if (!releaseKeystore.isNullOrBlank()) {
            create("release") {
                storeFile = file(releaseKeystore)
                storeType = "pkcs12"
                storePassword = System.getenv("SIGNING_STORE_PASSWORD")
                keyAlias = System.getenv("SIGNING_KEY_ALIAS") ?: "connectable"
                keyPassword = System.getenv("SIGNING_KEY_PASSWORD")
                // v3 only (minSdk 31): CI then adds the old-to-new key rotation proof with apksigner
                enableV1Signing = false
                enableV2Signing = false
                enableV3Signing = true
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.findByName("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    packaging { jniLibs { useLegacyPackaging = true } }
}

val geckoviewVersion: String by lazy { (findProperty("geckoviewVersion") as String?) ?: "161.0.20261118180411" }

dependencies {
    implementation("org.mozilla.geckoview:geckoview:$geckoviewVersion")
    implementation("org.jsoup:jsoup:1.18.3")
    // the phone's own code scanner (Google Play services shows it, so Connectable needs no camera access for it)
    implementation("com.google.android.gms:play-services-code-scanner:16.1.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20250517")   // Android's own is only a stub in tests
}

// Prints the resolved GeckoView version and dumps its public API (used for diagnostics in CI)
tasks.register("geckoApi") {
    doLast {
        val cfg = configurations.getByName("releaseRuntimeClasspath")
        val art = cfg.incoming.artifactView { attributes { attribute(org.gradle.api.attributes.Attribute.of("artifactType", String::class.java), "android-classes-jar") } }.files
        art.files.filter { it.path.contains("geckoview") }.forEach { println("GECKOJAR " + it) }
        cfg.resolvedConfiguration.resolvedArtifacts.filter { it.moduleVersion.id.group == "org.mozilla.geckoview" }
            .forEach { println("GECKOVERSION " + it.moduleVersion.id) }
    }
}
