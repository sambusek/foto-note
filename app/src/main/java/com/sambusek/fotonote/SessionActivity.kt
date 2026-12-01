package com.sambusek.fotonote

import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.foundation.layout.width
import androidx.compose.ui.draw.rotate
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.material3.Switch
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.DropdownMenu
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.layout.size
import androidx.compose.ui.draw.clip
import androidx.compose.material3.TextButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.IconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AlertDialog
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Una sessione di sopralluogo. In corso: l'area di staging con le foto da annotare.
 * Chiusa: le foto consolidate, con ZIP e report PDF.
 */
class SessionActivity : ComponentActivity() {
    private val tick = mutableIntStateOf(0)

    companion object {
        fun intent(c: Context, id: String): Intent = Intent(c, SessionActivity::class.java).putExtra("id", id)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val id = intent.getStringExtra("id") ?: return finish()
        setContent { AppTheme { SessionScreen(id, tick, onClose = { finish() }) } }
    }

    override fun onResume() {
        super.onResume()
        tick.intValue++
    }
}

private val dateTimeFmt = SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.ITALY)
private val timeFmt = SimpleDateFormat("HH:mm", Locale.ITALY)

@Composable
private fun SessionScreen(id: String, tick: MutableIntState, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val session = remember(tick.intValue) { SessionStore.get(ctx, id) }
    SessionOps.busy?.let { ProgressDialog(it, SessionOps.progress) }
    when {
        session == null -> AppScreen("Sopralluogo", onBack = onClose) {
            CenterMessage("Questa sessione non esiste più.", Modifier.fillMaxWidth())
        }
        session.open -> StagingScreen(session, tick, onClose)
        else -> ClosedScreen(session, tick, onClose)
    }
}

private fun openCamera(ctx: Context) {
    runCatching { ctx.startActivity(Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA)) }
        .onFailure { Toast.makeText(ctx, "Apri la fotocamera dal telefono", Toast.LENGTH_SHORT).show() }
}

