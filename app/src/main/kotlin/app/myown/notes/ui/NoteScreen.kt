package app.myown.notes.ui

import app.myown.core.android.util.tr
import app.myown.notes.R
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.RadioButton
import androidx.compose.ui.semantics.Role
import androidx.lifecycle.repeatOnLifecycle
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.FormatIndentDecrease
import androidx.compose.material.icons.automirrored.filled.FormatIndentIncrease
import androidx.compose.material.icons.automirrored.filled.FormatListBulleted
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckBox
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.FormatBold
import androidx.compose.material.icons.filled.FormatItalic
import androidx.compose.material.icons.filled.FormatListNumbered
import androidx.compose.material.icons.filled.FormatQuote
import androidx.compose.material.icons.filled.FormatStrikethrough
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Title
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.PersonAdd
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import app.myown.core.text.FrontMatter
import app.myown.core.text.LineMerge
import app.myown.notes.data.LiveFollowService
import app.myown.notes.data.Note
import app.myown.notes.data.NotesRepository
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Une note : aperçu Markdown (cases cliquables, changements surlignés) ou édition avec barre
 * d'outils. Le contenu est enregistré localement au fil de la frappe et envoyé au serveur ;
 * une note ouverte est relue toutes les 15 secondes et fusionnée avec la saisie en cours.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun NoteScreen(vm: NotesViewModel, initialPath: String, startEditing: Boolean, onClose: () -> Unit) {
    val repo = vm.repo
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var path by remember { mutableStateOf(initialPath) }
    val note by remember(path) { repo.dao.observeOne(path) }.collectAsState(initial = null)
    var loaded by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf(startEditing) }
    var body by remember { mutableStateOf(TextFieldValue("")) }
    var title by remember { mutableStateOf("") }
    // Dernier contenu écrit ou reçu : distingue une modification venue d'ailleurs de la saisie.
    var synced by remember { mutableStateOf("") }
    var seenAtOpen by remember { mutableStateOf<String?>(null) }
    // Lignes (par contenu) modifiées par quelqu'un d'autre pendant que la note est ouverte.
    var remoteLines by remember { mutableStateOf(emptySet<String>()) }
    var menu by remember { mutableStateOf(false) }
    var sharing by remember { mutableStateOf(false) }
    var addTag by remember { mutableStateOf(false) }
    var moving by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    val live by LiveFollowService.running.collectAsState()
    val vmState by vm.state.collectAsState()
    val focus = remember { FocusRequester() }

    LaunchedEffect(Unit) {
        val n = repo.dao.observeOne(initialPath).first { it != null }!!
        body = TextFieldValue(n.body)
        title = n.title
        synced = n.content
        seenAtOpen = n.seenContent?.takeIf { n.showUnseen() }
        loaded = true
        if (startEditing) { delay(150); runCatching { focus.requestFocus() } }
    }

    // Renommée ailleurs, ou nom déjà pris sur le serveur : l'écran suit la note.
    LaunchedEffect(Unit) { repo.moved.collect { (from, to) -> if (from == path) path = to } }

    /** Contenu complet : l'en-tête YAML actuel de la note suivi du texte édité. */
    fun fullContent(n: Note, b: String): String {
        val c = n.content.replace("\r\n", "\n")
        val split = FrontMatter.split(c)
        return if (split.yamlLines == null) b else c.substring(0, c.length - split.body.length) + b
    }

    // Changement venu du serveur pendant que la note est ouverte : fusion avec la saisie.
    LaunchedEffect(note?.content) {
        val n = note ?: return@LaunchedEffect
        if (!loaded || n.content == synced) return@LaunchedEffect
        val mine = fullContent(n, body.text)
        val merged = if (mine == synced) n.content else LineMerge.merge(synced, mine, n.content).text
        synced = n.content
        val newBody = FrontMatter.body(merged)
        val before = FrontMatter.body(mine)
        val newLines = newBody.split('\n')
        remoteLines = remoteLines + LineMerge.changedLines(before, newBody).mapNotNull { newLines.getOrNull(it)?.takeIf(String::isNotBlank) }
        if (newBody != body.text) {
            val sel = body.selection.start.coerceAtMost(newBody.length)
            body = TextFieldValue(newBody, androidx.compose.ui.text.TextRange(sel))
        }
        if (merged != n.content) { repo.saveContent(path, merged); synced = merged }
    }

    // Enregistrement local après une courte pause de frappe, puis envoi.
    LaunchedEffect(body.text) {
        val n = note ?: return@LaunchedEffect
        if (!loaded) return@LaunchedEffect
        val full = fullContent(n, body.text)
        if (full == n.content) return@LaunchedEffect
        delay(800)
        repo.saveContent(path, full)
        synced = full
        delay(1500)
        repo.requestSync()
    }

    // Note ouverte : relue régulièrement (modifications du conjoint pendant les courses…).
    // Seulement au premier plan : en arrière-plan, c'est le suivi (avec notification) qui relit la note.
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(path, lifecycle) {
        lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.RESUMED) {
            repo.openOnScreen = path
            try { while (true) { delay(15_000); runCatching { repo.refresh(path, notify = false) } } }
            finally {
                if (repo.openOnScreen == path) repo.openOnScreen = null
                // Quitter l'écran (accueil, autre appli) vaut visite : seul ce qui change ensuite sera surligné.
                scope.launch(NonCancellable) { repo.markSeen(path) }
            }
        }
    }

    fun finish() {
        scope.launch {
            withContext(NonCancellable) {
                note?.let { n ->
                    val full = fullContent(n, body.text)
                    if (full != n.content) repo.saveContent(path, full)
                    // Titre laissé par défaut : on prend la première ligne du texte, comme Notes sur le web.
                    val wanted = if (title.trim() == n.title && n.title.startsWith(tr(R.string.new_note))) NotesRepository.firstLine(body.text).ifBlank { title } else title
                    if (wanted.isNotBlank() && wanted.trim() != n.title) path = repo.rename(path, wanted)
                    if (n.body.isBlank() && body.text.isBlank() && FrontMatter.tags(n.content).isEmpty() && n.etag == null) repo.delete(path)
                    else repo.markSeen(path)
                }
                repo.requestSync()
            }
            onClose()
        }
    }
    BackHandler { if (editing && !startEditing) editing = false else finish() }
    DisposableEffect(Unit) { onDispose { scope.launch(NonCancellable) { repo.markSeen(path) } } }

    val n = note
    val readOnly = n?.canWrite == false
    val highlight = remember(seenAtOpen, remoteLines, body.text) {
        val sinceVisit = seenAtOpen?.let { LineMerge.changedLines(FrontMatter.body(it), body.text) } ?: emptySet()
        sinceVisit + body.text.split('\n').withIndex().filter { it.value in remoteLines }.map { it.index }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = { IconButton(onClick = { finish() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, tr(R.string.back)) } },
                title = {},
                actions = {
                    if (!readOnly) IconButton(onClick = { editing = !editing; if (editing) scope.launch { delay(100); runCatching { focus.requestFocus() } } }) {
                        Icon(if (editing) Icons.Filled.Check else Icons.Outlined.Edit, if (editing) tr(R.string.finish_editing) else tr(R.string.edit))
                    }
                    if (n != null && !n.sharedWithMe) IconButton(onClick = { sharing = true }) { Icon(Icons.Outlined.PersonAdd, tr(R.string.share)) }
                    if (n != null) IconButton(onClick = { vm.setFavorite(path, !n.favorite) }) {
                        Icon(if (n.favorite) Icons.Filled.Star else Icons.Outlined.StarBorder, if (n.favorite) tr(R.string.remove_from_favourites) else tr(R.string.add_to_favourites))
                    }
                    IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, tr(R.string.more)) }
                    DropdownMenu(menu, { menu = false }) {
                        n?.let { nn ->
                            DropdownMenuItem(text = { Text(if (nn.followed) tr(R.string.unfollow) else tr(R.string.follow_this_note)) }, onClick = {
                                menu = false; scope.launch { repo.setFollowed(path, !nn.followed) }
                            })
                            if (nn.followed || live) DropdownMenuItem(
                                text = { Text(if (live) tr(R.string.stop_live_follow) else tr(R.string.live_follow_shopping)) },
                                onClick = {
                                    menu = false
                                    if (live) LiveFollowService.stop(context) else scope.launch { if (!nn.followed) repo.setFollowed(path, true); LiveFollowService.start(context) }
                                },
                            )
                            DropdownMenuItem(text = { Text(tr(R.string.send_the_text)) }, onClick = {
                                menu = false
                                context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain")
                                    .putExtra(Intent.EXTRA_SUBJECT, nn.title).putExtra(Intent.EXTRA_TEXT, body.text), null))
                            })
                            if (!nn.sharedWithMe) DropdownMenuItem(text = { Text(tr(R.string.move_to_folder)) }, onClick = { menu = false; moving = true })
                            if (!readOnly) {
                                DropdownMenuItem(text = { Text(tr(R.string.uncheck_all)) }, onClick = {
                                    menu = false
                                    body = body.copy(text = Md.uncheckAll(body.text))
                                })
                                DropdownMenuItem(text = { Text(tr(R.string.remove_checked)) }, onClick = {
                                    menu = false
                                    body = body.copy(text = Md.removeChecked(body.text))
                                })
                            }
                            if (!nn.sharedWithMe) DropdownMenuItem(text = { Text(tr(R.string.delete)) }, onClick = { menu = false; confirmDelete = true })
                        }
                    }
                },
            )
        },
        bottomBar = {
            if (editing && !readOnly) Surface(tonalElevation = 3.dp, modifier = Modifier.imePadding().navigationBarsPadding()) {
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 4.dp)) {
                    Tool(Icons.Filled.CheckBox, tr(R.string.checkbox)) { body = EditorTools.linePrefix(body, "- [ ] ") }
                    Tool(Icons.AutoMirrored.Filled.FormatListBulleted, tr(R.string.list)) { body = EditorTools.linePrefix(body, "- ") }
                    Tool(Icons.Filled.FormatListNumbered, tr(R.string.numbered_list)) { body = EditorTools.linePrefix(body, "1. ") }
                    Tool(Icons.Filled.Title, tr(R.string.title)) { body = EditorTools.linePrefix(body, "## ") }
                    Tool(Icons.Filled.FormatBold, tr(R.string.bold)) { body = EditorTools.wrap(body, "**") }
                    Tool(Icons.Filled.FormatItalic, tr(R.string.italic)) { body = EditorTools.wrap(body, "*") }
                    Tool(Icons.Filled.FormatStrikethrough, tr(R.string.strikethrough)) { body = EditorTools.wrap(body, "~~") }
                    Tool(Icons.Filled.FormatQuote, tr(R.string.quote)) { body = EditorTools.linePrefix(body, "> ") }
                    Tool(Icons.Filled.Code, tr(R.string.code)) { body = EditorTools.wrap(body, "`") }
                    Tool(Icons.Filled.Link, tr(R.string.link)) { body = EditorTools.link(body) }
                    Tool(Icons.AutoMirrored.Filled.FormatIndentIncrease, tr(R.string.indent)) { body = EditorTools.indent(body, false) }
                    Tool(Icons.AutoMirrored.Filled.FormatIndentDecrease, tr(R.string.outdent)) { body = EditorTools.indent(body, true) }
                }
            }
        },
    ) { pad ->
        if (!loaded || n == null) return@Scaffold
        Column(Modifier.padding(pad).fillMaxSize().then(if (editing) Modifier else Modifier.verticalScroll(rememberScrollState()))) {
            if (editing && !n.sharedWithMe) {
                TextField(title, { title = it }, placeholder = { Text(tr(R.string.title)) }, singleLine = true, textStyle = MaterialTheme.typography.headlineSmall,
                    modifier = Modifier.fillMaxWidth(),
                    colors = TextFieldDefaults.colors(focusedContainerColor = Color.Transparent, unfocusedContainerColor = Color.Transparent,
                        focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent),
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Next),
                    keyboardActions = KeyboardActions(onNext = { runCatching { focus.requestFocus() } }))
            } else {
                Text(n.title, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
            }
            // Bandeau : partage, lecture seule, changements depuis la dernière visite.
            val infos = buildList {
                if (n.sharedWithMe) add(false to (if (readOnly) tr(R.string.read_only_2) else "") + tr(R.string.shared_by_x, n.owner ?: tr(R.string.another_account)))
                if (highlight.isNotEmpty() && !editing) add(true to (if (highlight.size == 1) tr(R.string.n1_line_changed) else tr(R.string.x_lines_changed, highlight.size)) + if (seenAtOpen != null) tr(R.string.since_your_last_visit) else tr(R.string.just_now_by_another_device))
            }
            infos.forEach { (isChange, it) -> Row(Modifier.padding(horizontal = 16.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                if (readOnly && !isChange) { Icon(Icons.Outlined.Lock, null, Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant); Spacer(Modifier.width(4.dp)) }
                Text(it, style = MaterialTheme.typography.labelMedium, color = if (isChange) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant)
            } }
            // Étiquettes (en-tête YAML `tags:`).
            val tags = n.tags
            FlowRow(Modifier.padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                tags.forEach { t ->
                    InputChip(selected = false, onClick = {
                        if (!readOnly && editing) scope.launch {
                            val content = FrontMatter.withTags(fullContent(n, body.text), tags - t)
                            repo.saveContent(path, content); synced = content
                        }
                    }, label = { Text("#$t") }, trailingIcon = if (!readOnly && editing) ({ Icon(Icons.Outlined.Close, tr(R.string.remove), Modifier.size(16.dp)) }) else null)
                }
                if (!readOnly) AssistChip(onClick = { addTag = true }, label = { Text(tr(R.string.tag)) }, leadingIcon = { Icon(Icons.Outlined.Add, null, Modifier.size(16.dp)) })
            }
            HorizontalDivider(Modifier.padding(top = 4.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
            if (editing) {
                TextField(
                    body, { new -> body = EditorTools.onChange(body, new) },
                    placeholder = { Text(tr(R.string.write_markdown_for_a_checkbox)) },
                    modifier = Modifier.fillMaxSize().focusRequester(focus),
                    textStyle = MaterialTheme.typography.bodyLarge,
                    colors = TextFieldDefaults.colors(focusedContainerColor = Color.Transparent, unfocusedContainerColor = Color.Transparent,
                        focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent),
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                )
            } else {
                if (body.text.isBlank()) Text(tr(R.string.empty_note_tap_the_pencil_to_write), color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(16.dp))
                MarkdownView(body.text, highlight, onToggle = if (readOnly) null else { line -> body = body.copy(text = Md.toggleTask(body.text, line)) },
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp).padding(bottom = 64.dp), title = title,
                    loadImage = { vm.app.images.load(path, it)?.asImageBitmap() })
            }
        }
    }

    if (sharing && n != null) ShareSheet(vm, path, onDismiss = { sharing = false })
    if (addTag && n != null) TagDialog(vmState.allTags.map { it.first }.filter { it !in n.tags }, onDismiss = { addTag = false }) { t ->
        addTag = false
        scope.launch {
            val clean = t.trim().removePrefix("#")
            if (clean.isNotEmpty()) {
                val content = FrontMatter.withTags(fullContent(n, body.text), n.tags + clean)
                repo.saveContent(path, content); synced = content
            }
        }
    }
    if (moving && n != null) FolderDialog(vmState.folders, n.category, onDismiss = { moving = false }) { folder ->
        moving = false
        scope.launch {
            // Ce qui est tapé et pas encore enregistré part avec la note.
            repo.saveContent(path, fullContent(n, body.text))
            path = repo.move(path, folder)
        }
    }
    if (confirmDelete) AlertDialog(
        onDismissRequest = { confirmDelete = false },
        title = { Text(tr(R.string.delete_this_note)) },
        text = { Text(if (n?.sharedOut == true) tr(R.string.it_is_shared_other_accounts_will_lose_ac) else tr(R.string.it_can_still_be_recovered_from_the_nextc)) },
        confirmButton = { TextButton(onClick = { confirmDelete = false; vm.delete(path); onClose() }) { Text(tr(R.string.delete)) } },
        dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text(tr(R.string.cancel)) } },
    )
}

