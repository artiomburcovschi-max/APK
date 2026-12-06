package com.agenda.client

/**
 * Текстовые оценки-квалификативы (физкультура, Dezvoltare personală и т.п.): вместо числа 1–10 портал пишет слово.
 * code хранится в кэше на телефоне, менять строки нельзя. points: на что слово переводится, если человек
 * включил в настройках «Учитывать текстовые оценки в среднем» (по умолчанию они в средние не входят).
 */
enum class TextMark(val code: String, val label: String, val points: Int) {
    FOARTE_BINE("FB", "Foarte bine", 10),
    BINE("B", "Bine", 8),
    SUFICIENT("S", "Suficient", 6),
    INSUFICIENT("I", "Insuficient", 5);

    companion object {
        /** Неизвестный код (например, из кэша будущей версии) -> null, такую запись пропускаем. */
        fun fromCode(code: String?): TextMark? = entries.firstOrNull { it.code == code }
    }
}

/** Чистая логика текстовых оценок (без Android): разбор ячейки, шкала и подмешивание в средние. */
object TextMarks {

    /** Ключи уже без диакритики, в нижнем регистре, без точек: «Rău», «RAU», «F.B.» находят свою оценку. */
    private val aliases: Map<String, TextMark> = mapOf(
        "foarte bine" to TextMark.FOARTE_BINE, "fb" to TextMark.FOARTE_BINE,
        "bine" to TextMark.BINE, "b" to TextMark.BINE,
        "suficient" to TextMark.SUFICIENT, "s" to TextMark.SUFICIENT,
        "insuficient" to TextMark.INSUFICIENT, "i" to TextMark.INSUFICIENT, "rau" to TextMark.INSUFICIENT
    )

    /** Одно значение из ячейки -> текстовая оценка; всё, что не квалификатив (мусор, «Abs», пусто), -> null. */
    fun parse(token: String): TextMark? {
        val key = Descriptors.normalize(token).replace(".", "").replace(Regex("\\s+"), " ").trim()
        return aliases[key]
    }

    /**
     * Ячейка «LISTA_EVALUATION» -> (числовые оценки, текстовые оценки). Числа разбираются как раньше,
     * порядок чисел не меняется (по нему к оценкам привязываются даты), слова уезжают в отдельный список.
     */
    fun splitCell(text: String): Pair<List<Int>, List<TextMark>> {
        val scores = mutableListOf<Int>()
        val marks = mutableListOf<TextMark>()
        for (raw in text.split(",")) {
            val token = raw.trim()
            if (token.isEmpty()) continue
            val number = token.toIntOrNull()
            if (number != null) scores.add(number) else parse(token)?.let { marks.add(it) }
        }
        return scores to marks
    }

    /** Числа предмета, а при включённой настройке и переведённые в баллы текстовые оценки. */
    fun effectiveScores(item: SubjectGrades, include: Boolean): List<Int> =
        if (include) item.scores + item.textMarks.map { it.points } else item.scores

    /**
     * Предметы для расчётов (средние, график, цели): при include текстовые оценки дописываются к числам как баллы.
     * Даты не трогаем: у дописанных баллов их нет, и в динамику «по оценкам с датой» они не попадают.
     * Без include список возвращается как есть: текстовые оценки в расчёты не входят.
     */
    fun withMarks(items: List<SubjectGrades>, include: Boolean): List<SubjectGrades> =
        if (!include) items
        else items.map { if (it.textMarks.isEmpty()) it else it.copy(scores = effectiveScores(it, true)) }

    /** Подпись под средним: по какой шкале слова стали баллами. */
    fun scaleNote(): String = "Текстовые оценки учтены по шкале: Foarte bine = 10, Bine = 8, Suficient = 6, Insuficient / Rău = 5"
}