// ------------------------------------------------------------------ sessione in corso

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun StagingScreen(s: Session, tick: MutableIntState, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val t = tick.intValue
    fun refresh() { tick.intValue++ }

    val photos = remember(t) { SessionStore.photos(ctx, s) }
    // campi che si possono precompilare per i nuovi scatti
    val presetFields = s.fields.filter { it.kind == FieldKind.INPUT || it.kind == FieldKind.CHOICE }
    var editPreset by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
    if (renaming) PromptDialog(
        title = "Rinomina il sopralluogo",
        message = "Le prossime versioni e il consolidamento useranno la cartella con il nuovo nome" +
            (if (s.versions.isNotEmpty()) "; le versioni già emesse restano dove sono." else "."),
        placeholder = "Nome del sopralluogo",
        confirm = "Rinomina",
        initial = s.name,
        onConfirm = { n ->
            renaming = false
            val r = SessionStore.rename(ctx, SessionStore.get(ctx, s.id) ?: s, n)
            refresh()
            Toast.makeText(ctx, "Cartella: ${r.folder}", Toast.LENGTH_SHORT).show()
        },
        onDismiss = { renaming = false },
    )
    if (editPreset) PresetDialog(
        presetFields, s.currentPreset,
        onSave = { v ->
            editPreset = false
            val now = SessionStore.get(ctx, s.id) ?: s
            SessionStore.save(ctx, now.copy(presets = now.presets + Preset(System.currentTimeMillis(), v)))
            refresh()
            Toast.makeText(
                ctx, if (v.isEmpty()) "Precompilazione disattivata" else "Precompilazione attiva per i prossimi scatti",
                Toast.LENGTH_SHORT,
            ).show()
        },
        onDismiss = { editPreset = false },
    )
    val annotated by produceState(emptySet<String>(), photos, t) {
        value = withContext(Dispatchers.IO) {
            photos.filter { AnnotationStore.hasContent(ctx, it.uri) }.map { it.uri.toString() }.toSet()
        }
    }
    val included = photos.count { it.uri.toString() !in s.excluded }

    var picking by remember { mutableStateOf(false) }      // aggiunta di foto già scattate
    var replacing by remember { mutableStateOf<Uri?>(null) }  // foto da sostituire con uno scatto migliore
    var layoutEdit by remember { mutableStateOf(false) }   // editor del layout delle note
    var selecting by remember { mutableStateOf(false) }    // selezione per il testo multiplo
    val selected = remember { mutableStateListOf<String>() }
    var multiOpen by remember { mutableStateOf(false) }
    var askClose by remember { mutableStateOf(false) }
    var askDiscard by remember { mutableStateOf(false) }
    var askVersion by remember { mutableStateOf(false) }
    // prima di emettere o consolidare: le foto rimaste senza numero progressivo
    var missing by remember { mutableStateOf<Pair<List<Uri>, Boolean>?>(null) }  // foto, true = consolidamento
    fun checkThen(closing: Boolean) {
        scope.launch {
            val m = withContext(Dispatchers.IO) { SessionStore.missingNumbers(ctx, s) }
            if (m.isEmpty()) { if (closing) askClose = true else askVersion = true } else missing = m to closing
        }
    }
    var editNote by remember { mutableStateOf(false) }
    var showReleases by remember { mutableStateOf(false) }

    fun endSelection() { selecting = false; selected.clear() }

    if (layoutEdit) {
        LayoutScreen(
            initial = s.fields,
            sources = remember { fieldSources(ctx, excludeSession = s.id) },
            onSaveAsTemplate = { name, f ->
                TemplateStore.create(ctx, name, f)
                Toast.makeText(ctx, "Template \"$name\" salvato", Toast.LENGTH_SHORT).show()
            },
            onDone = { SessionStore.save(ctx, s.copy(fields = it)); layoutEdit = false; refresh() },
            onCancel = { layoutEdit = false },
        )
        return
    }
    if (showReleases) {
        ReleasesScreen(s, onBack = { showReleases = false; tick.intValue++ })
        return
    }
    replacing?.let { old ->
        PhotoGrid(
            preselected = emptyList(), single = true, title = "Scegli la foto nuova", hidden = setOf(old),
            onDone = { sel ->
                val new = sel.first()
                val drawn = AnnotationStore.load(ctx, old)?.strokes?.isNotEmpty() == true
                scope.launch {
                    withContext(Dispatchers.IO) { SessionStore.replacePhoto(ctx, s, old, new) }
                    replacing = null
                    refresh()
                    Toast.makeText(
                        ctx,
                        "Foto sostituita: campi e nota sono passati alla nuova" + if (drawn) "; i disegni vanno rifatti" else "",
                        Toast.LENGTH_LONG,
                    ).show()
                }
            },
            onCancel = { replacing = null },
        )
        return
    }
    if (picking) {
        PhotoGrid(
            preselected = s.extra.map(Uri::parse),
            onDone = { sel ->
                val keys = sel.map { it.toString() }
                SessionStore.save(ctx, s.copy(extra = keys, excluded = s.excluded - keys.toSet(), removed = s.removed - keys.toSet()))
                picking = false
                refresh()
            },
            onCancel = { picking = false },
        )
        return
    }
    BackHandler(enabled = selecting) { endSelection() }

    if (askDiscard) ConfirmDialog(
        title = "Eliminare la sessione senza salvare?",
        text = "Il sopralluogo \"${s.name}\" e le annotazioni fatte finora andranno persi" +
            (if (s.versions.isNotEmpty()) ", insieme alle ${s.versions.size} versioni emesse" else "") +
            ". Le foto originali restano nella Galleria.",
        confirm = "Elimina",
        onConfirm = {
            askDiscard = false
            SessionOps.discard(ctx, s)
            Toast.makeText(ctx, "Sessione eliminata", Toast.LENGTH_SHORT).show()
            onClose()
        },
        dismiss = "Annulla",
        onDismiss = { askDiscard = false },
    )

    if (editNote) TextDialog(
        title = "Nota generale",
        message = "Va nella copertina del report PDF e, come file di testo, nello ZIP.",
        initial = s.generalNote,
        onConfirm = { SessionStore.save(ctx, s.copy(generalNote = it)); editNote = false; refresh() },
        onDismiss = { editNote = false },
    )

    missing?.let { (list, closing) ->
        MissingNumbersDialog(
            list.size, "in questo sopralluogo", "",
            onReview = {
                missing = null
                ctx.startActivity(EditorActivity.intent(ctx, list.first(), s.id, list))
            },
            onGo = { missing = null; if (closing) askClose = true else askVersion = true },
            onDismiss = { missing = null },
        )
    }

    if (askVersion) ConfirmDialog(
        title = "Emettere la versione ${s.nextVersion}?",
        text = "Le $included foto verranno salvate con disegni e testi attuali in Immagini › Pastashoot › " +
            "${s.folder}_v${s.nextVersion.toString().padStart(2, '0')}. " +
            "Potrai continuare a modificarle ed emettere altre versioni.",
        confirm = "Emetti",
        onConfirm = {
            askVersion = false
            SessionOps.emitVersion(ctx, s.id) { r, errors ->
                val msg = when {
                    r == null -> "Nessuna foto salvata"
                    errors == 0 -> "${r.label} emessa: ${r.items.size} foto"
                    else -> "${r.label} emessa: ${r.items.size} foto, $errors non riuscite"
                }
                Toast.makeText(ctx, msg, Toast.LENGTH_LONG).show()
                refresh()
                if (r != null) showReleases = true
            }
        },
        dismiss = "Annulla",
        onDismiss = { askVersion = false },
    )

    if (askClose) ConfirmDialog(
        title = "Consolidamento definitivo?",
        text = if (included == 0) "Non ci sono foto da salvare: la sessione verrà chiusa senza foto."
        else "Le $included foto verranno salvate con disegni e testi in Immagini › Pastashoot › ${s.folder}. " +
            "Dopo il consolidamento non si potranno più modificare. Le versioni già emesse restano.",
        confirm = "Consolida",
        onConfirm = {
            askClose = false
            SessionOps.close(ctx, s.id) { saved, errors ->
                val msg = when {
                    saved == 0 && errors == 0 -> "Sopralluogo chiuso senza foto"
                    errors == 0 -> "Consolidamento definitivo: $saved foto salvate"
                    else -> "Consolidamento definitivo: $saved foto salvate, $errors non riuscite"
                }
                Toast.makeText(ctx, msg, Toast.LENGTH_LONG).show()
                if (saved == 0 && errors == 0 && s.versions.isEmpty()) onClose() else refresh()
            }
        },
        dismiss = "Annulla",
        onDismiss = { askClose = false },
    )

    if (multiOpen) {
        val editable = s.fields.filter { !it.auto && it.kind != FieldKind.COUNTER }
        // valore comune alle foto scelte, o null se differiscono
        val initial = remember(selected.toList()) {
            val ann = selected.map { AnnotationStore.load(ctx, Uri.parse(it)) }
            (editable.map { it.id } + NOTE_KEY).associateWith { id ->
                ann.map { a -> if (id == NOTE_KEY) a?.note.orEmpty() else a?.values?.get(id).orEmpty() }.distinct().singleOrNull()
            }
        }
        MultiFieldsDialog(
            count = selected.size,
            fields = editable,
            initial = initial,
            onConfirm = { edits ->
                multiOpen = false
                val targets = selected.toList()
                scope.launch {
                    withContext(Dispatchers.IO) {
                        for (k in targets) {
                            val uri = Uri.parse(k)
                            val a = AnnotationStore.load(ctx, uri)
                            val vals = a?.values.orEmpty().toMutableMap()
                            edits.forEach { (id, v) -> if (id != NOTE_KEY) { if (v.isEmpty()) vals.remove(id) else vals[id] = v } }
                            AnnotationStore.saveDraft(ctx, uri, edits[NOTE_KEY] ?: a?.note.orEmpty(), a?.strokes.orEmpty(), vals)
                        }
                    }
                    Toast.makeText(ctx, "${edits.size} ${if (edits.size == 1) "campo aggiornato" else "campi aggiornati"} su ${targets.size} foto", Toast.LENGTH_SHORT).show()
                    endSelection()
                    refresh()
                }
            },
            onDismiss = { multiOpen = false },
        )
    }

    AppScreen(
        title = if (selecting) "${selected.size} selezionate" else s.name,
        subtitle = if (selecting) "Tocca le foto di cui cambiare i campi"
        else "${if (s.paused) "In pausa" else "In corso"} · $included foto · ${annotated.size} annotate",
        onBack = { if (selecting) endSelection() else onClose() },
        actions = {
            if (selecting) {
                BarAction("Tutte", {
                    selected.clear()
                    selected.addAll(photos.map { it.uri.toString() }.filter { it !in s.excluded })
                })
                BarAction("Campi…", { multiOpen = true }, primary = true, enabled = selected.isNotEmpty())
            }
        },
        toolbar = if (selecting) null else {
            {
                ToolIcon(
                    if (s.paused) AppIcons.Play else AppIcons.Pause,
                    if (s.paused) "Riprendi il sopralluogo" else "Metti in pausa",
                    { SessionStore.togglePause(ctx, s); refresh() },
                )
                ToolIcon(AppIcons.Camera, "Fotocamera", { openCamera(ctx) }, enabled = !s.paused)
                ToolIcon(AppIcons.TextFields, "Modifica i campi di più foto", { selecting = true }, enabled = included > 0)
                OverflowMenu(
                    listOfNotNull(
                        if (s.versions.isNotEmpty()) "Versioni emesse (${s.versions.size})…" to { showReleases = true } else null,
                        if (presetFields.isNotEmpty()) "Precompila i campi…" to { editPreset = true } else null,
                        "Rinomina…" to { renaming = true },
                        "Nota generale…" to { editNote = true },
                        "Aggiungi foto già scattate…" to { picking = true },
                        "Planimetrie…" to { ctx.startActivity(PlanActivity.intent(ctx, s.id)) },
                        "Campi e layout…" to { layoutEdit = true },
                        "Esporta per un altro telefono…" to {
                            SessionOps.exportPackage(ctx, s) { f ->
                                if (f == null) Toast.makeText(ctx, "Non sono riuscito a creare il pacchetto", Toast.LENGTH_LONG).show()
                                else Exporter.share(ctx, f, "application/zip", "Invia il sopralluogo")
                            }
                        },
                        "Elimina sessione…" to { askDiscard = true },
                    )
                )
            }
        },
        bottomBar = {
            if (!selecting) Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                Caption("Tocca una foto per annotarla, tienila premuta per escluderla.")
                Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AppButton("Emetti versione", { checkThen(false) }, Modifier.weight(1f), enabled = included > 0)
                    AppButton("Consolida definitivo", { checkThen(true) }, Modifier.weight(1f), primary = true)
                }
            }
        },
    ) {
        if (s.paused && !selecting) InfoBanner(
            AppIcons.Pause,
            "In pausa dalle ${timeFmt.format(Date(s.pauses.last().start))}: le foto scattate ora non entrano nel sopralluogo.",
            action = "Riprendi", onAction = { SessionStore.togglePause(ctx, s); refresh() },
        )
        val preset = s.currentPreset.filterKeys { k -> presetFields.any { it.id == k } }
        if (preset.isNotEmpty() && !selecting) InfoBanner(
            AppIcons.Tune,
            "Precompilati per i nuovi scatti: " + presetFields.filter { it.id in preset }
                .joinToString(" · ") { "${it.label.ifBlank { "Campo" }} ${preset[it.id]}" },
            action = "Modifica", onAction = { editPreset = true },
        )
        if (s.generalNote.isNotBlank() && !selecting) Text(
            "Nota generale: ${s.generalNote}",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth().clickable { editNote = true }.padding(horizontal = 12.dp, vertical = 4.dp),
        )
        if (photos.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CenterMessage("Ancora nessuna foto.\nScatta con la fotocamera: le foto compaiono qui.")
            }
            return@AppScreen
        }
        LazyVerticalGrid(
            columns = GridCells.Adaptive(ThumbSize),
            contentPadding = PaddingValues(GridGap),
            horizontalArrangement = Arrangement.spacedBy(GridGap),
            verticalArrangement = Arrangement.spacedBy(GridGap),
            modifier = Modifier.fillMaxSize(),
        ) {
            items(photos, key = { it.id }) { p ->
                val key = p.uri.toString()
                val excluded = key in s.excluded
                val isSelected = key in selected
                var menu by remember { mutableStateOf(false) }
                Box(
                    Modifier
                        .aspectRatio(1f)
                        .combinedClickable(
                            onClick = {
                                when {
                                    excluded -> Toast.makeText(
                                        ctx, "Foto esclusa dalle versioni: tienila premuta per riammetterla", Toast.LENGTH_SHORT
                                    ).show()
                                    selecting -> if (isSelected) selected.remove(key) else selected.add(key)
                                    else -> ctx.startActivity(EditorActivity.intent(ctx, p.uri, s.id))
                                }
                            },
                            onLongClick = { if (!selecting) menu = true },
                        )
                ) {
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        // esclusa: resta nel sopralluogo ma non entra nelle versioni
                        DropdownMenuItem(
                            text = { Text(if (excluded) "Riammetti nelle versioni" else "Escludi dalle versioni") },
                            onClick = {
                                menu = false
                                SessionStore.save(ctx, s.copy(excluded = if (excluded) s.excluded - key else s.excluded + key))
                                refresh()
                            },
                        )
                        // sostituita: uno scatto migliore prende campi e nota di questa
                        DropdownMenuItem(
                            text = { Text("Sostituisci con un'altra foto…") },
                            onClick = { menu = false; replacing = p.uri },
                        )
                        // tolta: sparisce dal sopralluogo, ma resta nella Galleria
                        DropdownMenuItem(
                            text = { Text("Togli dal sopralluogo") },
                            onClick = {
                                menu = false
                                SessionStore.save(
                                    ctx,
                                    if (key in s.extra) s.copy(extra = s.extra - key, excluded = s.excluded - key)
                                    else s.copy(removed = s.removed + key, excluded = s.excluded - key),
                                )
                                selected.remove(key)
                                refresh()
                                Toast.makeText(
                                    ctx, "Foto tolta dal sopralluogo: resta nella Galleria. Per riaverla: Aggiungi foto già scattate",
                                    Toast.LENGTH_LONG,
                                ).show()
                            },
                        )
                    }
                    PhotoThumb(p.uri, Modifier.fillMaxSize())
                    when {
                        excluded -> Box(
                            Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.65f)),
                            contentAlignment = Alignment.Center,
                        ) { Text("Esclusa", color = Color.White, style = MaterialTheme.typography.labelMedium) }
                        isSelected -> {
                            Box(Modifier.matchParentSize().selectedOverlay(true))
                            ThumbBadge(AppIcons.Check, Modifier.align(Alignment.TopEnd))
                        }
                        key in annotated -> ThumbBadge(AppIcons.Pen, Modifier.align(Alignment.TopEnd))
                    }
                }
            }
        }
    }
}

