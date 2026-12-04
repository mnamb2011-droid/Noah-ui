package com.kartonascan.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.util.Base64
import java.io.ByteArrayOutputStream
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

data class RowBand(val top: Int, val bottom: Int)
data class HSeg(val left: Int, val right: Int)

data class SlicedTable(
    val header: RowBand,
    val rows: List<RowBand>,
    val colDividers: List<Int>
)

data class KartonaLayout(
    val cleanBitmap: Bitmap,
    val tableLeft: Int,
    val tableRight: Int,
    val rightHeaderBlocks: List<RowBand>,
    val leftHeaderBlocks: List<RowBand>,
    val headerSplitX: Int,
    val payTableTop: Int,
    val paymentTable: SlicedTable?,
    val itemsTable: SlicedTable?
)

/**
 * V4 Pixel-Exact Structural Slicer for Kartona invoices.
 * Adds `prepareForDigits()` which preserves tiny 1px anti-aliased decimal dots (.)
 * and commas (,) so ML Kit never drops decimal points on small WhatsApp screenshots.
 */
object GridSlicer {

    private val CANONICAL_PAYMENT_COLS = doubleArrayOf(0.0, 0.275, 0.545, 0.680, 0.855, 1.0)
    private val CANONICAL_ITEMS_COLS = doubleArrayOf(0.0, 0.085, 0.218, 0.342, 0.480, 0.547, 0.610, 0.882, 1.0)

