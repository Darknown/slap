package app.slap.stickers.ui.vault

import android.app.Application
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.slap.stickers.SlapApplication
import app.slap.stickers.model.PackType
import app.slap.stickers.model.StickerPack
import app.slap.stickers.model.WhatsAppSyncState
import app.slap.stickers.whatsapp.WhitelistCheck
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

data class PackVaultItemUi(
    val pack: StickerPack,
    val syncState: WhatsAppSyncState,
    val mosaicFiles: List<File?>
)

class PackVaultViewModel(application: Application) : AndroidViewModel(application) {

    private val slapApp = application as SlapApplication
    private val repository = slapApp.packRepository
    private val userPreferences = slapApp.userPreferences
    private val syncRefreshTick = MutableStateFlow(0)

    private val _isImporting = MutableStateFlow(false)
    val isImporting: StateFlow<Boolean> = _isImporting.asStateFlow()

    private val _isExporting = MutableStateFlow(false)
    val isExporting: StateFlow<Boolean> = _isExporting.asStateFlow()

    private val _importProgressText = MutableStateFlow<String?>(null)
    val importProgressText: StateFlow<String?> = _importProgressText.asStateFlow()

    private val _statusMessage = MutableStateFlow<String?>(null)
    val statusMessage: StateFlow<String?> = _statusMessage.asStateFlow()

    val defaultAuthor: String
        get() = userPreferences.getLastPackAuthor()

    val items: StateFlow<List<PackVaultItemUi>> = combine(
        repository.packs,
        syncRefreshTick
    ) { packs, _ ->
        withContext(Dispatchers.IO) {
            packs.map { pack ->
                val syncState = WhitelistCheck.resolveSyncState(getApplication(), pack)
                val mosaic = List(4) { idx ->
                    pack.stickers.getOrNull(idx)?.let { sticker ->
                        repository.assetFile(pack.id, sticker.imageFileName)
                    }
                }
                PackVaultItemUi(
                    pack = pack,
                    syncState = syncState,
                    mosaicFiles = mosaic
                )
            }
        }
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = emptyList()
    )

    fun refreshSyncStatus() {
        syncRefreshTick.value += 1
    }

    fun clearStatusMessage() {
        _statusMessage.value = null
    }

    fun createPack(
        name: String,
        publisher: String,
        type: PackType,
        onCreated: (StickerPack) -> Unit
    ) {
        viewModelScope.launch {
            try {
                userPreferences.setLastPackAuthor(publisher)
                val pack = repository.createPack(name = name, publisher = publisher, type = type)
                onCreated(pack)
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                _statusMessage.value = t.localizedMessage ?: "Failed to create pack."
            }
        }
    }

    fun updatePackInfo(packId: String, name: String, publisher: String) {
        viewModelScope.launch {
            try {
                userPreferences.setLastPackAuthor(publisher)
                repository.updatePackMetadata(packId, name, publisher)
                refreshSyncStatus()
                _statusMessage.value = "Pack updated"
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                _statusMessage.value = t.localizedMessage ?: "Failed to update pack info."
            }
        }
    }

    fun duplicatePack(packId: String) {
        viewModelScope.launch {
            try {
                val copy = repository.duplicatePack(packId)
                if (copy != null) {
                    refreshSyncStatus()
                    _statusMessage.value = "Duplicated \"${copy.name}\""
                } else {
                    _statusMessage.value = "Could not duplicate pack."
                }
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                _statusMessage.value = t.localizedMessage ?: "Failed to duplicate pack."
            }
        }
    }

    fun exportPackBackup(packId: String, uri: Uri) {
        if (_isExporting.value) return
        viewModelScope.launch {
            _isExporting.value = true
            try {
                withContext(Dispatchers.IO) {
                    val stream = getApplication<Application>().contentResolver.openOutputStream(uri)
                        ?: throw IllegalStateException("Could not open backup destination.")
                    stream.use { repository.exportPackBackup(packId, it) }
                }
                _statusMessage.value = "Backup exported (.zip)"
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                _statusMessage.value = "Export failed: ${t.localizedMessage ?: t.javaClass.simpleName}"
            } finally {
                _isExporting.value = false
            }
        }
    }

    fun importPackBackup(uri: Uri) {
        if (_isImporting.value) return
        viewModelScope.launch {
            _isImporting.value = true
            _importProgressText.value = "Reading archive..."
            try {
                val result = withContext(Dispatchers.IO) {
                    val displayName = resolveDisplayName(uri)
                    val stream = getApplication<Application>().contentResolver.openInputStream(uri)
                        ?: throw IllegalStateException("Could not open selected archive file.")
                    stream.use {
                        repository.importExternalPack(
                            inputStream = it,
                            fallbackPackName = displayName,
                            onProgress = { progress ->
                                _importProgressText.value = if (progress.total > 1) {
                                    "${progress.stage} ${progress.completed}/${progress.total}"
                                } else {
                                    progress.stage
                                }
                            }
                        )
                    }
                }
                refreshSyncStatus()
                val imported = result.pack
                val count = imported.stickers.size
                val noun = if (count == 1) "sticker" else "stickers"
                val notes = buildList {
                    if (result.truncatedCount > 0) add("capped at 30")
                    if (result.skippedCount > 0) add("${result.skippedCount} skipped")
                }
                val suffix = if (notes.isNotEmpty()) " (${notes.joinToString(", ")})" else ""
                _statusMessage.value = "Imported \"${imported.name}\" ($count $noun)$suffix"
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                _statusMessage.value = "Import failed: ${t.localizedMessage ?: t.javaClass.simpleName}"
            } finally {
                _isImporting.value = false
                _importProgressText.value = null
            }
        }
    }

    private fun resolveDisplayName(uri: Uri): String? {
        return try {
            getApplication<Application>().contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) cursor.getString(idx)?.trim()?.takeIf { it.isNotEmpty() } else null
                } else null
            }
        } catch (_: Throwable) {
            null
        }
    }

    fun markPackSynced(packId: String) {
        viewModelScope.launch {
            try {
                repository.markPackSynced(packId)
                refreshSyncStatus()
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                _statusMessage.value = t.localizedMessage ?: "Failed to update sync state."
            }
        }
    }

    fun deletePack(packId: String) {
        viewModelScope.launch {
            try {
                repository.deletePack(packId)
                refreshSyncStatus()
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                _statusMessage.value = t.localizedMessage ?: "Failed to delete pack."
            }
        }
    }
}
