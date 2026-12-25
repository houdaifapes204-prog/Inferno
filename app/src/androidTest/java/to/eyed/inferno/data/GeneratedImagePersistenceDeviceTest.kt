package to.eyed.inferno.data

import android.graphics.Bitmap
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import to.eyed.inferno.data.db.ChatDatabase
import to.eyed.inferno.imagegen.GenerationMeta

/**
 * Verifies the user-facing promise behind the Gallery: a completed image remains available after the
 * Room database is closed and opened again, just as it is after leaving and reopening the app.
 *
 * The test uses an isolated database filename and a generated test image under the app's private files dir.
 */
@RunWith(AndroidJUnit4::class)
class GeneratedImagePersistenceDeviceTest {
    @Test
    fun generatedImageAndGalleryEntrySurviveDatabaseReopen() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val databaseName = "generated-image-persistence-test.db"
        context.deleteDatabase(databaseName)

        val imageUtil = ImageUtil(context)
        val firstDb = Room.databaseBuilder(context, ChatDatabase::class.java, databaseName).build()
        var savedId: String? = null
        var savedPath: String? = null
        var savedThumbPath: String? = null

        try {
            val bitmap = Bitmap.createBitmap(96, 64, Bitmap.Config.ARGB_8888)
            val png = try {
                ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
            } finally {
                bitmap.recycle()
            }
            val store = GeneratedImageStoreImpl(firstDb.generatedImages(), imageUtil)
            val record = store.save(
                png,
                GenerationMeta(
                    modelId = "sdxs-512-q8_0",
                    prompt = "persistence test",
                    negative = "",
                    width = 96,
                    height = 64,
                    steps = 1,
                    seed = 42L,
                    sampler = "EULER",
                    totalMs = 1_000L,
                    createdAt = 1_700_000_000_000L,
                ),
            )
            savedId = record.id
            savedPath = record.path
            savedThumbPath = record.thumbPath
            assertTrue("the PNG must be written to persistent app files", File(record.path).isFile)
            assertTrue("the gallery thumbnail must be written too", File(record.thumbPath).isFile)
        } finally {
            firstDb.close()
        }

        val reopenedDb = Room.databaseBuilder(context, ChatDatabase::class.java, databaseName).build()
        try {
            val rows = withTimeout(5_000) {
                GeneratedImageStoreImpl(reopenedDb.generatedImages(), imageUtil).all.first { records ->
                    records.any { it.id == savedId }
                }
            }
            val restored = rows.single { it.id == savedId }
            assertEquals(savedPath, restored.path)
            assertEquals(savedThumbPath, restored.thumbPath)
            assertTrue("the saved PNG must still exist after reopening", File(restored.path).isFile)
            assertTrue("the saved thumbnail must still exist after reopening", File(restored.thumbPath).isFile)
            assertNotNull(restored.prompt)
            assertEquals("persistence test", restored.prompt)
        } finally {
            if (savedPath != null && savedThumbPath != null) {
                imageUtil.deleteGenerated(savedPath!!, savedThumbPath!!)
            }
            reopenedDb.close()
            context.deleteDatabase(databaseName)
        }
    }
}
