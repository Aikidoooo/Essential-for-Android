package jp.essential.app.feature.minigame

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import androidx.activity.compose.setContent
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import jp.essential.app.MainActivity
import jp.essential.app.ui.theme.EssentialTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.util.concurrent.atomic.AtomicReference

/**
 * 新デザイン・3Dモーション版 DOSUKOI の互換性、スマホ画面収まり、操作フロー実機検証テスト。
 */
class DosukoiUiAndCompatibilityTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    @Test
    fun dosukoiCompatibilityMobileLayoutAndAllPhasesWorkOnDevice() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java)).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    EssentialTheme(darkTheme = true) { MiniGameScreen({}, {}) }
                }
            }

            compose.waitUntil(15_000) {
                compose.onAllNodesWithText("どすこい", substring = false).fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("どすこい", substring = false).performClick()

            fun findWebView(view: View): WebView? {
                if (view is WebView) return view
                if (view is ViewGroup) {
                    for (i in 0 until view.childCount) {
                        findWebView(view.getChildAt(i))?.let { return it }
                    }
                }
                return null
            }

            fun evalJs(js: String): String {
                val ref = AtomicReference("")
                var dispatched = false
                compose.waitUntil(15_000) {
                    if (!dispatched) {
                        scenario.onActivity { activity ->
                            val wv = findWebView(activity.window.decorView)
                            if (wv != null) {
                                dispatched = true
                                wv.evaluateJavascript(js) { res -> ref.set(res ?: "null") }
                            }
                        }
                    }
                    dispatched && ref.get().isNotEmpty()
                }
                return ref.get()
            }

            // 1) 必須オブジェクト・互換API・横はみ出しゼロを確認
            compose.waitUntil(20_000) {
                val ready = evalJs("(function(){return Boolean(window.irohClient && window.profileManager && window.gameState && window.dosukoi3DStage && document.getElementById('dosukoiPlayBtn'));})()")
                ready == "true"
            }
            val introCheck = evalJs("(function(){return (document.documentElement.scrollWidth<=window.innerWidth)+'|'+Boolean(document.getElementById('dosukoi3DCanvas'));})()")
            assertTrue("イントロ画面チェック失敗: $introCheck", introCheck.contains("true|true"))
            screenshot(context, "dosukoi-v2-intro.png")

            // 2) 「遊ぶ」押下でルーム選択画面へ遷移し、名前ピル・Create/Join の表示と収まりを確認
            evalJs("(function(){document.getElementById('dosukoiPlayBtn').click();return true;})()")
            compose.waitUntil(5_000) {
                evalJs("(function(){return document.getElementById('dosukoiRoomScreen').classList.contains('is-visible');})()") == "true"
            }
            Thread.sleep(600)
            val roomOverflow = evalJs("(function(){var r=document.getElementById('joinRoomBtn').getBoundingClientRect();return (document.documentElement.scrollWidth<=window.innerWidth)+'|'+(r.width>0&&r.height>=40);})()")
            assertTrue("ルーム画面のスマホ収まり確認失敗: $roomOverflow", roomOverflow.contains("true|true"))
            screenshot(context, "dosukoi-v2-room.png")

            // 3) 待機画面シミュレーション（他アプリ互換の room_created イベント経由）
            evalJs(
                """(function(){
                    var me = window.irohClient.peerId;
                    window.irohClient.isHost = true;
                    window.irohClient.roomId = 'AB12CD';
                    window.irohClient.emit('room_created', {
                        roomId: 'AB12CD',
                        room: {
                            host: me,
                            players: [
                                { peerId: me, name: 'テスト力士', icon: '👤', isHost: true },
                                { peerId: 'peer_rival', name: 'ライバル', icon: '🔥', isHost: false }
                            ]
                        }
                    });
                    return document.getElementById('roomCodeDisplay').textContent;
                })()"""
            )
            Thread.sleep(500)
            val waitingOk = evalJs("(function(){var b=document.getElementById('startGameBtn');return document.body.dataset.dosukoiScreen+'|'+(!b.classList.contains('hidden'))+'|'+(!b.disabled);})()")
            assertTrue("待機場遷移失敗: $waitingOk", waitingOk.contains("dosukoiWaitingScreen|true|true"))
            screenshot(context, "dosukoi-v2-waiting.png")

            // 4) Phase 1 (どすこい) → 五十音タップ入力＋表示確認
            evalJs(
                """(function(){
                    var me = window.irohClient.peerId;
                    window.irohClient.emit('game_started', {
                        players: [
                            { peerId: me, name: 'テスト力士', icon: '👤', isHost: true },
                            { peerId: 'peer_rival', name: 'ライバル', icon: '🔥', isHost: false }
                        ]
                    });
                    window.irohClient.emit('dosukoi_sync_starter', { index: 0 });
                    return window.gameState.phase;
                })()"""
            )
            Thread.sleep(500)
            evalJs("(function(){var keys=document.querySelectorAll('.kana-key:not(:disabled)');if(keys.length)keys[0].click();return document.getElementById('dosukoiInput').value;})()")
            val p1 = evalJs("(function(){return document.getElementById('gameStatus').textContent+'|'+document.getElementById('dosukoiInput').value+'|'+getComputedStyle(document.getElementById('gameStatus')).width;})()")
            assertTrue("Phase1状態失敗: $p1", p1.contains("あなたの番です"))
            screenshot(context, "dosukoi-v2-phase1.png")

            // 5) Phase 2 (数字選択)
            evalJs("(function(){window.irohClient.emit('dosukoi_turn_start', { starterId: window.irohClient.peerId, char: 'あ' });return window.gameState.phase;})()")
            Thread.sleep(450)
            val p2 = evalJs("(function(){var btns=document.querySelectorAll('.number-btn');if(btns.length>2)btns[2].click();return document.querySelectorAll('.number-btn').length+'|'+document.getElementById('phaseNumber').classList.contains('active');})()")
            assertTrue("Phase2失敗: $p2", p2.contains("|true"))
            screenshot(context, "dosukoi-v2-phase2.png")

            // 6) Phase 3 (単語入力＋他者の審査中カード＋投票UI表示)
            evalJs(
                """(function(){
                    window.irohClient.emit('dosukoi_keyword_fixed', { total: 4 });
                    window.irohClient.emit('dosukoi_word_submitted', { peerId: 'peer_rival', word: 'あさがお', timestamp: Date.now() });
                    var inp = document.getElementById('wordInput');
                    inp.value = 'あいう';
                    inp.dispatchEvent(new Event('input', { bubbles: true }));
                    return document.getElementById('reqChar').textContent + '|' + document.getElementById('reqCount').textContent + '|' + document.getElementById('wordLengthMeter').textContent;
                })()"""
            )
            Thread.sleep(500)
            val p3 = evalJs("(function(){var voteBtns=document.querySelectorAll('.vote-btn');return document.getElementById('reqChar').textContent+'|'+document.getElementById('reqCount').textContent+'|'+voteBtns.length+'|'+document.getElementById('wordLengthMeter').textContent;})()")
            assertTrue("Phase3失敗: $p3", p3.contains("あ|4|2|3 / 4 文字"))
            screenshot(context, "dosukoi-v2-phase3.png")
        }
    }

    private fun screenshot(context: Context, name: String) {
        compose.waitForIdle()
        Thread.sleep(350)
        InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot().let { bitmap ->
            File(context.getExternalFilesDir(null), name).outputStream().use {
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
            }
            bitmap.recycle()
        }
    }
}