/** Choix d'un dossier existant, d'un nouveau, ou d'aucun. */
@Composable
internal fun FolderDialog(folders: List<String>, current: String, onDismiss: () -> Unit, onPick: (String) -> Unit) {
    var new by remember { mutableStateOf(false) }
    if (new) {
        var name by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text(tr(R.string.new_folder)) },
            confirmButton = { TextButton(enabled = name.isNotBlank(), onClick = { onPick(name) }) { Text(tr(R.string.move)) } },
            dismissButton = { TextButton(onClick = { new = false }) { Text(tr(R.string.cancel)) } },
            text = {
                OutlinedTextField(name, { name = it }, singleLine = true, label = { Text(tr(R.string.folder_name)) }, supportingText = { Text(tr(R.string.subfolder_hint)) },
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { if (name.isNotBlank()) onPick(name) }))
            },
        )
        return
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr(R.string.move_to_folder)) },
        confirmButton = { TextButton(onClick = { new = true }) { Text(tr(R.string.new_folder)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(tr(R.string.cancel)) } },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                (listOf("") + folders).forEach { f ->
                    Row(Modifier.fillMaxWidth().selectable(selected = f == current, role = Role.RadioButton) { onPick(f) }.padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = f == current, onClick = null)
                        Spacer(Modifier.width(12.dp))
                        Text(f.ifEmpty { tr(R.string.no_folder) })
                    }
                }
            }
        },
    )
}

@Composable
private fun Tool(icon: ImageVector, label: String, onClick: () -> Unit) {
    IconButton(onClick = onClick) { Icon(icon, label) }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TagDialog(suggestions: List<String>, onDismiss: () -> Unit, onPick: (String) -> Unit) {
    var text by remember { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr(R.string.add_a_tag)) },
        confirmButton = { TextButton(enabled = text.isNotBlank(), onClick = { onPick(text) }) { Text(tr(R.string.add)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(tr(R.string.cancel)) } },
        text = {
            Column {
                OutlinedTextField(text, { text = it.replace(",", "") }, singleLine = true, placeholder = { Text(tr(R.string.shopping_home)) },
                    modifier = Modifier.focusRequester(focus), keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { if (text.isNotBlank()) onPick(text) }))
                val filtered = suggestions.filter { text.isBlank() || it.contains(text.trim(), true) }.take(12)
                if (filtered.isNotEmpty()) FlowRow(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    filtered.forEach { s -> AssistChip(onClick = { onPick(s) }, label = { Text("#$s") }) }
                }
            }
        },
    )
    LaunchedEffect(Unit) { delay(100); runCatching { focus.requestFocus() } }
}
