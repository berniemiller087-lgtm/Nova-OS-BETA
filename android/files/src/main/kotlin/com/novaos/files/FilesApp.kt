package com.novaos.files

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.InsertDriveFile
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material.icons.outlined.DesktopWindows
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.FolderZip
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.ViewList
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.novaos.core.EventLog
import com.novaos.core.NovaSettings
import com.novaos.core.toggleFavorite
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import java.text.DateFormat
import java.util.Date

class FileActions(
    val open: (File) -> Unit,
    val openWith: (File) -> Unit,
    val share: (List<File>) -> Unit,
    val addToDesktop: (File) -> Unit,
    val programProperties: (File) -> Unit,
)

private class Clipboard(val files: List<File>, val move: Boolean)

private sealed interface Prompt {
    data object NewFolder : Prompt
    data class Rename(val file: File) : Prompt
    data class Delete(val files: List<File>) : Prompt
}

fun fileIcon(entry: FileEntry): ImageVector = when {
    entry.isDirectory -> Icons.Outlined.Folder
    entry.isProgram -> Icons.Outlined.DesktopWindows
    entry.isImage -> Icons.Outlined.Image
    entry.isZip -> Icons.Outlined.FolderZip
    entry.isText -> Icons.Outlined.Description
    else -> Icons.AutoMirrored.Outlined.InsertDriveFile
}

fun formatSize(bytes: Long): String = when {
    bytes < 1_000 -> "$bytes B"
    bytes < 1_000_000 -> "${bytes / 1_000} kB"
    bytes < 1_000_000_000 -> "%.1f MB".format(bytes / 1e6)
    else -> "%.2f GB".format(bytes / 1e9)
}

