package id.codingserver.android.ui.common.kit

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay

/**
 * Jalankan [block] berulang selama layar terlihat; berhenti saat aplikasi di latar belakang (hemat baterai & server)
 * dan langsung menyegarkan saat dibuka lagi. Diulang dari awal bila [keys] berubah.
 */
@Composable
fun PollEffect(vararg keys: Any?, everyMs: Long, block: suspend () -> Unit) {
    val owner = LocalLifecycleOwner.current
    val current by rememberUpdatedState(block)
    LaunchedEffect(owner, *keys) {
        owner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) { current(); delay(everyMs) }
        }
    }
}
