import ARKit
import SceneKit
import UIKit

/// The game's 3D pieces, made of simple shapes like the beach game's drawings (CrabModels.kt on Android).
/// Sizes are in metres at floor size; the game scales the nodes on a table.
///
/// A crab faces +z (its eyes) and walks sideways along its own x axis, like a real crab.
enum ARCrabModels {
    private static let shellRed = UIColor(red: 0.93, green: 0.33, blue: 0.20, alpha: 1)
    private static let shellDark = UIColor(red: 0.70, green: 0.20, blue: 0.12, alpha: 1)
    private static let sand = UIColor(red: 0.93, green: 0.80, blue: 0.55, alpha: 1)
    private static let sandDark = UIColor(red: 0.80, green: 0.65, blue: 0.40, alpha: 1)

    private static func material(_ colour: UIColor, constant: Bool = false) -> SCNMaterial {
        let m = SCNMaterial()
        m.diffuse.contents = colour
        m.lightingModel = constant ? .constant : .physicallyBased
        m.roughness.contents = 0.7
        return m
    }

    private static func shape(_ geometry: SCNGeometry, _ colour: UIColor, _ name: String? = nil) -> SCNNode {
        geometry.materials = [material(colour)]
        let node = SCNNode(geometry: geometry)
        node.name = name
        return node
    }

    static func crab(_ kind: CrabKind) -> SCNNode {
        let root = SCNNode()
        root.name = "crab"
        let body = SCNNode()
        body.name = "body"
        root.addChildNode(body)
        let colour: UIColor
        switch kind {
        case .normal, .shell: colour = shellRed
        case .jumpy: colour = UIColor(red: 0.98, green: 0.62, blue: 0.18, alpha: 1)
        case .king: colour = UIColor(red: 0.80, green: 0.16, blue: 0.22, alpha: 1)
        }
        let r = CGFloat(kind.radius)
        let shell = shape(SCNSphere(radius: r), colour)
        shell.scale = SCNVector3(1.25, 0.55, 0.9)
        shell.position = SCNVector3(0, Float(r * 0.75), 0)
        body.addChildNode(shell)

        for side: CGFloat in [-1, 1] {
            let stalk = shape(SCNCylinder(radius: r * 0.08, height: r * 0.5), shellDark)
            stalk.position = SCNVector3(Float(side * r * 0.3), Float(r * 1.15), Float(r * 0.55))
            body.addChildNode(stalk)
            let eye = shape(SCNSphere(radius: r * 0.16), .white)
            eye.position = SCNVector3(Float(side * r * 0.3), Float(r * 1.45), Float(r * 0.58))
            body.addChildNode(eye)
            let pupil = shape(SCNSphere(radius: r * 0.08), .black)
            pupil.position = SCNVector3(Float(side * r * 0.3), Float(r * 1.47), Float(r * 0.72))
            body.addChildNode(pupil)

            let arm = shape(SCNCapsule(capRadius: r * 0.12, height: r * 0.8), colour)
            arm.position = SCNVector3(Float(side * r * 0.95), Float(r * 0.75), Float(r * 0.55))
            arm.eulerAngles = SCNVector3(Float.pi / 2.6, 0, Float(side) * 0.8)
            body.addChildNode(arm)
            let claw = shape(SCNSphere(radius: r * 0.32), colour, side < 0 ? "clawL" : "clawR")
            claw.scale = SCNVector3(0.8, 0.6, 1.1)
            claw.position = SCNVector3(Float(side * r * 1.25), Float(r * 0.95), Float(r * 0.95))
            body.addChildNode(claw)

            // Three legs a side; the game swings them as the crab walks.
            for k in 0..<3 {
                let hip = SCNNode()
                hip.name = "leg"
                hip.position = SCNVector3(Float(side * r * 0.9), Float(r * 0.6), Float(r * (0.25 - CGFloat(k) * 0.3)))
                hip.setValue(Float(side), forKey: "side")
                hip.setValue(Float(k) * 2.1 + (side > 0 ? Float.pi : 0), forKey: "phase")
                let leg = shape(SCNCapsule(capRadius: r * 0.07, height: r * 0.9), shellDark)
                leg.position = SCNVector3(Float(side * r * 0.3), Float(-r * 0.25), 0)
                leg.eulerAngles = SCNVector3(0, 0, Float(side) * 1.0)
                hip.addChildNode(leg)
                body.addChildNode(hip)
            }
        }

        if kind == .shell {
            // A spiral shell on its back that cracks off on the first hit.
            let back = shape(SCNCone(topRadius: r * 0.1, bottomRadius: r * 0.75, height: r * 0.9),
                             UIColor(red: 0.78, green: 0.84, blue: 0.92, alpha: 1), "armour")
            back.position = SCNVector3(0, Float(r * 1.35), Float(-r * 0.1))
            body.addChildNode(back)
            let ring = shape(SCNTorus(ringRadius: r * 0.55, pipeRadius: r * 0.1),
                             UIColor(red: 0.55, green: 0.65, blue: 0.80, alpha: 1), "armour")
            ring.position = SCNVector3(0, Float(r * 1.05), Float(-r * 0.1))
            body.addChildNode(ring)
        }
        if kind == .king {
            let gold = SCNMaterial()
            gold.diffuse.contents = UIColor(red: 1, green: 0.78, blue: 0.15, alpha: 1)
            gold.lightingModel = .physicallyBased
            gold.metalness.contents = 0.8
            gold.roughness.contents = 0.3
            let band = SCNTube(innerRadius: r * 0.32, outerRadius: r * 0.38, height: r * 0.3)
            band.materials = [gold]
            let crown = SCNNode(geometry: band)
            crown.position = SCNVector3(0, Float(r * 1.25), 0)
            body.addChildNode(crown)
            for k in 0..<5 {
                let a = Float(k) / 5 * 2 * .pi
                let cone = SCNCone(topRadius: 0, bottomRadius: r * 0.08, height: r * 0.2)
                cone.materials = [gold]
                let spike = SCNNode(geometry: cone)
                spike.position = SCNVector3(sin(a) * Float(r) * 0.35, Float(r * 1.5), cos(a) * Float(r) * 0.35)
                body.addChildNode(spike)
            }
        }
        return root
    }

