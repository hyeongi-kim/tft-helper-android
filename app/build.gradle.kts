plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.tfthelper"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.tfthelper"
        minSdk = 26
        targetSdk = 34
        versionCode = 8
        versionName = "3.5"

        // ML Kit OCR 네이티브 라이브러리(~10MB × ABI)가 커서 실제 안드로이드 폰용 ARM ABI만 포함한다.
        // (x86/x86_64 에뮬레이터에서 돌려야 하면 이 필터를 지우면 된다 — APK 약 2배 커짐)
        ndk {
            abiFilters += listOf("arm64-v8a", "armeabi-v7a")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        // LayoutBinding 대신 findViewById 를 사용해 외부 의존성을 0개로 유지한다.
        viewBinding = false
    }
}

dependencies {
    // v2: Google ML Kit 한국어 Text Recognition (한국어 모델 번들 — 첫 실행 시 별도 다운로드 없음)
    // OcrTextProcessor.kt 의 MlKitOcrEngine / KoreanMlKitOcrHooks 에서 사용한다.
    implementation("com.google.mlkit:text-recognition-korean:16.0.1")
    // 그 외에는 Android 플랫폼 내장 org.json + Kotlin stdlib 만 사용한다.
    //
    // JVM 단위 테스트(v2 로직 검증): JUnit + JVM 용 org.json
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20231013")
    //
    // 2D 초상화/아이콘 템플릿 매칭(TFLite 등)은 선택적 다음 단계:
    //   implementation("org.tensorflow:tensorflow-lite:2.14.0")
    //   implementation("org.tensorflow:tensorflow-lite-support:0.4.4")
}
