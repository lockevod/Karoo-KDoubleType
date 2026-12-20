package com.enderthor.kCustomField.datatype

/** Clamps a possibly stale index into [0, size) after the list changed size; 0 when empty. */
fun carouselClamp(index: Int, size: Int): Int =
    if (size <= 0) 0 else Math.floorMod(index, size)

/** Moves by [dir] (+1/-1) with wrap-around in both directions; 0 when empty. */
fun carouselStep(index: Int, dir: Int, size: Int): Int =
    if (size <= 0) 0 else Math.floorMod(index + dir, size)
