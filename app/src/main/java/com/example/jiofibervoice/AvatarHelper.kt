package com.example.jiofibervoice

import android.graphics.drawable.GradientDrawable

/**
 * Generates deterministic initials and avatar background colors strictly excluding blue.
 * Palette: Emerald, Deep Forest, Sage, Warm Amber, Ochre, Terracotta, Warm Olive, Burgundy, Charcoal.
 */
object AvatarHelper {
    val AVATAR_COLORS = intArrayOf(
        0xFF16A34A.toInt(), // Emerald
        0xFF0F5132.toInt(), // Deep Forest
        0xFF4A6B5B.toInt(), // Sage
        0xFFD97706.toInt(), // Warm Amber
        0xFFB45309.toInt(), // Ochre
        0xFFC2410C.toInt(), // Terracotta
        0xFF4D7C0F.toInt(), // Warm Olive
        0xFF831843.toInt(), // Burgundy
        0xFF44403C.toInt()  // Charcoal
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
