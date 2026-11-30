package com.example.screenshotcleaner.data.media

import android.app.Application
import android.content.ContentProvider
import android.content.ContentValues
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.database.MatrixCursor
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [26, 28, 29, 30, 35], application = Application::class, manifest = Config.NONE)
class ScreenshotScannerQueryTest {
    private lateinit var provider: QueryResultProvider
    private lateinit var scanner: ScreenshotScanner

    @Before
    fun setUp() {
        val context = RuntimeEnvironment.getApplication()
        provider = QueryResultProvider()
        provider.attachInfo(context, ProviderInfo().apply { authority = MediaStore.AUTHORITY })
        ShadowContentResolver.registerProviderInternal(MediaStore.AUTHORITY, provider)
        scanner = ScreenshotScanner(
            context,
            Clock.fixed(Instant.parse("2026-10-10T12:00:00Z"), ZoneOffset.UTC)
        )
    }

    @Test
    fun equalTimestampsUseMediaIdOrderWhileOlderScreenshotsStayFirst() {
        SQLiteDatabase.create(null).use { database ->
            database.execSQL(
                """CREATE TABLE images (
                    _id INTEGER, _display_name TEXT, date_added INTEGER, date_modified INTEGER,
                    relative_path TEXT, bucket_display_name TEXT,
                    is_pending INTEGER DEFAULT 0, is_trashed INTEGER DEFAULT 0
                )"""
            )
            // Deliberately insert tied timestamps out of ID order and a newer image first.
            listOf(5L to 2L, 42L to 1L, 7L to 1L).forEach { (id, added) ->
                database.insertOrThrow("images", null, ContentValues().apply {
                    put("_id", id)
                    put("_display_name", "Screenshot_$id.png")
                    put("date_added", added)
                    put("date_modified", added)
                })
            }
            provider.database = database

            repeat(2) {
                assertEquals(listOf(7L, 42L, 5L), scanner.findOldScreenshots(30).map { it.id })
            }
        }
    }

    @Test
    fun nullQueryResultIsReportedAsFailure() {
        provider.result = null

        assertThrows(IllegalStateException::class.java) {
            scanner.findOldScreenshots(ageDays = 30)
        }
    }

    @Test
    fun successfulEmptyQueryReturnsNoScreenshotsAndClosesCursor() {
        val cursor = screenshotCursor()
        provider.result = cursor

        assertTrue(scanner.findOldScreenshots(ageDays = 30).isEmpty())
        assertTrue(cursor.isClosed)
    }

    @Test
    fun successfulQueryReturnsScreenshotAndClosesCursor() {
        val cursor = screenshotCursor().apply {
            addRow(arrayOf(42L, "Screenshot_42.png", 1L, 1L))
        }
        provider.result = cursor

        assertEquals(listOf(42L), scanner.findOldScreenshots(ageDays = 30).map { it.id })
        assertTrue(cursor.isClosed)
    }

    @Test
    fun renamedScreenshotIsFoundByItsFolder() {
        val folderColumn = if (Build.VERSION.SDK_INT >= 29) "relative_path" else "bucket_display_name"
        val folder = if (Build.VERSION.SDK_INT >= 29) "Pictures/Screenshots/" else "Screenshots"
        val cursor = screenshotCursor(folderColumn).apply {
            addRow(arrayOf(42L, "receipt.png", 1L, 1L, folder))
        }
        provider.result = cursor

        assertEquals(listOf(42L), scanner.findOldScreenshots(ageDays = 30).map { it.id })
        assertTrue(provider.requestedProjection.orEmpty().contains(folderColumn))
        assertTrue(cursor.isClosed)
    }

    @Test
    fun ordinaryPhotosAreNotMatchedByTheirFolder() {
        val folderColumn = if (Build.VERSION.SDK_INT >= 29) "relative_path" else "bucket_display_name"
        val folder = if (Build.VERSION.SDK_INT >= 29) "DCIM/Camera/" else "Camera"
        val cursor = screenshotCursor(folderColumn).apply {
            addRow(arrayOf(42L, "IMG_42.jpg", 1L, 1L, folder))
        }
        provider.result = cursor

        assertTrue(scanner.findOldScreenshots(ageDays = 30).isEmpty())
        assertTrue(cursor.isClosed)
    }

    @Test
    fun nullFolderStillAllowsFilenameDetection() {
        val folderColumn = if (Build.VERSION.SDK_INT >= 29) "relative_path" else "bucket_display_name"
        val cursor = screenshotCursor(folderColumn).apply {
            addRow(arrayOf(42L, "Screenshot_42.png", 1L, 1L, null))
            addRow(arrayOf(43L, "IMG_43.jpg", 1L, 1L, null))
        }
        provider.result = cursor

        assertEquals(listOf(42L), scanner.findOldScreenshots(ageDays = 30).map { it.id })
        assertTrue(cursor.isClosed)
    }

    @Test
    fun malformedQueryResultPropagatesFailureAndClosesCursor() {
        val cursor = MatrixCursor(arrayOf(MediaStore.Images.Media._ID))
        provider.result = cursor

        assertThrows(IllegalArgumentException::class.java) {
            scanner.findOldScreenshots(ageDays = 30)
        }
        assertTrue(cursor.isClosed)
    }

    private fun screenshotCursor(vararg folderColumns: String) = MatrixCursor(
        arrayOf(
            MediaStore.Images.Media._ID,
            MediaStore.Images.Media.DISPLAY_NAME,
            MediaStore.Images.Media.DATE_ADDED,
            MediaStore.Images.Media.DATE_MODIFIED
        ) + folderColumns
    )
}

private class QueryResultProvider : ContentProvider() {
    var database: SQLiteDatabase? = null
    var result: Cursor? = null
    var requestedProjection: Array<out String>? = null

    override fun onCreate(): Boolean = true

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?
    ): Cursor? {
        requestedProjection = projection
        database?.let {
            return it.query("images", projection, selection, selectionArgs, null, null, sortOrder)
        }
        return result
    }

    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = error("Unexpected insert")
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int =
        error("Unexpected delete")

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?
    ): Int = error("Unexpected update")
}
