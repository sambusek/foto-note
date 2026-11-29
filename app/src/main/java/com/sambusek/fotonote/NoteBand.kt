package com.sambusek.fotonote

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint

/**
 * Dove si stampa un campo: banda superiore o inferiore. Gli angoli vengono dalle versioni
 * precedenti e si leggono come la banda dello stesso lato.
 */
enum class FieldPos(val label: String, val short: String) {
    TOP("Banda superiore", "Banda sup."),
    BOTTOM("Banda inferiore", "Banda inf."),
    TL("Angolo superiore sinistro", "Ang. sup. sx"),
    TR("Angolo superiore destro", "Ang. sup. dx"),
    BL("Angolo inferiore sinistro", "Ang. inf. sx"),
    BR("Angolo inferiore destro", "Ang. inf. dx");

    /** La banda a cui appartiene la posizione. */
    val band: FieldPos get() = if (this == TOP || this == TL || this == TR) TOP else BOTTOM
}

/** Tipo di campo: da compilare foto per foto (testo libero o elenco) oppure automatico. */
enum class FieldKind(
    val label: String,
    val description: String,
    val defaultLabel: String,
    val defaultPos: FieldPos,
) {
    INPUT("Testo libero", "Lo scrivi tu, foto per foto", "", FieldPos.BOTTOM),
    CHOICE("Elenco di scelte", "Su ogni foto scegli una voce dall'elenco che definisci qui", "", FieldPos.BOTTOM),
    DATE("Data dello scatto", "Automatico: la data della foto", "Data", FieldPos.TOP),
    TIME("Ora dello scatto", "Automatico: l'ora della foto", "Ora", FieldPos.TOP),
    SESSION("Nome del sopralluogo", "Automatico: il nome di questa sessione", "Sopralluogo", FieldPos.TOP),
    USER("Nome utente", "Automatico: il tuo nome, impostato nell'app", "Redatto da", FieldPos.BOTTOM),
    FIXED("Etichetta fissa", "Automatico: lo stesso testo su tutte le foto", "Etichetta", FieldPos.TOP),
    COUNTER(
        "Numero progressivo", "Lo assegni tu foto per foto (es. 001, 002…); un numero già usato nella sessione non si può ripetere",
        "Numero", FieldPos.BOTTOM,
    ),
    COMBINED(
        "Gruppo concatenato", "Unisce i campi scelti in una sola riga, es. 3_Bagno_012",
        "Codice", FieldPos.BOTTOM,
    );

    /** Vero per i campi che si compilano da soli su tutte le foto. */
    val auto: Boolean get() = this != INPUT && this != CHOICE && this != COUNTER
}

/**
 * Un campo del layout di una sessione (es. "Piano", "Stanza") con la sua posizione.
 * Con [showLabel] il testo è stampato come "Piano: 3", altrimenti solo "3".
 * [text] è il testo dell'etichetta fissa ([FieldKind.FIXED]).
 */
data class NoteField(
    val id: String,
    val label: String,
    val pos: FieldPos,
    val showLabel: Boolean = true,
    val kind: FieldKind = FieldKind.INPUT,
    val text: String = "",
    /** Voci di un campo [FieldKind.CHOICE], scritte separate da virgole (es. "P3, P4"). */
    val choices: String = "",
    /** Campi uniti da un [FieldKind.COMBINED], nell'ordine, e il separatore fra i valori. */
    val parts: List<String> = emptyList(),
    val separator: String = "_",
    /** Falso: il campo non è nel layout (si compila ma non si stampa). */
    val placed: Boolean = true,
    /** Ordine nella casella del layout (una riga per elemento). */
    val slot: Int = 0,
    /** In risalto sulla foto: più grande, in grassetto, nel colore [highlightColor]. */
    val highlight: Boolean = false,
    /** Colore del testo in risalto (ARGB); null = giallo tuorlo. */
    val highlightColor: Int? = null,
    /** Colore del testo per voce di un campo a scelta (voce → colore ARGB); le voci assenti restano bianche. */
    val choiceColors: Map<String, Int> = emptyMap(),
    /** Cifre di un [FieldKind.COUNTER] (2 → 01); crescono da sole quando i numeri superano 99, 999… */
    val digits: Int = 2,
    /** Cornice dagli angoli smussati attorno al campo sulla foto. */
    val framed: Boolean = false,
) {
    val auto: Boolean get() = kind.auto
    /** Il numero [n] scritto con le cifre del campo. */
    fun number(n: Int): String = n.toString().padStart(digits.coerceIn(1, 9), '0')
    val options: List<String> get() = choices.split(",").map { it.trim() }.filter { it.isNotEmpty() }.distinct()
}

