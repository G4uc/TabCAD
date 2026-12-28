package io.github.g4uc.tabcad.kt

import android.content.Context
import android.util.DisplayMetrics
import android.view.WindowManager

/** The screen as a thing: how many pixels a millimetre has on it. A tablet that folds has two of them, so each is known by its [name]. */
class Glass(val name: String, val pxPerMm: Float) {
    companion object {
        const val CARD = 85.6f // mm, a bank card and most other cards
        const val CARD_LOW = 53.98f

        /** As Android describes it, which is not exact on every device */
        @Suppress("DEPRECATION") // the new way begins with Android 11
        fun of(context: Context): Glass {
            val m = DisplayMetrics()
            (context.getSystemService(Context.WINDOW_SERVICE) as WindowManager).defaultDisplay.getRealMetrics(m)
            val dpi = m.xdpi.takeIf { it > m.densityDpi / 2f && it < m.densityDpi * 2f } ?: m.densityDpi.toFloat() // some devices say nonsense
            return Glass("${minOf(m.widthPixels, m.heightPixels)}x${maxOf(m.widthPixels, m.heightPixels)}", dpi / 25.4f)
        }
    }
}
