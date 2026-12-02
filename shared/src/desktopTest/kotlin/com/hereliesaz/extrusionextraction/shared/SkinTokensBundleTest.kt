package com.hereliesaz.extrusionextraction.shared

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.nio.file.Files
import kotlin.test.*

class SkinTokensBundleTest {
    private val component=SkinTokensComponent("fixture",3,"ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad")
    @Test fun verifiesAndCopiesKnownSha256Fixture() {
        val output=ByteArrayOutputStream()
        verifySkinTokensStream("abc".byteInputStream(),component,output)
        assertContentEquals(byteArrayOf(97,98,99),output.toByteArray())
    }
    @Test fun reportsActualCopiedBytes() {
        val seen=mutableListOf<Long>()
        verifySkinTokensStream("abc".byteInputStream(),component,transfer={seen.add(it)})
        assertEquals(listOf(3L),seen)
    }
    @Test fun rejectsWrongSizeOrDigest() {
        for(text in listOf("ab","abcd","abd")) assertFailsWith<IllegalArgumentException>{
            verifySkinTokensStream(text.byteInputStream(),component)
        }
    }
    @Test fun cancellationPropagates() {
        val failure=assertFailsWith<IllegalStateException>{
            verifySkinTokensStream("abc".byteInputStream(),component){error("cancel")}
        }
        assertEquals("cancel",failure.message)
    }
    @Test fun readinessRequiresEveryExactLength() {
        val folder=Files.createTempDirectory("ee-pins-test").toFile()
        try {
            assertFalse(skinTokensBundlePresent(folder))
            for(c in skinTokensComponents) RandomAccessFile(File(folder,c.name),"rw").use{it.setLength(c.bytes)}
            assertTrue(skinTokensBundlePresent(folder))
            RandomAccessFile(File(folder,"tokenrig.gguf"),"rw").use{it.setLength(1)}
            assertFalse(skinTokensBundlePresent(folder))
        } finally {folder.deleteRecursively()}
    }
    @Test fun publishedBundleTotal() {
        assertEquals(1250390624L,skinTokensComponents.sumOf{it.bytes})
        assertTrue(skinTokensComponents.all{it.sha256.matches(Regex("[a-f0-9]{64}"))})
    }

