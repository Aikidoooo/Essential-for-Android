package jp.essential.app

import android.app.Activity
import android.app.ActivityManager
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.roundToInt
import android.os.Build
import androidx.annotation.AnyRes
import androidx.annotation.DrawableRes

/** レベルや期間限定QRで解放する背景の設定。 */
internal data class AppIconOption(
    val id: String,
    val label: String,
    val description: String,
    val backgroundStart: Int,
    val backgroundEnd: Int,
    val unlockLevel: Int,
) {
    /** 各背景の色相を保ち、表示モードに合わせた背景の明るさを返す。 */
    fun backgroundColors(dark: Boolean): IntArray {
        if (id == "default" && !dark) return intArrayOf(0xFFF5F7FC.toInt(), 0xFFE8EEF7.toInt())
        if (id == "default" && dark) return intArrayOf(0xFF000000.toInt(), 0xFF000000.toInt())
        val base = if (dark) 0xFF000000.toInt() else 0xFFF4F7FC.toInt()
        val intensity = if (dark) 0.32f else 0.22f
        val fullGradient = id in setOf("mint", "sunset", "violet", "forest", "ocean", "ruby", "sky", "rose")
        // 八つの人物テーマは全画面で濃淡が分かるよう、始点と終点の強度を分ける。
        val startIntensity = if (fullGradient) { if (dark) .48f else .54f } else intensity
        val endIntensity = if (fullGradient) { if (dark) .10f else .30f } else intensity
        val highlight = if (fullGradient && dark) androidx.core.graphics.ColorUtils.setAlphaComponent(androidx.core.graphics.ColorUtils.blendARGB(backgroundStart, android.graphics.Color.WHITE, .04f), 255) else backgroundStart
        var adjustedIntensity = startIntensity
        var startColor = androidx.core.graphics.ColorUtils.setAlphaComponent(androidx.core.graphics.ColorUtils.blendARGB(base, highlight, adjustedIntensity), 255)
        // 明るいテーマでも白文字の読みやすさを確保し、濃淡は深い終点色で強調する。
        if (fullGradient && dark) {
            while (adjustedIntensity > .10f && androidx.core.graphics.ColorUtils.calculateContrast(android.graphics.Color.WHITE, startColor) < 4.8) {
                adjustedIntensity -= .01f
                startColor = androidx.core.graphics.ColorUtils.setAlphaComponent(androidx.core.graphics.ColorUtils.blendARGB(base, highlight, adjustedIntensity), 255)
            }
        }
        return intArrayOf(
            startColor,
            androidx.core.graphics.ColorUtils.setAlphaComponent(androidx.core.graphics.ColorUtils.blendARGB(base, backgroundEnd, endIntensity), 255),
        )
    }
}

/** ユーザーが設定画面で明示的に選択できるアプリアイコン種別。表示テーマ（ライト／ダーク）とは独立して保持する。 */
internal enum class AppLauncherIcon(
    val id: String,
    val label: String,
    val aliasName: String,
    @DrawableRes val previewDrawableRes: Int,
    @AnyRes val mipmapRes: Int,
) {
    Light(
        id = "light",
        label = "ライト",
        aliasName = ".LightLauncher",
        previewDrawableRes = R.drawable.essential_icon,
        mipmapRes = R.mipmap.ic_essential_app,
    ),
    Dark(
        id = "dark",
        label = "ダーク",
        aliasName = ".DarkLauncher",
        previewDrawableRes = R.drawable.essential_icon_dark,
        mipmapRes = R.mipmap.ic_essential_app_dark,
    ),
    ;

    companion object {
        fun fromId(id: String?): AppLauncherIcon? = entries.firstOrNull { it.id == id }
    }
}

internal object AppIconManager {
    private const val PREFERENCES = "appearance"
    private const val SELECTED_ICON_KEY = "app_icon_style"
    private const val SELECTED_LAUNCHER_ICON_KEY = "launcher_icon_style"
    private const val LAUNCHER_COMPONENT_NAMESPACE = "jp.essential.app"
    private val retiredLauncherLevels = listOf(16, 20, 25, 30, 35, 40, 50, 55, 60)

