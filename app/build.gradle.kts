plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.juanlu.leaptv"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.juanlu.leaptv"
        minSdk = 24
        targetSdk = 35
        versionCode = 37
        versionName = "1.6.2"
        // Solo procesadores ARM (coches, móviles y tablets actuales): así el reproductor VLC no dispara el tamaño
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
    }

    // La clave de firma NO está en el repositorio: GitHub Actions la crea desde los secretos
    // LEAPTV_KEYSTORE_B64 y LEAPTV_KEYSTORE_PASSWORD.
    val keystore = file("leaptv.jks")
    val keystorePassword = System.getenv("LEAPTV_KEYSTORE_PASSWORD")
    signingConfigs {
        if (keystore.exists() && !keystorePassword.isNullOrEmpty()) {
            create("leaptv") {
                storeFile = keystore
                storePassword = keystorePassword
                keyAlias = "leaptv"
                keyPassword = keystorePassword
            }
        }
    }

    // Librerías nativas comprimidas dentro de la APK: VLC pasa de ~80 MB a la mitad en la descarga
    packaging {
        jniLibs { useLegacyPackaging = true }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.findByName("leaptv")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    lint {
        abortOnError = false
        checkReleaseBuilds = false
    }
    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    val media3 = "1.5.1"
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.recyclerview:recyclerview:1.3.2")
    implementation("androidx.media3:media3-exoplayer:$media3")
    implementation("androidx.media3:media3-exoplayer-hls:$media3")
    implementation("androidx.media3:media3-ui:$media3")
    implementation("androidx.media3:media3-datasource:$media3")
    implementation("io.coil-kt:coil:2.7.0")
    // Decodificador de audio propio (AC3, E-AC3, DTS…) para películas que el coche no sabe reproducir
    implementation("org.jellyfin.media3:media3-ffmpeg-decoder:1.5.0+1")
    // Reproductor VLC para la TV en directo (canales de emisión que con el normal van acelerados)
    implementation("org.videolan.android:libvlc-all:3.6.5")
}
