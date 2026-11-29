plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.compose.compiler)
  alias(libs.plugins.kotlin.serialization)
}

android {
  namespace = "com.newanty.intentanalyzer"
  compileSdk = 36
  defaultConfig {
    applicationId = "com.newanty.intentanalyzer"
    minSdk = 26
    targetSdk = 35
    versionCode = 1
    versionName = "1.0"
  }

  androidResources {
    noCompress += listOf("bin")
  }

  buildTypes {
    release {
      isMinifyEnabled = false
      proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
    }
  }
  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
  }
  testOptions {
    unitTests {
      isIncludeAndroidResources = true
      isReturnDefaultValues = true
    }
  }
  buildFeatures {
    compose = true
    aidl = false
    buildConfig = false
    shaders = false
  }

  packaging {
    resources {
      excludes += "/META-INF/{AL2.0,LGPL2.1}"
    }
  }
}

kotlin {
  jvmToolchain(17)
}

// FoldLayoutSmokeTest(4:3 폴드/커버 화면 렌더링 스모크 테스트)는 Robolectric이 필요해
// `./gradlew testDebugUnitTest -PfoldSmoke` 로 실행할 때만 포함한다. (일반 빌드에서는 제외)
tasks.withType<Test>().configureEach {
  if (project.hasProperty("foldSmoke")) {
    val sandboxTmp = file("/workspace/toolchain/tmp")
    if (sandboxTmp.isDirectory) {
      // 이 샌드박스: user.home/java.io.tmpdir가 쓰기 불가라 Robolectric 캐시용 경로 보정
      systemProperty("user.home", sandboxTmp.parentFile.absolutePath)
      systemProperty("java.io.tmpdir", sandboxTmp.absolutePath)
      systemProperty("foldShotDir", file("/workspace/downloads").absolutePath)
    } else {
      systemProperty("foldShotDir", layout.buildDirectory.dir("fold-shots").get().asFile.absolutePath)
    }
  } else {
    exclude("**/FoldLayoutSmokeTest*")
  }
}

dependencies {
  val composeBom = platform(libs.androidx.compose.bom)
  implementation(composeBom)
  androidTestImplementation(composeBom)

  // Core Android dependencies
  implementation(libs.androidx.core.ktx)
  implementation(libs.androidx.lifecycle.runtime.ktx)
  implementation(libs.androidx.activity.compose)

  // Arch Components
  implementation(libs.androidx.lifecycle.runtime.compose)
  implementation(libs.androidx.lifecycle.viewmodel.compose)

  // Compose
  implementation(libs.androidx.compose.ui)
  implementation(libs.androidx.compose.ui.tooling.preview)
  implementation(libs.androidx.compose.material3)
  // Tooling
  debugImplementation(libs.androidx.compose.ui.tooling)
  // Instrumented tests
  androidTestImplementation(libs.androidx.compose.ui.test.junit4)
  debugImplementation(libs.androidx.compose.ui.test.manifest)

  // Local tests: jUnit, coroutines, Android runner
  testImplementation(libs.junit)
  testImplementation(libs.kotlinx.coroutines.test)
  // JVM 단위 테스트에서 실제 org.json 동작(모델 저장/재로딩 검증)을 사용하기 위한 구현체
  testImplementation("org.json:json:20240303")
  // 4:3 폴드 레이아웃 렌더링 확인용(Robolectric + Compose UI test)
  testImplementation("org.robolectric:robolectric:4.14.1")
  testImplementation(libs.androidx.compose.ui.test.junit4)
  testImplementation(libs.androidx.test.core)
  testImplementation(libs.androidx.test.ext.junit)

  // Instrumented tests: jUnit rules and runners
  androidTestImplementation(libs.androidx.test.core)
  androidTestImplementation(libs.androidx.test.ext.junit)
  androidTestImplementation(libs.androidx.test.runner)
  androidTestImplementation(libs.androidx.test.espresso.core)

  // Navigation
  implementation(libs.androidx.navigation3.ui)
  implementation(libs.androidx.navigation3.runtime)
  implementation(libs.androidx.lifecycle.viewmodel.navigation3)
}
