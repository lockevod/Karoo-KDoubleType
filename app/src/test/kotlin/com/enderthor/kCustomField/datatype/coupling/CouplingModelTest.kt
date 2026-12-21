package com.enderthor.kCustomField.datatype.coupling

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CouplingModelTest {
    private val now = 1_000_000_000_000L
    private fun ride(n: Double, x: Double, y: Double, sd: Double, b: Double, days: Double = 0.0, ftp: Int = 232) =
        RideSummary(n, x, y, n * sd * sd, b * n * sd * sd, 0.0, ftp, now - (days * 86_400_000).toLong(), "s")

    @Test fun priorReference() {
        val p = prior(232, 174.0, 185)
        assertEquals(0.380162, p.b, 1e-6); assertEquals(73.6506, p.a, 1e-4)
        assertEquals(119.27, p.hrAt(120.0), 0.005); assertEquals(142.08, p.hrAt(180.0), 0.005)
        assertEquals(161.85, p.hrAt(232.0), 0.005); assertEquals(88.2, p.b * 232, 0.01)
        assertEquals(0.7350, prior(120, 174.0, 185).b, 1e-4)
    }
    @Test fun hrThresholdRules() {
        assertEquals(174.0, hrThreshold(listOf(110, 130, 150, 174, 185), 185), 1e-9)
        assertEquals(148.0, hrThreshold(listOf(100, 110, 120, 130, 185), 185), 1e-9)
        assertEquals(170.2, hrThreshold(listOf(1, 2, 3, 4, 5, 6, 7), 185), 1e-9)
    }
    @Test fun profileValidity() {
        assertTrue(!profileValid(0, 185) && !profileValid(20, 185) && !profileValid(232, 90) && profileValid(232, 185))
    }
    @Test fun intraRideSlope() {
        val b = ride(1200.0, 210.0, 95 + 0.34 * 210, 30.0, 0.34)
        val a = ride(1200.0, 150.0, 85 + 0.34 * 150, 30.0, 0.34)
        val m = buildModel(listOf(b, a), 232, 185, 50, prior(232, 174.0, 185), now)
        m as ModelResult.Personal
        assertEquals(0.34, m.line.b, 1e-9); assertEquals(90.556, m.line.a, 0.001)
    }
    @Test fun interceptOnlyAndFtpChange() {
        val r1 = ride(1200.0, 180.0, 150.0, 0.0, 0.0, ftp = 200)
        val r2 = ride(1200.0, 180.0, 150.0, 0.0, 0.0, ftp = 250)
        val m = buildModel(listOf(r1, r2), 232, 185, 50, prior(232, 174.0, 185), now) as ModelResult.Personal
        assertTrue(m.slopeFromPrior)
        assertEquals(81.57, m.line.a, 0.005); assertEquals(150.0, m.line.hrAt(180.0), 1e-6)
    }
    @Test fun decayMakesOldRidesCalibrate() {
        val old = ride(1200.0, 180.0, 150.0, 0.0, 0.0, days = 240.0)
        assertTrue(buildModel(listOf(old, old), 232, 185, 50, prior(232, 174.0, 185), now) is ModelResult.Calibrating)
    }
    @Test fun rangeRejects() {
        val hot = ride(1200.0, 180.0, 200.0, 0.0, 0.0)
        val m = buildModel(listOf(hot, hot), 232, 185, 50, prior(232, 174.0, 185), now)
        assertTrue(m is ModelResult.Rejected)
    }
    @Test fun lowHrRiderAccepted() {
        val b = (148.0 - 95.0) / 116.0
        val r = ride(1200.0, 174.0, 95 + b * 58, 30.0, b)
        val m = buildModel(listOf(r, r), 232, 185, 45, prior(232, 174.0, 185), now)
        assertTrue(m is ModelResult.Personal)
    }
    @Test fun capScales() {
        val c = RideSummary(9000.0, 200.0, 150.0, 900.0, 300.0, 50.0, 232, now, "s").capped()
        assertEquals(3600.0, c.n, 1e-9); assertEquals(360.0, c.sxx, 1e-9); assertEquals(200.0, c.xMean, 0.0)
    }
    @Test fun welfordMatchesDirect() {
        val acc = SummaryAccumulator()
        val xs = listOf(150.0, 160.0, 170.0, 200.0, 210.0); val ys = listOf(130.0, 134.0, 139.0, 150.0, 155.0)
        xs.zip(ys).forEach { (x, y) -> acc.add(x, y) }
        val s = acc.toSummary(232, now, "s", null, 0)
        assertEquals(2680.0, s.sxx, 1e-9); assertEquals(1096.0, s.sxy, 1e-9)
    }
    @Test fun accumulatorStateRoundTrip() {
        val a = SummaryAccumulator(); a.add(150.0, 130.0); a.add(160.0, 134.0)
        val b = SummaryAccumulator(a.state()); b.add(170.0, 139.0)
        a.add(170.0, 139.0)
        assertEquals(a.toSummary(232, now, "s", null, 0), b.toSummary(232, now, "s", null, 0))
    }
}
