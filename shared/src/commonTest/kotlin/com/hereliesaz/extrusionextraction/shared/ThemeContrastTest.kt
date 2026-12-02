package com.hereliesaz.extrusionextraction.shared

import androidx.compose.ui.graphics.Color
import kotlin.math.pow
import kotlin.test.Test
import kotlin.test.assertTrue

/** WCAG 2.x contrast for every foreground/background pair the app draws. Text needs 4.5:1; the edge of a control that
 * must be found (and any glyph that carries meaning) needs 3:1. A palette edit that breaks a pair fails here.
 */
class ThemeContrastTest {
    private fun lin(c:Float)=if(c<=.03928f) c/12.92f else ((c+.055f)/1.055f).toDouble().pow(2.4).toFloat()
    private fun luminance(c:Color)=.2126f*lin(c.red)+.7152f*lin(c.green)+.0722f*lin(c.blue)
    private fun ratio(a:Color,b:Color):Float {
        val (hi,lo)=listOf(luminance(a),luminance(b)).sortedDescending()
        return (hi+.05f)/(lo+.05f)
    }
    private fun needs(min:Float,fg:Color,bg:Color,what:String) =
        assertTrue(ratio(fg,bg)>=min,"$what: ${ratio(fg,bg)} < $min")

    @Test fun textIsReadableOnEverySurface() {
        for(bg in listOf(EeColor.Black,EeColor.Stage,EeColor.Surface,EeColor.Raised)) {
            needs(4.5f,EeColor.Text,bg,"Text on $bg")
            needs(4.5f,EeColor.Secondary,bg,"Secondary on $bg")
        }
    }

    @Test fun heroLabelIsReadable() = needs(4.5f,EeColor.Black,EeColor.Hero,"Black on Hero")

    @Test fun failureIsReadableAsTextAndAsFill() {
        needs(4.5f,EeColor.FailureText,EeColor.Black,"FailureText on Black")
        needs(4.5f,EeColor.FailureText,EeColor.Surface,"FailureText on Surface")
        needs(4.5f,EeColor.Emphasis,EeColor.Failure,"Emphasis on Failure")
    }

    @Test fun controlEdgesCanBeFound() {
        needs(3f,EeColor.Border,EeColor.Surface,"Border on Surface")
        needs(3f,EeColor.Border,EeColor.Raised,"Border on Raised")
        needs(3f,EeColor.Border,EeColor.Stage,"Border on Stage")
    }

    @Test fun selectedIsDistinguishableFromUnselectedByMoreThanHue() {
        // Selected segments are filled Hero with black text; unselected are transparent with Text. Fill contrast, not hue.
        needs(3f,EeColor.Hero,EeColor.Surface,"selected fill vs ground")
    }

    @Test fun onlyFailureHasAHue() {
        fun grey(c:Color)=c.red==c.green && c.green==c.blue
        for((name,c) in listOf("Black" to EeColor.Black,"Stage" to EeColor.Stage,"Surface" to EeColor.Surface,"Raised" to EeColor.Raised,
            "Hairline" to EeColor.Hairline,"Border" to EeColor.Border,"Secondary" to EeColor.Secondary,"Text" to EeColor.Text,
            "Emphasis" to EeColor.Emphasis,"Hero" to EeColor.Hero)) assertTrue(grey(c),"$name must be neutral")
        assertTrue(!grey(EeColor.Failure) && !grey(EeColor.FailureText))
    }
}
