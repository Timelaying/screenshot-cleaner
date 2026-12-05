package com.example.screenshotcleaner.data.media

import android.app.Application
import android.content.ContentProvider
import android.content.ContentValues
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [26, 28, 29, 30, 35], application = Application::class, manifest = Config.NONE)
class ScreenshotScannerFilterQueryTest {
    private lateinit var database: SQLiteDatabase
    private lateinit var scanner: ScreenshotScanner

    @Before
    fun setUp() {
        database = SQLiteDatabase.create(null)
        // Omit unavailable columns so unsupported projections or filters fail on older APIs.
        val folder = if (Build.VERSION.SDK_INT >= 29) "relative_path" else "bucket_display_name"
        val visibility = buildString {
            if (Build.VERSION.SDK_INT >= 29) append(", is_pending INTEGER DEFAULT 0")
            if (Build.VERSION.SDK_INT >= 30) append(", is_trashed INTEGER DEFAULT 0")
        }
        database.execSQL(
            "CREATE TABLE images (_id INTEGER, _display_name TEXT, date_added INTEGER, " +
                "date_modified INTEGER, $folder TEXT$visibility)"
        )
        val context = RuntimeEnvironment.getApplication()
        val provider = FilterQueryProvider(database)
        provider.attachInfo(context, ProviderInfo().apply { authority = MediaStore.AUTHORITY })
        ShadowContentResolver.registerProviderInternal(MediaStore.AUTHORITY, provider)
        scanner = ScreenshotScanner(context, Clock.fixed(Instant.parse("2026-10-10T12:00:00Z"), ZoneOffset.UTC))
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun thirtyDayCutoffIncludesBoundaryButExcludesNewerImages() {
        val cutoff = Instant.parse("2026-09-10T12:00:00Z").epochSecond
        insert(1, cutoff - 1)
        insert(2, cutoff)
        insert(3, cutoff + 1)
        insert(4, Instant.parse("2026-10-10T12:00:00Z").epochSecond)

        assertEquals(listOf(1L, 2L), scanner.findOldScreenshots(30).map { it.id })
    }

    @Test
    fun selectedAgeChangesTheActualQueryCutoff() {
        insert(1, Instant.parse("2026-09-01T12:00:00Z").epochSecond)
        insert(2, Instant.parse("2026-09-20T12:00:00Z").epochSecond)
        insert(3, Instant.parse("2026-10-09T12:00:00Z").epochSecond)

        assertEquals(listOf(1L), scanner.findOldScreenshots(30).map { it.id })
        assertEquals(listOf(1L, 2L), scanner.findOldScreenshots(7).map { it.id })
        assertEquals(listOf(1L), scanner.findOldScreenshots(30).map { it.id })
    }

    @Test
    fun onlyVisibleOldScreenshotsSurviveQueryAndNameFiltering() {
        insert(1, 1)
        insert(2, 1, name = "IMG_2.jpg")
        if (Build.VERSION.SDK_INT >= 29) insert(3, 1, pending = true)
        if (Build.VERSION.SDK_INT >= 30) {
            insert(4, 1, trashed = true)
            insert(5, 1, pending = true, trashed = true)
        }

        assertEquals(listOf(1L), scanner.findOldScreenshots(30).map { it.id })
    }

    private fun insert(
        id: Long,
        added: Long,
        name: String = "Screenshot_$id.png",
        pending: Boolean = false,
        trashed: Boolean = false
    ) {
        database.insertOrThrow("images", null, ContentValues().apply {
            put("_id", id)
            put("_display_name", name)
            put("date_added", added)
            put("date_modified", added)
            if (Build.VERSION.SDK_INT >= 29) put("is_pending", if (pending) 1 else 0)
            if (Build.VERSION.SDK_INT >= 30) put("is_trashed", if (trashed) 1 else 0)
        })
    }
}

private class FilterQueryProvider(private val database: SQLiteDatabase) : ContentProvider() {
    override fun onCreate(): Boolean = true
    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?
    ): Cursor = database.query("images", projection, selection, selectionArgs, null, null, sortOrder)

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