    // --- E13: verified state, damage marking, atomic reinstall ---
    private val abc=SkinTokensComponent("a.gguf",3,"ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad")
    private val xyz=SkinTokensComponent("b.gguf",3,"3608bca1e44ea6c4d268eb6db02260269892c0b42b86bbf1e77a6fa16c3c9282") // sha256("xyz")
    private val parts=listOf(abc,xyz)
    private fun bundle(root:File,a:String="abc",b:String="xyz"):File =
        File(root,"skintokens-f16").also { it.mkdirs();File(it,"a.gguf").writeText(a);File(it,"b.gguf").writeText(b) }
    private fun withRoot(block:(File)->Unit) {
        val root=Files.createTempDirectory("ee-bundle-test").toFile()
        forgetVerifiedModels()
        try { block(root) } finally { root.deleteRecursively();forgetVerifiedModels() }
    }
    @Test fun stateDistinguishesMissingIncompleteAndComplete() = withRoot { root ->
        val folder=File(root,"skintokens-f16")
        assertEquals(SkinTokensBundleState.NOT_INSTALLED,skinTokensBundleState(folder,parts))
        bundle(root)
        assertEquals(SkinTokensBundleState.INSTALLED,skinTokensBundleState(folder,parts))
        File(folder,"b.gguf").delete()
        assertEquals(SkinTokensBundleState.DAMAGED,skinTokensBundleState(folder,parts))
        File(folder,"b.gguf").writeText("toolong")
        assertEquals(SkinTokensBundleState.DAMAGED,skinTokensBundleState(folder,parts))
    }
    @Test fun checksumFailureMarksBundleDamagedEvenWhenSizesMatch() = withRoot { root ->
        val folder=bundle(root,b="xyy") // same length, wrong content
        assertEquals(SkinTokensBundleState.INSTALLED,skinTokensBundleState(folder,parts),"size-only check cannot see it")
        val e=assertFailsWith<ModelChecksumException> { verifySkinTokensBundle(folder,parts) }
        assertTrue("Reinstall" in e.message!!,e.message)
        assertEquals(SkinTokensBundleState.DAMAGED,skinTokensBundleState(folder,parts),"UI must now offer reinstall")
    }
    @Test fun intactBundleVerifiesAndStaysInstalled() = withRoot { root ->
        val folder=bundle(root)
        verifySkinTokensBundle(folder,parts)
        assertEquals(SkinTokensBundleState.INSTALLED,skinTokensBundleState(folder,parts))
    }
    @Test fun reinstallReplacesDamagedBundleAndClearsTheMark() = withRoot { root ->
        val folder=bundle(root,b="xyy")
        assertFailsWith<ModelChecksumException> { verifySkinTokensBundle(folder,parts) }
        installSkinTokensBundle(folder,parts,{},{}) { c,consume -> consume((if(c===abc) "abc" else "xyz").byteInputStream()) }
        assertEquals("xyz",File(folder,"b.gguf").readText())
        assertEquals(SkinTokensBundleState.INSTALLED,skinTokensBundleState(folder,parts))
        verifySkinTokensBundle(folder,parts)
        assertEquals(listOf("skintokens-f16"),root.list()!!.toList(),"no staging or backup folder is left behind")
    }
    @Test fun failedReinstallKeepsTheExistingBundle() = withRoot { root ->
        val folder=bundle(root)
        assertFailsWith<IllegalArgumentException> {
            installSkinTokensBundle(folder,parts,{},{}) { c,consume -> consume((if(c===abc) "abc" else "bad").byteInputStream()) }
        }
        assertEquals("abc",File(folder,"a.gguf").readText())
        assertEquals("xyz",File(folder,"b.gguf").readText())
        assertEquals(listOf("skintokens-f16"),root.list()!!.toList())
    }
    @Test fun cachedVerificationDoesNotRehashButChangedFileDoes() = withRoot { root ->
        val folder=bundle(root)
        verifySkinTokensBundle(folder,parts)
        val file=File(folder,"b.gguf")
        var reads=0
        verifySkinTokensBundle(folder,parts,{reads++}) // cache hit: no hashing, no checkpoint
        assertEquals(0,reads)
        file.writeText("xyy");file.setLastModified(file.lastModified()+5000)
        assertFailsWith<ModelChecksumException> { verifySkinTokensBundle(folder,parts) }
    }

    // --- E14: memory pre-flight ---
    @Test fun memoryGuardBlocksBelowFloorWithActionableMessage() {
        val need=skinTokensComponents.sumOf{it.bytes}+SKIN_TOKENS_WORKING_MARGIN_BYTES
        val msg=skinTokensMemoryShortfall(MemoryProbe{need-1})
        assertNotNull(msg)
        assertTrue("Not enough memory for the learned rig" in msg && "humanoid template" in msg,msg)
        assertNull(skinTokensMemoryShortfall(MemoryProbe{need}))
    }
    @Test fun unknownMemoryNeverBlocks() { assertNull(skinTokensMemoryShortfall(MemoryProbe{null})) }
    @Test fun engineRequireMemoryThrowsTypedException() {
        val old=SkinTokensEngine.memoryProbe
        try {
            SkinTokensEngine.memoryProbe=MemoryProbe{1L}
            assertFailsWith<SkinTokensMemoryException> { SkinTokensEngine.requireMemory() }
            SkinTokensEngine.memoryProbe=MemoryProbe{Long.MAX_VALUE}
            SkinTokensEngine.requireMemory()
        } finally { SkinTokensEngine.memoryProbe=old }
    }
    @Test fun systemProbeParsesMemAvailableAndDegradesToUnknown() {
        val f=Files.createTempFile("meminfo","").toFile()
        try {
            f.writeText("MemTotal:       16000000 kB\nMemFree:  100 kB\nMemAvailable:    2048 kB\n")
            assertEquals(2048L*1024,systemMemoryProbe(f).availableBytes())
        } finally { f.delete() }
    }
}
