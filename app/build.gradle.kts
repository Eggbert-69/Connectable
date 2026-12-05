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
        versionName = "0.23." + (System.getenv("GITHUB_RUN_NUMBER") ?: "0")
        ndk { abiFilters += listOf("arm64-v8a") }
    }

    signingConfigs {
        create("release") {
            storeFile = file("wwe.jks")
            storePassword = "worldwideegg"
            keyAlias = "wwe"
            keyPassword = "worldwideegg"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("release")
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
