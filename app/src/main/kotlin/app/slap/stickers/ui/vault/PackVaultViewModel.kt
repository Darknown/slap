package app.slap.stickers.ui.vault

import android.app.Application
import android.net.Uri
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

    private val repository = (application as SlapApplication).packRepository
    private val syncRefreshTick = MutableStateFlow(0)

    private val _isImporting = MutableStateFlow(false)
    val isImporting: StateFlow<Boolean> = _isImporting.asStateFlow()

    private val _statusMessage = MutableStateFlow<String?>(null)
    val statusMessage: StateFlow<String?> = _statusMessage.asStateFlow()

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
                val pack = repository.createPack(name = name, publisher = publisher, type = type)
                onCreated(pack)
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                _statusMessage.value = t.localizedMessage ?: "Failed to create pack."
            }
        }
    }

    fun importPackBackup(uri: Uri) {
        if (_isImporting.value) return
        viewModelScope.launch {
            _isImporting.value = true
            try {
                val imported = withContext(Dispatchers.IO) {
                    val stream = getApplication<Application>().contentResolver.openInputStream(uri)
                        ?: throw IllegalStateException("Could not open selected backup file.")
                    stream.use { repository.importPackBackup(it) }
                }
                refreshSyncStatus()
                val count = imported.stickers.size
                val noun = if (count == 1) "sticker" else "stickers"
                _statusMessage.value = "Imported \"${imported.name}\" ($count $noun)"
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                _statusMessage.value = "Import failed: ${t.localizedMessage ?: t.javaClass.simpleName}"
            } finally {
                _isImporting.value = false
            }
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
