package com.examprep.app.data

/**
 * Starting points for a new exam. Patterns change from year to year, so every value is editable and
 * the app says "check the latest official notice". NEET-PG follows the 2026 pattern printed in the
 * user's own 2026 paper (180 questions, 3 h 30, +4/−1).
 */
enum class ExamPreset(
    val label: String,
    val medical: Boolean,
    val marksCorrect: Double,
    val marksWrong: Double,
    val paperQuestions: Int,
    val paperMinutes: Int,
    val optionsPerQuestion: Int,
    val note: String,
) {
    NEET_PG("NEET-PG", true, 4.0, -1.0, 180, 210, 4, "180 questions in 3 h 30 min, +4 / −1."),
    INI_CET("INI-CET", true, 1.0, -1.0 / 3, 200, 180, 4, "200 questions in 3 hours, +1 / −⅓."),
    FMGE("FMGE", true, 1.0, 0.0, 300, 300, 4, "300 questions in two parts of 150 (2 h 30 min each), no negative marking."),
    CUSTOM("Any other exam", false, 1.0, 0.0, 100, 120, 4, "Set your own marking and paper length.");

    val subjects: List<String> get() = if (medical) MEDICAL_SUBJECTS else emptyList()

    fun toExam(name: String = label) = ExamEntity(
        name = name,
        preset = this.name,
        marksCorrect = marksCorrect,
        marksWrong = marksWrong,
        paperQuestions = paperQuestions,
        paperMinutes = paperMinutes,
        optionsPerQuestion = optionsPerQuestion,
        relatedTerms = medical,
    )

    companion object {
        /** The 19 subjects of the Indian medical PG / FMGE syllabus. */
        val MEDICAL_SUBJECTS = listOf(
            "Anatomy", "Physiology", "Biochemistry", "Pathology", "Pharmacology", "Microbiology",
            "Forensic Medicine", "Community Medicine (PSM)", "ENT", "Ophthalmology", "Medicine", "Surgery",
            "Obstetrics & Gynaecology", "Paediatrics", "Orthopaedics", "Dermatology", "Psychiatry",
            "Anaesthesia", "Radiology",
        )

        fun of(name: String): ExamPreset = entries.firstOrNull { it.name == name } ?: CUSTOM
    }
}

/** Common marking schemes offered as one-tap choices. */
val MARKING_CHOICES: List<Pair<Double, Double>> = listOf(4.0 to -1.0, 1.0 to -1.0 / 3, 2.0 to -2.0 / 3, 1.0 to -0.25, 1.0 to 0.0)

/** "4", "0.25", "⅓", "⅔", "1.5" */
fun formatMark(v: Double): String {
    val a = kotlin.math.abs(v)
    val thirds = a * 3
    if (kotlin.math.abs(thirds - Math.round(thirds)) < 1e-6 && Math.round(thirds) % 3 != 0L) {
        val whole = (Math.round(thirds) / 3).toInt()
        val frac = if (Math.round(thirds) % 3 == 1L) "⅓" else "⅔"
        return if (whole == 0) frac else "$whole$frac"
    }
    return if (a == Math.floor(a)) a.toLong().toString() else "%.2f".format(a).trimEnd('0').trimEnd('.')
}

/** "+4 / −1", "+1 / −⅓", "+1 / 0" */
fun formatMarking(correct: Double, wrong: Double): String =
    "+${formatMark(correct)} / " + if (wrong < 0) "−${formatMark(wrong)}" else "0"

/** "3 h 30 min", "45 min" */
fun formatMinutes(min: Int): String = when {
    min >= 60 && min % 60 == 0 -> "${min / 60} h"
    min >= 60 -> "${min / 60} h ${min % 60} min"
    else -> "$min min"
}

/** "+4 / −1 · 180 Q · 3 h 30 min" */
fun ExamEntity.patternSummary(): String =
    "${formatMarking(marksCorrect, marksWrong)} · $paperQuestions Q · ${formatMinutes(paperMinutes)}"

/** Score text with up to two decimals and a typographic minus: "52", "−2.33". */
fun formatScore(v: Double): String {
    val r = Math.round(v * 100) / 100.0
    val t = if (r == Math.floor(r)) r.toLong().toString() else "%.2f".format(r).trimEnd('0').trimEnd('.')
    return t.replace('-', '−')
}
