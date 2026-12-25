package com.enderthor.kCustomField.datatype

import android.content.Context
import android.content.ContextWrapper
import android.widget.RemoteViews
import io.hammerhead.karooext.models.ViewConfig
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Test

class ChildSlotTest {
    private class FakeChild : SinkView {
        lateinit var sink: ViewSink
        override fun startInto(context: Context, config: ViewConfig, sink: ViewSink) { this.sink = sink }
    }

    private var clock = 0L
    private val frames = MutableStateFlow<Any?>(null)
    private val slot = ChildSlot(frames, null) { clock }
    private val context = ContextWrapper(null)
    private val config = ViewConfig(gridSize = 60 to 15, viewSize = 474 to 191, textSize = 40)
    private val hr = FakeChild()
    private val power = FakeChild()

    private fun show(child: FakeChild, name: String) = slot.start(name, child, context, config)

    @Test fun `children are told they are not standalone`() {
        show(hr, "hr")
        assertFalse(hr.sink.standalone)
    }

    @Test fun `coming back shows the last settled frame`() {
        show(hr, "hr")
        val real = RemoteViews("p", 1)
        hr.sink.updateView(real)
        slot.release()
        clock += 5_000
        show(power, "power")
        show(hr, "hr")
        assertSame(real, frames.value)
    }

    @Test fun `a view never seen before leaves the previous one until its start-up is over`() {
        show(hr, "hr")
        val old = RemoteViews("p", 1)
        hr.sink.updateView(old)
        slot.release()
        clock += 5_000
        show(power, "power")
        assertSame(old, frames.value)
        power.sink.updateView(RemoteViews("p", 2)) // "--"
        assertSame(old, frames.value)
        val real = RemoteViews("p", 3)
        power.sink.updateView(real)
        slot.release()
        assertSame(real, frames.value)
        slot.showSearching() // it has drawn: nothing to say
        assertSame(real, frames.value)
    }

    @Test fun `a view that draws nothing says searching and does not keep the previous view's frame as its own`() {
        show(hr, "hr")
        hr.sink.updateView(RemoteViews("p", 1))
        slot.release()
        clock += 5_000
        show(power, "power")
        slot.release()
        slot.showSearching()
        assertEquals(SEARCHING_TEXT, frames.value)
        clock += 5_000
        show(hr, "hr")
        val hrFrame = frames.value
        show(power, "power")
        assertSame(hrFrame, frames.value) // nothing cached for power
    }

    @Test fun `tapping past a view does not replace its good frame with the start-up one`() {
        show(hr, "hr")
        val real = RemoteViews("p", 1)
        hr.sink.updateView(real)
        clock += 5_000
        show(power, "power")
        clock += 5_000
        show(hr, "hr")
        hr.sink.updateView(RemoteViews("p", 2)) // still without data
        clock += 300
        show(power, "power")
        show(hr, "hr")
        assertSame(real, frames.value)
    }

    @Test fun `old numbers do not pass for live ones when the view draws nothing`() {
        show(hr, "hr")
        hr.sink.updateView(RemoteViews("p", 1))
        clock += 5_000
        show(power, "power")
        show(hr, "hr")
        slot.release()
        slot.showSearching()
        assertEquals(SEARCHING_TEXT, frames.value)
    }
}
