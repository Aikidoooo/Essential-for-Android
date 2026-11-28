package jp.essential.app.feature.files

import jp.essential.app.core.parseContainerProbeWire
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FileReferenceModelsTest {
    @Test fun adaptsPreviewToPortraitAndLandscapeVideos() {
        val portrait = adaptivePreviewAspectRatio(1_080, 1_920)
        val landscape = adaptivePreviewAspectRatio(1_920, 1_080)

        assertEquals(0.5625f, portrait, 0.0001f)
        assertEquals(1.7777f, landscape, 0.0001f)
        assertTrue(isPortraitPreview(portrait))
        assertFalse(isPortraitPreview(landscape))
    }

    @Test fun clampsBrokenOrExtremeMetadata() {
        assertEquals(2.4f, adaptivePreviewAspectRatio(8_000, 1), 0.0001f)
        assertEquals(0.45f, adaptivePreviewAspectRatio(0, 8_000), 0.0001f)
    }

    @Test fun swapsDimensionsForRotatedPortraitVideo() {
        assertEquals(1_080 to 1_920, displayVideoDimensions(1_920, 1_080, 90))
        assertEquals(1_080 to 1_920, displayVideoDimensions(1_920, 1_080, 270))
        assertEquals(1_920 to 1_080, displayVideoDimensions(1_920, 1_080, 0))
    }

    @Test fun recognizesVideoExtensionsAndDolbyVisionSignatures() {
        assertTrue(isVideoFileExtension("clip.mp4"))
        assertTrue(isVideoFileExtension("clip.MOV"))
        assertTrue(isVideoFileExtension("movie.mkv"))
        assertTrue(isVideoFileExtension("clip.webm"))
        assertFalse(isVideoFileExtension("image.png"))

        assertEquals(
            listOf(".mp4", ".mov", ".mkv", ".WebM", ".mp3", ".m4a", ".wav"),
            VideoContainerFormat.entries.map { it.label },
        )

        assertTrue(isDolbyVisionDescriptor("video/dolby-vision"))
        assertTrue(isDolbyVisionDescriptor("video/hevc", "dvh1.05.06", null))
        assertTrue(isDolbyVisionDescriptor(null, null, "DOVI configuration record"))
        assertFalse(isDolbyVisionDescriptor("video/avc", "avc1.64001f", "yuv420p bt709"))

        val fakeMoov = byteArrayOf(0, 0, 0, 24) + "dvcC".toByteArray() + ByteArray(8)
        assertTrue(containsIsoBmffDolbyVisionBox(fakeMoov))
        assertFalse(containsIsoBmffDolbyVisionBox("ftypisom".toByteArray()))
    }

    @Test fun buildsContainerAndDolbyRemovalFfmpegArguments() {
        val mkvArgs = buildVideoContainerConvertArguments("/in.mp4", "/out.mkv", VideoContainerFormat.MKV, copyStreams = true)
        assertTrue(mkvArgs.contains("matroska"))
        assertTrue(mkvArgs.contains("copy"))
        assertFalse(mkvArgs.contains("+faststart"))

        val movArgs = buildVideoContainerConvertArguments("/in.mp4", "/out.mov", VideoContainerFormat.MOV, copyStreams = false)
        assertTrue(movArgs.contains("mov"))
        assertTrue(movArgs.contains("+faststart"))
        assertTrue(movArgs.contains("mpeg4"))

        val webmArgs = buildVideoContainerConvertArguments("/in.mp4", "/out.webm", VideoContainerFormat.WEBM, copyStreams = false)
        assertTrue(webmArgs.contains("libvpx-vp9"))
        assertTrue(webmArgs.contains("libopus"))
        assertTrue(webmArgs.contains("webm"))
        assertFalse(webmArgs.contains("+faststart"))

        val mp3Args = buildVideoContainerConvertArguments("/in.mp4", "/out.mp3", VideoContainerFormat.MP3, copyStreams = false)
        assertTrue(mp3Args.contains("-vn"))
        assertTrue(mp3Args.contains("libmp3lame"))

        val m4aArgs = buildVideoContainerConvertArguments("/in.mp4", "/out.m4a", VideoContainerFormat.M4A, copyStreams = false)
        assertTrue(m4aArgs.contains("-vn"))
        assertTrue(m4aArgs.contains("aac"))
        assertTrue(m4aArgs.contains("+faststart"))

        val wavArgs = buildVideoContainerConvertArguments("/in.mp4", "/out.wav", VideoContainerFormat.WAV, copyStreams = false)
        assertTrue(wavArgs.contains("-vn"))
        assertTrue(wavArgs.contains("pcm_s16le"))

        val sdrArgs = buildDolbyVisionRemovalArguments("/in_dv.mp4", "/out_sdr.mp4", VideoContainerFormat.MP4, "format=yuv420p")
        assertTrue(sdrArgs.contains("bt709"))
        assertTrue(sdrArgs.contains("-map_metadata"))
        assertTrue(sdrArgs.contains("yuv420p"))

        val sdrAudioFallbackArgs = buildDolbyVisionRemovalArguments("/in_dv.mp4", "/out_sdr.mp4", VideoContainerFormat.MP3, "format=yuv420p")
        assertTrue(sdrAudioFallbackArgs.contains("mp4"))
        assertFalse(sdrAudioFallbackArgs.contains("libmp3lame"))

        assertEquals("sample.mkv", buildConvertedDisplayName("sample.mp4", null, "mkv"))
        assertEquals("sample_standard.mp4", buildConvertedDisplayName("sample.mov", "standard", "mp4"))
    }

    @Test fun parsesRustContainerProbeWireCorrectly() {
        val dv = parseContainerProbeWire("type=video\tcodec=HEVC\tdv=1\tw=1920\th=1080\tdur=5432\tfps=59.940")
        requireNotNull(dv)
        assertEquals("video", dv.mediaType)
        assertEquals("HEVC", dv.codec)
        assertTrue(dv.isDolbyVision)
        assertEquals(1920, dv.width)
        assertEquals(1080, dv.height)
        assertEquals(5432L, dv.durationMillis)
        assertEquals(59.94f, dv.frameRate, 0.01f)

        val audioOnly = parseContainerProbeWire("type=audio\tcodec=AAC\tdv=0\tw=0\th=0\tdur=12000\tfps=0.000")
        requireNotNull(audioOnly)
        assertEquals("audio", audioOnly.mediaType)
        assertFalse(audioOnly.isDolbyVision)
        assertEquals(0f, audioOnly.frameRate, 0.001f)

        assertNull(parseContainerProbeWire(""))
        assertNull(parseContainerProbeWire("type=unknown\tdv=0"))
    }
}
