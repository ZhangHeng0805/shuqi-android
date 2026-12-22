package cn.zhangheng.shuqi.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

val Blue = Color(0xFF2563EB)
val BlueSoft = Color(0xFFEAF1FE)
val InkDark = Color(0xFF1B1F26)
val Ink2 = Color(0xFF4A5361)
val Sub = Color(0xFF8A93A2)
val LineColor = Color(0xFFE6E9EF)
val BgColor = Color(0xFFF2F4F8)
val Warn = Color(0xFFD97706)
val WarnSoft = Color(0xFFFEF3E2)
val Ok = Color(0xFF0E9F6E)
val OkSoft = Color(0xFFE7F8F0)
val Violet = Color(0xFF6D28D9)
val VioletSoft = Color(0xFFF1EBFE)
val Danger = Color(0xFFDC2626)
val DangerSoft = Color(0xFFFDECEC)
/** 卡片描边：比背景深一档，比分割线再浅一点，卡片在浅灰底上才立得住 */
val CardLine = Color(0xFFECF0F6)

private val scheme = lightColorScheme(
    primary = Blue,
    onPrimary = Color.White,
    primaryContainer = BlueSoft,
    onPrimaryContainer = Blue,
    background = BgColor,
    onBackground = InkDark,
    surface = Color.White,
    onSurface = InkDark,
    surfaceVariant = Color(0xFFF7F8FB),
    onSurfaceVariant = Ink2,
    // 输入框没聚焦时的描边取这个色。定太浅（原来的 LineColor）在白底弹窗里等于没有边框，
    // 只剩一行提示文字飘着，看着像透明的输入区。
    outline = Color(0xFFC7D0DE),
    outlineVariant = LineColor
)

private val typo = Typography(
    titleLarge = TextStyle(fontSize = 20.sp, fontWeight = FontWeight.Bold, color = InkDark),
    titleMedium = TextStyle(fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = InkDark),
    bodyLarge = TextStyle(fontSize = 15.sp, color = InkDark),
    bodyMedium = TextStyle(fontSize = 13.5.sp, color = InkDark),
    bodySmall = TextStyle(fontSize = 12.sp, color = Sub),
    labelSmall = TextStyle(fontSize = 11.sp, color = Sub)
)

/**
 * 金额、瓶数这类数字用等宽字形（tabular figures）：
 * Roboto 的 1 比 8 窄不少，竖排一串 ¥145.00 / ¥8,835.00 时右边缘会参差不齐，
 * 加上这个就不抖了。Text 里 `style = TNUM` 即可，字号颜色照常用参数覆盖。
 */
val TNUM = TextStyle(fontFeatureSettings = "tnum")

@Composable
fun ShuqiTheme(content: @Composable () -> Unit) {
    // 只做浅色，深色留给后续版本
    val dark = isSystemInDarkTheme()
    MaterialTheme(colorScheme = if (dark) scheme else scheme, typography = typo, content = content)
}