    fun sliceKartona(source: Bitmap): KartonaLayout {
        val w = source.width
        val h = source.height
        val pixels = IntArray(w * h)
        source.getPixels(pixels, 0, w, 0, 0, w, h)

        val gray = FloatArray(w * h)
        for (i in pixels.indices) {
            val c = pixels[i]
            val r = (c shr 16) and 0xFF
            val g = (c shr 8) and 0xFF
            val b = c and 0xFF
            gray[i] = (r + g + b) / 3f
        }

        val rowMean = FloatArray(h)
        for (y in 0 until h) {
            var sum = 0f
            val rowOff = y * w
            for (x in 0 until w) sum += gray[rowOff + x]
            rowMean[y] = sum / w
        }

        var topY = 0
        val maxTop = (h * 0.15f).toInt()
        while (topY < maxTop && rowMean[topY] < 245f) topY++

        var botY = h - 1
        val minBot = (h * 0.85f).toInt()
        while (botY > minBot && rowMean[botY] < 245f) botY--

        if (botY <= topY + 100) {
            topY = 0
            botY = h - 1
        }

        val ch = botY - topY + 1
        val cw = w
        val cleanBmp = Bitmap.createBitmap(source, 0, topY, cw, ch)

        fun gAt(y: Int, x: Int): Float = gray[(topY + y) * w + x]

        val midX1 = (cw * 0.08f).toInt()
        val midX2 = (cw * 0.92f).toInt()
        val midLen = max(1, midX2 - midX1)

        val nonWhiteFrac = FloatArray(ch)
        for (y in 0 until ch) {
            var cnt = 0
            val off = (topY + y) * w
            for (x in midX1 until midX2) {
                if (gray[off + x] < 251f) cnt++
            }
            nonWhiteFrac[y] = cnt.toFloat() / midLen
        }

        val rawBands = mutableListOf<RowBand>()
        var start = -1
        for (y in 0 until ch) {
            if (nonWhiteFrac[y] > 0.65f) {
                if (start == -1) start = y
            } else {
                if (start != -1) {
                    rawBands.add(RowBand(start, y - 1))
                    start = -1
                }
            }
        }
        if (start != -1) rawBands.add(RowBand(start, ch - 1))

        val minBandY = (ch * 0.20f).toInt()
        val maxBandY = (ch * 0.985f).toInt()
        val bands = rawBands.filter { it.top > minBandY && it.top < maxBandY }

        if (bands.isEmpty()) {
            return KartonaLayout(cleanBmp, (cw * 0.05).toInt(), (cw * 0.95).toInt(), emptyList(), emptyList(), (cw * 0.56).toInt(), (ch * 0.30).toInt(), null, null)
        }

        val firstThick = bands.firstOrNull { (it.bottom - it.top + 1) >= 12 } ?: bands.first()
        var tx1 = (cw * 0.05f).toInt()
        var tx2 = (cw * 0.95f).toInt()
        val colMean = FloatArray(cw)
        val bandH = max(1, firstThick.bottom - firstThick.top + 1)
        for (x in 0 until cw) {
            var s = 0f
            for (y in firstThick.top..firstThick.bottom) s += gAt(y, x)
            colMean[x] = s / bandH
        }
        val darkXs = (0 until cw).filter { colMean[it] < 250f }
        if (darkXs.size > 10) {
            tx1 = darkXs.first()
            tx2 = darkXs.last()
        }

        val grouped = mutableListOf<MutableList<RowBand>>()
        grouped.add(mutableListOf(bands[0]))
        for (i in 1 until bands.size) {
            val prevE = bands[i - 1].bottom
            val curS = bands[i].top
            val gapS = prevE + 3
            val gapE = curS - 3
            var hasVBorder = true
            if (gapE > gapS) {
                var leftHits = 0
                var rightHits = 0
                val totalGap = gapE - gapS
                for (y in gapS until gapE) {
                    var lMin = 255f
                    for (x in max(0, tx1 - 1)..min(cw - 1, tx1 + 3)) lMin = min(lMin, gAt(y, x))
                    if (lMin < 248f) leftHits++

                    var rMin = 255f
                    for (x in max(0, tx2 - 3)..min(cw - 1, tx2 + 1)) rMin = min(rMin, gAt(y, x))
                    if (rMin < 248f) rightHits++
                }
                hasVBorder = (leftHits.toFloat() / totalGap > 0.70f) && (rightHits.toFloat() / totalGap > 0.70f)
            }
            if (hasVBorder) {
                grouped.last().add(bands[i])
            } else {
                grouped.add(mutableListOf(bands[i]))
            }
        }

        val slicedTables = mutableListOf<SlicedTable>()
        for (tb in grouped) {
            if (tb.isEmpty() || (tb[0].bottom - tb[0].top + 1) < 12) continue
            val header = tb[0]
            val rows = mutableListOf<RowBand>()
            for (idx in 1 until tb.size) {
                val prevE = tb[idx - 1].bottom
                val cur = tb[idx]
                if (cur.top - prevE > 10) {
                    rows.add(RowBand(prevE + 1, cur.top - 1))
                }
                if ((cur.bottom - cur.top + 1) >= 12) {
                    rows.add(cur)
                }
            }
            val tTop = header.top
            val tBot = rows.lastOrNull()?.bottom ?: header.bottom
            val detectedCols = detectVerticalDividers(gray, topY, w, tTop, tBot, tx1, tx2)
            slicedTables.add(SlicedTable(header, rows, detectedCols))
        }

        val paymentTable = slicedTables.getOrNull(0)?.let { tbl ->
            tbl.copy(colDividers = snapColumns(tbl.colDividers, tx1, tx2, CANONICAL_PAYMENT_COLS))
        }
        val itemsTable = slicedTables.getOrNull(1)?.let { tbl ->
            tbl.copy(colDividers = snapColumns(tbl.colDividers, tx1, tx2, CANONICAL_ITEMS_COLS))
        }

        val payTop = paymentTable?.header?.top ?: (ch * 0.30f).toInt()
        val splitX = findHeaderCenterSplit(gray, topY, w, cw, payTop)
        val minGap = max(6, (payTop * 0.025f).toInt())

        val rightBlocks = findTextBlocks(gray, topY, w, 0, payTop, splitX, cw, minGap, inkThreshold = 232f)
        val leftBlocks = findTextBlocks(gray, topY, w, 0, payTop, 0, splitX, minGap, inkThreshold = 232f)

        return KartonaLayout(
            cleanBitmap = cleanBmp,
            tableLeft = tx1,
            tableRight = tx2,
            rightHeaderBlocks = rightBlocks,
            leftHeaderBlocks = leftBlocks,
            headerSplitX = splitX,
            payTableTop = payTop,
            paymentTable = paymentTable,
            itemsTable = itemsTable
        )
    }

