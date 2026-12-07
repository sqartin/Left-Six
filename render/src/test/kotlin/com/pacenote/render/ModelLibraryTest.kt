package com.pacenote.render

import com.pacenote.core.game.Garage
import com.pacenote.core.game.Stages
import com.pacenote.core.game.StageRun
import com.pacenote.core.track.AnimalKind
import com.pacenote.render.tools.ModelConverter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File

/** The checked-in model file, the reader the game uses on it, and what is built from it. */
class ModelLibraryTest {
    private val file = File(System.getProperty("models.dir", "../app/src/main/assets/models"), ModelLibrary.FILE)
    private val library by lazy { file.inputStream().use { ModelLibrary.read(it) } }

    @Test
    fun readsEveryModelTheConverterWrites() {
        var wanted = 0
        for ((pack, names) in ModelConverter.WANTED) for (n in names) {
            wanted++
            val m = library[ModelConverter.SHORT.getValue(pack) + "/" + n]
            assertNotNull("$pack/$n is missing from ${file.name}: run :render:convertModels", m)
            assertTrue("$pack/$n is empty", m!!.parts.sumOf { it.triangleCount } > 0)
            assertTrue("$pack/$n has no size", m.sizeX > 0.01f && m.sizeY > 0.01f && m.sizeZ > 0.01f)
        }
        assertEquals(wanted, library.size)
    }

    @Test
    fun modelsStandOnTheGroundTheRightWayUp() {
        // Z is up after conversion: a tree is taller than it is wide, and a car is longer than it is tall.
        val tree = library["nature/tree_pineTallA"] ?: library.names.first { it.startsWith("nature/tree_pine") }.let { library[it]!! }
        assertTrue(tree.sizeZ > tree.sizeX && tree.sizeZ > tree.sizeY)
        val car = library["car/hatchback-sports"]!!
        assertTrue("a car's length runs along x", car.sizeX > car.sizeY && car.sizeX > car.sizeZ)
        assertTrue(car.min[2] > -0.05f)
    }

    @Test
    fun carsHaveFourWheelsPaintGlassAndLamps() {
        for (name in listOf("car/hatchback-sports", "car/sedan-sports", "car/suv")) {
            val car = library[name]!!
            val wheels = car.parts.filter { it.name.startsWith("wheel-") }
            assertEquals("$name wheels", 4, wheels.size)
            // Front wheels ahead of the back ones, left wheels at +y.
            val fl = car.part("wheel-front-left")!!; val br = car.part("wheel-back-right")!!
            assertTrue(fl.pivotX > br.pivotX)
            assertTrue(fl.pivotY > 0f && br.pivotY < 0f)
            val body = car.main
            for (cls in intArrayOf(ModelClass.PAINT, ModelClass.GLASS, ModelClass.HEAD_LIGHT, ModelClass.TAIL_LIGHT)) {
                assertTrue("$name has no vertices of class $cls", body.cls.any { it.toInt() == cls })
            }
        }
    }

    @Test
    fun aDamagedOrMissingFileGivesAnEmptyLibrary() {
        assertEquals(0, ModelLibrary.read(null).size)
        assertEquals(0, ModelLibrary.read(ByteArrayInputStream(ByteArray(40) { it.toByte() })).size)
        val bytes = file.readBytes()
        assertEquals(0, ModelLibrary.read(ByteArrayInputStream(bytes.copyOf(bytes.size / 2))).size)
    }

    @Test
    fun everyGarageCarIsBuiltFromItsModelAtItsOwnSize() {
        for (spec in Garage.cars) {
            val car = CarModel(spec, library)
            assertTrue("${spec.name} did not use the library", car.fromLibrary)
            var minX = 1e9f; var maxX = -1e9f; var maxY = 0f
            val b = car.body
            for (i in 0 until b.count) {
                minX = minOf(minX, b.pos[i * 3]); maxX = maxOf(maxX, b.pos[i * 3])
                maxY = maxOf(maxY, kotlin.math.abs(b.pos[i * 3 + 1]))
            }
            assertEquals("${spec.name} length", spec.halfLength * 2f, maxX - minX, 0.12f)
            assertEquals("${spec.name} half width", spec.halfWidth, maxY, 0.08f)
            assertTrue(car.wheel.count > 0 && car.wheelRight.count > 0 && car.interior.count > 0 && car.steering.count > 0)
            // The driver sits on the left, inside the shell, below the roof.
            assertTrue(car.eye[1] > 0.15f && car.eye[1] < spec.halfWidth - 0.15f)
            assertTrue(car.eye[0] > -spec.halfLength && car.eye[0] < spec.halfLength)
            assertTrue(car.eye[2] > 0.8f && car.eye[2] < car.kit.roofZ)
            // The wheel is ahead of the driver and below the eye line.
            assertTrue(car.steeringHub[0] > car.eye[0] + 0.25f && car.steeringHub[2] < car.eye[2])
        }
    }

    @Test
    fun withoutTheLibraryCarsAndWorldsAreStillBuilt() {
        val car = CarModel(Garage.cars[0])
        assertTrue(!car.fromLibrary && car.body.count > 0 && car.wheel.count > 0 && car.interior.count > 0)
        val run = StageRun(Stages.all[0], 1L)
        val plain = World.build(run.track, run.stage.environment, 120f)
        val rich = World.build(run.track, run.stage.environment, 120f, 1f, library, run.time)
        assertTrue(plain.triangleCount > 0)
        assertTrue("library scenery adds detail", rich.triangleCount > plain.triangleCount)
        assertTrue("shade is laid under the scenery", rich.shadeStart.last() > 0)
        assertEquals(rich.shadeStart.last() * FxBatch.STRIDE, rich.shades.capacity())
    }

    @Test
    fun cowAndDeerAreLifeSized() {
        for ((kind, length, height) in listOf(Triple(AnimalKind.COW, 1.2f..2.7f, 1.2f..1.9f), Triple(AnimalKind.DEER, 0.9f..2.2f, 1.2f..2.1f))) {
            val a = AnimalModel(kind, library)
            var minX = 1e9f; var maxX = -1e9f; var maxZ = -1e9f; var minZ = 1e9f
            for (i in 0 until a.body.count) {
                minX = minOf(minX, a.body.pos[i * 3]); maxX = maxOf(maxX, a.body.pos[i * 3])
                minZ = minOf(minZ, a.body.pos[i * 3 + 2]); maxZ = maxOf(maxZ, a.body.pos[i * 3 + 2])
            }
            println("ANIMAL $kind length=${maxX - minX} top=$maxZ belly=$minZ hipZ=${a.hipZ} hips=${a.hips.toList()}")
            assertTrue("$kind is ${maxX - minX} m long", (maxX - minX) in length)
            assertTrue("$kind stands $maxZ m tall", maxZ in height)
            assertTrue(a.leg.count > 0 && a.hipZ > 0.2f)
        }
    }
}
