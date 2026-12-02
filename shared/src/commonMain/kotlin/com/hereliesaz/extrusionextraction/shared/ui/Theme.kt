package com.hereliesaz.extrusionextraction.shared

import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import compose.conveyance.ConveyGrammar
import compose.conveyance.ConveySystem
import compose.conveyance.buildConveyGrammar
import compose.conveyance.tokens.ConveyTypePreset
import compose.conveyance.tokens.ConveyTypeVariation
import compose.conveyance.tokens.conveyTypeFontFamily

/** The one neutral ladder. Nothing in the app is a hue except [Failure]; the model is the only thing with colour in it.
 * The contrast each pair needs (4.5:1 for text, 3:1 for a control's edge) is asserted in ThemeContrastTest.
 */
internal object EeColor {
    val Black = Color(0xFF000000)
    val Stage = Color(0xFF050505)
    val Surface = Color(0xFF0B0B0B)
    val Raised = Color(0xFF141414)
    val Hairline = Color(0xFF262626)
    /** The edge of a control that must be seen to be found (3:1 against [Surface]). */
    val Border = Color(0xFF666666)
    val Secondary = Color(0xFF8A8A8A)
    val Text = Color(0xFFE8E8E8)
    val Emphasis = Color(0xFFFFFFFF)
    val Hero = Color(0xFFF2F2F2)
    /** Fills and glyphs of failure. Red is spent on nothing else. */
    val Failure = Color(0xFFC4372B)
    /** Failure as text; the fill red is under 4.5:1 on black. */
    val FailureText = Color(0xFFE5645A)
}

internal fun eeColorScheme() = darkColorScheme(
    primary = EeColor.Hero, onPrimary = EeColor.Black,
    primaryContainer = EeColor.Raised, onPrimaryContainer = EeColor.Text,
    secondary = EeColor.Secondary, onSecondary = EeColor.Black,
    secondaryContainer = EeColor.Raised, onSecondaryContainer = EeColor.Text,
    tertiary = EeColor.Secondary, onTertiary = EeColor.Black,
    tertiaryContainer = EeColor.Raised, onTertiaryContainer = EeColor.Text,
    background = EeColor.Black, onBackground = EeColor.Text,
    surface = EeColor.Surface, onSurface = EeColor.Text,
    surfaceVariant = EeColor.Raised, onSurfaceVariant = EeColor.Secondary,
    surfaceTint = EeColor.Surface,
    surfaceContainerLowest = EeColor.Black, surfaceContainerLow = EeColor.Surface,
    surfaceContainer = EeColor.Surface, surfaceContainerHigh = EeColor.Raised, surfaceContainerHighest = EeColor.Raised,
    outline = EeColor.Border, outlineVariant = EeColor.Hairline,
    error = EeColor.FailureText, onError = EeColor.Black,
    errorContainer = EeColor.Failure, onErrorContainer = EeColor.Emphasis,
    scrim = EeColor.Black,
)

/** Spacing, sizes and motion durations in one place, so no layout carries its own number. */
internal object EeSpace {
    val gutter = 16.dp
    val gap = 12.dp
    val tight = 8.dp
    val frame = 64.dp
    val hero = 56.dp
    val target = Touch.target
    val inspector = 400.dp
    val sliderRail = 220.dp
    val hairline = 1.dp
    val selection = 2.dp
}

/** The six meanings the audit calls for, declared once. Everything that moves in the app asks for one of these by name.
 * `navigate` is the hand-off (the Hero's own morph between acts and the panel's arrival), `refuse` is the blocked act's
 * answer, `sweep` is the wait, `arrive` and `reveal` are new content, `dismiss` is leaving; `morph` and `confirm` are
 * the two meanings convey's own controls require.
 */
internal object EeMotion {
    const val ARRIVE = "arrive"
    const val HAND_OFF = "navigate"
    const val REFUSE = "refuse"
    const val DISMISS = "dismiss"
    const val SWEEP = "sweep"
    const val REVEAL = "reveal"
    const val MORPH = "morph"
    const val CONFIRM = "confirm"

    val vocabulary = listOf(ARRIVE,HAND_OFF,REFUSE,DISMISS,SWEEP,REVEAL,MORPH,CONFIRM)

    val grammar: ConveyGrammar = buildConveyGrammar {
        meaning(ARRIVE,"A thing appeared where it belongs: a photo added, a model resolved.") { tween(320,easing=LinearOutSlowInEasing) }
        meaning(HAND_OFF,"Attention moved from one place to another: the Hero changes act, a panel takes the stage.") {
            spring(stiffness=380f,dampingRatio=.8f)
        }
        meaning(REFUSE,"This cannot happen yet. Never animates; the escort carries the person to what unblocks it.") { snap() }
        meaning(DISMISS,"Content left because it was finished.") { tween(180,easing=FastOutLinearInEasing) }
        meaning(SWEEP,"The system is working; the line moves at the pace of the work, not faster.") { tween(1400,easing=LinearEasing) }
        meaning(REVEAL,"Content came to the person; they did not go to it.") { spring(stiffness=200f,dampingRatio=.88f) }
        meaning(MORPH,"One element became another. The continuity is the message.") { spring(stiffness=280f,dampingRatio=.78f) }
        meaning(CONFIRM,"The system took the input. Snappy, never lingering.") { spring(stiffness=600f,dampingRatio=.72f) }
    }
}

/** Azrienoch, convey's own typeface, at the app's four voices: tracked caps for chrome, body, a quiet label, the Hero. */
@Composable
private fun eeTypography():Typography {
    val regular=conveyTypeFontFamily(ConveyTypePreset.Regular)
    val medium=conveyTypeFontFamily(ConveyTypePreset.Medium)
    val bold=conveyTypeFontFamily(ConveyTypeVariation(weight=650f))
    val base=TextStyle(fontFamily=regular,color=EeColor.Text)
    val caps=base.copy(fontFamily=medium,fontSize=11.sp,lineHeight=16.sp,letterSpacing=1.6.sp,fontWeight=FontWeight.Medium)
    val body=base.copy(fontSize=15.sp,lineHeight=22.sp)
    val label=base.copy(fontFamily=medium,fontSize=13.sp,lineHeight=18.sp,letterSpacing=.2.sp)
    val hero=base.copy(fontFamily=bold,fontSize=15.sp,lineHeight=20.sp,letterSpacing=.8.sp,fontWeight=FontWeight.SemiBold)
    return Typography(
        displayLarge=hero,displayMedium=hero,displaySmall=hero,
        headlineLarge=hero,headlineMedium=hero,headlineSmall=hero,
        titleLarge=caps,titleMedium=caps,titleSmall=caps,
        bodyLarge=body,bodyMedium=body,bodySmall=body.copy(fontSize=13.sp,lineHeight=18.sp),
        labelLarge=hero,labelMedium=label,labelSmall=caps)
}

/** Monochrome scheme, Azrienoch type and the app's grammar around [content]. Transparent window bars are the caller's. */
@Composable
internal fun EeTheme(content:@Composable ()->Unit) {
    MaterialTheme(colorScheme=eeColorScheme(),typography=eeTypography()) {
        ConveySystem(grammar=EeMotion.grammar) { content() }
    }
}

/** Font family kept for places that need a family without a whole [Typography]. */
@Composable
internal fun eeFont():FontFamily=conveyTypeFontFamily(ConveyTypePreset.Regular)