    val options: List<AppIconOption> = listOf(
        AppIconOption(
            id = "default",
            label = "Essential Default",
            description = "標準背景",
            backgroundStart = 0xFF53545C.toInt(),
            backgroundEnd = 0xFF090A0E.toInt(),
            unlockLevel = 0,
        ),
        rewardOption("mint", "Anemo Essential", "LV16報酬・アネモ", 16, 0xFFDDFCF5.toInt(), 0xFF00AF91.toInt()),
        rewardOption("sunset", "Geo Essential", "LV20報酬・ジオ", 20, 0xFFFFE83C.toInt(), 0xFFFF6507.toInt()),
        rewardOption("violet", "Electro Essential", "LV25報酬・エレクトロ", 25, 0xFFC45AFF.toInt(), 0xFF3000B9.toInt()),
        rewardOption("forest", "Dendro Essential", "LV30報酬・デンドロ", 30, 0xFFB2F42B.toInt(), 0xFF00732E.toInt()),
        rewardOption("ocean", "Hydro Essential", "LV35報酬・ハイドロ", 35, 0xFF2ABEFF.toInt(), 0xFF0814BC.toInt()),
        rewardOption("ruby", "Pyro Essential", "LV40報酬・パイロ", 40, 0xFFECE9F0.toInt(), 0xFFD00021.toInt()),
        rewardOption("sky", "Lunar Essential", "LV50報酬・ルナ", 50, 0xFF858DDD.toInt(), 0xFFDCE6FC.toInt()),
        rewardOption("rose", "Cryo Essential", "LV55報酬・クライオ", 55, 0xFFE3F8FF.toInt(), 0xFF009DFF.toInt()),
        rewardOption("reference", "Ruler of Death", "LV60報酬・死の執政", 60, 0xFFFFF0F7.toInt(), 0xFFFF28AB.toInt()),
        rewardOption("custom_media", "カスタム背景", "LV70報酬・画像 / GIF / 動画", 70, 0xFF282E3D.toInt(), 0xFF0E1017.toInt()),
    )

    val defaultBackground: AppIconOption = options.first()
    val supportedDesignIds = options.map { it.id }.toSet() + setOf("default_light", "default_dark")

    fun optionForId(id: String?): AppIconOption = options.firstOrNull { it.id == id } ?: defaultBackground

    fun permanentlyAvailable(context: Context, option: AppIconOption): Boolean = option.unlockLevel == 0 ||
        jp.essential.app.profile.calculateAppLevel(jp.essential.app.profile.AppProgressStore(context).loadXp()).level >= option.unlockLevel

    fun available(context: Context, option: AppIconOption): Boolean = permanentlyAvailable(context, option) ||
        jp.essential.app.design.AppDesignAccessStore(context).activeUntil(option.id) != null

    fun load(context: Context): AppIconOption {
        val preferences = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
        val saved = preferences.getString(SELECTED_ICON_KEY, null)
        val selected = optionForId(saved)
        if (saved != null && available(context, selected)) return selected
        val fallback = optionForId(preferences.getString("app_design_normal", null))
        if (preferences.contains("app_design_normal") && permanentlyAvailable(context, fallback)) return fallback
        return defaultBackground
    }

    fun save(context: Context, option: AppIconOption) {
        val preferences = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
        val editor = preferences.edit()
        if (permanentlyAvailable(context, option)) editor.putString("app_design_normal", option.id)
        else if (!preferences.contains("app_design_normal")) {
            // 最初の期間限定選択でも、直前の通常デザインを失わない。
            editor.putString("app_design_normal", load(context).id)
        }
        editor.putString(SELECTED_ICON_KEY, option.id).apply()
    }

    fun apply(context: Context, requested: AppIconOption) {
        save(context, if (available(context, requested)) requested else load(context))
    }

    private val taskIconCache = ConcurrentHashMap<Pair<Int, Int>, Bitmap>()

    /** 保存されたアプリアイコン設定を読み込む。未保存時は初回のみ現在のテーマ設定から引き継ぐ。 */
    fun loadLauncherIcon(context: Context): AppLauncherIcon {
        val preferences = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
        AppLauncherIcon.fromId(preferences.getString(SELECTED_LAUNCHER_ICON_KEY, null))?.let { return it }
        val fallback = if (preferences.getBoolean("dark_theme", false)) AppLauncherIcon.Dark else AppLauncherIcon.Light
        return fallback
    }

    /** アプリアイコン設定を永続化する。表示テーマ（ライト／ダーク）は変更しない。 */
    fun saveLauncherIcon(context: Context, icon: AppLauncherIcon) {
        context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
            .edit()
            .putString(SELECTED_LAUNCHER_ICON_KEY, icon.id)
            .apply()
    }

    /** 選択済みアプリアイコンに応じたタスクスイッチャー用アイコンのリソースIDを返す。 */
    @DrawableRes
    fun taskDescriptionIconRes(icon: AppLauncherIcon): Int = icon.previewDrawableRes

    /** 表示モードに応じたタスクスイッチャー用アイコンのリソースIDを返す（互換用）。 */
    @DrawableRes
    fun taskDescriptionIconRes(dark: Boolean): Int =
        if (dark) R.drawable.essential_icon_dark else R.drawable.essential_icon

    /** 選択済みアプリアイコンに応じたランチャー用AdaptiveアイコンのリソースIDを返す。 */
    @AnyRes
    fun launcherIconRes(icon: AppLauncherIcon): Int = icon.mipmapRes

    /** 表示モードに応じたランチャー用AdaptiveアイコンのリソースIDを返す（互換用）。 */
    @AnyRes
    fun launcherIconRes(dark: Boolean): Int =
        if (dark) R.mipmap.ic_essential_app_dark else R.mipmap.ic_essential_app