    private fun findHeaderCenterSplit(gray: FloatArray, topY: Int, fullW: Int, cw: Int, payTop: Int): Int {
        val y1 = (payTop * 0.22f).toInt()
        val y2 = (payTop * 0.90f).toInt()
        val xStart = (cw * 0.45f).toInt()
        val xEnd = (cw * 0.68f).toInt()
        var bestStart = -1
        var bestLen = 0
        var curStart = -1

        for (x in xStart..xEnd) {
            var colMin = 255f
            for (y in y1 until y2) {
                val v = gray[(topY + y) * fullW + x]
                if (v < colMin) colMin = v
            }
            if (colMin > 243f) {
                if (curStart == -1) curStart = x
                val len = x - curStart + 1
                if (len > bestLen) {
                    bestLen = len
                    bestStart = curStart
                }
            } else {
                curStart = -1
            }
        }
        return if (bestStart != -1 && bestLen >= 10) bestStart + bestLen / 2 else (cw * 0.56f).toInt()
    }

    private fun detectVerticalDividers(
        gray: FloatArray, topY: Int, fullW: Int, tTop: Int, tBot: Int, tx1: Int, tx2: Int
    ): List<Int> {
        val rowCount = max(1, tBot - tTop + 1)
        val peaks = mutableListOf<Int>()
        for (x in tx1..tx2) {
            var hits = 0
            for (y in tTop..tBot) {
                if (gray[(topY + y) * fullW + x] < 247f) hits++
            }
            if (hits.toFloat() / rowCount > 0.72f) peaks.add(x)
        }
        if (peaks.isEmpty()) return emptyList()
        val cols = mutableListOf<Int>()
        var cStart = peaks[0]
        var cPrev = peaks[0]
        for (i in 1 until peaks.size) {
            val x = peaks[i]
            if (x <= cPrev + 3) {
                cPrev = x
            } else {
                cols.add((cStart + cPrev) / 2)
                cStart = x
                cPrev = x
            }
        }
        cols.add((cStart + cPrev) / 2)
        return cols
    }

    private fun snapColumns(detected: List<Int>, tx1: Int, tx2: Int, canonical: DoubleArray): List<Int> {
        val tw = max(1, tx2 - tx1)
        val maxSnapDist = (tw * 0.038).toInt()
        return canonical.map { ratio ->
            val expected = tx1 + (tw * ratio).toInt()
            val nearest = detected.minByOrNull { abs(it - expected) }
            if (nearest != null && abs(nearest - expected) <= maxSnapDist) nearest else expected
        }
    }

    private fun findTextBlocks(
        gray: FloatArray, topY: Int, fullW: Int,
        yStart: Int, yEnd: Int, xStart: Int, xEnd: Int, minGap: Int,
        inkThreshold: Float = 232f
    ): List<RowBand> {
        val blocks = mutableListOf<RowBand>()
        var s = -1
        var gap = 0
        for (y in yStart until yEnd) {
            var hasInk = false
            val off = (topY + y) * fullW
            for (x in xStart until xEnd) {
                if (gray[off + x] < inkThreshold) {
                    hasInk = true
                    break
                }
            }
            if (hasInk) {
                if (s == -1) s = y
                gap = 0
            } else if (s != -1) {
                gap++
                if (gap >= minGap) {
                    blocks.add(RowBand(s, y - gap))
                    s = -1
                    gap = 0
                }
            }
        }
        if (s != -1) blocks.add(RowBand(s, yEnd - 1))
        return blocks
    }

