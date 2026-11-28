package jp.essential.app.feature.fastedit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Videodesk・Photodesk・Lightdesk 全拡張機能の純粋モデル・結合・メタデータ・互換性を検証する総合JVM単体テスト。
 */
class DesktopParityRegressionTest {

    @Test
    fun videodeskEffectsTransitionsPresetsAndCrop2dAreConsistent() {
        // None を除く全エフェクトが Catalog へ登録され、ラベル・カテゴリ・FFmpeg式・シェーダー仕様を持つ
        val nonNoneEffects = FilmClipEffect.entries.filter { it != FilmClipEffect.None }
        assertTrue("37種以上の非Noneエフェクトが揃うこと", nonNoneEffects.size >= 37)
        nonNoneEffects.forEach { effect ->
            val desc = filmClipEffectDescriptor(effect)
            assertTrue(desc.label.isNotBlank())
            assertTrue("FFmpegフィルタが空でないこと: $effect", filmClipEffectFilter(effect, 50f, 1080).isNotEmpty())
        }

        // トランジション全21種が xfade 名・カテゴリ・ラベル・モーションを持つ
        assertEquals(21, FilmTransition.entries.size)
        FilmTransition.entries.forEach { tr ->
            assertTrue(filmTransitionLabel(tr).isNotBlank())
            val motionIn = filmTransitionTransform(tr, incoming = true, progress = 0.5f)
            val motionOut = filmTransitionTransform(tr, incoming = false, progress = 0.5f)
            assertTrue(motionIn.alpha in 0f..1f && motionOut.alpha in 0f..1f)
            if (tr != FilmTransition.Cut) {
                assertFalse("xfade名が空でないこと: $tr", filmXfadeTransition(tr).isBlank())
            }
        }

        // 全スピードカーブプリセットで妥当なキーフレーム列を生成
        FilmSpeedCurvePreset.entries.forEach { preset ->
            val keys = generateSpeedCurveKeyframes(preset, smooth = true)
            assertTrue(keys.size <= FILM_SPEED_KEYFRAME_MAXIMUM)
            if (preset == FilmSpeedCurvePreset.Uniform) {
                assertEquals(1, keys.size)
                assertEquals(1f, keys.single().speed, 0.001f)
            } else {
                assertTrue(keys.size >= 2)
                assertTrue(keys.all { it.speed in FILM_SPEED_MINIMUM..FILM_SPEED_MAXIMUM })
            }
        }

        // CropProps2d 幾何変換と正規化
        val crop = FilmManualCrop(
            left = 0.1f,
            top = 0.1f,
            right = 0.9f,
            bottom = 0.9f,
            straightenDeg = 8.5f,
            panX = 0.25f,
            panY = -0.15f,
            zoom = 1.6f,
        )
        assertTrue(crop.normalized().zoom == 1.6f)
        assertNotNull(filmManualCropFilter(crop))
    }

