package app.slap.stickers.ui.detail

import android.app.Application
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.slap.stickers.SlapApplication
import app.slap.stickers.media.AudioPlaybackState
import app.slap.stickers.media.AudioPreviewPlayer
import app.slap.stickers.model.StickerItem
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

data class PackDetailUiState(
    val pack: StickerPack? = null,
    val trayFile: File? = null,
    val syncState: WhatsAppSyncState = WhatsAppSyncState.NOT_ADDED,
    val audioState: AudioPlaybackState = AudioPlaybackState()
)

class PackDetailViewModel(application: Application) : AndroidViewModel(application) {

    private val repository = (application as SlapApplication).packRepository
    private val audioPlayer = AudioPreviewPlayer(application, viewModelScope)

    private val packIdFlow = MutableStateFlow("")
    private val syncTick = MutableStateFlow(0)

    val uiState: StateFlow<PackDetailUiState> = combine(
        repository.packs,
        packIdFlow,
        syncTick,
        audioPlayer.state
    ) { packs, id, _, audio ->
        val pack = packs.firstOrNull { it.id == id }
        if (pack == null) {
            PackDetailUiState(audioState = audio)
        } else {
            val sync = withContext(Dispatchers.IO) {
                WhitelistCheck.resolveSyncState(getApplication(), pack)
            }
            val tray = repository.assetFile(pack.id, pack.trayImageFile)
            PackDetailUiState(
                pack = pack,
                trayFile = tray,
                syncState = sync,
                audioState = audio
            )
        }
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = PackDetailUiState()
    )

    fun bindPack(packId: String) {
        packIdFlow.value = packId
        syncTick.value += 1
    }

    fun refreshSyncStatus() {
        syncTick.value += 1
    }

    fun assetFile(packId: String, fileName: String): File = repository.assetFile(packId, fileName)

    fun onStickerTapped(packId: String, sticker: StickerItem) {
        val soundName = sticker.soundFileName
        if (!soundName.isNullOrBlank()) {
            val soundFile = repository.assetFile(packId, soundName)
            audioPlayer.playFile(key = sticker.id, file = soundFile)
        } else {
            audioPlayer.stop()
        }
    }

    fun stopAudio() {
        audioPlayer.stop()
    }

    fun updatePackInfo(packId: String, name: String, publisher: String) {
        viewModelScope.launch {
            repository.updatePackMetadata(packId, name, publisher)
        }
    }

    fun updateTrayIconFromUri(packId: String, uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                getApplication<Application>().contentResolver.openInputStream(uri)?.use { stream ->
                    val bitmap = BitmapFactory.decodeStream(stream)
                    if (bitmap != null) {
                        repository.updateTrayIconFromBitmap(packId, bitmap)
                        bitmap.recycle()
                    }
                }
            } catch (_: Exception) {
            }
        }
    }

    fun setStickerAsTrayIcon(packId: String, stickerId: String) {
        viewModelScope.launch {
            repository.updateTrayIconFromSticker(packId, stickerId)
        }
    }

    fun moveSticker(packId: String, stickerId: String, delta: Int) {
        viewModelScope.launch {
            repository.moveSticker(packId, stickerId, delta)
        }
    }

    fun duplicateSticker(packId: String, stickerId: String) {
        viewModelScope.launch {
            repository.duplicateSticker(packId, stickerId)
        }
    }

    fun deleteSticker(packId: String, stickerId: String) {
        viewModelScope.launch {
            if (audioPlayer.state.value.activeKey == stickerId) {
                audioPlayer.stop()
            }
            repository.deleteSticker(packId, stickerId)
        }
    }

    fun markPackSynced(packId: String) {
        viewModelScope.launch {
            repository.markPackSynced(packId)
            refreshSyncStatus()
        }
    }

    override fun onCleared() {
        super.onCleared()
        audioPlayer.release()
    }
}
