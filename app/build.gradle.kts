plugins { id("com.android.application"); id("org.jetbrains.kotlin.android") }

android {
    namespace="com.blvckson.flyawayindicator"
    compileSdk=34
    defaultConfig {
        applicationId="com.blvckson.flyawayindicator"
        minSdk=26
        targetSdk=28
        versionCode=1
        versionName="1.0"
        testInstrumentationRunner="androidx.test.runner.AndroidJUnitRunner"
    }
    compileOptions { sourceCompatibility=JavaVersion.VERSION_1_8; targetCompatibility=JavaVersion.VERSION_1_8 }
    kotlinOptions { jvmTarget="1.8" }

    buildFeatures { buildConfig = true }

    flavorDimensions += "edition"
    productFlavors {
        create("standard") {
            dimension = "edition"
            buildConfigField("boolean", "AUTO_CASHOUT_EDITION", "false")
        }
        create("autoCashout") {
            dimension = "edition"
            applicationIdSuffix = ".autocashout"
            versionNameSuffix = "-auto-cashout"
            buildConfigField("boolean", "AUTO_CASHOUT_EDITION", "true")
        }
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.mlkit:text-recognition:16.0.1")

    testImplementation("junit:junit:4.13.2")
    androidTestImplementation("androidx.test:core:1.6.1")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test.uiautomator:uiautomator:2.3.0")
}