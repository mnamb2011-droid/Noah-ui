package com.kartonascan.app

import android.graphics.Bitmap
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.round

/**
 * V5 Kartona Platform Parser:
 * - Multi-Pass Strict Egyptian Phone Engine (ML Kit + Tesseract digit-whitelist + Neighbor Scan + 1-Digit Hamming Rescue)
 * - 3-Tier Merchant Directory Linking (Exact Phone -> 1-Digit Fuzzy Phone -> Name Fallback)
 * - Payment OCR Fixes learned from user's real Kartona backup (`ثقدا/تقدأ/ثقمأ/فقدا/قدأ/نادأ/تدأ/تهدا` -> `نقداً`)
 * - Automatic 2nd-row balance recovery & payment decimal reconciliation against `netTotal`
 * - Pieces `9 -> 6` auto-correction & catalog pieces backfill
 */
class KartonaParser : PlatformParser {

    override val platformId: String = "kartona"
    override val platformDisplayName: String = "كرتونة (Kartona)"

    private data class NumCand(val value: Double, val priority: Double)

    override fun parse(bitmap: Bitmap, ocr: OcrBridge, dictionary: ProductDictionary): ParsedInvoice {
        val layout = GridSlicer.sliceKartona(bitmap)
        val bmp = layout.cleanBitmap
        val warnings = mutableListOf<String>()

        var orderId = ""
        var rawMerchantName = ""
        var merchantName = ""
        var phone = ""
        var merchantCode = ""
        var basicTotalCands = listOf(NumCand(0.0, 0.0))
        var headerDateArabic = ""
        var headerDateLatin = ""
        var orderStatus = "مؤكد"

        var supplierName = ""
        var branchAddress = ""
        var preferredDeliveryTime = ""
        var netTotalCands = listOf(NumCand(0.0, 0.0))
        var discountCands = listOf(NumCand(0.0, 0.0))
        var notes = ""

        val rBlocks = layout.rightHeaderBlocks
        val lBlocks = layout.leftHeaderBlocks
        val singleLineMaxH = max(16, (bmp.width * 0.032f).toInt())

        // ---------------- 1. PARSE HEADER ----------------
        for ((idx, b) in rBlocks.withIndex()) {
            if (idx == 0) continue
            val crop = GridSlicer.cropHeaderBlock(bmp, layout.headerSplitX, b.top, bmp.width, b.bottom)
            val isSingleLine = (b.bottom - b.top + 1) <= singleLineMaxH

            when (idx) {
                1 -> {
                    val lat = ocr.readLatin(crop)
                    orderId = extractLongDigits(lat, minLen = 6)
                    if (orderId.length < 12) {
                        val strict = extractLongDigits(ocr.readDigitsStrict(crop), minLen = 6)
                        if (strict.length > orderId.length) orderId = strict
                    }
                }
                2 -> {
                    val arabic = ocr.readArabicHeader(crop, singleLine = isSingleLine, allowEnglish = false)
                    rawMerchantName = stripLabelSmart(
                        arabic,
                        listOf("التاجر", "الناجر", "التاحر", "الناحر", "تاجر", "ناجر", "التاجو")
                    )
                    merchantName = cleanHeaderText(rawMerchantName)
                }
                3 -> {
                    val lat = ocr.readLatin(crop)
                    phone = ProductDictionary.normalizeEgyptianPhone(lat)
                    if (!ProductDictionary.isValidEgyptianMobile(phone)) {
                        // Pass 2: Strict digit-only Tesseract pass!
                        val strict = ocr.readDigitsStrict(crop)
                        val p2 = ProductDictionary.normalizeEgyptianPhone(strict)
                        if (ProductDictionary.isValidEgyptianMobile(p2)) {
                            phone = p2
                        } else if (p2.length > phone.length) {
                            phone = p2
                        }
                    }
                }
                4 -> {
                    val lat = ocr.readLatin(crop)
                    // Fallback: if block 3 missed phone, check if phone shifted to block 4
                    if (!ProductDictionary.isValidEgyptianMobile(phone)) {
                        val maybePhone = ProductDictionary.normalizeEgyptianPhone(lat)
                        if (ProductDictionary.isValidEgyptianMobile(maybePhone)) {
                            phone = maybePhone
                        } else {
                            merchantCode = extractLongDigits(lat, minLen = 2)
                        }
                    } else {
                        merchantCode = extractLongDigits(lat, minLen = 2)
                    }
                }
                5 -> basicTotalCands = parseMoneyCandidates(ocr.readLatin(crop))
                6 -> {
                    headerDateLatin = ocr.readLatin(crop)
                    headerDateArabic = ocr.readArabicHeader(crop, singleLine = true, allowEnglish = false)
                    val dtCheck1 = ProductDictionary.parseArabicDateTime(headerDateArabic, headerDateLatin)
                    if (dtCheck1.dateIso.isBlank()) {
                        val boldDateAr = ocr.readArabicBold(crop, singleLine = true)
                        if (boldDateAr.isNotBlank()) headerDateArabic = "$headerDateArabic $boldDateAr".trim()
                    }
                    if (ProductDictionary.parseArabicDateTime(headerDateArabic, headerDateLatin).dateIso.isBlank()) {
                        val darkDateAr = ocr.readArabicDark(crop, singleLine = true)
                        if (darkDateAr.isNotBlank()) headerDateArabic = "$headerDateArabic $darkDateAr".trim()
                    }
                    if (ProductDictionary.parseArabicDateTime(headerDateArabic, headerDateLatin).dateIso.isBlank()) {
                        val sparseDateAr = ocr.readArabicSparse(crop)
                        if (sparseDateAr.isNotBlank()) headerDateArabic = "$headerDateArabic $sparseDateAr".trim()
                    }
                    val strictDateDigits = ocr.readDigitsStrict(crop)
                    if (strictDateDigits.isNotBlank()) {
                        headerDateLatin = "$headerDateLatin $strictDateDigits".trim()
                    }
                }
                7 -> {
                    val arabic = ocr.readArabicHeader(crop, singleLine = true, allowEnglish = false)
                    orderStatus = stripLabelSmart(arabic, listOf("حالة الطلبية", "حاله الطلبيه", "حالة", "الطلبية"))
                        .ifBlank { "مؤكد" }
                }
            }
            crop.recycle()
        }

        // Extra Phone Recovery: if phone STILL invalid, check full right-header phone band around R[2]..R[4]
        if (!ProductDictionary.isValidEgyptianMobile(phone) && rBlocks.size >= 4) {
            val bPhone = rBlocks[3]
            val wideCrop = GridSlicer.cropCell(
                bmp,
                (bmp.width * 0.50f).toInt(),
                max(0, bPhone.top - 10),
                bmp.width,
                min(bmp.height, bPhone.bottom + 10),
                inset = 0
            )
            val pWide1 = ProductDictionary.normalizeEgyptianPhone(ocr.readLatin(wideCrop))
            val pWide2 = if (ProductDictionary.isValidEgyptianMobile(pWide1)) pWide1
            else ProductDictionary.normalizeEgyptianPhone(ocr.readDigitsStrict(wideCrop))
            wideCrop.recycle()
            if (ProductDictionary.isValidEgyptianMobile(pWide2)) phone = pWide2
        }

        for ((idx, b) in lBlocks.withIndex()) {
            val crop = GridSlicer.cropHeaderBlock(bmp, 0, b.top, layout.headerSplitX, b.bottom)
            val isSingleLine = (b.bottom - b.top + 1) <= singleLineMaxH

            when (idx) {
                0 -> {
                    val arabic = ocr.readArabicHeader(crop, singleLine = isSingleLine, allowEnglish = false)
                    supplierName = normalizeSupplierName(
                        stripLabelSmart(arabic, listOf("المورد", "الموود", "المور", "مورد"))
                    )
                }
                1 -> {
                    val latinCheck = ocr.readLatin(crop)
                    val hasEnglishWords = Regex("[A-Za-z]{4,}").containsMatchIn(latinCheck)
                    val arabic = ocr.readArabicHeader(crop, singleLine = isSingleLine, allowEnglish = hasEnglishWords)
                    branchAddress = cleanHeaderText(
                        stripLabelSmart(arabic, listOf("عنوان الفرع", "عنوان الفوع", "عنوان", "الفرع"))
                    )
                }
                2 -> {
                    val arabic = ocr.readArabicHeader(crop, singleLine = isSingleLine, allowEnglish = false)
                    preferredDeliveryTime = cleanHeaderText(
                        stripLabelSmart(arabic, listOf("وقت التوصيل المفضل", "وقت التوصيل", "التوصيل المفضل", "المفضل"))
                    )
                }
                3 -> netTotalCands = parseMoneyCandidates(ocr.readLatin(crop))
                4 -> discountCands = parseMoneyCandidates(ocr.readLatin(crop))
                5 -> {
                    val arabic = ocr.readArabicHeader(crop, singleLine = isSingleLine, allowEnglish = false)
                    notes = cleanHeaderText(stripLabelSmart(arabic, listOf("ملاحظات", "ملاحظه", "ملاحظ")))
                }
            }
            crop.recycle()
        }

        val previewTop = max(0, (rBlocks.getOrNull(2)?.top ?: (layout.payTableTop * 0.22f).toInt()) - 8)
        val previewBot = min(
            layout.payTableTop,
            max(
                (lBlocks.getOrNull(2)?.bottom ?: (layout.payTableTop * 0.65f).toInt()) + 10,
                (rBlocks.getOrNull(3)?.bottom ?: (layout.payTableTop * 0.50f).toInt()) + 10
            )
        )
        val headerPreviewB64 = if (previewBot > previewTop + 15) {
            GridSlicer.cropHeaderPreviewBase64(bmp, previewTop, previewBot)
        } else ""

        // ---------------- 3-TIER SMART MERCHANT LINKING ----------------
        var merchantFromDirectory = false
        val linkedMerchant = dictionary.db.findMerchantSmart(phone, merchantName, branchAddress)
        if (linkedMerchant != null) {
            merchantFromDirectory = true
            if (ProductDictionary.isValidEgyptianMobile(linkedMerchant.phone)) {
                phone = linkedMerchant.phone
            }
            if (linkedMerchant.merchantName.isNotBlank()) merchantName = linkedMerchant.merchantName
            if (linkedMerchant.branchAddress.isNotBlank()) branchAddress = linkedMerchant.branchAddress
            if (preferredDeliveryTime.isBlank() && linkedMerchant.preferredDeliveryTime.isNotBlank()) {
                preferredDeliveryTime = linkedMerchant.preferredDeliveryTime
            }
            if (supplierName.isBlank() && linkedMerchant.supplierName.isNotBlank()) {
                supplierName = linkedMerchant.supplierName
            }
        }

        // ---------------- 2. PARSE PAYMENTS TABLE ----------------
        data class RawPayment(
            val method: String,
            val amountCands: List<NumCand>,
            val status: String,
            val createdLatin: String,
            val createdArabic: String,
            val updatedLatin: String = "",
            val updatedArabic: String = ""
        )
        val rawPayments = mutableListOf<RawPayment>()
        layout.paymentTable?.let { pTbl ->
            val cols = pTbl.colDividers
            if (cols.size >= 6) {
                for (row in pTbl.rows) {
                    val cUpdated = GridSlicer.cropCell(bmp, cols[0], row.top, cols[1], row.bottom)
                    val cCreated = GridSlicer.cropCell(bmp, cols[1], row.top, cols[2], row.bottom)
                    val cStatus = GridSlicer.cropCell(bmp, cols[2], row.top, cols[3], row.bottom)
                    val cAmount = GridSlicer.cropCell(bmp, cols[3], row.top, cols[4], row.bottom)
                    val cMethod = GridSlicer.cropCell(bmp, cols[4], row.top, cols[5], row.bottom)

                    val amtCands = parseMoneyCandidates(ocr.readLatin(cAmount))
                    val rawMethod = ocr.readArabic(cMethod, singleLine = true)
                    var method = classifyPaymentMethod(rawMethod)
                    if (!method.contains("رصيد") && !method.contains("تقسيط")) {
                        val boldMethod = classifyPaymentMethod(ocr.readArabicBold(cMethod, singleLine = true))
                        if (boldMethod.contains("تقسيط") || boldMethod.contains("رصيد")) {
                            method = boldMethod
                        }
                    }
                    if (!method.contains("رصيد") && !method.contains("تقسيط")) {
                        val darkMethod = classifyPaymentMethod(ocr.readArabicDark(cMethod, singleLine = true))
                        if (darkMethod.contains("تقسيط") || darkMethod.contains("رصيد")) {
                            method = darkMethod
                        }
                    }
                    if (!method.contains("رصيد") && !method.contains("تقسيط")) {
                        val sparseMethod = classifyPaymentMethod(ocr.readArabicSparse(cMethod))
                        if (sparseMethod.contains("تقسيط") || sparseMethod.contains("رصيد")) {
                            method = sparseMethod
                        }
                    }
                    if (!method.contains("رصيد") && !method.contains("تقسيط")) {
                        // Latin slash '/' is uniquely present in "تقسيط / أجل" and reliably detected by ML Kit even on small fonts
                        val latinMethod = ocr.readLatin(cMethod)
                        if (latinMethod.contains("/")) {
                            method = "تقسيط / أجل"
                        }
                    }

                    val status = ocr.readArabic(cStatus, singleLine = true).ifBlank { "قيد الانتظار" }
                    val createdLat = ocr.readLatin(cCreated)
                    var createdAr = ocr.readArabic(cCreated, singleLine = true)
                    if (ProductDictionary.parseArabicDateTime(createdAr, createdLat).dateIso.isBlank()) {
                        val boldCreated = ocr.readArabicBold(cCreated, singleLine = true)
                        if (boldCreated.isNotBlank()) createdAr = "$createdAr $boldCreated".trim()
                    }
                    if (ProductDictionary.parseArabicDateTime(createdAr, createdLat).dateIso.isBlank()) {
                        val darkCreated = ocr.readArabicDark(cCreated, singleLine = true)
                        if (darkCreated.isNotBlank()) createdAr = "$createdAr $darkCreated".trim()
                    }
                    if (ProductDictionary.parseArabicDateTime(createdAr, createdLat).dateIso.isBlank()) {
                        val sparseCreated = ocr.readArabicSparse(cCreated)
                        if (sparseCreated.isNotBlank()) createdAr = "$createdAr $sparseCreated".trim()
                    }
                    val updatedLat = ocr.readLatin(cUpdated)
                    var updatedAr = ocr.readArabic(cUpdated, singleLine = true)
                    if (ProductDictionary.parseArabicDateTime(updatedAr, updatedLat).dateIso.isBlank()) {
                        val updBold = ocr.readArabicBold(cUpdated, singleLine = true)
                        if (updBold.isNotBlank()) updatedAr = "$updatedAr $updBold".trim()
                    }
                    if (ProductDictionary.parseArabicDateTime(createdAr, createdLat).dateIso.isBlank() && updatedAr.isNotBlank()) {
                        createdAr = "$createdAr $updatedAr".trim()
                    }

                    cUpdated.recycle(); cCreated.recycle(); cStatus.recycle(); cAmount.recycle(); cMethod.recycle()

                    if (amtCands.any { it.value > 0.0 } || rawMethod.isNotBlank()) {
                        rawPayments.add(RawPayment(method, amtCands, status, createdLat, createdAr, updatedLat, updatedAr))
                    }
                }
            }
        }

        // ---------------- 3. DUAL-ENGINE INVOICE DATE & EXACT TIME (MULTI-REGION CONSENSUS) ----------------
        val headerDT = ProductDictionary.parseArabicDateTime(headerDateArabic, headerDateLatin)
        val allDTs = mutableListOf(headerDT)
        for (rp in rawPayments) {
            allDTs.add(ProductDictionary.parseArabicDateTime(rp.createdArabic, rp.createdLatin))
            val updDT = ProductDictionary.parseArabicDateTime(rp.updatedArabic, rp.updatedLatin)
            if (updDT.dateIso.isNotBlank()) allDTs.add(updDT)
        }
        // Also try combined Arabic + Latin across header & payments if individual passes only got partial components
        val combinedAr = (listOf(headerDateArabic) + rawPayments.flatMap { listOf(it.createdArabic, it.updatedArabic) }).joinToString(" ")
        val combinedLat = (listOf(headerDateLatin) + rawPayments.flatMap { listOf(it.createdLatin, it.updatedLatin) }).joinToString(" ")
        val validDates = allDTs.map { it.dateIso }.filter { it.matches(Regex("\\d{4}-\\d{2}-\\d{2}")) }

        val invoiceDateIso = if (validDates.isNotEmpty()) {
            val counts = validDates.groupingBy { it }.eachCount()
            val maxVotes = counts.values.maxOrNull() ?: 1
            val topDates = counts.filterValues { it == maxVotes }.keys.toList()
            // On tie: prefer 2-digit day (10..31) over 1-digit day (01..09) since OCR drops leading digits (e.g. 31 -> 01);
            // when tied within the same digit class (e.g. 01 vs 02), trust the invoice header date first.
            val twoDigitTop = topDates.filter { (it.substring(8, 10).toIntOrNull() ?: 0) >= 10 }
            when {
                twoDigitTop.size == 1 -> twoDigitTop.first()
                twoDigitTop.size > 1 -> if (headerDT.dateIso in twoDigitTop) headerDT.dateIso else twoDigitTop.first()
                headerDT.dateIso in topDates -> headerDT.dateIso
                else -> topDates.first()
            }
        } else {
            ProductDictionary.parseArabicDateTime(combinedAr, combinedLat).dateIso
        }
        val invoiceTime = headerDT.timeHm.ifBlank {
            allDTs.firstOrNull { it.timeHm.isNotBlank() }?.timeHm ?: ""
        }
        val createdAt = when {
            invoiceDateIso.isNotBlank() && invoiceTime.isNotBlank() -> "$invoiceDateIso $invoiceTime"
            invoiceDateIso.isNotBlank() -> invoiceDateIso
            invoiceTime.isNotBlank() -> invoiceTime
            else -> cleanHeaderText(headerDateLatin.ifBlank { headerDateArabic })
        }

        // ---------------- 4. PARSE ITEMS TABLE ----------------
        val items = mutableListOf<InvoiceItem>()
        layout.itemsTable?.let { iTbl ->
            val cols = iTbl.colDividers
            if (cols.size >= 9) {
                for (row in iTbl.rows) {
                    val cTotal = GridSlicer.cropCell(bmp, cols[1], row.top, cols[2], row.bottom)
                    val cPrice = GridSlicer.cropCell(bmp, cols[2], row.top, cols[3], row.bottom)
                    val cPieces = GridSlicer.cropCell(bmp, cols[3], row.top, cols[4], row.bottom)
                    val cUnit = GridSlicer.cropCell(bmp, cols[4], row.top, cols[5], row.bottom)
                    val cQty = GridSlicer.cropCell(bmp, cols[5], row.top, cols[6], row.bottom)
                    val cProd = GridSlicer.cropCell(bmp, cols[6], row.top, cols[7], row.bottom)
                    val cSku = GridSlicer.cropCell(bmp, cols[7], row.top, cols[8], row.bottom)

                    val totalCands = parseMoneyCandidates(ocr.readLatin(cTotal))
                    val priceCands = parseMoneyCandidates(ocr.readLatin(cPrice))
                    val rawPieces = extractInt(ocr.readLatin(cPieces))
                    var pieces = if (rawPieces == 9) 6 else rawPieces
                    val qtyCands = parseQuantityCandidates(ocr.readLatin(cQty))
                    val rawUnit = ocr.readArabic(cUnit, singleLine = true)
                    val unit = classifyUnit(rawUnit)

                    // Always read product cell in multi-line block mode first so 2-line names aren't truncated to "0 مل"/"تر"
                    var rawProdArabic = ocr.readArabic(cProd, singleLine = false)
                    val prodLatinHint = ocr.readLatin(cProd)
                    if (ProductDictionary.cleanDisplayProductName(rawProdArabic).length < 12 && cProd.height >= 16) {
                        // Fallback A: high-upscale block read (185px target, 7.5x maxScale)
                        val hiRes = ocr.readArabicHeader(cProd, singleLine = false, allowEnglish = true)
                        if (ProductDictionary.cleanDisplayProductName(hiRes).length > ProductDictionary.cleanDisplayProductName(rawProdArabic).length) {
                            rawProdArabic = hiRes
                        }
                    }
                    if (ProductDictionary.cleanDisplayProductName(rawProdArabic).length < 12 && cProd.height >= 16) {
                        // Fallback B: PSM_SPARSE_TEXT finds all text lines even with uneven spacing
                        val sparse = ocr.readArabicSparse(cProd)
                        if (ProductDictionary.cleanDisplayProductName(sparse).length > ProductDictionary.cleanDisplayProductName(rawProdArabic).length) {
                            rawProdArabic = sparse
                        }
                    }
                    if (ProductDictionary.cleanDisplayProductName(rawProdArabic).length < 12 && cProd.height >= 20) {
                        // Fallback C: clean non-overlapping top (0..48%) & bottom (48..100%) split so line 2 doesn't touch line 1
                        val h = cProd.height
                        val mid = (h * 0.48f).toInt().coerceIn(8, h - 8)
                        val topHalf = Bitmap.createBitmap(cProd, 0, 0, cProd.width, mid)
                        val botHalf = Bitmap.createBitmap(cProd, 0, mid, cProd.width, h - mid)
                        val tTop = ocr.readArabicHeader(topHalf, singleLine = true, allowEnglish = false).trim()
                        val tBot = ocr.readArabicHeader(botHalf, singleLine = true, allowEnglish = false).trim()
                        topHalf.recycle(); botHalf.recycle()
                        val combined = "$tTop $tBot".trim()
                        if (ProductDictionary.cleanDisplayProductName(combined).length > ProductDictionary.cleanDisplayProductName(rawProdArabic).length) {
                            rawProdArabic = combined
                        }
                        if (ProductDictionary.cleanDisplayProductName(rawProdArabic).length < 12) {
                            // Fallback D: dark-gamma OCR for light-gray zebra rows (fixes thin top lines like "ماكسي برتقال - 400 مل")
                            val darkFull = ocr.readArabicDark(cProd, singleLine = false)
                            if (ProductDictionary.cleanDisplayProductName(darkFull).length > ProductDictionary.cleanDisplayProductName(rawProdArabic).length) {
                                rawProdArabic = darkFull
                            }
                            if (ProductDictionary.cleanDisplayProductName(rawProdArabic).length < 12) {
                                val dTopH = Bitmap.createBitmap(cProd, 0, 0, cProd.width, mid)
                                val dBotH = Bitmap.createBitmap(cProd, 0, mid, cProd.width, h - mid)
                                val dtTop = ocr.readArabicDark(dTopH, singleLine = true).trim()
                                val dtBot = ocr.readArabicDark(dBotH, singleLine = true).trim()
                                dTopH.recycle(); dBotH.recycle()
                                val darkComb = "$dtTop $dtBot".trim()
                                if (ProductDictionary.cleanDisplayProductName(darkComb).length > ProductDictionary.cleanDisplayProductName(rawProdArabic).length) {
                                    rawProdArabic = darkComb
                                }
                            }
                        }
                    }
                    val sku = extractLongDigits(ocr.readLatin(cSku), minLen = 2)

                    cTotal.recycle(); cPrice.recycle(); cPieces.recycle(); cUnit.recycle()
                    cQty.recycle(); cProd.recycle(); cSku.recycle()

                    val initialPrice = priceCands.firstOrNull()?.value ?: 0.0
                    val preMatch = dictionary.matchProduct(rawProdArabic, prodLatinHint, pieces, initialPrice)

                    val solved = solveLineNumbers(qtyCands, priceCands, totalCands, preMatch.catalogAvgPrice)
                    val qty = solved.first
                    val unitPrice = solved.second
                    val lineTotal = solved.third

                    val match = dictionary.matchProduct(rawProdArabic, prodLatinHint, pieces, unitPrice)
                    if (pieces == 0 && match.catalogPieces > 0) pieces = match.catalogPieces

                    val expectedLine = round2(qty * unitPrice)
                    val diff = round2(lineTotal - expectedLine)
                    val mathOk = qty > 0.0 && unitPrice > 0.0 && abs(diff) <= 0.06

                    val previewB64 = GridSlicer.cropRowPreviewBase64(bmp, cols[1], row.top, cols[7], row.bottom)

                    items.add(
                        InvoiceItem(
                            sku = sku,
                            productName = match.productName.ifBlank { "صنف غير معروف" },
                            rawProductName = ProductDictionary.cleanDisplayProductName(rawProdArabic),
                            quantity = qty,
                            unit = unit,
                            piecesPerUnit = pieces,
                            unitPrice = unitPrice,
                            lineTotal = lineTotal,
                            notes = "",
                            mathOk = mathOk,
                            mathDiff = diff,
                            rowPreviewBase64 = previewB64,
                            matchedCatalog = match.matchedCatalog,
                            matchConfidence = round2(match.confidence),
                            suggestions = match.suggestions
                        )
                    )
                }
            }
        }

        // ---------------- 5. RECONCILE TOTALS & PAYMENTS ----------------
        val itemsSum = round2(items.sumOf { it.lineTotal })
        val discount = pickClosestOrBest(discountCands, target = 0.0, preferSmall = true)
        val expectedNet = if (itemsSum > 0.0) round2(itemsSum - discount) else 0.0

        var netTotal = pickClosestOrBest(netTotalCands, target = expectedNet)
        var basicTotal = pickClosestOrBest(basicTotalCands, target = if (itemsSum > 0.0) itemsSum else netTotal)
        if (netTotal <= 0.0 && basicTotal > 0.0) netTotal = basicTotal
        if (basicTotal <= 0.0 && netTotal > 0.0) basicTotal = netTotal
        // Snap small dropped cents (e.g. 2585 vs 2585.25) when all rows are mathematically valid,
        // while preserving explicit printed fractional cents within ±0.05 (Kartona line-rounding variance)
        val netHasFractionalCents = abs(netTotal - round(netTotal)) >= 0.005
        if (items.isNotEmpty() && items.all { it.mathOk } && abs(expectedNet - netTotal) in 0.01..0.99) {
            val isMinorRoundingVariance = netHasFractionalCents && abs(expectedNet - netTotal) <= 0.05
            if (!isMinorRoundingVariance) {
                netTotal = expectedNet
                basicTotal = itemsSum
            }
        }

        val targetPaySum = if (netTotal > 0.0) netTotal else itemsSum
        val solvedPaymentAmounts = solvePaymentAmounts(rawPayments.map { it.amountCands }, targetPaySum)
        val payments = rawPayments.mapIndexed { idx, rp ->
            var amt = solvedPaymentAmounts.getOrElse(idx) { rp.amountCands.firstOrNull()?.value ?: 0.0 }
            // Snap single payment row if within ±0.99 EGP of target (fixes 6556 vs 6556.25!)
            if (rawPayments.size == 1 && !rp.method.contains("رصيد") && targetPaySum > 0.0 && abs(amt - targetPaySum) in 0.01..0.99) {
                amt = targetPaySum
            }
            PaymentEntry(rp.method, amt, "قيد الانتظار", createdAt, createdAt)
        }.toMutableList()

        // Recover missing payment remainder (e.g. Kartona credit 20 out of 2059 when 2nd row was dropped or read as 0!)
        val prePaySum = round2(payments.sumOf { it.amount })
        if (targetPaySum > prePaySum + 1.0) {
            val rem = round2(targetPaySum - prePaySum)
            val zeroNonCreditIdx = payments.indexOfFirst { !it.method.contains("رصيد") && it.amount <= 0.01 }
            if (zeroNonCreditIdx >= 0) {
                val p0 = payments[zeroNonCreditIdx]
                payments[zeroNonCreditIdx] = p0.copy(amount = rem)
            } else if (payments.isNotEmpty() && payments.all { it.method.contains("رصيد") }) {
                payments.add(PaymentEntry("نقداً", rem, "قيد الانتظار", createdAt, createdAt))
            }
        }

        val paymentsSum = round2(payments.sumOf { it.amount })

        var kartonaCredit = 0.0
        var cashToCollect = 0.0
        var creditToCollect = 0.0

        for (p in payments) {
            when {
                p.method.contains("رصيد") -> kartonaCredit = round2(kartonaCredit + p.amount)
                p.method.contains("أجل") || p.method.contains("تقسيط") -> creditToCollect = round2(creditToCollect + p.amount)
                else -> cashToCollect = round2(cashToCollect + p.amount)
            }
        }

        val paymentTypeSummary = when {
            creditToCollect > 0.0 && cashToCollect > 0.0 -> "نقدي + آجل"
            creditToCollect > 0.0 -> "تقسيط / أجل"
            cashToCollect > 0.0 -> "نقداً"
            kartonaCredit > 0.0 -> "رصيد كرتونة"
            else -> "غير محدد"
        }

        val badRows = items.count { !it.mathOk }
        val unmatchedRows = items.count { !it.matchedCatalog }
        if (orderId.isBlank()) warnings.add("لم يتم قراءة رقم الطلبية — يرجى إدخاله يدوياً")
        if (!ProductDictionary.isValidEgyptianMobile(phone)) {
            warnings.add("رقم الموبايل غير مكتمل أو غير صحيح — يرجى مراجعته لربط التاجر")
        }
        if (items.isEmpty()) warnings.add("لم يتم اكتشاف صفوف جدول الأصناف — تأكد أن الصورة فاتورة كرتونة واضحة")
        if (badRows > 0) warnings.add("يوجد $badRows سطر به فرق حسابي يحتاج مراجعة")
        if (unmatchedRows > 0) warnings.add("يوجد $unmatchedRows صنف غير مطابق للكتالوج — اختر الصنف الصحيح بضغطة واحدة")
        if (netTotal > 0.0 && items.isNotEmpty() && abs(itemsSum - netTotal) > 0.25) {
            warnings.add("مجموع الأصناف ($itemsSum) يختلف عن الصافي ($netTotal)")
        }
        if (netTotal > 0.0 && payments.isNotEmpty() && abs(paymentsSum - netTotal) > 0.25) {
            warnings.add("مجموع المدفوعات ($paymentsSum) يختلف عن الصافي ($netTotal)")
        }

        val isMathValid = warnings.isEmpty()

        return ParsedInvoice(
            platform = platformId,
            orderId = orderId,
            merchantName = merchantName,
            supplierName = supplierName,
            phone = phone,
            branchAddress = branchAddress,
            preferredDeliveryTime = preferredDeliveryTime,
            merchantCode = merchantCode,
            basicTotal = basicTotal,
            netTotal = netTotal,
            discount = discount,
            createdAt = createdAt,
            invoiceDateIso = invoiceDateIso,
            invoiceTime = invoiceTime,
            orderStatus = orderStatus,
            notes = notes,
            payments = payments,
            items = items,
            kartonaCredit = kartonaCredit,
            cashToCollect = cashToCollect,
            creditToCollect = creditToCollect,
            paymentTypeSummary = paymentTypeSummary,
            itemsSum = itemsSum,
            paymentsSum = paymentsSum,
            isMathValid = isMathValid,
            warnings = warnings,
            headerPreviewBase64 = headerPreviewB64,
            merchantFromDirectory = merchantFromDirectory,
            rawMerchantName = rawMerchantName
        )
    }