    static func castle() -> SCNNode {
        let root = SCNNode()
        root.name = "castle"
        let apron = shape(SCNCylinder(radius: 0.2, height: 0.006), sandDark)
        apron.position = SCNVector3(0, 0.003, 0)
        root.addChildNode(apron)
        var y: Float = 0
        for (r, h) in [(Float(0.12), Float(0.08)), (0.085, 0.07), (0.055, 0.06)] {
            let tier = shape(SCNCylinder(radius: CGFloat(r), height: CGFloat(h)), sand)
            tier.position = SCNVector3(0, y + h / 2, 0)
            root.addChildNode(tier)
            for k in 0..<8 {
                let a = Float(k) / 8 * 2 * .pi
                let merlon = shape(SCNBox(width: CGFloat(r * 0.3), height: 0.02, length: CGFloat(r * 0.3), chamferRadius: 0), sand)
                merlon.position = SCNVector3(sin(a) * r * 0.85, y + h + 0.01, cos(a) * r * 0.85)
                root.addChildNode(merlon)
            }
            y += h
        }
        for k in 0..<4 {
            let a = (Float(k) / 4 + 0.125) * 2 * .pi
            let tower = shape(SCNCylinder(radius: 0.028, height: 0.11), sand)
            tower.position = SCNVector3(sin(a) * 0.125, 0.055, cos(a) * 0.125)
            root.addChildNode(tower)
            let roof = shape(SCNCone(topRadius: 0, bottomRadius: 0.036, height: 0.05), sandDark)
            roof.position = SCNVector3(sin(a) * 0.125, 0.135, cos(a) * 0.125)
            root.addChildNode(roof)
        }
        let door = shape(SCNCylinder(radius: 0.025, height: 0.002), UIColor(red: 0.35, green: 0.25, blue: 0.15, alpha: 1))
        door.eulerAngles.x = .pi / 2
        door.position = SCNVector3(0, 0.03, 0.121)
        root.addChildNode(door)
        let pole = shape(SCNCylinder(radius: 0.003, height: 0.12), .white)
        pole.position = SCNVector3(0, y + 0.06, 0)
        root.addChildNode(pole)
        let cloth = SCNPlane(width: 0.06, height: 0.035)
        let red = material(UIColor(red: 0.95, green: 0.25, blue: 0.2, alpha: 1), constant: true)
        red.isDoubleSided = true
        cloth.materials = [red]
        let flag = SCNNode(geometry: cloth)
        flag.position = SCNVector3(0.03, y + 0.1, 0)
        root.addChildNode(flag)
        return root
    }

