plugins {
    `maven-publish`
    alias(libs.plugins.android.library)
}

android {
    publishing { singleVariant("release") }
    namespace = "com.jdcr.jdcrsherpa"
    compileSdk { version = release(37) { minorApiLevel = 1 } }

    defaultConfig {
        minSdk = 24

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        consumerProguardFiles("consumer-rules.pro")
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }

}

dependencies {
    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)

    api(project(":audio-core"))
    // 旧宿主通过 jdcrsherpa 直接使用录音器。只传入 PCM 的宿主可排除此依赖。
    api(project(":jdcraudiorecord"))
    implementation(files("libs/sherpa-onnx-java-1.13.2.jar"))
}

afterEvaluate {
    publishing.publications.create<MavenPublication>("release") {
        from(components["release"])
        groupId = providers.gradleProperty("group").getOrElse("com.github.jdcr")
        version = providers.gradleProperty("version").getOrElse("1.0.0-SNAPSHOT")
    }
}