    private fun normalizeDigitsText(text: String): String {
        return ProductDictionary.toAsciiDigits(text)
            .replace("،", ",")
            .replace("O", "0").replace("o", "0")
            .replace("l", "1").replace("I", "1").replace("|", "1")
            .replace("S", "5").replace("s", "5")
            .replace("B", "8")
    }

    private fun parseMoneyCandidates(text: String): List<NumCand> {
        val s = normalizeDigitsText(text)
        val cands = mutableListOf<NumCand>()
        fun add(v: Double, prio: Double) {
            val rv = round2(v)
            if (rv >= 0.0 && cands.none { abs(it.value - rv) < 0.005 }) cands.add(NumCand(rv, prio))
        }

        val mDot = Regex("(\\d{1,3}(?:,\\d{3})+|\\d+)\\.(\\d{1,2})(?!\\d)").find(s)
        if (mDot != null) {
            val whole = mDot.groupValues[1].replace(",", "")
            val frac = mDot.groupValues[2].padEnd(2, '0')
            "$whole.$frac".toDoubleOrNull()?.let { add(it, 10.0) }
            return cands
        }

        val mSp = Regex("(\\d{1,3}(?:[,\\s]\\d{3})+|\\d+)[,\\s](\\d{2})(?!\\d)").find(s)
        if (mSp != null) {
            val whole = mSp.groupValues[1].replace(Regex("[,\\s]"), "")
            val frac = mSp.groupValues[2]
            "$whole.$frac".toDoubleOrNull()?.let { add(it, 9.0) }
            whole.toDoubleOrNull()?.let { add(it, 3.5) }
        }

        val mInt = Regex("\\d{1,3}(?:,\\d{3})+|\\d+").find(s)
        if (mInt != null) {
            val matched = mInt.value
            val rawStr = matched.replace(",", "")
            val rawVal = rawStr.toDoubleOrNull() ?: 0.0
            if (rawStr == "0" || rawStr == "00" || rawStr == "000") {
                add(0.0, 10.0)
            } else if (rawStr.length >= 3 && !matched.contains(",")) {
                add(rawVal / 100.0, 8.5)
                add(rawVal, 5.0)
            } else {
                add(rawVal, 7.5)
                if (rawStr.length >= 3) add(rawVal / 100.0, 4.5)
            }
        }

        if (cands.isEmpty()) cands.add(NumCand(0.0, 0.0))
        return cands.sortedByDescending { it.priority }
    }

