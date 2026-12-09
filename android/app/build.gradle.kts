import java.net.URI

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

// Variante explícita de debug. O APK local tem armazenamento e ID próprios.
val localDemo = providers.gradleProperty("fluiaLocalDemo").orNull == "true"
val monitorCheck = providers.gradleProperty("fluiaMonitorCheck").orNull == "true"
require(!monitorCheck || localDemo) { "fluiaMonitorCheck requer fluiaLocalDemo=true." }

// Configuração de build, nunca credenciais. O padrão preserva o emulador local.
val chatEndpoint = providers.gradleProperty("fluiaChatUrl")
    .getOrElse("http://10.0.2.2:8765/chat")
val chatUri = URI(chatEndpoint)
require(chatUri.host != null && chatUri.userInfo == null &&
    chatUri.rawQuery == null && chatUri.rawFragment == null &&
    chatEndpoint.none { it == '\"' || it == '\\' || it.isWhitespace() } &&
    (chatUri.scheme == "https" || chatEndpoint == "http://10.0.2.2:8765/chat")) {
    "fluiaChatUrl deve ser HTTPS sem credenciais/query/fragmento, ou o endpoint padrão do emulador."
}

// Firebase Auth é opcional: só ativa com google-services.json local (gitignored).
val firebaseAuthEnabled = !localDemo && file("google-services.json").exists()
if (firebaseAuthEnabled) {
    apply(plugin = "com.google.gms.google-services")
}

// CI reutiliza a assinatura de homologação; não altera o debug local por padrão.
val ciKeystorePath = providers.environmentVariable("FLUIA_CI_KEYSTORE_PATH").orNull
val ciVersionCode = providers.gradleProperty("fluiaVersionCode").orNull?.let {
    it.toIntOrNull()?.also { value -> require(value in 1..2_100_000_000) }
        ?: error("fluiaVersionCode deve ser inteiro positivo")
}

android {
    namespace = "com.fluia.fluiagent"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "com.fluia.fluiagent"
        buildConfigField("boolean", "LOCAL_DEMO", "$localDemo")
        buildConfigField("boolean", "LOCAL_MONITOR_CHECK", "$monitorCheck")
        buildConfigField("int", "LOCAL_DEMO_PORT", if (monitorCheck) "18766" else "8766")
        manifestPlaceholders["fluiaAppLabel"] = when {
            monitorCheck -> "FluIA Monitor Teste"
            localDemo -> "FluIA Local"
            else -> "@string/app_name"
        }
        manifestPlaceholders["fluiaMonitorEnabled"] = localDemo.toString()
        manifestPlaceholders["fluiaAllowBackup"] = (!localDemo).toString()
        manifestPlaceholders["fluiaNetworkConfig"] =
            if (localDemo) "@xml/android_local_network" else "@xml/local_chat_network"
        buildConfigField("String", "CHAT_URL", "\"$chatEndpoint\"")
        buildConfigField("boolean", "FIREBASE_AUTH_ENABLED", "$firebaseAuthEnabled")
        minSdk = 26
        targetSdk = 37
        versionCode = ciVersionCode ?: 2
        versionName = providers.gradleProperty("fluiaVersionName").getOrElse("1.1")

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    if (ciKeystorePath != null) {
        signingConfigs.getByName("debug") {
            storeFile = file(ciKeystorePath)
            storePassword = providers.environmentVariable("FLUIA_KEYSTORE_PASSWORD").get()
            keyAlias = providers.environmentVariable("FLUIA_KEY_ALIAS").get()
            keyPassword = providers.environmentVariable("FLUIA_KEY_PASSWORD").get()
        }
    }

    buildTypes {
        debug {
            if (localDemo) applicationIdSuffix = if (monitorCheck) ".local.monitorcheck" else ".local"
        }
        release {
            optimization {
                enable = true
                packageScope = setOf("androidx.**", "kotlin.**", "kotlinx.**")
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    // AGP 9 + Kotlin embutido: fontes .kt entram via source set kotlin, não java.
    if (firebaseAuthEnabled) {
        sourceSets.named("main") {
            kotlin.srcDir("src/firebaseEnabled/kotlin")
        }
    }
}

androidComponents {
    beforeVariants(selector().withBuildType("release")) { variant ->
        if (localDemo) variant.enable = false
    }
}

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    // ViewModel mantém a consulta durante rotação; sua coroutine executa a leitura em IO.
    implementation(libs.androidx.lifecycle.viewmodel.ktx)
    if (firebaseAuthEnabled) {
        implementation(platform(libs.firebase.bom))
        implementation(libs.firebase.auth)
        implementation(libs.kotlinx.coroutines.play.services)
    }
    testImplementation(libs.junit)
    // Permite controlar o tempo e os dispatchers nos testes locais, sem emulador.
    testImplementation(libs.kotlinx.coroutines.test)
    // A API org.json já existe no Android; nos testes JVM usamos a implementação
    // real para verificar escaping, null e números, em vez dos stubs do SDK.
    testImplementation(libs.json)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    debugImplementation(libs.androidx.compose.ui.tooling)
}
