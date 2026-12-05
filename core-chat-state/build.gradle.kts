import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// =============================================================================
// :core-chat-state — 对话页的**运行状态层**（ChatViewModel + 会话操作/压缩/历史映射）
//
// W95 结构专波从 :feature-chat 拆出（G10 行数闸门：feature-chat 3517/3520 余 3 ⇒ 拆分而非调大上限）。
// 与 W66 的 :core-chat 分工：
//   · :core-chat       = 纯状态模型与事件归约（无 ViewModel、无 Android Context）；
//   · :core-chat-state = 运行编排状态（ViewModel + ConversationOps + 手动压缩 + 历史映射），
//     依赖 :core-data（AppContainer）与 :core-agent-loop（AgentRunner 门面）。
// 依赖方向单向：core-chat / core-data / core-agent-loop → core-chat-state → feature-chat。
//
// 包名**保留** `feature.chat`：拆的是构建边界，不是 API 面；UI 侧 import 零改动。
// =============================================================================

plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "com.rickeal.liquidharness.feature.chat.state"

    compileSdk {
        version = release(36)
    }

    defaultConfig {
        minSdk {
            version = release(31)
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    api(project(":core-model"))
    api(project(":core-chat"))
    api(project(":core-data"))
    api(project(":core-agent"))
    api(project(":core-agent-loop"))
    implementation(project(":core-log"))

    implementation(libs.androidx.lifecycle.viewmodel.ktx)
    implementation(libs.kotlinx.coroutines.android)

    testImplementation(libs.junit)
    testImplementation(libs.kotlin.test)
}
