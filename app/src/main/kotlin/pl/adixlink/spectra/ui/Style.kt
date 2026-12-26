package pl.adixlink.spectra.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import pl.adixlink.spectra.R

object Tone {
    val Ground = Color(0xFF000000)
    val Surface get() = if (Glassy.on) Color(0xFF1C1C20) else Color(0xFF1B1B1B)
    val Raised get() = if (Glassy.on) Color(0xFF2C2C32) else Color(0xFF2A2A2A)
    val Row = Color(0xFF17171B)
    val Button = Color(0xFF26262B)
    val Knob = Color(0x17FFFFFF)
    val Track get() = if (Glassy.on) Color(0xFF3B3B42) else Color(0xFF3B3B3B)
    val Faint = Color(0x802A2A2A)
    val Lit = Color(0x29FFFFFF)
    val Ink = Color(0xFFFAFAFA)
    val Soft get() = if (Glassy.on) Color(0xFFC9C9D0) else Color(0xFFC9C9C9)
    val Mute get() = if (Glassy.on) Color(0xFF9A9AA3) else Color(0xFF999999)
    val Off = Color(0xFFA6A6AF)
    val Empty = Color(0xFF77777F)
    val Accent get() = if (Festive.on) Color(0xFFF5C25B) else Color(0xFFB18CFF)
    val AccentDeep get() = if (Festive.on) Color(0xFFD1962A) else Color(0xFF8C62F0)
    val OnAccent get() = if (Festive.on) Color(0xFF2A1C02) else Color(0xFF1B1033)
    val Glass get() = if (Festive.on) Color(0x2EF5C25B) else Color(0x2EB18CFF)
    val Deep get() = if (Festive.on) Color(0xFF3B2B0D) else Color(0xFF2A1C4A)
    val OnDeep get() = if (Festive.on) Color(0xFFF9D98F) else Color(0xFFCDB5FF)
    val Float get() = if (Festive.on) Color(0xFF4C3810) else Color(0xFF35235E)
    val OnFloat get() = if (Festive.on) Color(0xFFFBE0A3) else Color(0xFFD6C2FF)
    val Fill get() = if (Festive.on) Color(0xFFB57A14) else Color(0xFF7C4DFF)
    val Light get() = if (Festive.on) Color(0xFFD1962A) else Color(0xFF8C5CFF)
    val Up = Color(0xFF4ADE80)
    val Down get() = if (Glassy.on) Color(0xFFFF7A85) else Color(0xFFFF6B78)
    val Alarm = Color(0x33FF6B78)
}

@OptIn(ExperimentalTextApi::class)
private fun face(weight: Int) = Font(
    resId = R.font.mona_sans,
    weight = FontWeight(weight),
    variationSettings = FontVariation.Settings(FontVariation.weight(weight), FontVariation.width(100f)),
)

private val Mona = FontFamily(face(400), face(500), face(600), face(700))

object Type {
    val Body = TextStyle(fontFamily = Mona, fontSize = 16.sp, lineHeight = 22.sp, color = Tone.Ink, fontFeatureSettings = "pnum")
    val Strong = Body.copy(fontWeight = FontWeight.SemiBold)
    private val SmallDim = Body.copy(fontSize = 14.sp, lineHeight = 19.sp, color = Color(0xFF999999))
    private val SmallLit = SmallDim.copy(fontSize = 15.sp, lineHeight = 20.sp, color = Color(0xFF9A9AA3))
    val Small get() = if (Glassy.on) SmallLit else SmallDim
    val Title = Strong.copy(fontSize = 17.sp, lineHeight = 22.sp)
    val Button = Strong.copy(fontSize = 16.sp)
    val Key = Body.copy(fontSize = 28.sp, lineHeight = 34.sp, fontWeight = FontWeight.Medium)
    val Display = Body.copy(fontWeight = FontWeight.Bold, fontSize = 30.sp, lineHeight = 36.sp, letterSpacing = (-0.02).em)
    val Total = Display.copy(fontSize = 46.sp, lineHeight = 54.sp, letterSpacing = (-0.03).em)
    val Balance = Display.copy(fontSize = 60.sp, lineHeight = 68.sp, letterSpacing = (-0.03).em)
    val Heading = Display.copy(fontSize = 28.sp, lineHeight = 34.sp)
    val Price = Display.copy(fontSize = 38.sp, lineHeight = 44.sp)
    val Amount = Display.copy(fontSize = 60.sp, lineHeight = 68.sp, letterSpacing = (-0.03).em)
    val Sum = Display.copy(fontSize = 26.sp, lineHeight = 32.sp)
    val Section = Strong.copy(fontSize = 18.sp, lineHeight = 24.sp)
    val Step = Display.copy(fontSize = 36.sp, lineHeight = 42.sp, letterSpacing = (-0.025).em)
    val Name = Strong.copy(fontSize = 18.sp, lineHeight = 24.sp)
    val Figure = Strong.copy(fontSize = 22.sp, lineHeight = 28.sp)
}
