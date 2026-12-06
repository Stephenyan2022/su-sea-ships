package com.stmac.seaships

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PortLogicTest {
    private val world: List<Port> by lazy { WorldPorts.parse(portsFile().readText()) }

    @Test
    fun tokyoWithinFiftyNauticalMilesSelectsTokyoAndYokohamaNotYantian() {
        val picked = PortLogic.select(35.6812, 139.7671, world, emptyList())
        assertEquals(PortLogic.NEAR_M, picked.radiusMeters, 0.1)
        val names = picked.ports.map { it.name }
        assertTrue(names.contains("Tokyo"))
        assertTrue(names.contains("Yokohama"))
        assertTrue("Yantian is a Pearl River port and must not be selected from Tokyo", !names.contains("Yantian"))
        assertTrue(picked.majorCount >= 2)
    }

    @Test
    fun shanghaiWithoutOsmExpandsTo170kmAndIncludesNingboAndZhoushan() {
        val picked = PortLogic.select(31.2304, 121.4737, world, emptyList())
        assertEquals(PortLogic.MID_M, picked.radiusMeters, 0.1)
        val names = picked.ports.map { it.name }
        assertTrue(names.contains("Shanghai"))
        assertTrue(names.contains("Ningbo"))
        assertTrue(names.contains("Zhoushan"))
        assertTrue(picked.osmOnline.not())
    }

    private fun portsFile(): File {
        val candidates = listOf(
            File("src/main/assets/world-ports.json"),
            File("sea-ships/src/main/assets/world-ports.json"),
        )
        return candidates.firstOrNull { it.exists() }
            ?: error("world-ports.json not found from ${File(".").absolutePath}")
    }
}