// ------------------------------------------------------------------ sessione chiusa

@Composable
private fun ClosedScreen(s: Session, tick: MutableIntState, onClose: () -> Unit) {
    val ctx = LocalContext.current
    var askDelete by remember { mutableStateOf(false) }
    var showReleases by remember { mutableStateOf(false) }
    val export = rememberExport(s)

    if (showReleases) {
        ReleasesScreen(s, onBack = { showReleases = false; tick.intValue++ })
        return
    }

    if (askDelete) ConfirmDialog(
        title = "Eliminare questo sopralluogo?",
        text = "Verranno eliminate le foto della cartella ${s.folder}" +
            (if (s.versions.isNotEmpty()) " e delle ${s.versions.size} versioni emesse" else "") +
            ". Le foto originali della fotocamera restano nella Galleria.",
        confirm = "Elimina",
        onConfirm = {
            askDelete = false
            SessionOps.delete(ctx, s)
            Toast.makeText(ctx, "Sopralluogo eliminato", Toast.LENGTH_SHORT).show()
            onClose()
        },
        dismiss = "Annulla",
        onDismiss = { askDelete = false },
    )

    fun view(uri: Uri) = runCatching {
        ctx.startActivity(
            Intent(Intent.ACTION_VIEW).setDataAndType(uri, "image/*").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        )
    }.onFailure { Toast.makeText(ctx, "Nessuna app per aprire la foto", Toast.LENGTH_SHORT).show() }

    val final = s.finalRelease!!
    AppScreen(
        title = s.folder,
        subtitle = "Definitiva · ${s.items.size} foto · ${dateTimeFmt.format(Date(s.end))}",
        onBack = onClose,
        actions = {
            OverflowMenu(
                listOfNotNull(
                    if (s.versions.isNotEmpty()) "Versioni emesse (${s.versions.size})…" to { showReleases = true } else null,
                    "Elimina sopralluogo…" to { askDelete = true },
                )
            )
        },
        bottomBar = {
            Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                Caption("Immagini › Pastashoot › ${s.folder}")
                Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AppButton("ZIP…", { export(final, false) }, Modifier.weight(1f), enabled = final.items.isNotEmpty())
                    AppButton("Report PDF", { export(final, true) }, Modifier.weight(1f), primary = true, enabled = final.items.isNotEmpty())
                }
            }
        },
    ) {
        InfoBanner(
            AppIcons.Lock,
            "Questo sopralluogo risulta chiuso e consolidato nella propria versione finale, quindi non è " +
                "possibile modificare disegni e annotazioni.",
        )
        if (s.generalNote.isNotBlank()) Text(
            "Nota generale: ${s.generalNote}",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
        )
        LazyVerticalGrid(
            columns = GridCells.Adaptive(ThumbSize),
            contentPadding = PaddingValues(GridGap),
            horizontalArrangement = Arrangement.spacedBy(GridGap),
            verticalArrangement = Arrangement.spacedBy(GridGap),
            modifier = Modifier.fillMaxSize(),
        ) {
            items(s.items, key = { it.out }) { item ->
                val uri = Uri.parse(item.out)
                PhotoThumb(uri, Modifier.aspectRatio(1f).clickable { view(uri) })
            }
        }
    }
}

