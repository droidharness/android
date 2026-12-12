package dev.droidharness.app

import android.app.UiModeManager
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 设计令牌（Compose 版）。
 *
 * <p>颜色 / 圆角 / 间距 / 字号 / 头像形状全部收敛到这里，「设置 → 外观」里的档位
 * 会实时改变这些令牌，所有界面自动跟着变——页面代码里不允许再出现魔法色值和 dp。
 */

// ---------------- 偏好键（沿用老版本，升级不丢设置） ----------------

const val PREFS_UI = "ui"
const val K_NIGHT = "night_mode"
const val K_ACCENT = "accent"
const val K_RADIUS = "radius"
const val K_AVATAR_SHAPE = "avatar_shape"
const val K_TEXT_SIZE = "text_size"
const val K_REASONING_OPEN = "reasoning_open"
/** 上次打开的会话：进程被杀 / Activity 重建（换主题）后要回到它，而不是新建一个空会话。 */
const val K_LAST_CONV = "last_conversation"
const val TEXT_SIZE_DEFAULT = 14

const val NIGHT_FOLLOW = 0
const val NIGHT_LIGHT = 1
const val NIGHT_DARK = 2

const val RADIUS_SHARP = 0
const val RADIUS_SOFT = 1
const val RADIUS_DEFAULT = 2
const val RADIUS_ROUND = 3

const val SHAPE_CIRCLE = 0
const val SHAPE_ROUNDED = 1

val ACCENT_NAMES = listOf("蓝", "青", "紫", "橙", "绿")
val RADIUS_NAMES = listOf("直角", "小", "标准", "大")
val SHAPE_NAMES = listOf("圆形", "圆角方形")
val TEXT_SIZE_NAMES = listOf("小", "标准", "大")
val TEXT_SIZES = listOf(12, 14, 17)

private val ACCENT_LIGHT = listOf(
    0xFF1A73E8, 0xFF00897B, 0xFF6C4CE0, 0xFFE06C00, 0xFF2E7D32,
)
private val ACCENT_DARK = listOf(
    0xFF8AB4F8, 0xFF4DD0C4, 0xFFB9A8FF, 0xFFFFB066, 0xFF8CD48F,
)
private val RADIUS_SCALE = listOf(0f, 0.6f, 1f, 1.5f)

fun accentColor(index: Int, night: Boolean): Color {
    val palette = if (night) ACCENT_DARK else ACCENT_LIGHT
    return Color(palette[index.coerceIn(0, palette.lastIndex)])
}

/** 拿和背景对比够的字符色：浅底深字、深底浅字。 */
fun contrastOn(color: Color): Color =
    if (color.luminance() > 0.55f) Color(0xFF10161F) else Color.White

// ---------------- 令牌 ----------------

@Immutable
data class DhColors(
    val accent: Color,
    val onAccent: Color,
    val bg: Color,
    val surface: Color,
    val onBg: Color,
    val onBgMuted: Color,
    val onBgHint: Color,
    val divider: Color,
    val scrim: Color,
    val chipBg: Color,
    val chipFg: Color,
    val danger: Color,
    val bubbleUser: Color,
    val onBubbleUser: Color,
    val bubbleBot: Color,
    val onBubbleBot: Color,
    val bubbleSecondary: Color,
    val onBubbleSecondary: Color,
    val night: Boolean,
)

@Immutable
data class DhShape(
    val xs: Dp,
    val md: Dp,
    val lg: Dp,
    val roundedAvatar: Boolean,
) {
    val pill: Dp get() = 100.dp
}

@Immutable
data class DhType(
    val title: TextUnit,
    val body: TextUnit,
    val section: TextUnit,
    val caption: TextUnit,
) {
    val titleStyle @Composable get() = MaterialTheme.typography.titleMedium
}

@Immutable
data class DhTokens(
    val colors: DhColors,
    val shape: DhShape,
    val type: DhType,
    /** 间距：4 / 8 / 12 / 16 / 24 dp */
    val s1: Dp = 4.dp,
    val s2: Dp = 8.dp,
    val s3: Dp = 12.dp,
    val s4: Dp = 16.dp,
    val s5: Dp = 24.dp,
)

val LocalDh = staticCompositionLocalOf<DhTokens> {
    error("DhTheme 未提供：界面必须包在 DhTheme { } 里")
}

