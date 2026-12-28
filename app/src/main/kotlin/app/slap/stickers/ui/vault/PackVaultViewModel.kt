package app.slap.stickers.ui.vault

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.slap.stickers.SlapApplication
import app.slap.stickers.model.PackType
import app.slap.stickers.model.StickerPack
import app.slap.stickers.model.WhatsAppSyncState
import app.slap.stickers.whatsapp.WhitelistCheck
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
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

    fun createPack(
        name: String,
        publisher: String,
        type: PackType,
        onCreated: (StickerPack) -> Unit
    ) {
        viewModelScope.launch {
            val pack = repository.createPack(name = name, publisher = publisher, type = type)
            onCreated(pack)
        }
    }

    fun markPackSynced(packId: String) {
        viewModelScope.launch {
            repository.markPackSynced(packId)
            refreshSyncStatus()
        }
    }

    fun deletePack(packId: String) {
        viewModelScope.launch {
            repository.deletePack(packId)
            refreshSyncStatus()
        }
    }
}
