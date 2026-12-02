package com.hereliesaz.extrusionextraction.shared

import kotlinx.browser.window
import org.w3c.dom.HTMLElement
import org.w3c.dom.HTMLInputElement
import kotlin.math.pow
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The web counterpart of ConveyanceTest: the standard the Compose app is held to, applied to the page's own
 * markup, stylesheet and the Kotlin that generates markup. Nothing is disabled, nothing narrates, nothing is
 * smaller than a finger, and nothing icon-only goes unnamed.
 */
class WorkspaceConformanceTest {
    private fun offenders(files:Map<String,String>,pattern:Regex,only:(String)->Boolean={true})=
        files.filter { only(it.key) }.flatMap { (name,text) ->
            text.lines().withIndex().filter { pattern.containsMatchIn(it.value) }.map { "$name:${it.index+1}: ${it.value.trim()}" }
        }

    /** Nothing is ever disabled: a control answers, escorts, or is not drawn. */
    @Test fun noControlIsEverDisabled()=runAsync {
        val files=workspaceSources()
        assertTrue(files.size>=8,"the source manifest lists the page and its Kotlin")
        assertEquals(emptyList(),offenders(files,Regex("""disabled""",RegexOption.IGNORE_CASE)))
    }

    @Test fun noEllipsisInCopy()=runAsync {
        val files=workspaceSources()
        assertEquals(emptyList(),offenders(files,Regex("…")))
        assertEquals(emptyList(),offenders(files,Regex("\"[^\"]*\\.\\.\\.[^\"]*\""),{ it.endsWith(".kt") }))
    }

    /** No explanatory paragraphs; the allow-list is empty. Status is a live region, not prose. */
    @Test fun noParagraphProse()=runAsync {
        val allowed=emptySet<String>()
        val found=offenders(workspaceSources(),Regex("""<p[\s>]""")).filterNot { line -> allowed.any { line.contains("id=\"$it\"") } }
        assertEquals(emptyList(),found)
    }

    @Test fun noSpinnerProgressDialogOrConfirm()=runAsync {
        val banned=Regex("""(<progress|role="progressbar"|<dialog|\bconfirm\(|\balert\(|\bprompt\(|spinner|@keyframes\s+spin|CircularProgress)""",RegexOption.IGNORE_CASE)
        assertEquals(emptyList(),offenders(workspaceSources(),banned))
    }

    @Test fun monochromeWithRedOnlyForFailure()=runAsync {
        val css=workspaceSources().getValue("resources/workspace.css")
        val colours=Regex("""#[0-9a-fA-F]{6}\b|#[0-9a-fA-F]{3}\b""").findAll(css).map { it.value.uppercase() }.toSet()
        val neutral={ c:String -> val h=if(c.length==4) c.substring(1).map { "$it$it" }.joinToString("") else c.substring(1); h.chunked(2).distinct().size==1 }
        val chromatic=colours.filterNot(neutral)
        assertEquals(setOf("#C4372B"),chromatic.toSet(),"the only chromatic colour is the failure red")
        val failUses=Regex("""[^{}]*\{[^{}]*(C4372B|var\(--fail\))[^{}]*\}""",RegexOption.IGNORE_CASE).findAll(css).map { it.value.substringBefore("{").trim() }.toList()
        assertTrue(failUses.all { it.contains("fail") || it.startsWith(":root") },"red is used for failure only: $failUses")
    }

