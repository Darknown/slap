package app.slap.stickers.ui.detail

import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.slap.stickers.SlapApplication
import app.slap.stickers.media.AudioPlaybackState
import app.slap.stickers.media.AudioPreviewPlayer
import app.slap.stickers.model.StickerItem
import app.slap.stickers.model.StickerPack
import app.slap.stickers.model.WhatsAppSyncState
import app.slap.stickers.whatsapp.WhitelistCheck
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.max

data class PackDetailUiState(
    val isLoading: Boolean = true,
    val pack: StickerPack? = null,
    val trayFile: File? = null,
    val syncState: WhatsAppSyncState = WhatsAppSyncState.NOT_ADDED,
    val audioState: AudioPlaybackState = AudioPlaybackState(),
    val isExporting: Boolean = false,
    val statusMessage: String? = null
)

private data class PackSyncSnapshot(
    val isLoading: Boolean,
    val pack: StickerPack?,
    val trayFile: File?,
    val syncState: WhatsAppSyncState
)

class PackDetailViewModel(application: Application) : AndroidViewModel(application) {

    private val repository = (application as SlapApplication).packRepository
    private val audioPlayer = AudioPreviewPlayer(application, viewModelScope)

    private val packIdFlow = MutableStateFlow("")
    private val syncTick = MutableStateFlow(0)
    private val isExportingFlow = MutableStateFlow(false)
    private val statusMessageFlow = MutableStateFlow<String?>(null)

    /**
     * Upstream pack + WhatsApp sync snapshot flow.
     * Deliberately excludes `audioPlayer.state` so 40ms audio playback progress updates
     * NEVER trigger cross-process WhatsApp ContentProvider IPC!
     */
    private val packSnapshotFlow = combine(
        repository.packs,
        packIdFlow,
        syncTick
    ) { packs, id, _ ->
        if (id.isBlank()) {
            PackSyncSnapshot(isLoading = true, pack = null, trayFile = null, syncState = WhatsAppSyncState.NOT_ADDED)
        } else {
            val pack = packs.firstOrNull { it.id == id }
            if (pack == null) {
                PackSyncSnapshot(isLoading = false, pack = null, trayFile = null, syncState = WhatsAppSyncState.NOT_ADDED)
            } else {
                val sync = withContext(Dispatchers.IO) {
                    WhitelistCheck.resolveSyncState(getApplication(), pack)
                }
                val tray = repository.assetFile(pack.id, pack.trayImageFile)
                PackSyncSnapshot(isLoading = false, pack = pack, trayFile = tray, syncState = sync)
            }
        }
    }

    val uiState: StateFlow<PackDetailUiState> = combine(
        packSnapshotFlow,
        audioPlayer.state,
        isExportingFlow,
        statusMessageFlow
    ) { snapshot, audio, exporting, status ->
        PackDetailUiState(
            isLoading = snapshot.isLoading,
            pack = snapshot.pack,
            trayFile = snapshot.trayFile,
            syncState = snapshot.syncState,
            audioState = audio,
            isExporting = exporting,
            statusMessage = status ?: audio.errorMessage
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = PackDetailUiState(isLoading = true)
    )

    fun bindPack(packId: String) {
        packIdFlow.value = packId
        syncTick.value += 1
    }

    fun refreshSyncStatus() {
        syncTick.value += 1
    }

    fun clearStatusMessage() {
        statusMessageFlow.value = null
        if (audioPlayer.state.value.errorMessage != null) {
            audioPlayer.stop()
        }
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
            try {
                repository.updatePackMetadata(packId, name, publisher)
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                statusMessageFlow.value = t.localizedMessage ?: "Failed to update pack info."
            }
        }
    }

    fun updateTrayIconFromUri(packId: String, uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val bitmap = decodeDownsampledTrayBitmap(uri, maxDim = 256)
                    ?: throw IllegalStateException("Could not decode selected image.")
                try {
                    repository.updateTrayIconFromBitmap(packId, bitmap)
                } finally {
                    bitmap.recycle()
                }
                statusMessageFlow.value = "Tray icon updated (96×96)"
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                statusMessageFlow.value = "Tray icon update failed: ${t.localizedMessage ?: t.javaClass.simpleName}"
            }
        }
    }

    private fun decodeDownsampledTrayBitmap(uri: Uri, maxDim: Int): Bitmap? {
        val resolver = getApplication<Application>().contentResolver
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val source = ImageDecoder.createSource(resolver, uri)
            return ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val w = info.size.width.coerceAtLeast(1)
                val h = info.size.height.coerceAtLeast(1)
                val longest = max(w, h)
                if (longest > maxDim) {
                    val scale = maxDim.toFloat() / longest.toFloat()
                    decoder.setTargetSize(
                        (w * scale).toInt().coerceAtLeast(1),
                        (h * scale).toInt().coerceAtLeast(1)
                    )
                }
            }
        }
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
        val maxSide = max(opts.outWidth, opts.outHeight).coerceAtLeast(1)
        var sampleSize = 1
        while (maxSide / (sampleSize * 2) >= maxDim) {
            sampleSize *= 2
        }
        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, decodeOpts) }
    }

    fun exportPackBackup(packId: String, uri: Uri) {
        if (isExportingFlow.value) return
        viewModelScope.launch {
            isExportingFlow.value = true
            try {
                withContext(Dispatchers.IO) {
                    val stream = getApplication<Application>().contentResolver.openOutputStream(uri)
                        ?: throw IllegalStateException("Could not open backup destination.")
                    stream.use { repository.exportPackBackup(packId, it) }
                }
                statusMessageFlow.value = "Backup exported (.zip)"
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                statusMessageFlow.value = "Export failed: ${t.localizedMessage ?: t.javaClass.simpleName}"
            } finally {
                isExportingFlow.value = false
            }
        }
    }

    fun setStickerAsTrayIcon(packId: String, stickerId: String) {
        viewModelScope.launch {
            try {
                repository.updateTrayIconFromSticker(packId, stickerId)
                statusMessageFlow.value = "Tray icon updated"
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                statusMessageFlow.value = t.localizedMessage ?: "Failed to set tray icon."
            }
        }
    }

    fun moveSticker(packId: String, stickerId: String, delta: Int) {
        viewModelScope.launch {
            try {
                repository.moveSticker(packId, stickerId, delta)
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                statusMessageFlow.value = t.localizedMessage ?: "Failed to reorder sticker."
            }
        }
    }

    fun duplicateSticker(packId: String, stickerId: String) {
        viewModelScope.launch {
            try {
                repository.duplicateSticker(packId, stickerId)
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                statusMessageFlow.value = t.localizedMessage ?: "Failed to duplicate sticker."
            }
        }
    }

    fun deleteSticker(packId: String, stickerId: String) {
        viewModelScope.launch {
            try {
                if (audioPlayer.state.value.activeKey == stickerId) {
                    audioPlayer.stop()
                }
                repository.deleteSticker(packId, stickerId)
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                statusMessageFlow.value = t.localizedMessage ?: "Failed to delete sticker."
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
                statusMessageFlow.value = t.localizedMessage ?: "Failed to update sync state."
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        audioPlayer.release()
    }
}
