package com.saucyfinn.crabattack.ar

import android.graphics.Paint
import com.saucyfinn.crabattack.ar.scene.Color4
import com.saucyfinn.crabattack.ar.scene.Geometry
import com.saucyfinn.crabattack.ar.scene.Material
import com.saucyfinn.crabattack.ar.scene.MeshBuilder
import com.saucyfinn.crabattack.ar.scene.Node
import com.saucyfinn.crabattack.ar.scene.Pictures
import com.saucyfinn.crabattack.ar.scene.Pictures.argb
import com.saucyfinn.crabattack.ar.scene.Texture
import com.saucyfinn.crabattack.ar.scene.Vec3
import com.saucyfinn.crabattack.ar.scene.vec3
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * The game's 3D pieces, made of simple shapes like the beach game's drawings (ARCrabModels.swift on iPhone).
 * Sizes are in metres at floor size; the game scales the nodes on a table.
 *
 * A crab faces +z (its eyes) and walks sideways along its own x axis, like a real crab.
 */
object CrabModels {
    private val shellRed = Color4.rgb(0.93, 0.33, 0.20)
    private val shellDark = Color4.rgb(0.70, 0.20, 0.12)
    private val sand = Color4.rgb(0.93, 0.80, 0.55)
    private val sandDark = Color4.rgb(0.80, 0.65, 0.40)

    private fun mat(c: Color4) = Material.pbr(c, rough = 0.7f)
    private fun shape(g: Geometry, c: Color4, name: String? = null) = Node(name, g.also { it.materials = listOf(mat(c)) })

    fun crab(kind: CrabKind): Node {
        val root = Node("crab")
        val body = Node("body")
        root.addChild(body)
        val colour = when (kind) {
            CrabKind.NORMAL -> shellRed
            CrabKind.JUMPY -> Color4.rgb(0.98, 0.62, 0.18)
            CrabKind.SHELL -> shellRed
            CrabKind.KING -> Color4.rgb(0.80, 0.16, 0.22)
        }
        val r = kind.radius
        val shell = shape(Geometry.sphere(r, 24), colour)
        shell.scale = vec3(1.25, 0.55, 0.9)
        shell.position = vec3(0, r * 0.75, 0)
        body.addChild(shell)

        // Eyes on stalks, at the front.
        for (side in listOf(-1f, 1f)) {
            val stalk = shape(Geometry.cylinder(r * 0.08, r * 0.5, 8), shellDark)
            stalk.position = vec3(side * r * 0.3, r * 1.15, r * 0.55)
            body.addChild(stalk)
            val eye = shape(Geometry.sphere(r * 0.16, 12), Color4.WHITE)
            eye.position = vec3(side * r * 0.3, r * 1.45, r * 0.58)
            body.addChild(eye)
            val pupil = shape(Geometry.sphere(r * 0.08, 8), Color4.BLACK)
            pupil.position = vec3(side * r * 0.3, r * 1.47, r * 0.72)
            body.addChild(pupil)
        }

        // Claws: an arm and a pincer each side, held out in front.
        for (side in listOf(-1f, 1f)) {
            val arm = shape(Geometry.capsule(r * 0.12, r * 0.8, 10), colour, if (side < 0) "armL" else "armR")
            arm.position = vec3(side * r * 0.95, r * 0.75, r * 0.55)
            arm.euler = vec3(PI / 2.6, 0, side * 0.8f)
            body.addChild(arm)
            val claw = shape(Geometry.sphere(r * 0.32, 14), colour, if (side < 0) "clawL" else "clawR")
            claw.scale = vec3(0.8, 0.6, 1.1)
            claw.position = vec3(side * r * 1.25, r * 0.95, r * 0.95)
            body.addChild(claw)
        }

        // Three legs a side; the game swings them as the crab walks.
        for (side in listOf(-1f, 1f)) for (k in 0 until 3) {
            val hip = Node("leg")
            hip.position = vec3(side * r * 0.9, r * 0.6, r * (0.25f - k * 0.3f))
            hip.tags["side"] = side
            hip.tags["phase"] = k * 2.1f + (if (side > 0) PI.toFloat() else 0f)
            val leg = shape(Geometry.capsule(r * 0.07, r * 0.9, 8), shellDark)
            leg.position = vec3(side * r * 0.3, -r * 0.25, 0)
            leg.euler = vec3(0, 0, side * 1.0f)
            hip.addChild(leg)
            body.addChild(hip)
        }

        if (kind == CrabKind.SHELL) {
            // A spiral shell on its back that cracks off on the first hit.
            val back = shape(Geometry.cone(r * 0.1, r * 0.75, r * 0.9, 18), Color4.rgb(0.78, 0.84, 0.92), "armour")
            back.position = vec3(0, r * 1.35, -r * 0.1)
            body.addChild(back)
            val ring = shape(Geometry.torus(r * 0.55, r * 0.1, 20, 8), Color4.rgb(0.55, 0.65, 0.80), "armour")
            ring.position = vec3(0, r * 1.05, -r * 0.1)
            body.addChild(ring)
        }
        if (kind == CrabKind.KING) {
            val gold = Material.pbr(Color4.rgb(1.0, 0.78, 0.15), rough = 0.3f, metal = 0.8f)
            val crown = Node("crown", Geometry.tube(r * 0.32, r * 0.38, r * 0.3, 24).also { it.materials = listOf(gold) })
            crown.position = vec3(0, r * 1.25, 0)
            body.addChild(crown)
            for (k in 0 until 5) {
                val a = k / 5f * 2 * PI.toFloat()
                val spike = Node(null, Geometry.cone(0, r * 0.08, r * 0.2, 8).also { it.materials = listOf(gold) })
                spike.position = vec3(sin(a) * r * 0.35, r * 1.5, cos(a) * r * 0.35)
                body.addChild(spike)
            }
        }
        root.enumerate { it.hitTestable = false }
        return root
    }