    static func ammo(_ kind: Ammo) -> SCNNode {
        switch kind {
        case .jandal:
            let root = SCNNode()
            root.addChildNode(shape(SCNBox(width: 0.045, height: 0.012, length: 0.11, chamferRadius: 0.004),
                                    UIColor(red: 0.15, green: 0.55, blue: 0.95, alpha: 1)))
            let strap = shape(SCNTorus(ringRadius: 0.016, pipeRadius: 0.004), UIColor(red: 0.98, green: 0.85, blue: 0.2, alpha: 1))
            strap.position = SCNVector3(0, 0.008, 0.01)
            strap.eulerAngles.z = .pi / 2
            strap.scale = SCNVector3(1, 1, 1.4)
            root.addChildNode(strap)
            return root
        case .beachBall:
            let ball = SCNSphere(radius: 0.045)
            let m = material(.white)
            m.diffuse.contents = beachBallImage
            m.roughness.contents = 0.35
            ball.materials = [m]
            return SCNNode(geometry: ball)
        case .waterBomb:
            let bomb = SCNSphere(radius: 0.035)
            let m = material(UIColor(red: 0.25, green: 0.6, blue: 1, alpha: 0.85))
            m.roughness.contents = 0.15
            bomb.materials = [m]
            return SCNNode(geometry: bomb)
        }
    }

    private static let beachBallImage: UIImage = {
        let colours: [UIColor] = [.systemRed, .white, .systemBlue, .white, .systemYellow, .white]
        return UIGraphicsImageRenderer(size: CGSize(width: 192, height: 64)).image { ctx in
            for (i, c) in colours.enumerated() {
                c.setFill()
                ctx.fill(CGRect(x: CGFloat(i) * 32, y: 0, width: 32, height: 64))
            }
        }
    }()

    private static func hex(_ v: UInt32) -> UIColor {
        UIColor(red: CGFloat((v >> 16) & 0xff) / 255, green: CGFloat((v >> 8) & 0xff) / 255, blue: CGFloat(v & 0xff) / 255, alpha: 1)
    }