    @Test
    fun photoDocumentDesktopExtensionsSchema25AndLayerOpsWork() {
        val fontId = "0123456789abcdef0123456789abcdef"
        val customText = PhotoText(text = "見出し", font = filmCustomFontKey(fontId), id = "txt-1")
        val stroke1 = PhotoStroke(points = listOf(PhotoPoint(0.2f, 0.2f), PhotoPoint(0.5f, 0.5f)), width = 0.02f, color = -1, erase = false, id = "str-1")
        val adj1 = PhotoAdjustmentLayer(adjustments = PhotoAdjustments(exposure = 0.4f), id = "adj-1")
        val linear = PhotoLinearGradientMask(id = "lin-1", adjustments = PhotoMaskAdjustments(exposure = 0.6f))
        val radial = PhotoRadialGradientMask(id = "rad-1", adjustments = PhotoMaskAdjustments(clarity = 0.4f))
        val effectStyle = PhotoLayerEffectStyle(
            dropShadow = PhotoDropShadowEffect(enabled = true, distancePx = 10f, blurPx = 14f),
            stroke = PhotoStrokeEffect(enabled = true, widthPx = 4f),
        )
        val liquifyAction = PhotoLiquifyBrushAction(
            mode = PhotoLiquifyMode.Push,
            x = 0.3f,
            y = 0.4f,
            radiusRatio = 0.2f,
            strength = 0.6f,
            toX = 0.45f,
            toY = 0.4f,
        )

        var doc = PhotoDocument(
            texts = listOf(customText),
            strokes = listOf(stroke1),
            adjustmentLayers = listOf(adj1),
            layerOrder = listOf("stroke:str-1", "adjustment:adj-1", "text:txt-1"),
            layerEffects = mapOf("text:txt-1" to effectStyle, "stroke:str-1" to effectStyle),
            linearMasks = listOf(linear),
            radialMasks = listOf(radial),
            liquifyStrokes = listOf(liquifyAction),
            faceLiquify = listOf(
                PhotoFaceLiquifyEntry(
                    id = "face-1",
                    eyeDistance = 0.25f,
                    foreheadHeight = -0.2f,
                    symmetricEyes = false,
                ),
            ),
        )

        assertTrue(doc.requiresPhotoDesktopExtensionsSchema25())
        assertFalse(PhotoDocument().requiresPhotoDesktopExtensionsSchema25())

        // リキッドアクションのピクセル座標変換
        val pxStroke = liquifyAction.toPixelStroke(1000, 800)
        assertEquals(300f, pxStroke.cx, 0.1f)
        assertEquals(450f, pxStroke.toX, 0.1f)
        assertEquals(160f, pxStroke.radius, 0.1f)

        // 複数選択レイヤーの一括上下移動
        doc = doc.moveLayers(setOf("stroke:str-1", "adjustment:adj-1"), delta = +1)
        assertEquals(listOf("text:txt-1", "stroke:str-1", "adjustment:adj-1"), doc.layers().map { it.key })

        // 削除時にレイヤー効果も掃除されること
        val removedStrokeDoc = doc.removeLayer(doc.layers().first { it.key == "stroke:str-1" })
        assertFalse(removedStrokeDoc.layerEffects.containsKey("stroke:str-1"))
        assertTrue(removedStrokeDoc.layerEffects.containsKey("text:txt-1"))
    }

    @Test
    fun psdCustomFileNameAndMetadataExportOptionsValidate() {
        val opts = PhotoExportOptions(
            format = PhotoExportFormat.Psd,
            customFileName = "sunset/2026:final?.png",
            metadataExport = PhotoMetadataExport.CopyrightOnly,
        )
        val resolved = opts.resolvedFileName("fallback")
        assertFalse(resolved.contains('/'))
        assertFalse(resolved.contains(':'))
        assertFalse(resolved.contains('?'))
        assertTrue(resolved.endsWith(".psd"))
        assertNotNull(PhotoExportFormat.entries.firstOrNull { it == PhotoExportFormat.Psd })
    }

    @Test
    fun filmBoundaryTransitionFilterGeneratesIntroAndOutroExpressions() {
        assertEquals(null, buildFilmBoundaryTransitionFilter(3000L, FilmTransition.Cut, 1f, FilmTransition.Cut, 1f))
        assertEquals(null, buildFilmBoundaryTransitionFilter(40L, FilmTransition.Dissolve, 1f, FilmTransition.Dissolve, 1f))
        val flash = requireNotNull(buildFilmBoundaryTransitionFilter(4000L, FilmTransition.FlashWhite, 0.8f, FilmTransition.Dissolve, 1.0f))
        assertTrue(flash.contains("fade=t=in:st=0:d=0.8000:c=white"))
        assertTrue(flash.contains("fade=t=out:st=3.0000:d=1.0000"))
        val clamped = requireNotNull(buildFilmBoundaryTransitionFilter(1000L, FilmTransition.BlurDissolve, 2.0f, FilmTransition.LightLeak, 2.0f))
        assertTrue(clamped.contains("boxblur="))
        assertTrue(clamped.contains("eq=brightness="))
        assertTrue(clamped.contains("0.4500"))
    }