    fun castle(): Node {
        val root = Node("castle")
        val apron = shape(Geometry.cylinder(0.2, 0.006, 40), sandDark)
        apron.position = vec3(0, 0.003, 0)
        root.addChild(apron)
        var y = 0f
        for ((r, h) in listOf(0.12f to 0.08f, 0.085f to 0.07f, 0.055f to 0.06f)) {
            val tier = shape(Geometry.cylinder(r, h, 32), sand)
            tier.position = vec3(0, y + h / 2, 0)
            root.addChild(tier)
            // Crenellations round the top of each tier.
            for (k in 0 until 8) {
                val a = k / 8f * 2 * PI.toFloat()
                val merlon = shape(Geometry.box(r * 0.3, 0.02, r * 0.3), sand)
                merlon.position = vec3(sin(a) * r * 0.85, y + h + 0.01f, cos(a) * r * 0.85)
                root.addChild(merlon)
            }
            y += h
        }
        for (k in 0 until 4) {
            val a = (k / 4f + 0.125f) * 2 * PI.toFloat()
            val tower = shape(Geometry.cylinder(0.028, 0.11, 16), sand)
            tower.position = vec3(sin(a) * 0.125, 0.055, cos(a) * 0.125)
            root.addChild(tower)
            val roof = shape(Geometry.cone(0, 0.036, 0.05, 16), sandDark)
            roof.position = vec3(sin(a) * 0.125, 0.135, cos(a) * 0.125)
            root.addChild(roof)
        }
        val door = shape(Geometry.cylinder(0.025, 0.002, 16), Color4.rgb(0.35, 0.25, 0.15))
        door.euler = vec3(PI / 2, 0, 0)
        door.position = vec3(0, 0.03, 0.121)
        root.addChild(door)
        val pole = shape(Geometry.cylinder(0.003, 0.12, 6), Color4.WHITE)
        pole.position = vec3(0, y + 0.06f, 0)
        root.addChild(pole)
        val flag = Node("flag", Geometry.plane(0.06, 0.035).also {
            it.materials = listOf(Material.constant(Color4.rgb(0.95, 0.25, 0.2)).also { m -> m.doubleSided = true })
        })
        flag.position = vec3(0.03, y + 0.1f, 0)
        root.addChild(flag)
        root.enumerate { it.hitTestable = false }
        return root
    }

    fun ammo(kind: Ammo): Node {
        val node = when (kind) {
            Ammo.JANDAL -> {
                val root = Node("jandal")
                val sole = shape(Geometry.box(0.045, 0.012, 0.11), Color4.rgb(0.15, 0.55, 0.95))
                root.addChild(sole)
                val strap = shape(Geometry.torus(0.016, 0.004, 16, 6), Color4.rgb(0.98, 0.85, 0.2))
                strap.position = vec3(0, 0.008, 0.01)
                strap.euler = vec3(0, 0, PI / 2)
                strap.scale = vec3(1, 1, 1.4)
                root.addChild(strap)
                root
            }
            Ammo.BEACH_BALL -> Node("ball", Geometry.sphere(0.045, 24).also {
                it.materials = listOf(Material.pbr(Color4.WHITE, rough = 0.35f).also { m -> m.texture = beachBallTexture })
            })
            Ammo.WATER_BOMB -> Node("bomb", Geometry.sphere(0.035, 18).also {
                it.materials = listOf(Material.pbr(Color4.rgb(0.25, 0.6, 1.0, 0.85), rough = 0.15f))
            })
        }
        node.enumerate { it.hitTestable = false }
        return node
    }

