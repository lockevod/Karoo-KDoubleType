package com.enderthor.kCustomField.datatype

import android.content.Context
import androidx.glance.GlanceId
import androidx.glance.action.ActionParameters
import androidx.glance.appwidget.action.ActionCallback

/** Tap anywhere on a carousel field: moves that carousel's index by [DirKey] (the overlay always sends +1, forward only). */
class CarouselTapAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        val n = parameters[CarouselKey] ?: return
        val dir = parameters[DirKey] ?: return
        CarouselState.step(n, dir)
    }

    companion object {
        val CarouselKey = ActionParameters.Key<Int>("carousel")
        val DirKey = ActionParameters.Key<Int>("dir")
    }
}