    @Test
    fun photoMetadataXmpGpsPacketAndMergeRoundtrip() {
        val meta = PhotoMetadata(
            title = "夕景",
            caption = "海辺のテスト",
            copyright = "Essential",
            keywords = listOf("sea", "sunset"),
            latitude = 35.681236,
            longitude = 139.767125,
            locationName = "東京駅",
        )
        val packet = PhotoMetadataXmp.packet(meta)
        val restored = requireNotNull(PhotoMetadataXmp.parse(packet))
        assertEquals(meta.title, restored.title)
        assertEquals(meta.locationName, restored.locationName)
        assertEquals(35.681236, restored.latitude ?: 0.0, 0.0001)
        assertEquals(139.767125, restored.longitude ?: 0.0, 0.0001)

        val fallback = PhotoMetadata(latitude = 34.0, longitude = 135.0, locationName = "関西")
        val partialPacket = PhotoMetadataXmp.packet(PhotoMetadata(title = "無位置"))
        val merged = requireNotNull(PhotoMetadataXmp.fromXmpOrFallback(partialPacket, fallback))
        assertEquals(34.0, merged.latitude ?: 0.0, 0.0001)
        assertEquals("関西", merged.locationName)
    }

    @Test
    fun photoLayersEffectiveVisibilityOpacityAndMergeLimitsWork() {
        val group = PhotoLayerGroup(id = "g1", name = "フォルダ", visible = false, opacity = 0.5f)
        val visibleGroup = PhotoLayerGroup(id = "g2", name = "表示フォルダ", visible = true, opacity = 0.5f)
        val txt = PhotoText(id = "t1", text = "A", opacity = 0.8f)
        val stroke = PhotoStroke(id = "s1", points = listOf(PhotoPoint(0.2f, 0.2f)), width = 0.02f, color = -1, erase = false)
        val adj = PhotoAdjustmentLayer(id = "a1")
        val doc = PhotoDocument(
            groups = listOf(group, visibleGroup),
            texts = listOf(txt),
            strokes = listOf(stroke),
            adjustmentLayers = listOf(adj),
            parentGroups = mapOf("text:t1" to "group:g1", "stroke:s1" to "group:g2"),
            layerOrder = listOf("group:g1", "text:t1", "group:g2", "stroke:s1", "adjustment:a1"),
            lockedLayers = setOf("stroke:s1"),
        )
        val textLayer = doc.layers().first { it.key == "text:t1" }
        val strokeLayer = doc.layers().first { it.key == "stroke:s1" }
        assertFalse("非表示グループ配下は非表示", doc.isEffectiveLayerVisible(textLayer))
        assertTrue("表示グループ配下は表示", doc.isEffectiveLayerVisible(strokeLayer))
        assertEquals(0.4f, doc.effectiveLayerOpacity(textLayer), 0.001f)
        assertTrue(doc.hasLockedDescendant("group:g2"))
        assertFalse(doc.hasLockedDescendant("group:g1"))
        assertEquals(1, doc.imageCountAfterReplacing(setOf("text:t1", "stroke:s1")))
    }

    @Test
    fun resolveStableSequenceSlotsPreservesActiveSlotAcrossClipReorder() {
        val initial = resolveStableSequenceSlots(emptyMap(), "clip-1", "clip-2")
        assertEquals(0, initial["clip-1"])
        assertEquals(1, initial["clip-2"])

        // 2/2 選択中（「clip-2」がスロット 1）のまま 1/2 の位置へ移動してもスロット番号は 1 のまま保持される。
        val selectingSecond = resolveStableSequenceSlots(initial, "clip-2", "clip-1")
        assertEquals(1, selectingSecond["clip-2"])
        assertEquals(0, selectingSecond["clip-1"])

        val afterReorderToFirst = resolveStableSequenceSlots(selectingSecond, "clip-2", "clip-1")
        assertEquals(1, afterReorderToFirst["clip-2"])
        assertEquals(0, afterReorderToFirst["clip-1"])
    }

    @Test
    fun buildFastEditFilterIncludesVideoColorMixerAndGradingFilters() {
        val neutral = FastEditSettings()
        assertNull(filmColorMixerFilter(neutral.mixer))
        val mixedBands = neutral.mixer.bands.mapIndexed { index, band ->
            if (index == 0) PhotoColorBand(hue = 0.5f, saturation = 0.25f, luminance = -0.1f) else band
        }
        val settings = neutral.copy(mixer = PhotoColorMixer(mixedBands))
        val filter = filmColorMixerFilter(settings.mixer)
        assertNotNull(filter)
        assertTrue(filter!!.contains("geq="))
        val fullFilter = buildFastEditFilter(settings, isVideo = true)
        assertTrue(fullFilter.contains("geq="))
    }
}
