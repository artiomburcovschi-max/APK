package com.agenda.client

import android.graphics.Typeface
import android.transition.AutoTransition
import android.transition.TransitionManager
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import java.util.Locale

class SubjectAdapter : RecyclerView.Adapter<SubjectAdapter.VH>() {

    /** Учителя по предметам (ключ: нормализованное название, см. TeacherLookup). Задаётся экраном до submit(). */
    var teachers: Map<String, List<String>> = emptyMap()

    /** Тезы, введённые вручную (ThesisStore.all): ключ «семестр|предмет». Теза с портала лежит в самом предмете. Задаётся экраном до submit(). */
    var manualTheses: Map<String, Int> = emptyMap()

    /** Учитывать ли текстовые оценки в среднем (настройка). Задаётся экраном до submit(). */
    var includeTextMarks: Boolean = false

    private val items = mutableListOf<SubjectGrades>()
    private val expanded = mutableSetOf<String>() // какие карточки раскрыты (по ключу семестр|предмет)

    fun submit(newItems: List<SubjectGrades>) {
        items.clear()
        items.addAll(newItems)
        notifyDataSetChanged()
    }

    class VH(view: View) : RecyclerView.ViewHolder(view) {
        val tvSubject: TextView = view.findViewById(R.id.tvSubject)
        val tvAverage: TextView = view.findViewById(R.id.tvAverage)
        val tvScores: TextView = view.findViewById(R.id.tvScores)
        val tvDetails: TextView = view.findViewById(R.id.tvDetails)
        val llTextMarks: LinearLayout = view.findViewById(R.id.llTextMarks)
        val tvThesis: TextView = view.findViewById(R.id.tvThesis)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val v = LayoutInflater.from(parent.context).inflate(R.layout.item_subject, parent, false)
        return VH(v)
    }

    override fun getItemCount() = items.size

