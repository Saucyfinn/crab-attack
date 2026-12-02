package com.saucyfinn.crabattack.ar

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The crabs' map of the room: what blocks them, how they get round it, and the edge of a table. */
class ObstacleGridTest {
    private fun floor() = ObstacleGrid(0f, 0f, 0f, 1f, onTable = false)

    /** A box of depth points standing on the floor between x0..x1, z0..z1, `height` tall. */
    private fun ObstacleGrid.box(x0: Float, x1: Float, z0: Float, z1: Float, height: Float) {
        var x = x0
        while (x <= x1) {
            var z = z0
            while (z <= z1) {
                var y = 0.06f
                while (y <= height) { add(x, y, z); y += 0.05f }
                z += 0.02f
            }
            x += 0.02f
        }
    }

    @Test fun emptyFloorIsWalkableAndTheWayIsStraight() {
        val g = floor()
        g.commit()
        assertTrue(g.walkableAt(1f, 1f))
        val path = g.findPath(0f, -2f, 0f, 0f, 0.1f)
        assertNotNull(path)
        assertEquals("a clear floor needs no corners", 1, path!!.size)
    }

    @Test fun aWallInTheWayIsWalkedRound() {
        val g = floor()
        // A sofa 1.6 m wide across the straight line from the crab to the castle.
        g.box(-0.8f, 0.8f, -1.1f, -0.9f, 0.45f)
        g.commit()
        assertTrue(g.blockedCount > 0)
        assertFalse(g.walkableAt(0f, -1f))
        val path = g.findPath(0f, -2f, 0f, 0f, 0.1f)
        assertNotNull(path)
        assertTrue("goes round a corner", path!!.size >= 2)
        // Every leg of the way stays clear of the sofa.
        var prevX = 0f; var prevZ = -2f
        for (p in path) {
            val steps = 60
            for (k in 0..steps) {
                val x = prevX + (p.x - prevX) * k / steps; val z = prevZ + (p.y - prevZ) * k / steps
                assertFalse("crosses the sofa at $x, $z", x in -0.8f..0.8f && z in -1.1f..-0.9f)
            }
            prevX = p.x; prevZ = p.y
        }
        assertEquals(0f, path.last().x, 1e-4f)
        assertEquals(0f, path.last().y, 1e-4f)
    }

    @Test fun rugsAndNoiseDontBlock() {
        val g = floor()
        for (k in 0 until 20) g.add(0.5f, 0.02f, 0.5f)   // a rug, 2 cm thick
        g.add(-0.5f, 0.3f, -0.5f)                         // one stray point
        g.commit()
        assertTrue(g.walkableAt(0.5f, 0.5f))
        assertTrue(g.walkableAt(-0.5f, -0.5f))
    }

    @Test fun crabsWalkUnderATableTopButThrowsHitIt() {
        val g = floor()
        var x = -0.4f
        while (x <= 0.4f) { var z = -1.2f; while (z <= -0.8f) { g.add(x, 0.75f, z); z += 0.02f }; x += 0.02f }
        g.commit()
        assertTrue(g.walkableAt(0f, -1f))
        assertTrue(g.obstacleTopAt(0f, -1f) > 0.7f)
    }

    @Test fun aClosedRingHasNoWayIn() {
        val g = floor()
        g.box(-0.6f, 0.6f, -0.6f, -0.5f, 0.3f)
        g.box(-0.6f, 0.6f, 0.5f, 0.6f, 0.3f)
        g.box(-0.6f, -0.5f, -0.6f, 0.6f, 0.3f)
        g.box(0.5f, 0.6f, -0.6f, 0.6f, 0.3f)
        g.commit()
        assertNull(g.findPath(0f, -2f, 0f, 0f, 0.1f))
    }

