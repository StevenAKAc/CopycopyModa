import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
}

// Release signing is loaded from an untracked keystore.properties so that neither the
// keystore nor its password can ever end up in git.
val keystorePropertiesFile = rootProject.file("keystore.properties")
val keystoreProperties = Properties().apply {
    if (keystorePropertiesFile.exists()) {
        keystorePropertiesFile.inputStream().use { load(it) }
    }
}
val hasReleaseKeystore = keystorePropertiesFile.exists()

// 墨水屏包：`./gradlew assembleRelease -Peink=true`。
// 用独立 applicationId（.eink）与普通包共存，界面默认进入墨水屏模式。
val einkBuild = (project.findProperty("eink") as String?)?.toBoolean() == true

// ===== 全局版本声明（6 位 versionCode）=====
// 规则：versionCode = 主版本 × 100000 + 次版本 × 100 + 修订版本。
// 次版本与修订版本各占两位十进制切片，按普通十进制加法自然进位：
//   1.6.7 → 100607，1.6.8 → 100608，1.6.9 → 100609，1.6.15 → 100615，1.6.99 → 100699，1.7.0 → 100700。
// 包名与签名密钥保持不变时，同一 versionCode / 更高 versionCode 均可直接覆盖安装（不降级即可）。
val appVersionMajor = 1
val appVersionMinor = 6
val appVersionPatch = 9
val appVersionName = "$appVersionMajor.$appVersionMinor.$appVersionPatch"
val appVersionCode = appVersionMajor * 100_000 + appVersionMinor * 100 + appVersionPatch

android {
    namespace = "com.purecopy.reader"
    compileSdk = 35

    defaultConfig {
        // Fork 自己的包名（原版为 com.purecopy.reader），避免与官方版签名/数据冲突
        applicationId = if (einkBuild) "com.stevenakac.copycopymoda.eink" else "com.stevenakac.copycopymoda"
        minSdk = 26
        targetSdk = 35
        versionCode = appVersionCode
        versionName = appVersionName

        vectorDrawables {
            useSupportLibrary = true
        }
        manifestPlaceholders["appLabel"] = if (einkBuild) "CopycopyModa 墨水屏" else "CopycopyModa"
        // 启动入口图标默认值：普通包用彩色入口，墨水屏包用黑白入口；运行时还会随「墨水屏模式」切换
        manifestPlaceholders["launcherColorEnabled"] = (!einkBuild).toString()
        manifestPlaceholders["launcherEinkEnabled"] = einkBuild.toString()
        buildConfigField("boolean", "EINK_VARIANT", einkBuild.toString())
        // Identifies the variant's own data namespace. Used to keep cloud backups of the
        // different builds apart; local data is already isolated by the package name.
        buildConfigField("String", "BUILD_TAG", "\"_moda\"")
        // 备份文件名后缀：release 不额外加尾巴（前缀已是项目全名），debug 用 _debug 区分
        buildConfigField("String", "BACKUP_SUFFIX", "\"\"")
    }

    signingConfigs {
        if (hasReleaseKeystore) {
            create("release") {
                storeFile = file(keystoreProperties.getProperty("storeFile"))
                storePassword = keystoreProperties.getProperty("storePassword")
                keyAlias = keystoreProperties.getProperty("keyAlias")
                keyPassword = keystoreProperties.getProperty("keyPassword")
                enableV1Signing = true
                enableV2Signing = true
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            if (hasReleaseKeystore) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
        debug {
            // 与 release 同版本号（1.1.0），仅包名加 .debug 以便同机共存
            applicationIdSuffix = ".debug"
            manifestPlaceholders["appLabel"] = "CopycopyModa Debug"
            buildConfigField("String", "BUILD_TAG", "\"_moda_debug\"")
            buildConfigField("String", "BACKUP_SUFFIX", "\"_debug\"")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    /**
     * 安装包命名统一为「软件名-v版本号-类型.apk」，
     * 方便在多个版本/变体并存时一眼区分，也便于脚本按文件名装机。
     */
    applicationVariants.all {
        val variantName = name
        outputs.all {
            val output = this as com.android.build.gradle.internal.api.BaseVariantOutputImpl
            output.outputFileName = if (einkBuild) {
                "CopycopyModa-v${versionName}-eink" +
                    if (variantName.contains("debug", true)) "-debug.apk" else ".apk"
            } else {
                "CopycopyModa-v${versionName}-$variantName.apk"
            }
        }
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
            // kotlinx-coroutines 的调试探针资源，正式包不需要
            excludes += "DebugProbesKt.bin"
        }
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.androidx.navigation.compose)

    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    implementation(libs.androidx.hilt.navigation.compose)
    implementation(libs.androidx.hilt.work)
    ksp(libs.androidx.hilt.compiler)

    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)

    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.work.runtime.ktx)

    implementation(libs.okhttp)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)

    implementation(libs.coil.compose)
    implementation(libs.coil.network.okhttp)


    testImplementation(libs.junit)
}