/** 外观偏好：读写共用一份，改了就重组。 */
class Appearance(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences(PREFS_UI, Context.MODE_PRIVATE)

    var nightMode by mutableIntStateOf(prefs.getInt(K_NIGHT, NIGHT_FOLLOW))
        private set
    var accentIndex by mutableIntStateOf(prefs.getInt(K_ACCENT, 0))
        private set
    var radiusLevel by mutableIntStateOf(prefs.getInt(K_RADIUS, RADIUS_DEFAULT))
        private set
    var avatarShapeLevel by mutableIntStateOf(prefs.getInt(K_AVATAR_SHAPE, SHAPE_CIRCLE))
        private set
    var textSizeSp by mutableIntStateOf(prefs.getInt(K_TEXT_SIZE, TEXT_SIZE_DEFAULT))
        private set
    var reasoningOpen by mutableStateOf(prefs.getBoolean(K_REASONING_OPEN, false))
        private set

    fun selectNightMode(value: Int) {
        nightMode = value
        prefs.edit().putInt(K_NIGHT, value).apply()
    }

    fun selectAccent(index: Int) {
        accentIndex = index
        prefs.edit().putInt(K_ACCENT, index).apply()
    }

    fun selectRadius(level: Int) {
        radiusLevel = level
        prefs.edit().putInt(K_RADIUS, level).apply()
    }

    fun selectAvatarShape(level: Int) {
        avatarShapeLevel = level
        prefs.edit().putInt(K_AVATAR_SHAPE, level).apply()
    }

    fun selectTextSize(sp: Int) {
        textSizeSp = sp
        prefs.edit().putInt(K_TEXT_SIZE, sp).apply()
    }

    fun selectReasoning(open: Boolean) {
        reasoningOpen = open
        prefs.edit().putBoolean(K_REASONING_OPEN, open).apply()
    }

    /** 从偏好重读一遍：跨 Activity 改过设置后回来要能看到新值。 */
    fun reload() {
        nightMode = prefs.getInt(K_NIGHT, NIGHT_FOLLOW)
        accentIndex = prefs.getInt(K_ACCENT, 0)
        radiusLevel = prefs.getInt(K_RADIUS, RADIUS_DEFAULT)
        avatarShapeLevel = prefs.getInt(K_AVATAR_SHAPE, SHAPE_CIRCLE)
        textSizeSp = prefs.getInt(K_TEXT_SIZE, TEXT_SIZE_DEFAULT)
        reasoningOpen = prefs.getBoolean(K_REASONING_OPEN, false)
    }

    fun textSizeLevel(): Int = when {
        textSizeSp <= 12 -> 0
        textSizeSp >= 17 -> 2
        else -> 1
    }
}

/** 应用内深浅模式：Android 12+ 才能 per-app 强制，低版本只能跟随系统。 */
fun applyNightMode(context: Context, mode: Int) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
    val manager = context.getSystemService(UiModeManager::class.java) ?: return
    manager.setApplicationNightMode(
        when (mode) {
            NIGHT_LIGHT -> UiModeManager.MODE_NIGHT_NO
            NIGHT_DARK -> UiModeManager.MODE_NIGHT_YES
            else -> UiModeManager.MODE_NIGHT_AUTO
        },
    )
}

fun canForceNightMode(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

@Composable
fun DhTheme(appearance: Appearance, content: @Composable () -> Unit) {
    val configuration = LocalConfiguration.current
    val night = (configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
        Configuration.UI_MODE_NIGHT_YES

    val accent = accentColor(appearance.accentIndex, night)
    val onAccent = contrastOn(accent)

    val colors = DhColors(
        accent = accent,
        onAccent = onAccent,
        bg = colorResource(R.color.bg),
        surface = colorResource(R.color.surface),
        onBg = colorResource(R.color.on_bg),
        onBgMuted = colorResource(R.color.on_bg_muted),
        onBgHint = colorResource(R.color.on_bg_hint),
        divider = colorResource(R.color.divider),
        scrim = colorResource(R.color.scrim),
        chipBg = colorResource(R.color.chip_bg),
        chipFg = colorResource(R.color.chip_fg),
        danger = colorResource(R.color.danger),
        bubbleUser = accent,
        onBubbleUser = onAccent,
        bubbleBot = colorResource(R.color.bubble_bot),
        onBubbleBot = colorResource(R.color.on_bubble_bot),
        bubbleSecondary = colorResource(R.color.bubble_secondary),
        onBubbleSecondary = colorResource(R.color.on_bubble_secondary),
        night = night,
    )

    val scale = RADIUS_SCALE[appearance.radiusLevel.coerceIn(0, RADIUS_SCALE.lastIndex)]
    val shape = DhShape(
        xs = (8f * scale).dp,
        md = (14f * scale).dp,
        lg = (18f * scale).dp,
        roundedAvatar = appearance.avatarShapeLevel == SHAPE_ROUNDED,
    )
    val type = DhType(
        title = 17.sp,
        body = appearance.textSizeSp.sp,
        section = 13.sp,
        caption = 12.sp,
    )

    val scheme = if (night) {
        darkColorScheme(
            primary = accent,
            onPrimary = onAccent,
            background = colors.bg,
            onBackground = colors.onBg,
            surface = colors.surface,
            onSurface = colors.onBg,
            surfaceVariant = colors.chipBg,
            onSurfaceVariant = colors.chipFg,
            outline = colors.divider,
            error = colors.danger,
        )
    } else {
        lightColorScheme(
            primary = accent,
            onPrimary = onAccent,
            background = colors.bg,
            onBackground = colors.onBg,
            surface = colors.surface,
            onSurface = colors.onBg,
            surfaceVariant = colors.chipBg,
            onSurfaceVariant = colors.chipFg,
            outline = colors.divider,
            error = colors.danger,
        )
    }

    MaterialTheme(colorScheme = scheme, typography = Typography()) {
        CompositionLocalProvider(
            LocalDh provides DhTokens(colors = colors, shape = shape, type = type),
            content = content,
        )
    }
}

/** 抽屉遮罩用的半透明色：把 scrim 叠在背景上，深色下也不会发灰。 */
fun DhColors.scrimOverBg(): Color = scrim.compositeOver(bg)
