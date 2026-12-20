package com.enderthor.kCustomField.datatype

import android.content.Context
import androidx.glance.GlanceId
import androidx.glance.action.ActionParameters
import androidx.glance.appwidget.action.ActionCallback

/** Tap on a carousel half: moves that carousel's index by [DirKey] (+1/-1). */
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
