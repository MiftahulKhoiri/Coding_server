package id.codingserver.android.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.sp

val Mono = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 13.sp)
val OkGreen = Color(0xFF43A047)
val WarnAmber = Color(0xFFFFA000)
val ErrRed = Color(0xFFE53935)

/** Mode terang/gelap aplikasi. */
enum class ThemeMode(val key: String, val label: String) {
    SYSTEM("system", "Ikuti sistem"), DARK("dark", "Gelap"), LIGHT("light", "Terang");
    companion object { fun fromKey(k: String?) = entries.firstOrNull { it.key == k } ?: DARK }
}

/**
 * Palet warna aksen. Warna untuk mode gelap dibuat lebih terang (kontras di latar gelap),
 * warna mode terang lebih pekat (kontras di latar putih).
 */
enum class AccentPalette(
    val key: String,
    val label: String,
    val darkPrimary: Color, val darkSecondary: Color, val darkTertiary: Color,
    val lightPrimary: Color, val lightSecondary: Color, val lightTertiary: Color,
) {
    BLUE("blue", "Biru", Color(0xFF64B5F6), Color(0xFF80CBC4), Color(0xFFFFB74D), Color(0xFF1565C0), Color(0xFF00897B), Color(0xFFEF6C00)),
    TEAL("teal", "Teal", Color(0xFF4DD0E1), Color(0xFF80CBC4), Color(0xFFFFD54F), Color(0xFF00838F), Color(0xFF00695C), Color(0xFFF9A825)),
    GREEN("green", "Hijau", Color(0xFF81C784), Color(0xFFAED581), Color(0xFF4FC3F7), Color(0xFF2E7D32), Color(0xFF558B2F), Color(0xFF0277BD)),
    PURPLE("purple", "Ungu", Color(0xFFB39DDB), Color(0xFFF48FB1), Color(0xFF80DEEA), Color(0xFF5E35B1), Color(0xFFAD1457), Color(0xFF00838F)),
    INDIGO("indigo", "Nila", Color(0xFF9FA8DA), Color(0xFF90CAF9), Color(0xFFFFCC80), Color(0xFF3949AB), Color(0xFF1E88E5), Color(0xFFE65100)),
    ORANGE("orange", "Oranye", Color(0xFFFFB74D), Color(0xFFFFD54F), Color(0xFF81D4FA), Color(0xFFE65100), Color(0xFFF57F17), Color(0xFF0277BD)),
    RED("red", "Merah", Color(0xFFEF9A9A), Color(0xFFFFAB91), Color(0xFF90CAF9), Color(0xFFC62828), Color(0xFFD84315), Color(0xFF1565C0)),
    PINK("pink", "Merah muda", Color(0xFFF48FB1), Color(0xFFCE93D8), Color(0xFF80CBC4), Color(0xFFC2185B), Color(0xFF8E24AA), Color(0xFF00897B)),
    AMBER("amber", "Kuning", Color(0xFFFFE082), Color(0xFFFFCC80), Color(0xFF80DEEA), Color(0xFFFF8F00), Color(0xFFEF6C00), Color(0xFF00838F)),
    GRAY("gray", "Abu-abu", Color(0xFFB0BEC5), Color(0xFF90A4AE), Color(0xFFFFCC80), Color(0xFF455A64), Color(0xFF607D8B), Color(0xFFE65100)),
    /** Material You: warna diambil dari wallpaper HP (Android 12+), selain itu jatuh ke Biru. */
    DYNAMIC("dynamic", "Dinamis", Color(0xFF64B5F6), Color(0xFF80CBC4), Color(0xFFFFB74D), Color(0xFF1565C0), Color(0xFF00897B), Color(0xFFEF6C00));

    companion object {
        fun fromKey(k: String?) = entries.firstOrNull { it.key == k } ?: BLUE
        val dynamicSupported get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    }
}

/**
 * Warna latar & permukaan (kartu, menu, dialog) aplikasi — terpisah dari warna aksen.
 * [TINTED] diturunkan dari warna aksen yang dipilih; [NEUTRAL] = abu-abu/putih bawaan.
 */