/** Valori dei campi automatici: data e ora dello scatto, nome del sopralluogo, etichette fisse. */
object AutoFields {
    fun resolve(
        fields: List<NoteField>, values: Map<String, String>, sessionName: String, takenMillis: Long,
        userName: String,
    ): Map<String, String> {
        if (fields.none { it.auto || it.kind == FieldKind.COUNTER }) return values
        val out = values.toMutableMap()
        val date = java.util.Date(takenMillis)
        for (f in fields) when (f.kind) {
            FieldKind.INPUT, FieldKind.CHOICE -> {}
            // sempre con le cifre attuali del campo, anche se il numero era stato salvato con meno cifre
            FieldKind.COUNTER -> values[f.id]?.trim()?.toIntOrNull()?.let { out[f.id] = f.number(it) }
            FieldKind.DATE -> out[f.id] = java.text.SimpleDateFormat("dd/MM/yyyy", java.util.Locale.ITALY).format(date)
            FieldKind.TIME -> out[f.id] = java.text.SimpleDateFormat("HH:mm", java.util.Locale.ITALY).format(date)
            FieldKind.SESSION -> out[f.id] = sessionName
            FieldKind.USER -> out[f.id] = userName
            FieldKind.FIXED -> out[f.id] = f.text
            FieldKind.COMBINED -> {}
        }
        // i campi concatenati per ultimi, quando gli altri valori sono pronti (i vuoti si saltano)
        for (f in fields) if (f.kind == FieldKind.COMBINED) {
            out[f.id] = f.parts.mapNotNull { out[it]?.trim()?.takeIf { v -> v.isNotEmpty() } }.joinToString(f.separator)
        }
        return out
    }
}

/**
 * Striscia nera aggiunta sopra o sotto la foto, divisa in tre caselle:
 * angolo sinistro (20%), banda centrale (60%), angolo destro (20%).
 * Il testo è bianco, di dimensione proporzionale alla foto.
 */
/** Segna il tratto di testo da incorniciare, nel colore del testo. */
class FrameMark(val color: Int)

