plugins {
  id("com.android.application")
  id("org.jetbrains.kotlin.android")
  id("org.jetbrains.kotlin.plugin.compose")
  id("org.jetbrains.kotlin.plugin.serialization")
}

android {
  namespace = "ai.openclaw.androidclaw"
  compileSdk = 36

  defaultConfig {
    applicationId = "ai.openclaw.androidclaw"
    minSdk = 31
    targetSdk = 36
    versionCode = 1
    versionName = "0.1.0"

    ndk {
      abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64")
    }

    externalNativeBuild {
      cmake {
        arguments("-DANDROID_STL=c++_shared")
      }
    }
  }

  buildTypes {
    release {
      isMinifyEnabled = false
    }
  }

  buildFeatures {
    compose = true
    buildConfig = true
  }

  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
  }

  externalNativeBuild {
    cmake {
      path = file("src/main/cpp/CMakeLists.txt")
      version = "3.22.1"
    }
  }

  sourceSets {
    getByName("main") {
      jniLibs.srcDirs("libnode/bin/")
    }
  }

  packaging {
    resources {
      excludes += "/META-INF/{AL2.0,LGPL2.1}"
    }
  }
}

kotlin {
  compilerOptions {
    jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
  }
}

tasks.register<Exec>("bundleGateway") {
  workingDir = rootProject.projectDir
  commandLine("node", "scripts/bundle-gateway.mjs")
  // Re-run when bundle script or upstream source changes
  inputs.dir(rootProject.file("scripts"))
  inputs.dir(rootProject.file("upstream/src"))
  outputs.file("src/main/assets/nodejs-project/gateway-bundle.js")
}

tasks.register<Exec>("installNodeModules") {
  workingDir = file("src/main/assets/nodejs-project")
  commandLine("npm", "install", "--production")
  // Only run if package.json exists and node_modules is missing or outdated
  inputs.file("src/main/assets/nodejs-project/package.json")
  outputs.dir("src/main/assets/nodejs-project/node_modules")
  dependsOn("bundleGateway")
}

tasks.named("preBuild") {
  dependsOn("installNodeModules")
}

dependencies {
  val composeBom = platform("androidx.compose:compose-bom:2025.12.00")
  implementation(composeBom)

  implementation("androidx.core:core-ktx:1.17.0")
  implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.10.0")
  implementation("androidx.activity:activity-compose:1.12.2")

  implementation("androidx.compose.ui:ui")
  implementation("androidx.compose.ui:ui-tooling-preview")
  implementation("androidx.compose.material3:material3")
  implementation("androidx.compose.material:material-icons-extended")

  debugImplementation("androidx.compose.ui:ui-tooling")

  implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
  implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.9.0")

  implementation("com.squareup.okhttp3:okhttp:5.3.2")
}
