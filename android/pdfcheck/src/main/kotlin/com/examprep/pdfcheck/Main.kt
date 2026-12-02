package com.examprep.pdfcheck

import com.examprep.parser.LineCleaner
import com.examprep.parser.McqParser
import kotlinx.serialization.json.Json
import java.io.File
import java.util.logging.Level
import java.util.logging.Logger

private val json = Json { prettyPrint = true; encodeDefaults = false }

/** Prints what the app would import from each PDF: counts, flags, and the flagged questions. */
fun main(args: Array<String>) {
    Logger.getLogger("org.apache.pdfbox").level = Level.SEVERE
    val files = mutableListOf<File>()
    var show = 5
    var jsonOut: File? = null
    var linesOut: File? = null
    var i = 0
    while (i < args.size) {
        when (args[i]) {
            "--show" -> show = args[++i].toInt()
            "--json" -> jsonOut = File(args[++i])
            "--lines" -> linesOut = File(args[++i])
            else -> files += File(args[i])
        }
        i++
    }
    for (f in files) {
        val started = System.currentTimeMillis()
        val ex = PdfLineExtractor.extract(f)
        val cleaned = LineCleaner.clean(ex.lines, ex.pageCount)
        val r = McqParser.parse(cleaned)
        val qs = r.questions
        val ms = System.currentTimeMillis() - started
        val flagged = qs.filter { it.flags.isNotEmpty() }
        println("== ${f.name}: ${ex.pageCount} pages, ${ex.lines.size} lines, ${ex.images.size} pictures, style ${r.style}, ${ms} ms")
        println("   questions ${qs.size}, answered ${qs.count { it.answerIndex != null }}, flagged ${flagged.size}, " +
            "with pictures ${qs.count { it.images.isNotEmpty() }}, options ${qs.groupingBy { it.options.size }.eachCount().toSortedMap()}")
        println("   flags ${flagged.flatMap { it.flags }.groupingBy { it }.eachCount()}")
        println("   sections ${qs.flatMap { it.sections.keys }.groupingBy { it }.eachCount()}  meta ${qs.flatMap { it.meta.keys }.groupingBy { it }.eachCount()}")
        val numbers = qs.map { it.number }
        val gaps = numbers.zipWithNext().filter { (a, b) -> b != a + 1 && b != 1 }
        if (gaps.isNotEmpty()) println("   numbering jumps: ${gaps.take(12)}")
        flagged.take(show).forEach { q ->
            println("   -- Q${q.number} p${q.page} ${q.flags}  answer=${q.answerIndex} pdf=\"${q.answerText ?: ""}\"")
            println("      ${q.stem.take(160)}")
            q.options.forEachIndexed { k, o -> println("      ${'A' + k}) ${o.take(100)}") }
        }
        jsonOut?.writeText(json.encodeToString(qs))
        linesOut?.writeText(json.encodeToString(cleaned))
    }
}