@Composable
fun FilesApp(
    root: File,
    settings: NovaSettings,
    update: ((NovaSettings) -> NovaSettings) -> Unit,
    actions: FileActions,
) {
    val scope = rememberCoroutineScope()
    var path by rememberSaveable { mutableStateOf(root.path) }
    var recent by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf<String?>(null) }
    var sort by rememberSaveable { mutableStateOf(SortBy.Name) }
    var descending by rememberSaveable { mutableStateOf(false) }
    var version by remember { mutableIntStateOf(0) }
    var entries by remember { mutableStateOf<List<FileEntry>>(emptyList()) }
    var problem by remember { mutableStateOf<String?>(null) }
    var selection by remember { mutableStateOf<Set<File>>(emptySet()) }
    var clipboard by remember { mutableStateOf<Clipboard?>(null) }
    var prompt by remember { mutableStateOf<Prompt?>(null) }
    var job by remember { mutableStateOf<Pair<String, Job>?>(null) }
    val folder = File(path)

    LaunchedEffect(path, recent, query, sort, descending, version, settings.showHiddenFiles) {
        problem = null
        val text = query.orEmpty().trim()
        if (text.isNotEmpty()) delay(250)
        try {
            entries = when {
                text.isNotEmpty() -> FileOperations.search(folder, text, settings.showHiddenFiles)
                recent -> settings.recentFiles.map(::File).filter(File::exists).map(File::toEntry)
                else -> FileOperations.list(folder, settings.showHiddenFiles, sort, descending)
            }
        } catch (error: java.io.IOException) {
            entries = emptyList()
            problem = error.message
        }
    }

    fun go(target: File) {
        path = target.path
        recent = false
        query = null
        selection = emptySet()
    }

    fun work(label: String, block: suspend () -> Unit) {
        if (job != null) return
        val started = scope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
            try {
                block()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                EventLog.error("Pliki", error.message ?: "Operacja nie powiodła się.")
            } finally {
                job = null
                version++
            }
        }
        job = label to started
        selection = emptySet()
        started.start()
    }

    BoxWithConstraints(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)) {
        val wide = maxWidth > 620.dp
        Row {
            if (wide) {
                Column(Modifier.width(190.dp).padding(8.dp)) {
                    Places(root, settings, folder.takeUnless { recent }, recent, ::go) { recent = true; query = null }
                }
            }
            Column(Modifier.weight(1f)) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { folder.parentFile?.let(::go) }, enabled = !recent && folder != root) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Folder wyżej")
                    }
                    if (query == null) {
                        Text(
                            if (recent) "Ostatnie" else if (folder == root) "Pamięć telefonu" else folder.name,
                            Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    } else {
                        OutlinedTextField(
                            query.orEmpty(), { query = it }, Modifier.weight(1f), singleLine = true,
                            placeholder = { Text("Szukaj w tym folderze") },
                        )
                    }
                    IconButton(onClick = { query = if (query == null) "" else null }) {
                        Icon(if (query == null) Icons.Outlined.Search else Icons.Outlined.Close, if (query == null) "Szukaj" else "Zamknij wyszukiwanie")
                    }
                    IconButton(onClick = { prompt = Prompt.NewFolder }, enabled = !recent) {
                        Icon(Icons.Outlined.CreateNewFolder, "Nowy folder")
                    }
                    IconButton(onClick = { update { it.copy(filesGrid = !it.filesGrid) } }) {
                        if (settings.filesGrid) Icon(Icons.Outlined.ViewList, "Pokaż listę") else Icon(Icons.Outlined.GridView, "Pokaż siatkę")
                    }
                    SortMenu(sort, descending, onSort = { if (sort == it) descending = !descending else { sort = it; descending = false } })
                }
                if (!wide) {
                    Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp)) {
                        Places(root, settings, folder.takeUnless { recent }, recent, ::go) { recent = true; query = null }
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    val message = problem ?: if (entries.isEmpty()) {
                        if (query.isNullOrBlank()) "Nic tu jeszcze nie ma." else "Brak wyników."
                    } else null
                    if (message != null) {
                        Text(message, Modifier.align(Alignment.Center).padding(24.dp), color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
                    }
                    val click: (FileEntry) -> Unit = { entry ->
                        when {
                            selection.isNotEmpty() -> selection = selection.toggle(entry.file)
                            entry.isDirectory -> go(entry.file)
                            entry.isZip -> work("Rozpakowywanie ${entry.name}") { FileOperations.unzip(entry.file) }
                            else -> actions.open(entry.file)
                        }
                    }
                    val hold: (FileEntry) -> Unit = { selection = selection.toggle(it.file) }
                    if (settings.filesGrid) {
                        LazyVerticalGrid(GridCells.Adaptive(104.dp), Modifier.fillMaxSize().padding(8.dp)) {
                            items(entries, key = { it.file.path }) { GridItem(it, it.file in selection, settings.showExtensions, click, hold) }
                        }
                    } else {
                        LazyColumn(Modifier.fillMaxSize().padding(8.dp)) {
                            items(entries, key = { it.file.path }) { ListItem(it, it.file in selection, settings.showExtensions, click, hold) }
                        }
                    }
                }
                job?.let { (label, running) ->
                    Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Column(Modifier.weight(1f)) {
                            Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            LinearProgressIndicator(Modifier.fillMaxWidth())
                        }
                        TextButton(onClick = { running.cancel() }) { Text("Anuluj") }
                    }
                }
                val pending = clipboard
                if (selection.isNotEmpty()) {
                    SelectionBar(
                        selection.toList(), settings, actions,
                        clear = { selection = emptySet() },
                        copy = { clipboard = Clipboard(it, move = false); selection = emptySet() },
                        cut = { clipboard = Clipboard(it, move = true); selection = emptySet() },
                        rename = { prompt = Prompt.Rename(it) },
                        delete = { prompt = Prompt.Delete(it) },
                        zip = { files -> work("Tworzenie archiwum") { FileOperations.zip(files, folder) } },
                        favorite = { file -> update { it.toggleFavorite(file.path) }; selection = emptySet() },
                    )
                } else if (pending != null && !recent) {
                    Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Elementy w schowku: ${pending.files.size}", Modifier.weight(1f))
                        TextButton(onClick = { clipboard = null }) { Text("Anuluj") }
                        Button(onClick = {
                            clipboard = null
                            work(if (pending.move) "Przenoszenie" else "Kopiowanie") {
                                if (pending.move) FileOperations.move(pending.files, folder) else FileOperations.copy(pending.files, folder)
                            }
                        }) { Text(if (pending.move) "Przenieś tutaj" else "Wklej tutaj") }
                    }
                }
            }
        }
    }

    when (val shown = prompt) {
        null -> Unit
        Prompt.NewFolder -> NameDialog("Nowy folder", "", { prompt = null }) { name -> prompt = null; work("Tworzenie folderu") { FileOperations.createFolder(folder, name) } }
        is Prompt.Rename -> NameDialog("Zmień nazwę", shown.file.name, { prompt = null }) { name -> prompt = null; work("Zmiana nazwy") { FileOperations.rename(shown.file, name) } }
        is Prompt.Delete -> AlertDialog(
            onDismissRequest = { prompt = null },
            title = { Text("Usunąć trwale?") },
            text = { Text(if (shown.files.size == 1) "„${shown.files[0].name}” nie trafi do kosza." else "${shown.files.size} elementów nie trafi do kosza.") },
            confirmButton = { TextButton(onClick = { prompt = null; work("Usuwanie") { FileOperations.delete(shown.files) } }) { Text("Usuń") } },
            dismissButton = { TextButton(onClick = { prompt = null }) { Text("Anuluj") } },
        )
    }
}

private fun Set<File>.toggle(file: File) = if (file in this) this - file else this + file

@Composable
private fun Places(root: File, settings: NovaSettings, current: File?, recent: Boolean, go: (File) -> Unit, showRecent: () -> Unit) {
    Place("Pamięć telefonu", current == root) { go(root) }
    listOf("Download" to "Pobrane", "Documents" to "Dokumenty", "Pictures" to "Obrazy").forEach { (name, label) ->
        val folder = File(root, name)
        if (folder.isDirectory) Place(label, current == folder) { go(folder) }
    }
    Place("Ostatnie", recent, showRecent)
    settings.favorites.map(::File).filter(File::isDirectory).forEach { folder -> Place(folder.name, current == folder) { go(folder) } }
}

