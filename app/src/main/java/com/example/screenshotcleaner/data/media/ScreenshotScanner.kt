package com.example.screenshotcleaner.data.media

import android.content.ContentUris
import android.content.Context
import android.os.Build
import android.provider.MediaStore
import com.example.screenshotcleaner.domain.ScreenshotItem
import java.time.Clock
import java.time.Instant
import java.time.temporal.ChronoUnit

class ScreenshotScanner(
    private val context: Context,
    private val clock: Clock = Clock.systemUTC()
) : ScreenshotDataSource {
    override fun findOldScreenshots(ageDays: Long): List<ScreenshotItem> {
        val cutoffSeconds = screenshotCutoffSeconds(Instant.now(clock), ageDays)

        val collection = MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        val sdkInt = Build.VERSION.SDK_INT
        val projection = screenshotProjection(sdkInt >= Build.VERSION_CODES.Q)

        val selection = screenshotSelection(sdkInt)
        val selectionArgs = arrayOf(cutoffSeconds.toString())
        // Screenshots imported together can share a timestamp. Keep their review order stable.
        val sortOrder = "${MediaStore.Images.Media.DATE_ADDED} ASC, ${MediaStore.Images.Media._ID} ASC"

        return context.contentResolver.query(
            collection,
            projection,
            selection,
            selectionArgs,
            sortOrder
        )?.use { cursor ->
            val idColumn = cursor.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
            val nameColumn = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.DISPLAY_NAME)
            val addedColumn = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.DATE_ADDED)
            val modifiedColumn = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.DATE_MODIFIED)
            val folderColumn = cursor.getColumnIndex(
                if (sdkInt >= Build.VERSION_CODES.Q) {
                    MediaStore.Images.Media.RELATIVE_PATH
                } else {
                    MediaStore.Images.ImageColumns.BUCKET_DISPLAY_NAME
                }
            )

            buildList {
                while (cursor.moveToNext()) {
                    val id = cursor.getLong(idColumn)
                    val displayName = cursor.getString(nameColumn).orEmpty()
                    val folder = folderColumn.takeIf { it >= 0 }?.let(cursor::getString)

                    if (ScreenshotNameMatcher.looksLikeScreenshot(displayName, folder)) {
                        add(
                            ScreenshotItem(
                                id = id,
                                uri = ContentUris.withAppendedId(collection, id),
                                displayName = displayName,
                                dateAddedSeconds = cursor.getLong(addedColumn),
                                dateModifiedSeconds = cursor.getLong(modifiedColumn)
                            )
                        )
                    }
                }
            }
        } ?: throw IllegalStateException("MediaStore did not return a screenshot query result.")
    }
}

internal fun screenshotCutoffSeconds(now: Instant, ageDays: Long): Long {
    return now.minus(ageDays, ChronoUnit.DAYS).epochSecond
}

internal fun screenshotSelection(sdkInt: Int): String {
    return buildList {
        add("${MediaStore.Images.Media.DATE_ADDED} <= ?")
        if (sdkInt >= Build.VERSION_CODES.Q) {
            add("${MediaStore.MediaColumns.IS_PENDING} = 0")
        }
        if (sdkInt >= Build.VERSION_CODES.R) {
            add("${MediaStore.MediaColumns.IS_TRASHED} = 0")
        }
    }.joinToString(separator = " AND ")
}

internal fun screenshotProjection(includeRelativePath: Boolean): Array<String> {
    return buildList {
        add(MediaStore.Images.Media._ID)
        add(MediaStore.Images.Media.DISPLAY_NAME)
        add(MediaStore.Images.Media.DATE_ADDED)
        add(MediaStore.Images.Media.DATE_MODIFIED)
        if (includeRelativePath) {
            add(MediaStore.Images.Media.RELATIVE_PATH)
        } else {
            // Before Android 10, the image bucket identifies the containing folder.
            add(MediaStore.Images.ImageColumns.BUCKET_DISPLAY_NAME)
        }
    }.toTypedArray()
}
