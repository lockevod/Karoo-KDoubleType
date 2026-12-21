package com.enderthor.kCustomField.datatype

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Tap anywhere on a carousel field: that carousel moves to its next view (forward only). */
class CarouselTapReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val n = intent.getIntExtra(EXTRA_CAROUSEL, -1)
        if (n < 0) return
        val stepped = CarouselState.tap(n, android.os.SystemClock.elapsedRealtime())
        com.enderthor.kCustomField.Diag.carousel {
            if (stepped) "TAP #$n -> index ${CarouselState.index(n).value}" else "TAP #$n ignored (re-tap within ${CarouselState.TAP_GUARD_MS} ms)"
        }
    }

    companion object {
        private const val EXTRA_CAROUSEL = "carousel"
        private val cache = HashMap<Int, PendingIntent>()

        /** One PendingIntent per carousel, built once (explicit, so the receiver needs no export). */
        fun pendingIntent(context: Context, carousel: Int): PendingIntent = synchronized(cache) {
            cache.getOrPut(carousel) {
                val intent = Intent(context, CarouselTapReceiver::class.java).putExtra(EXTRA_CAROUSEL, carousel)
                PendingIntent.getBroadcast(context.applicationContext, carousel, intent,
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            }
        }
    }
}