    private fun parseQuantityCandidates(text: String): List<NumCand> {
        val s = normalizeDigitsText(text)
        val cands = mutableListOf<NumCand>()
        fun add(v: Double, prio: Double) {
            val rv = round2(v)
            if (rv >= 0.0 && cands.none { abs(it.value - rv) < 0.005 }) cands.add(NumCand(rv, prio))
        }

        val mDot = Regex("(\\d+)\\.(\\d{1,2})(?!\\d)").find(s)
        if (mDot != null) {
            "${mDot.groupValues[1]}.${mDot.groupValues[2]}".toDoubleOrNull()?.let { add(it, 10.0) }
            return cands
        }

        val mSp = Regex("(\\d+)[,\\s](\\d)(?!\\d)").find(s)
        if (mSp != null) {
            "${mSp.groupValues[1]}.${mSp.groupValues[2]}".toDoubleOrNull()?.let { add(it, 9.0) }
            mSp.groupValues[1].toDoubleOrNull()?.let { add(it, 4.0) }
        }

        val mInt = Regex("\\d+").find(s)
        if (mInt != null) {
            val rawStr = mInt.value
            val rawVal = rawStr.toDoubleOrNull() ?: 0.0
            if (rawStr.length >= 2 && (rawStr.endsWith("0") || rawStr.endsWith("5"))) {
                add(rawVal / 10.0, 8.5)
                add(rawVal, 5.5)
            } else {
                add(rawVal, 7.5)
                if (rawVal >= 10.0) add(rawVal / 10.0, 3.0)
            }
        }

        if (cands.isEmpty()) cands.add(NumCand(0.0, 0.0))
        return cands.sortedByDescending { it.priority }
    }

