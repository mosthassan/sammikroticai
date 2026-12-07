package com.example.util

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import androidx.annotation.Keep
import kotlin.math.abs

/**
 * Immutable QR Code bit matrix adhering to ISO/IEC 18004.
 */
@Keep
data class QrBitMatrix(
    val version: Int,
    val size: Int,
    val maskPattern: Int,
    val quietZoneModules: Int = QrCodeGenerator.ISO_QUIET_ZONE_MODULES,
    val modules: Array<BooleanArray>
) {
    fun get(row: Int, col: Int): Boolean = modules[row][col]

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is QrBitMatrix) return false
        if (version != other.version || size != other.size || maskPattern != other.maskPattern || quietZoneModules != other.quietZoneModules) {
            return false
        }
        return modules.contentDeepEquals(other.modules)
    }

    override fun hashCode(): Int {
        var result = version
        result = 31 * result + size
        result = 31 * result + maskPattern
        result = 31 * result + quietZoneModules
        result = 31 * result + modules.contentDeepHashCode()
        return result
    }
}

/**
 * Pure Kotlin ISO/IEC 18004 QR Code Generator (Error Correction Level M, Versions 1..10).
 *
 * Implements:
 * - Full GF(256) Reed-Solomon Error Correction codewords & block interleaving
 * - Official Alignment Pattern coordinates for Versions 2..10
 * - Official 18-bit BCH Version Info for Versions 7..10
 * - 8-Mask ISO penalty evaluation + 15-bit BCH Format Information
 * - Mandatory 4-module Quiet Zone
 * - Zero-Bitmap direct Vector Canvas rendering ([drawQrVector]) for crisp 300 DPI PDFs
 */
object QrCodeGenerator {

    const val ISO_QUIET_ZONE_MODULES = 4
    private const val GF_PRIMITIVE_POLY = 0x11D
    private const val FORMAT_INFO_MASK = 0x5412
    private const val FORMAT_BCH_POLY = 0x537
    private const val VERSION_BCH_POLY = 0x1F25
    private const val ECC_LEVEL_M_BITS = 0b00 // ISO/IEC 18004 Table 12: L=01, M=00, Q=11, H=10

    private data class VersionSpecM(
        val version: Int,
        val totalCodewords: Int,
        val ecCodewordsPerBlock: Int,
        val group1Blocks: Int,
        val group1DataCodewords: Int,
        val group2Blocks: Int = 0,
        val group2DataCodewords: Int = 0
    ) {
        val totalDataCodewords: Int
            get() = group1Blocks * group1DataCodewords + group2Blocks * group2DataCodewords

        val charCountBitsByteMode: Int
            get() = if (version <= 9) 8 else 16

        /** Maximum raw byte payload in Byte Mode (4-bit mode + charCountBits). */
        val maxBytePayload: Int
            get() = (totalDataCodewords * 8 - 4 - charCountBitsByteMode) / 8
    }

    /**
     * Exact ISO/IEC 18004 Table 9 specifications for Error Correction Level M (Versions 1..10).
     */
    private val VERSION_SPECS_M = arrayOf(
        VersionSpecM(version = 1, totalCodewords = 26, ecCodewordsPerBlock = 10, group1Blocks = 1, group1DataCodewords = 16),
        VersionSpecM(version = 2, totalCodewords = 44, ecCodewordsPerBlock = 16, group1Blocks = 1, group1DataCodewords = 28),
        VersionSpecM(version = 3, totalCodewords = 70, ecCodewordsPerBlock = 26, group1Blocks = 1, group1DataCodewords = 44),
        VersionSpecM(version = 4, totalCodewords = 100, ecCodewordsPerBlock = 18, group1Blocks = 2, group1DataCodewords = 32),
        VersionSpecM(version = 5, totalCodewords = 134, ecCodewordsPerBlock = 24, group1Blocks = 2, group1DataCodewords = 43),
        VersionSpecM(version = 6, totalCodewords = 172, ecCodewordsPerBlock = 16, group1Blocks = 4, group1DataCodewords = 27),
        VersionSpecM(version = 7, totalCodewords = 196, ecCodewordsPerBlock = 18, group1Blocks = 4, group1DataCodewords = 31),
        VersionSpecM(version = 8, totalCodewords = 242, ecCodewordsPerBlock = 22, group1Blocks = 2, group1DataCodewords = 38, group2Blocks = 2, group2DataCodewords = 39),
        VersionSpecM(version = 9, totalCodewords = 292, ecCodewordsPerBlock = 22, group1Blocks = 3, group1DataCodewords = 36, group2Blocks = 2, group2DataCodewords = 37),
        VersionSpecM(version = 10, totalCodewords = 346, ecCodewordsPerBlock = 26, group1Blocks = 4, group1DataCodewords = 43, group2Blocks = 1, group2DataCodewords = 44)
    )