// ------------------------------------------------------------------ emissioni ed export

/** Elenco delle emissioni (definitiva e versioni), ciascuna con ZIP e PDF. */
@Composable
private fun ReleasesScreen(s0: Session, onBack: () -> Unit) {
    BackHandler { onBack() }
    val ctx = LocalContext.current
    var s by remember { mutableStateOf(s0) }
    val export = rememberExport(s)
    var askDelete by remember { mutableStateOf<Release?>(null) }
    askDelete?.let { r ->
        ConfirmDialog(
            title = "Eliminare la ${r.label.lowercase()}?",
            text = "Le sue ${r.items.size} foto annotate vengono cancellate da Immagini › Pastashoot › ${r.folder}. " +
                "Le foto originali, i disegni e le note del sopralluogo restano.",
            confirm = "Elimina",
            onConfirm = {
                askDelete = null
                SessionOps.deleteVersion(ctx, s.id, r.folder) { failed ->
                    SessionStore.get(ctx, s.id)?.let { s = it }
                    Toast.makeText(
                        ctx,
                        if (failed == 0) "${r.label} eliminata"
                        else "${r.label} eliminata; $failed foto non cancellate dalla Galleria",
                        Toast.LENGTH_LONG,
                    ).show()
                }
            },
            dismiss = "Annulla",
            onDismiss = { askDelete = null },
        )
    }
    AppScreen("Versioni emesse", subtitle = s.name, onBack = onBack, maxWidth = ReadableWidth) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(start = 12.dp, end = 12.dp, bottom = 16.dp)) {
            if (s.releases.isEmpty()) CenterMessage("Nessuna versione emessa.", Modifier.fillMaxWidth())
            s.releases.forEachIndexed { i, r ->
                if (i > 0) ListDivider()
                Column(Modifier.padding(vertical = 10.dp)) {
                    Text(r.label, style = MaterialTheme.typography.titleMedium)
                    Caption("${dateTimeFmt.format(Date(r.time))} · ${r.items.size} foto")
                    Caption("Immagini › Pastashoot › ${r.folder}")
                    Row(
                        Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        AppButton("ZIP…", { export(r, false) }, Modifier.weight(1f), enabled = r.items.isNotEmpty())
                        AppButton("Report PDF", { export(r, true) }, Modifier.weight(1f), primary = true, enabled = r.items.isNotEmpty())
                        // la versione definitiva non si elimina da qui
                        if (r.number != null) ToolIcon(AppIcons.Delete, "Elimina la versione", { askDelete = r })
                    }
                }
            }
        }
    }
}