enum class BackgroundTone(
    val key: String, val label: String,
    val darkBg: Color, val darkSurface: Color, val lightBg: Color, val lightSurface: Color,
) {
    NEUTRAL("neutral", "Netral", Color(0xFF121212), Color(0xFF1B1B1F), Color(0xFFFFFBFE), Color(0xFFFFFBFE)),
    TINTED("tinted", "Ikut aksen", Color(0xFF121212), Color(0xFF1B1B1F), Color(0xFFFFFFFF), Color(0xFFFFFFFF)),
    NAVY("navy", "Biru malam", Color(0xFF0B1622), Color(0xFF13233A), Color(0xFFEAF2FB), Color(0xFFF5F9FE)),
    FOREST("forest", "Hijau hutan", Color(0xFF0C1A12), Color(0xFF15291D), Color(0xFFEAF4EC), Color(0xFFF5FAF6)),
    PLUM("plum", "Ungu anggur", Color(0xFF1A1020), Color(0xFF281A31), Color(0xFFF3ECF7), Color(0xFFFAF6FC)),
    SEPIA("sepia", "Sepia", Color(0xFF1C1813), Color(0xFF29231B), Color(0xFFF4ECDD), Color(0xFFFBF6EC)),
    SLATE("slate", "Abu batu", Color(0xFF15181C), Color(0xFF21262C), Color(0xFFE9EDF0), Color(0xFFF4F6F8));

    companion object { fun fromKey(k: String?) = entries.firstOrNull { it.key == k } ?: NEUTRAL }
}

/**
 * Warna ikon menu beranda, dock & panel cepat. [COLORFUL] = warna tetap per kelompok menu;
 * [THEMED] = ikut palet aksen (gaya "themed icons" Android 13, termasuk Dinamis).
 */
enum class MenuIconStyle(val key: String, val label: String) {
    COLORFUL("colorful", "Warna-warni"), THEMED("themed", "Ikut tema");
    companion object { fun fromKey(k: String?) = entries.firstOrNull { it.key == k } ?: COLORFUL }
}

/** Preferensi tampilan aplikasi (disimpan di DataStore). */
data class AppTheme(
    val mode: ThemeMode = ThemeMode.DARK,
    val accent: AccentPalette = AccentPalette.BLUE,
    /** Latar hitam pekat di mode gelap — hemat baterai di layar AMOLED. */
    val amoled: Boolean = false,
    val background: BackgroundTone = BackgroundTone.NEUTRAL,
    /** Jenis huruf tampilan aplikasi (lihat AppFonts). */
    val font: String = "default",
    /** Skala ukuran teks aplikasi (dikalikan dengan ukuran huruf sistem). */
    val textScale: Float = 1.0f,
    /** Warna ikon menu beranda (lihat [MenuIconStyle]). */
    val menuIcons: MenuIconStyle = MenuIconStyle.COLORFUL,
    /** Gaya animasi berpikir layar Live (lihat [ThinkStyle]). */
    val thinkStyle: ThinkStyle = ThinkStyle.AUTO,
    /** Kapan gaya berganti bila [thinkStyle] = AUTO. */
    val thinkRotate: ThinkRotate = ThinkRotate.PER_TASK,
)

/** Huruf tampilan aplikasi (res/font, lisensi SIL OFL). id -> nama tampilan. */
val AppFonts = linkedMapOf("default" to "Bawaan (Roboto)", "inter" to "Inter", "poppins" to "Poppins",
                           "nunito" to "Nunito", "open_sans" to "Open Sans", "lato" to "Lato", "serif" to "Serif")
val AppTextScales = listOf(0.85f to "Kecil", 1.0f to "Normal", 1.15f to "Besar", 1.3f to "Sangat besar")

fun appFontFamily(key: String): androidx.compose.ui.text.font.FontFamily {
    fun f(r: Int, w: androidx.compose.ui.text.font.FontWeight) = androidx.compose.ui.text.font.Font(r, w)
    val W = androidx.compose.ui.text.font.FontWeight
    return when (key) {
        "inter" -> androidx.compose.ui.text.font.FontFamily(f(id.codingserver.android.R.font.inter_regular, W.Normal), f(id.codingserver.android.R.font.inter_medium, W.Medium), f(id.codingserver.android.R.font.inter_bold, W.Bold))
        "poppins" -> androidx.compose.ui.text.font.FontFamily(f(id.codingserver.android.R.font.poppins_regular, W.Normal), f(id.codingserver.android.R.font.poppins_medium, W.Medium), f(id.codingserver.android.R.font.poppins_bold, W.Bold))
        "nunito" -> androidx.compose.ui.text.font.FontFamily(f(id.codingserver.android.R.font.nunito_regular, W.Normal), f(id.codingserver.android.R.font.nunito_medium, W.Medium), f(id.codingserver.android.R.font.nunito_bold, W.Bold))
        "open_sans" -> androidx.compose.ui.text.font.FontFamily(f(id.codingserver.android.R.font.open_sans_regular, W.Normal), f(id.codingserver.android.R.font.open_sans_medium, W.Medium), f(id.codingserver.android.R.font.open_sans_bold, W.Bold))
        "lato" -> androidx.compose.ui.text.font.FontFamily(f(id.codingserver.android.R.font.lato_regular, W.Normal), f(id.codingserver.android.R.font.lato_regular, W.Medium), f(id.codingserver.android.R.font.lato_bold, W.Bold))
        "serif" -> androidx.compose.ui.text.font.FontFamily.Serif
        else -> androidx.compose.ui.text.font.FontFamily.Default
    }
}