    /// A prize to put on the floor, about as wide as its `radius` (metres at floor size). It faces +z.
    static func prize(_ p: ARPrize) -> SCNNode {
        let root = SCNNode()
        root.name = "prize"
        let c = hex(p.colour), t = hex(p.trim)
        let r = CGFloat(p.radius)
        func add(_ g: SCNGeometry, _ col: UIColor, _ x: CGFloat, _ y: CGFloat, _ z: CGFloat, euler: SCNVector3 = SCNVector3Zero) {
            let n = shape(g, col)
            n.position = SCNVector3(Float(x), Float(y), Float(z))
            n.eulerAngles = euler
            root.addChildNode(n)
        }
        switch p.shape {
        case .pair:
            for x: CGFloat in [-0.035, 0.035] {
                add(SCNBox(width: 0.05, height: 0.012, length: 0.13, chamferRadius: 0.005), c, x, 0.006, 0)
                add(SCNTorus(ringRadius: 0.016, pipeRadius: 0.004), t, x, 0.016, 0.02, euler: SCNVector3(0, 0, Float.pi / 2))
            }
        case .lounger:
            add(SCNBox(width: 0.2, height: 0.02, length: 0.42, chamferRadius: 0.005), c, 0, 0.08, 0.04)
            add(SCNBox(width: 0.2, height: 0.02, length: 0.2, chamferRadius: 0.005), t, 0, 0.15, -0.2, euler: SCNVector3(-0.9, 0, 0))
            for (x, z) in [(-0.09, 0.2), (0.09, 0.2), (-0.09, -0.15), (0.09, -0.15)] as [(CGFloat, CGFloat)] {
                add(SCNCylinder(radius: 0.006, height: 0.08), t, x, 0.04, z)
            }
        case .box:
            add(SCNBox(width: r * 1.6, height: r * 0.9, length: r * 1.1, chamferRadius: 0.01), c, 0, r * 0.45, 0)
            add(SCNBox(width: r * 1.65, height: r * 0.15, length: r * 1.15, chamferRadius: 0.01), t, 0, r * 0.95, 0)
        case .umbrella:
            add(SCNCylinder(radius: 0.008, height: 0.5), t, 0, 0.25, 0)
            add(SCNCone(topRadius: 0, bottomRadius: r, height: 0.12), c, 0, 0.5, 0)
            add(SCNCylinder(radius: r * 0.35, height: 0.004), t, 0, 0.002, 0)
        case .board:
            add(SCNBox(width: 0.24, height: 0.03, length: r * 2, chamferRadius: 0.015), c, 0, 0.015, 0)
            add(SCNBox(width: 0.245, height: 0.008, length: 0.05, chamferRadius: 0.004), t, 0, 0.032, r * 0.7)
        case .wall:
            let panels = 6
            for k in 0..<panels {
                let w = r * 2 / CGFloat(panels)
                add(SCNBox(width: w, height: 0.22, length: 0.01, chamferRadius: 0), k % 2 == 0 ? c : t, -r + w * (CGFloat(k) + 0.5), 0.11, 0)
            }
            for k in 0...panels { add(SCNCylinder(radius: 0.006, height: 0.26), hex(0x8a6a44), -r + r * 2 / CGFloat(panels) * CGFloat(k), 0.13, 0.008) }
        case .sack:
            let bag = shape(SCNSphere(radius: r * 0.8), c)
            bag.scale = SCNVector3(1, 1.15, 1)
            bag.position = SCNVector3(0, Float(r * 0.85), 0)
            root.addChildNode(bag)
            add(SCNTorus(ringRadius: r * 0.25, pipeRadius: r * 0.06), t, 0, r * 1.7, 0)
            add(SCNBox(width: r * 0.5, height: r * 0.5, length: r * 0.5, chamferRadius: 0.004), hex(0x2f9d55), r * 0.2, r * 1.95, 0)
        case .sleigh:
            add(SCNBox(width: 0.22, height: 0.12, length: 0.42, chamferRadius: 0.02), c, 0, 0.1, 0)
            add(SCNBox(width: 0.22, height: 0.08, length: 0.1, chamferRadius: 0.02), c, 0, 0.19, -0.16)
            for x: CGFloat in [-0.1, 0.1] {
                add(SCNCapsule(capRadius: 0.008, height: 0.5), t, x, 0.02, 0, euler: SCNVector3(Float.pi / 2, 0, 0))
            }
        case .reindeer:
            let body = shape(SCNCapsule(capRadius: 0.07, height: 0.3), c)
            body.eulerAngles = SCNVector3(Float.pi / 2, 0, 0)
            body.position = SCNVector3(0, 0.22, 0)
            root.addChildNode(body)
            for (x, z) in [(-0.05, 0.09), (0.05, 0.09), (-0.05, -0.09), (0.05, -0.09)] as [(CGFloat, CGFloat)] {
                add(SCNCylinder(radius: 0.018, height: 0.16), c, x, 0.08, z)
            }
            add(SCNSphere(radius: 0.06), c, 0, 0.34, 0.15)
            add(SCNSphere(radius: 0.022), t, 0, 0.33, 0.21)
            for x: CGFloat in [-0.04, 0.04] { add(SCNCylinder(radius: 0.006, height: 0.1), hex(0xe9d3a5), x, 0.42, 0.13) }
        case .barbie:
            add(SCNBox(width: 0.36, height: 0.1, length: 0.22, chamferRadius: 0.01), c, 0, 0.22, 0)
            add(SCNBox(width: 0.3, height: 0.01, length: 0.16, chamferRadius: 0), t, 0, 0.275, 0)
            for (x, z) in [(-0.15, 0.08), (0.15, 0.08), (-0.15, -0.08), (0.15, -0.08)] as [(CGFloat, CGFloat)] {
                add(SCNCylinder(radius: 0.008, height: 0.17), hex(0x555555), x, 0.085, z)
            }
        case .pavlova:
            add(SCNCylinder(radius: r * 0.9, height: r * 0.55), c, 0, r * 0.275, 0)
            for k in 0..<7 {
                let a = CGFloat(k) / 7 * 2 * .pi
                add(SCNSphere(radius: r * 0.12), k % 2 == 0 ? t : hex(0x55a630), cos(a) * r * 0.55, r * 0.6, sin(a) * r * 0.55)
            }
        case .crown:
            add(SCNTube(innerRadius: 0.085, outerRadius: 0.09, height: 0.05), c, 0, 0.025, 0)
            add(SCNTube(innerRadius: 0.088, outerRadius: 0.093, height: 0.012), t, 0, 0.012, 0)
            for k in 0..<7 {
                let a = CGFloat(k) / 7 * 2 * .pi
                add(SCNCone(topRadius: 0, bottomRadius: 0.022, height: 0.05), c, cos(a) * 0.087, 0.075, sin(a) * 0.087)
            }
        }
        return root
    }

