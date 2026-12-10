plugins {
  alias(libs.plugins.android.library)
}

android {
  namespace = "com.orbitcontrol.shared.utils"
  compileSdk { version = release(36) { minorApiLevel = 1 } }

  defaultConfig {
    minSdk = 24
  }

  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_11
    targetCompatibility = JavaVersion.VERSION_11
  }
}

dependencies {
  api(project(":shared:shared-models"))
  implementation(libs.androidx.core.ktx)
  testImplementation(libs.junit)
  testImplementation(libs.robolectric)
  testImplementation(libs.androidx.core)
}
