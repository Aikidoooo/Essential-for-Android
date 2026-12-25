package jp.essential.app.feature.account

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.security.KeyPairGenerator
import java.security.SecureRandom
import java.security.interfaces.ECPrivateKey
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.util.concurrent.atomic.AtomicInteger

/**
 * `shared-contracts 1.0.0` 全要件を `MockWebServer` で検証する受入テスト。
 * - `AUTH_FLOW.md`: PKCE S256・App Links 厳格検証・Cookie/Origin非送信・単一更新Mutex・失効・ログアウト
 * - `ACCOUNT_SPEC.md`: `(origin, sub)`分離・`/v1/me`未知フィールド無視・表示名/画像置換・復旧鍵とログアウト分離
 * - `CRYPTO_SPEC.md`: P-256 バックアップ復元・ECDH生x座標・AES-256-GCM AAD/タグ検証・添付復号・安全番号
 * - `ERROR_CODES.md`: 400/401/403/429(Retry-After)/503 HTML非JSON応答
 */
class AccountSystemTest {

    private lateinit var server: MockWebServer
    private lateinit var config: AccountEndpointConfig
    private var nowMs = 1_800_000_000_000L

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        val origin = server.url("/").toString().trimEnd('/')
        config = AccountEndpointConfig(origin = origin, allowLoopbackForTests = true)
        nowMs = 1_800_000_000_000L
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun meJson(chatRole: String = "member", displayName: String = "例"): String = """
        {
          "sub":"b30d877d-2a44-454e-8296-b86c8d0c8490",
          "login_id":"sample",
          "display_name":"$displayName",
          "avatar":null,
          "roles":{"account":"member","android":"member","chat":"$chatRole","windows":"none"},
          "device_id":8,
          "devices":[
            {"id":8,"label":"Essential Android","last_seen":1800000000000},
            {"id":9,"label":"Web Browser","last_seen":1800000001000}
          ],
          "unknown_extra_field":"ignored"
        }
    """.trimIndent()

    private fun tokenJson(access: String, refresh: String, scope: String = "account chat", expiresIn: Int = 600): String = """
        {
          "token_type":"Bearer",
          "access_token":"$access",
          "expires_in":$expiresIn,
          "refresh_token":"$refresh",
          "refresh_expires_in":2592000,
          "scope":"$scope"
        }
    """.trimIndent()

    @Test
    fun pkceAndCallbackValidationEnforceExactContract() {
        // RFC 7636 Appendix B テストベクトル
        val verifier = "dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"
        assertEquals("E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM", PkceHelper.computeCodeChallengeS256(verifier))

        val pending = PkceHelper.createPendingAuthorization(config, AccountScopes.ACCOUNT_CHAT, nowMs)
        assertEquals(43, pending.codeVerifier.length)
        assertEquals(43, pending.codeChallenge.length)
        assertEquals(43, pending.state.length)
        assertTrue(pending.authorizeUrl.contains("client_id=essential-android"))
        assertTrue(pending.authorizeUrl.contains("code_challenge_method=S256"))
        assertTrue(pending.authorizeUrl.contains("scope=account%20chat"))

        // 正常コールバック
        val ok = AppLinkCallbackValidator.validate(
            "${config.redirectUri}?code=abc123&state=${pending.state}",
            config,
            pending.state,
        )
        assertTrue(ok is CallbackValidationResult.ValidCode)

        // 拒否
        val denied = AppLinkCallbackValidator.validate(
            "${config.redirectUri}?error=access_denied&state=${pending.state}",
            config,
            pending.state,
        )
        assertTrue(denied is CallbackValidationResult.Denied)

        // 不正 state / 別ホスト / 別パス / 重複パラメータ / フラグメントを全拒否
        assertTrue(AppLinkCallbackValidator.validate("${config.redirectUri}?code=x&state=wrong", config, pending.state) is CallbackValidationResult.Rejected)
        assertTrue(AppLinkCallbackValidator.validate("http://evil.invalid/android/callback?code=x&state=${pending.state}", config, pending.state) is CallbackValidationResult.Rejected)
        assertTrue(AppLinkCallbackValidator.validate("${config.normalizedOrigin}/other?code=x&state=${pending.state}", config, pending.state) is CallbackValidationResult.Rejected)
        assertTrue(AppLinkCallbackValidator.validate("${config.redirectUri}?code=1&code=2&state=${pending.state}", config, pending.state) is CallbackValidationResult.Rejected)
        assertTrue(AppLinkCallbackValidator.validate("${config.redirectUri}?code=1&state=${pending.state}#frag", config, pending.state) is CallbackValidationResult.Rejected)
    }