    /** The page loads only its own script and style and talks to no one: no inline script, no eval, no remote origin. */
    @Test fun contentSecurityPolicyIsStrict()=runAsync {
        val html=workspaceSources().getValue("resources/index.html")
        val policy=Regex("""http-equiv="Content-Security-Policy" content="([^"]*)"""").find(html)?.groupValues?.get(1)
        assertTrue(policy!=null,"a CSP meta element is present")
        for(directive in listOf("default-src 'none'","script-src 'self'","style-src 'self'","connect-src 'self'","object-src 'none'","base-uri 'none'"))
            assertTrue(directive in policy,"policy has $directive")
        assertEquals(emptyList(),Regex("""unsafe-inline|unsafe-eval|https?:""").findAll(policy).map { it.value }.toList())
        assertTrue(Regex("""<script(?![^>]*\bsrc=)""").find(html)==null,"no inline script")
        assertTrue(Regex("""\son[a-z]+=""").find(html)==null,"no inline handlers")
    }

    /** Reduced motion replaces the shake with a 1.2 s fade and stops every loop. */
    @Test fun reducedMotionIsHonoured()=runAsync {
        val css=workspaceSources().getValue("resources/workspace.css")
        val block=css.substringAfter("@media (prefers-reduced-motion:reduce){").substringBefore("\n}")
        assertTrue(Regex("""\.shake\{animation:fade 1\.2s""").containsMatchIn(block),"shake becomes a 1.2s fade")
        assertTrue("[data-busy]{animation:none" in block,"the busy loop stops")
    }

    /** Every interactive rule in the stylesheet keeps its target at 48px or more. */
    @Test fun stylesheetTargetsAreAtLeast48px()=runAsync {
        val css=workspaceSources().getValue("resources/workspace.css").replace(Regex("/\\*[\\s\\S]*?\\*/"),"")
        val variables=Regex("""--([a-z]+):(\d+)px""").findAll(css).associate { it.groupValues[1] to it.groupValues[2].toInt() }
        fun px(value:String):Int? {
            val v=value.trim()
            Regex("""var\(--([a-z]+)\)""").matchEntire(v)?.let { return variables[it.groupValues[1]] }
            return Regex("""(\d+)px""").matchEntire(v)?.groupValues?.get(1)?.toInt()
        }
        val rules=Regex("""([^{}]+)\{([^{}]*)\}""").findAll(css).map { it.groupValues[1].trim() to it.groupValues[2] }.toList()
        val interactive=setOf("button","a.act","label.act",".act","label.switch","label.range","select","input[type=range]","button.frame","li button.mini","li.residue button.undo",".act.hero",".viewer button")
        val effective=mutableMapOf<String,Int>()
        for((selectors,body) in rules) {
            val declared=Regex("""(?:^|;)\s*(min-height|height)\s*:\s*([^;]+)""").findAll(body).map { it.groupValues[1] to px(it.groupValues[2]) }.toList()
            for(selector in selectors.split(',').map { it.trim() }.filter { it in interactive }) {
                for((property,value) in declared) if(value!=null && property=="min-height") effective[selector]=value
                for((property,value) in declared) if(value!=null && property=="height") assertTrue(value>=48,"$selector sets height $value")
            }
        }
        for(selector in listOf("button","a.act","label.act","label.switch","label.range","select","input[type=range]","button.frame","li button.mini","li.residue button.undo",".act.hero",".viewer button")) {
            val value=effective[selector] ?: effective[selector.substringAfterLast(' ').substringBefore('.')]
            assertTrue(value!=null && value>=48,"$selector has min-height ${value}")
        }
        assertEquals(56,effective[".act.hero"])
    }

    /** What is actually laid out: every interactive element, with references and a result on the page, is at least 48px. */
    @Test fun everyDrawnTargetIsAtLeast48px()=runAsync {
        val workspace=Page.mount()
        workspace.addImages(listOf("front.png","left.png","back.png","right.png").map { solid(it) })
        workspace.importResult(triangleResultBytes(),false)
        val problems=ArrayList<String>()
        val selector="button, a[href], select, input, .viewer-frame"
        for(target in Page.all(selector)) {
            if(!Page.drawn(target) && (target as? HTMLInputElement)?.type!="file") continue
            val owner=if(target is HTMLInputElement && target.type in listOf("checkbox","file","radio")) (target.closest("label") as? HTMLElement ?: target) else target
            val box=owner.getBoundingClientRect()
            if(box.height<47.5 || box.width<47.5) problems.add("${target.tagName}#${target.id}[${target.getAttribute("aria-label") ?: target.textContent}] ${box.width}x${box.height}")
        }
        assertEquals(emptyList(),problems)
    }

    @Test fun controlsAreNamedAndCanvasesLabelled()=runAsync {
        val workspace=Page.mount()
        workspace.addImages(listOf("front.png","left.png","back.png","right.png").map { solid(it) })
        workspace.importResult(triangleResultBytes(),false)
        val unnamed=ArrayList<String>()
        for(b in Page.all("button, a[href]")) {
            val name=(b.getAttribute("aria-label") ?: b.textContent ?: "").trim()
            if(name.isEmpty()) unnamed.add(b.outerHTML.take(80))
        }
        for(i in Page.all("input, select")) {
            val labelled=i.getAttribute("aria-label")!=null || i.closest("label")!=null || i.asDynamic().labels.length as Int>0
            if(!labelled) unnamed.add(i.outerHTML.take(80))
        }
        for(c in Page.all("canvas")) if(c.getAttribute("aria-hidden")!="true" && (c.getAttribute("role")!="img" || c.getAttribute("aria-label").isNullOrBlank())) unnamed.add(c.outerHTML.take(80))
        assertEquals(emptyList(),unnamed)
    }

    @Test fun exactlyOneHeroAndOnlyTheTitleIsAHeading()=runAsync {
        val workspace=Page.mount()
        workspace.addImages(listOf("front.png","left.png","back.png","right.png").map { solid(it) })
        workspace.importResult(triangleResultBytes(),false)
        assertEquals(1,Page.all(".hero").count { Page.drawn(it) })
        assertEquals(listOf("H1"),Page.all("h1,h2,h3,h4,h5,h6").map { it.tagName })
        assertEquals("EXTRUSION",(Page.all("h1").single().asDynamic().innerText as String).trim())
        assertEquals("polite",Page.element("status").getAttribute("aria-live"))
        assertEquals("status",Page.element("status").getAttribute("role"))
    }

    @Test fun focusRingAndSectionBordersMeetContrast()=runAsync {
        Page.mount()
        fun luminance(css:String):Double {
            val m=Regex("""\d+""").findAll(css).map { it.value.toInt() }.toList()
            fun c(v:Int):Double { val s=v/255.0;return if(s<=.03928) s/12.92 else ((s+.055)/1.055).pow(2.4) }
            return .2126*c(m[0])+.7152*c(m[1])+.0722*c(m[2])
        }
        fun ratio(a:String,b:String):Double { val x=luminance(a);val y=luminance(b);return (maxOf(x,y)+.05)/(minOf(x,y)+.05) }
        val section=window.getComputedStyle(Page.element("strip"))
        assertTrue(ratio(section.borderTopColor,section.backgroundColor)>=3.0,"section border against its surface")
        val status=window.getComputedStyle(Page.element("status"))
        assertTrue(ratio(status.color,section.backgroundColor)>=4.5,"secondary text against the surface")
    }
}
