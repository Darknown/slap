package app.slap.stickers

import android.app.Application
import android.os.Build
import app.slap.stickers.data.StickerPackRepository
import app.slap.stickers.data.UserPreferencesStore
import app.slap.stickers.media.SubjectCutoutEngine
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.gif.AnimatedImageDecoder
import coil3.gif.GifDecoder

class SlapApplication : Application(), SingletonImageLoader.Factory {

    lateinit var packRepository: StickerPackRepository
        private set

    lateinit var userPreferences: UserPreferencesStore
        private set

    override fun onCreate() {
        super.onCreate()
        CrashLogStore.install(this)
        userPreferences = UserPreferencesStore(applicationContext)
        packRepository = StickerPackRepository(applicationContext)
        try {
            SubjectCutoutEngine.warmUpModel(applicationContext)
        } catch (_: Throwable) {
        }
    }

    override fun newImageLoader(context: PlatformContext): ImageLoader {
        return ImageLoader.Builder(context)
            .components {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    add(AnimatedImageDecoder.Factory())
                } else {
                    add(GifDecoder.Factory())
                }
            }
            .build()
    }
}