    @Test
    fun oauthFlowTokenNoCookieNoOriginAndSeparateLogoutFromKeyWipe() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(200).setBody(tokenJson("acc-1", "ref-1")))
        server.enqueue(MockResponse().setResponseCode(200).setBody(meJson()))
        server.enqueue(MockResponse().setResponseCode(200).setBody(meJson(displayName = "新しい名前")))
        server.enqueue(MockResponse().setResponseCode(204))
        server.enqueue(MockResponse().setResponseCode(200))

        val storage = InMemorySecureStorage()
        val tokenManager = TokenManager(storage) { nowMs }
        val api = EssentialAccountHttpApi(config, clockMs = { nowMs })
        val session = SessionManager(api, tokenManager, config, clockMs = { nowMs })

        val pending = session.beginAuthorization(AccountScopes.ACCOUNT_CHAT)
        assertTrue(session.authState.value is AccountAuthState.AuthorizingInBrowser)
        assertTrue(session.handleCallbackUrl("${config.redirectUri}?code=code-1&state=${pending.state}"))

        // /v1/token に Cookie / Origin が無いことを確認
        val tokenReq = server.takeRequest()
        assertEquals("/v1/token", tokenReq.path)
        assertNull(tokenReq.getHeader("Cookie"))
        assertNull(tokenReq.getHeader("Origin"))
        val form = tokenReq.body.readUtf8()
        assertTrue(form.contains("grant_type=authorization_code"))
        assertTrue(form.contains("client_id=essential-android"))
        assertTrue(form.contains("code_verifier=${pending.codeVerifier}"))

        val meReq = server.takeRequest()
        assertEquals("/v1/me", meReq.path)
        assertEquals("Bearer acc-1", meReq.getHeader("Authorization"))
        assertNull(meReq.getHeader("Cookie"))
        assertNull(meReq.getHeader("Origin"))

        // プロフィール更新（display_name と avatar の両方送信）
        val updated = session.updateProfile("新しい名前", null)
        assertTrue(updated is AccountCallResult.Success)
        val updateReq = server.takeRequest()
        assertEquals("POST", updateReq.method)
        assertEquals("/v1/me", updateReq.path)
        val updateBody = updateReq.body.readUtf8()
        assertTrue(updateBody.contains("\"display_name\":\"新しい名前\""))
        assertTrue(updateBody.contains("\"avatar\":null"))

        // チャット鍵材料を保存し、ログアウトしても残ることを確認
        val sub = (session.authState.value as AccountAuthState.SignedIn).me.sub
        tokenManager.saveChatPrivateJwk(config.normalizedOrigin, sub, "pub-test", "{\"d\":\"abc\"}")

        session.logoutCurrentDevice()
        assertEquals(AccountAuthState.SignedOut, session.authState.value)
        assertNull(tokenManager.getActiveAccountKey())
        assertNotNull(tokenManager.loadChatKeyMaterial(config.normalizedOrigin, sub))

        // 別操作の鍵破棄でのみ削除される
        tokenManager.clearChatKeyMaterial(config.normalizedOrigin, sub)
        assertNull(tokenManager.loadChatKeyMaterial(config.normalizedOrigin, sub))

        val logoutReq = server.takeRequest()
        assertEquals("/v1/logout", logoutReq.path)
        assertTrue(logoutReq.body.readUtf8().contains("\"device_id\":8"))
        val revokeReq = server.takeRequest()
        assertEquals("/v1/revoke", revokeReq.path)
        assertTrue(revokeReq.body.readUtf8().contains("token=ref-1"))
    }

    @Test
    fun concurrent401RefreshesExactlyOnceAndNetworkLossExpiresSession() = runBlocking {
        val refreshCount = AtomicInteger(0)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                return when {
                    request.path == "/v1/token" -> {
                        val count = refreshCount.incrementAndGet()
                        if (count == 1) {
                            MockResponse().setResponseCode(200).setBody(tokenJson("acc-new", "ref-new"))
                        } else {
                            // 2回目が走ったら障害を模擬
                            MockResponse().setResponseCode(503).setBody("<html>bad gateway</html>")
                        }
                    }
                    request.path == "/v1/me" -> {
                        if (request.getHeader("Authorization") == "Bearer acc-new") {
                            MockResponse().setResponseCode(200).setBody(meJson())
                        } else {
                            MockResponse().setResponseCode(401).setBody("""{"error":"invalid_token"}""")
                        }
                    }
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }

        val storage = InMemorySecureStorage()
        val tokenManager = TokenManager(storage) { nowMs }
        tokenManager.saveAccountTokensAtomic(
            config.normalizedOrigin,
            "b30d877d-2a44-454e-8296-b86c8d0c8490",
            AccountTokenBundle("acc-old", "ref-old", "Bearer", 600, 2592000, "account", nowMs + 600_000L, nowMs + 2_592_000_000L),
        )
        val api = EssentialAccountHttpApi(config, clockMs = { nowMs })
        val session = SessionManager(api, tokenManager, config, clockMs = { nowMs })

        // 3 並列で 401 が起きても更新は 1 回のみ
        val results = (1..3).map {
            async { session.executeWithAuth { token -> api.getMe(token) } }
        }.awaitAll()
        assertEquals(1, refreshCount.get())
        assertTrue(results.all { it is AccountCallResult.Success })

        // 更新時に応答失敗（503 HTML）が返ったら古い refresh_token を再利用せず SessionExpired にする
        nowMs += 600_000L
        val failed = session.executeWithAuth { token -> api.getMe(token) }
        assertTrue(failed is AccountCallResult.Failure)
        assertTrue(session.authState.value is AccountAuthState.SessionExpired)
        assertNull(tokenManager.getActiveAccountKey())
    }

    @Test
    fun scopeAndRoleAndRateLimitDistinguishChatStates() = runBlocking {
        val storage = InMemorySecureStorage()
        val tokenManager = TokenManager(storage) { nowMs }
        val api = EssentialAccountHttpApi(config, clockMs = { nowMs })
        val session = SessionManager(api, tokenManager, config, clockMs = { nowMs })

        // 1) プロフィールのみ (scope=account) では Chat を開かない
        server.enqueue(MockResponse().setResponseCode(200).setBody(tokenJson("acc-1", "ref-1", scope = "account")))
        server.enqueue(MockResponse().setResponseCode(200).setBody(meJson(chatRole = "member")))
        val p1 = session.beginAuthorization(AccountScopes.ACCOUNT)
        assertTrue(session.handleCallbackUrl("${config.redirectUri}?code=c1&state=${p1.state}"))
        assertEquals(ChatAccessState.NoChatScope, session.chatState.value)
        assertNull(session.syncChatDirectory(force = true))

        // 2) account chat でも鍵未作成（403）なら KeyNotCreated
        server.enqueue(MockResponse().setResponseCode(200).setBody(tokenJson("acc-2", "ref-2", scope = "account chat")))
        server.enqueue(MockResponse().setResponseCode(200).setBody(meJson(chatRole = "member")))
        server.enqueue(MockResponse().setResponseCode(403).setBody("""{"error":"access_denied"}"""))
        val p2 = session.beginAuthorization(AccountScopes.ACCOUNT_CHAT)
        assertTrue(session.handleCallbackUrl("${config.redirectUri}?code=c2&state=${p2.state}"))
        session.syncChatDirectory(force = true)
        assertEquals(ChatAccessState.KeyNotCreated, session.chatState.value)

        // 3) 429 rate_limited（Retry-After: 45）で RateLimited に遷移し同期停止
        server.enqueue(
            MockResponse()
                .setResponseCode(429)
                .setHeader("Retry-After", "45")
                .setBody("""{"error":"rate_limited"}"""),
        )
        session.syncChatDirectory(force = true)
        val rl = session.chatState.value
        assertTrue(rl is ChatAccessState.RateLimited)
        assertEquals(45L, (rl as ChatAccessState.RateLimited).retryAfterSec)
        assertNull(session.syncChatDirectory(force = true))
    }

    @Test
    fun cryptoSpecBackupRestoreDmAadTagAttachmentAndSafetyNumber() {
        val kpg = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }
        val alice = kpg.generateKeyPair()
        val bob = kpg.generateKeyPair()

        val alicePub = AccountCrypto.encodeUncompressedP256PublicKey(alice.public as ECPublicKey)
        val bobPub = AccountCrypto.encodeUncompressedP256PublicKey(bob.public as ECPublicKey)
        val aliceJwk = AccountCrypto.exportPrivateJwkJson(alice.private as ECPrivateKey, alice.public as ECPublicKey)

        val recoveryBytes = ByteArray(32).also { SecureRandom().nextBytes(it) }
        val recoveryCode = AccountCrypto.encodeBase64Standard(recoveryBytes)
        val wrongRecoveryCode = AccountCrypto.encodeBase64Standard(ByteArray(32).also { SecureRandom().nextBytes(it) })
        val backup = AccountCrypto.createBackupFromJwk(alicePub, aliceJwk, recoveryCode)

        // 正常復元
        val restored = AccountCrypto.restoreKeyPairFromBackup(alicePub, backup, recoveryCode)
        assertEquals(alicePub, restored.pubBase64)

        // 誤った復旧コードは拒否
        assertTrue(runCatching { AccountCrypto.restoreKeyPairFromBackup(alicePub, backup, wrongRecoveryCode) }.isFailure)
        // 異なる pub (AAD 不一致) は拒否
        assertTrue(runCatching { AccountCrypto.restoreKeyPairFromBackup(bobPub, backup, recoveryCode) }.isFailure)

        // ECDH 共有鍵（x 座標 32B 直使用）で双方向日本語 DM 暗号化・復号
        val aliceDmKey = AccountCrypto.deriveDmAesKey(restored.privateKey, bob.public as ECPublicKey)
        val bobDmKey = AccountCrypto.deriveDmAesKey(bob.private as ECPrivateKey, alice.public as ECPublicKey)
        assertTrue(aliceDmKey.contentEquals(bobDmKey))

        val cipherText = AccountCrypto.encryptDmText(aliceDmKey, 1, 2, "こんにちは Essential Chat")
        val decrypted = AccountCrypto.decryptDmMessage(bobDmKey, 1, 2, null, cipherText)
        assertEquals(DecryptedChatPayload.Text("こんにちは Essential Chat"), decrypted)

        // 誤った AAD（送信者・受信者ID入れ替え）は拒否
        assertTrue(runCatching { AccountCrypto.decryptDmMessage(bobDmKey, 2, 1, null, cipherText) }.isFailure)

        // 改ざんタグは拒否
        val raw = AccountCrypto.decodeBase64Standard(cipherText)
        raw[raw.lastIndex] = (raw[raw.lastIndex].toInt() xor 0xFF).toByte()
        val tampered = AccountCrypto.encodeBase64Standard(raw)
        assertTrue(runCatching { AccountCrypto.decryptDmMessage(bobDmKey, 1, 2, null, tampered) }.isFailure)

        // 添付チャンク復号 & ファイル名サニタイズ
        val fileSecret = ByteArray(32).also { SecureRandom().nextBytes(it) }
        val fileSecretB64 = AccountCrypto.encodeBase64Standard(fileSecret)
        val filePlain = "添付テストデータ".toByteArray()
        val encChunk = AccountCrypto.encryptAesGcm(fileSecret, filePlain, "f123:0".toByteArray())
        assertTrue(AccountCrypto.decryptAttachmentChunk(fileSecretB64, "f123", 0, encChunk).contentEquals(filePlain))
        assertTrue(runCatching { AccountCrypto.decryptAttachmentChunk(fileSecretB64, "f123", 1, encChunk) }.isFailure)
        assertEquals("report.bin", AccountCrypto.sanitizeFileName("../../dir/report.bin"))

        // 安全番号は順序非依存で 8 文字×8 組
        val s1 = AccountCrypto.computeSafetyNumber(alicePub, bobPub)
        val s2 = AccountCrypto.computeSafetyNumber(bobPub, alicePub)
        assertEquals(s1, s2)
        assertEquals(8, s1.split(' ').size)
        assertTrue(s1.split(' ').all { it.length == 8 })

        // AccountTokenBundle の toString は秘密を含まない
        val bundle = AccountTokenBundle("secret-a", "secret-r", "Bearer", 600, 2592000, "account", nowMs, nowMs)
        assertNotEquals(-1, bundle.toString().indexOf("<redacted>"))
        assertFalse(bundle.toString().contains("secret-a"))
        assertFalse(bundle.toString().contains("secret-r"))
    }

    @Test
    fun adminRevokedDeviceInvalidatesAccessAndRefreshAndTransitionsToSessionExpired() = runBlocking {
        val refreshAttempts = AtomicInteger(0)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                return when (request.path) {
                    "/v1/me" -> MockResponse()
                        .setResponseCode(401)
                        .setBody("""{"error":"invalid_token"}""")
                    "/v1/token" -> {
                        refreshAttempts.incrementAndGet()
                        MockResponse()
                            .setResponseCode(400)
                            .setBody("""{"error":"invalid_grant"}""")
                    }
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }

        val storage = InMemorySecureStorage()
        val tokenManager = TokenManager(storage) { nowMs }
        val sub = "b30d877d-2a44-454e-8296-b86c8d0c8490"
        tokenManager.saveAccountTokensAtomic(
            config.normalizedOrigin,
            sub,
            AccountTokenBundle("revoked-acc", "revoked-ref", "Bearer", 600, 2592000, "account chat", nowMs + 600_000L, nowMs + 2_592_000_000L),
        )
        tokenManager.saveChatPrivateJwk(config.normalizedOrigin, sub, "pub-keep", "{\"d\":\"keep\"}")

        val api = EssentialAccountHttpApi(config, clockMs = { nowMs })
        val session = SessionManager(api, tokenManager, config, clockMs = { nowMs })

        val result = session.executeWithAuth { token -> api.getMe(token) }
        assertTrue(result is AccountCallResult.Failure)
        assertEquals(1, refreshAttempts.get())
        assertEquals(AccountAuthState.SessionExpired(sub), session.authState.value)
        assertEquals(ChatAccessState.SignedOut, session.chatState.value)
        // 認証情報は削除されるが、復旧済みチャット鍵は別操作のため保持される
        assertNull(tokenManager.getActiveAccountKey())
        assertNotNull(tokenManager.loadChatKeyMaterial(config.normalizedOrigin, sub))
    }

    @Test
    fun contracts120to140HistoryReplySearchLoginAlertsAndBlockFlow() = runBlocking {
        val kpg = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }
        val alice = kpg.generateKeyPair()
        val bob = kpg.generateKeyPair()
        val alicePub = AccountCrypto.encodeUncompressedP256PublicKey(alice.public as ECPublicKey)
        val bobPub = AccountCrypto.encodeUncompressedP256PublicKey(bob.public as ECPublicKey)
        val aliceJwk = AccountCrypto.exportPrivateJwkJson(alice.private as ECPrivateKey, alice.public as ECPublicKey)
        val dmKey = AccountCrypto.deriveDmAesKey(alice.private as ECPrivateKey, bob.public as ECPublicKey)

        // 1.3.0: 返信引用（連続空白圧縮 & 先頭80コードポイント制限）
        val longText = "あ   い\n\nう " + "x".repeat(100)
        val excerpt = AccountCrypto.formatReplyExcerpt(longText)
        assertEquals(80, excerpt.codePointCount(0, excerpt.length))
        assertTrue(excerpt.startsWith("あ い う x"))

        val replyRef = ChatReplyReference(45L, excerpt)
        val encryptedWithReply = AccountCrypto.encryptDmText(dmKey, 1, 2, "了解です", replyRef)
        val decReply = AccountCrypto.decryptDmMessage(dmKey, 1, 2, null, encryptedWithReply) as DecryptedChatPayload.Text
        assertEquals("了解です", decReply.text)
        assertEquals(45L, decReply.reply?.id)
        assertEquals(excerpt, decReply.reply?.text)

        // 1.3.0: 画像プレビュー寸法チェック & NFKC 検索正規化
        assertTrue(AccountCrypto.isPreviewImageAllowed("image/jpeg", 8000, 6000, 10_000_000L))
        assertFalse(AccountCrypto.isPreviewImageAllowed("image/png", 6000, 5000, 10_000_000L))
        assertEquals("abc", AccountCrypto.normalizeForSearch("ＡＢＣ"))

        // 1.4.0: loginAlerts パース・POST /v1/login-alerts・1.2.0 history page・1.4.0 block/unblock
        val meWithAlerts = """
            {
              "sub":"b30d877d-2a44-454e-8296-b86c8d0c8490",
              "login_id":"sample",
              "display_name":"例",
              "avatar":null,
              "roles":{"account":"member","android":"member","chat":"member","windows":"none"},
              "device_id":8,
              "devices":[{"id":8,"label":"Essential Android","last_seen":1800000000000},{"id":42,"label":"New Device","last_seen":1800000001000}],
              "loginAlerts":[{"source":42,"label":"New Device","born":1800000001000}]
            }
        """.trimIndent()
        val syncPageJson = """
            {
              "me":{"id":1,"pub":"$alicePub","backup":"dummy"},
              "users":[{"id":2,"uid":"bob","name":"Bob","pub":"$bobPub"}],
              "blocked":[{"id":3,"name":"サンプル","uid":"sample3"}],
              "page":{"older":true,"newer":false,"firstUnread":10},
              "messages":[{"id":10,"s":1,"d":2,"body":"$encryptedWithReply","file":null,"seen":null,"t":1800000002000}]
            }
        """.trimIndent()

        server.enqueue(MockResponse().setResponseCode(200).setBody(meWithAlerts))
        server.enqueue(MockResponse().setResponseCode(200).setBody("{}"))
        server.enqueue(MockResponse().setResponseCode(200).setBody(syncPageJson))
        server.enqueue(MockResponse().setResponseCode(200).setBody("{}"))
        server.enqueue(MockResponse().setResponseCode(200).setBody(syncPageJson))
        server.enqueue(MockResponse().setResponseCode(200).setBody("{}"))
        server.enqueue(MockResponse().setResponseCode(200).setBody(syncPageJson))

        val storage = InMemorySecureStorage()
        val tokenManager = TokenManager(storage) { nowMs }
        val sub = "b30d877d-2a44-454e-8296-b86c8d0c8490"
        tokenManager.saveAccountTokensAtomic(
            config.normalizedOrigin,
            sub,
            AccountTokenBundle("acc-ok", "ref-ok", "Bearer", 600, 2592000, "account chat", nowMs + 600_000L, nowMs + 2_592_000_000L),
        )
        tokenManager.saveChatPrivateJwk(config.normalizedOrigin, sub, alicePub, aliceJwk)

        val api = EssentialAccountHttpApi(config, clockMs = { nowMs })
        val session = SessionManager(api, tokenManager, config, clockMs = { nowMs })

        val meRes = session.refreshMeIfSignedIn() as AccountCallResult.Success
        assertEquals(1, meRes.value.loginAlerts.size)
        assertEquals(42, meRes.value.loginAlerts.first().source)

        assertTrue(session.acknowledgeLoginAlert(42) is AccountCallResult.Success)
        assertTrue((session.authState.value as AccountAuthState.SignedIn).me.loginAlerts.isEmpty())

        val peer = ChatPeerInfo(2, "bob", "Bob", bobPub)
        val pageRes = session.syncAndDecryptPeerPage(peer, history = true, beforeId = 50L) as AccountCallResult.Success
        assertEquals(true, pageRes.value.page?.older)
        assertEquals(10L, pageRes.value.page?.firstUnread)
        assertEquals(1, pageRes.value.blocked.size)
        assertEquals(3, pageRes.value.blocked.first().id)

        assertTrue(session.blockPeer(3) is AccountCallResult.Success)
        assertTrue(session.unblockPeer(3) is AccountCallResult.Success)

        // リクエスト検証（Cookie / Origin なし・エンドポイント完全一致）
        assertEquals("/v1/me", server.takeRequest().path)
        val ackReq = server.takeRequest()
        assertEquals("/v1/login-alerts", ackReq.path)
        assertTrue(ackReq.body.readUtf8().contains("\"source\":42"))
        val syncReq = server.takeRequest()
        val syncBody = syncReq.body.readUtf8()
        assertEquals("/v1/chat", syncReq.path)
        assertTrue(syncBody.contains("\"history\":true"))
        assertTrue(syncBody.contains("\"before\":50"))
        val blockReq = server.takeRequest()
        assertEquals("/v1/chat", blockReq.path)
        assertTrue(blockReq.body.readUtf8().contains("\"op\":\"block\""))
        assertEquals("/v1/chat", server.takeRequest().path)
        val unblockReq = server.takeRequest()
        assertEquals("/v1/chat", unblockReq.path)
        assertTrue(unblockReq.body.readUtf8().contains("\"op\":\"unblock\""))
        assertEquals("/v1/chat", server.takeRequest().path)
    }

    @Test
    fun accountOriginValidationRejectsInvalidOrigins() {
        // 正常ケース（デフォルトHTTPS・明示443）
        assertEquals("https://account.example.invalid", AccountEndpointConfig("https://account.example.invalid").normalizedOrigin)
        assertEquals(443, AccountEndpointConfig("https://account.example.invalid:443").expectedPort)

        // 異常ケース（HTTP、認証情報、パス、クエリ、フラグメント、独自ポート、空白）
        val invalidOrigins = listOf(
            "http://account.example.invalid",
            "https://user:pass@account.example.invalid",
            "https://account.example.invalid/sub",
            "https://account.example.invalid?x=1",
            "https://account.example.invalid#frag",
            "https://account.example.invalid:8443",
            "https://account.example.invalid/ bad",
        )
        for (invalid in invalidOrigins) {
            assertTrue(
                "Expected rejection for $invalid",
                runCatching { AccountEndpointConfig(invalid) }.isFailure,
            )
        }
    }

    @Test
    fun webCryptoFixedVectorRoundTripsWithRealAccountCrypto() {
        // Node.js Web Crypto（public/app.js 同一方式）で生成した使い捨てテストベクター（秘密情報ではない）
        val stream = javaClass.classLoader!!.getResourceAsStream("account/webcrypto_interop_vector.json")
            ?: error("webcrypto_interop_vector.json が見つかりません。")
        val json = stream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        val v = EssentialAccountJson.parseObjectOrNull(json)
            ?: error("テストベクターの JSON 解析に失敗しました。")

        val alicePub = v["alicePub"] as String
        val aliceRec = v["aliceRec"] as String
        val aliceBackup = v["aliceBackup"] as String
        val bobPub = v["bobPub"] as String
        val bobRec = v["bobRec"] as String
        val bobBackup = v["bobBackup"] as String

        val bob = AccountCrypto.restoreKeyPairFromBackup(bobPub, bobBackup, bobRec)
        assertTrue(runCatching { AccountCrypto.restoreKeyPairFromBackup(alicePub, aliceBackup, bobRec) }.isFailure)
        assertTrue(runCatching { AccountCrypto.restoreKeyPairFromBackup(bobPub, aliceBackup, aliceRec) }.isFailure)
        val tampered = AccountCrypto.decodeBase64Standard(aliceBackup).also { it[it.lastIndex] = (it[it.lastIndex].toInt() xor 0xFF).toByte() }
        assertTrue(runCatching { AccountCrypto.restoreKeyPairFromBackup(alicePub, AccountCrypto.encodeBase64Standard(tampered), aliceRec) }.isFailure)

        assertEquals(v["safetyNumber"] as String, AccountCrypto.computeSafetyNumber(alicePub, bobPub))
        assertEquals(v["safetyNumber"] as String, AccountCrypto.computeSafetyNumber(bobPub, alicePub))

        val bobDmKey = AccountCrypto.deriveDmAesKey(bob.privateKey, AccountCrypto.decodeUncompressedP256PublicKey(alicePub))
        val dm = AccountCrypto.decryptDmMessage(bobDmKey, 1, 2, null, v["dmBody"] as String) as DecryptedChatPayload.Text
        assertEquals(v["dmText"] as String, dm.text)
        assertTrue(runCatching { AccountCrypto.decryptDmMessage(bobDmKey, 2, 1, null, v["dmBody"] as String) }.isFailure)

        val dmReply = AccountCrypto.decryptDmMessage(bobDmKey, 1, 2, null, v["dmReplyBody"] as String) as DecryptedChatPayload.Text
        assertEquals(v["dmReplyText"] as String, dmReply.text)
        assertEquals(45L, dmReply.reply?.id)
        assertEquals(v["replyExcerpt"] as String, dmReply.reply?.text)

        val fileId = v["fileId"] as String
        val meta = AccountCrypto.decryptDmMessage(bobDmKey, 1, 2, fileId, v["fileMetaBody"] as String) as DecryptedChatPayload.AttachmentMeta
        assertEquals("画像.png", meta.sanitizedName)
        assertEquals(46L, meta.reply?.id)
        val dec0 = AccountCrypto.decryptAttachmentChunk(meta.secretBase64, fileId, 0, AccountCrypto.decodeBase64Standard(v["chunk0"] as String))
        val dec1 = AccountCrypto.decryptAttachmentChunk(meta.secretBase64, fileId, 1, AccountCrypto.decodeBase64Standard(v["chunk1"] as String))
        assertTrue(dec0.contentEquals(AccountCrypto.decodeBase64Standard(v["filePlain0B64"] as String)))
        assertTrue(dec1.contentEquals(AccountCrypto.decodeBase64Standard(v["filePlain1B64"] as String)))
        assertTrue(runCatching { AccountCrypto.decryptAttachmentChunk(meta.secretBase64, fileId, 1, AccountCrypto.decodeBase64Standard(v["chunk0"] as String)) }.isFailure)
    }

    @Test
    fun restoreSessionPersistsAcrossAppRestartAndRestoresChatState() = runBlocking {
        val storage = InMemorySecureStorage()
        val tokenManager1 = TokenManager(storage) { nowMs }
        val api1 = EssentialAccountHttpApi(config, clockMs = { nowMs })
        val session1 = SessionManager(api1, tokenManager1, config, clockMs = { nowMs })

        // 初回サインイン
        server.enqueue(MockResponse().setResponseCode(200).setBody(tokenJson("acc-init", "ref-init")))
        server.enqueue(MockResponse().setResponseCode(200).setBody(meJson(chatRole = "member", displayName = "保存テスト")))
        val pending = session1.beginAuthorization(AccountScopes.ACCOUNT_CHAT)
        assertTrue(session1.handleCallbackUrl("${config.redirectUri}?code=code-r1&state=${pending.state}"))
        val sub = (session1.authState.value as AccountAuthState.SignedIn).me.sub

        // チャット鍵を端末へ保存（Web 作成済みの鍵を想定）
        val kp = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1"), SecureRandom()) }.generateKeyPair()
        val pubB64 = AccountCrypto.encodeUncompressedP256PublicKey(kp.public as ECPublicKey)
        val jwkJson = AccountCrypto.exportPrivateJwkJson(kp.private as ECPrivateKey, kp.public as ECPublicKey)
        tokenManager1.saveChatPrivateJwk(config.normalizedOrigin, sub, pubB64, jwkJson)

        // アプリ更新／再起動を模擬（同一 SecureStorage 上に新インスタンスを作成）
        server.takeRequest()
        server.takeRequest()
        val meCallCount = AtomicInteger(0)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                "/v1/me" -> {
                    meCallCount.incrementAndGet()
                    MockResponse().setResponseCode(200).setBody(meJson(chatRole = "member", displayName = "保存テスト"))
                }
                "/v1/chat" -> MockResponse().setResponseCode(200).setBody(
                    """{"me":{"id":2,"pub":"$pubB64","backup":"AAAA"},"users":[],"messages":[]}""",
                )
                else -> MockResponse().setResponseCode(404)
            }
        }
        val tokenManager2 = TokenManager(storage) { nowMs }
        val api2 = EssentialAccountHttpApi(config, clockMs = { nowMs })
        val session2 = SessionManager(api2, tokenManager2, config, clockMs = { nowMs })

        // 複数箇所からの同時復元でも /v1/me は 1 回だけ呼ばれ、SignedIn と Ready が即復元される。
        (1..3).map { async { session2.restoreSession() } }.awaitAll()
        assertEquals(1, meCallCount.get())
        assertTrue(session2.authState.value is AccountAuthState.SignedIn)
        assertEquals("保存テスト", (session2.authState.value as AccountAuthState.SignedIn).me.displayName)
        assertTrue(session2.chatState.value is ChatAccessState.Ready)
    }

    @Test
    fun checkChatUnreadBackgroundUsesSingleChatRequestAndRespectsCooldown() = runBlocking {
        val storage = InMemorySecureStorage()
        val tokenManager = TokenManager(storage) { nowMs }
        tokenManager.saveAccountTokensAtomic(
            config.normalizedOrigin,
            "b30d877d-2a44-454e-8296-b86c8d0c8490",
            AccountTokenBundle("acc-bg", "ref-bg", "Bearer", 600, 2592000, "account chat", nowMs + 600_000L, nowMs + 2_592_000_000L),
        )
        val meHits = AtomicInteger(0)
        val chatHits = AtomicInteger(0)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                "/v1/me" -> {
                    meHits.incrementAndGet()
                    MockResponse().setResponseCode(200).setBody(meJson())
                }
                "/v1/chat" -> {
                    chatHits.incrementAndGet()
                    MockResponse().setResponseCode(200).setBody(
                        """{"me":{"id":2,"pub":"pub","backup":"AAAA"},"users":[{"id":1,"uid":"admin","name":"ひで","pub":"p","cap":20,"paused":0,"unread":{"n":1,"last":50}}],"messages":[]}""",
                    )
                }
                else -> MockResponse().setResponseCode(404)
            }
        }
        val api = EssentialAccountHttpApi(config, clockMs = { nowMs })
        val session = SessionManager(api, tokenManager, config, clockMs = { nowMs })

        val first = session.checkChatUnreadBackground()
        assertNotNull(first)
        assertEquals(1, first!!.size)
        assertEquals(0, meHits.get())
        assertEquals(1, chatHits.get())

        // 60 秒以内の再実行は通信しない（無線起床抑制）
        assertNull(session.checkChatUnreadBackground())
        assertEquals(1, chatHits.get())
    }
}
