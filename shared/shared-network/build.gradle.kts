plugins {
  alias(libs.plugins.android.library)
  alias(libs.plugins.kotlin.serialization)
}

android {
  namespace = "com.orbitcontrol.shared.network"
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
  api(project(":shared:shared-security"))
  api(project(":shared:shared-utils"))
  api(libs.okhttp)
  api(libs.logging.interceptor)
  api(libs.kotlinx.coroutines.android)
  api(platform(libs.firebase.bom))
  api(libs.firebase.firestore)
  api(libs.firebase.auth)
  api(libs.androidx.credentials)
  api(libs.androidx.credentials.play.services)
  api(libs.googleid)
  implementation(libs.androidx.core.ktx)
  testImplementation(libs.junit)
  testImplementation(libs.kotlinx.coroutines.test)
}
