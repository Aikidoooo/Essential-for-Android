package jp.essential.app.feature.account

/** アカウント管理・Chat 連携操作の窓口リポジトリ。 */
class AccountRepository(
    private val sessionManager: SessionManager,
) {
    suspend fun refreshMe(): AccountCallResult<AccountMe> =
        sessionManager.refreshMeIfSignedIn()

    suspend fun updateProfile(displayName: String, avatarDataUrl: String?): AccountCallResult<AccountMe> =
        sessionManager.updateProfile(displayName, avatarDataUrl)

    suspend fun revokeDevice(deviceId: Int): AccountCallResult<Unit> =
        sessionManager.revokeDevice(deviceId)

    suspend fun acknowledgeLoginAlert(sourceDeviceId: Int): AccountCallResult<Unit> =
        sessionManager.acknowledgeLoginAlert(sourceDeviceId)

    suspend fun enableTwoFactor(seedBase32: String, otp: String): AccountCallResult<AccountMe> =
        sessionManager.enableTwoFactor(seedBase32, otp)

    suspend fun disableTwoFactor(otp: String): AccountCallResult<AccountMe> =
        sessionManager.disableTwoFactor(otp)

    suspend fun setPassword(passwordHexOrNull: String?): AccountCallResult<AccountMe> =
        sessionManager.setPassword(passwordHexOrNull)

    suspend fun approveWebLogin(ticket: String): AccountCallResult<Unit> =
        sessionManager.approveWebLogin(ticket)

    suspend fun syncChatDirectory(force: Boolean = false): AccountCallResult<ChatSyncResponse>? =
        sessionManager.syncChatDirectory(force)

    suspend fun checkChatUnreadBackground(): List<ChatPeerInfo>? =
        sessionManager.checkChatUnreadBackground()

    fun restoreChatKey(pubBase64: String, backupBase64: String, recoveryCodeBase64: String): Result<AccountCrypto.RestoredChatKeyPair> =
        sessionManager.restoreChatKeyWithRecoveryCode(pubBase64, backupBase64, recoveryCodeBase64)

    fun wipeStoredChatKey() =
        sessionManager.wipeStoredChatKey()

    suspend fun blockPeer(targetNumericId: Int): AccountCallResult<Unit> =
        sessionManager.blockPeer(targetNumericId)

    suspend fun unblockPeer(targetNumericId: Int): AccountCallResult<Unit> =
        sessionManager.unblockPeer(targetNumericId)

    suspend fun createFriendLink(): AccountCallResult<Pair<String, Long>> =
        sessionManager.createFriendLink()

    suspend fun addFriendByCode(code: String): AccountCallResult<String> =
        sessionManager.addFriendByCode(code)

    suspend fun sendEncryptedDm(
        myNumericId: Int,
        peer: ChatPeerInfo,
        text: String,
        reply: ChatReplyReference? = null,
    ): AccountCallResult<Unit> =
        sessionManager.sendEncryptedDm(myNumericId, peer, text, reply)

    suspend fun sendEncryptedAttachment(
        myNumericId: Int,
        peer: ChatPeerInfo,
        fileName: String,
        plainBytes: ByteArray,
        reply: ChatReplyReference? = null,
        onProgress: (Float) -> Unit = {},
    ): AccountCallResult<Unit> =
        sessionManager.sendEncryptedAttachment(myNumericId, peer, fileName, plainBytes, reply, onProgress)

    suspend fun syncAndDecryptPeerPage(
        peer: ChatPeerInfo,
        history: Boolean = true,
        beforeId: Long? = null,
        fromId: Long? = null,
    ): AccountCallResult<SessionManager.DecryptedChatPage> =
        sessionManager.syncAndDecryptPeerPage(peer, history, beforeId, fromId)

    suspend fun searchPeerHistoryLocal(
        peer: ChatPeerInfo,
        query: String,
        startBeforeId: Long? = null,
    ): AccountCallResult<SessionManager.LocalSearchResult> =
        sessionManager.searchPeerHistoryLocal(peer, query, startBeforeId)

    suspend fun syncAndDecryptPeerMessages(peer: ChatPeerInfo): AccountCallResult<List<Pair<ChatEncryptedMessage, DecryptedChatPayload?>>> =
        sessionManager.syncAndDecryptPeerMessages(peer)

    suspend fun markChatRead(peerNumericId: Int, upToMessageId: Int): AccountCallResult<Unit> =
        sessionManager.markChatRead(peerNumericId, upToMessageId)

    suspend fun removeOwnChatMessage(messageId: Int): AccountCallResult<Unit> =
        sessionManager.removeOwnChatMessage(messageId)

    suspend fun downloadAndDecryptAttachment(fileId: String, meta: DecryptedChatPayload.AttachmentMeta): AccountCallResult<ByteArray> =
        sessionManager.downloadAndDecryptAttachment(fileId, meta)
}