/**
 * Restituisce l'azione "esporta un'emissione": il PDF parte subito, lo ZIP chiede prima
 * come chiamare i file.
 */
@Composable
private fun rememberExport(s: Session): (Release, Boolean) -> Unit {
    val ctx = LocalContext.current
    var zipFor by remember { mutableStateOf<Release?>(null) }
    // prima si sceglie l'ordine delle foto, poi (per lo ZIP) i nomi dei file
    var orderFor by remember { mutableStateOf<Pair<Release, Boolean>?>(null) }

    fun doExport(r: Release, pdf: Boolean, pattern: String) = SessionOps.export(ctx, s.id, r.folder, pdf, pattern) { f ->
        if (f == null) Toast.makeText(ctx, "Non sono riuscito a creare il file", Toast.LENGTH_LONG).show()
        else Exporter.share(
            ctx, f, if (pdf) "application/pdf" else "application/zip",
            if (pdf) "Condividi il report PDF" else "Condividi lo ZIP",
        )
    }

    // prima dell'esportazione: foto della versione senza numero progressivo
    var missingFor by remember { mutableStateOf<Triple<Release, Boolean, List<SessionItem>>?>(null) }
    missingFor?.let { (r, pdf, list) ->
        val now = SessionStore.get(ctx, s.id) ?: s
        MissingNumbersDialog(
            list.size, "in questa versione",
            if (now.open) " Se le correggi, emetti poi una nuova versione per esportarle con il numero." else "",
            onReview = if (!now.open) null else ({
                missingFor = null
                val uris = list.map { Uri.parse(it.src) }
                ctx.startActivity(EditorActivity.intent(ctx, uris.first(), s.id, uris))
            }),
            onGo = { missingFor = null; orderFor = r to pdf },
            onDismiss = { missingFor = null },
        )
    }
    orderFor?.let { (r, pdf) ->
        OrderDialog(
            SessionStore.get(ctx, s.id) ?: s, r, pdf,
            onConfirm = { order ->
                orderFor = null
                SessionStore.get(ctx, s.id)?.let { SessionStore.save(ctx, it.copy(photoOrder = order)) }
                if (pdf) doExport(r, true, "") else zipFor = r
            },
            onDismiss = { orderFor = null },
        )
    }
    zipFor?.let { r ->
        val now = SessionStore.get(ctx, s.id) ?: s
        ZipNameDialog(
            now, Release(r.label, r.folder, r.time, now.photoOrder.apply(r.items, now.fields), r.note),
            onConfirm = { pattern -> zipFor = null; doExport(r, false, pattern) },
            onDismiss = { zipFor = null },
        )
    }
    return { r, pdf ->
        val ids = (SessionStore.get(ctx, s.id) ?: s).fields.filter { it.kind == FieldKind.COUNTER }.map { it.id }
        val list = r.items.filter { item -> ids.any { item.values[it].isNullOrBlank() } }
        if (list.isEmpty()) orderFor = r to pdf else missingFor = Triple(r, pdf, list)
    }
}