/** Typography Material 3 dengan jenis huruf pilihan pada semua gaya teks. */
fun typographyFor(key: String): Typography {
    val t = Typography()
    if (key == "default") return t
    val ff = appFontFamily(key)
    return Typography(
        displayLarge = t.displayLarge.copy(fontFamily = ff), displayMedium = t.displayMedium.copy(fontFamily = ff),
        displaySmall = t.displaySmall.copy(fontFamily = ff), headlineLarge = t.headlineLarge.copy(fontFamily = ff),
        headlineMedium = t.headlineMedium.copy(fontFamily = ff), headlineSmall = t.headlineSmall.copy(fontFamily = ff),
        titleLarge = t.titleLarge.copy(fontFamily = ff), titleMedium = t.titleMedium.copy(fontFamily = ff),
        titleSmall = t.titleSmall.copy(fontFamily = ff), bodyLarge = t.bodyLarge.copy(fontFamily = ff),
        bodyMedium = t.bodyMedium.copy(fontFamily = ff), bodySmall = t.bodySmall.copy(fontFamily = ff),
        labelLarge = t.labelLarge.copy(fontFamily = ff), labelMedium = t.labelMedium.copy(fontFamily = ff),
        labelSmall = t.labelSmall.copy(fontFamily = ff),
    )
}

private fun mix(a: Color, b: Color, t: Float) = Color(
    red = a.red + (b.red - a.red) * t, green = a.green + (b.green - a.green) * t,
    blue = a.blue + (b.blue - a.blue) * t, alpha = 1f,
)

/**
 * Terapkan warna latar ke skema: background, surface, dan seluruh tingkat surfaceContainer
 * (dipakai Card, menu, dialog, navigation drawer) supaya seluruh tampilan ikut berubah.
 */
fun applyBackground(s: ColorScheme, tone: BackgroundTone, dark: Boolean, amoled: Boolean, accent: Color): ColorScheme {
    if (tone == BackgroundTone.NEUTRAL && !(dark && amoled)) return s
    var bg = if (dark) tone.darkBg else tone.lightBg
    var surface = if (dark) tone.darkSurface else tone.lightSurface
    if (tone == BackgroundTone.TINTED) {
        bg = mix(bg, accent, if (dark) 0.07f else 0.06f)
        surface = mix(surface, accent, if (dark) 0.11f else 0.04f)
    }
    if (dark && amoled) { bg = Color.Black; surface = mix(Color.Black, surface, 0.45f) }
    // Tingkat container: makin "tinggi" makin terang (gelap) / makin gelap (terang).
    val step = if (dark) Color.White else mix(bg, accent, 0.5f)
    fun lvl(t: Float) = mix(surface, step, t)
    return s.copy(
        background = bg, surface = surface, surfaceDim = if (dark) bg else lvl(0.10f), surfaceBright = lvl(0.08f),
        surfaceContainerLowest = bg, surfaceContainerLow = lvl(0.02f), surfaceContainer = lvl(0.04f),
        surfaceContainerHigh = lvl(0.07f), surfaceContainerHighest = lvl(0.10f),
        surfaceVariant = lvl(if (dark) 0.12f else 0.14f),
    )
}

private fun onColor(c: Color): Color = if (c.luminanceApprox() > 0.5f) Color(0xFF111111) else Color.White
private fun Color.luminanceApprox() = 0.2126f * red + 0.7152f * green + 0.0722f * blue

/** Bangun ColorScheme statis untuk palet (dipakai juga oleh unit test). */
fun colorSchemeFor(accent: AccentPalette, dark: Boolean, amoled: Boolean,
                   background: BackgroundTone = BackgroundTone.NEUTRAL): ColorScheme =
    applyBackground(baseScheme(accent, dark, amoled), background, dark, amoled,
                    if (dark) accent.darkPrimary else accent.lightPrimary)

/** Tingkat permukaan netral (abu-abu tanpa rona) untuk satu mode. */
private class Neutrals(val bg: Color, val surface: Color, val low: Color, val mid: Color, val high: Color, val highest: Color,
                       val on: Color, val onVariant: Color, val outline: Color, val outlineVariant: Color)

private val DarkNeutrals = Neutrals(Color(0xFF121212), Color(0xFF1B1B1F), Color(0xFF191A1D), Color(0xFF1E1F23), Color(0xFF27282D),
    Color(0xFF323439), Color(0xFFE6E7EA), Color(0xFFB9BDC5), Color(0xFF8A8F98), Color(0xFF3A3D43))
private val AmoledNeutrals = Neutrals(Color.Black, Color(0xFF0A0A0A), Color(0xFF0D0E10), Color(0xFF141518), Color(0xFF1D1E22),
    Color(0xFF292B30), Color(0xFFE6E7EA), Color(0xFFB9BDC5), Color(0xFF8A8F98), Color(0xFF303338))
