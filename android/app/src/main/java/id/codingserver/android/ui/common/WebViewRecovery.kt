package id.codingserver.android.ui.common

import android.app.Activity
import android.util.Log
import android.view.ViewGroup
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebView

/**
 * Proses renderer WebView mati (Android membunuhnya saat RAM HP penuh, atau renderer crash).
 * Tanpa penanganan ini SELURUH aplikasi ikut crash. WebView lama tidak bisa dipakai lagi, jadi dibuang,
 * lalu Activity dibuat ulang sehingga editor/terminal mendapat WebView baru. Isi file aman karena editor
 * menyimpan otomatis; sesi terminal di server tetap hidup dan bisa disambung lagi.
 */
fun WebView.recoverFromRenderProcessGone(tag: String, detail: RenderProcessGoneDetail?): Boolean {
    Log.w("CodingServer", "Renderer WebView $tag mati (crash=${detail?.didCrash()}); WebView dibuat ulang")
    (parent as? ViewGroup)?.removeView(this)
    runCatching { destroy() }
    (context as? Activity)?.let { a -> a.runOnUiThread { if (!a.isFinishing && !a.isDestroyed) a.recreate() } }
    return true // sudah ditangani: jangan matikan proses aplikasi
}