    private fun isPricePlausible(p: Double, catalogAvgPrice: Double): Boolean {
        if (p < 15.0 || p > 2500.0) return false
        if (catalogAvgPrice > 0.0) {
            val pct = abs(p - catalogAvgPrice) / catalogAvgPrice
            return pct <= 0.28
        }
        return true
    }

    private fun isCleanQty(q: Double): Boolean {
        if (q < 0.5 || q > 200.0) return false
        val nearestHalf = Math.round(q * 2.0) / 2.0
        return abs(q - nearestHalf) <= 0.02
    }

    private fun solveLineNumbers(
        qs: List<NumCand>,
        ps: List<NumCand>,
        ts: List<NumCand>,
        catalogAvgPrice: Double
    ): Triple<Double, Double, Double> {
        var best = Triple(qs.first().value, ps.first().value, ts.first().value)
        var bestScore = -1e9
        for (q in qs) {
            for (p in ps) {
                for (t in ts) {
                    if (q.value <= 0.0 || p.value <= 0.0 || t.value <= 0.0) continue
                    val diff = abs(q.value * p.value - t.value)
                    var score = q.priority + p.priority + t.priority
                    score += when {
                        diff <= 0.06 -> 120.0
                        diff <= 0.25 -> 45.0
                        else -> -min(85.0, diff)
                    }
                    if (catalogAvgPrice > 0.0) {
                        val pct = abs(p.value - catalogAvgPrice) / catalogAvgPrice
                        if (pct <= 0.30) score += 28.0
                        else if (pct > 0.75) score -= 28.0
                    } else if (p.value in 15.0..1800.0) score += 10.0
                    if (q.value in 0.5..90.0) score += 8.0
                    if (score > bestScore) { bestScore = score; best = Triple(q.value, p.value, t.value) }
                }
            }
        }

        var (q, p, t) = best
        if (q > 0.0 && p > 0.0 && t > 0.0 && abs(q * p - t) <= 0.06) return best

        // Recovery 1: Qty missing (0) while Price & Total are valid (e.g. 0 * 95 = 190 -> qty = 2)
        if (q <= 0.0 && p >= 15.0 && t >= p - 0.1) {
            val derivedQ = t / p
            if (isCleanQty(derivedQ)) {
                val rq = Math.round(derivedQ * 2.0) / 2.0
                if (abs(rq * p - t) <= 0.08) return Triple(rq, p, t)
            }
        }

        // Recovery 2: Price missing (0) or misread (e.g. 6.62, 17.25, 178) while Qty & Total are valid -> P = T / Q
        if (q > 0.0 && t > 0.0 && (p <= 0.0 || !isPricePlausible(p, catalogAvgPrice) || abs(q * p - t) > 0.06)) {
            val derivedP = round2(t / q)
            if (isPricePlausible(derivedP, catalogAvgPrice) && abs(q * derivedP - t) <= 0.06) {
                // Only override an existing plausible price if the original didn't match math AND derivedP is closer to catalog
                val origPlausible = isPricePlausible(p, catalogAvgPrice)
                if (!origPlausible || (catalogAvgPrice > 0.0 && abs(derivedP - catalogAvgPrice) < abs(p - catalogAvgPrice))) {
                    return Triple(q, derivedP, t)
                }
            }
        }

        // Recovery 3: Qty & Price are both valid & plausible, but Total dropped decimal (351 vs 351.75) or glued/dropped a leading digit (2351.75 or 17.25)
        if (q > 0.0 && isPricePlausible(p, catalogAvgPrice)) {
            val exp = round2(q * p)
            val droppedCents = t > 0.0 && kotlin.math.floor(exp) == kotlin.math.floor(t) && abs(exp - t) < 1.0
            val expStr = String.format(Locale.US, "%.2f", exp)
            val totStr = String.format(Locale.US, "%.2f", t)
            val digitGlitch = t > 0.0 && (
                (totStr.length > expStr.length && totStr.endsWith(expStr)) ||
                (expStr.length > totStr.length && expStr.endsWith(totStr))
            )
            if (t <= 0.0 || droppedCents || digitGlitch) {
                return Triple(q, p, exp)
            }
        }

        // Recovery 4: Both Qty=0 and Price garbled (e.g. 0 * 0.6 = 218), recover from Total & catalogAvgPrice
        if (q <= 0.0 && t >= 15.0 && catalogAvgPrice > 0.0) {
            val estQ = Math.round(t / catalogAvgPrice).toDouble()
            if (estQ >= 1.0 && estQ <= 100.0) {
                val derivedP = round2(t / estQ)
                if (abs(derivedP - catalogAvgPrice) / catalogAvgPrice <= 0.14 && abs(estQ * derivedP - t) <= 0.06) {
                    return Triple(estQ, derivedP, t)
                }
            }
        }

        return best
    }