    @Test fun onATableOnlyTheTopIsWalkable() {
        val s = CrabRules.tableScale
        val g = ObstacleGrid(0f, 0f, 0.75f, s, onTable = true)
        // The table top: 1.2 m by 0.8 m.
        var x = -0.6f
        while (x <= 0.6f) { var z = -0.4f; while (z <= 0.4f) { g.add(x, 0.75f, z); z += 0.015f }; x += 0.015f }
        // The floor beyond its edge.
        x = -1f
        while (x <= 1f) { g.add(x, 0f, 0.6f); g.add(x, 0f, 0.65f); x += 0.015f }
        g.commit()
        assertTrue(g.walkableAt(0.3f, 0.2f))
        assertFalse("off the edge", g.walkableAt(0.3f, 0.62f))
        assertFalse("never seen", g.walkableAt(0.9f, -0.9f))
        assertNotNull(g.findPath(0.55f, 0.35f, 0f, 0f, 0.05f))
    }

    @Test fun movedThingsFadeAway() {
        val g = floor()
        g.box(0.4f, 0.6f, 0.4f, 0.6f, 0.3f)
        g.commit()
        assertFalse(g.walkableAt(0.5f, 0.5f))
        repeat(200) { g.fade(0.97f); for (k in 0 until 3) g.add(0.5f, 0f, 0.5f) }
        g.commit()
        assertTrue(g.walkableAt(0.5f, 0.5f))
    }

    @Test fun theCastleIsAlwaysReachable() {
        val g = floor()
        g.box(-0.1f, 0.1f, -0.1f, 0.1f, 0.3f)    // the depth sensor sees the castle's spot as something solid
        g.commit()
        assertTrue(g.walkableAt(0f, 0f))
        assertNotNull(g.findPath(0f, -1.5f, 0f, 0f, 0.1f))
    }

    @Test fun rules() {
        assertNull(CrabRules.launchSpeed(100f))
        assertEquals(1.6f, CrabRules.launchSpeed(250f)!!, 1e-4f)
        assertEquals(6f, CrabRules.launchSpeed(5000f)!!, 1e-4f)
        assertEquals(listOf(Ammo.JANDAL), CrabRules.unlocked(1))
        assertEquals(Ammo.entries.toList(), CrabRules.unlocked(5))
        assertEquals(CrabRules.round(1), CrabRules.round(9))
        assertTrue(CrabRules.countScale(9) > CrabRules.countScale(1))
        assertEquals(4, CrabRules.comboMultiplier(9))
    }

    @Test fun prizes() {
        assertTrue("1 December is Christmas", ArPrize.isChristmas(12, 1))
        assertTrue("6 January still is", ArPrize.isChristmas(1, 6))
        assertFalse("7 January isn't", ArPrize.isChristmas(1, 7))
        assertFalse("November isn't", ArPrize.isChristmas(11, 30))
        assertEquals(7, ArPrize.beach.size)
        assertEquals(7, ArPrize.christmas.size)
        assertEquals("Paper crown", ArPrize.christmas[0].name)
        assertTrue("pulling a cracker never just gives you another cracker", ArPrize.christmas.none { it.name == "Christmas cracker" })
        // One prize per round, round and round the seven.
        assertEquals(ArPrize.forRound(1), ArPrize.forRound(8))
        assertTrue(ArPrize.list().all { it.uses > 0 && it.hold > 0 && it.radius > 0 })
    }

    @Test fun towelSwipeDistance() {
        // A swipe from (0, 0) to (100, 0): a crab at (50, 30) is 30 px off it, one at (130, 0) is 30 px past the end.
        assertEquals(30f, CrabGame.segmentDistance(50f, 30f, 0f, 0f, 100f, 0f), 1e-4f)
        assertEquals(30f, CrabGame.segmentDistance(130f, 0f, 0f, 0f, 100f, 0f), 1e-4f)
        assertEquals(5f, CrabGame.segmentDistance(3f, 4f, 0f, 0f, 0f, 0f), 1e-4f)
    }
}
