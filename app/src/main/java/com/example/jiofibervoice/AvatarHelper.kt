package com.example.jiofibervoice

import android.graphics.drawable.GradientDrawable

/**
 * Generates deterministic initials and warm editorial avatar backgrounds strictly excluding blue.
 * Palette: Signal Pine, Deep Forest, Botanical Sage, Burnished Amber, Ochre, Terracotta, Olive, Plum, Espresso.
 */
object AvatarHelper {
    val AVATAR_COLORS = intArrayOf(
        0xFF0E7C55.toInt(), // Signal Pine
        0xFF14532D.toInt(), // Deep Forest
        0xFF4D6B5E.toInt(), // Botanical Sage
        0xFFC2711A.toInt(), // Burnished Amber
        0xFF9A5B13.toInt(), // Ochre
        0xFFB5472A.toInt(), // Terracotta
        0xFF547222.toInt(), // Warm Olive
        0xFF7D2E46.toInt(), // Mulberry Plum
        0xFF474139.toInt()  // Warm Espresso
    )

    fun getAvatarColor(identifier: String): Int {
        if (identifier.isBlank()) return AVATAR_COLORS[0]
        val hash = identifier.hashCode()
        val index = (hash and 0x7FFFFFFF) % AVATAR_COLORS.size
        return AVATAR_COLORS[index]
    }

    fun createAvatarDrawable(identifier: String): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(getAvatarColor(identifier))
        }
    }

    fun getInitials(name: String?): String {
        if (name.isNullOrBlank()) return "#"
        val trimmed = name.trim()
        val parts = trimmed.split(Regex("\\s+")).filter { it.isNotEmpty() }
        return when {
            parts.size >= 2 -> "${parts[0].first().uppercaseChar()}${parts[1].first().uppercaseChar()}"
            parts.size == 1 && parts[0].length >= 2 -> "${parts[0][0].uppercaseChar()}${parts[0][1].uppercaseChar()}"
            else -> "${parts[0].first().uppercaseChar()}"
        }
    }
}