/** Sceglie come chiamare i file nello ZIP, con segnaposto e anteprima. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ZipNameDialog(s: Session, r: Release, onConfirm: (String) -> Unit, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    var pattern by remember { mutableStateOf(s.zipPattern.ifBlank { FileNames.DEFAULT }) }
    val user = remember { Prefs.userName(ctx) }
    val preview = remember(pattern) { FileNames.build(pattern, s, r, user).take(3) }

    fun add(token: String) {
        val sep = if (pattern.isEmpty() || pattern.last() in "_- ") "" else "_"
        pattern += sep + "{" + token + "}"
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(12.dp),
        title = { Text("Nomi dei file nello ZIP") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Caption(
                    "Componi il nome con i segnaposto tra graffe: toccali per aggiungerli. " +
                        "Con / crei delle cartelle, es. {Piano}/{Zona}/{N}."
                )
                OutlinedTextField(
                    value = pattern, onValueChange = { pattern = it.replace("\n", "") }, singleLine = true,
                    shape = RoundedCornerShape(4.dp), modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    trailingIcon = { IconButton({ pattern = "" }) { Icon(AppIcons.Close, "Svuota") } },
                )
                FlowRow(
                    Modifier.padding(top = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    for (t in FileNames.tokens(s)) AssistChip(onClick = { add(t) }, label = { Text(t) })
                    AssistChip(onClick = { pattern = pattern.trimEnd('_', '-', ' ') + "/" }, label = { Text("/ cartella") })
                }
                Text("Esempio", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 8.dp))
                for (n in preview) Caption(n)
            }
        },
        confirmButton = { TextButton({ onConfirm(pattern) }) { Text("Crea ZIP") } },
        dismissButton = { TextButton(onDismiss) { Text("Annulla") } },
    )
}


/** Sceglie i valori da precompilare sui prossimi scatti; un campo spento non viene precompilato. */
@Composable
private fun PresetDialog(
    fields: List<NoteField>,
    current: Map<String, String>,
    onSave: (Map<String, String>) -> Unit,
    onDismiss: () -> Unit,
) {
    val values = remember { mutableStateMapOf<String, String>().apply { putAll(current) } }
    val on = remember { mutableStateMapOf<String, Boolean>().apply { current.keys.forEach { put(it, true) } } }
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(12.dp),
        title = { Text("Precompila i campi") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Caption("Valgono per le foto che scatti da ora, finché non li cambi o li spegni. Sulla singola foto puoi sempre correggerli.")
                for (f in fields) Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(f.label.ifBlank { "Campo senza nome" }, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                        Switch(on[f.id] == true, { on[f.id] = it })
                    }
                    if (on[f.id] == true) {
                        if (f.kind == FieldKind.CHOICE && f.options.isNotEmpty())
                            ChoiceField(values[f.id].orEmpty(), { values[f.id] = it }, "Scegli…", f.options, Modifier.fillMaxWidth())
                        else CompactField(values[f.id].orEmpty(), { values[f.id] = it }, "Scrivi…", Modifier.fillMaxWidth())
                    }
                }
            }
        },
        confirmButton = {
            TextButton({
                onSave(fields.filter { on[it.id] == true }.mapNotNull { f -> values[f.id]?.trim()?.takeIf { it.isNotEmpty() }?.let { f.id to it } }.toMap())
            }) { Text("Applica") }
        },
        dismissButton = {
            Row {
                if (current.isNotEmpty()) TextButton({ onSave(emptyMap()) }) { Text("Spegni tutto") }
                TextButton(onDismiss) { Text("Annulla") }
            }
        },
    )
}