    fun findHorizontalSegments(bmp: Bitmap, minGap: Int = 2, inkDrop: Float = 35f): List<HSeg> {
        val w = bmp.width
        val h = bmp.height
        if (w < 6 || h < 4) return emptyList()
        val px = IntArray(w * h)
        bmp.getPixels(px, 0, w, 0, 0, w, h)

        val hist = IntArray(256)
        val lumas = FloatArray(w * h)
        for (i in px.indices) {
            val c = px[i]
            val l = (((c shr 16) and 0xFF) + ((c shr 8) and 0xFF) + (c and 0xFF)) / 3f
            lumas[i] = l
            hist[l.toInt().coerceIn(0, 255)]++
        }
        val bgTarget = (px.size * 0.90f).toInt()
        var acc = 0
        var bg = 255f
        for (v in 0..255) {
            acc += hist[v]
            if (acc >= bgTarget) { bg = v.toFloat(); break }
        }
        val thresh = (bg - inkDrop).coerceIn(140f, 240f)

        val segs = mutableListOf<HSeg>()
        var s = -1
        var gap = 0
        for (x in 0 until w) {
            var hasInk = false
            for (y in 0 until h) {
                if (lumas[y * w + x] < thresh) { hasInk = true; break }
            }
            if (hasInk) {
                if (s == -1) s = x
                gap = 0
            } else if (s != -1) {
                gap++
                if (gap >= minGap) {
                    val end = x - gap
                    if (end - s + 1 >= 3) segs.add(HSeg(s, end))
                    s = -1
                    gap = 0
                }
            }
        }
        if (s != -1) {
            val end = w - 1 - gap
            if (end - s + 1 >= 3) segs.add(HSeg(s, end))
        }
        return segs
    }

    fun cropCell(bmp: Bitmap, x1: Int, y1: Int, x2: Int, y2: Int, inset: Int = 2): Bitmap {
        val left = (x1 + inset).coerceIn(0, bmp.width - 2)
        val top = (y1 + inset).coerceIn(0, bmp.height - 2)
        val right = (x2 - inset).coerceIn(left + 1, bmp.width)
        val bottom = (y2 - inset).coerceIn(top + 1, bmp.height)
        return Bitmap.createBitmap(bmp, left, top, right - left, bottom - top)
    }

    fun cropHeaderBlock(bmp: Bitmap, x1: Int, y1: Int, x2: Int, y2: Int): Bitmap {
        val padY = max(5, (bmp.width * 0.011f).toInt())
        val padX = max(8, (bmp.width * 0.015f).toInt())
        val top = (y1 - padY).coerceIn(0, bmp.height - 2)
        val bottom = (y2 + padY).coerceIn(top + 1, bmp.height)
        val scanLeft = x1.coerceIn(0, bmp.width - 2)
        val scanRight = x2.coerceIn(scanLeft + 1, bmp.width)

        val rw = scanRight - scanLeft
        val rh = bottom - top
        val px = IntArray(rw * rh)
        bmp.getPixels(px, 0, rw, scanLeft, top, rw, rh)

        var minX = rw
        var maxX = -1
        for (y in 0 until rh) {
            val rowOff = y * rw
            for (x in 0 until rw) {
                val c = px[rowOff + x]
                val luma = (((c shr 16) and 0xFF) + ((c shr 8) and 0xFF) + (c and 0xFF)) / 3
                if (luma < 236) {
                    if (x < minX) minX = x
                    if (x > maxX) maxX = x
                }
            }
        }

        val left = if (maxX >= minX) (scanLeft + minX - padX).coerceIn(0, bmp.width - 2) else scanLeft
        val right = if (maxX >= minX) (scanLeft + maxX + padX).coerceIn(left + 1, bmp.width) else scanRight
        return Bitmap.createBitmap(bmp, left, top, right - left, bottom - top)
    }

