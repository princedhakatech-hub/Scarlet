package dev.scarlet.shell

import java.nio.charset.StandardCharsets

/**
 * Pure Kotlin zero-dependency ISO/IEC 18004 QR Code encoder (Byte mode, ECC Level L).
 * Supports Versions 1..6 (up to 134 UTF-8 bytes — ideal for URLs, notes, Wi-Fi strings, shares).
 */
object ScarletQrEncoder {
    private data class VersionSpec(
        val version: Int,
        val totalDataCodewords: Int,
        val ecCodewordsPerBlock: Int,
        val blocks: Int,
        val alignCenters: IntArray
    )

    // ISO/IEC 18004 Table 9 (Error Correction Level L, single-block V1..V5, 2-block V6)
    private val SPECS = arrayOf(
        VersionSpec(1, 19, 7, 1, intArrayOf()),
        VersionSpec(2, 34, 10, 1, intArrayOf(6, 18)),
        VersionSpec(3, 55, 15, 1, intArrayOf(6, 22)),
        VersionSpec(4, 80, 20, 1, intArrayOf(6, 26)),
        VersionSpec(5, 108, 26, 1, intArrayOf(6, 30)),
        VersionSpec(6, 136, 18, 2, intArrayOf(6, 34))
    )

    // Format info strings for ECC L (01) + masks 0..7 (precomputed BCH + XOR 0x5412)
    private val FORMAT_INFO_L = intArrayOf(
        0x77C4, 0x72F3, 0x7DAA, 0x789D, 0x662F, 0x6318, 0x6C41, 0x6976
    )

    private val EXP = IntArray(512)
    private val LOG = IntArray(256)

    init {
        var x = 1
        for (i in 0 until 255) {
            EXP[i] = x
            LOG[x] = i
            x = x shl 1
            if (x and 0x100 != 0) x = x xor 0x11D
        }
        for (i in 255 until 512) EXP[i] = EXP[i - 255]
    }

    private fun gfMul(a: Int, b: Int): Int =
        if (a == 0 || b == 0) 0 else EXP[LOG[a] + LOG[b]]

    private fun rsGenerator(degree: Int): IntArray {
        var gen = intArrayOf(1)
        for (i in 0 until degree) {
            val next = IntArray(gen.size + 1)
            val root = EXP[i]
            for (j in gen.indices) {
                next[j] = next[j] xor gen[j]
                next[j + 1] = next[j + 1] xor gfMul(gen[j], root)
            }
            gen = next
        }
        return gen
    }

    private fun rsCompute(data: IntArray, ecLen: Int): IntArray {
        val gen = rsGenerator(ecLen)
        val rem = IntArray(ecLen)
        for (b in data) {
            val factor = b xor rem[0]
            System.arraycopy(rem, 1, rem, 0, ecLen - 1)
            rem[ecLen - 1] = 0
            for (j in 0 until ecLen) {
                rem[j] = rem[j] xor gfMul(gen[j + 1], factor)
            }
        }
        return rem
    }

