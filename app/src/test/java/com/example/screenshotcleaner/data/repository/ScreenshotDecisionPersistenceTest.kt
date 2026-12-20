package com.example.screenshotcleaner.data.repository

import android.content.Context
import android.net.Uri
import androidx.room.Room
import com.example.screenshotcleaner.data.local.ScreenshotCleanerDatabase
import com.example.screenshotcleaner.data.media.ScreenshotDataSource
import com.example.screenshotcleaner.domain.ScreenshotDecision
import com.example.screenshotcleaner.domain.ScreenshotItem
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [26, 35])
class ScreenshotDecisionPersistenceTest {
    private lateinit var context: Context
    private var database: ScreenshotCleanerDatabase? = null
    private val databaseName = "decision-persistence-test.db"
    private val screenshots = listOf(item(11), item(22), item(33))
    private val scanner = object : ScreenshotDataSource {
        override fun findOldScreenshots(ageDays: Long) = screenshots
    }

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        context.deleteDatabase(databaseName)
    }

    @After
    fun tearDown() {
        database?.close()
        context.deleteDatabase(databaseName)
    }

    @Test
    fun keptAndDeletedScreenshotsStayExcludedAfterDatabaseReopens() = runTest {
        val original = openRepository()
        assertEquals(screenshots, original.getPendingOldScreenshots())
        original.keep(screenshots[0])
        original.markDeleted(screenshots[1])

        val reopened = reopenRepository()

        assertEquals(listOf(screenshots[2]), reopened.getPendingOldScreenshots())
        assertEquals(listOf(11L), database!!.screenshotDecisionDao()
            .mediaIdsForDecisions(listOf(ScreenshotDecision.KEPT)))
        assertEquals(listOf(22L), database!!.screenshotDecisionDao()
            .mediaIdsForDecisions(listOf(ScreenshotDecision.DELETED)))
    }

    @Test
    fun replacementDecisionSurvivesAnotherReopen() = runTest {
        openRepository().keep(screenshots[0])
        reopenRepository().markDeleted(screenshots[0])

        val reopened = reopenRepository()

        assertEquals(screenshots.drop(1), reopened.getPendingOldScreenshots())
        assertEquals(emptyList<Long>(), database!!.screenshotDecisionDao()
            .mediaIdsForDecisions(listOf(ScreenshotDecision.KEPT)))
        assertEquals(listOf(11L), database!!.screenshotDecisionDao()
            .mediaIdsForDecisions(listOf(ScreenshotDecision.DELETED)))
    }

    private fun openRepository(): ScreenshotRepository {
        val opened = Room.databaseBuilder(
            context, ScreenshotCleanerDatabase::class.java, databaseName
        ).build()
        database = opened
        return ScreenshotRepository(scanner, opened.screenshotDecisionDao())
    }

    private fun reopenRepository(): ScreenshotRepository {
        database!!.close()
        database = null
        return openRepository()
    }

    private fun item(id: Long) = ScreenshotItem(
        id = id,
        uri = Uri.parse("content://media/external/images/media/$id"),
        displayName = "Screenshot_$id.png",
        dateAddedSeconds = 1L,
        dateModifiedSeconds = 1L
    )
}
