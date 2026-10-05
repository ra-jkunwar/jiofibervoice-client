package com.example.jiofibervoice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AvatarHelperTest {

    @Test
    fun testInitialsGeneration() {
        assertEquals("AB", AvatarHelper.getInitials("Abhimanyu"))
        assertEquals("AA", AvatarHelper.getInitials("Abhinav Agrawal"))
        assertEquals("AS", AvatarHelper.getInitials("Abhishek Singh"))
        assertEquals("JD", AvatarHelper.getInitials("John Doe"))
        assertEquals("M", AvatarHelper.getInitials("M"))
        assertEquals("#", AvatarHelper.getInitials(""))
        assertEquals("#", AvatarHelper.getInitials(null))
    }

    @Test
    fun testAvatarColorConsistency() {
        val color1 = AvatarHelper.getAvatarColor("Abhinav Agrawal")
        val color2 = AvatarHelper.getAvatarColor("Abhinav Agrawal")
        assertEquals("Avatar color must be deterministic for the same name", color1, color2)
    }

    @Test
    fun testAvatarPaletteHasNoBlue() {
        for (color in AvatarHelper.AVATAR_COLORS) {
            val red = (color shr 16) and 0xFF
            val green = (color shr 8) and 0xFF
            val blue = color and 0xFF

            // Strict check: Colors must NOT have dominant blue channel
            // (e.g., pure blue, sky blue, cyan, navy)
            val isBlueDominant = blue > red && blue > green
            assertTrue("Avatar color 0x${Integer.toHexString(color)} must not be blue-dominant", !isBlueDominant)
        }
    }
}