/** Avviso: [count] foto senza numero progressivo, con la possibilità di rivederle. */
@Composable
private fun MissingNumbersDialog(count: Int, what: String, extra: String, onReview: (() -> Unit)?, onGo: () -> Unit, onDismiss: () -> Unit) =
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(12.dp),
        title = { Text(if (count == 1) "1 foto senza numero" else "$count foto senza numero") },
        text = { Text("Il numero progressivo non è stato assegnato a ${if (count == 1) "una foto" else "$count foto"} $what.$extra") },
        confirmButton = {
            Row {
                TextButton(onGo) { Text("Procedi comunque") }
                if (onReview != null) TextButton(onReview) { Text("Rivedi") }
            }
        },
        dismissButton = { TextButton(onDismiss) { Text("Annulla") } },
    )

/** Ordine delle foto nel report e nello ZIP: di scatto, per campi o a mano. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun OrderDialog(s: Session, r: Release, pdf: Boolean, onConfirm: (PhotoOrder) -> Unit, onDismiss: () -> Unit) {
    // foto lasciate fuori e formato del PDF
    val skip = remember { mutableStateListOf<String>().apply { addAll(s.photoOrder.skip.filter { k -> r.items.any { it.src == k } }) } }
    var page by remember { mutableStateOf(s.photoOrder.page) }
    var choosing by remember { mutableStateOf(false) }
    var mode by remember { mutableStateOf(s.photoOrder.mode) }
    var group by remember { mutableStateOf(s.photoOrder.groupBy?.takeIf { g -> s.fields.any { it.id == g } }) }
    val keys = remember { mutableStateListOf<String>().apply { addAll(s.photoOrder.fields.filter { id -> s.fields.any { it.id == id } }) } }
    val manual = remember { mutableStateListOf<SessionItem>().apply { addAll(PhotoOrder("manual", manual = s.photoOrder.manual).apply(r.items)) } }
    // ordine dei gruppi: si riparte da quello salvato se il campo è lo stesso
    val groupList = remember(group) {
        mutableStateListOf<String>().apply {
            addAll(
                PhotoOrder(groupBy = group, groupOrder = if (group == s.photoOrder.groupBy) s.photoOrder.groupOrder else emptyList())
                    .groups(r.items, s.fields)
            )
        }
    }
    fun name(f: NoteField) = f.label.trim().ifEmpty { f.kind.defaultLabel.ifEmpty { "Campo" } }
    fun describe(i: SessionItem) = s.fields.mapNotNull { f -> i.values[f.id]?.takeIf { it.isNotBlank() } }
        .distinct().joinToString(" · ").ifEmpty { i.name }
    if (choosing) {
        val g = group
        val ordered = PhotoOrder(mode, keys.toList(), manual.map { it.src }, g, groupList.toList()).apply(r.items, s.fields)
        AlertDialog(
            onDismissRequest = { choosing = false },
            shape = RoundedCornerShape(12.dp),
            title = { Text("Foto da esportare") },
            text = {
                LazyColumn(Modifier.heightIn(max = 460.dp)) {
                    val sections = if (g == null) listOf<Pair<String?, List<SessionItem>>>(null to ordered)
                    else ordered.groupBy { it.values[g].orEmpty().trim() }.toList().map { (k, v) -> k to v }
                    for ((title, list) in sections) {
                        if (title != null) item(key = "g:$title") {
                            // tocco sul gruppo: dentro o fuori tutte le sue foto
                            val all = list.none { it.src in skip }
                            Row(
                                Modifier.fillMaxWidth().clickable {
                                    if (all) skip.addAll(list.map { it.src }) else skip.removeAll(list.map { it.src }.toSet())
                                }.padding(top = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Checkbox(all, null)
                                Text(title.ifEmpty { "senza valore" }, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                                Caption("${list.count { it.src !in skip }}/${list.size}")
                            }
                        }
                        items(count = list.size, key = { list[it].src }) { idx ->
                            val item = list[idx]
                            val on = item.src !in skip
                            Row(
                                Modifier.fillMaxWidth().clickable { if (on) skip.add(item.src) else skip.remove(item.src) }
                                    .padding(start = if (title != null) 16.dp else 0.dp, top = 2.dp, bottom = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Checkbox(on, null)
                                PhotoThumb(Uri.parse(item.out), Modifier.size(44.dp))
                                Text(
                                    describe(item), style = MaterialTheme.typography.bodySmall, maxLines = 2,
                                    overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(start = 8.dp),
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton({ choosing = false }) { Text("Fatto") } },
            dismissButton = {
                TextButton({ if (skip.isEmpty()) skip.addAll(r.items.map { it.src }) else skip.clear() }) {
                    Text(if (skip.isEmpty()) "Nessuna" else "Tutte")
                }
            },
        )
        return
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(12.dp),
        title = { Text("Ordine delle foto") },
        text = {
            // tutto il contenuto scorre: con gruppi, formati e foto può superare l'altezza dello schermo
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for ((m, l) in listOf("taken" to "Di scatto", "fields" to "Per campi", "manual" to "A mano")) {
                        FilterChip(selected = mode == m, onClick = { mode = m }, label = { Text(l) })
                    }
                }
                when (mode) {
                    "fields" -> {
                        Caption("Tocca i campi in ordine di importanza: prima per il primo, a parità per il secondo…", Modifier.padding(top = 8.dp))
                        FlowRow(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            for (f in s.fields) {
                                val n = keys.indexOf(f.id)
                                FilterChip(
                                    selected = n >= 0,
                                    onClick = { if (n >= 0) keys.remove(f.id) else keys.add(f.id) },
                                    label = { Text(if (n >= 0) "${n + 1}. ${name(f)}" else name(f)) },
                                )
                            }
                        }
                        if (s.fields.isEmpty()) Caption("Questo sopralluogo non ha campi.")
                    }
                    "manual" -> {
                        Caption("Sposta le foto con le frecce.", Modifier.padding(top = 8.dp, bottom = 4.dp))
                        LazyColumn(Modifier.heightIn(max = 320.dp)) {
                            itemsIndexed(manual, key = { _, it -> it.src }) { i, item ->
                                Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Text("${i + 1}", style = MaterialTheme.typography.labelMedium, modifier = Modifier.width(26.dp))
                                    PhotoThumb(Uri.parse(item.out), Modifier.size(44.dp))
                                    Text(
                                        describe(item), style = MaterialTheme.typography.bodySmall, maxLines = 2,
                                        overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
                                    )
                                    ToolIcon(AppIcons.Prev, "Sposta su", { manual.add(i - 1, manual.removeAt(i)) }, enabled = i > 0, modifier = Modifier.rotate(90f))
                                    ToolIcon(AppIcons.Next, "Sposta giù", { manual.add(i + 1, manual.removeAt(i)) }, enabled = i < manual.lastIndex, modifier = Modifier.rotate(90f))
                                }
                            }
                        }
                    }
                    else -> Caption("Le foto restano nell'ordine in cui le hai scattate.", Modifier.padding(top = 8.dp))
                }
                // foto da includere: tutte, o solo alcune
                Text("Foto da esportare", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 14.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Caption(
                        if (skip.isEmpty()) "Tutte le ${r.items.size} foto" else "${r.items.size - skip.size} di ${r.items.size} foto",
                        Modifier.weight(1f),
                    )
                    TextButton({ choosing = true }) { Text("Scegli…") }
                }
                if (pdf) {
                    Text("Pagine del PDF", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 10.dp))
                    FlowRow(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        for (f in PageFormat.entries) FilterChip(selected = page == f.id, onClick = { page = f.id }, label = { Text(f.label) })
                    }
                }
                // gruppi: nel PDF ognuno si apre con un frontespizio
                if (s.fields.isNotEmpty()) {
                    Text("Dividi in gruppi", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 14.dp))
                    FlowRow(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(selected = group == null, onClick = { group = null }, label = { Text("Nessun gruppo") })
                        for (f in s.fields) FilterChip(selected = group == f.id, onClick = { group = f.id }, label = { Text(name(f)) })
                    }
                    group?.let { g ->
                        val f = s.fields.firstOrNull { it.id == g }
                        val first = groupList.firstOrNull { it.isNotBlank() } ?: "…"
                        Caption("Nel PDF ogni gruppo inizia con una pagina «${f?.let(::name)}: $first». Ordina i gruppi con le frecce.")
                        Column(Modifier.padding(top = 4.dp).heightIn(max = 220.dp).verticalScroll(rememberScrollState())) {
                            groupList.forEachIndexed { i, v ->
                                val n = r.items.count { it.values[g].orEmpty().trim() == v }
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    Text("${i + 1}", style = MaterialTheme.typography.labelMedium, modifier = Modifier.width(26.dp))
                                    Text(
                                        v.ifEmpty { "senza valore" } + "  ($n)", style = MaterialTheme.typography.bodyMedium, maxLines = 1,
                                        overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                                    )
                                    ToolIcon(AppIcons.Prev, "Sposta su", { groupList.add(i - 1, groupList.removeAt(i)) }, enabled = i > 0, modifier = Modifier.rotate(90f))
                                    ToolIcon(AppIcons.Next, "Sposta giù", { groupList.add(i + 1, groupList.removeAt(i)) }, enabled = i < groupList.lastIndex, modifier = Modifier.rotate(90f))
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton({
                onConfirm(
                    PhotoOrder(
                        mode, keys.toList(),
                        // l'ordine a mano si conserva anche se poi si sceglie un altro criterio
                        if (mode == "manual") manual.map { it.src } else s.photoOrder.manual,
                        group,
                        if (group != null) groupList.toList() else emptyList(),
                        skip.toList(), page,
                    )
                )
            }, enabled = skip.size < r.items.size) { Text("Avanti") }
        },
        dismissButton = { TextButton(onDismiss) { Text("Annulla") } },
    )
}
