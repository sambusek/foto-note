package com.sambusek.fotonote

import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.material3.IconButton
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.ui.draw.drawBehind
import androidx.compose.material3.Checkbox
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.ui.draw.rotate
import android.content.Context
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.platform.LocalContext
import androidx.activity.compose.BackHandler
import androidx.compose.material3.Icon
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Editor del layout delle note di una sessione: campi con nome, tipo e posizione. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LayoutScreen(
    initial: List<NoteField>,
    sources: List<FieldSource>,
    onDone: (List<NoteField>) -> Unit,
    onCancel: () -> Unit,
    title: String = "Campi e layout",
    onSaveAsTemplate: ((String, List<NoteField>) -> Unit)? = null,
) {
    val fields = remember { mutableStateListOf<NoteField>().apply { addAll(initial) } }
    var askTemplate by remember { mutableStateOf(false) }
    BackHandler { onCancel() }

    fun cleaned() = fields.filter { it.auto || it.label.isNotBlank() }
        .map { it.copy(label = it.label.trim(), text = it.text.trim(), choices = it.options.joinToString(", ")) }

    if (askTemplate && onSaveAsTemplate != null) PromptDialog(
        title = "Salva come template",
        message = "I campi di questo layout diventano un template riutilizzabile nei prossimi sopralluoghi.",
        placeholder = "Nome del template",
        confirm = "Salva",
        onConfirm = { askTemplate = false; onSaveAsTemplate(it, cleaned()) },
        onDismiss = { askTemplate = false },
    )

    AppScreen(
        maxWidth = ReadableWidth,
        title = title,
        subtitle = if (title != "Campi e layout") "Campi del template" else null,
        onBack = onCancel,
        actions = {
            if (onSaveAsTemplate != null) OverflowMenu(listOf("Salva come template…" to { askTemplate = true }))
            BarAction("Salva", { onDone(cleaned()) }, primary = true)
        },
    ) {
        Column(
            Modifier
                .verticalScroll(rememberScrollState())
                .padding(start = 12.dp, end = 12.dp, bottom = 16.dp)
        ) {
            Caption(
                "I testi stanno in due strisce aggiunte sopra e sotto la foto, mai sopra la foto. " +
                    "I campi automatici (*) compaiono da soli su tutte le foto."
            )
            if (sources.isNotEmpty()) CopyFromButton(sources) { src ->
                fields.clear()
                fields += src.fields
            }
            // due pagine: cosa si compila (Campi) e dove si stampa (Layout)
            var tab by remember { mutableStateOf(0) }
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                listOf("Campi", "Layout").forEachIndexed { i, l ->
                    SegmentedButton(selected = tab == i, onClick = { tab = i }, shape = SegmentedButtonDefaults.itemShape(i, 2)) { Text(l) }
                }
            }
            if (tab == 1) Section("Layout") { LayoutBoard(fields) }
            else Section("Campi") {
                val list = fields.filter { it.kind != FieldKind.COMBINED }
                if (list.isEmpty()) Caption(
                    "Nessun campo: sulle foto ci sarà solo la nota, nella banda inferiore. " +
                        "Aggiungi un campo o copia lo schema di un template o di un sopralluogo precedente."
                )
                else Caption("Qui definisci cosa si compila; nella pagina Layout scegli dove si stampa.")
                fun move(i: Int, d: Int) {
                    // l'ordine dei campi è quello del pannello dell'editor
                    val a = fields.indexOf(list[i]); val b = fields.indexOf(list[i + d])
                    val x = fields[a]; fields[a] = fields[b]; fields[b] = x
                }
                list.forEachIndexed { i, f ->
                    key(f.id) {
                        if (i > 0) ListDivider()
                        FieldEditor(
                            f, onChange = { n -> val k = fields.indexOfFirst { it.id == f.id }; if (k >= 0) fields[k] = n },
                            onRemove = {
                                val l = fields.filter { it.id != f.id }.map { o -> if (f.id in o.parts) o.copy(parts = o.parts - f.id) else o }
                                fields.clear(); fields.addAll(LayoutOps.normalize(l))
                            },
                            onUp = if (i > 0) ({ move(i, -1) }) else null,
                            onDown = if (i < list.lastIndex) ({ move(i, 1) }) else null,
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                AddFieldButton { kind ->
                    val slot = (fields.filter { it.placed && it.pos == kind.defaultPos }.maxOfOrNull { it.slot } ?: -1) + 1
                    fields += NoteField(
                        System.nanoTime().toString(), kind.defaultLabel, kind.defaultPos,
                        showLabel = !kind.auto, kind = kind, slot = slot,
                    )
                }
            }
        }
    }
}

@Composable
private fun FieldEditor(
    f: NoteField,
    onChange: (NoteField) -> Unit,
    onRemove: () -> Unit,
    onUp: (() -> Unit)? = null,
    onDown: (() -> Unit)? = null,
) {
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            KindPicker(f.kind, Modifier.weight(1f)) { k ->
                onChange(f.copy(kind = k, label = f.label.ifBlank { k.defaultLabel }, showLabel = !k.auto))
            }
            // ordine dei campi nel pannello dell'editor
            ToolIcon(AppIcons.Prev, "Sposta su", { onUp?.invoke() }, enabled = onUp != null, modifier = Modifier.rotate(90f))
            ToolIcon(AppIcons.Next, "Sposta giù", { onDown?.invoke() }, enabled = onDown != null, modifier = Modifier.rotate(90f))
            ToolIcon(AppIcons.Delete, "Elimina campo", onRemove)
        }
        Caption(f.kind.description)
        CompactField(
            f.label, { onChange(f.copy(label = it)) },
            if (f.auto) "Etichetta (facoltativa)" else "Nome del campo, es. Piano", Modifier.fillMaxWidth(),
        )
        when (f.kind) {
            FieldKind.CHOICE -> ChoiceEditor(f, onChange)
            FieldKind.FIXED -> CompactField(f.text, { onChange(f.copy(text = it)) }, "Testo da stampare su ogni foto")
            FieldKind.COUNTER -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Caption("Cifre minime", Modifier.padding(end = 4.dp))
                for (d in 2..5) FilterChip(
                    selected = f.digits == d, onClick = { onChange(f.copy(digits = d)) },
                    label = { Text("1".padStart(d, '0')) },
                )
            }
            else -> {}
        }
        if (f.kind == FieldKind.COUNTER) Caption("Oltre 99, 999… le cifre crescono da sole su tutte le foto.")
        // con l'etichetta: "Piano: 3"; senza: solo "3" (vale quando il campo si stampa da solo)
        SwitchRow("Mostra l'etichetta prima del testo", f.showLabel, { onChange(f.copy(showLabel = !f.showLabel)) })
        SwitchRow("In risalto: più grande e grassetto", f.highlight, { onChange(f.copy(highlight = !f.highlight)) })
        SwitchRow("Su riquadro colorato, testo in nero", f.framed, { onChange(f.copy(framed = !f.framed)) })
        if (f.highlight) Row(verticalAlignment = Alignment.CenterVertically) {
            Caption("Colore del risalto", Modifier.weight(1f))
            ColorDot(f.highlightColor ?: Overlay.YOLK) { onChange(f.copy(highlightColor = it)) }
        }
    }
}