    /**
     * Official ISO/IEC 18004 Annex E Alignment Pattern center positions for Versions 1..10.
     */
    private val ALIGNMENT_CENTERS: Array<IntArray> = arrayOf(
        intArrayOf(),            // Version 1
        intArrayOf(6, 18),       // Version 2
        intArrayOf(6, 22),       // Version 3
        intArrayOf(6, 26),       // Version 4
        intArrayOf(6, 30),       // Version 5
        intArrayOf(6, 34),       // Version 6
        intArrayOf(6, 22, 38),   // Version 7
        intArrayOf(6, 24, 42),   // Version 8
        intArrayOf(6, 26, 46),   // Version 9
        intArrayOf(6, 28, 50)    // Version 10
    )

    // Precomputed GF(256) exp/log lookup tables for fast Reed-Solomon math
    private val gfExp = IntArray(512)
    private val gfLog = IntArray(256)

    init {
        var value = 1
        for (i in 0 until 255) {
            gfExp[i] = value
            gfLog[value] = i
            value = value shl 1
            if (value >= 256) {
                value = value xor GF_PRIMITIVE_POLY
            }
        }
        for (i in 255 until 512) {
            gfExp[i] = gfExp[i - 255]
        }
    }

    /**
     * Draws a crisp Vector QR Code directly onto an Android [Canvas] (PDF or Screen)
     * with zero intermediate Bitmap allocations and mandatory ISO 4-module quiet zone.
     */
    fun drawQrVector(
        canvas: Canvas,
        content: String,
        targetRect: RectF,
        foregroundColor: Int = Color.BLACK,
        backgroundColor: Int = Color.WHITE,
        cornerRadiusPx: Float = 0f,
        quietZoneModules: Int = ISO_QUIET_ZONE_MODULES
    ): QrBitMatrix {
        val qr = encodeToBitMatrix(content, quietZoneModules = quietZoneModules)
        drawQrMatrixVector(
            canvas = canvas,
            qr = qr,
            targetRect = targetRect,
            foregroundColor = foregroundColor,
            backgroundColor = backgroundColor,
            cornerRadiusPx = cornerRadiusPx
        )
        return qr
    }

    /**
     * Draws a pre-encoded [QrBitMatrix] directly as sharp vector rectangles onto [canvas].
     * Merges horizontally adjacent dark modules into single rects to minimize PDF draw commands.
     */
    fun drawQrMatrixVector(
        canvas: Canvas,
        qr: QrBitMatrix,
        targetRect: RectF,
        foregroundColor: Int = Color.BLACK,
        backgroundColor: Int = Color.WHITE,
        cornerRadiusPx: Float = 0f
    ) {
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = backgroundColor
            style = Paint.Style.FILL
        }
        if (cornerRadiusPx > 0f) {
            canvas.drawRoundRect(targetRect, cornerRadiusPx, cornerRadiusPx, bgPaint)
        } else {
            canvas.drawRect(targetRect, bgPaint)
        }

        val quiet = qr.quietZoneModules.coerceAtLeast(ISO_QUIET_ZONE_MODULES)
        val totalModules = qr.size + quiet * 2
        val side = minOf(targetRect.width(), targetRect.height())
        if (side <= 0f) return

        val offsetX = targetRect.left + (targetRect.width() - side) / 2f
        val offsetY = targetRect.top + (targetRect.height() - side) / 2f
        val moduleSize = side / totalModules.toFloat()

        // Slight sub-pixel overlap prevents hairline anti-aliasing seams in PDF viewers
        val seamEpsilon = (moduleSize * 0.02f).coerceAtMost(0.25f)

