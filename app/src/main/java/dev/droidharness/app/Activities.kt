package dev.droidharness.app

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge

/**
 * 三个界面都是 Compose 的宿主。公共的东西只有两件：
 * 应用外观偏好（深浅/强调色/圆角…）与 edge-to-edge 的系统栏样式。
 */
private fun ComponentActivity.applyAppearance(): Appearance {
    val appearance = Appearance(this)
    applyNightMode(this, appearance.nightMode)
    val night = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
        Configuration.UI_MODE_NIGHT_YES
    val barStyle = if (night) {
        SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
    } else {
        SystemBarStyle.light(
            android.graphics.Color.TRANSPARENT,
            android.graphics.Color.TRANSPARENT,
        )
    }
    enableEdgeToEdge(statusBarStyle = barStyle, navigationBarStyle = barStyle)
    return appearance
}

/** 主界面：对话。 */
class ChatActivity : ComponentActivity() {

    private lateinit var appearance: Appearance
    private lateinit var controller: ChatController

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        appearance = applyAppearance()
        // 先把随包的 .dph 插件展开到私有目录，ChatController 才能看到它们
        Plugins.installBundled(this)
        controller = ChatController(this, appearance)
        setContent {
            DhTheme(appearance) {
                ChatScreen(
                    activity = this,
                    appearance = appearance,
                    controller = controller,
                    onOpenSettings = {
                        startActivity(Intent(this, SettingsActivity::class.java))
                    },
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // 设置里可能换了模型、名字或外观，回来重新读一遍
        appearance.reload()
        controller.refreshIdentity()
        controller.refreshPlugins()
    }
}

/** 设置。 */
class SettingsActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val appearance = applyAppearance()
        setContent {
            DhTheme(appearance) {
                SettingsScreen(this, appearance, onClose = { finish() })
            }
        }
    }
}

/** 运行时状态。 */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val appearance = applyAppearance()
        setContent {
            DhTheme(appearance) {
                StatusScreen(this, onBack = { finish() })
            }
        }
    }

    companion object {
        fun start(context: Context) {
            context.startActivity(Intent(context, MainActivity::class.java))
        }
    }
}
