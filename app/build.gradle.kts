plugins { id("com.android.application") }

android {
    namespace = "vn.custom.sysui"
    compileSdk = 34
    defaultConfig {
        applicationId = "vn.custom.sysui"
        minSdk = 34
        targetSdk = 34
        versionCode = System.getenv("GITHUB_RUN_NUMBER")?.toInt() ?: 1
        versionName = "v4"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")
}
