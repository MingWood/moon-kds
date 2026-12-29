package com.moonwake.kds.app.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import com.moonwake.kds.R

/**
 * KDS palette, dark (docs/mockups/round1.html) or light. [dark] follows the tablet's system
 * setting (set at the root from isSystemInDarkTheme), so screens just read Kds.X.
 */
object Kds {
    var dark by mutableStateOf(true)
    private fun c(dark: Long, light: Long) = if (this.dark) Color(dark) else Color(light)

    val Bg get() = c(0xFF0E1013, 0xFFF1F3F5)
    val Bar get() = c(0xFF16191D, 0xFFFFFFFF)
    val BarLine get() = c(0xFF262A30, 0xFFD5DAE0)
    val Card get() = c(0xFF1A1E23, 0xFFFFFFFF)
    /** Between items: strong enough to read at arm's length. */
    val Divider get() = c(0xFF4A535E, 0xFFB8C0CA)
    val HeadGreen get() = c(0xFF1F2A24, 0xFFDDEFE4)
    val HeadAmber get() = c(0xFFE0A419, 0xFFF5B82E)
    val HeadRed get() = c(0xFFD8483B, 0xFFD8483B)
    val Complete get() = c(0xFF1F6B45, 0xFF1F8A55)
    val Text get() = c(0xFFE9ECEF, 0xFF15191E)
    val Dim get() = c(0xFFAAB3BD, 0xFF4F5964)
    val Mute get() = c(0xFF9AA3AD, 0xFF5D6670)
    val Done get() = c(0xFF69727C, 0xFF9AA2AB)
    val Qty get() = c(0xFF9FD3FF, 0xFF1565C0)
    val Note get() = c(0xFFFFB0A8, 0xFFB3261E)
    val Ok get() = c(0xFF34C37A, 0xFF2BAE6B)
    val Ready get() = c(0xFF46D18A, 0xFF1E8C55)
    val Warn get() = c(0xFFF0B429, 0xFFB7791F)
    val Bad get() = c(0xFFFF5D5D, 0xFFC62828)
    val Chip get() = c(0xFF2B3138, 0xFFE4E8EC)
    val ChipText get() = c(0xFFCDD3DA, 0xFF2E353C)
    val Scrim get() = c(0xE6000000, 0x99000000)
    val Sheet get() = c(0xFF1F2429, 0xFFFFFFFF)
    /** Text on a coloured header (amber is light, so it gets dark text in both modes). */
    val OnAmber = Color(0xFF1B1400)
    val OnOk = Color(0xFF06210F)

    /** Modifier pill: a tint of its colour behind lighter-weight coloured text (not a solid block). */
    fun pillBg(color: Color) = color.copy(alpha = if (dark) 0.16f else 0.12f)
    fun pillText(color: Color): Color = if (dark) lerp(color, Color.White, 0.35f) else lerp(color, Color.Black, 0.25f)
    fun pillBorder(color: Color) = color.copy(alpha = 0.45f)
    private fun lerp(a: Color, b: Color, t: Float) =
        Color(a.red + (b.red - a.red) * t, a.green + (b.green - a.green) * t, a.blue + (b.blue - a.blue) * t, 1f)

    /** Source Sans 3 by Adobe (SIL OFL, licence in assets/licenses). One place to swap the KDS font. */
    val Font = FontFamily(
        Font(R.font.source_sans_regular, FontWeight.Normal),
        Font(R.font.source_sans_medium, FontWeight.Medium),
        Font(R.font.source_sans_semibold, FontWeight.SemiBold),
        Font(R.font.source_sans_bold, FontWeight.Bold),
    )
}
