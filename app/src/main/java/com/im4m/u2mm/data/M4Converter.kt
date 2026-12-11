package com.im4m.u2mm.data

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.floor

/**
 * Menaruh mesh mod PC "M4RAZOR" ke slot CIVIC pada GEOMETRY.BIN Xbox.
 * Kunci objek dan titik pasang (13401A) Civic dipertahankan; ukuran file tetap sama.
 * Pemetaan tampilan di [LOOK] dibuat khusus untuk mod ini, belum berlaku untuk mod lain.
 */
object M4Converter {

    private data class Look(val texture: Long, val material: Long, val flags: Int, val u: Float? = null, val v: Float? = null)

    // satu titik cat polos (tengah atap Civic): UV asli mod mengenai area gelap atlas skin
    private val PAINT = Look(0x3C84D757, 0xD6D6080AL, 0x14180, 0.43f, 0.393f)
    private val BLACK = Look(0x67076CD2, 0x010CB64A, 0x4080, 0.014f, 0.996f)
    private val CHROME = Look(0x54949AFD, 0x54949AFD, 0x4180, 0.053f, 0.857f)
    private val SILVER = Look(0x54949AFD, 0x22719FA9, 0x4180, 0.053f, 0.857f)
    private val GLASS = Look(0x7B220DDF, 0x471A1DCA, 0xC180)
    private val HEADLAMP = Look(0x267D188C, 0xA6348EE3L, 0x14180)
    private val TAILLAMP = Look(0x000BCBBF, 0x33A26CB6, 0x14180)
    private val TIRE = Look(0xB58C6180L, 0x78743CA1, 0x4180)

    /** kunci tekstur PC -> tampilan Xbox */
    private val LOOK: Map<Long, Look> = mapOf(
        0xF62AC41EL to PAINT, 0xF62BB35DL to PAINT,
        0xBBFFCA76L to BLACK, 0xBBFFCA74L to BLACK, 0xE4183AF9L to BLACK, 0xB4F4B58CL to BLACK, 0xF62B3879L to BLACK,
        0x32283A11L to CHROME, 0xBBFFCA75L to CHROME, 0x86CCB359L to CHROME, 0x86A259AAL to CHROME, 0x029A22F7L to CHROME,
        0x7B220DDFL to GLASS, 0xA3C84791L to HEADLAMP, 0xDF0D0F04L to TAILLAMP,
        0xF62F0F01L to TIRE, 0xD8EA1EB5L to SILVER, 0xC6578696L to CHROME, 0x023147E4L to CHROME
    )

    private val KEEP = listOf("CIVIC_KIT00_FRONT_BRAKE", "CIVIC_KIT00_REAR_BRAKE") // M4 tidak punya rem
    private val CELL = mapOf('A' to 0.0, 'B' to 0.025, 'C' to 0.05, 'D' to 0.09) // penyederhanaan per LOD

    private class Group(val count: Int, val first: Int, val texture: Int)
    private class PcObject(val textures: LongArray, val vertices: ByteBuffer, val indices: IntArray, val groups: List<Group>)
    private class Vertex(val x: Float, val y: Float, val z: Float, val u: Float, val v: Float, val nx: Float, val ny: Float, val nz: Float)
    private class Part(val look: Look) {
        val vertices = ArrayList<Vertex>()
        val indices = ArrayList<Int>()
        val seen = HashMap<Any, Int>()
    }
    private class Chunk(val id: Int, val at: Int, val size: Int)

