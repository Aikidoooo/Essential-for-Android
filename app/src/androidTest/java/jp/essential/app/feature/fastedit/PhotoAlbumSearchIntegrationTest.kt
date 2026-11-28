package jp.essential.app.feature.fastedit

import android.content.Context
import android.content.Intent
import androidx.activity.compose.setContent
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import jp.essential.app.MainActivity
import jp.essential.app.ui.theme.EssentialTheme
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.File

class PhotoAlbumSearchIntegrationTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val name = "D2-Album-${System.nanoTime()}"
    private val secondName = "$name-B"

    @After fun cleanup() { runBlocking { PhotoAlbumStore(context).load().filter { it.name == name || it.name == secondName }.forEach { PhotoAlbumStore(context).delete(it.id) } } }

    @Test fun albumStoreCreatesTogglesAndDeletes() = runBlocking<Unit> {
        val store = PhotoAlbumStore(context)
        val created = store.create(name, "旅行").single { it.name == name }
        assertEquals("旅行", created.folder)
        val uri = "content://essential/test/${System.nanoTime()}"
        val updated = store.toggle(created.id, uri).single { it.id == created.id }
        assertTrue(updated.contains(uri))
        val covered = store.setCover(created.id, uri).single { it.id == created.id }
        assertEquals(uri, covered.coverUri)
        val removed = store.toggle(created.id, uri).single { it.id == created.id }
        assertTrue(!removed.contains(uri))
        assertTrue(removed.coverUri == null)
        assertTrue(store.delete(created.id).none { it.id == created.id })
    }

    @Test fun albumsCopyMoveAndKeepCover() = runBlocking<Unit> {
        val store = PhotoAlbumStore(context)
        val a = store.create(name, "A").single { it.name == name }
        val b = store.create(secondName, "B").single { it.name == secondName }
        val uri = "content://essential/test/${System.nanoTime()}"
        store.toggle(a.id, uri)
        store.setCover(a.id, uri)
        val copied = store.copy(a.id, b.id, uri)
        assertTrue(copied.single { it.id == a.id }.contains(uri))
        assertTrue(copied.single { it.id == b.id }.contains(uri))
        val moved = store.move(a.id, b.id, uri)
        assertTrue(!moved.single { it.id == a.id }.contains(uri))
        assertTrue(moved.single { it.id == a.id }.coverUri == null)
        assertTrue(moved.single { it.id == b.id }.contains(uri))
    }

    @Test fun diagnosticsDialogShowsReportAndCloses() {
        val (source, reference) = PhotoEditFixture.file(context)
        val scenario = ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java))
        try {
            scenario.onActivity { activity -> activity.setContent { EssentialTheme(darkTheme = true) {
                PhotoEditWorkspace(reference, {}, {})
            } } }
            compose.waitUntil(8000) { compose.onAllNodesWithTag("photo-canvas").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithContentDescription("その他").performClick()
            compose.onNodeWithTag("photo-diagnostics-open").performClick()
            compose.waitUntil(8000) { compose.onAllNodesWithTag("photo-diagnostics").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("photo-diagnostics-close").performClick()
            compose.waitUntil(8000) { compose.onAllNodesWithTag("photo-diagnostics").fetchSemanticsNodes().isEmpty() }
        } finally {
            scenario.close()
            source.delete()
        }
    }

    @Test fun slideshowAndAlbumCreationAreRemovedFromLibraryMenu() = runBlocking<Unit> {
        val (source, reference) = PhotoEditFixture.file(context)
        val entry = EditorProjectStore(context).savePhoto(reference, PhotoDocument())
        val scenario = ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java))
        try {
            scenario.onActivity { activity -> activity.setContent { EssentialTheme(darkTheme = true) {
                PhotoEditWorkspace(reference, {}, {})
            } } }
            compose.waitUntil(8000) { compose.onAllNodesWithTag("photo-canvas").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithContentDescription("その他").performClick()
            compose.onAllNodesWithTag("photo-album-open").assertCountEquals(0)
            compose.onNodeWithTag("photo-library-search-open").performClick()
            compose.waitUntil(8000) { compose.onAllNodesWithTag("photo-library-search-count").fetchSemanticsNodes().isNotEmpty() }
            compose.onAllNodesWithTag("photo-library-slideshow").assertCountEquals(0)
        } finally {
            scenario.close()
            File(context.filesDir, "fast-edit-projects/${entry.id}").deleteRecursively()
            source.delete()
        }
    }

    @Test fun searchResultOpensSavedProjectAfterConfirmingChanges() {
        val (source, reference) = PhotoEditFixture.file(context)
        val store = EditorProjectStore(context)
        val metadataTitle = "検索テスト-${System.nanoTime()}"
        val saved = PhotoDocument(rating = 4, metadata = PhotoMetadata(title = metadataTitle))
        val entry = runBlocking { store.savePhoto(reference, saved) }
        val scenario = ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java))
        var opened: LoadedEditorProject? = null
        try {
            scenario.onActivity { activity -> activity.setContent { EssentialTheme(darkTheme = true) {
                PhotoEditWorkspace(reference, {}, {}, onOpenProject = { id -> opened = store.load(id) })
            } } }
            compose.waitUntil(8000) { compose.onAllNodesWithTag("photo-canvas").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithContentDescription("自動補正").performClick()
            compose.onNodeWithContentDescription("その他").performClick()
            compose.onNodeWithTag("photo-library-search-open").performClick()
            compose.onNodeWithTag("photo-library-search-query").performTextInput("title:${metadataTitle.dropLast(1)}")
            compose.waitUntil(8000) { compose.onAllNodesWithText(metadataTitle).fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText(metadataTitle).performScrollTo().performClick()
            val resultTag = "photo-library-result-${entry.id}"
            compose.waitUntil(8000) { compose.onAllNodesWithTag(resultTag).fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag(resultTag).performScrollTo().performClick()
            compose.onNodeWithText("プロジェクトを切り替えますか？").assertExists()
            compose.onAllNodesWithText("キャンセル").onLast().performClick()
            compose.runOnIdle { assertEquals(null, opened) }
            compose.onNodeWithTag(resultTag).performClick()
            compose.onNodeWithText("切り替える").performClick()
            compose.waitUntil(8000) { compose.runOnIdle { opened != null } }
            compose.runOnIdle { assertEquals(saved, opened?.photo) }
        } finally {
            scenario.close()
            File(context.filesDir, "fast-edit-projects/${entry.id}").deleteRecursively()
            source.delete()
        }
    }

    @Test fun searchSheetOpensAndCountsResultsWithoutAlbumCreation() {
        val (_, reference) = PhotoEditFixture.file(context)
        val scenario = ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java))
        try {
            scenario.onActivity { activity -> activity.setContent { EssentialTheme(darkTheme = true) {
                PhotoEditWorkspace(reference, {}, {})
            } } }
            compose.waitUntil(8000) { compose.onAllNodesWithTag("photo-canvas").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithContentDescription("その他").performClick()
            compose.onAllNodesWithTag("photo-album-open").assertCountEquals(0)
            compose.onNodeWithTag("photo-library-search-open").performClick()
            compose.onNodeWithTag("photo-library-search-query").performTextInput("no-such-project")
            compose.waitUntil(8000) { compose.onAllNodesWithText("0件").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("photo-library-search-count").assertExists()
            compose.onNodeWithTag("photo-library-kind-film").performClick()
            compose.onNodeWithTag("photo-library-sort-name").performClick()
            compose.onNodeWithTag("photo-library-search-count").assertExists()
        } finally {
            scenario.close()
            reference.uri.path?.let { File(it).delete() }
        }
    }
}