/** Voci di un elenco di scelte: scritte a mano o importate da un file di testo / CSV. */
@Composable
private fun ChoiceEditor(f: NoteField, onChange: (NoteField) -> Unit) {
    val ctx = LocalContext.current
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        runCatching { ChoiceImport.read(ctx, uri) }
            .onSuccess { items ->
                if (items.isEmpty()) {
                    Toast.makeText(ctx, "Nessuna voce trovata nel file", Toast.LENGTH_SHORT).show()
                } else {
                    val merged = (f.options + items).distinct()
                    onChange(f.copy(choices = merged.joinToString(", ")))
                    Toast.makeText(ctx, "${merged.size - f.options.size} voci aggiunte", Toast.LENGTH_SHORT).show()
                }
            }
            .onFailure { Toast.makeText(ctx, "File non leggibile: ${it.message}", Toast.LENGTH_LONG).show() }
    }
    CompactField(f.choices, { onChange(f.copy(choices = it)) }, "Voci separate da virgola, es. P3, P4, P5", singleLine = false, maxHeight = 96.dp)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Caption(if (f.options.isEmpty()) "Nessuna voce" else "${f.options.size} voci", Modifier.weight(1f))
        if (f.options.isNotEmpty()) BarAction("Svuota", { onChange(f.copy(choices = "", choiceColors = emptyMap())) })
        BarAction("Importa da file…", { importer.launch(ChoiceImport.MIME_TYPES) })
    }
    if (f.options.isNotEmpty()) ChoiceColors(f, onChange)
}

/** Colori di stampa disponibili (testo bianco su fascia nera). */
val PRINT_COLORS = listOf(
    "Bianco" to 0xFFFFFFFF.toInt(), "Giallo tuorlo" to 0xFFFFB81C.toInt(), "Verde" to 0xFF4CD964.toInt(), "Giallo" to 0xFFFFD60A.toInt(),
    "Arancio" to 0xFFFF9F0A.toInt(), "Rosso" to 0xFFFF453A.toInt(), "Azzurro" to 0xFF5AC8FA.toInt(),
    "Blu" to 0xFF4D7CFF.toInt(), "Viola" to 0xFFBF5AF2.toInt(), "Grigio" to 0xFF9A9A9A.toInt(),
)

