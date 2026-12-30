package app.slap.stickers.data

import androidx.test.core.app.ApplicationProvider
import app.slap.stickers.SlapApplication
import app.slap.stickers.model.CanvasBackgroundMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = SlapApplication::class)
class UserPreferencesStoreTest {

    private lateinit var app: SlapApplication

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        app.userPreferences.clear()
    }

    @Test
    fun `fresh store returns documented defaults`() {
        val store = UserPreferencesStore(app)
        assertEquals(UserPreferencesStore.DEFAULT_PACK_AUTHOR, store.getLastPackAuthor())
        assertEquals(CanvasBackgroundMode.WHATSAPP_DARK, store.getCanvasBackgroundMode())
        assertEquals(UserPreferencesStore.DEFAULT_OUTLINE_WIDTH_PX, store.getStaticOutlineWidthPx(), 0.001f)
        assertEquals(UserPreferencesStore.DEFAULT_OUTLINE_COLOR_ARGB, store.getStaticOutlineColorArgb())
        assertTrue(store.getPreferSmartCutout())
    }

    @Test
    fun `persists all preferences across store instances and clamps out-of-range values`() {
        val writer = UserPreferencesStore(app)
        writer.setLastPackAuthor("  DJ Sticker  ")
        writer.setCanvasBackgroundMode(CanvasBackgroundMode.CHECKERBOARD)
        writer.setStaticOutlineWidthPx(42f) // should clamp to 24f
        writer.setStaticOutlineColorArgb(0xFFCCFF00.toInt())
        writer.setPreferSmartCutout(false)

        val reader = UserPreferencesStore(app)
        assertEquals("DJ Sticker", reader.getLastPackAuthor())
        assertEquals(CanvasBackgroundMode.CHECKERBOARD, reader.getCanvasBackgroundMode())
        assertEquals(24f, reader.getStaticOutlineWidthPx(), 0.001f)
        assertEquals(0xFFCCFF00.toInt(), reader.getStaticOutlineColorArgb())
        assertFalse(reader.getPreferSmartCutout())

        // Negative width clamps to 0f and blank author is ignored
        writer.setStaticOutlineWidthPx(-10f)
        writer.setLastPackAuthor("   ")
        assertEquals(0f, reader.getStaticOutlineWidthPx(), 0.001f)
        assertEquals("DJ Sticker", reader.getLastPackAuthor())
    }
}