    /**
     * 最近のアプリ一覧に表示するタスクのラベルとアイコンを選択済みアプリアイコンへ同期する。
     * OSやHyperOSのランチャー側キャッシュに残る旧アイコンを回避するため、
     * 現行アプリアイコンから生成したBitmapを直接タスクへ設定する。
     */
    fun applyTaskDescription(activity: Activity, icon: AppLauncherIcon) {
        val label = activity.getString(R.string.app_name)
        val iconRes = taskDescriptionIconRes(icon)
        val targetSize = activity.getSystemService(ActivityManager::class.java)
            ?.launcherLargeIconSize?.coerceIn(96, 256) ?: 192
        val bitmap = taskDescriptionBitmap(activity, iconRes, targetSize)
        val description = when {
            bitmap != null -> {
                @Suppress("DEPRECATION")
                ActivityManager.TaskDescription(label, bitmap)
            }
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU -> {
                ActivityManager.TaskDescription.Builder()
                    .setLabel(label)
                    .setIcon(iconRes)
                    .build()
            }
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.P -> {
                @Suppress("DEPRECATION")
                ActivityManager.TaskDescription(label, iconRes)
            }
            else -> {
                @Suppress("DEPRECATION")
                ActivityManager.TaskDescription(label)
            }
        }
        activity.setTaskDescription(description)
    }

    /** アプリスイッチャー用に縮小・トリミングしたアイコンBitmapをキャッシュ付きで生成する。 */
    private fun taskDescriptionBitmap(context: Context, @DrawableRes iconRes: Int, targetSize: Int): Bitmap? {
        val cacheKey = iconRes to targetSize
        taskIconCache[cacheKey]?.takeIf { !it.isRecycled }?.let { return it }
        val source = BitmapFactory.decodeResource(context.resources, iconRes) ?: return null
        val margin = (source.width * 0.04f).roundToInt().coerceIn(0, source.width / 8)
        val cropSize = (source.width - margin * 2).coerceAtLeast(1)
        val cropped = if (margin > 0 && cropSize < source.width && margin + cropSize <= source.height) {
            Bitmap.createBitmap(source, margin, margin, cropSize, cropSize).also {
                if (it !== source) source.recycle()
            }
        } else {
            source
        }
        val scaled = if (cropped.width == targetSize && cropped.height == targetSize) {
            cropped
        } else {
            Bitmap.createScaledBitmap(cropped, targetSize, targetSize, true).also {
                if (it !== cropped) cropped.recycle()
            }
        }
        taskIconCache[cacheKey] = scaled
        return scaled
    }

    /** 選択されたアプリアイコンをランチャーへ反映し、旧報酬用ランチャーを無効化する。表示テーマには依存しない。 */
    fun syncLauncherAppearance(context: Context, icon: AppLauncherIcon) {
        val manager = context.packageManager
        val targetAlias = icon.aliasName
        val target = ComponentName(context, launcherClassName(targetAlias))
        val aliases = listOf(".LightLauncher", ".DarkLauncher") +
            retiredLauncherLevels.map { ".RewardLv${it}Launcher" }
        val settings = aliases.mapNotNull { alias ->
            val component = ComponentName(context, launcherClassName(alias))
            val current = manager.getComponentEnabledSetting(component)
            val enabled = current == PackageManager.COMPONENT_ENABLED_STATE_ENABLED ||
                (current == PackageManager.COMPONENT_ENABLED_STATE_DEFAULT && alias == ".LightLauncher")
            val shouldEnable = component == target
            if (enabled == shouldEnable) return@mapNotNull null
            val state = if (shouldEnable) PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                else PackageManager.COMPONENT_ENABLED_STATE_DISABLED
            component to state
        }
        if (settings.isEmpty()) return
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            manager.setComponentEnabledSettings(
                settings.map { (component, state) ->
                    PackageManager.ComponentEnabledSetting(component, state, PackageManager.DONT_KILL_APP)
                },
            )
        } else {
            // 古いAndroidでは、新しい入口を有効化してから旧入口を無効化する。
            settings.sortedBy { (component, _) -> component != target }.forEach { (component, state) ->
                manager.setComponentEnabledSetting(component, state, PackageManager.DONT_KILL_APP)
            }
        }
    }

    /** Manifestへ登録したランチャー別名の完全修飾名を返す。 */
    internal fun launcherClassName(aliasName: String): String {
        require(aliasName.startsWith('.')) { "ランチャー別名はピリオドから始める必要があります" }
        return LAUNCHER_COMPONENT_NAMESPACE + aliasName
    }

    private fun rewardOption(
        id: String,
        label: String,
        description: String,
        unlockLevel: Int,
        backgroundStart: Int,
        backgroundEnd: Int,
    ) = AppIconOption(id, label, description, backgroundStart, backgroundEnd, unlockLevel)
}