    private fun le(data: ByteArray): ByteBuffer = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)

    private fun chunks(data: ByteArray, start: Int = 0, end: Int = data.size, depth: Int = 0, out: MutableList<Chunk> = ArrayList()): List<Chunk> {
        val b = le(data)
        var at = start
        while (at + 8 <= end) {
            val id = b.getInt(at)
            val size = b.getInt(at + 4)
            if (size < 0 || size > end - at - 8) break
            out += Chunk(id, at + 8, size)
            if (id < 0 && depth < 4) chunks(data, at + 8, at + 8 + size, depth + 1, out)
            at += 8 + size
        }
        return out
    }

    private fun payloads(data: ByteArray, start: Int = 0): Map<Int, ByteArray> =
        chunks(data, start).associate { it.id to data.copyOfRange(it.at, it.at + it.size) }

    private fun unjdlz(data: ByteArray): ByteArray {
        if (data.size < 16 || String(data, 0, 4, Charsets.US_ASCII) != "JDLZ") throw IOException("Objek mod bukan JDLZ")
        val size = le(data).getInt(8)
        if (size <= 0 || size > 32 * 1024 * 1024) throw IOException("Ukuran objek mod tidak wajar")
        val out = ByteArray(size)
        var n = 0
        var at = 16
        var flags1 = 1
        var flags2 = 1
        fun byte(i: Int) = data[i].toInt() and 0xFF
        while (at < data.size && n < size) {
            if (flags1 == 1) flags1 = byte(at++) or 0x100
            if (flags2 == 1) flags2 = byte(at++) or 0x100
            if (flags1 and 1 != 0) {
                val first = byte(at)
                val second = byte(at + 1)
                at += 2
                val length: Int
                val back: Int
                if (flags2 and 1 != 0) {
                    length = (second or ((first and 0xF0) shl 4)) + 3
                    back = (first and 0x0F) + 1
                } else {
                    length = (first and 0x1F) + 3
                    back = (second or ((first and 0xE0) shl 3)) + 17
                }
                if (back > n) throw IOException("Data JDLZ rusak")
                repeat(minOf(length, size - n)) { out[n] = out[n - back]; n++ }
                flags2 = flags2 shr 1
            } else if (at < data.size) {
                out[n++] = data[at++]
            }
            flags1 = flags1 shr 1
        }
        if (n != size) throw IOException("Data JDLZ terpotong")
        return out
    }

    private fun readPc(file: ByteArray): Map<String, PcObject> {
        val table = chunks(file).firstOrNull { it.id == 0x134004 }
            ?: throw IOException("GEOMETRY.BIN mod tidak punya daftar objek")
        val b = le(file)
        val result = LinkedHashMap<String, PcObject>()
        for (k in 0 until table.size / 24) {
            val offset = b.getInt(table.at + k * 24 + 4)
            val packed = b.getInt(table.at + k * 24 + 8)
            val c = payloads(unjdlz(file.copyOfRange(offset, offset + packed)))
            fun get(id: Int) = c[id] ?: throw IOException("Objek mod tidak lengkap")
            val name = Regex("M4RAZOR_([A-Za-z0-9_]+)").find(String(get(0x134011), Charsets.ISO_8859_1))
                ?.groupValues?.get(1) ?: throw IOException("Ini bukan mod M4RAZOR")
            val head = le(get(0x134900))
            val groupCount = head.getInt(16)
            val triangles = head.getInt(36)
            val vertexCount = head.getInt(52)
            val vertexData = get(0x134B01)
            val vertices = ByteBuffer.wrap(vertexData.copyOfRange(vertexData.size - vertexCount * 36, vertexData.size))
                .order(ByteOrder.LITTLE_ENDIAN)
            val raw = le(get(0x134B03))
            var pad = 0
            while (raw.getShort(pad * 2).toInt() == 0x1111) pad++
            val indices = IntArray(triangles * 3) { raw.getShort((pad + it) * 2).toInt() and 0xFFFF }
            val g = le(get(0x134B02))
            val groups = List(groupCount) {
                val r = 4 + it * 60
                Group(g.getInt(r + 12), g.getInt(r + 52), g.get(r + 28).toInt() and 0xFF)
            }
            val keys = le(get(0x134012))
            val textures = LongArray(keys.capacity() / 8) { keys.getInt(it * 8).toLong() and 0xFFFFFFFFL }
            result[name] = PcObject(textures, vertices, indices, groups)
        }
        return result
    }

    /** Pembagian bulat ke bawah yang hasilnya sama persis dengan `//` pada Python. */
    private fun floorDivide(value: Double, divisor: Double): Long {
        val mod = value % divisor
        var div = (value - mod) / divisor
        if (mod != 0.0 && (divisor < 0) != (mod < 0)) div -= 1.0
        var result = floor(div)
        if (div - result > 0.5) result += 1.0
        return result.toLong()
    }

    private fun meshFrom(obj: PcObject, cell: Double): List<Part> {
        val parts = LinkedHashMap<Look, Part>()
        for (group in obj.groups) {
            val look = LOOK[obj.textures[group.texture]] ?: throw IOException("Tekstur mod tidak dikenal")
            val part = parts.getOrPut(look) { Part(look) }
            var k = group.first
            while (k < group.first + group.count) {
                val tri = IntArray(3) { corner ->
                    val old = obj.indices[k + corner]
                    val p = old * 36
                    val v = obj.vertices
                    val x = v.getFloat(p)
                    val y = v.getFloat(p + 4)
                    val z = v.getFloat(p + 8)
                    val key: Any = if (cell == 0.0) old else Triple(
                        floorDivide(x.toDouble(), cell), floorDivide(y.toDouble(), cell), floorDivide(z.toDouble(), cell)
                    )
                    part.seen.getOrPut(key) {
                        part.vertices += Vertex(
                            x, y, z, look.u ?: v.getFloat(p + 28), look.v ?: v.getFloat(p + 32),
                            v.getFloat(p + 12), v.getFloat(p + 16), v.getFloat(p + 20)
                        )
                        part.vertices.size - 1
                    }
                }
                if (tri[0] != tri[1] && tri[1] != tri[2] && tri[0] != tri[2]) tri.forEach { part.indices += it }
                k += 3
            }
        }
        // kaca digambar terakhir
        return parts.values.filter { it.indices.isNotEmpty() }.sortedBy { it.look.flags and 0x8000 }
    }

    private fun emptyMesh(): List<Part> = listOf(Part(BLACK).apply {
        repeat(3) {
            vertices += Vertex(0f, 0f, 0f, 0f, 0f, 0f, 0f, 1f)
            indices += it
        }
    })

    private fun bounds(vertices: List<Vertex>): Pair<FloatArray, FloatArray> {
        val first = vertices[0]
        val low = floatArrayOf(first.x, first.y, first.z)
        val high = low.copyOf()
        for (v in vertices) {
            val p = floatArrayOf(v.x, v.y, v.z)
            for (i in 0..2) {
                if (p[i] < low[i]) low[i] = p[i]
                if (p[i] > high[i]) high[i] = p[i]
            }
        }
        return low to high
    }

    private fun buffer(size: Int): ByteBuffer = ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN)

    private fun buildObject(old: ByteArray, mesh: List<Part>): ByteArray {
        val kids = payloads(old, 8)
        val textures = mesh.map { it.look.texture }.distinct()
        val materials = mesh.map { it.look.material }.distinct()
        val vertices = ArrayList<Vertex>()
        val indices = ArrayList<Int>()
        val groups = buffer(64 * mesh.size)
        for (part in mesh) {
            val base = vertices.size
            val (low, high) = bounds(part.vertices)
            val at = groups.position()
            low.forEach { groups.putFloat(it) }
            high.forEach { groups.putFloat(it) }
            groups.putInt(part.indices.size)
            groups.putInt(textures.indexOf(part.look.texture))
            groups.putInt(part.look.flags)
            groups.putInt(indices.size)
            groups.putInt(0)
            groups.putInt(materials.indexOf(part.look.material))
            groups.position(at + 64)
            vertices.addAll(part.vertices)
            part.indices.forEach { indices += base + it }
        }
        if (vertices.size >= 65536) throw IOException("Objek terlalu besar")

        val head = kids[0x134011]?.copyOf() ?: throw IOException("Objek Civic tidak lengkap")
        val (low, high) = bounds(vertices)
        le(head).apply {
            putInt(0x14, indices.size / 3)
            put(0x19, textures.size.toByte())
            put(0x1A, materials.size.toByte())
            for (i in 0..2) {
                putFloat(0x20 + i * 4, low[i])
                putFloat(0x30 + i * 4, high[i])
            }
        }

        val out = ByteArrayOutputStream()
        out.write(ByteArray(8))
        fun add(id: Int, data: ByteArray, align: Int = 0) { // align: posisi data harus kelipatan ini
            val pad = if (align == 0) 0 else Math.floorMod(-(out.size() + 8), align)
            out.write(buffer(8).putInt(id).putInt(pad + data.size).array())
            repeat(pad) { out.write(0x11) }
            out.write(data)
        }
        fun keys(list: List<Long>) = buffer(list.size * 8).also { b ->
            list.forEach { b.putInt(it.toInt()).putInt(0) }
        }.array()

        add(0x134011, head)
        add(0x134012, keys(textures))
        add(0x134013, keys(materials))
        kids[0x13401A]?.let { mounts ->
            var skip = 0
            while (skip + 4 <= mounts.size && le(mounts).getInt(skip) == 0x11111111) skip += 4
            add(0x13401A, mounts.copyOfRange(skip, mounts.size), 16)
        }
        val start = out.size()
        out.write(ByteArray(8))
        add(0x134B00, buffer(52).putInt(15).putInt(0x4180 or (vertices.size shl 16)).putInt(mesh.size or (32 shl 16)).array(), 16)
        val vertexData = buffer(vertices.size * 32)
        for (v in vertices) {
            vertexData.putFloat(v.x).putFloat(v.y).putFloat(v.z).putFloat(v.u).putFloat(v.v)
            vertexData.putFloat(v.nx).putFloat(v.ny).putFloat(v.nz)
        }
        add(0x134B01, vertexData.array(), 128)
        add(0x134B02, groups.array(), 16)
        val indexData = buffer((indices.size * 2 + 3) / 4 * 4)
        indices.forEach { indexData.putShort(it.toShort()) }
        add(0x134B03, indexData.array(), 16)

        val result = out.toByteArray()
        le(result).apply {
            putInt(start, 0x80134100.toInt())
            putInt(start + 4, result.size - start - 8)
            putInt(0, 0x80134010.toInt())
            putInt(4, result.size - 8)
        }
        return result
    }

    @Throws(IOException::class)
    fun convert(pcGeometry: ByteArray, civicGeometry: ByteArray): ByteArray {
        val pc = readPc(pcGeometry)
        val table = chunks(civicGeometry).first { it.id == 0x134004 }
        val source = le(civicGeometry)
        val records = List(table.size / 24) { k -> IntArray(6) { source.getInt(table.at + k * 24 + it * 4) } }
        val order = records.sortedBy { it[1] }
        val first = order[0][1]
        val rootEnd = 8 + source.getInt(4)
        val out = ByteArrayOutputStream(civicGeometry.size)
        out.write(civicGeometry, 0, first)
        fun filler(length: Int) { // chunk kosong sepanjang [length] termasuk kepalanya
            out.write(buffer(8).putInt(0).putInt(length - 8).array())
            out.write(ByteArray(length - 8))
        }
        val used = HashSet<String>()
        for (record in order) {
            val old = civicGeometry.copyOfRange(record[1], record[1] + record[2])
            val head = payloads(old, 8).getValue(0x134011)
            var end = 0xA4
            while (end < head.size && head[end] != 0.toByte()) end++
            val name = String(head, 0xA4, end - 0xA4, Charsets.US_ASCII)
            val from = name.drop("CIVIC_".length)
            val mod = pc[from]
            val new = when {
                mod != null -> buildObject(old, meshFrom(mod, CELL.getValue(from.last()))).also { used += from }
                KEEP.any { name.startsWith(it) } -> old
                else -> buildObject(old, emptyMesh())
            }
            var gap = Math.floorMod(-out.size(), 128)
            if (gap > 0) {
                if (gap < 8) gap += 128
                filler(gap)
            }
            record[1] = out.size()
            record[2] = new.size
            record[3] = new.size
            out.write(new)
        }
        if (used != pc.keys) throw IOException("Sebagian objek mod tidak punya pasangan di Civic")
        val spare = rootEnd - out.size()
        if (spare < 8) throw IOException("Model tidak muat di slot Civic")
        filler(spare)
        out.write(civicGeometry, rootEnd, civicGeometry.size - rootEnd)
        val result = out.toByteArray()
        val target = le(result)
        records.forEachIndexed { k, record ->
            record.forEachIndexed { i, value -> target.putInt(table.at + k * 24 + i * 4, value) }
        }
        return result
    }
}