    override fun onBindViewHolder(holder: VH, position: Int) {
        val item = items[position]
        holder.tvSubject.text = item.subject
        val descriptor = Descriptors.isDescriptorSubject(item) // баллы по дескрипторам, а не оценки 1–10

        // подпись под названием: семестр · среднее · официальная оценка · дата последней оценки
        val parts = mutableListOf<String>()
        if (item.semester.isNotEmpty()) parts.add(item.semester)
        val counted = TextMarks.effectiveScores(item, includeTextMarks) // числа, а слова только если включена настройка
        if (descriptor && item.scores.isNotEmpty()) {
            parts.add("дескрипторы, не входят в средний")
        } else if (counted.isNotEmpty()) {
            parts.add(String.format(Locale.US, "среднее: %.2f", counted.average()))
        } else if (item.textMarks.isNotEmpty()) {
            parts.add("текстовые оценки, не входят в средний")
        } else {
            parts.add("нет оценок")
        }
        if (item.media.isNotEmpty()) parts.add(item.media)
        val lastDate = item.dates.lastOrNull()?.let { GradeDates.toDisplay(it) }
        if (lastDate != null) parts.add("последняя: $lastDate")
        // тренд: стрелка после подписи (только рост и падение) и пояснение в раскрытой карточке
        val trend = Trend.of(if (descriptor) emptyList() else item.scores)
        val subtitle = SpannableStringBuilder(parts.joinToString(" · "))
        val arrow = Trend.arrow(trend.direction)
        if (arrow.isNotEmpty()) {
            subtitle.append("  ")
            val start = subtitle.length
            subtitle.append(arrow)
            subtitle.setSpan(
                ForegroundColorSpan(GradeColors.forTrend(holder.itemView.context, trend.direction)),
                start, subtitle.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            )
            subtitle.setSpan(StyleSpan(Typeface.BOLD), start, subtitle.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        holder.tvAverage.text = subtitle

        bindTextMarks(holder, item.textMarks)
        bindThesis(holder, item)
        holder.tvScores.visibility = View.VISIBLE // карточки переиспользуются: прошлый предмет мог её скрыть

        if (item.scores.isEmpty()) {
            // Только текстовые оценки: числа справа не нужны, бейджи уже под названием. Совсем пусто: прочерк.
            if (item.textMarks.isEmpty()) {
                holder.tvScores.text = "—"
                holder.tvScores.setTextColor(ContextCompat.getColor(holder.itemView.context, R.color.wyg_text_hint))
            } else {
                holder.tvScores.visibility = View.GONE
            }
            holder.tvDetails.visibility = View.GONE
            holder.itemView.setOnClickListener(null)
            return
        }

        // каждая оценка своим цветом
        val sb = SpannableStringBuilder()
        item.scores.forEachIndexed { i, score ->
            if (i > 0) sb.append("  ")
            val start = sb.length
            sb.append(score.toString())
            sb.setSpan(
                ForegroundColorSpan(
                    if (descriptor) ContextCompat.getColor(holder.itemView.context, R.color.wyg_text_body)
                    else GradeColors.forScore(holder.itemView.context, score.toDouble())
                ),
                start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            )
        }
        holder.tvScores.text = sb

        // по нажатию на карточку раскрываем список "дата - оценка"
        val key = item.semester + "|" + item.subject
        if (key in expanded) {
            holder.tvDetails.visibility = View.VISIBLE
            holder.tvDetails.text = detailsText(item)
        } else {
            holder.tvDetails.visibility = View.GONE
        }
        holder.itemView.setOnClickListener {
            // Меняем только эту карточку и анимируем смену высоты (раньше перерисовывался весь список рывком)
            (holder.itemView.parent as? ViewGroup)?.let {
                TransitionManager.beginDelayedTransition(it, AutoTransition().setDuration(220))
            }
            if (expanded.add(key)) {
                holder.tvDetails.text = detailsText(item)
                holder.tvDetails.visibility = View.VISIBLE
            } else {
                expanded.remove(key)
                holder.tvDetails.visibility = View.GONE
            }
        }
    }

    /** Бейдж «Теза: 9» в рамке цветом оценки: сразу отличается от обычных оценок. Нет тезы: скрыт (карточки переиспользуются). */
    private fun bindThesis(holder: VH, item: SubjectGrades) {
        val thesis = SessionLogic.thesisOf(item, manualTheses)
        if (thesis == null) {
            holder.tvThesis.visibility = View.GONE
            return
        }
        holder.tvThesis.text = "Теза: ${thesis.value}"
        UiStyle.outlinePill(holder.tvThesis, GradeColors.forScore(holder.itemView.context, thesis.value.toDouble()))
        holder.tvThesis.visibility = View.VISIBLE
    }

    /** Текстовые оценки цветными «таблетками» по три в ряд: слова длинные, в одну строку они не помещаются. */
    private fun bindTextMarks(holder: VH, marks: List<TextMark>) {
        val box = holder.llTextMarks
        box.removeAllViews()
        if (marks.isEmpty()) {
            box.visibility = View.GONE
            return
        }
        box.visibility = View.VISIBLE
        val ctx = holder.itemView.context
        for (chunk in marks.chunked(3)) {
            val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
            for (mark in chunk) {
                val badge = TextView(ctx).apply {
                    text = mark.label
                    textSize = 13f
                    setTypeface(typeface, Typeface.BOLD)
                    UiStyle.tintPill(this, GradeColors.forTextMark(ctx, mark))
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply {
                        topMargin = UiStyle.dp(ctx, 8)
                        marginEnd = UiStyle.dp(ctx, 6)
                    }
                }
                row.addView(badge)
            }
            box.addView(row)
        }
    }

    private fun detailsText(item: SubjectGrades): String {
        val lines = item.scores.mapIndexed { i, score ->
            val date = item.dates.getOrNull(i)?.let { GradeDates.toDisplay(it) } ?: "дата неизвестна"
            "$date  —  $score"
        }
        val trend = Trend.describe(Trend.of(if (Descriptors.isDescriptorSubject(item)) emptyList() else item.scores))
        val names = TeacherLookup.forSubject(teachers, item.subject)
        val head = if (names.isEmpty()) emptyList() else listOf(
            (if (names.size == 1) "Учитель: " else "Учителя: ") + names.joinToString(", "), ""
        )
        val tail = if (trend == null) emptyList() else listOf("", trend)
        val words = if (item.textMarks.isEmpty()) emptyList() else listOf("", "Текстовые оценки: " + item.textMarks.joinToString(", ") { it.label })
        return (head + lines + words + tail).joinToString("\n")
    }
}