class Strip private constructor(
    private val cells: List<Pair<Float, StaticLayout>>, // x di partenza e testo
    private val pad: Float,
    private val width: Int,
    val height: Int,
    private val textSize: Float,
) {
    fun draw(canvas: Canvas, top: Float) {
        canvas.drawRect(0f, top, width.toFloat(), top + height, BG)
        for ((x, layout) in cells) {
            canvas.save()
            canvas.translate(x, top + pad)
            drawFrames(canvas, layout)
            layout.draw(canvas)
            canvas.restore()
        }
    }

    /**
     * Riquadri pieni dagli angoli smussati sotto i tratti segnati con [FrameMark], riga per riga,
     * centrati sull'altezza delle maiuscole e delle cifre, con lo stesso margine su ogni lato.
     */
    private fun drawFrames(canvas: Canvas, layout: StaticLayout) {
        val text = layout.text as? android.text.Spanned ?: return
        val marks = text.getSpans(0, text.length, FrameMark::class.java)
        if (marks.isEmpty()) return
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        val cap = android.graphics.Rect()
        for (m in marks) {
            p.color = m.color
            val s = text.getSpanStart(m)
            val e = text.getSpanEnd(m)
            // la dimensione vera del testo segnato (es. più grande se in risalto)
            val tp = TextPaint(layout.paint)
            text.getSpans(s, e, android.text.style.MetricAffectingSpan::class.java)
                .filter { text.getSpanStart(it) <= s && text.getSpanEnd(it) >= e }
                .forEach { it.updateMeasureState(tp) }
            tp.getTextBounds("H", 0, 1, cap)
            val capH = -cap.top.toFloat()
            val m2 = tp.textSize * 0.32f
            val r = tp.textSize * 0.28f
            for (line in layout.getLineForOffset(s)..layout.getLineForOffset(e)) {
                val a = maxOf(s, layout.getLineStart(line))
                val b = minOf(e, layout.getLineEnd(line))
                if (b <= a) continue
                // estremi del solo testo, senza spazi finali
                var end = b
                while (end > a && text[end - 1].isWhitespace()) end--
                if (end <= a) continue
                val x1 = layout.getPrimaryHorizontal(a)
                val x2 = layout.getPrimaryHorizontal(end).let { if (it <= x1) layout.getLineRight(line) else it }
                val base = layout.getLineBaseline(line).toFloat()
                canvas.drawRoundRect(x1 - m2, base - capH - m2, x2 + m2, base + m2, r, r, p)
            }
        }
    }

    companion object {
        /** Striscia a tutta larghezza, testo allineato a sinistra; null se non c'è testo. */
        fun band(text: CharSequence, imageWidth: Int, imageHeight: Int): Strip? = create(text, "", "", imageWidth, imageHeight, full = true)

        const val SIDE = 0.20f // larghezza di ciascun angolo; il centro ha il resto
        private val BG = Paint().apply { color = Color.BLACK; style = Paint.Style.FILL }

        fun create(left: CharSequence, center: CharSequence, right: CharSequence, imageWidth: Int, imageHeight: Int, full: Boolean = false): Strip? {
            if (imageWidth <= 0 || (left.isBlank() && center.isBlank() && right.isBlank())) return null
            val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                textSize = minOf(imageWidth, imageHeight) * 0.026f
                typeface = Typeface.create("sans-serif", Typeface.NORMAL)
            }
            val pad = paint.textSize * 0.6f
            val side = imageWidth * SIDE
            val mid = imageWidth - 2 * side
            val specs = if (full) listOf(Triple(left.trim(), 0f to imageWidth.toFloat(), Layout.Alignment.ALIGN_NORMAL)) else listOf(
                Triple(left.trim(), 0f to side, Layout.Alignment.ALIGN_NORMAL),
                Triple(center.trim(), side to mid, Layout.Alignment.ALIGN_CENTER),
                Triple(right.trim(), side + mid to side, Layout.Alignment.ALIGN_OPPOSITE),
            )
            val cells = specs.filter { it.first.isNotEmpty() }.map { (text, box, align) ->
                val w = (box.second - 2 * pad).toInt().coerceAtLeast(1)
                (box.first + pad) to StaticLayout.Builder.obtain(text, 0, text.length, paint, w)
                    .setAlignment(align)
                    .setLineSpacing(0f, 1.15f)
                    .build()
            }
            val h = (cells.maxOf { it.second.height } + 2 * pad).toInt()
            return Strip(cells, pad, imageWidth, h, paint.textSize)
        }
    }
}

/**
 * Tutti i testi di una foto, sempre nello spazio aggiunto e mai sopra la foto.
 * La nota libera va nella banda inferiore (al centro); i campi nella casella scelta.
 */
/** Campi che fanno parte di un gruppo concatenato. */
fun grouped(fields: List<NoteField>): Set<String> =
    fields.filter { it.kind == FieldKind.COMBINED }.flatMap { it.parts }.toSet()

class Overlay private constructor(private val top: Strip?, private val bottom: Strip?) {
    val topH: Int get() = top?.height ?: 0
    val bottomH: Int get() = bottom?.height ?: 0

    /** Disegna le strisce; l'origine del canvas è l'angolo in alto a sinistra della foto. */
    fun draw(canvas: Canvas, photoH: Float) {
        top?.draw(canvas, -topH.toFloat())
        bottom?.draw(canvas, photoH)
    }