/** Colore del testo sulla foto per ogni voce: si tocca il pallino e si sceglie. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChoiceColors(f: NoteField, onChange: (NoteField) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Caption(
            if (f.choiceColors.isEmpty()) "Colori delle voci: tutte bianche"
            else "Colori delle voci: " + f.options.filter { it in f.choiceColors }.size + " colorate",
            Modifier.weight(1f),
        )
        BarAction(if (open) "Chiudi" else "Colori…", { open = !open })
    }
    if (!open) return
    Caption("Il testo stampato sulla foto prende il colore della voce scelta.")
    for (o in f.options) {
        var menu by remember(o) { mutableStateOf(false) }
        val col = f.choiceColors[o] ?: PRINT_COLORS.first().second
        Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            Box {
                Box(
                    Modifier.size(28.dp).clip(CircleShape).background(Color(0xFF222222)).clickable { menu = true },
                    contentAlignment = Alignment.Center,
                ) { Box(Modifier.size(18.dp).clip(CircleShape).background(Color(col))) }
                DropdownMenu(menu, { menu = false }) {
                    for ((name, c) in PRINT_COLORS) DropdownMenuItem(
                        leadingIcon = { Box(Modifier.size(18.dp).clip(CircleShape).background(Color(0xFF222222)).padding(3.dp).clip(CircleShape).background(Color(c))) },
                        text = { Text(name) },
                        onClick = {
                            menu = false
                            // bianco = nessun colore particolare
                            onChange(f.copy(choiceColors = if (c == PRINT_COLORS.first().second) f.choiceColors - o else f.choiceColors + (o to c)))
                        },
                    )
                }
            }
            // anteprima su fondo nero, come sulla foto
            Text(
                o, color = Color(col), style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(start = 10.dp).clip(RoundedCornerShape(4.dp)).background(Color.Black).padding(horizontal = 8.dp, vertical = 3.dp),
            )
        }
    }
}

/** Lettura delle voci da un file .txt o .csv. */
object ChoiceImport {
    val MIME_TYPES = arrayOf(
        "text/plain", "text/csv", "text/comma-separated-values", "application/csv",
        "text/tab-separated-values", "application/vnd.ms-excel", "application/octet-stream",
    )

    /**
     * Una voce per riga (di un CSV si prende la prima colonna); se il file ha una sola riga,
     * le voci sono separate da virgola, punto e virgola o tabulazione. Righe vuote e doppioni
     * vengono scartati; le virgole dentro una voce diventano spazi.
     */
    fun read(c: Context, uri: Uri): List<String> {
        val text = c.contentResolver.openInputStream(uri)?.use { it.readLimited(2 * MB).decodeToString() }
            ?: error("impossibile aprirlo")
        val lines = text.removePrefix("\uFEFF").lines().map { it.trim() }.filter { it.isNotEmpty() }
        val sep = Regex("[;,\t]")
        val raw = if (lines.size == 1) lines[0].split(sep) else lines.map { it.split(sep).first() }
        return raw.map { it.trim().trim('"').trim().replace(",", " ") }.filter { it.isNotEmpty() }.distinct()
    }
}

/** Voci di menu per i tipi di campo: nome e spiegazione. */
@Composable
private fun KindMenuItems(onPick: (FieldKind) -> Unit) {
    for (k in FieldKind.entries.filter { it != FieldKind.COMBINED }) DropdownMenuItem(
        text = {
            Column {
                Text(k.label)
                Caption(k.description)
            }
        },
        onClick = { onPick(k) },
    )
}

/** Il tipo del campo; toccandolo se ne sceglie un altro. */
@Composable
private fun KindPicker(kind: FieldKind, modifier: Modifier, onPick: (FieldKind) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        // etichetta del tipo: fondo d'accento e testo a contrasto
        val cs = MaterialTheme.colorScheme
        Row(
            Modifier
                .clip(RoundedCornerShape(6.dp))
                .background(cs.primary)
                .clickable { open = true }
                .padding(start = 10.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Tipo: ${kind.label}", style = MaterialTheme.typography.titleSmall, color = cs.onPrimary)
            Icon(AppIcons.DropDown, "Cambia tipo", tint = cs.onPrimary)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            KindMenuItems { open = false; onPick(it) }
        }
    }
}

