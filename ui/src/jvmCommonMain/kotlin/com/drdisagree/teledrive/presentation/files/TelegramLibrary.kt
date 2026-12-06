package com.drdisagree.teledrive.presentation.files

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.drdisagree.teledrive.core.files.DownloadWriter
import com.drdisagree.teledrive.core.files.FileNameUtils
import com.drdisagree.teledrive.core.telegram.*
import com.drdisagree.teledrive.data.repository.AccountSyncRegistry
import com.drdisagree.teledrive.resources.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject
import java.io.File

@Composable
internal fun TelegramLibrary() {
    val telegram = koinInject<TelegramClient>()
    val registry = koinInject<AccountSyncRegistry>()
    val downloads = koinInject<DownloadWriter>()
    val account by registry.state.collectAsStateWithLifecycle()
    var sources by remember { mutableStateOf(emptyList<TelegramMediaSource>()) }
    var manage by rememberSaveable { mutableStateOf(false) }
    var chat by rememberSaveable { mutableStateOf<Long?>(null) }
    var search by rememberSaveable { mutableStateOf("") }
    var docs by remember(chat) { mutableStateOf(emptyList<RemoteDocument>()) }
    var cursor by remember(chat) { mutableStateOf(0L) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf(false) }
    var saved by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    suspend fun execute(block: suspend () -> Unit) {
        if (busy) return
        busy = true
        error = false
        saved = false
        try { block() } catch (ex: CancellationException) { throw ex }
        catch (_: Exception) { error = true }
        finally { busy = false }
    }

    suspend fun load() {
        val id = chat
        if (id == null) {
            registry.refresh()
            sources = telegram.listMediaSources()
        } else {
            val page = telegram.fetchDocuments(id, cursor, 60)
            docs = (docs + page.documents).distinctBy { it.messageId }
            cursor = page.nextFromMessageId.takeUnless { it == cursor } ?: 0
        }
    }
    LaunchedEffect(chat) { execute { load() } }
    val savedTitle = stringResource(Res.string.telegram_sources_saved)
    fun linked(source: TelegramMediaSource): Boolean = source.chatId in account.references ||
        (source.isOwnedPrivateChannel && source.chatId !in account.hiddenReferences &&
            source.chatId !in account.destinations.values && source.chatId !in account.sources)
    val selected = sources.find { it.chatId == chat }
    val title = if (selected?.isSavedMessages == true) stringResource(Res.string.telegram_sources_saved)
        else selected?.title ?: stringResource(Res.string.telegram_library)
    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Text(title, style = MaterialTheme.typography.headlineMedium)
            if (chat == null) {
                Text(stringResource(Res.string.ref_intro))
                TextButton(enabled = !busy, onClick = { manage = !manage }) { Text(stringResource(if (manage)
                    Res.string.common_back else Res.string.ref_manage)) }
                if (manage) OutlinedTextField(search, { search = it }, singleLine = true,
                    label = { Text(stringResource(Res.string.conversation_search)) })
            } else TextButton(enabled = !busy, onClick = { chat = null }) { Text(stringResource(Res.string.ref_back)) }
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (saved) Text(stringResource(Res.string.ref_saved))
            if (error) TextButton(onClick = { scope.launch { execute { load() } } }) { Text(stringResource(Res.string.ref_error)) }
        }
        if (chat == null) {
            val visible = sources.filter { if (manage) (if (it.isSavedMessages) savedTitle else it.title).contains(search.trim(), true)
                else linked(it) }
            if (visible.isEmpty() && !busy && !error) item { Text(stringResource(Res.string.ref_none)) }
            items(visible, key = { it.chatId }) { source ->
                val label = if (source.isSavedMessages) savedTitle else source.title
                if (manage) ListItem(headlineContent = { Text(label) }, supportingContent = {
                    Text(stringResource(if (linked(source)) Res.string.ref_hide else Res.string.ref_show))
                }, trailingContent = { Switch(checked = linked(source), enabled = !busy,
                    onCheckedChange = { show -> scope.launch { execute { registry.showInLibrary(source.chatId, show) } } }) })
                else OutlinedButton(enabled = !busy, onClick = { chat = source.chatId }) { Text(label) }
            }
        } else {
            if (docs.isEmpty() && !busy && !error && cursor == 0L) item { Text(stringResource(Res.string.ref_empty)) }
            items(docs, key = { it.messageId }) { doc ->
                val name = FileNameUtils.sanitize(doc.fileName).ifBlank { "telegram_${doc.messageId}" }
                ListItem(headlineContent = { Text(name) }, supportingContent = { Text(doc.mimeType) },
                    trailingContent = {
                        TextButton(enabled = !busy, onClick = { scope.launch { execute {
                            withContext(Dispatchers.IO) {
                                val local = telegram.downloadDocument(doc.remoteFileId)
                                    .filterIsInstance<TelegramDownloadEvent.Completed>().first()
                                checkNotNull(downloads.write(name, doc.mimeType) { out ->
                                    File(local.localPath).inputStream().use { it.copyTo(out) }
                                })
                            }
                            saved = true
                        } } }) { Text(stringResource(Res.string.ref_save)) }
                    })
            }
            if (cursor != 0L) item { Button(enabled = !busy, onClick = { scope.launch { execute { load() } } }) {
                Text(stringResource(Res.string.ref_older))
            } }
        }
    }
}
