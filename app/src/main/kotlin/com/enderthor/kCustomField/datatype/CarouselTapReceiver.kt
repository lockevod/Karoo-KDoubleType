package com.enderthor.kCustomField.datatype

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** The carousel that a broadcast from another app ([intent action][CAROUSEL_ACTIONS]) or a [BonusAction id][CAROUSEL_BONUS] moves; -1 = none. */
fun carouselForAction(action: String?): Int = maxOf(CAROUSEL_ACTIONS.indexOf(action), CAROUSEL_BONUS.indexOf(action))

/** Public: other apps (KRemote) send them. Also in the manifest; do not rename. */
val CAROUSEL_ACTIONS = listOf("com.enderthor.kCustomField.CAROUSEL_ONE_NEXT", "com.enderthor.kCustomField.CAROUSEL_TWO_NEXT")

/** Same ids as in extension_info.xml: the Karoo stores them in the rider's button settings. */
val CAROUSEL_BONUS = listOf("carousel-one-next", "carousel-two-next")

/**
 * That carousel moves to its next view (forward only): a tap anywhere on the field, or another app's broadcast.
 * Exported for the latter: all a caller can do is change the view on screen.
 */
class CarouselTapReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val external = carouselForAction(intent.action)
        if (external >= 0) next(external, "APP") else next(runCatching { intent.getIntExtra(EXTRA_CAROUSEL, -1) }.getOrDefault(-1), "TAP") // hostile extras may throw
    }

    companion object {
        private const val EXTRA_CAROUSEL = "carousel"
        private val cache = HashMap<Int, PendingIntent>()

        fun next(n: Int, source: String) {
            if (n !in 0 until CarouselState.CAROUSEL_COUNT) return
            val stepped = CarouselState.tap(n, android.os.SystemClock.elapsedRealtime())
            com.enderthor.kCustomField.Diag.carousel {
                if (stepped) "$source #$n -> index ${CarouselState.index(n).value}" else "$source #$n ignored (re-tap within ${CarouselState.TAP_GUARD_MS} ms)"
            }
        }

        /** One PendingIntent per carousel, built once (explicit). */
        fun pendingIntent(context: Context, carousel: Int): PendingIntent = synchronized(cache) {
            cache.getOrPut(carousel) {
                val intent = Intent(context, CarouselTapReceiver::class.java).putExtra(EXTRA_CAROUSEL, carousel)
                PendingIntent.getBroadcast(context.applicationContext, carousel, intent,
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            }
        }
    }
}