/** "Aggiungi campo…" con la scelta del tipo. */
@Composable
private fun AddFieldButton(onPick: (FieldKind) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        AppButton("Aggiungi campo…", { open = true }, primary = true)
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            KindMenuItems { open = false; onPick(it) }
        }
    }
}

/** Uno schema di campi da cui copiare: un template o un sopralluogo. */
class FieldSource(val title: String, val fields: List<NoteField>)

/** Copia lo schema dei campi da un template o da un sopralluogo (sostituisce quello attuale). */
@Composable
private fun CopyFromButton(sources: List<FieldSource>, onPick: (FieldSource) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box(Modifier.padding(top = 8.dp)) {
        AppButton("Copia i campi da…", { open = true })
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            for (src in sources) DropdownMenuItem(
                text = {
                    Column {
                        Text(src.title)
                        Caption(src.fields.summary())
                    }
                },
                onClick = { open = false; onPick(src) },
            )
        }
    }
}

/** Dialogo per dare lo stesso testo a più foto: nota libera o uno dei campi del layout. */
@OptIn(ExperimentalMaterial3Api::class)
/** Chiave della nota libera in [MultiFieldsDialog]. */
const val NOTE_KEY = "\u0000nota"

/**
 * Modifica di più campi su più foto insieme. [initial]: per ogni campo (e [NOTE_KEY]) il valore comune
 * alle foto, o null se le foto hanno valori diversi. Si applicano solo i campi toccati.
 */
@Composable
fun MultiFieldsDialog(
    count: Int,
    fields: List<NoteField>,
    initial: Map<String, String?>,
    onConfirm: (Map<String, String>) -> Unit,
    onDismiss: () -> Unit,
) {
    val values = remember { mutableStateMapOf<String, String>().apply { initial.forEach { (k, v) -> put(k, v.orEmpty()) } } }
    val edited = remember { mutableStateListOf<String>() }
    val cs = MaterialTheme.colorScheme
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(12.dp),
        title = { Text("Campi di $count foto") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    "Cambia solo i campi che vuoi: gli altri, i disegni e il resto restano come sono. " +
                        "Un campo svuotato viene tolto da tutte le foto scelte.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                for ((key, label, options) in fields.map { Triple(it.id, it.label.ifBlank { it.kind.defaultLabel }, it.options) } +
                    listOf(Triple(NOTE_KEY, "Nota", emptyList()))) {
                    val mixed = initial[key] == null && key !in edited
                    Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            label, style = MaterialTheme.typography.labelLarge,
                            color = if (key in edited) cs.primary else cs.onSurfaceVariant,
                            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.width(84.dp).padding(end = 8.dp),
                        )
                        val change: (String) -> Unit = { v -> values[key] = v; if (key !in edited) edited.add(key) }
                        val hint = if (mixed) "Valori diversi" else if (options.isEmpty()) "Vuoto" else "Nessuna scelta"
                        if (key == NOTE_KEY) CompactField(values[key].orEmpty(), change, hint, Modifier.weight(1f), singleLine = false)
                        else ChoiceField(values[key].orEmpty(), change, hint, options, Modifier.weight(1f))
                        if (key in edited) IconButton({ edited.remove(key); values[key] = initial[key].orEmpty() }) {
                            Icon(AppIcons.Undo, "Lascia com'era")
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton({ onConfirm(edited.associateWith { values[it].orEmpty().trim() }) }, enabled = edited.isNotEmpty()) {
                Text(if (edited.isEmpty()) "Applica" else "Applica (${edited.size})")
            }
        },
        dismissButton = { TextButton(onDismiss) { Text("Annulla") } },
    )
}


/** Pallino del colore di stampa: toccandolo si sceglie dalla tavolozza. */
@Composable
fun ColorDot(color: Int, onPick: (Int) -> Unit) {
    var menu by remember { mutableStateOf(false) }
    Box {
        Row(
            Modifier.clip(RoundedCornerShape(6.dp)).clickable { menu = true }.padding(horizontal = 6.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(26.dp).clip(CircleShape).background(Color(0xFF222222)), contentAlignment = Alignment.Center) {
                Box(Modifier.size(16.dp).clip(CircleShape).background(Color(color)))
            }
            Text(
                PRINT_COLORS.firstOrNull { it.second == color }?.first ?: "Personalizzato",
                style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(start = 6.dp),
            )
        }
        DropdownMenu(menu, { menu = false }) {
            for ((name, c) in PRINT_COLORS) DropdownMenuItem(
                leadingIcon = { Box(Modifier.size(18.dp).clip(CircleShape).background(Color(0xFF222222)).padding(3.dp).clip(CircleShape).background(Color(c))) },
                text = { Text(name) },
                onClick = { menu = false; onPick(c) },
            )
        }
    }
}
