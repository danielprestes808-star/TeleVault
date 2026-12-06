package com.drdisagree.teledrive.desktop.files

import com.drdisagree.teledrive.core.logging.ActivityHistory
import com.drdisagree.teledrive.core.crypto.StreamCrypto
import com.drdisagree.teledrive.core.crypto.WrappedKeyRepository
import com.drdisagree.teledrive.core.files.AppStoragePaths
import com.drdisagree.teledrive.core.telegram.TelegramAuthState
import com.drdisagree.teledrive.core.telegram.TelegramClient
import com.drdisagree.teledrive.data.local.dao.FileDao
import com.drdisagree.teledrive.data.local.dao.FolderDao
import com.drdisagree.teledrive.data.local.dao.FilePartDao
import com.drdisagree.teledrive.domain.repository.FileRepository
import com.drdisagree.teledrive.domain.repository.SettingsRepository
import com.drdisagree.teledrive.domain.repository.TransferRepository
import com.drdisagree.teledrive.domain.repository.TrashRepository
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

internal class ExplorerMountController(
    private val files: FileRepository,
    private val settings: SettingsRepository,
    private val telegram: TelegramClient,
    private val parts: FilePartDao,
    private val documentsDao: FileDao,
    private val foldersDao: FolderDao,
    private val crypto: StreamCrypto,
    private val keys: WrappedKeyRepository,
    private val transfers: TransferRepository,
    private val trash: TrashRepository,
    private val storage: AppStoragePaths
) : AutoCloseable {
    data class State(val letter: Char? = null, val ready: Boolean = false, val driveId: Long? = null, val writable: Boolean = false, val failure: MountFailure? = null, val native: Boolean = false)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutableState = MutableStateFlow(State())
    val state = mutableState.asStateFlow()
    private var mount: ExplorerMount? = null

    @Synchronized
    fun mount(driveId: Long, letter: Char, writable: Boolean) {
        if (mutableState.value.letter != null) return
        mutableState.value = State(letter)
        scope.launch {
            val candidate = try {
                ExplorerMount(driveId, files, settings, telegram, parts, documentsDao, foldersDao, crypto, keys, transfers, trash, storage, writable)
            } catch (_: Exception) {
                failPending(letter)
                return@launch
            }
            val running = synchronized(this@ExplorerMountController) {
                if (mutableState.value != State(letter) || mount != null) {
                    candidate.close()
                    return@launch
                }
                mount = candidate
                try {
                    candidate.start(letter)
                } catch (error: Exception) {
                    finish(candidate, (error as? MountException)?.failure ?: MountFailure.START_FAILED)
                    return@launch
                }
            }
            val root = File("$letter:\\")
            for (attempt in 1..100) {
                if (!running.isAlive || root.isDirectory) break
                delay(100)
            }
            if (!running.isAlive || !root.isDirectory) {
                finish(candidate, MountFailure.START_FAILED)
                return@launch
            }
            synchronized(this@ExplorerMountController) {
                if (mount === candidate) {
                    mutableState.value = State(letter, ready = true, driveId = driveId, writable = writable, native = running.native)
                    ActivityHistory.add(ActivityHistory.Kind.MOUNT)
                }
            }
            while (running.isAlive) {
                if (telegram.authState.value != TelegramAuthState.Ready
                ) {
                    finish(candidate, null)
                    return@launch
                }
                delay(500)
            }
            finish(candidate, MountFailure.START_FAILED)
        }
    }

    @Synchronized
    private fun failPending(letter: Char) {
        if (mount == null && mutableState.value == State(letter)) mutableState.value = State(failure = MountFailure.START_FAILED)
    }

    @Synchronized
    private fun finish(candidate: ExplorerMount, failure: MountFailure?) {
        if (mount !== candidate) return
        mount = null
        candidate.close()
        ActivityHistory.add(if (failure == null) ActivityHistory.Kind.SESSION_CLOSED else ActivityHistory.Kind.DRIVE_FAILURE)
        mutableState.value = State(failure = failure)
    }

    @Synchronized
    fun unmount() {
        if (mutableState.value.ready) ActivityHistory.add(ActivityHistory.Kind.UNMOUNT)
        mount?.close()
        mount = null
        mutableState.value = State()
    }

    @Synchronized
    fun clearPreviews() { mount?.clearPreviews() }

    @Synchronized
    fun previewBytes(): Long = mount?.previewBytes() ?: 0L

    override fun close() {
        scope.cancel()
        unmount()
    }
}