    private val beachBallTexture by lazy {
        val colours = listOf(Color4.rgb(0.95, 0.2, 0.2), Color4.WHITE, Color4.rgb(0.2, 0.5, 1.0), Color4.WHITE,
            Color4.rgb(1.0, 0.85, 0.1), Color4.WHITE)
        Texture(Pictures.draw(192, 64) { c ->
            colours.forEachIndexed { i, col -> c.drawRect(i * 32f, 0f, i * 32f + 32f, 64f, Paint().apply { color = col.argb() }) }
        })
    }

    private fun hex(v: Int) = Color4.rgb(((v shr 16) and 0xff) / 255.0, ((v shr 8) and 0xff) / 255.0, (v and 0xff) / 255.0)

    /** A prize to put on the floor, about as wide as its `radius` (metres at floor size). It faces +z. */
    fun prize(p: ArPrize): Node {
        val root = Node("prize")
        val c = hex(p.colour); val t = hex(p.trim)
        val r = p.radius
        fun add(g: Geometry, col: Color4, x: Number, y: Number, z: Number, euler: Vec3 = Vec3.ZERO): Node {
            val n = shape(g, col)
            n.position = vec3(x, y, z)
            n.euler = euler
            root.addChild(n)
            return n
        }
        val half = (PI / 2).toFloat()
        when (p.shape) {
            ArPrize.Shape.PAIR -> for (x in listOf(-0.035f, 0.035f)) {
                add(Geometry.box(0.05, 0.012, 0.13), c, x, 0.006, 0)
                add(Geometry.torus(0.016, 0.004, 16, 6), t, x, 0.016, 0.02, vec3(0, 0, half))
            }
            ArPrize.Shape.LOUNGER -> {
                add(Geometry.box(0.2, 0.02, 0.42), c, 0, 0.08, 0.04)
                add(Geometry.box(0.2, 0.02, 0.2), t, 0, 0.15, -0.2, vec3(-0.9, 0, 0))
                for ((x, z) in listOf(-0.09f to 0.2f, 0.09f to 0.2f, -0.09f to -0.15f, 0.09f to -0.15f))
                    add(Geometry.cylinder(0.006, 0.08, 8), t, x, 0.04, z)
            }
            ArPrize.Shape.BOX -> {
                add(Geometry.box(r * 1.6f, r * 0.9f, r * 1.1f), c, 0, r * 0.45f, 0)
                add(Geometry.box(r * 1.65f, r * 0.15f, r * 1.15f), t, 0, r * 0.95f, 0)
            }
            ArPrize.Shape.UMBRELLA -> {
                add(Geometry.cylinder(0.008, 0.5, 8), t, 0, 0.25, 0)
                add(Geometry.cone(0, r, 0.12, 24), c, 0, 0.5, 0)
                add(Geometry.cylinder(r * 0.35f, 0.004, 24), t, 0, 0.002, 0)
            }
            ArPrize.Shape.BOARD -> {
                add(Geometry.box(0.24, 0.03, r * 2), c, 0, 0.015, 0)
                add(Geometry.box(0.245, 0.008, 0.05), t, 0, 0.032, r * 0.7f)
            }
            ArPrize.Shape.WALL -> {
                val panels = 6
                val w = r * 2 / panels
                for (k in 0 until panels) add(Geometry.box(w, 0.22, 0.01), if (k % 2 == 0) c else t, -r + w * (k + 0.5f), 0.11, 0)
                for (k in 0..panels) add(Geometry.cylinder(0.006, 0.26, 6), hex(0x8a6a44), -r + w * k, 0.13, 0.008)
            }
            ArPrize.Shape.SACK -> {
                add(Geometry.sphere(r * 0.8f, 20), c, 0, r * 0.85f, 0).scale = vec3(1, 1.15, 1)
                add(Geometry.torus(r * 0.25f, r * 0.06f, 16, 6), t, 0, r * 1.7f, 0)
                add(Geometry.box(r * 0.5f, r * 0.5f, r * 0.5f), hex(0x2f9d55), r * 0.2f, r * 1.95f, 0)
            }
            ArPrize.Shape.SLEIGH -> {
                add(Geometry.box(0.22, 0.12, 0.42), c, 0, 0.1, 0)
                add(Geometry.box(0.22, 0.08, 0.1), c, 0, 0.19, -0.16)
                for (x in listOf(-0.1f, 0.1f)) add(Geometry.capsule(0.008, 0.5, 8), t, x, 0.02, 0, vec3(half, 0, 0))
            }
            ArPrize.Shape.REINDEER -> {
                add(Geometry.capsule(0.07, 0.3, 14), c, 0, 0.22, 0, vec3(half, 0, 0))
                for ((x, z) in listOf(-0.05f to 0.09f, 0.05f to 0.09f, -0.05f to -0.09f, 0.05f to -0.09f))
                    add(Geometry.cylinder(0.018, 0.16, 8), c, x, 0.08, z)
                add(Geometry.sphere(0.06, 14), c, 0, 0.34, 0.15)
                add(Geometry.sphere(0.022, 10), t, 0, 0.33, 0.21)
                for (x in listOf(-0.04f, 0.04f)) add(Geometry.cylinder(0.006, 0.1, 6), hex(0xe9d3a5), x, 0.42, 0.13)
            }
            ArPrize.Shape.BARBIE -> {
                add(Geometry.box(0.36, 0.1, 0.22), c, 0, 0.22, 0)
                add(Geometry.box(0.3, 0.01, 0.16), t, 0, 0.275, 0)
                for ((x, z) in listOf(-0.15f to 0.08f, 0.15f to 0.08f, -0.15f to -0.08f, 0.15f to -0.08f))
                    add(Geometry.cylinder(0.008, 0.17, 6), hex(0x555555), x, 0.085, z)
            }
            ArPrize.Shape.PAVLOVA -> {
                add(Geometry.cylinder(r * 0.9f, r * 0.55f, 24), c, 0, r * 0.275f, 0)
                for (k in 0 until 7) {
                    val a = k / 7f * 2 * PI.toFloat()
                    add(Geometry.sphere(r * 0.12f, 8), if (k % 2 == 0) t else hex(0x55a630), cos(a) * r * 0.55f, r * 0.6f, sin(a) * r * 0.55f)
                }
            }
            ArPrize.Shape.CROWN -> {
                add(Geometry.tube(0.085, 0.09, 0.05, 32), c, 0, 0.025, 0)
                add(Geometry.tube(0.088, 0.093, 0.012, 32), t, 0, 0.012, 0)
                for (k in 0 until 7) {
                    val a = k / 7f * 2 * PI.toFloat()
                    add(Geometry.cone(0, 0.022, 0.05, 12), c, cos(a) * 0.087f, 0.075, sin(a) * 0.087f)
                }
            }
        }
        root.enumerate { it.hitTestable = false }
        return root
    }

