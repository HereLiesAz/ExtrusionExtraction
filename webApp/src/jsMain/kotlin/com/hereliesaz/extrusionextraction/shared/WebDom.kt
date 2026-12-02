package com.hereliesaz.extrusionextraction.shared

import kotlinx.browser.window
import org.w3c.dom.HTMLElement

internal fun reducedMotion():Boolean = try { window.matchMedia("(prefers-reduced-motion: reduce)").matches } catch(e:Throwable) { false }

/** The blocked act shakes (a 1.2 s fade under reduced motion; both live in the stylesheet). */
internal fun shake(target:HTMLElement) {
    target.classList.remove("shake")
    target.asDynamic().offsetWidth // restart the animation when pressed again while it is still running
    target.classList.add("shake")
    window.setTimeout({ target.classList.remove("shake") },1300)
}

/** A blocked act does not grey out. It shakes, then takes the person to the control that satisfies its gate:
 * scrolled into view and focused, so the next key or tap acts on it.
 */
internal fun escort(blocked:HTMLElement,gate:HTMLElement,focus:HTMLElement=gate) {
    shake(blocked)
    val scroll=js("({block:'center'})")
    scroll.behavior=if(reducedMotion()) "auto" else "smooth"
    gate.asDynamic().scrollIntoView(scroll)
    val options=js("({})")
    options.preventScroll=true
    focus.asDynamic().focus(options)
}
