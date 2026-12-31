package com.music.bitchord

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager

/**
 * Octva home-screen icon choices. Each entry maps to an `<activity-alias>` in
 * `AndroidManifest.xml`; exactly one is enabled at a time.
 *
 * Every styled icon ships in Samsung (One UI squircle), Pixel (circle), and
 * iOS (rounded square) shapes inside the central 72/108dp adaptive safe zone.
 * Blueprint variants are restricted to developer (`dev` / debug) builds.
 */
enum class AppIcon(
    val alias: String,
    val iconRes: Int,
    val labelRes: Int,
    val previewRes: Int? = null,
    val devOnly: Boolean = false,
) {
    Default("LauncherDefault", R.mipmap.ic_launcher, R.string.octva_icon_octva_light),
    MonoDark("LauncherOctvaMonoDark", R.mipmap.ic_octva_mono_dark, R.string.octva_icon_octva_dark),
    MonoLight("LauncherOctvaMonoLight", R.mipmap.ic_octva_mono_light, R.string.octva_icon_octva_light, devOnly = true),

    // Samsung (One UI squircle)
    SamsungMonoDark("LauncherOctvaSamsungMonoDark", R.mipmap.ic_octva_samsung_mono_dark, R.string.octva_icon_samsung_dark, R.mipmap.ic_octva_samsung_mono_dark_fg),
    SamsungMonoLight("LauncherOctvaSamsungMonoLight", R.mipmap.ic_octva_samsung_mono_light, R.string.octva_icon_samsung_light, R.mipmap.ic_octva_samsung_mono_light_fg),
    SamsungIndigo("LauncherOctvaSamsungIndigo", R.mipmap.ic_octva_samsung_indigo, R.string.octva_icon_samsung_indigo, R.mipmap.ic_octva_samsung_indigo_fg),
    SamsungGlassLight("LauncherOctvaSamsungGlassLight", R.mipmap.ic_octva_samsung_glass_light, R.string.octva_icon_samsung_glass_light, R.mipmap.ic_octva_samsung_glass_light_fg),
    SamsungGlassDark("LauncherOctvaSamsungGlassDark", R.mipmap.ic_octva_samsung_glass_dark, R.string.octva_icon_samsung_glass_dark, R.mipmap.ic_octva_samsung_glass_dark_fg),
    SamsungPixelArt("LauncherOctvaSamsungPixelArt", R.mipmap.ic_octva_samsung_pixel_art, R.string.octva_icon_samsung_8bit, R.mipmap.ic_octva_samsung_pixel_art_fg),
    SamsungTerminal("LauncherOctvaSamsungTerminal", R.mipmap.ic_octva_samsung_terminal, R.string.octva_icon_samsung_terminal, R.mipmap.ic_octva_samsung_terminal_fg),
    SamsungCd("LauncherOctvaSamsungCd", R.mipmap.ic_octva_samsung_cd, R.string.octva_icon_samsung_cd, R.mipmap.ic_octva_samsung_cd_fg),
    SamsungCassette("LauncherOctvaSamsungCassette", R.mipmap.ic_octva_samsung_cassette, R.string.octva_icon_samsung_cassette, R.mipmap.ic_octva_samsung_cassette_fg),
    SamsungBlueprint("LauncherOctvaSamsungBlueprint", R.mipmap.ic_octva_samsung_blueprint, R.string.octva_icon_samsung_blueprint, R.mipmap.ic_octva_samsung_blueprint_fg, devOnly = true),

    // Pixel (Circle)
    PixelMonoDark("LauncherOctvaPixelMonoDark", R.mipmap.ic_octva_pixel_mono_dark, R.string.octva_icon_pixel_dark, R.mipmap.ic_octva_pixel_mono_dark_fg),
    PixelMonoLight("LauncherOctvaPixelMonoLight", R.mipmap.ic_octva_pixel_mono_light, R.string.octva_icon_pixel_light, R.mipmap.ic_octva_pixel_mono_light_fg),
    PixelIndigo("LauncherOctvaPixelIndigo", R.mipmap.ic_octva_pixel_indigo, R.string.octva_icon_pixel_indigo, R.mipmap.ic_octva_pixel_indigo_fg),
    PixelGlassLight("LauncherOctvaPixelGlassLight", R.mipmap.ic_octva_pixel_glass_light, R.string.octva_icon_pixel_glass_light, R.mipmap.ic_octva_pixel_glass_light_fg),
    PixelGlassDark("LauncherOctvaPixelGlassDark", R.mipmap.ic_octva_pixel_glass_dark, R.string.octva_icon_pixel_glass_dark, R.mipmap.ic_octva_pixel_glass_dark_fg),
    PixelPixelArt("LauncherOctvaPixelPixelArt", R.mipmap.ic_octva_pixel_pixel_art, R.string.octva_icon_pixel_8bit, R.mipmap.ic_octva_pixel_pixel_art_fg),
    PixelTerminal("LauncherOctvaPixelTerminal", R.mipmap.ic_octva_pixel_terminal, R.string.octva_icon_pixel_terminal, R.mipmap.ic_octva_pixel_terminal_fg),
    PixelCd("LauncherOctvaPixelCd", R.mipmap.ic_octva_pixel_cd, R.string.octva_icon_pixel_cd, R.mipmap.ic_octva_pixel_cd_fg),
    PixelCassette("LauncherOctvaPixelCassette", R.mipmap.ic_octva_pixel_cassette, R.string.octva_icon_pixel_cassette, R.mipmap.ic_octva_pixel_cassette_fg),
    PixelBlueprint("LauncherOctvaPixelBlueprint", R.mipmap.ic_octva_pixel_blueprint, R.string.octva_icon_pixel_blueprint, R.mipmap.ic_octva_pixel_blueprint_fg, devOnly = true),

    // iOS (Rounded square)
    IosMonoDark("LauncherOctvaIosMonoDark", R.mipmap.ic_octva_ios_mono_dark, R.string.octva_icon_ios_dark, R.mipmap.ic_octva_ios_mono_dark_fg),
    IosMonoLight("LauncherOctvaIosMonoLight", R.mipmap.ic_octva_ios_mono_light, R.string.octva_icon_ios_light, R.mipmap.ic_octva_ios_mono_light_fg),
    IosIndigo("LauncherOctvaIosIndigo", R.mipmap.ic_octva_ios_indigo, R.string.octva_icon_ios_indigo, R.mipmap.ic_octva_ios_indigo_fg),
    IosGlassLight("LauncherOctvaIosGlassLight", R.mipmap.ic_octva_ios_glass_light, R.string.octva_icon_ios_glass_light, R.mipmap.ic_octva_ios_glass_light_fg),
    IosGlassDark("LauncherOctvaIosGlassDark", R.mipmap.ic_octva_ios_glass_dark, R.string.octva_icon_ios_glass_dark, R.mipmap.ic_octva_ios_glass_dark_fg),
    IosPixelArt("LauncherOctvaIosPixelArt", R.mipmap.ic_octva_ios_pixel_art, R.string.octva_icon_ios_8bit, R.mipmap.ic_octva_ios_pixel_art_fg),
    IosTerminal("LauncherOctvaIosTerminal", R.mipmap.ic_octva_ios_terminal, R.string.octva_icon_ios_terminal, R.mipmap.ic_octva_ios_terminal_fg),
    IosCd("LauncherOctvaIosCd", R.mipmap.ic_octva_ios_cd, R.string.octva_icon_ios_cd, R.mipmap.ic_octva_ios_cd_fg),
    IosCassette("LauncherOctvaIosCassette", R.mipmap.ic_octva_ios_cassette, R.string.octva_icon_ios_cassette, R.mipmap.ic_octva_ios_cassette_fg),
    IosBlueprint("LauncherOctvaIosBlueprint", R.mipmap.ic_octva_ios_blueprint, R.string.octva_icon_ios_blueprint, R.mipmap.ic_octva_ios_blueprint_fg, devOnly = true),
    ;

    private fun component(context: Context) =
        ComponentName(context.packageName, "com.music.bitchord.$alias")

    companion object {
        fun available(): List<AppIcon> {
            val isDevFlavor = BuildConfig.FLAVOR == "dev"
            val isDev = BuildConfig.DEBUG || isDevFlavor
            return entries.filter { icon ->
                when {
                    icon == MonoLight -> isDevFlavor
                    icon.devOnly -> isDev
                    else -> true
                }
            }
        }

        fun current(context: Context): AppIcon {
            val pm = context.packageManager
            return entries.firstOrNull {
                pm.getComponentEnabledSetting(it.component(context)) ==
                    PackageManager.COMPONENT_ENABLED_STATE_ENABLED
            } ?: Default
        }

        /** Enables [icon] before disabling the rest so there is never a moment with no launcher entry. */
        fun apply(context: Context, icon: AppIcon) {
            val pm = context.packageManager
            pm.setComponentEnabledSetting(
                icon.component(context),
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                PackageManager.DONT_KILL_APP,
            )
            entries.filter { it != icon }.forEach {
                pm.setComponentEnabledSetting(
                    it.component(context),
                    PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                    PackageManager.DONT_KILL_APP,
                )
            }
        }
    }
}