        val fgPaint = Paint().apply {
            isAntiAlias = false
            color = foregroundColor
            style = Paint.Style.FILL
        }

        val modules = qr.modules
        val dim = qr.size
        for (row in 0 until dim) {
            val rowData = modules[row]
            val top = offsetY + (row + quiet) * moduleSize
            val bottom = top + moduleSize + seamEpsilon
            var col = 0
            while (col < dim) {
                if (!rowData[col]) {
                    col++
                    continue
                }
                val startCol = col
                while (col < dim && rowData[col]) {
                    col++
                }
                val left = offsetX + (startCol + quiet) * moduleSize
                val right = offsetX + (col + quiet) * moduleSize + seamEpsilon
                canvas.drawRect(left, top, right, bottom, fgPaint)
            }
        }
    }

    /**
     * Generates a square ISO/IEC 18004 QR Code Bitmap (retained for backward compatibility
     * with screens requiring a Bitmap). Uses the exact ISO quiet zone of 4 modules.
     */
    fun generateQrBitmap(
        content: String,
        sizePx: Int = 256,
        foregroundColor: Int = Color.BLACK,
        backgroundColor: Int = Color.WHITE
    ): Bitmap {
        val safeSize = sizePx.coerceAtLeast(32)
        val qr = encodeToBitMatrix(content)
        val bitmap = Bitmap.createBitmap(safeSize, safeSize, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        drawQrMatrixVector(
            canvas = canvas,
            qr = qr,
            targetRect = RectF(0f, 0f, safeSize.toFloat(), safeSize.toFloat()),
            foregroundColor = foregroundColor,
            backgroundColor = backgroundColor
        )
        return bitmap
    }

    /**
     * Encodes content into a 2D Boolean array representing ISO/IEC 18004 QR modules.
     */
    fun encodeToMatrix(content: String): Array<BooleanArray> =
        encodeToBitMatrix(content).modules

    /**
     * Full ISO/IEC 18004 encoder returning [QrBitMatrix] with metadata.
     */
    fun encodeToBitMatrix(
        content: String,
        quietZoneModules: Int = ISO_QUIET_ZONE_MODULES
    ): QrBitMatrix {
        val safeText = if (content.isBlank()) "http://hotspot.local" else content
        val rawBytes = safeText.toByteArray(Charsets.UTF_8)

        val spec = selectVersionSpec(rawBytes.size)
        val payloadBytes = if (rawBytes.size > spec.maxBytePayload) {
            rawBytes.copyOf(spec.maxBytePayload)
        } else {
            rawBytes
        }

        val dim = 17 + 4 * spec.version
        val dataCodewords = encodeByteModeDataCodewords(payloadBytes, spec)
        val finalCodewords = interleaveWithReedSolomon(dataCodewords, spec)
        val bitStream = codewordsToBitArray(finalCodewords)

        // Build base function-pattern template once, then evaluate all 8 ISO masks
        val baseModules = Array(dim) { BooleanArray(dim) }
        val isFunction = Array(dim) { BooleanArray(dim) }
        placeFunctionPatterns(baseModules, isFunction, spec.version)

        var bestMask = 0
        var bestPenalty = Int.MAX_VALUE
        var bestMatrix: Array<BooleanArray>? = null

        for (mask in 0..7) {
            val candidate = Array(dim) { r -> baseModules[r].copyOf() }
            placeDataAndMask(candidate, isFunction, bitStream, mask)
            writeFormatInfo(candidate, dim, mask)
            if (spec.version >= 7) {
                writeVersionInfo(candidate, dim, spec.version)
            }
            val penalty = computeMaskPenalty(candidate)
            if (bestMatrix == null || penalty < bestPenalty) {
                bestPenalty = penalty
                bestMask = mask
                bestMatrix = candidate
            }
        }

        return QrBitMatrix(
            version = spec.version,
            size = dim,
            maskPattern = bestMask,
            quietZoneModules = quietZoneModules.coerceAtLeast(ISO_QUIET_ZONE_MODULES),
            modules = bestMatrix ?: throw IllegalStateException("Failed to build QR bit matrix")
        )
    }

    /**
     * Exposed internally for unit tests to verify GF(256) Reed-Solomon parity computation.
     */
    internal fun computeReedSolomonEcc(data: ByteArray, ecCount: Int): ByteArray {
        val generator = buildReedSolomonGenerator(ecCount)
        val remainder = IntArray(ecCount)
        for (rawByte in data) {
            val factor = (rawByte.toInt() and 0xFF) xor remainder[0]
            System.arraycopy(remainder, 1, remainder, 0, ecCount - 1)
            remainder[ecCount - 1] = 0
            if (factor != 0) {
                for (i in 0 until ecCount) {
                    remainder[i] = remainder[i] xor gfMultiply(generator[i], factor)
                }
            }
        }
        return ByteArray(ecCount) { i -> remainder[i].toByte() }
    }

    /**
     * Computes 15-bit ISO/IEC 18004 Format Information for ECC Level M + [maskPattern] (0..7).
     */
    internal fun computeFormatInfoBits(maskPattern: Int): Int {
        val data = (ECC_LEVEL_M_BITS shl 3) or (maskPattern and 0x07)
        var rem = data shl 10
        for (i in 14 downTo 10) {
            if (((rem shr i) and 1) != 0) {
                rem = rem xor (FORMAT_BCH_POLY shl (i - 10))
            }
        }
        return ((data shl 10) or rem) xor FORMAT_INFO_MASK
    }

    /**
     * Computes 18-bit ISO/IEC 18004 Version Information for Versions >= 7.
     */
    internal fun computeVersionInfoBits(version: Int): Int {
        var rem = version shl 12
        for (i in 17 downTo 12) {
            if (((rem shr i) and 1) != 0) {
                rem = rem xor (VERSION_BCH_POLY shl (i - 12))
            }
        }
        return (version shl 12) or rem
    }

    private fun selectVersionSpec(byteCount: Int): VersionSpecM {
        for (spec in VERSION_SPECS_M) {
            if (byteCount <= spec.maxBytePayload) {
                return spec
            }
        }
        return VERSION_SPECS_M.last()
    }

    private fun encodeByteModeDataCodewords(data: ByteArray, spec: VersionSpecM): ByteArray {
        val totalDataBits = spec.totalDataCodewords * 8
        val bits = ArrayList<Boolean>(totalDataBits)

        // 1. Mode Indicator: Byte Mode = 0100
        appendBits(bits, 0b0100, 4)

        // 2. Character Count Indicator (8 bits for V1..9, 16 bits for V10)
        appendBits(bits, data.size, spec.charCountBitsByteMode)

        // 3. Payload bytes
        for (b in data) {
            appendBits(bits, b.toInt() and 0xFF, 8)
        }

        // 4. Terminator (up to 4 zero bits, never exceeding capacity)
        val terminatorLen = minOf(4, totalDataBits - bits.size)
        appendBits(bits, 0, terminatorLen)

        // 5. Pad to byte boundary
        while (bits.size % 8 != 0) {
            bits.add(false)
        }

        // 6. Pad remaining codewords with alternating 0xEC and 0x11
        var padToggle = true
        while (bits.size < totalDataBits) {
            appendBits(bits, if (padToggle) 0xEC else 0x11, 8)
            padToggle = !padToggle
        }

        val codewords = ByteArray(spec.totalDataCodewords)
        for (i in codewords.indices) {
            var value = 0
            val base = i * 8
            for (bit in 0 until 8) {
                value = (value shl 1) or if (bits[base + bit]) 1 else 0
            }
            codewords[i] = value.toByte()
        }
        return codewords
    }

    private fun interleaveWithReedSolomon(dataCodewords: ByteArray, spec: VersionSpecM): ByteArray {
        val totalBlocks = spec.group1Blocks + spec.group2Blocks
        val dataBlocks = ArrayList<ByteArray>(totalBlocks)
        val ecBlocks = ArrayList<ByteArray>(totalBlocks)

        var offset = 0
        repeat(spec.group1Blocks) {
            val block = dataCodewords.copyOfRange(offset, offset + spec.group1DataCodewords)
            offset += spec.group1DataCodewords
            dataBlocks.add(block)
            ecBlocks.add(computeReedSolomonEcc(block, spec.ecCodewordsPerBlock))
        }
        repeat(spec.group2Blocks) {
            val block = dataCodewords.copyOfRange(offset, offset + spec.group2DataCodewords)
            offset += spec.group2DataCodewords
            dataBlocks.add(block)
            ecBlocks.add(computeReedSolomonEcc(block, spec.ecCodewordsPerBlock))
        }

        val result = ByteArray(spec.totalCodewords)
        var outIndex = 0
        val maxDataBlockLen = maxOf(spec.group1DataCodewords, spec.group2DataCodewords)

        // Interleave data codewords
        for (i in 0 until maxDataBlockLen) {
            for (block in dataBlocks) {
                if (i < block.size) {
                    result[outIndex++] = block[i]
                }
            }
        }
        // Interleave EC codewords
        for (i in 0 until spec.ecCodewordsPerBlock) {
            for (ec in ecBlocks) {
                result[outIndex++] = ec[i]
            }
        }
        return result
    }

    private fun codewordsToBitArray(codewords: ByteArray): BooleanArray {
        val bits = BooleanArray(codewords.size * 8)
        var idx = 0
        for (cw in codewords) {
            val v = cw.toInt() and 0xFF
            for (shift in 7 downTo 0) {
                bits[idx++] = ((v shr shift) and 1) == 1
            }
        }
        return bits
    }

    private fun placeFunctionPatterns(
        matrix: Array<BooleanArray>,
        isFunction: Array<BooleanArray>,
        version: Int
    ) {
        val dim = matrix.size

        // 1. Finder patterns + white 1-module separators
        drawFinderPattern(matrix, isFunction, 0, 0)
        drawFinderPattern(matrix, isFunction, 0, dim - 7)
        drawFinderPattern(matrix, isFunction, dim - 7, 0)

        // 2. Alignment patterns (ISO Annex E)
        val centers = ALIGNMENT_CENTERS[version - 1]
        for (r in centers) {
            for (c in centers) {
                val overlapsTopLeft = r == 6 && c == 6
                val overlapsTopRight = r == 6 && c == dim - 7
                val overlapsBottomLeft = r == dim - 7 && c == 6
                if (!overlapsTopLeft && !overlapsTopRight && !overlapsBottomLeft) {
                    drawAlignmentPattern(matrix, isFunction, r, c)
                }
            }
        }

        // 3. Timing patterns (row 6 and col 6)
        for (i in 8 until dim - 8) {
            val dark = (i % 2 == 0)
            if (!isFunction[6][i]) {
                matrix[6][i] = dark
                isFunction[6][i] = true
            }
            if (!isFunction[i][6]) {
                matrix[i][6] = dark
                isFunction[i][6] = true
            }
        }

        // 4. Reserve Format Info areas
        for (i in 0..8) {
            if (i != 6) {
                isFunction[8][i] = true
                isFunction[i][8] = true
            }
        }
        for (i in 0..7) {
            isFunction[8][dim - 1 - i] = true
        }
        for (i in 0..6) {
            isFunction[dim - 1 - i][8] = true
        }

        // 5. Fixed Dark Module at (4*version + 9, 8) == (dim - 8, 8)
        matrix[dim - 8][8] = true
        isFunction[dim - 8][8] = true

        // 6. Reserve Version Info areas for Versions >= 7
        if (version >= 7) {
            for (i in 0..5) {
                for (j in 0..2) {
                    isFunction[i][dim - 11 + j] = true
                    isFunction[dim - 11 + j][i] = true
                }
            }
        }
    }

    private fun placeDataAndMask(
        matrix: Array<BooleanArray>,
        isFunction: Array<BooleanArray>,
        bitStream: BooleanArray,
        maskPattern: Int
    ) {
        val dim = matrix.size
        var bitIndex = 0
        var col = dim - 1
        var upward = true

        while (col > 0) {
            if (col == 6) col-- // Skip vertical timing pattern column
            val rowStart = if (upward) dim - 1 else 0
            val rowEnd = if (upward) -1 else dim
            val rowStep = if (upward) -1 else 1

            var row = rowStart
            while (row != rowEnd) {
                for (dx in 0..1) {
                    val c = col - dx
                    if (!isFunction[row][c]) {
                        val bit = if (bitIndex < bitStream.size) bitStream[bitIndex] else false
                        bitIndex++
                        val invert = shouldInvertMask(maskPattern, row, c)
                        matrix[row][c] = bit xor invert
                    }
                }
                row += rowStep
            }
            upward = !upward
            col -= 2
        }
    }

    private fun shouldInvertMask(mask: Int, row: Int, col: Int): Boolean = when (mask) {
        0 -> (row + col) % 2 == 0
        1 -> row % 2 == 0
        2 -> col % 3 == 0
        3 -> (row + col) % 3 == 0
        4 -> ((row / 2) + (col / 3)) % 2 == 0
        5 -> ((row * col) % 2) + ((row * col) % 3) == 0
        6 -> (((row * col) % 2) + ((row * col) % 3)) % 2 == 0
        7 -> (((row + col) % 2) + ((row * col) % 3)) % 2 == 0
        else -> false
    }

    private fun writeFormatInfo(matrix: Array<BooleanArray>, dim: Int, maskPattern: Int) {
        val bits = computeFormatInfoBits(maskPattern)

        // Top-left copy (MSB = bit 14 at (8, 0) ... LSB = bit 0 at (0, 8))
        for (i in 0..5) {
            matrix[8][i] = ((bits shr (14 - i)) and 1) == 1
        }
        matrix[8][7] = ((bits shr 8) and 1) == 1
        matrix[8][8] = ((bits shr 7) and 1) == 1
        matrix[7][8] = ((bits shr 6) and 1) == 1
        for (i in 0..5) {
            matrix[i][8] = ((bits shr i) and 1) == 1
        }

        // Bottom-left copy (bits 14..8 at rows dim-1 .. dim-7, col 8)
        for (k in 0..6) {
            matrix[dim - 1 - k][8] = ((bits shr (14 - k)) and 1) == 1
        }
        // Top-right copy (bits 7..0 at row 8, cols dim-8 .. dim-1)
        for (k in 0..7) {
            matrix[8][dim - 1 - k] = ((bits shr k) and 1) == 1
        }
    }

    private fun writeVersionInfo(matrix: Array<BooleanArray>, dim: Int, version: Int) {
        val bits = computeVersionInfoBits(version)
        for (i in 0..17) {
            val bit = ((bits shr i) and 1) == 1
            val a = dim - 11 + (i % 3)
            val b = i / 3
            matrix[b][a] = bit
            matrix[a][b] = bit
        }
    }

    private fun drawFinderPattern(
        matrix: Array<BooleanArray>,
        isFunction: Array<BooleanArray>,
        startR: Int,
        startC: Int
    ) {
        val dim = matrix.size
        for (r in -1..7) {
            for (c in -1..7) {
                val absR = startR + r
                val absC = startC + c
                if (absR in 0 until dim && absC in 0 until dim) {
                    isFunction[absR][absC] = true
                    val isSeparator = r == -1 || r == 7 || c == -1 || c == 7
                    val isOuterRing = !isSeparator && (r == 0 || r == 6 || c == 0 || c == 6)
                    val isCenterBox = r in 2..4 && c in 2..4
                    matrix[absR][absC] = isOuterRing || isCenterBox
                }
            }
        }
    }

    private fun drawAlignmentPattern(
        matrix: Array<BooleanArray>,
        isFunction: Array<BooleanArray>,
        centerR: Int,
        centerC: Int
    ) {
        val dim = matrix.size
        for (r in -2..2) {
            for (c in -2..2) {
                val absR = centerR + r
                val absC = centerC + c
                if (absR in 0 until dim && absC in 0 until dim) {
                    isFunction[absR][absC] = true
                    val isOuter = r == -2 || r == 2 || c == -2 || c == 2
                    val isCenter = r == 0 && c == 0
                    matrix[absR][absC] = isOuter || isCenter
                }
            }
        }
    }

    /**
     * Evaluates the 4 standard ISO/IEC 18004 mask penalty rules (N1..N4).
     */
    private fun computeMaskPenalty(matrix: Array<BooleanArray>): Int {
        val dim = matrix.size
        var penalty = 0

        // Rule 1: Adjacent modules in row/column with same color (>= 5 -> 3 + (len - 5))
        for (r in 0 until dim) {
            var runColor = matrix[r][0]
            var runLen = 1
            for (c in 1 until dim) {
                if (matrix[r][c] == runColor) {
                    runLen++
                } else {
                    if (runLen >= 5) penalty += 3 + (runLen - 5)
                    runColor = matrix[r][c]
                    runLen = 1
                }
            }
            if (runLen >= 5) penalty += 3 + (runLen - 5)
        }
        for (c in 0 until dim) {
            var runColor = matrix[0][c]
            var runLen = 1
            for (r in 1 until dim) {
                if (matrix[r][c] == runColor) {
                    runLen++
                } else {
                    if (runLen >= 5) penalty += 3 + (runLen - 5)
                    runColor = matrix[r][c]
                    runLen = 1
                }
            }
            if (runLen >= 5) penalty += 3 + (runLen - 5)
        }

        // Rule 2: 2x2 blocks of same color (+3 each)
        for (r in 0 until dim - 1) {
            for (c in 0 until dim - 1) {
                val color = matrix[r][c]
                if (color == matrix[r][c + 1] && color == matrix[r + 1][c] && color == matrix[r + 1][c + 1]) {
                    penalty += 3
                }
            }
        }

        // Rule 3: Finder-like 1:1:3:1:1 patterns with 4 light modules on either side (+40 each)
        for (r in 0 until dim) {
            for (c in 0 until dim - 10) {
                if (matchesFinderLikeHorizontal(matrix, r, c)) {
                    penalty += 40
                }
            }
        }
        for (c in 0 until dim) {
            for (r in 0 until dim - 10) {
                if (matchesFinderLikeVertical(matrix, r, c)) {
                    penalty += 40
                }
            }
        }

        // Rule 4: Balance of dark vs light modules (steps of 5% from 50% -> +10 each)
        var darkCount = 0
        for (r in 0 until dim) {
            for (c in 0 until dim) {
                if (matrix[r][c]) darkCount++
            }
        }
        val total = dim * dim
        val deviation = abs(darkCount * 20 - total * 10) / total
        penalty += deviation * 10

        return penalty
    }

    private fun matchesFinderLikeHorizontal(m: Array<BooleanArray>, r: Int, c: Int): Boolean {
        val row = m[r]
        val patA = row[c] && !row[c + 1] && row[c + 2] && row[c + 3] && row[c + 4] && !row[c + 5] && row[c + 6] &&
            !row[c + 7] && !row[c + 8] && !row[c + 9] && !row[c + 10]
        val patB = !row[c] && !row[c + 1] && !row[c + 2] && !row[c + 3] &&
            row[c + 4] && !row[c + 5] && row[c + 6] && row[c + 7] && row[c + 8] && !row[c + 9] && row[c + 10]
        return patA || patB
    }

    private fun matchesFinderLikeVertical(m: Array<BooleanArray>, r: Int, c: Int): Boolean {
        val patA = m[r][c] && !m[r + 1][c] && m[r + 2][c] && m[r + 3][c] && m[r + 4][c] && !m[r + 5][c] && m[r + 6][c] &&
            !m[r + 7][c] && !m[r + 8][c] && !m[r + 9][c] && !m[r + 10][c]
        val patB = !m[r][c] && !m[r + 1][c] && !m[r + 2][c] && !m[r + 3][c] &&
            m[r + 4][c] && !m[r + 5][c] && m[r + 6][c] && m[r + 7][c] && m[r + 8][c] && !m[r + 9][c] && m[r + 10][c]
        return patA || patB
    }

    private fun buildReedSolomonGenerator(degree: Int): IntArray {
        var poly = IntArray(degree)
        poly[degree - 1] = 1
        var root = 1
        for (i in 0 until degree) {
            for (j in 0 until degree) {
                poly[j] = gfMultiply(poly[j], root)
                if (j + 1 < degree) {
                    poly[j] = poly[j] xor poly[j + 1]
                }
            }
            root = gfMultiply(root, 2)
        }
        return poly
    }

    private fun gfMultiply(a: Int, b: Int): Int {
        if (a == 0 || b == 0) return 0
        return gfExp[gfLog[a] + gfLog[b]]
    }

    private fun appendBits(list: MutableList<Boolean>, value: Int, bitCount: Int) {
        for (i in bitCount - 1 downTo 0) {
            list.add(((value shr i) and 1) == 1)
        }
    }
}