    companion object {
        /** Giallo tuorlo dei campi in risalto. */
        const val YOLK = 0xFFFFB81C.toInt()

        private fun lines(band: FieldPos, fields: List<NoteField>, values: Map<String, String>): List<CharSequence> =
            // i campi uniti in una catena si stampano solo dentro la catena; quelli fuori dal layout mai
            fields.filter { it.pos.band == band && it.placed && it.id !in grouped(fields) }
                .sortedWith(compareBy({ it.pos.ordinal }, { it.slot }))
                .mapNotNull { f ->
                    val v = values[f.id]?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                    val b = android.text.SpannableStringBuilder()
                    if (f.showLabel && f.label.isNotBlank()) b.append("${f.label.trim()}: ")
                    if (f.kind == FieldKind.COMBINED) {
                        // catena: ogni campo a scelta porta il colore della sua voce
                        f.parts.mapNotNull { id -> fields.firstOrNull { it.id == id } }
                            .mapNotNull { p -> values[p.id]?.trim()?.takeIf { it.isNotEmpty() }?.let { p to it } }
                            .forEachIndexed { i, (p, pv) ->
                                if (i > 0) b.append(f.separator)
                                val start = b.length
                                b.appendColored(pv, p.choiceColors[pv])
                                // un campo con cornice resta incorniciato anche dentro la catena
                                if (p.framed && !f.framed) b.frame(start, b.length, p.choiceColors[pv] ?: Color.WHITE)
                            }
                    } else {
                        // il colore della voce scelta vale per tutto il campo, etichetta compresa
                        val color = f.choiceColors[v]
                        b.append(v)
                        if (color != null) b.setSpan(android.text.style.ForegroundColorSpan(color), 0, b.length, SPAN)
                    }
                    if (f.highlight) {
                        // in risalto: più grande e grassetto; giallo tuorlo se la voce non ha un suo colore
                        b.setSpan(android.text.style.RelativeSizeSpan(1.4f), 0, b.length, SPAN)
                        b.setSpan(android.text.style.StyleSpan(Typeface.BOLD), 0, b.length, SPAN)
                        if (b.getSpans(0, b.length, android.text.style.ForegroundColorSpan::class.java).isEmpty())
                            b.setSpan(android.text.style.ForegroundColorSpan(f.highlightColor ?: YOLK), 0, b.length, SPAN)
                    }
                    if (f.framed) {
                        val c = b.getSpans(0, b.length, android.text.style.ForegroundColorSpan::class.java)
                            .lastOrNull { b.getSpanStart(it) == 0 && b.getSpanEnd(it) == b.length }?.foregroundColor ?: Color.WHITE
                        b.frame(0, b.length, c)
                    }
                    b
                }

        private const val SPAN = android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE

        /** Riquadro nel colore [color] con il testo in nero a contrasto. */
        private fun android.text.SpannableStringBuilder.frame(start: Int, end: Int, color: Int) {
            setSpan(FrameMark(color), start, end, SPAN)
            setSpan(android.text.style.ForegroundColorSpan(Color.BLACK), start, end, SPAN)
        }

        private fun android.text.SpannableStringBuilder.appendColored(text: String, color: Int?) {
            val start = length
            append(text)
            if (color != null) setSpan(android.text.style.ForegroundColorSpan(color), start, length, SPAN)
        }

        private fun List<CharSequence>.joinSpans(sep: String): CharSequence =
            android.text.SpannableStringBuilder().also { b -> forEachIndexed { i, t -> if (i > 0) b.append(sep); b.append(t) } }

        fun create(
            note: String, fields: List<NoteField>, values: Map<String, String>,
            imageWidth: Int, imageHeight: Int,
        ): Overlay {
            val top = lines(FieldPos.TOP, fields, values).joinSpans(SEP)
            val bottom = listOf(lines(FieldPos.BOTTOM, fields, values).joinSpans(SEP), note.trim())
                .filter { it.isNotEmpty() }.joinSpans("\n")
            return Overlay(Strip.band(top, imageWidth, imageHeight), Strip.band(bottom, imageWidth, imageHeight))
        }

        private const val SEP = "   ·   "

        /** Tutti i testi in una riga sola (per i metadati); vuoto se non c'è nulla. */
        fun describe(note: String, fields: List<NoteField>, values: Map<String, String>): String =
            (listOf(FieldPos.TOP, FieldPos.BOTTOM).flatMap { lines(it, fields, values) } +
                listOfNotNull(note.trim().takeIf { it.isNotEmpty() })).joinToString("; ")
    }
}