    /** Returns a square Boolean matrix (true = dark module) or null if text > 134 bytes. */
    fun encode(text: String): Array<BooleanArray>? {
        val bytes = text.toByteArray(StandardCharsets.UTF_8)
        if (bytes.isEmpty()) return null
        val spec = SPECS.firstOrNull { 2 + bytes.size <= it.totalDataCodewords } ?: return null

        // Build bit stream: Byte mode (0100) + 8-bit length + payload + terminator + pad bytes
        val bits = StringBuilder(spec.totalDataCodewords * 8)
        bits.append("0100")
        bits.append(bytes.size.toString(2).padStart(8, '0'))
        for (b in bytes) {
            bits.append((b.toInt() and 0xFF).toString(2).padStart(8, '0'))
        }
        val maxBits = spec.totalDataCodewords * 8
        val termLen = minOf(4, maxBits - bits.length)
        repeat(termLen) { bits.append('0') }
        while (bits.length % 8 != 0) bits.append('0')

        val dataCodewords = IntArray(spec.totalDataCodewords)
        var cwIdx = 0
        var i = 0
        while (i < bits.length && cwIdx < dataCodewords.size) {
            dataCodewords[cwIdx++] = bits.substring(i, i + 8).toInt(2)
            i += 8
        }
        val pad = intArrayOf(0xEC, 0x11)
        var pIdx = 0
        while (cwIdx < dataCodewords.size) {
            dataCodewords[cwIdx++] = pad[pIdx and 1]
            pIdx++
        }

        // Split into RS blocks & interleave
        val blockLen = spec.totalDataCodewords / spec.blocks
        val dataBlocks = Array(spec.blocks) { b ->
            dataCodewords.copyOfRange(b * blockLen, (b + 1) * blockLen)
        }
        val ecBlocks = Array(spec.blocks) { b -> rsCompute(dataBlocks[b], spec.ecCodewordsPerBlock) }
        val stream = IntArray(spec.totalDataCodewords + spec.blocks * spec.ecCodewordsPerBlock)
        var outIdx = 0
        for (col in 0 until blockLen) {
            for (b in 0 until spec.blocks) stream[outIdx++] = dataBlocks[b][col]
        }
        for (col in 0 until spec.ecCodewordsPerBlock) {
            for (b in 0 until spec.blocks) stream[outIdx++] = ecBlocks[b][col]
        }

        val size = 17 + spec.version * 4
        val modules = Array(size) { BooleanArray(size) }
        val isFunc = Array(size) { BooleanArray(size) }

        fun setFunc(x: Int, y: Int, dark: Boolean) {
            if (x in 0 until size && y in 0 until size) {
                modules[y][x] = dark
                isFunc[y][x] = true
            }
        }

        // Finder patterns + separators
        fun drawFinder(ox: Int, oy: Int) {
            for (dy in -1..7) {
                for (dx in -1..7) {
                    val xx = ox + dx
                    val yy = oy + dy
                    if (xx !in 0 until size || yy !in 0 until size) continue
                    val dark = dx in 0..6 && dy in 0..6 && (
                        dx == 0 || dx == 6 || dy == 0 || dy == 6 || (dx in 2..4 && dy in 2..4)
                        )
                    setFunc(xx, yy, dark)
                }
            }
        }
        drawFinder(0, 0)
        drawFinder(size - 7, 0)
        drawFinder(0, size - 7)

        // Timing patterns
        for (k in 8 until size - 8) {
            val d = (k and 1) == 0
            setFunc(k, 6, d)
            setFunc(6, k, d)
        }

        // Alignment patterns (V2+)
        for (cy in spec.alignCenters) {
            for (cx in spec.alignCenters) {
                if ((cx == 6 && cy == 6) || (cx == 6 && cy == size - 7) || (cx == size - 7 && cy == 6)) continue
                for (dy in -2..2) {
                    for (dx in -2..2) {
                        val d = maxOf(kotlin.math.abs(dx), kotlin.math.abs(dy)) != 1
                        setFunc(cx + dx, cy + dy, d)
                    }
                }
            }
        }

        // Dark module & reserve format info areas
        setFunc(8, size - 8, true)
        for (k in 0..8) {
            if (!isFunc[8][k]) setFunc(k, 8, false)
            if (!isFunc[k][8]) setFunc(8, k, false)
        }
        for (k in 0..7) {
            if (!isFunc[8][size - 1 - k]) setFunc(size - 1 - k, 8, false)
            if (!isFunc[size - 1 - k][8]) setFunc(8, size - 1 - k, false)
        }

        // Place data bits (zigzag upward/downward right-to-left)
        val totalBits = stream.size * 8
        var bitPtr = 0
        var right = size - 1
        while (right >= 1) {
            if (right == 6) right--
            for (vert in 0 until size) {
                for (j in 0..1) {
                    val x = right - j
                    val upward = ((right + 1) and 2) == 0
                    val y = if (upward) size - 1 - vert else vert
                    if (!isFunc[y][x] && bitPtr < totalBits) {
                        val cw = stream[bitPtr ushr 3]
                        val bit = ((cw ushr (7 - (bitPtr and 7))) and 1) == 1
                        modules[y][x] = bit
                        bitPtr++
                    }
                }
            }
            right -= 2
        }

        // Pick lowest-penalty mask (0..7)
        var bestMask = 0
        var bestScore = Int.MAX_VALUE
        for (m in 0..7) {
            val cand = Array(size) { y -> BooleanArray(size) { x -> modules[y][x] } }
            applyMask(cand, isFunc, m)
            writeFormatInfo(cand, m)
            val s = penalty(cand)
            if (s < bestScore) {
                bestScore = s
                bestMask = m
            }
        }
        applyMask(modules, isFunc, bestMask)
        writeFormatInfo(modules, bestMask)
        return modules
    }

    private fun applyMask(m: Array<BooleanArray>, isFunc: Array<BooleanArray>, mask: Int) {
        val size = m.size
        for (y in 0 until size) {
            for (x in 0 until size) {
                if (isFunc[y][x]) continue
                val invert = when (mask) {
                    0 -> (x + y) % 2 == 0
                    1 -> y % 2 == 0
                    2 -> x % 3 == 0
                    3 -> (x + y) % 3 == 0
                    4 -> ((y / 2) + (x / 3)) % 2 == 0
                    5 -> ((x * y) % 2 + (x * y) % 3) == 0
                    6 -> (((x * y) % 2 + (x * y) % 3) % 2) == 0
                    else -> (((x + y) % 2 + (x * y) % 3) % 2) == 0
                }
                if (invert) m[y][x] = !m[y][x]
            }
        }
    }

    private fun writeFormatInfo(m: Array<BooleanArray>, mask: Int) {
        val size = m.size
        val bits = FORMAT_INFO_L[mask]
        for (i in 0..5) m[8][i] = ((bits ushr i) and 1) == 1
        m[8][7] = ((bits ushr 6) and 1) == 1
        m[8][8] = ((bits ushr 7) and 1) == 1
        m[7][8] = ((bits ushr 8) and 1) == 1
        for (i in 9..14) m[14 - i][8] = ((bits ushr i) and 1) == 1

        for (i in 0..7) m[size - 1 - i][8] = ((bits ushr i) and 1) == 1
        for (i in 8..14) m[8][size - 15 + i] = ((bits ushr i) and 1) == 1
        m[size - 8][8] = true
    }

    private fun penalty(m: Array<BooleanArray>): Int {
        val n = m.size
        var score = 0
        for (y in 0 until n) {
            var run = 1
            for (x in 1 until n) {
                if (m[y][x] == m[y][x - 1]) run++ else {
                    if (run >= 5) score += 3 + (run - 5)
                    run = 1
                }
            }
            if (run >= 5) score += 3 + (run - 5)
        }
        for (x in 0 until n) {
            var run = 1
            for (y in 1 until n) {
                if (m[y][x] == m[y - 1][x]) run++ else {
                    if (run >= 5) score += 3 + (run - 5)
                    run = 1
                }
            }
            if (run >= 5) score += 3 + (run - 5)
        }
        return score
    }
}