    /**
     * Dot-Preserving Preprocessor specifically tuned for numeric/money/time cells:
     * Uses gentle background threshold (`bg - 5`) and strong pre-scale darkening (`gamma 2.05`)
     * so faint 1-pixel decimal dots `.` and colons `:` become crisp dark glyphs before upscaling!
     */
    fun prepareForDigits(cell: Bitmap): Bitmap {
        val cw = max(1, cell.width)
        val ch = max(1, cell.height)
        val origPx = IntArray(cw * ch)
        cell.getPixels(origPx, 0, cw, 0, 0, cw, ch)

        val hist = IntArray(256)
        val lumas = IntArray(origPx.size)
        for (i in origPx.indices) {
            val c = origPx[i]
            val l = ((((c shr 16) and 0xFF) * 30 + ((c shr 8) and 0xFF) * 59 + (c and 0xFF) * 11) / 100).coerceIn(0, 255)
            lumas[i] = l
            hist[l]++
        }

        val total = origPx.size
        val bgTarget = (total * 0.85f).toInt()
        var acc = 0
        var bg = 255
        for (v in 0..255) {
            acc += hist[v]
            if (acc >= bgTarget) { bg = v; break }
        }

        // Preserve even faint anti-aliased decimal dots (just 5 luma units below background!)
        val whiteCut = (bg - 5).coerceIn(190, 252).toFloat()
        val inkCutoff = (bg - 12).coerceAtLeast(10)
        var inkCount = 0
        for (v in 0 until inkCutoff) inkCount += hist[v]
        var inkLow = 0
        if (inkCount >= 4) {
            val lowTarget = max(1, (inkCount * 0.15f).toInt())
            var iAcc = 0
            for (v in 0 until inkCutoff) {
                iAcc += hist[v]
                if (iAcc >= lowTarget) { inkLow = v; break }
            }
        }
        val blackCut = min(inkLow + 18f, whiteCut - 24f).coerceAtLeast(0f)
        val denom = max(1f, whiteCut - blackCut)

        // Stronger gamma (2.05) turns gray decimal dots into solid dark dots before scaling
        val lut = IntArray(256)
        for (v in 0..255) {
            val norm = ((v - blackCut) / denom).coerceIn(0f, 1f)
            val out = (norm.toDouble().pow(2.05) * 255.0).toInt().coerceIn(0, 255)
            lut[v] = Color.rgb(out, out, out)
        }

        val enhanced = Bitmap.createBitmap(cw, ch, Bitmap.Config.ARGB_8888)
        for (i in origPx.indices) origPx[i] = lut[lumas[i]]
        enhanced.setPixels(origPx, 0, cw, 0, 0, cw, ch)

        val scale = max(3.0f, min(7.5f, 138f / ch))
        val sw = max(12, (cw * scale).toInt())
        val sh = max(12, (ch * scale).toInt())
        val scaled = Bitmap.createScaledBitmap(enhanced, sw, sh, true)
        enhanced.recycle()

        val pad = 26
        val padded = Bitmap.createBitmap(sw + pad * 2, sh + pad * 2, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(padded)
        canvas.drawColor(Color.WHITE)
        canvas.drawBitmap(scaled, pad.toFloat(), pad.toFloat(), Paint(Paint.FILTER_BITMAP_FLAG))
        scaled.recycle()
        return padded
    }

    fun prepareForOcr(
        cell: Bitmap,
        targetMinHeight: Int = 110,
        pad: Int = 22,
        maxScale: Float = 6.5f,
        gamma: Double = 1.65
    ): Bitmap {
        val cw = max(1, cell.width)
        val ch = max(1, cell.height)
        val origPx = IntArray(cw * ch)
        cell.getPixels(origPx, 0, cw, 0, 0, cw, ch)

        val hist = IntArray(256)
        val lumas = IntArray(origPx.size)
        for (i in origPx.indices) {
            val c = origPx[i]
            val l = ((((c shr 16) and 0xFF) * 30 + ((c shr 8) and 0xFF) * 59 + (c and 0xFF) * 11) / 100).coerceIn(0, 255)
            lumas[i] = l
            hist[l]++
        }

        val total = origPx.size
        val bgTarget = (total * 0.88f).toInt()
        var acc = 0
        var bg = 255
        for (v in 0..255) {
            acc += hist[v]
            if (acc >= bgTarget) { bg = v; break }
        }

        val inkCutoff = (bg - 14).coerceAtLeast(10)
        var inkCount = 0
        for (v in 0 until inkCutoff) inkCount += hist[v]

        var inkLow = 0
        if (inkCount >= 5) {
            val lowTarget = max(1, (inkCount * 0.15f).toInt())
            var iAcc = 0
            for (v in 0 until inkCutoff) {
                iAcc += hist[v]
                if (iAcc >= lowTarget) { inkLow = v; break }
            }
        }

        val whiteCut = (bg - 9).coerceIn(180, 250).toFloat()
        val blackCut = min(inkLow + 12f, whiteCut - 28f).coerceAtLeast(0f)
        val denom = max(1f, whiteCut - blackCut)

        val lut = IntArray(256)
        for (v in 0..255) {
            val norm = ((v - blackCut) / denom).coerceIn(0f, 1f)
            val out = (norm.toDouble().pow(gamma) * 255.0).toInt().coerceIn(0, 255)
            lut[v] = Color.rgb(out, out, out)
        }

        val enhanced = Bitmap.createBitmap(cw, ch, Bitmap.Config.ARGB_8888)
        for (i in origPx.indices) origPx[i] = lut[lumas[i]]
        enhanced.setPixels(origPx, 0, cw, 0, 0, cw, ch)

        val scale = max(2.4f, min(maxScale, targetMinHeight.toFloat() / ch))
        val sw = max(10, (cw * scale).toInt())
        val sh = max(10, (ch * scale).toInt())
        val scaled = Bitmap.createScaledBitmap(enhanced, sw, sh, true)
        enhanced.recycle()

        val sPx = IntArray(sw * sh)
        scaled.getPixels(sPx, 0, sw, 0, 0, sw, sh)
        for (i in sPx.indices) {
            val v = sPx[i] and 0xFF
            val sharp = when {
                v >= 232 -> 255
                v <= 40 -> 0
                else -> ((v - 40) * 255 / 192).coerceIn(0, 255)
            }
            sPx[i] = Color.rgb(sharp, sharp, sharp)
        }
        scaled.setPixels(sPx, 0, sw, 0, 0, sw, sh)

        val padded = Bitmap.createBitmap(sw + pad * 2, sh + pad * 2, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(padded)
        canvas.drawColor(Color.WHITE)
        canvas.drawBitmap(scaled, pad.toFloat(), pad.toFloat(), Paint(Paint.FILTER_BITMAP_FLAG))
        scaled.recycle()
        return padded
    }

    fun cropRowPreviewBase64(bmp: Bitmap, left: Int, top: Int, right: Int, bottom: Int): String {
        val x1 = left.coerceIn(0, bmp.width - 2)
        val y1 = max(0, top - 2).coerceIn(0, bmp.height - 2)
        val x2 = right.coerceIn(x1 + 1, bmp.width)
        val y2 = min(bmp.height, bottom + 2).coerceIn(y1 + 1, bmp.height)
        val rowBmp = Bitmap.createBitmap(bmp, x1, y1, x2 - x1, y2 - y1)
        val baos = ByteArrayOutputStream()
        rowBmp.compress(Bitmap.CompressFormat.JPEG, 82, baos)
        rowBmp.recycle()
        return "data:image/jpeg;base64," + Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP)
    }

    fun cropHeaderPreviewBase64(bmp: Bitmap, topY: Int, bottomY: Int): String {
        val y1 = topY.coerceIn(0, bmp.height - 10)
        val y2 = bottomY.coerceIn(y1 + 10, bmp.height)
        val strip = Bitmap.createBitmap(bmp, 0, y1, bmp.width, y2 - y1)
        val baos = ByteArrayOutputStream()
        strip.compress(Bitmap.CompressFormat.JPEG, 84, baos)
        strip.recycle()
        return "data:image/jpeg;base64," + Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP)
    }
}