private val LightNeutrals = Neutrals(Color(0xFFF3F4F6), Color(0xFFFFFFFF), Color(0xFFFAFAFB), Color(0xFFFFFFFF), Color(0xFFECEEF1),
    Color(0xFFE2E5E9), Color(0xFF1A1C1F), Color(0xFF50555D), Color(0xFF757B84), Color(0xFFD5D9DE))

/**
 * Skema dasar: satu warna aksen. Wadah (tombol nada, chip, tab aktif) diturunkan dari aksen pilihan pengguna,
 * bukan ungu bawaan Material, dan permukaannya abu-abu netral.
 */
private fun baseScheme(accent: AccentPalette, dark: Boolean, amoled: Boolean): ColorScheme {
    val n = if (!dark) LightNeutrals else if (amoled) AmoledNeutrals else DarkNeutrals
    val primary = if (dark) accent.darkPrimary else accent.lightPrimary
    val secondary = if (dark) accent.darkSecondary else accent.lightSecondary
    val tertiary = if (dark) accent.darkTertiary else accent.lightTertiary
    fun container(c: Color, t: Float) = mix(n.surface, c, t)
    fun onContainer(c: Color) = mix(c, if (dark) Color.White else Color.Black, if (dark) 0.55f else 0.6f)
    val base = if (dark) darkColorScheme() else lightColorScheme()
    return base.copy(
        primary = primary, onPrimary = onColor(primary),
        primaryContainer = container(primary, if (dark) 0.28f else 0.20f), onPrimaryContainer = onContainer(primary),
        secondary = secondary, onSecondary = onColor(secondary),
        secondaryContainer = container(primary, if (dark) 0.22f else 0.15f), onSecondaryContainer = onContainer(primary),
        tertiary = tertiary, onTertiary = onColor(tertiary),
        tertiaryContainer = container(tertiary, if (dark) 0.26f else 0.20f), onTertiaryContainer = onContainer(tertiary),
        inversePrimary = if (dark) accent.lightPrimary else accent.darkPrimary, surfaceTint = primary,
        error = if (dark) Color(0xFFFF7B72) else Color(0xFFB3261E), onError = if (dark) Color(0xFF2B0503) else Color.White,
        errorContainer = container(if (dark) Color(0xFFFF7B72) else Color(0xFFB3261E), if (dark) 0.24f else 0.14f),
        onErrorContainer = onContainer(if (dark) Color(0xFFFF7B72) else Color(0xFFB3261E)),
        background = n.bg, onBackground = n.on, surface = n.surface, onSurface = n.on,
        surfaceVariant = n.high, onSurfaceVariant = n.onVariant, outline = n.outline, outlineVariant = n.outlineVariant,
        surfaceDim = n.bg, surfaceBright = n.highest, surfaceContainerLowest = n.bg, surfaceContainerLow = n.low,
        surfaceContainer = n.mid, surfaceContainerHigh = n.high, surfaceContainerHighest = n.highest,
    )
}

/** Gaya ikon menu yang sedang dipakai (diisi CodingServerTheme, berubah live tanpa restart). */
val LocalMenuIconStyle = androidx.compose.runtime.staticCompositionLocalOf { MenuIconStyle.COLORFUL }

@Composable
fun isAppDark(theme: AppTheme): Boolean = when (theme.mode) {
    ThemeMode.SYSTEM -> isSystemInDarkTheme()
    ThemeMode.DARK -> true
    ThemeMode.LIGHT -> false
}

@Composable
fun CodingServerTheme(theme: AppTheme = AppTheme(), content: @Composable () -> Unit) {
    val dark = isAppDark(theme)
    val scheme = if (theme.accent == AccentPalette.DYNAMIC && AccentPalette.dynamicSupported) {
        val ctx = LocalContext.current
        val base = if (dark) dynamicDarkColorScheme(ctx).let {
            if (theme.amoled) it.copy(background = Color.Black, surface = Color(0xFF0A0A0A)) else it
        } else dynamicLightColorScheme(ctx)
        applyBackground(base, theme.background, dark, theme.amoled && theme.background != BackgroundTone.NEUTRAL, base.primary)
    } else colorSchemeFor(theme.accent, dark, theme.amoled, theme.background)
    val density = androidx.compose.ui.platform.LocalDensity.current
    androidx.compose.runtime.CompositionLocalProvider(
        androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(density.density, density.fontScale * theme.textScale),
        LocalMenuIconStyle provides theme.menuIcons,
        LocalThinkPrefs provides ThinkPrefs(theme.thinkStyle, theme.thinkRotate),
    ) {
        MaterialTheme(colorScheme = scheme, typography = typographyFor(theme.font), content = content)
    }
}