    /// A flat ring lying on the surface: where the castle will go, or where a throw will land.
    static func ring(radius: Float, colour: UIColor) -> SCNNode {
        let torus = SCNTorus(ringRadius: CGFloat(radius), pipeRadius: CGFloat(radius * 0.06))
        torus.materials = [material(colour, constant: true)]
        return SCNNode(geometry: torus)
    }

    /// Red tiles over everything the depth sensor found in the crabs' way (the scan view).
    static func scanTiles(_ grid: ARCrabGrid) -> SCNNode? {
        var vertices: [SCNVector3] = []
        var indices: [UInt32] = []
        let h = grid.cell * 0.42
        for j in 0..<grid.size {
            for i in 0..<grid.size where grid.isBlocked(i, j) {
                let x = grid.worldX(i) - grid.centreX, z = grid.worldZ(j) - grid.centreZ
                let base = UInt32(vertices.count)
                vertices += [SCNVector3(x - h, 0.004, z - h), SCNVector3(x - h, 0.004, z + h),
                             SCNVector3(x + h, 0.004, z + h), SCNVector3(x + h, 0.004, z - h)]
                indices += [base, base + 1, base + 2, base, base + 2, base + 3]
            }
        }
        guard !vertices.isEmpty else { return nil }
        let geometry = SCNGeometry(sources: [SCNGeometrySource(vertices: vertices)],
                                   elements: [SCNGeometryElement(indices: indices, primitiveType: .triangles)])
        let m = material(UIColor(red: 1, green: 0.2, blue: 0.25, alpha: 0.5), constant: true)
        m.isDoubleSided = true
        geometry.materials = [m]
        let node = SCNNode(geometry: geometry)
        node.position = SCNVector3(grid.centreX, grid.surfaceY, grid.centreZ)
        return node
    }

    /// The LiDAR scene mesh as an invisible occluder, so crabs behind the sofa are hidden by it.
    static func occluder(for anchor: ARMeshAnchor) -> SCNGeometry {
        let mesh = anchor.geometry
        // Copied, because ARKit reuses its buffers as the mesh changes.
        let v = mesh.vertices
        let vertexData = Data(bytes: v.buffer.contents().advanced(by: v.offset), count: v.stride * v.count)
        let source = SCNGeometrySource(data: vertexData, semantic: .vertex, vectorCount: v.count, usesFloatComponents: true,
                                       componentsPerVector: 3, bytesPerComponent: MemoryLayout<Float>.size,
                                       dataOffset: 0, dataStride: v.stride)
        let f = mesh.faces
        let data = Data(bytes: f.buffer.contents(), count: f.count * f.indexCountPerPrimitive * f.bytesPerIndex)
        let element = SCNGeometryElement(data: data, primitiveType: .triangles, primitiveCount: f.count,
                                         bytesPerIndex: f.bytesPerIndex)
        let geometry = SCNGeometry(sources: [source], elements: [element])
        let m = SCNMaterial()
        m.colorBufferWriteMask = []
        m.isDoubleSided = true
        geometry.materials = [m]
        return geometry
    }
}