    /** A flat ring lying on the surface: where the castle will go, or where a throw will land. */
    fun ring(radius: Float, colour: Color4): Node {
        val n = Node("ring", Geometry.torus(radius, radius * 0.06, 40, 8).also {
            it.materials = listOf(Material.constant(colour))
        })
        n.hitTestable = false
        return n
    }

    /** Red tiles over everything the depth sensor found in the crabs' way (the scan view). */
    fun scanTiles(grid: ObstacleGrid): Node {
        val m = MeshBuilder()
        m.newElement()
        val h = grid.cell * 0.42f
        val y = 0.004f
        for (j in 0 until grid.size) for (i in 0 until grid.size) {
            if (!grid.isBlocked(i, j)) continue
            val x = grid.worldX(i) - grid.centreX; val z = grid.worldZ(j) - grid.centreZ
            val a = m.vertex(Vec3(x - h, y, z - h), Vec3.UP, 0f, 0f)
            val b = m.vertex(Vec3(x - h, y, z + h), Vec3.UP, 0f, 1f)
            val c = m.vertex(Vec3(x + h, y, z + h), Vec3.UP, 1f, 1f)
            val d = m.vertex(Vec3(x + h, y, z - h), Vec3.UP, 1f, 0f)
            m.quad(a, b, c, d)
        }
        val g = m.build()
        g.materials = listOf(Material.constant(Color4.rgb(1.0, 0.2, 0.25, 0.5)).also { it.doubleSided = true; it.blend = true })
        val n = Node("scan", g)
        n.hitTestable = false
        n.position = Vec3(grid.centreX, grid.surfaceY, grid.centreZ)
        return n
    }
}
