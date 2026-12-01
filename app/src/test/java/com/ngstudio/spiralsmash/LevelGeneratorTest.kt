package com.ngstudio.spiralsmash

import com.ngstudio.spiralsmash.game.level.Cell
import com.ngstudio.spiralsmash.game.level.Difficulty
import com.ngstudio.spiralsmash.game.level.FairnessSolver
import com.ngstudio.spiralsmash.game.level.LevelGenerator
import com.ngstudio.spiralsmash.game.level.Physics
import com.ngstudio.spiralsmash.game.level.RingKind
import com.ngstudio.spiralsmash.game.level.TowerBuilder
import com.ngstudio.spiralsmash.game.sim.GameSim
import com.ngstudio.spiralsmash.game.sim.LevelSource
import com.ngstudio.spiralsmash.game.sim.SimEvent
import com.ngstudio.spiralsmash.game.sim.SimStatus
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicInteger
import java.util.stream.IntStream

class LevelGeneratorTest {

    @Test
    fun difficultyIsStrictlyIncreasingFromLevel11() {
        for (l in 2..Difficulty.MAX_LEVEL) {
            assertTrue("D($l) must be > D(${l - 1})", Difficulty.d(l) > Difficulty.d(l - 1))
        }
        assertTrue(Difficulty.d(10) < Difficulty.d(11))
        assertTrue(Difficulty.d(Difficulty.MAX_LEVEL) <= 1.0001f)
    }

    @Test
    fun generationIsDeterministic() {
        for (l in listOf(1, 7, 10, 42, 999, 10_000)) {
            val a = LevelGenerator.generate(l)
            val b = LevelGenerator.report(l) // builds independently
            assertTrue(b.solvable)
            val c = LevelGenerator.generate(l)
            assertEquals(a.rings.size, c.rings.size)
            for (i in a.rings.indices) assertArrayEquals(a.rings[i].cells, c.rings[i].cells)
        }
    }

    @Test
    fun warmupLevelsAreGuaranteedWins() {
        for (l in 1..10) {
            val spec = LevelGenerator.generate(l)
            val main = spec.rings.filter { it.kind == RingKind.NORMAL }
            for (r in main) {
                assertTrue("warm-up ring must be static", !r.isDynamic)
                if (l <= 2) assertTrue("levels 1-2 have no hazards", r.cells.none { it == Cell.HAZARD })
            }
            // No hazard is ever directly under a gap of the ring above (with 20 degree protection).
            for (i in 1 until main.size) {
                val above = main[i - 1]
                val below = main[i]
                for (deg in 0 until 360) {
                    if (above.cells[deg] != Cell.GAP) continue
                    for (o in -20..20) {
                        val idx = ((deg + o) % 360 + 360) % 360
                        assertTrue("L$l ring $i has a hazard under a gap at $idx", below.cells[idx] != Cell.HAZARD)
                    }
                }
            }
            // Start position is safe.
            val start = main.first().cells[Physics.BALL_ANGLE.toInt()]
            assertEquals(Cell.NORMAL, start)
            if (l == 10) assertTrue(spec.isBoss && spec.rings.any { it.kind == RingKind.GATE })
        }
    }

    @Test
    fun allTenThousandLevelsAreSolvable() {
        val failures = ConcurrentLinkedQueue<String>()
        val fallbacks = AtomicInteger()
        val regenerated = AtomicInteger()
        val started = System.currentTimeMillis()
        IntStream.rangeClosed(1, Difficulty.MAX_LEVEL).parallel().forEach { l ->
            val r = LevelGenerator.report(l)
            if (!r.solvable) failures += "L$l"
            fallbacks.addAndGet(r.fallbacks)
            regenerated.addAndGet(r.regenerated)
            val p = Difficulty.params(l)
            if (r.rings !in 11..48) failures += "L$l ring count ${r.rings}"
            if (p.ringCount != r.rings) failures += "L$l ring mismatch"
        }
        val secs = (System.currentTimeMillis() - started) / 1000.0
        println("Generated + solved 10,000 levels in ${secs}s; regenerated rings=$regenerated, safe-fallback rings=$fallbacks")
        assertTrue("Unsolvable levels: ${failures.take(20)}", failures.isEmpty())
    }

    @Test
    fun printDifficultyReport() {
        val sb = StringBuilder("Level | D | rings | gap | hazard% | spin% | omega\n")
        for (l in listOf(1, 5, 10, 11, 20, 30, 50, 100, 200, 300, 500, 1000, 2000, 5000, 10_000)) {
            val p = Difficulty.params(l)
            sb.append("$l | ${"%.3f".format(p.d)} | ${p.ringCount} | ${p.gapWidth.toInt()} | ${(p.hazardShare * 100).toInt()} | ${(p.spinChance * 100).toInt()} | ${p.solverOmega.toInt()}\n")
        }
        println(sb)
    }

    @Test
    fun endlessStreamsRings() {
        val e = com.ngstudio.spiralsmash.game.level.EndlessTower(1234L)
        e.ensure(300)
        assertEquals(300, e.rings.size)
    }