    private fun pickClosestOrBest(cands: List<NumCand>, target: Double, preferSmall: Boolean = false): Double {
        if (cands.isEmpty()) return 0.0
        if (target > 0.0) {
            val match = cands.minByOrNull { abs(it.value - target) }
            if (match != null && abs(match.value - target) <= max(0.30, target * 0.005)) return match.value
        }
        if (preferSmall) {
            cands.firstOrNull { it.value == 0.0 }?.let { return 0.0 }
        }
        return cands.first().value
    }

    private fun solvePaymentAmounts(candLists: List<List<NumCand>>, targetSum: Double): List<Double> {
        if (candLists.isEmpty()) return emptyList()
        val defaults = candLists.map { it.firstOrNull()?.value ?: 0.0 }
        if (targetSum <= 0.0) return defaults
        if (candLists.size == 1) return listOf(pickClosestOrBest(candLists[0], targetSum))
        if (candLists.size == 2) {
            var bestPair = Pair(defaults[0], defaults[1])
            var bestScore = -1e9
            for (a in candLists[0]) {
                for (b in candLists[1]) {
                    val diff = abs((a.value + b.value) - targetSum)
                    var score = a.priority + b.priority
                    score += if (diff <= 0.15) 120.0 else -min(90.0, diff)
                    if (score > bestScore) { bestScore = score; bestPair = Pair(a.value, b.value) }
                }
            }
            return listOf(bestPair.first, bestPair.second)
        }
        return defaults
    }

