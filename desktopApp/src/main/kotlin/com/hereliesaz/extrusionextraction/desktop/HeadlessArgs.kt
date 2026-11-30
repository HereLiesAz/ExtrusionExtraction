package com.hereliesaz.extrusionextraction.desktop

import com.hereliesaz.extrusionextraction.shared.MAX_REFERENCES
import com.hereliesaz.extrusionextraction.shared.VIEW_COUNT
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/** Everything the headless run needs, whichever command-line form supplied it. */
internal class HeadlessPlan(val modelDir:File,val output:File,val jobFile:File?,val cells:Int,val mask:Boolean,
                            val template:Boolean,val learned:Boolean,val references:List<File>,
                            val orderedByUser:Boolean)

internal const val HEADLESS_USAGE = """Usage:
  <images-dir> [--models <dir>] [--out <dir>] [--cells 32-96] [--rig none|template|learned|both] [--no-mask]
      Images are the 4-24 png/jpg/bmp/gif files directly inside <images-dir>, in natural filename order.
      Viewpoint order is estimated automatically; the first image stays first.
      Defaults: --models ${'$'}EE_MODELS_DIR or ~/.extrusionextraction/models, --out <images-dir>/extrusion-<timestamp>,
      --cells 64, --rig template, foreground masking on.
  --job <model-dir> <new-output-dir> <eejob-file>
  <model-dir> <new-output-dir> <cells> <mask|no-mask> <none|template|learned|both> <ordered-images...>"""

private val IMAGE_EXTENSIONS=setOf("png","jpg","jpeg","bmp","gif")
private val RIGS=listOf("none","template","learned","both")

/** Sort "ref2" before "ref10". */
internal val naturalFileOrder:Comparator<File> = Comparator { a,b->
    val x=Regex("\\d+|\\D+").findAll(a.name.lowercase()).map { it.value }.toList()
    val y=Regex("\\d+|\\D+").findAll(b.name.lowercase()).map { it.value }.toList()
    for(i in 0 until minOf(x.size,y.size)) {
        val l=x[i];val r=y[i]
        val c=if(l[0].isDigit() && r[0].isDigit()) l.toBigInteger().compareTo(r.toBigInteger()).takeIf { it!=0 } ?: l.length.compareTo(r.length) else l.compareTo(r)
        if(c!=0) return@Comparator c
    }
    x.size.compareTo(y.size)
}

/** An output directory is usable when absent or empty; existing results are never overwritten. */
internal fun usableOutput(directory:File)=!directory.exists() || (directory.isDirectory && directory.list().isNullOrEmpty())

internal fun parseHeadlessArgs(args:Array<String>,env:Map<String,String> = System.getenv(),
                               home:File = File(System.getProperty("user.home")),
                               now:LocalDateTime = LocalDateTime.now()):HeadlessPlan {
    val defaultModels=env["EE_MODELS_DIR"]?.takeIf { it.isNotBlank() }?.let(::File) ?: File(home,".extrusionextraction/models")
    if(args.firstOrNull()=="--job") {
        require(args.size==4) { HEADLESS_USAGE }
        return HeadlessPlan(File(args[1]).absoluteFile,File(args[2]).absoluteFile,File(args[3]),0,false,false,false,emptyList(),true)
    }
    // Simplified form: a directory, optionally followed only by flags.
    val simplified=args.size==1 || (args.size>1 && args[1].startsWith("--"))
    if(!simplified) {
        require(args.size in (5+VIEW_COUNT)..(5+MAX_REFERENCES)) { HEADLESS_USAGE }
        val cells=args[2].toInt()
        require(cells in 32..96) { "Mesh detail must be 32–96 cells per axis." }
        val mask=when(args[3]) { "mask"->true;"no-mask"->false;else->error("Specify mask or no-mask.") }
        val rig=args[4]
        require(rig in RIGS) { "Unknown rig selection." }
        val refs=args.drop(5).map { File(it).canonicalFile }
        require(refs.distinct().size==refs.size && refs.all { it.isFile }) { "Provide distinct, ordered reference files." }
        return HeadlessPlan(File(args[0]).absoluteFile,File(args[1]).absoluteFile,null,cells,mask,
            rig=="template" || rig=="both",rig=="learned" || rig=="both",refs,true)
    }
    val images=File(args[0]).absoluteFile
    require(images.isDirectory) { "Not a directory: ${args[0]}\n$HEADLESS_USAGE" }
    var models=defaultModels;var out:File?=null;var cells=64;var rig="template";var mask:Boolean?=null
    var i=1
    fun value(flag:String):String { require(i+1<args.size) { "$flag needs a value." };return args[++i] }
    while(i<args.size) {
        when(val flag=args[i]) {
            "--models"->models=File(value(flag))
            "--out"->out=File(value(flag))
            "--cells"->cells=requireNotNull(value(flag).toIntOrNull()) { "--cells needs a whole number." }
            "--rig"->rig=value(flag)
            "--mask","--no-mask"->{
                require(mask==null) { "Choose only one of --mask and --no-mask." }
                mask=flag=="--mask"
            }
            else->throw IllegalArgumentException("Unknown option $flag.\n$HEADLESS_USAGE")
        }
        i++
    }
    require(cells in 32..96) { "Mesh detail must be 32–96 cells per axis." }
    require(rig in RIGS) { "Unknown rig selection." }
    val files=(images.listFiles() ?: emptyArray()).filter { it.isFile && !it.name.startsWith(".") &&
        it.extension.lowercase() in IMAGE_EXTENSIONS }.sortedWith(naturalFileOrder)
    require(files.size in VIEW_COUNT..MAX_REFERENCES) {
        "Found ${files.size} images in $images; need $VIEW_COUNT–$MAX_REFERENCES (png, jpg, bmp or gif, not in subfolders)."
    }
    val output=out?.absoluteFile ?: run {
        val stamp="extrusion-"+now.format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"))
        generateSequence(0) { it+1 }.map { n->File(images,if(n==0) stamp else "$stamp-${n+1}") }.first { !it.exists() }
    }
    require(usableOutput(output)) { "Output directory is not empty: $output. Choose another with --out." }
    return HeadlessPlan(models.absoluteFile,output,null,cells,mask ?: true,rig=="template" || rig=="both",
        rig=="learned" || rig=="both",files,false)
}
