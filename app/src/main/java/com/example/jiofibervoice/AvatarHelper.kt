package com.example.jiofibervoice

import android.graphics.drawable.GradientDrawable

/**
 * Generates deterministic initials and refined editorial mineral tones (strictly non-blue).
 * Muted low-saturation palette harmonizes with monochrome porcelain & OLED black surfaces.
 */
object AvatarHelper {
    val AVATAR_COLORS = intArrayOf(
        0xFF2B2926.toInt(), // Carbon Ink
        0xFF3F4A42.toInt(), // Smoked Pine
        0xFF5A5248.toInt(), // Raw Umber
        0xFF7A4E34.toInt(), // Warm Walnut
        0xFF8C4A32.toInt(), // Clay Terracotta
        0xFF4F543D.toInt(), // Moss Olive
        0xFF6B3E44.toInt(), // Dusty Oxblood
        0xFF8F6532.toInt(), // Antique Brass
        0xFF4A4844.toInt()  // Graphite Stone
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
