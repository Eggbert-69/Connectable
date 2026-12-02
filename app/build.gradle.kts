plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.eggbert.worldwideegg"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.eggbert.worldwideegg"
        minSdk = 31
        targetSdk = 35
        versionCode = (System.getenv("GITHUB_RUN_NUMBER") ?: "1").toInt()
        versionName = "0.1." + (System.getenv("GITHUB_RUN_NUMBER") ?: "0")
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
    kotlinOptions { jvmTarget = "17" }
    packaging { jniLibs { useLegacyPackaging = true } }
}

val geckoviewVersion: String by lazy { (findProperty("geckoviewVersion") as String?) ?: "+" }

dependencies {
    implementation("org.mozilla.geckoview:geckoview:$geckoviewVersion")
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
