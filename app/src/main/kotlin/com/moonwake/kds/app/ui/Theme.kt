package com.moonwake.kds.app.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import com.moonwake.kds.R

// Fixed dark KDS palette from docs/mockups/round1.html and round2.html.
object Kds {
    val Bg = Color(0xFF0E1013)
    val Bar = Color(0xFF16191D)
    val BarLine = Color(0xFF262A30)
    val Card = Color(0xFF1A1E23)
    val Divider = Color(0xFF262B31)
    val HeadGreen = Color(0xFF1F2A24)
    val HeadAmber = Color(0xFFE0A419)
    val HeadRed = Color(0xFFD8483B)
    val Complete = Color(0xFF1F6B45)
    val Text = Color(0xFFE9ECEF)
    val Dim = Color(0xFFAAB3BD)
    val Mute = Color(0xFF9AA3AD)
    val Done = Color(0xFF69727C)
    val Qty = Color(0xFF9FD3FF)
    val Note = Color(0xFFFF8A8A)
    val Ok = Color(0xFF34C37A)
    val Ready = Color(0xFF46D18A)
    val Warn = Color(0xFFF0B429)
    val Bad = Color(0xFFFF5D5D)
    val Chip = Color(0xFF2B3138)
    val ChipText = Color(0xFFCDD3DA)

    /** Barlow Semi Condensed (SIL OFL, licence in assets/licenses). */
    val Barlow = FontFamily(
        Font(R.font.barlow_medium, FontWeight.Medium),
        Font(R.font.barlow_semibold, FontWeight.SemiBold),
        Font(R.font.barlow_bold, FontWeight.Bold),
    )
}