    @Test
    fun dilationCoversExpectedBins() {
        val (lo, hi) = FairnessSolver.dilate(1L, 0L, 3)
        assertEquals(7, FairnessSolver.popCount(lo, hi))
        val (l2, h2) = FairnessSolver.dilate(1L, 0L, 200)
        assertEquals(128, FairnessSolver.popCount(l2, h2))
        assertTrue(TowerBuilder.runsOf(ByteArray(360) { Cell.NORMAL }, Cell.NORMAL).single().second == 360)
    }

    @Test
    fun multiplierColumnMatchesReferenceFlow() {
        val spec = LevelGenerator.generate(8)
        val checkerIdx = spec.rings.indexOfFirst { it.kind == RingKind.CHECKER }
        assertTrue("Level must contain CHECKER ring", checkerIdx > 0)
        // Ring right above CHECKER should be a normal platform (no solid VAULT stack hiding CHECKER).
        assertEquals(RingKind.NORMAL, spec.rings[checkerIdx - 1].kind)
        // Multiplier rings 2x..MULTIPLIER_MAX follow CHECKER directly.
        val multRings = spec.rings.subList(checkerIdx + 1, spec.rings.size - 1)
        assertEquals((2..LevelGenerator.MULTIPLIER_MAX).toList(), multRings.map { it.scoreMultiplier })
        // Multiplier rings mix 2-tile and 3-tile layouts across different x values (starting with 2 tiles at 2x).
        val tileCounts = multRings.map { TowerBuilder.runsOf(it.cells, Cell.MULTIPLIER).size }
        assertEquals(2, tileCounts.first())
        assertTrue("All multiplier rings should have 2 or 3 tiles", tileCounts.all { it == 2 || it == 3 })
        assertTrue("Multiplier column should include both 2-tile and 3-tile rings", 2 in tileCounts && 3 in tileCounts)
        assertEquals(RingKind.FINISH, spec.rings.last().kind)
    }

    @Test
    fun simMultiplierZoneKeepsTilesIntactAndCashesOnLanding() {
        val spec = LevelGenerator.generate(8)
        val checkerIdx = spec.rings.indexOfFirst { it.kind == RingKind.CHECKER }
        // Build a minimal tower starting with CHECKER -> 2x -> 3x -> FINISH without mutating the cached LevelSpec.
        fun copyAt(r: com.ngstudio.spiralsmash.game.level.RingSpec, newIdx: Int) =
            com.ngstudio.spiralsmash.game.level.RingSpec(
                index = newIdx,
                kind = r.kind,
                cells = r.cells.copyOf(),
                baseRotation = r.baseRotation,
                scoreMultiplier = r.scoreMultiplier,
            )
        val sub = listOf(
            copyAt(spec.rings[checkerIdx], 0),
            copyAt(spec.rings[checkerIdx + 1], 1),
            copyAt(spec.rings[checkerIdx + 2], 2),
            copyAt(spec.rings.last(), 3),
        )
        val sim = GameSim(
            LevelSource(
                com.ngstudio.spiralsmash.game.level.LevelSpec(
                    8, spec.difficulty, spec.worldIndex, sub, spec.gravityScale, false, null, 1, spec.seed
                )
            ),
            level = 8,
        )
        // Rotate so ring 1 (2x) has a gap at BALL_ANGLE (90 deg), and ring 2 (3x) has a tile under 90 deg after passing ring 1.
        val r2 = sub[1]
        val gapAngle2 = (0 until 360).first { r2.cells[it] == Cell.GAP }.toFloat()
        sim.alpha = Physics.BALL_ANGLE - (gapAngle2 + 15f) - r2.baseRotation
        var sawChecker = false
        var sawStep = false
        var sawCatch: SimEvent.MultiplierCatch? = null
        var steps = 0
        while (sim.status == SimStatus.PLAYING && steps < 600) {
            sim.update(1f / 60f)
            for (e in sim.events) {
                when (e) {
                    is SimEvent.Checker -> sawChecker = true
                    is SimEvent.MultiplierStep -> {
                        sawStep = true
                        // After passing 2x, rotate directly onto a 3x tile.
                        val r3 = sub[2]
                        val tileAngle3 = (0 until 360).first { r3.cells[it] == Cell.MULTIPLIER }.toFloat()
                        sim.alpha = Physics.BALL_ANGLE - (tileAngle3 + 15f) - r3.baseRotation
                    }
                    is SimEvent.MultiplierCatch -> sawCatch = e
                    else -> Unit
                }
            }
            sim.events.clear()
            steps++
        }
        assertTrue("Expected Checker event", sawChecker)
        assertTrue("Expected MultiplierStep on 2x gap", sawStep)
        assertTrue("Expected MultiplierCatch on 3x tile", sawCatch != null)
        assertEquals(3, sawCatch!!.multiplier)
        assertEquals(SimStatus.WON, sim.status)
        assertTrue("2x ring should stay intact when passed", !sim.isBroken(1))
        assertTrue("3x ring should stay intact when landed on", !sim.isBroken(2))
        assertEquals(sawCatch.scoreBefore * 3, sim.score)
        assertTrue("zoneBonus should track points earned in multiplier zone", sim.zoneBonus > 0)
    }
}
