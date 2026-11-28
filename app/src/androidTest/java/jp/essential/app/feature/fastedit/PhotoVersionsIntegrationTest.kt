package jp.essential.app.feature.fastedit

import android.content.Context
import android.graphics.Bitmap
import androidx.activity.compose.setContent
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import jp.essential.app.MainActivity
import jp.essential.app.ui.theme.EssentialTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class PhotoVersionsIntegrationTest {
    @get:Rule val compose=createEmptyComposeRule()
    private val context=ApplicationProvider.getApplicationContext<Context>()

    @Test fun originalAndCurrentVersionsComparePixelsWithoutChangingDocumentOrHistory() {
        val (source,file)=PhotoEditFixture.file(context)
        val expectedSource=PhotoEditFixture.bitmap()
        val initial=PhotoDocument(all=PhotoAdjustments(exposure=.25f))
        var latest=initial
        var scenario:ActivityScenario<MainActivity>?=null
        var originalFrame:Bitmap?=null
        var currentFrame:Bitmap?=null
        try {
            scenario=ActivityScenario.launch(MainActivity::class.java)
            scenario.onActivity { activity -> activity.setContent {
                EssentialTheme(darkTheme=true) {
                    PhotoEditWorkspace(file,{},{},initialDocument=initial,onDocumentChanged={latest=it})
                }
            } }
            compose.waitUntil(20_000) { compose.onAllNodesWithTag("photo-rendered-image").fetchSemanticsNodes().isNotEmpty() }
            fun openVersions() {
                compose.onNodeWithContentDescription("その他",substring=false).performClick()
                compose.onNodeWithTag("photo-versions-open").performClick()
            }
            openVersions()
            compose.onNodeWithTag("photo-version-original").assertExists()
            compose.onNodeWithTag("photo-version-current").assertExists()
            compose.onNodeWithTag("photo-version-original").performClick()
            compose.onNodeWithTag("photo-version-original-indicator").assertExists()
            compose.runOnIdle {
                assertEquals(initial,latest)
                assertTrue(latest.versions.isEmpty())
            }
            compose.onNodeWithContentDescription("元に戻す",substring=false).assertIsNotEnabled()
            originalFrame=compose.onNodeWithTag("photo-canvas").captureToImage().asAndroidBitmap()
            val sourcePixel=expectedSource.getPixel(320,210)
            assertEquals(sourcePixel,originalFrame!!.getPixel(originalFrame!!.width/2,originalFrame!!.height/2))

            openVersions()
            compose.onNodeWithTag("photo-version-current").performClick()
            compose.onNodeWithTag("photo-version-original-indicator").assertDoesNotExist()
            compose.runOnIdle {
                assertEquals(initial,latest)
                assertTrue(latest.versions.isEmpty())
            }
            currentFrame=compose.onNodeWithTag("photo-canvas").captureToImage().asAndroidBitmap()
            assertNotEquals(sourcePixel,currentFrame!!.getPixel(currentFrame!!.width/2,currentFrame!!.height/2))
            compose.onNodeWithContentDescription("元に戻す",substring=false).assertIsNotEnabled()
        } finally {
            scenario?.close()
            originalFrame?.recycle()
            currentFrame?.recycle()
            expectedSource.recycle()
            source.delete()
        }
    }

    @Test fun deleteAllNamedVersionsKeepsAutoAndUndoRestoresNamedVersions()=runBlocking<Unit> {
        val (source,file)=PhotoEditFixture.file(context)
        val base=PhotoDocument(all=PhotoAdjustments(exposure=.25f))
        val named=base.createNamedVersion("暖色",1L).createNamedVersion("夜景",2L)
        val initial=named.copy(versions=named.versions+named.createAutomaticVersion(3L))
        var latest=initial
        var scenario:ActivityScenario<MainActivity>?=null
        var projectFolder:java.io.File?=null
        try {
            scenario=ActivityScenario.launch(MainActivity::class.java)
            scenario.onActivity { activity -> activity.setContent {
                EssentialTheme(darkTheme=true) {
                    PhotoEditWorkspace(file,{},{},initialDocument=initial,onDocumentChanged={latest=it})
                }
            } }
            compose.waitUntil(20_000) { compose.onAllNodesWithTag("photo-rendered-image").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithContentDescription("その他",substring=false).performClick()
            compose.onNodeWithTag("photo-versions-open").performClick()
            compose.onNodeWithTag("photo-version-delete-all-named").performClick()
            compose.onNodeWithTag("photo-version-delete-all-named-confirm").performClick()
            compose.waitUntil(5_000) { latest.versions.size==1 && latest.versions.single().kind==PhotoEditVersionKind.Auto }
            assertEquals("自動版だけ残る",PhotoEditVersionKind.Auto,latest.versions.single().kind)

            val store=EditorProjectStore(context)
            val entry=store.savePhoto(file,latest)
            projectFolder=java.io.File(context.filesDir,"fast-edit-projects/${entry.id}")
            assertEquals(latest.versions,store.load(entry.id).photo!!.versions)

            compose.onNodeWithContentDescription("元に戻す",substring=false).performClick()
            compose.waitUntil(5_000) { latest.versions.size==initial.versions.size }
            assertEquals(initial.versions,latest.versions)
            compose.onNodeWithContentDescription("やり直す",substring=false).performClick()
            compose.waitUntil(5_000) { latest.versions.size==1 && latest.versions.single().kind==PhotoEditVersionKind.Auto }
        } finally {
            scenario?.close()
            projectFolder?.deleteRecursively()
            source.delete()
        }
    }

    @Test fun namedVersionCanBeCreatedRenamedRestoredUndoneAndDeleted() {
        val (source,file)=PhotoEditFixture.file(context)
        var latest=PhotoDocument(all=PhotoAdjustments(exposure=.25f))
        var scenario:ActivityScenario<MainActivity>?=null
        try {
            scenario=ActivityScenario.launch(MainActivity::class.java)
            scenario.onActivity { activity ->
                activity.setContent {
                    EssentialTheme(darkTheme=true) {
                        PhotoEditWorkspace(file,{},{},initialDocument=latest,onDocumentChanged={latest=it})
                    }
                }
            }
            compose.waitUntil(20_000) { compose.onAllNodesWithTag("photo-rendered-image").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithContentDescription("その他",substring=false).performClick()
            compose.onNodeWithTag("photo-versions-open").performClick()
            compose.onNodeWithTag("photo-version-create").performClick()
            compose.waitUntil(5_000) { latest.versions.size==1 }
            val versionId=latest.versions.single().id

            compose.onNodeWithContentDescription("自動",substring=false).performClick()
            compose.waitUntil(5_000) { latest.all.automatic }
            compose.onNodeWithContentDescription("その他",substring=false).performClick()
            compose.onNodeWithTag("photo-versions-open").performClick()
            compose.onNodeWithTag("photo-version-rename-$versionId").performClick()
            compose.onNodeWithTag("photo-version-rename-input").performTextReplacement("自然な色")
            compose.onNodeWithTag("photo-version-rename-save").performClick()
            compose.waitUntil(5_000) { latest.versions.singleOrNull()?.name=="自然な色" }

            compose.onNodeWithTag("photo-version-item-$versionId").performClick()
            compose.waitUntil(5_000) { !latest.all.automatic }
            compose.runOnIdle {
                assertEquals("自然な色",latest.versions.single().name)
                assertEquals(.25f,latest.all.exposure,0f)
            }
            compose.onNodeWithContentDescription("元に戻す",substring=false).performClick()
            compose.waitUntil(5_000) { latest.all.automatic }

            compose.onNodeWithContentDescription("その他",substring=false).performClick()
            compose.onNodeWithTag("photo-versions-open").performClick()
            compose.onNodeWithTag("photo-version-delete-$versionId").performClick()
            compose.onNodeWithTag("photo-version-delete-confirm").performClick()
            compose.waitUntil(5_000) { latest.versions.isEmpty() }
            compose.onNodeWithText("名前付きバージョンはありません",substring=false).assertExists()
        } finally {
            scenario?.close()
            source.delete()
        }
    }

    @Test fun automaticVersionPersistsAcrossSessionsAndCanBecomeNamed() {
        val (source,file)=PhotoEditFixture.file(context)
        val store=EditorProjectStore(context)
        val projectIdsBefore=runBlocking { store.entries().map { it.id }.toSet() }
        val baseline=PhotoDocument(all=PhotoAdjustments(exposure=.25f))
        var latest=baseline
        var closedSessions=0
        var scenario:ActivityScenario<MainActivity>?=null
        try {
            scenario=ActivityScenario.launch(MainActivity::class.java)
            scenario.onActivity { activity ->
                activity.setContent {
                    EssentialTheme(darkTheme=true) {
                        PhotoEditWorkspace(file,{closedSessions++},{},initialDocument=baseline,onDocumentChanged={latest=it})
                    }
                }
            }
            compose.waitUntil(20_000) { compose.onAllNodesWithTag("photo-rendered-image").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithContentDescription("自動",substring=false).performClick()
            compose.waitUntil(5_000) { latest.all.automatic }
            compose.onNodeWithContentDescription("編集を閉じる",substring=false).performClick()
            compose.waitUntil(10_000) { closedSessions==1 && latest.versions.any { it.kind==PhotoEditVersionKind.Auto } }

            val saved=runBlocking { store.loadAutomaticVersions(file.uri) }
            assertEquals(1,saved.size)
            assertTrue(saved.single().snapshot.all.automatic)
            assertEquals(projectIdsBefore,runBlocking { store.entries().map { it.id }.toSet() })

            scenario.onActivity { activity ->
                activity.setContent {
                    EssentialTheme(darkTheme=true) {
                        PhotoEditWorkspace(file,{closedSessions++},{},initialDocument=baseline,onDocumentChanged={latest=it})
                    }
                }
            }
            compose.onNodeWithContentDescription("その他",substring=false).performClick()
            compose.onNodeWithTag("photo-versions-open").performClick()
            compose.waitUntil(10_000) { compose.onAllNodesWithText("自動 · 1",substring=false).fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("photo-versions-auto-tab").performClick()
            val automaticId=saved.single().id
            compose.onNodeWithTag("photo-auto-version-save-named-$automaticId").performClick()
            compose.onNodeWithTag("photo-version-create").performClick()
            compose.waitUntil(5_000) { latest.versions.any { it.kind==PhotoEditVersionKind.Named && it.snapshot.all.automatic } }

            compose.onNodeWithTag("photo-versions-auto-tab").performClick()
            compose.onNodeWithTag("photo-auto-version-delete-all").performClick()
            compose.onNodeWithTag("photo-auto-version-delete-all-confirm").performClick()
            compose.waitUntil(10_000) { runBlocking { store.loadAutomaticVersions(file.uri).isEmpty() } }
        } finally {
            scenario?.close()
            runBlocking { store.saveAutomaticVersions(file.uri,emptyList()) }
            source.delete()
        }
    }
}
