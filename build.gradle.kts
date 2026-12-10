// Top-level build file where you can add configuration options common to all sub-projects/modules.
plugins {
  alias(libs.plugins.android.application) apply false
  alias(libs.plugins.android.library) apply false
  alias(libs.plugins.kotlin.compose) apply false
  alias(libs.plugins.kotlin.serialization) apply false
  alias(libs.plugins.google.devtools.ksp) apply false
  alias(libs.plugins.secrets) apply false
  alias(libs.plugins.google.services) apply false
}

tasks.register<Copy>("exportOrbitMasterApks") {
  dependsOn(":apps:orbit-master:assembleDebug", ":apps:orbit-master:assembleRelease")
  from(layout.projectDirectory.dir("apps/orbit-master/build/outputs/apk/debug")) {
    include("*.apk")
    rename { "ORBIT-MASTER-debug.apk" }
  }
  from(layout.projectDirectory.dir("apps/orbit-master/build/outputs/apk/release")) {
    include("*.apk")
    rename { "ORBIT-MASTER.apk" }
  }
  into(layout.projectDirectory.dir("release"))
}

tasks.register<Copy>("exportOrbitNodeApks") {
  dependsOn(":apps:orbit-node:assembleDebug", ":apps:orbit-node:assembleRelease")
  from(layout.projectDirectory.dir("apps/orbit-node/build/outputs/apk/debug")) {
    include("*.apk")
    rename { "ORBIT-NODE-debug.apk" }
  }
  from(layout.projectDirectory.dir("apps/orbit-node/build/outputs/apk/release")) {
    include("*.apk")
    rename { "ORBIT-NODE.apk" }
  }
  into(layout.projectDirectory.dir("release"))
}

tasks.register("buildOrbitApks") {
  group = "orbit"
  description = "Builds Debug and Release APKs for ORBIT MASTER and ORBIT NODE into release/"
  dependsOn("exportOrbitMasterApks", "exportOrbitNodeApks")
}

subprojects {
  tasks.withType<Test>().configureEach {
    val cachedSdkDir = file("/home/appuser/.m2/repository/org/robolectric/android-all-instrumented/16-robolectric-13921718-i7")
    if (cachedSdkDir.exists()) {
      systemProperty("user.home", "/home/appuser")
      systemProperty("robolectric.offline", "true")
      systemProperty("robolectric.dependency.dir", cachedSdkDir.absolutePath)
    }
  }
}