@Composable
private fun Place(label: String, selected: Boolean, onClick: () -> Unit) {
    TextButton(onClick, Modifier.semantics { this.selected = selected }) {
        Text(label, maxLines = 1, color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
    }
}

@Composable
private fun SortMenu(sort: SortBy, descending: Boolean, onSort: (SortBy) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        TextButton(onClick = { open = true }) { Text(sort.label) }
        DropdownMenu(open, { open = false }) {
            SortBy.entries.forEach { option ->
                val direction = if (option != sort) "" else if (descending) " (malejąco)" else " (rosnąco)"
                DropdownMenuItem({ Text(option.label + direction) }, { onSort(option); open = false })
            }
        }
    }
}

@Composable
private fun SelectionBar(
    files: List<File>, settings: NovaSettings, actions: FileActions, clear: () -> Unit,
    copy: (List<File>) -> Unit, cut: (List<File>) -> Unit, rename: (File) -> Unit, delete: (List<File>) -> Unit,
    zip: (List<File>) -> Unit, favorite: (File) -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    val single = files.singleOrNull()
    Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerHigh).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(clear) { Icon(Icons.Outlined.Close, "Wyczyść zaznaczenie") }
        Text("${files.size}", Modifier.weight(1f))
        TextButton({ copy(files) }) { Text("Kopiuj") }
        TextButton({ cut(files) }) { Text("Wytnij") }
        TextButton({ delete(files) }) { Text("Usuń") }
        Box {
            IconButton({ menu = true }) { Icon(Icons.Outlined.MoreVert, "Więcej działań") }
            DropdownMenu(menu, { menu = false }) {
                @Composable
                fun action(label: String, run: () -> Unit) = DropdownMenuItem({ Text(label) }, { menu = false; run() })
                if (single != null) {
                    action("Zmień nazwę") { rename(single) }
                    if (single.isDirectory) {
                        action(if (single.path in settings.favorites) "Usuń z ulubionych" else "Dodaj do ulubionych") { favorite(single) }
                    } else {
                        action("Otwórz w innej aplikacji") { actions.openWith(single) }
                        if (single.toEntry().isProgram) action("Właściwości programu") { actions.programProperties(single); clear() }
                    }
                    action("Dodaj do pulpitu") { actions.addToDesktop(single); clear() }
                }
                action("Spakuj do ZIP") { zip(files) }
                if (files.all(File::isFile)) action("Udostępnij") { actions.share(files) }
            }
        }
    }
}

@Composable
private fun shownName(entry: FileEntry, extensions: Boolean) =
    if (extensions || entry.isDirectory) entry.name else entry.file.nameWithoutExtension.ifEmpty { entry.name }

@OptIn(ExperimentalFoundationApi::class)
private fun Modifier.item(entry: FileEntry, selected: Boolean, color: androidx.compose.ui.graphics.Color, click: (FileEntry) -> Unit, hold: (FileEntry) -> Unit) =
    clip(androidx.compose.foundation.shape.RoundedCornerShape(10.dp)).background(color)
        .combinedClickable(onLongClick = { hold(entry) }, onLongClickLabel = "Zaznacz") { click(entry) }
        .semantics { this.selected = selected }

@Composable
private fun itemColor(selected: Boolean) =
    if (selected) MaterialTheme.colorScheme.secondaryContainer else androidx.compose.ui.graphics.Color.Transparent

@Composable
private fun GridItem(entry: FileEntry, selected: Boolean, extensions: Boolean, click: (FileEntry) -> Unit, hold: (FileEntry) -> Unit) {
    Column(
        Modifier.fillMaxWidth().heightIn(min = 108.dp).item(entry, selected, itemColor(selected), click, hold).padding(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(fileIcon(entry), null, Modifier.size(40.dp), tint = if (entry.isDirectory || entry.isProgram) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
        Text(shownName(entry, extensions), maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
    }
}

@Composable
private fun ListItem(entry: FileEntry, selected: Boolean, extensions: Boolean, click: (FileEntry) -> Unit, hold: (FileEntry) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 52.dp).item(entry, selected, itemColor(selected), click, hold).padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(fileIcon(entry), null, tint = if (entry.isDirectory || entry.isProgram) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
        Column(Modifier.weight(1f)) {
            Text(shownName(entry, extensions), maxLines = 1, overflow = TextOverflow.Ellipsis)
            val date = DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(entry.modified))
            Text(if (entry.isDirectory) date else "${formatSize(entry.size)}, $date", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun NameDialog(title: String, initial: String, dismiss: () -> Unit, confirm: (String) -> Unit) {
    var name by remember { mutableStateOf(initial) }
    val problem = runCatching { FileOperations.validName(name) }.exceptionOrNull()?.message
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                name, { name = it }, singleLine = true, label = { Text("Nazwa") }, isError = name.isNotEmpty() && problem != null,
                supportingText = if (name.isNotEmpty() && problem != null) ({ Text(problem) }) else null,
            )
        },
        confirmButton = { TextButton({ confirm(name) }, enabled = problem == null) { Text("Zapisz") } },
        dismissButton = { TextButton(dismiss) { Text("Anuluj") } },
    )
}
