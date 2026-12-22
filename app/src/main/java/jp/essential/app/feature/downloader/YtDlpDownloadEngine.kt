package jp.essential.app.feature.downloader

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.util.UUID
import jp.essential.app.feature.files.FfmpegRunner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.json.JSONArray
import org.json.JSONObject

class YtDlpDownloadEngine(private val context: Context) {
    private val previewSlots = Semaphore(3)
    private val previewCache = object : android.util.LruCache<String, Bitmap>(8 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.allocationByteCount
    }
    suspend fun preview(candidate: ImageCandidate): Bitmap? = withContext(Dispatchers.IO) {
        val url = candidate.url
        previewCache.get(url)?.let { return@withContext it }
        previewSlots.withPermit {
            previewCache.get(url)?.let { return@withPermit it }
            // 一覧では軽量版を読み、保存時だけオリジナル画像を取得する。
            val previewUrl = if (runCatching { URI(url).host }.getOrNull() == "pbs.twimg.com") url.replace("name=orig", "name=small") else url
            val source = downloadCandidateToCache(candidate.copy(url = previewUrl), 0)
            try {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(source.absolutePath, bounds)
                var sample = 1
                while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 640) sample *= 2
                BitmapFactory.decodeFile(source.absolutePath, BitmapFactory.Options().apply { inSampleSize = sample })
                    ?.also { previewCache.put(url, it) }
            } finally { source.delete() }
        }
    }
    /** 拡大表示は保存時と同じ元画像・解像度・形式で生成する。一覧の縮小キャッシュは使わない。 */
    suspend fun expandedPreview(candidate: ImageCandidate, quality: ImageQuality, format: ImageFormat): Bitmap? =
        withContext(Dispatchers.IO) {
            val source = downloadCandidateToCache(candidate, 0)
            try {
                renderExpandedPreview(source, quality, format)
            } finally { source.delete() }
        }

    internal fun renderExpandedPreview(source: File, quality: ImageQuality, format: ImageFormat): Bitmap? {
        val output = transcodeImage(source, 0, quality, format)
        return try { BitmapFactory.decodeFile(output.absolutePath) } finally { output.delete() }
    }

    suspend fun analyzeImages(url: String): Result<List<ImageCandidate>> = withContext(Dispatchers.IO) {
        var resolvedUrl = url
        runCatching {
            val safeUrl = InstagramRequestPolicy.canonicalUrl(resolveTikTokShareUrl(validatePublicUrl(url)))
            resolvedUrl = safeUrl
            val discovered = runCatching { ImageDiscovery().discover(safeUrl) }
                .onFailure { if (it is CancellationException) throw it }
                .getOrDefault(emptyList())
            if (discovered.isNotEmpty()) return@runCatching discovered
            initializeLibraries()
            fun executeDump(extraTikTokExtractorArgs: String? = null) = YoutubeDL.getInstance().execute(
                YoutubeDLRequest(safeUrl).apply {
                    addOption("--dump-single-json")
                    addOption("--skip-download")
                    addOption("--no-playlist")
                    if (isTikTokUrl(safeUrl)) {
                        addOption("--referer", "https://www.tiktok.com/")
                        addOption("--extractor-args", extraTikTokExtractorArgs ?: TikTokRequestPolicy.extractorArgs(context))
                    }
                },
            )
            val response = try {
                executeDump()
            } catch (firstError: Exception) {
                if (firstError is CancellationException) throw firstError
                val recoverable = (isTikTokUrl(safeUrl) && isTikTokExtractorFailure(firstError.message.orEmpty())) ||
                    (InstagramRequestPolicy.isInstagramUrl(safeUrl) && InstagramRequestPolicy.isRecoverableExtractorFailure(firstError.message.orEmpty()))
                if (!recoverable) throw firstError
                YtDlpUpdateManager(context).updateIfStale()
                var retryResponse = runCatching { executeDump() }.getOrNull()
                if (retryResponse == null && isTikTokUrl(safeUrl)) {
                    for (args in TikTokRequestPolicy.fallbackExtractorArgs(context)) {
                        retryResponse = runCatching { executeDump(args) }.getOrNull()
                        if (retryResponse != null) break
                    }
                }
                retryResponse ?: throw firstError
            }
            val json = extractJsonObject(response.out)
            buildList {
                collectThumbnails(json.optJSONArray("thumbnails"), "動画のサムネイル", this)
                if (isEmpty() && json.optString("thumbnail").isNotBlank()) {
                    val thumbnail = json.getString("thumbnail")
                    add(ImageCandidate(thumbnail, thumbnail, null, null, "動画のサムネイル"))
                }
                val entries = json.optJSONArray("entries")
                if (entries != null) {
                    for (index in 0 until entries.length()) {
                        val entry = entries.optJSONObject(index) ?: continue
                        val title = entry.optString("title").ifBlank { "画像 ${index + 1}" }
                        collectThumbnails(entry.optJSONArray("thumbnails"), title, this)
                    }
                }
            }
                .distinctBy(ImageCandidate::url)
                .sortedWith(compareByDescending<ImageCandidate> { (it.width ?: 0) * (it.height ?: 0) })
                .ifEmpty { error("このURLから選択可能な画像を取得できませんでした") }
        }.onFailure { if (it is CancellationException) throw it }
            .recoverCatching { error ->
                val rawMessage = buildString {
                    append(error.message.orEmpty())
                    error.cause?.message?.let { append('\n').append(it) }
                }
                val friendly = InstagramRequestPolicy.userFacingFailure(resolvedUrl, rawMessage)
                    ?: TikTokRequestPolicy.userFacingFailure(resolvedUrl, rawMessage)
                    ?: YouTubeRequestPolicy.userFacingFailure(resolvedUrl, rawMessage)
                if (friendly != null) throw IllegalStateException(friendly, error) else throw error
            }
    }

    suspend fun download(
        selection: DownloaderSelection,
        onState: (DownloadState) -> Unit,
    ): Result<List<String>> = withContext(Dispatchers.IO) {
        var resolvedTargetUrl = selection.url
        try {
            val safeUrl = validatePublicUrl(selection.url)
            resolvedTargetUrl = InstagramRequestPolicy.canonicalUrl(resolveTikTokShareUrl(safeUrl))
            val effectiveSelection = selection.copy(url = resolvedTargetUrl)
            Result.success(when (effectiveSelection.mediaType) {
                DownloadMediaType.Image -> downloadImages(effectiveSelection, onState)
                DownloadMediaType.Video,
                DownloadMediaType.Audio,
                -> downloadWithYtDlp(effectiveSelection, onState)
            })
        } catch (error: Throwable) {
            if (error is CancellationException) throw error
            val rawMessage = buildString {
                append(error.message.orEmpty())
                error.cause?.message?.let { append('\n').append(it) }
            }
            val message = InstagramRequestPolicy.userFacingFailure(resolvedTargetUrl, rawMessage)
                ?: TikTokRequestPolicy.userFacingFailure(resolvedTargetUrl, rawMessage)
                ?: YouTubeRequestPolicy.userFacingFailure(resolvedTargetUrl, rawMessage)
                ?: error.message
                ?: "ダウンロードに失敗しました"
            onState(DownloadState.Failed(message))
            Result.failure(error)
        }
    }

    @Synchronized
    private fun initializeLibraries() {
        YoutubeDL.getInstance().init(context.applicationContext)
        // arm64／x86_64はFFmpegKitを使用するため、不要なFFmpegランタイムを展開しない。
        if (!usesMaintainedFfmpegKit()) {
            FFmpeg.getInstance().init(context.applicationContext)
        }
    }

    private suspend fun downloadWithYtDlp(
        selection: DownloaderSelection,
        onState: (DownloadState) -> Unit,
    ): List<String> {
        val stagingDirectory = File(context.cacheDir, "essential-download-${UUID.randomUUID()}").apply {
            mkdirs()
        }
        try {
            var directResult: Pair<String, List<File>>? = null
            if (isTikTokUrl(selection.url)) {
                onState(DownloadState.Preparing("TikTokの動画情報を取得しています"))
                directResult = runCatching {
                    tryDownloadCleanTikTok(stagingDirectory, selection, onState)
                }.onFailure { error ->
                    if (error is CancellationException) throw error
                    stagingDirectory.listFiles()?.forEach { it.deleteRecursively() }
                }.getOrNull()
            } else if (InstagramRequestPolicy.isInstagramUrl(selection.url)) {
                onState(DownloadState.Preparing("Instagramの動画情報を取得しています"))
                directResult = runCatching {
                    tryDownloadDirectInstagram(stagingDirectory, selection, onState)
                }.onFailure { error ->
                    if (error is CancellationException) throw error
                    stagingDirectory.listFiles()?.forEach { it.deleteRecursively() }
                }.getOrNull()
            }

            val completedFiles: List<File>
            val resolvedTitle: String
            if (directResult != null) {
                resolvedTitle = directResult.first
                completedFiles = directResult.second
            } else {
                initializeLibraries()
                onState(DownloadState.Preparing("yt-dlpとFFmpegを準備しています"))
                val processId = "essential-${UUID.randomUUID()}"
                fun buildRequest(extraExtractorArgs: String? = null): YoutubeDLRequest =
                    YoutubeDLRequest(selection.url).apply {
                        addOption("--no-playlist")
                        addOption("--no-part")
                        addOption("--write-info-json")
                        if (isTikTokUrl(selection.url)) {
                            addOption("--referer", "https://www.tiktok.com/")
                            // TikTok CDNは大きなRange要求を416で拒否することがあるため、小さく分割して取得する。
                            addOption("--http-chunk-size", "1M")
                            // 既存の一時ファイルを全長まで取得済みと誤認して416になる再開を防ぐ。
                            addOption("--force-overwrites")
                            // TikTokのWebページ抽出は仕様変更で不安定なため、モバイルAPIを使う。
                            addOption("--extractor-args", extraExtractorArgs ?: TikTokRequestPolicy.extractorArgs(context))
                        }
                        if (InstagramRequestPolicy.isInstagramUrl(selection.url)) {
                            // 投稿ページとCDNのヘッダーはInstagram extractor側で設定する。
                            addOption("--force-overwrites")
                        }
                        if (extraExtractorArgs != null && !isTikTokUrl(selection.url)) {
                            addOption("--force-overwrites")
                            addOption("--extractor-args", extraExtractorArgs)
                        }
                        val template = if (selection.mediaType == DownloadMediaType.Video && usesMaintainedFfmpegKit()) {
                            "%(title).140B-%(id)s-%(format_id)s.%(ext)s"
                        } else {
                            "%(title).160B-%(id)s.%(ext)s"
                        }
                        addOption("-o", File(stagingDirectory, template).absolutePath)
                        when (selection.mediaType) {
                            DownloadMediaType.Video -> addVideoOptions(selection)
                            DownloadMediaType.Audio -> addAudioOptions(selection)
                            DownloadMediaType.Image -> Unit
                        }
                    }
                executeWithExtractorRecovery(stagingDirectory, ::buildRequest, processId, selection, onState)

                val stagedFiles = when (selection.mediaType) {
                    DownloadMediaType.Video ->
                        listOf(
                            mergeDownloadedStreams(stagingDirectory, selection) { status ->
                                onState(DownloadState.Running(null, status))
                            },
                        )
                    DownloadMediaType.Audio ->
                        if (usesMaintainedFfmpegKit()) {
                            listOf(transcodeDownloadedAudio(stagingDirectory, selection))
                        } else {
                            stagingDirectory.listFiles().orEmpty().toList()
                        }
                    DownloadMediaType.Image -> stagingDirectory.listFiles().orEmpty().toList()
                }
                completedFiles = filterCompletedOutputFiles(stagedFiles, selection)
                resolvedTitle = stagingDirectory.listFiles().orEmpty().firstOrNull { it.name.endsWith(".info.json") }
                    ?.let { org.json.JSONObject(it.readText()).optString("title") }?.takeIf { it.isNotBlank() }
                    ?: error("動画の題名を取得できませんでした")
            }
            if (completedFiles.isEmpty()) {
                error("yt-dlpは完了しましたが、保存できるファイルが生成されませんでした")
            }
            onState(DownloadState.Preparing("端末のメディア領域へ保存しています"))
            val savedNames = completedFiles.map {
                publishFile(it, mimeTypeFor(it.extension), "Essential_$resolvedTitle.${it.extension}")
            }
            onState(DownloadState.Completed(savedNames))
            return savedNames
        } finally {
            stagingDirectory.deleteRecursively()
        }
    }

    /** Instagramの公開埋め込みページから動画直リンクを取得し、選択形式へ変換して返す。 */
    private fun tryDownloadDirectInstagram(
        stagingDirectory: File,
        selection: DownloaderSelection,
        onState: (DownloadState) -> Unit,
    ): Pair<String, List<File>>? {
        val directVideo = InstagramDirectVideoExtractor.resolveVideo(selection.url) ?: return null
        val source = File(stagingDirectory, "${directVideo.id}.mp4")
        onState(DownloadState.Running(0f, "取得・変換中"))
        InstagramDirectVideoExtractor.downloadVideoToFile(directVideo, source) { pct ->
            onState(DownloadState.Running(pct, "取得・変換中"))
        }
        val processed = when (selection.mediaType) {
            DownloadMediaType.Video -> listOf(
                mergeDownloadedStreams(stagingDirectory, selection) { status ->
                    onState(DownloadState.Running(null, status))
                },
            )
            DownloadMediaType.Audio -> listOf(transcodeDownloadedAudio(stagingDirectory, selection))
            DownloadMediaType.Image -> emptyList()
        }
        return directVideo.title to filterCompletedOutputFiles(processed, selection)
    }

    /** TikTok公式WebリフローJSONからウォーターマークなしの動画を直接取得し、形式変換して返す。 */
    private fun tryDownloadCleanTikTok(
        stagingDirectory: File,
        selection: DownloaderSelection,
        onState: (DownloadState) -> Unit,
    ): Pair<String, List<File>>? {
        val cleanVideo = TikTokDirectVideoExtractor.resolveCleanVideo(
            rawUrl = selection.url,
            maxHeight = selection.videoResolution.maxHeight,
        ) ?: return null
        val source = File(stagingDirectory, "${cleanVideo.id}.mp4")
        onState(DownloadState.Running(0f, "取得・変換中"))
        var activeVideo = cleanVideo
        try {
            TikTokDirectVideoExtractor.downloadCleanVideoToFile(activeVideo, source) { pct ->
                onState(DownloadState.Running(pct, "取得・変換中"))
            }
        } catch (primaryError: Throwable) {
            if (primaryError is CancellationException) throw primaryError
            source.delete()
            // 公式CDNストリームの取得に失敗した場合は、別ルートのウォーターマークなしストリームで1回再試行する。
            val fallbackVideo = TikTokDirectVideoExtractor.resolveFallbackVideo(
                rawUrl = selection.url,
                maxHeight = selection.videoResolution.maxHeight,
            ) ?: throw primaryError
            if (fallbackVideo.streamUrls == activeVideo.streamUrls) throw primaryError
            activeVideo = fallbackVideo
            TikTokDirectVideoExtractor.downloadCleanVideoToFile(activeVideo, source) { pct ->
                onState(DownloadState.Running(pct, "取得・変換中"))
            }
        }
        val processed = when (selection.mediaType) {
            DownloadMediaType.Video -> listOf(
                mergeDownloadedStreams(stagingDirectory, selection) { status ->
                    onState(DownloadState.Running(null, status))
                },
            )
            DownloadMediaType.Audio -> listOf(transcodeDownloadedAudio(stagingDirectory, selection))
            DownloadMediaType.Image -> emptyList()
        }
        return activeVideo.title to filterCompletedOutputFiles(processed, selection)
    }

    private fun filterCompletedOutputFiles(stagedFiles: List<File>, selection: DownloaderSelection): List<File> =
        stagedFiles
            .filter { it.isFile && !it.name.endsWith(".part") && !it.name.endsWith(".json") && it.length() > 0L }
            .let { files ->
                if (selection.mediaType == DownloadMediaType.Video) {
                    val expectedExtension = selection.videoFormat.extension
                    val finalVideos = files.filter { it.extension.equals(expectedExtension, ignoreCase = true) }
                    if (finalVideos.size != 1) {
                        error(
                            if (finalVideos.isEmpty()) {
                                "動画と音声の結合済みファイルを生成できませんでした"
                            } else {
                                "結合済み動画が複数生成されたため、安全に保存できませんでした"
                            },
                        )
                    }
                    finalVideos
                } else {
                    files
                }
            }

    /** 対象サイトのextractor仕様変更・403制限が疑われるときだけyt-dlp更新や代替クライアントで再試行する。 */
    private suspend fun executeWithExtractorRecovery(
        stagingDirectory: File,
        buildRequest: (extraYouTubeExtractorArgs: String?) -> YoutubeDLRequest,
        processId: String,
        selection: DownloaderSelection,
        onState: (DownloadState) -> Unit,
    ) {
        fun executeRequest(extraYouTubeExtractorArgs: String? = null) {
            YoutubeDL.getInstance().execute(
                buildRequest(extraYouTubeExtractorArgs),
                processId,
                { progress: Float, etaSeconds: Long, _: String ->
                    val safeProgress = progress.takeIf { it in 0f..100f }
                    val eta = etaSeconds.takeIf { it > 0 }?.let { "・残り約${it}秒" }.orEmpty()
                    onState(DownloadState.Running(safeProgress, "取得・変換中$eta"))
                },
            )
        }

        fun clearStaging() {
            stagingDirectory.listFiles()?.forEach { it.deleteRecursively() }
        }

        try {
            executeRequest()
        } catch (error: Exception) {
            val target = when {
                isTikTokUrl(selection.url) -> "TikTok"
                InstagramRequestPolicy.isInstagramUrl(selection.url) -> "Instagram"
                YouTubeRequestPolicy.isYouTubeUrl(selection.url) -> "YouTube"
                else -> null
            }
            val rawMessage = buildString {
                append(error.message.orEmpty())
                error.cause?.message?.let { append('\n').append(it) }
            }
            val canRecover = target != null && (
                target == "TikTok" && isTikTokExtractorFailure(rawMessage) ||
                    target == "Instagram" && InstagramRequestPolicy.isRecoverableExtractorFailure(rawMessage) ||
                    target == "YouTube" && YouTubeRequestPolicy.isRecoverableFailure(rawMessage)
                )
            if (error is CancellationException || !canRecover) {
                throw error
            }
            clearStaging()
            onState(DownloadState.Preparing("${target}用yt-dlpを更新しています"))
            val updateResult = YtDlpUpdateManager(context).updateIfStale()
            if (target == "YouTube") {
                if (updateResult.isSuccess) {
                    try {
                        executeRequest()
                        return
                    } catch (retryError: Exception) {
                        if (retryError is CancellationException) throw retryError
                        retryError.addSuppressed(error)
                        clearStaging()
                        onState(DownloadState.Preparing("別クライアントでYouTubeを再取得しています"))
                        try {
                            executeRequest(YouTubeRequestPolicy.fallbackExtractorArgs())
                            return
                        } catch (fallbackError: Exception) {
                            fallbackError.addSuppressed(retryError)
                            throw fallbackError
                        }
                    }
                } else {
                    onState(DownloadState.Preparing("別クライアントでYouTubeを再取得しています"))
                    try {
                        executeRequest(YouTubeRequestPolicy.fallbackExtractorArgs())
                        return
                    } catch (fallbackError: Exception) {
                        fallbackError.addSuppressed(error)
                        throw fallbackError
                    }
                }
            }
            if (target == "TikTok") {
                var lastError: Throwable = error
                if (updateResult.isSuccess && updateResult.getOrNull()?.updated == true) {
                    try {
                        executeRequest()
                        return
                    } catch (retryError: Exception) {
                        if (retryError is CancellationException) throw retryError
                        retryError.addSuppressed(lastError)
                        lastError = retryError
                        clearStaging()
                    }
                }
                // 代替モバイルAPIプロファイル（trill / musical_ly・地域別ホスト）を順に試行する。
                for (fallbackArgs in TikTokRequestPolicy.fallbackExtractorArgs(context)) {
                    onState(DownloadState.Preparing("別ルートでTikTokを再取得しています"))
                    try {
                        executeRequest(fallbackArgs)
                        return
                    } catch (fallbackError: Exception) {
                        if (fallbackError is CancellationException) throw fallbackError
                        fallbackError.addSuppressed(lastError)
                        lastError = fallbackError
                        clearStaging()
                    }
                }
                throw lastError
            }
            updateResult.getOrElse { updateError ->
                throw IllegalStateException("${target}用yt-dlpを更新できないため、動画を取得できませんでした", updateError)
            }
            try {
                executeRequest()
            } catch (retryError: Exception) {
                retryError.addSuppressed(error)
                throw retryError
            }
        }
    }

    /** TikTokの仕様変更・コンテンツ制限・APIエラー等、復旧試行できるyt-dlp失敗かどうかを判定する。 */
    private fun isTikTokExtractorFailure(rawMessage: String): Boolean =
        TikTokRequestPolicy.isRecoverableExtractorFailure(rawMessage)

    private fun YoutubeDLRequest.addVideoOptions(selection: DownloaderSelection) {
        addOption("-f", VideoDownloadPolicy.format(selection, usesMaintainedFfmpegKit()))
        addOption("-S", VideoDownloadPolicy.formatSort())
        // 欠落した断片を飛ばして成功扱いにしない。
        addOption("--abort-on-unavailable-fragments")
        addOption("--fragment-retries", "10")
        if (usesMaintainedFfmpegKit()) {
            addOption("--abort-on-error")
            return
        }
        // 32bit環境でも最終的なコンテナ変換とH.264化は後段のmergeDownloadedStreamsで統一実行する。
        val intermediateFormat = if (selection.videoFormat == VideoFormat.Mov) "mkv" else selection.videoFormat.extension
        addOption("--merge-output-format", intermediateFormat)
        addOption("--no-keep-video")
        addOption("--no-keep-fragments")
        addOption("--abort-on-error")
    }

    internal fun mergeDownloadedStreams(
        stagingDirectory: File,
        selection: DownloaderSelection,
        onStatus: ((String) -> Unit)? = null,
    ): File {
        val inputs = stagingDirectory.listFiles().orEmpty()
            .filter { it.isFile && it.length() > 0L && it.extension !in setOf("part", "ytdl", "json") }
        val video = inputs.filter { hasTrack(it, MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO) }
            .maxByOrNull(::durationMillis)
            ?: error("映像ストリームを取得できませんでした")
        val embeddedAudio = hasTrack(video, MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO)
        val audio = if (embeddedAudio) null else inputs.firstOrNull {
            it != video && hasTrack(it, MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) &&
                !hasTrack(it, MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO)
        }
        val alreadyH264 = isH264Video(video)
        val sameExtension = video.extension.equals(selection.videoFormat.extension, ignoreCase = true)
        if (alreadyH264 && (embeddedAudio || audio == null) && sameExtension) {
            return video
        }
        val output = File(stagingDirectory, "Essential-video-${System.currentTimeMillis()}.${selection.videoFormat.extension}")
        val inputArguments = buildList {
            addAll(listOf("-fflags", "+genpts", "-i", video.absolutePath))
            if (audio != null) addAll(listOf("-i", audio.absolutePath))
            addAll(listOf("-map", "0:v:0"))
            addAll(listOf("-map", if (audio != null) "1:a:0" else "0:a:0?"))
        }
        val containerArguments = if (selection.videoFormat == VideoFormat.Mkv) emptyList() else listOf("-movflags", "+faststart")
        if (alreadyH264) {
            val copyArguments = inputArguments + listOf("-c", "copy") + containerArguments + listOf("-y", output.absolutePath)
            val copied = runCatching { FfmpegRunner.execute(context, copyArguments) }
                .recoverCatching {
                    output.delete()
                    // 映像は無劣化のままコピーし、Opus 等の音声だけを AAC へ変換して結合する。
                    FfmpegRunner.execute(
                        context,
                        inputArguments + listOf(
                            "-c:v", "copy",
                            "-c:a", "aac",
                            "-b:a", "192k",
                        ) + containerArguments + listOf("-y", output.absolutePath),
                    )
                }
            if (copied.isFailure || !output.exists() || output.length() <= 0L || !isH264Video(output)) {
                output.delete()
                onStatus?.invoke("H.264へ変換しています")
                transcodeToH264(video, inputArguments, containerArguments, output)
            }
        } else {
            onStatus?.invoke("H.264へ変換しています")
            transcodeToH264(video, inputArguments, containerArguments, output)
        }
        check(output.exists() && output.length() > 0L) { "動画と音声を結合できませんでした" }
        check(hasTrack(output, MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO)) { "出力に映像がありません" }
        check(isH264Video(output)) { "出力動画をH.264形式で生成できませんでした" }
        check(durationMillis(output) + 500 >= durationMillis(video)) { "映像が途中で切れたため保存を中止しました" }
        if (embeddedAudio || audio != null) check(hasTrack(output, MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO)) { "出力に音声がありません" }
        inputs.filter { it != output }.forEach(File::delete)
        return output
    }

    /** 映像ストリームを H.264 (AVC / YUV420p) + AAC へ変換する。非H.264コーデック時は必ずこの経路を使用する。 */
    private fun transcodeToH264(
        sourceVideo: File,
        inputArguments: List<String>,
        containerArguments: List<String>,
        output: File,
    ) {
        val targetBitrate = estimateH264Bitrate(sourceVideo)
        val filterArguments = listOf(
            "-vf", "scale=trunc(iw/2)*2:trunc(ih/2)*2,format=yuv420p",
            "-pix_fmt", "yuv420p",
        )
        val audioArguments = listOf("-c:a", "aac", "-b:a", "192k")
        val encoderAttempts: List<List<String>> = if (usesMaintainedFfmpegKit()) {
            listOf(
                listOf("-c:v", "h264_mediacodec", "-b:v", targetBitrate.toString()) + filterArguments + audioArguments,
                listOf("-c:v", "libopenh264", "-b:v", targetBitrate.toString()) + filterArguments + audioArguments,
            )
        } else {
            listOf(
                listOf("-c:v", "libx264", "-preset", "veryfast", "-crf", "20") + filterArguments + audioArguments,
            )
        }
        var primaryError: Throwable? = null
        for (encoderArguments in encoderAttempts) {
            output.delete()
            val attempt = runCatching {
                FfmpegRunner.execute(
                    context,
                    inputArguments + encoderArguments + containerArguments + listOf("-y", output.absolutePath),
                )
            }
            if (attempt.isSuccess && output.exists() && output.length() > 0L && isH264Video(output)) {
                return
            }
            val attemptError = attempt.exceptionOrNull()
                ?: IllegalStateException("H.264出力の検証に失敗しました (mime=${videoCodecMime(output)}, size=${output.length()})")
            if (primaryError == null) {
                primaryError = attemptError
            } else {
                primaryError.addSuppressed(attemptError)
            }
        }
        output.delete()
        throw IllegalStateException("動画をH.264形式へ変換できませんでした: ${primaryError?.message.orEmpty()}", primaryError)
    }

    /** 入力動画の解像度と元ビットレートから、H.264変換時の目標映像ビットレートを算出する。 */
    private fun estimateH264Bitrate(file: File): Long {
        var width = 0L
        var height = 0L
        var sourceBitrate = 0L
        var captureFps = 0f
        runCatching {
            jp.essential.app.core.withMetadataRetriever { retriever ->
                retriever.setDataSource(file.absolutePath)
                width = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toLongOrNull() ?: 0L
                height = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toLongOrNull() ?: 0L
                sourceBitrate = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITRATE)?.toLongOrNull() ?: 0L
                captureFps = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_CAPTURE_FRAMERATE)?.toFloatOrNull() ?: 0f
            }
        }
        val pixels = (width * height).coerceAtLeast(1L)
        val fpsFactor = ((captureFps.takeIf { it > 0f } ?: 30f) / 30f).coerceIn(1f, 2f)
        val pixelBased = if (width > 0L && height > 0L) {
            (pixels.toDouble() * 3.5 * fpsFactor).toLong()
        } else {
            6_000_000L
        }
        val minBitrate = when {
            width <= 0L || height <= 0L -> 3_000_000L
            pixels <= 320L * 240L -> 800_000L
            pixels <= 640L * 480L -> 1_500_000L
            pixels <= 1280L * 720L -> 3_000_000L
            pixels <= 1920L * 1080L -> 5_000_000L
            else -> 12_000_000L
        }
        val maxBitrate = when {
            width <= 0L || height <= 0L -> 12_000_000L
            pixels <= 640L * 480L -> 3_000_000L
            pixels <= 1280L * 720L -> 6_000_000L
            pixels <= 1920L * 1080L -> 12_000_000L
            else -> 25_000_000L
        }
        val sourceSuggested = if (sourceBitrate > 0L) (sourceBitrate * 1.35).toLong() else pixelBased
        return maxOf(pixelBased, sourceSuggested).coerceIn(minBitrate, maxBitrate)
    }

    /** 動画の最初の映像トラックが H.264 (video/avc) であるかを判定する。 */
    internal fun isH264Video(file: File): Boolean =
        videoCodecMime(file) == MediaFormat.MIMETYPE_VIDEO_AVC

    /** コンテナ内の最初の映像トラックの MIME タイプを返す。取得できない場合は null。 */
    internal fun videoCodecMime(file: File): String? = runCatching {
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(file.absolutePath)
            for (index in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(index)
                val mime = format.getString(MediaFormat.KEY_MIME)?.lowercase() ?: continue
                if (mime.startsWith("video/")) {
                    return@runCatching mime
                }
            }
            null
        } finally {
            extractor.release()
        }
    }.getOrNull()

    private fun hasTrack(file: File, metadataKey: Int): Boolean = runCatching {
        jp.essential.app.core.withMetadataRetriever { retriever ->
            retriever.setDataSource(file.absolutePath)
            retriever.extractMetadata(metadataKey) == "yes"
        }
    }.getOrDefault(false)

    private fun durationMillis(file: File): Long = runCatching {
        jp.essential.app.core.withMetadataRetriever { retriever ->
            retriever.setDataSource(file.absolutePath)
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
        }
    }.getOrDefault(0L)

    private fun usesMaintainedFfmpegKit(): Boolean =
        jp.essential.app.feature.files.FfmpegRunner.usesMaintainedFfmpegKit()

    private fun YoutubeDLRequest.addAudioOptions(selection: DownloaderSelection) {
        val formatSpec = VideoDownloadPolicy.audioFormat(selection.url)
        if (usesMaintainedFfmpegKit()) {
            // FFmpegKit対応ABIでは、変換前の音声だけを取得して端末内で変換する。
            addOption("-f", formatSpec)
        } else {
            addOption("-f", formatSpec)
            addOption("-x")
            addOption("--audio-format", selection.audioFormat.extension)
            addOption("--audio-quality", "${selection.audioQuality.bitRate}K")
        }
    }

    internal fun transcodeDownloadedAudio(
        stagingDirectory: File,
        selection: DownloaderSelection,
    ): File {
        val inputs = stagingDirectory.listFiles().orEmpty()
            .filter { it.isFile && it.length() > 0L && it.extension !in setOf("part", "ytdl", "json") }
        val source = inputs.firstOrNull { hasTrack(it, MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) }
            ?: inputs.singleOrNull()
            ?: error("音声ストリームを取得できませんでした")
        val output = File(
            stagingDirectory,
            "Essential-audio-${System.currentTimeMillis()}.${selection.audioFormat.extension}",
        )
        val codec = when (selection.audioFormat) {
            AudioFormat.Mp3 -> "libmp3lame"
            AudioFormat.Wav -> "pcm_s16le"
            AudioFormat.M4a -> "aac"
        }
        FfmpegRunner.execute(
            context,
            listOf(
                "-i", source.absolutePath,
                "-vn",
                "-c:a", codec,
                "-b:a", "${selection.audioQuality.bitRate}k",
                "-y", output.absolutePath,
            ),
        )
        check(output.exists() && output.length() > 0L) { "音声を変換できませんでした" }
        inputs.filter { it != output }.forEach(File::delete)
        return output
    }

    private fun downloadImages(
        selection: DownloaderSelection,
        onState: (DownloadState) -> Unit,
    ): List<String> {
        if (selection.selectedImages.isEmpty()) {
            error("保存する画像を1枚以上選択してください")
        }
        val savedNames = mutableListOf<String>()
        selection.selectedImages.forEachIndexed { index, candidate ->
            onState(
                DownloadState.Running(
                    progress = (index.toFloat() / selection.selectedImages.size) * 100f,
                    message = "画像 ${index + 1}/${selection.selectedImages.size} を処理しています",
                ),
            )
            val source = downloadCandidateToCache(candidate, index)
            try {
                val output = transcodeImage(
                    source = source,
                    index = index,
                    quality = selection.imageQuality,
                    format = selection.imageFormat,
                )
                try {
                    savedNames += publishFile(output, mimeTypeFor(output.extension))
                } finally {
                    output.delete()
                }
            } finally {
                source.delete()
            }
        }
        onState(DownloadState.Completed(savedNames))
        return savedNames
    }

    private fun downloadCandidateToCache(candidate: ImageCandidate, index: Int): File {
        var failure: Exception? = null
        for (url in (listOf(candidate.url) + candidate.alternateUrls).distinct()) {
            try { return downloadImageToCache(url, index) }
            catch (error: Exception) {
                if (error is CancellationException) throw error
                failure = error
            }
        }
        throw failure ?: IllegalStateException("画像URLがありません")
    }

    private fun downloadImageToCache(url: String, index: Int): File {
        PublicUrlPolicy.validatePublicUrl(url)
        val output = File(context.cacheDir, "essential-image-${UUID.randomUUID()}-$index.source")
        val connection = PublicUrlPolicy.openVerifiedConnection(
            initialUrl = url,
            connectTimeoutMs = 15_000,
            readTimeoutMs = 45_000,
        ) { currentUrl ->
            setRequestProperty("User-Agent", "Mozilla/5.0 (Android) Essential/1.0")
            val host = URI(currentUrl).host.orEmpty().lowercase()
            if (TikTokRequestPolicy.isTikTokCdnHost(host)) {
                setRequestProperty("Referer", "https://www.tiktok.com/")
            }
            if (host == "cdninstagram.com" || host.endsWith(".cdninstagram.com")) {
                setRequestProperty("Referer", "https://www.instagram.com/")
            }
        }
        try {
            check(connection.responseCode == 200) { "画像を取得できません（HTTP ${connection.responseCode}）" }
            check(!connection.contentType.orEmpty().contains("text/html", ignoreCase = true)) {
                "取得した応答が画像ではありません"
            }
            connection.inputStream.use { input ->
                FileOutputStream(output).use { stream ->
                    val buffer = ByteArray(8192)
                    var total = 0L
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        total += count
                        check(total <= 64L * 1024 * 1024) { "画像が64MBを超えています" }
                        stream.write(buffer, 0, count)
                    }
                }
            }
            check(output.length() > 0L) { "画像データが空でした" }
            return output
        } catch (error: Exception) {
            output.delete()
            throw error
        } finally { connection.disconnect() }
    }

    private fun transcodeImage(
        source: File,
        index: Int,
        quality: ImageQuality,
        format: ImageFormat,
    ): File {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(source.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            error("画像を読み取れませんでした")
        }
        var sampleSize = 1
        while (
            bounds.outWidth / (sampleSize * 2) >= quality.maxLongEdge ||
            bounds.outHeight / (sampleSize * 2) >= quality.maxLongEdge
        ) {
            sampleSize *= 2
        }
        val bitmap = BitmapFactory.decodeFile(
            source.absolutePath,
            BitmapFactory.Options().apply { inSampleSize = sampleSize },
        ) ?: error("画像の変換に必要なデータを読み取れませんでした")
        val longestEdge = maxOf(bitmap.width, bitmap.height)
        val scaled = if (longestEdge > quality.maxLongEdge) {
            val ratio = quality.maxLongEdge.toFloat() / longestEdge
            Bitmap.createScaledBitmap(
                bitmap,
                (bitmap.width * ratio).toInt().coerceAtLeast(1),
                (bitmap.height * ratio).toInt().coerceAtLeast(1),
                true,
            ).also { bitmap.recycle() }
        } else {
            bitmap
        }
        val output = File(
            context.cacheDir,
            "Essential-image-${index + 1}-${scaled.width}x${scaled.height}-${UUID.randomUUID()}.${format.extension}",
        )
        FileOutputStream(output).use { stream ->
            val compressFormat = if (format == ImageFormat.Png) {
                Bitmap.CompressFormat.PNG
            } else {
                Bitmap.CompressFormat.JPEG
            }
            if (!scaled.compress(compressFormat, 95, stream)) {
                error("画像の書き出しに失敗しました")
            }
        }
        scaled.recycle()
        return output
    }

    internal fun publishFile(source: File, mimeType: String, displayName: String = source.name): String {
        check(source.isFile && source.length() > 0L) { "保存するファイルが空です" }
        val savedAt = System.currentTimeMillis()
        val datedSource = DownloadTimestamp.stamp(context, source, savedAt)
        try {
            return publishDatedFile(datedSource, displayName, mimeType, savedAt)
        } finally {
            if (datedSource != source) datedSource.delete()
        }
    }

    // 同時完了時も、旧Androidの保存名の決定と書き込みを一組として扱う。
    @Synchronized
    private fun publishDatedFile(source: File, requestedName: String, mimeType: String, savedAt: Long): String {
        val safeName = DownloadFileName.sanitize(requestedName)
            .ifBlank { "Essential-${System.currentTimeMillis()}.${source.extension}" }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, safeName)
                put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
                val directory = when {
                    mimeType.startsWith("video/") -> Environment.DIRECTORY_MOVIES
                    mimeType.startsWith("image/") -> Environment.DIRECTORY_PICTURES
                    mimeType.startsWith("audio/") -> Environment.DIRECTORY_MUSIC
                    else -> Environment.DIRECTORY_DOWNLOADS
                }
                put(MediaStore.MediaColumns.RELATIVE_PATH, "$directory/Essential")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
                if (mimeType.startsWith("image/") || mimeType.startsWith("video/")) put(MediaStore.MediaColumns.DATE_TAKEN, savedAt)
            }
            // 動画・画像・音声は専用コレクションへ登録し、端末のギャラリーにも認識させる。
            val collection = when {
                mimeType.startsWith("video/") -> MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                mimeType.startsWith("image/") -> MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                mimeType.startsWith("audio/") -> MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                else -> MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            }
            val uri = context.contentResolver.insert(collection, values)
                ?: error("MediaStoreに保存先を作成できませんでした")
            try {
                context.contentResolver.openOutputStream(uri, "w")?.use { output ->
                    source.inputStream().use { input -> input.copyTo(output) }
                } ?: error("保存先を開けませんでした")
                values.clear()
                values.put(MediaStore.MediaColumns.IS_PENDING, 0)
                // DATE_ADDED/DATE_MODIFIEDはシステム管理。撮影日時は埋め込み情報とも一致させる。
                if (mimeType.startsWith("image/") || mimeType.startsWith("video/")) values.put(MediaStore.MediaColumns.DATE_TAKEN, savedAt)
                check(context.contentResolver.update(uri, values, null, null) == 1) {
                    "保存したファイルを公開できませんでした"
                }
                context.contentResolver.query(uri, arrayOf(MediaStore.MediaColumns.SIZE, MediaStore.MediaColumns.IS_PENDING), null, null, null)?.use { cursor ->
                    check(cursor.moveToFirst() && cursor.getLong(0) == source.length() && cursor.getInt(1) == 0) {
                        "保存先のサイズまたは公開状態を確認できませんでした"
                    }
                } ?: error("保存先を確認できませんでした")
                context.contentResolver.openInputStream(uri)?.use { input ->
                    check(input.read() != -1) { "保存したファイルを読み取れませんでした" }
                } ?: error("保存したファイルを開けませんでした")
            } catch (error: Throwable) {
                runCatching { context.contentResolver.delete(uri, null, null) }
                    .onFailure { error.addSuppressed(it) }
                throw error
            }
        } else {
            @Suppress("DEPRECATION")
            val directory = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                "Essential",
            ).apply { mkdirs() }
            val destination = source.copyTo(uniqueFile(directory, safeName), overwrite = false)
            check(destination.setLastModified(savedAt)) { "保存したファイルの日時を設定できませんでした" }
            android.media.MediaScannerConnection.scanFile(context, arrayOf(destination.absolutePath), arrayOf(mimeType), null)
        }
        return safeName
    }

    private fun uniqueFile(directory: File, requestedName: String): File {
        var candidate = File(directory, requestedName)
        var suffix = 2
        while (candidate.exists()) {
            val base = requestedName.substringBeforeLast('.', requestedName)
            val extension = requestedName.substringAfterLast('.', "")
            candidate = File(directory, "$base-$suffix${if (extension.isBlank()) "" else ".$extension"}")
            suffix += 1
        }
        return candidate
    }

    private fun validatePublicUrl(rawUrl: String): String =
        PublicUrlPolicy.validatePublicUrl(rawUrl)

    /** TikTok Liteの短縮共有URLを、yt-dlpが扱える最終公開URLへ解決する。 */
    private fun resolveTikTokShareUrl(rawUrl: String): String {
        if (runCatching { URI(rawUrl) }.getOrNull() == null) return rawUrl
        val isShortUrl = TikTokRequestPolicy.isShortShareUrl(rawUrl)
        if (!isShortUrl) return rawUrl
        return runCatching {
            val connection = PublicUrlPolicy.openVerifiedConnection(
                initialUrl = rawUrl,
                connectTimeoutMs = 15_000,
                readTimeoutMs = 20_000,
            ) {
                requestMethod = "GET"
                setRequestProperty("User-Agent", "Mozilla/5.0 (Android) Essential/1.0")
                setRequestProperty("Accept", "text/html,application/xhtml+xml")
                setRequestProperty("Accept-Language", "ja,en-US;q=0.8,en;q=0.6")
                setRequestProperty("Referer", "https://www.tiktok.com/")
            }
            try {
                connection.url.toString().takeIf { it != rawUrl && isTikTokUrl(it) } ?: rawUrl
            } finally {
                connection.disconnect()
            }
        }.getOrDefault(rawUrl)
    }

    private fun isTikTokUrl(rawUrl: String): Boolean = TikTokRequestPolicy.isTikTokUrl(rawUrl)

    private fun extractJsonObject(output: String): JSONObject {
        val jsonLine = output.lineSequence()
            .map(String::trim)
            .lastOrNull { it.startsWith("{") && it.endsWith("}") }
            ?: error("yt-dlpの画像情報を解析できませんでした")
        return JSONObject(jsonLine)
    }

    private fun collectThumbnails(
        thumbnails: JSONArray?,
        prefix: String,
        destination: MutableList<ImageCandidate>,
    ) {
        if (thumbnails == null) return
        for (index in 0 until thumbnails.length()) {
            val item = thumbnails.optJSONObject(index) ?: continue
            val url = item.optString("url")
            if (url.isBlank()) continue
            val width = item.optInt("width").takeIf { it > 0 }
            val height = item.optInt("height").takeIf { it > 0 }
            val size = if (width != null && height != null) "${width}×${height}" else "サイズ不明"
            destination += ImageCandidate(
                id = url,
                url = url,
                width = width,
                height = height,
                label = "$prefix・$size",
            )
        }
    }

    private fun mimeTypeFor(extension: String): String = when (extension.lowercase()) {
        "mp4" -> "video/mp4"
        "mov" -> "video/quicktime"
        "mkv" -> "video/x-matroska"
        "mp3" -> "audio/mpeg"
        "aac" -> "audio/aac"
        "m4a" -> "audio/mp4"
        "wav" -> "audio/wav"
        "flac" -> "audio/flac"
        "png" -> "image/png"
        "jpg", "jpeg" -> "image/jpeg"
        else -> "application/octet-stream"
    }
}
