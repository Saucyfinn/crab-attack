package com.saucyfinn.crabattack.ar.scene

/**
 * Merges every geometry under this node into one mesh per material, with the
 * transforms baked in (SceneKit's flattenedClone). For scenery that never moves:
 * hundreds of boxes become a handful of draws.
 */
fun Node.flattened(): Node {
    class Group { val pos = FloatList(); val nor = FloatList(); val uv = FloatList(); val idx = IntList(); var count = 0 }
    val groups = LinkedHashMap<Material, Group>()

    fun visit(n: Node, parentWorld: FloatArray) {
        if (n.isHidden) return
        val m = Mat4.multiply(parentWorld, n.localMatrix())
        val g = n.geometry
        if (g != null) {
            val nm = Mat4.normalMatrix(m)
            for (e in g.elements.indices) {
                val el = g.elements[e]
                if (el.isEmpty()) continue
                val grp = groups.getOrPut(g.material(e)) { Group() }
                val remap = HashMap<Int, Int>()
                for (old in el) {
                    val ni = remap.getOrPut(old) {
                        val p = Mat4.transformPoint(m, Vec3(g.positions[old * 3], g.positions[old * 3 + 1], g.positions[old * 3 + 2]))
                        val nx = g.normals[old * 3]; val ny = g.normals[old * 3 + 1]; val nz = g.normals[old * 3 + 2]
                        val nn = Vec3(nm[0] * nx + nm[3] * ny + nm[6] * nz, nm[1] * nx + nm[4] * ny + nm[7] * nz,
                            nm[2] * nx + nm[5] * ny + nm[8] * nz).normalized()
                        grp.pos.add(p.x); grp.pos.add(p.y); grp.pos.add(p.z)
                        grp.nor.add(nn.x); grp.nor.add(nn.y); grp.nor.add(nn.z)
                        grp.uv.add(g.uvs.getOrElse(old * 2) { 0f }); grp.uv.add(g.uvs.getOrElse(old * 2 + 1) { 0f })
                        grp.count += 1
                        grp.count - 1
                    }
                    grp.idx.add(ni)
                }
            }
        }
        for (c in n.children) visit(c, m)
    }
    visit(this, Mat4.identity())

    val out = Node(name)
    for ((material, grp) in groups) {
        val geo = Geometry(grp.pos.toArray(), grp.nor.toArray(), grp.uv.toArray(), listOf(grp.idx.toArray()))
        geo.materials = listOf(material)
        out.addChild(Node(null, geo))
    }
    return out
}