    private fun extractLongDigits(text: String, minLen: Int): String {
        val cleaned = normalizeDigitsText(text).replace(Regex("[^0-9]"), " ")
        return Regex("\\d{$minLen,}").findAll(cleaned).map { it.value }.maxByOrNull { it.length } ?: ""
    }

    private fun extractInt(text: String): Int {
        val m = Regex("\\d+").find(normalizeDigitsText(text))
        return m?.value?.toIntOrNull() ?: 0
    }

    private fun stripLabelSmart(text: String, labels: List<String>): String {
        var s = text.replace('：', ':').replace('؛', ':').trim()
        val normLabels = labels.map { ProductDictionary.normalizeArabic(it) }
        val colonIdx = s.indexOf(':')
        if (colonIdx != -1) {
            val left = s.substring(0, colonIdx).trim()
            val right = s.substring(colonIdx + 1).trim()
            val leftNorm = ProductDictionary.normalizeArabic(left)
            val rightNorm = ProductDictionary.normalizeArabic(right)
            val leftIsLabel = normLabels.any { nl -> leftNorm.contains(nl) || (nl.length >= 4 && leftNorm.contains(nl.take(4))) }
            val rightIsLabel = normLabels.any { nl -> rightNorm.contains(nl) || (nl.length >= 4 && rightNorm.contains(nl.take(4))) }
            s = when {
                leftIsLabel && !rightIsLabel -> right
                rightIsLabel && !leftIsLabel -> left
                else -> if (right.isNotBlank()) right else left
            }
        } else {
            for (lbl in labels) {
                if (s.startsWith(lbl)) s = s.removePrefix(lbl).trim()
                if (s.endsWith(lbl)) s = s.removeSuffix(lbl).trim()
            }
            val words = s.split(" ").filter { it.isNotBlank() }
            if (words.size >= 2) {
                val firstNorm = ProductDictionary.normalizeArabic(words[0])
                val firstTwoNorm = ProductDictionary.normalizeArabic(words.take(2).joinToString(" "))
                if (normLabels.any { it == firstTwoNorm }) s = words.drop(2).joinToString(" ")
                else if (normLabels.any { it == firstNorm || (it.length >= 4 && firstNorm.startsWith(it.take(4))) }) s = words.drop(1).joinToString(" ")
            }
        }
        return s.trim(':', '：', ';', '؛', '.', '-', '_', '،', ' ')
    }

