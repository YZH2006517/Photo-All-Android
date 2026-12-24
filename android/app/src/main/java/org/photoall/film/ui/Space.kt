package org.photoall.film.ui

/**
 * The camera page's spacing: one scale, in dp, on a 4-point grid (as Apple lays out its
 * screens). Every gap between things, every margin and every inset of a group is a step of
 * it, never a number of its own, so the page keeps one rhythm: related things [S] apart,
 * groups [L], the page's edges [GUTTER].
 */
object Space {
    /** A hairline's room: a caption under its control. */
    const val XXS = 2
    const val XS = 4
    const val S = 8
    const val M = 12
    const val L = 16
    const val XL = 20
    const val XXL = 24
    const val XXXL = 32
    const val X4 = 40
    const val X5 = 48

    /** A tap target's least side (a round key, a capsule's height), as Apple's 44 points. */
    const val TAP = 44
    /** A full-width button's height. */
    const val BUTTON = 48
    /** A tab bar's height. */
    const val BAR = 64

    /** The page's side margin. */
    const val GUTTER = L

    /** The steps, smallest first. */
    val steps = intArrayOf(0, XXS, XS, S, M, L, XL, XXL, XXXL, X4, X5)
}
