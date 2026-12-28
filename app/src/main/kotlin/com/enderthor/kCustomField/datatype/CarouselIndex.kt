package com.enderthor.kCustomField.datatype

/** Clamps a possibly stale index into [0, size) after the list changed size; 0 when empty. */
fun carouselClamp(index: Int, size: Int): Int =
    if (size <= 0) 0 else Math.floorMod(index, size)

/** Moves by [dir] (+1/-1) with wrap-around in both directions; 0 when empty. */
fun carouselStep(index: Int, dir: Int, size: Int): Int =
    if (size <= 0) 0 else Math.floorMod(index + dir, size)

/** Views a carousel may contain, in the order the config UI lists them. */
val CAROUSEL_ALLOWED_VIEWS: List<String> = listOf(
    "custom-one", "custom-two", "custom-three",
    "vertical-one", "vertical-two", "vertical-three",
    "sextuple-one", "sextuple-two", "sextuple-three",
    "triple-one", "triple-two", "triple-three",
    "rolling-one", "rolling-two", "rolling-three",
    "climb-one",
    "climbprofile-one",
    "power-one", "hr-one", "powerhr-one",
    "speed-one", "speeddistance-one", "gears-one",
)
const val CAROUSEL_MAX_VIEWS = 4

/** Views that use the rider's position on the route ([RouteTracker]). */
val ROUTE_VIEWS = setOf("climbprofile-one", "speeddistance-one")

/** Keeps order, drops ids that are not allowed (unknown, bell, carousels) and caps at [CAROUSEL_MAX_VIEWS]. */
fun filterCarouselViews(ids: List<String>): List<String> =
    ids.filter { it in CAROUSEL_ALLOWED_VIEWS }.take(CAROUSEL_MAX_VIEWS)

/** Auto-advance period from imported settings: <= 0 is off, otherwise at least 5 s (each switch restarts the child's streams). */
fun carouselAutoMs(time: Long): Long = if (time <= 0) 0L else time.coerceAtLeast(5000L)

/** How long the view at [index] stays: with [extraFirst] the first one gets x3, as in the rolling fields. */
fun carouselStayMs(autoMs: Long, extraFirst: Boolean, index: Int, size: Int): Long =
    if (extraFirst && carouselClamp(index, size) == 0) autoMs * 3 else autoMs

/** Retry backoff for the carousel collectors: RETRY_SHORT doubled per attempt, capped at 30 s. */
fun carouselRetryDelayMs(attempt: Long): Long =
    (Delay.RETRY_SHORT.time shl attempt.coerceIn(0L, 10L).toInt()).coerceAtMost(30_000L)

private val LARGE_SINGLE_VIEWS = setOf(
    "climb-one", "climbprofile-one", "power-one", "hr-one", "powerhr-one", "speed-one", "speeddistance-one", "gears-one",
)

/** Large views (sextuple, smart climb and the graphic ones) need a big slot; the rest fit a small one. */
fun carouselViewIsLarge(id: String): Boolean = id.startsWith("sextuple-") || id in LARGE_SINGLE_VIEWS

/** A carousel takes the size of its first view; true when its views mix sizes. */
fun carouselMixesSizes(views: List<String>): Boolean = views.map(::carouselViewIsLarge).distinct().size > 1
