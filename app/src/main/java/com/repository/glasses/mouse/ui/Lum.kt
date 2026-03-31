package com.repository.glasses.mouse.ui

/**
 * Luminance palette for Rokid AR waveguide.
 * Hierarchy through brightness alone -- brighter = more important.
 * Black (VOID) = pixels OFF = transparent on the waveguide.
 */
object Lum {
    const val GLOW   = 0xFF00FF00.toInt()
    const val BRIGHT = 0xFF00DD00.toInt()
    const val MID    = 0xFF00AA00.toInt()
    const val DIM    = 0xFF007700.toInt()
    const val SOFT   = 0xFF008800.toInt()
    const val GHOST  = 0xFF004400.toInt()
    const val TRACE  = 0xFF002200.toInt()
    const val VOID   = 0xFF000000.toInt()
}
