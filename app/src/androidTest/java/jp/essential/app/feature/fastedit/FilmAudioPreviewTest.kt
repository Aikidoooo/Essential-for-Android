package jp.essential.app.feature.fastedit

import android.content.Context
import android.content.Intent
import androidx.activity.compose.setContent
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import jp.essential.app.MainActivity
import jp.essential.app.ui.theme.EssentialTheme
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class FilmAudioPreviewTest {
    @get:Rule val compose=createEmptyComposeRule()
    private val context=ApplicationProvider.getApplicationContext<Context>()

    @Test fun enhancedPreviewProcessesTheTrimmedAudioAndPreparesThePlayer() {
        val (source,video)=FilmEditFixture.video(context)
        val original=source.readBytes()
        val prepared=mutableStateOf(false)
        val failed=mutableStateOf(false)
        val track=FilmAudioTrack(
            file=video.copy(type=jp.essential.app.feature.files.ReferencedMediaType.Audio),
            startMillis=300,
            endMillis=2700,
            audioEnhancement=FilmAudioEnhancement(enabled=true,clarity=.35f,noiseReduction=.7f),
        )
        val scenario=ActivityScenario.launch<MainActivity>(Intent(context,MainActivity::class.java))
        try {
            scenario.onActivity { activity -> activity.setContent {
                EssentialTheme(darkTheme=true) {
                    FilmAudioPreview(track,position=0,playing=false,projectDuration=2400,
                        onPrepared={prepared.value=true},onFailure={failed.value=true})
                }
            } }
            compose.waitUntil(20000) { prepared.value || failed.value }
            compose.runOnIdle {
                assertFalse("音声プレビューの変換に失敗しました",failed.value)
                assertTrue("加工済み音声のMediaPlayerが準備できませんでした",prepared.value)
                assertArrayEquals(original,source.readBytes())
            }
        } finally { scenario.close();source.delete() }
    }
}
