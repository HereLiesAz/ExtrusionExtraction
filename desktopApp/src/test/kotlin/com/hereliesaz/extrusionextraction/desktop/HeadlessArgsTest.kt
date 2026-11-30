package com.hereliesaz.extrusionextraction.desktop

import java.io.File
import java.nio.file.Files
import java.time.LocalDateTime
import kotlin.test.*

/** Command-line parsing: the simplified directory form and the unchanged legacy forms. */
class HeadlessArgsTest {
    private val now=LocalDateTime.of(2026,11,30,12,0,0)
    private val home=File("/home/someone")
    private lateinit var root:File
    @BeforeTest fun setUp() { root=Files.createTempDirectory("ee-args").toFile() }
    @AfterTest fun tearDown() { root.deleteRecursively() }

    private fun images(vararg names:String):File {
        val dir=File(root,"images").also { it.mkdirs() }
        for(n in names) File(dir,n).writeBytes(byteArrayOf(1))
        return dir
    }
    private fun parse(vararg args:String,env:Map<String,String> = emptyMap())=parseHeadlessArgs(arrayOf(*args),env,home,now)

    @Test fun naturalOrderSortsNumbersNumerically() {
        val names=listOf("ref10.png","ref2.png","Ref1.png","ref2b.png","ref02.png").map(::File)
        assertEquals(listOf("Ref1.png","ref2.png","ref2b.png","ref02.png","ref10.png"),names.sortedWith(naturalFileOrder).map { it.name })
    }

    @Test fun directoryAloneUsesDefaults() {
        val dir=images("ref10.png","ref2.png","ref1.jpg","ref3.JPEG","notes.txt",".hidden.png")
        File(dir,"sub").mkdirs();File(dir,"sub/inner.png").writeBytes(byteArrayOf(1))
        val plan=parse(dir.path)
        assertEquals(listOf("ref1.jpg","ref2.png","ref3.JPEG","ref10.png"),plan.references.map { it.name })
        assertEquals(File(home,".extrusionextraction/models"),plan.modelDir)
        assertEquals(File(dir,"extrusion-20261130-120000"),plan.output)
        assertEquals(64,plan.cells);assertTrue(plan.mask);assertTrue(plan.template);assertFalse(plan.learned)
        assertFalse(plan.orderedByUser,"Directory runs must estimate viewpoint order.")
        assertNull(plan.jobFile)
    }

    @Test fun existingDefaultOutputGetsASuffixInsteadOfFailing() {
        val dir=images("a.png","b.png","c.png","d.png")
        File(dir,"extrusion-20261130-120000").mkdirs()
        File(dir,"extrusion-20261130-120000/unrigged.glb").writeBytes(byteArrayOf(1))
        assertEquals(File(dir,"extrusion-20261130-120000-2"),parse(dir.path).output)
    }

    @Test fun flagsOverrideDefaults() {
        val dir=images("a.png","b.png","c.png","d.png")
        val plan=parse(dir.path,"--models","/m","--out",File(root,"result").path,"--cells","48","--rig","both","--no-mask")
        assertEquals(File("/m"),plan.modelDir);assertEquals(File(root,"result"),plan.output)
        assertEquals(48,plan.cells);assertFalse(plan.mask);assertTrue(plan.template);assertTrue(plan.learned)
    }

    @Test fun modelDirectoryComesFromEnvironmentWhenSet() {
        val dir=images("a.png","b.png","c.png","d.png")
        assertEquals(File("/shared/models"),parse(dir.path,env=mapOf("EE_MODELS_DIR" to "/shared/models")).modelDir)
    }

    @Test fun existingEmptyOutputIsReusedButNonEmptyIsRefused() {
        val dir=images("a.png","b.png","c.png","d.png")
        val out=File(root,"out").also { it.mkdirs() }
        assertEquals(out,parse(dir.path,"--out",out.path).output)
        File(out,"keep.glb").writeBytes(byteArrayOf(1))
        assertTrue(assertFailsWith<IllegalArgumentException> { parse(dir.path,"--out",out.path) }.message!!.contains("not empty"))
    }

    @Test fun rejectsBadInputWithActionableMessages() {
        val few=images("a.png","b.png")
        assertTrue(assertFailsWith<IllegalArgumentException> { parse(few.path) }.message!!.startsWith("Found 2 images"))
        val ok=images("c.png","d.png")
        assertFailsWith<IllegalArgumentException> { parse(ok.path,"--cells","12") }
        assertFailsWith<IllegalArgumentException> { parse(ok.path,"--cells","many") }
        assertFailsWith<IllegalArgumentException> { parse(ok.path,"--rig","magic") }
        assertFailsWith<IllegalArgumentException> { parse(ok.path,"--mask","--no-mask") }
        assertFailsWith<IllegalArgumentException> { parse(ok.path,"--models") }
        assertTrue(assertFailsWith<IllegalArgumentException> { parse(ok.path,"--bogus") }.message!!.startsWith("Unknown option --bogus"))
        assertFailsWith<IllegalArgumentException> { parse(File(root,"missing").path) }
    }

    @Test fun legacyFormsKeepTheirMeaning() {
        val files=listOf("a","b","c","d").map { File(root,"$it.png").also { f -> f.writeBytes(byteArrayOf(1)) }.path }
        val positional=parse("/models","/out","72","no-mask","both",*files.toTypedArray())
        assertEquals(72,positional.cells);assertFalse(positional.mask);assertTrue(positional.template && positional.learned)
        assertTrue(positional.orderedByUser,"Explicit positional order is not re-estimated for legacy runs.")
        val job=parse("--job","/models","/out",File(root,"x.eejob").path)
        assertEquals(File(root,"x.eejob"),job.jobFile);assertTrue(job.orderedByUser)
    }
}
