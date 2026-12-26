import java.util.Properties
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
    id("com.google.devtools.ksp")
}

// Signature : une seule clé pour TOUS les builds (local et GitHub Actions),
// sinon chaque nouvel APK refuse de s'installer par-dessus l'ancien et la base est perdue.
// Source 1 : fichier keystore.properties à la racine (local, jamais commité).
// Source 2 : variables d'environnement (GitHub Actions).
val signingProps = Properties().apply {
    val f = rootProject.file("keystore.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
fun signingValue(propKey: String, envKey: String): String? =
    signingProps.getProperty(propKey) ?: System.getenv(envKey)

val storeFilePath = signingValue("storeFile", "MP_KEYSTORE_FILE")
val hasSigning = storeFilePath != null && file(storeFilePath).exists()

android {
    namespace = "app.moneypilot"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        applicationId = "app.moneypilot"
        minSdk = 30
        targetSdk = 37
        versionCode = 53
        versionName = "0.25.0"
    }

    signingConfigs {
        if (hasSigning) {
            create("moneypilot") {
                storeFile = file(storeFilePath!!)
                storePassword = signingValue("storePassword", "MP_KEYSTORE_PASSWORD")
                keyAlias = signingValue("keyAlias", "MP_KEY_ALIAS")
                keyPassword = signingValue("keyPassword", "MP_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Pixel 10 Pro XL = arm64 : on n'embarque que cette bibliothèque native (APK bien plus léger).
            ndk { abiFilters += listOf("arm64-v8a") }
            if (hasSigning) signingConfig = signingConfigs.getByName("moneypilot")
        }
        debug {
            applicationIdSuffix = ".debug"
            if (hasSigning) signingConfig = signingConfigs.getByName("moneypilot")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
    }
    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
        // pdfbox-android embarque BouncyCastle, dont 3,8 Mo de tables de chiffrement « post-quantique » (Picnic, SIKE)
        // qu'aucune lecture de relevé PDF n'utilise.
        resources.excludes += "org/bouncycastle/pqc/**"
    }
}

kotlin {
    compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2026.12.00")
    implementation(composeBom)
    // IA générative sur l'appareil (Gemini Nano via AICore) : aucun appel réseau, tout reste sur le téléphone.
    implementation("com.google.mlkit:genai-prompt:1.0.0")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core:1.7.8")
    // Icônes de catégories (R8 ne garde que celles utilisées).
    implementation("androidx.compose.material:material-icons-extended:1.7.8")
    implementation("androidx.compose.ui:ui-tooling-preview")
    debugImplementation("androidx.compose.ui:ui-tooling")

    implementation("androidx.core:core-ktx:1.20.0")
    implementation("androidx.activity:activity-compose:1.13.1")
    implementation("androidx.fragment:fragment-ktx:1.9.2")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.1")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.11.1")

    // Base de données chiffrée
    implementation("androidx.room:room-runtime:2.8.5")
    implementation("androidx.room:room-ktx:2.8.5")
    ksp("androidx.room:room-compiler:2.8.5")
    // @aar coupe les dépendances transitives : androidx.sqlite doit être déclaré à la main.
    implementation("net.zetetic:sqlcipher-android:4.22.0@aar")
    implementation("androidx.sqlite:sqlite-ktx:2.7.0")

    implementation("androidx.biometric:biometric:1.4.0")
    implementation("androidx.work:work-runtime-ktx:2.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.13.0")

    testImplementation("junit:junit:4.13.2")
    // Rendu des écrans en image, sans téléphone (Robolectric + Roborazzi) : lancé seulement avec -Pscreens=true.
    // Lecture des relevés PDF (texte uniquement, sur le téléphone).
    implementation("com.tom-roush:pdfbox-android:2.0.27.0")
    testImplementation("org.robolectric:robolectric:4.18.1")
    // Même moteur que pdfbox-android, pour vérifier la lecture des relevés PDF sur ordinateur.
    testImplementation("org.apache.pdfbox:pdfbox:2.0.32")
    testImplementation("io.github.takahirom.roborazzi:roborazzi:1.82.0")
    testImplementation("io.github.takahirom.roborazzi:roborazzi-compose:1.82.0")
    testImplementation(composeBom)
    testImplementation("androidx.compose.ui:ui-test-junit4")
    testImplementation("androidx.room:room-testing:2.8.5")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}

tasks.withType<Test>().configureEach {
    systemProperty("screens", (project.findProperty("screens") ?: "false").toString())
    systemProperty("screens.dark", (project.findProperty("dark") ?: "false").toString())
    systemProperty("roborazzi.test.record", "true")
    systemProperty("robolectric.graphicsMode", "NATIVE")
    // Dépôt de téléchargement du système Android simulé (miroir possible en local : -ProbolectricRepo=…).
    project.findProperty("robolectricRepo")?.let { systemProperty("robolectric.dependency.repo.url", it.toString()) }
    maxHeapSize = "2g"
}
