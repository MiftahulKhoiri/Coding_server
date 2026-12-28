package id.codingserver.android.ui.settings

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import id.codingserver.android.ui.AppViewModel
import id.codingserver.android.ui.common.kit.ChoiceChips
import id.codingserver.android.ui.common.kit.FieldLabel
import id.codingserver.android.ui.common.kit.SectionCard
import id.codingserver.android.ui.theme.AppFonts
import id.codingserver.android.ui.theme.AppTextScales
import id.codingserver.android.ui.theme.appFontFamily
import kotlin.math.abs

/** Pengaturan › Tampilan: jenis & ukuran huruf tampilan aplikasi (huruf kode diatur di Editor & terminal). */
@Composable
fun FontSettingsCard(vm: AppViewModel) {
    val theme by vm.appTheme.collectAsState()
    SectionCard("Huruf") {
        FieldLabel("Ukuran teks")
        ChoiceChips(AppTextScales, AppTextScales.firstOrNull { abs(it.first - theme.textScale) < 0.01f }, { it?.let { s -> vm.setAppTheme(theme.copy(textScale = s.first)) } }) {
            Text(it?.second.orEmpty())
        }
        FieldLabel("Jenis huruf", "Huruf kode punya pengaturan sendiri di Editor & terminal")
        ChoiceChips(AppFonts.keys.toList(), theme.font, { vm.setAppTheme(theme.copy(font = it)) }) { Text(AppFonts[it] ?: it, fontFamily = appFontFamily(it)) }
    }
}