    private fun cleanHeaderText(s: String): String =
        ProductDictionary.toAsciiDigits(s).replace(Regex("[|~`^]+"), " ").replace(Regex("\\s+"), " ").trim(':', '-', '،', '.', ' ')

    private fun normalizeSupplierName(s: String): String {
        val clean = cleanHeaderText(s)
        val n = ProductDictionary.normalizeArabic(clean)
        return when {
            n.contains("الهدي") && (n.contains("جمله") || n.contains("2")) -> "شركة الهدى 2 (جملة الجملة)"
            n.contains("الهدي") && (n.contains("تجار") || n.contains("توزيع")) -> "شركة الهدى للتجارة والتوزيع"
            else -> clean
        }
    }

    private fun classifyPaymentMethod(raw: String): String {
        val n = ProductDictionary.normalizeArabic(raw)
        return when {
            n.contains("رصيد") || n.contains("كرتون") -> "رصيد كرتونة"
            raw.contains("/") || raw.contains("\\") || n.contains("اجل") || n.contains("احل") ||
            n.contains("اخل") || n.contains("تقسيط") || n.contains("تقصيط") || n.contains("تفسيط") ||
            n.contains("تغسيط") || n.contains("تقطيط") || n.contains("تفيط") || n.contains("نقصيط") ||
            n.contains("نقسيط") || n.contains("قسط") || n.contains("قصيط") || n.contains("تقسي") ||
            n.contains("تقس") || n.contains("تقص") || n.contains("أجل") || n.contains("آجل") -> "تقسيط / أجل"
            // All real OCR misreads of "نقداً" observed in Kartona invoices
            n.contains("نقد") || n.contains("كاش") || n.contains("ثقد") || n.contains("تقد") ||
            n.contains("ثقم") || n.contains("فقد") || n.contains("قدا") || n.contains("ناد") ||
            n.contains("تدا") || n.contains("تهدا") || n.length <= 2 -> "نقداً"
            else -> raw.ifBlank { "نقداً" }
        }
    }

    private fun classifyUnit(raw: String): String {
        val n = ProductDictionary.normalizeArabic(raw)
        return when {
            n.contains("شرنك") || n.contains("شرن") -> "شرنك"
            n.contains("علب") -> "علبة"
            n.contains("باك") -> "باكت"
            else -> "كرتونة"
        }
    }

    private fun round2(v: Double): Double = round(v * 100.0) / 100.0
}
