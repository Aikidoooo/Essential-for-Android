package jp.essential.app.feature.fastedit

internal enum class PhotoAdjustmentCopyGroup(val label: String) {
    Light("ライト"),
    Color("カラー"),
    Curve("カーブ"),
    Mixer("ミキサー"),
    Grading("グレーディング"),
    Effects("効果"),
    Details("ディテール"),
    Optics("レンズ補正")
}

internal data class PhotoAdjustmentClipboard(
    val adjustments: PhotoAdjustments,
    val optics: PhotoOptics,
    val groups: Set<PhotoAdjustmentCopyGroup>
) {
    init {
        require(groups.isNotEmpty())
    }

    val sourceDocument: PhotoDocument
        get() = PhotoDocument(all = adjustments, optics = optics)
}

internal object PhotoAdjustmentCopy {
    val allGroups = PhotoAdjustmentCopyGroup.entries.toSet()
    val defaultGroups = allGroups - PhotoAdjustmentCopyGroup.Optics

    fun modifiedGroups(document: PhotoDocument): Set<PhotoAdjustmentCopyGroup> = buildSet {
        val value = document.all
        if (value.brightness != 0f || value.contrast != 1f || value.automatic || value.enhanced ||
            value.exposure != 0f || value.highlights != 0f || value.shadows != 0f ||
            value.whites != 0f || value.blacks != 0f
        ) add(PhotoAdjustmentCopyGroup.Light)
        if (value.saturation != 1f || value.temperature != 0f || value.tint != 0f ||
            value.vibrance != 0f || value.filter != PhotoFilter.Original
        ) add(PhotoAdjustmentCopyGroup.Color)
        if (!value.curves.isIdentity) add(PhotoAdjustmentCopyGroup.Curve)
        if (!value.mixer.isIdentity) add(PhotoAdjustmentCopyGroup.Mixer)
        if (!value.grading.isIdentity) add(PhotoAdjustmentCopyGroup.Grading)
        if (value.grain != 0f || value.effects != PhotoEffects()) add(PhotoAdjustmentCopyGroup.Effects)
        if (value.details != PhotoDetailSettings()) add(PhotoAdjustmentCopyGroup.Details)
        if (!document.optics.isIdentity) add(PhotoAdjustmentCopyGroup.Optics)
    }

    fun apply(
        destination: PhotoDocument,
        clipboard: PhotoAdjustmentClipboard,
        groups: Set<PhotoAdjustmentCopyGroup>
    ): PhotoDocument {
        require(groups.all { it in clipboard.groups })
        val source = clipboard.adjustments
        var target = destination.all
        if (PhotoAdjustmentCopyGroup.Light in groups) {
            target = target.copy(
                brightness = source.brightness,
                contrast = source.contrast,
                automatic = source.automatic,
                enhanced = source.enhanced,
                exposure = source.exposure,
                highlights = source.highlights,
                shadows = source.shadows,
                whites = source.whites,
                blacks = source.blacks
            )
        }
        if (PhotoAdjustmentCopyGroup.Color in groups) {
            target = target.copy(
                saturation = source.saturation,
                filter = source.filter,
                temperature = source.temperature,
                tint = source.tint,
                vibrance = source.vibrance
            )
        }
        if (PhotoAdjustmentCopyGroup.Curve in groups) target = target.copy(curves = source.curves)
        if (PhotoAdjustmentCopyGroup.Mixer in groups) target = target.copy(mixer = source.mixer)
        if (PhotoAdjustmentCopyGroup.Grading in groups) target = target.copy(grading = source.grading)
        if (PhotoAdjustmentCopyGroup.Effects in groups) {
            target = target.copy(grain = source.grain, effects = source.effects)
        }
        if (PhotoAdjustmentCopyGroup.Details in groups) target = target.copy(details = source.details)
        return destination.copy(
            all = target,
            optics = if (PhotoAdjustmentCopyGroup.Optics in groups) clipboard.optics else destination.optics
        )
    }
}
