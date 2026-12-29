import java.util.Properties

plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.compose.compiler)
  alias(libs.plugins.kotlin.serialization)
}

// Release signing comes from local.properties (never committed):
//   keryx.keystore=/absolute/path/to/release.keystore
//   keryx.keystore.password=…
//   keryx.key.alias=…
//   keryx.key.password=…
// Absent those, release builds fall back to the debug keystore (sideload/dev convenience).
val localProps = Properties().apply {
    val f = rootProject.file("local.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
val releaseKeystorePath: String? = localProps.getProperty("keryx.keystore")

android {
    namespace = "chat.keryx.app"
    compileSdk = 37
    defaultConfig {
        applicationId = "chat.keryx.app"
        // 26, not 24: the app uses java.time and named regex groups, both of which exist only
        // from O. Below it they are not degraded features, they are NoClassDefFoundError and
        // NoSuchMethodError at the call site — green tests, dead app. Lowering this again means
        // taking core-library desugaring AND rewriting the named groups, which desugaring does
        // not cover.
        minSdk = 26
        targetSdk = 36
        versionCode = 224
        versionName = "3.2.1"
        // The on-device canary (app/src/androidTest) runs on this; without it `connectedCheck`
        // finds no instrumentation and reports green having run nothing.
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        if (releaseKeystorePath != null) {
            create("release") {
                storeFile = file(releaseKeystorePath)
                storePassword = localProps.getProperty("keryx.keystore.password")
                keyAlias = localProps.getProperty("keryx.key.alias")
                keyPassword = localProps.getProperty("keryx.key.password")
            }
        }
    }

    buildTypes {
        debug {
            // The on-device canary installs this variant. Suffixed so a test run can never
            // replace the app in your pocket: chat.keryx.app.debug sits beside chat.keryx.app.
            // The FileProvider authority is already ${applicationId}-derived, so the two
            // coexist without INSTALL_FAILED_CONFLICTING_PROVIDER.
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
        release {
            // R8 ON as of 1.19.0 — an isolated commit so it reverts alone if the on-device smoke
            // checklist (login/sync/media/streaming/notifications/hub) finds a keep-rule gap.
            // Keep build/outputs/mapping/release/mapping.txt per release to deobfuscate CrashLog.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = if (releaseKeystorePath != null) signingConfigs.getByName("release")
                else signingConfigs.getByName("debug")
        }
        // 3.0 perf: the release build made profileable (src/benchmark/AndroidManifest.xml) and
        // carrying composition tracing, so a Perfetto trace names the composables that ran. Same
        // applicationId and signing as release: it installs over a logged-in release build on a
        // test device and keeps the login. Never shipped; ship.sh --release still builds release.
        create("benchmark") {
            initWith(getByName("release"))
            matchingFallbacks += listOf("release")
        }
        // The Baseline Profile is recorded on this one (tools/baseline_profile.sh): benchmark
        // without R8, so the recorded rules carry source names. R8 maps them onto the release
        // build's obfuscated names itself; rules recorded from a minified build would match
        // nothing. Never shipped.
        create("profileGen") {
            initWith(getByName("benchmark"))
            isMinifyEnabled = false
            isShrinkResources = false
            matchingFallbacks += listOf("release")
        }
    }
    // profileGen is profileable like benchmark: the same one-line manifest.
    sourceSets.getByName("profileGen").manifest.srcFile("src/benchmark/AndroidManifest.xml")
    compileOptions {
        // 21 since 2.17: the markdown renderer (0.40+) and highlights 1.1 ship Java 21 bytecode,
        // and the JVM unit tests load them.
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }
    // Writes the locales_config the system reads for Settings › Apps › Keryx › Language,
    // from the values-<locale> folders; res/resources.properties names English as the default.
    androidResources {
        generateLocaleConfig = true
        // Only the languages Keryx speaks: libraries ship ~80 more, which cost space and would
        // leave their dialogs translated where ours are not. Keep in step with KeryxLocale.SUPPORTED.
        localeFilters += listOf(
            "en", "es", "fr", "de", "it", "pt-rBR", "pt-rPT", "nl", "pl", "ru", "uk", "tr",
            "ar", "he", "iw", "hi", "bn", "id", "in", "vi", "th", "ja", "ko", "zh-rCN", "zh-rTW",
            "sv", "da", "nb", "fi", "cs", "el", "ro", "hu",
        )
    }

    buildFeatures {
      compose = true
      aidl = false
      buildConfig = true
      shaders = false
    }

    packaging {
      resources {
        excludes += "/META-INF/{AL2.0,LGPL2.1}"
      }
    }
}

kotlin {
    jvmToolchain(21)
}

// Compose stability (3.0 perf §1). The core KMP module isn't run through the Compose compiler, so
// it can't see that core.model classes are immutable, and every Message/BotProfile/ToolCall
// parameter was compared by identity: a row whose data didn't change still recomposed while a
// turn streamed. The file declares them stable; ModelStabilityContractTest keeps that true.
composeCompiler {
    stabilityConfigurationFiles.add(layout.projectDirectory.file("compose_stability.conf"))
}

// Compose stability reports (2.19, perf groundwork): which composables skip, which classes the
// compiler can't prove stable. Opt-in, so everyday builds don't pay for it:
//   ./gradlew :app:compileReleaseKotlin -Pkeryx.composeReports
// Output: app/build/compose_compiler/ — summarised in docs/PERF-BASELINE.md.
if (providers.gradleProperty("keryx.composeReports").isPresent) {
    composeCompiler {
        reportsDestination = layout.buildDirectory.dir("compose_compiler")
        metricsDestination = layout.buildDirectory.dir("compose_compiler")
    }
}

dependencies {
  val composeBom = platform(libs.androidx.compose.bom)
  implementation(project(":core"))
  implementation(composeBom)
  androidTestImplementation(composeBom)

  // Core Android dependencies
  implementation(libs.androidx.core.ktx)
  implementation(libs.androidx.lifecycle.runtime.ktx)
  // Installs library-shipped baseline profiles (Compose ships one) so cold-start/first-scroll
  // hot paths are AOT-compiled instead of interpreted until JIT catches up.
  implementation("androidx.profileinstaller:profileinstaller:1.4.1")
  implementation(libs.androidx.activity.compose)
  // Runs a script before a page's own, in every frame (the page viewer's fence).
  implementation(libs.androidx.webkit)
  implementation("androidx.biometric:biometric:1.1.0")
  implementation("androidx.fragment:fragment-ktx:1.8.5")  // biometric 1.1.0 pins 1.2.x; ActivityResult needs ≥1.3

  // Arch Components
  implementation(libs.androidx.lifecycle.runtime.compose)
  implementation(libs.androidx.lifecycle.viewmodel.compose)

  // Compose
  implementation(libs.androidx.compose.ui)
  implementation(libs.androidx.compose.ui.tooling.preview)
  // Composition tracing: names composables inside perfetto traces (debug only — release
  // builds carry no tracing runtime).
  debugImplementation("androidx.compose.runtime:runtime-tracing")
  add("benchmarkImplementation", "androidx.compose.runtime:runtime-tracing")
  // The native half of androidx.tracing.perfetto, which runtime-tracing doesn't bundle; without it
  // the TracingReceiver answers "dlopen failed" and the trace has no composable names. Keep the
  // version equal to the tracing-perfetto that runtime-tracing resolves (the receiver checks).
  add("benchmarkImplementation", "androidx.tracing:tracing-perfetto-binary:1.0.1")
  debugImplementation("androidx.tracing:tracing-perfetto-binary:1.0.0")
  implementation(libs.androidx.compose.material3)
  implementation(libs.androidx.material.icons.extended)
  // Inline video playback (media3/ExoPlayer)
  implementation(libs.androidx.media3.exoplayer)
  implementation(libs.androidx.media3.ui)
  // Music the agent sends: background playback + lock-screen controls (3.1)
  implementation(libs.androidx.media3.session)
  // Tooling
  debugImplementation(libs.androidx.compose.ui.tooling)
  // Instrumented tests
  androidTestImplementation(libs.androidx.compose.ui.test.junit4)
  debugImplementation(libs.androidx.compose.ui.test.manifest)

  // Local tests: jUnit, coroutines, Android runner
  testImplementation(libs.junit)
  testImplementation(libs.kotlinx.coroutines.test)
  implementation(libs.kotlinx.coroutines.core)
  implementation(libs.kotlinx.coroutines.android)
  // Mission alerts: the 15-min background check survives process death and respects Doze.
  implementation(libs.androidx.work.runtime)
  // Real background push for normal messages (UnifiedPush distributor -> PushService wake).
  implementation(libs.unifiedpush.connector)
  // Pairing by QR (3.0): CameraX frames, decoded by ZXing on the phone. No Google Play services:
  // Keryx stays usable on de-Googled phones and in F-Droid-style builds.
  implementation(libs.androidx.camera.camera2)
  implementation(libs.androidx.camera.lifecycle)
  implementation(libs.androidx.camera.view)
  implementation(libs.zxing.core)
  // The home-screen widget (2.13): Glance draws it as RemoteViews from a composable; material3
  // is only the day/night colour bridge, so the widget wears the app's own tokens.
  implementation(libs.androidx.glance.appwidget)
  implementation(libs.androidx.glance.material3)

  // Instrumented tests: jUnit rules and runners
  androidTestImplementation(libs.androidx.test.core)
  androidTestImplementation(libs.androidx.test.ext.junit)
  androidTestImplementation(libs.androidx.test.runner)
  androidTestImplementation(libs.androidx.test.espresso.core)
  // The accessibility pass (3.0): ATF over Compose screens, A11yCanaryTest.
  androidTestImplementation(libs.androidx.compose.ui.test.junit4.accessibility)

  // Matrix SDK (Trixnity) — client + Android Room persistence + media store
  implementation(libs.trixnity.client)
  implementation(libs.trixnity.client.repository.room)
  implementation(libs.trixnity.client.media.okio)
  implementation(libs.ktor.client.okhttp)
  implementation(libs.androidx.sqlite.bundled)
  implementation(libs.markdown.renderer.m3)
  // 2.6.2 renderer parity: syntax-highlighted code fences (the `highlights` tokenizer, driven
  // by CodeHighlighting — NOT the renderer's code module, whose composable nests a second
  // horizontalScroll inside ours and crashes) and inline images (coil3).
  implementation(libs.highlights)
  implementation(libs.markdown.renderer.coil3)
  implementation(libs.coil3.compose)
  implementation(libs.coil3.network.okhttp)
  // Animated GIF/WebP for the markdown renderer's inline `![](…)` images; the MEDIA:
  // bubble path animates through the platform decoder in MessageMedia, not through coil.
  implementation(libs.coil3.gif)
  // ```svg fences the agent draws (2.17); AndroidSVG renders, it never runs scripts.
  implementation(libs.coil3.svg)

  // Room (Removed - Migrating to Matrix Server)

  // OkHttp & SSE
  implementation(libs.okhttp)
  implementation(libs.okhttp.sse)

  // Serialization
  implementation(libs.kotlinx.serialization.json)
}
