package com.kartonascan.app

import android.content.Context
import android.util.Xml
import org.json.JSONArray
import org.json.JSONObject
import org.xmlpull.v1.XmlPullParser
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Pure Kotlin zero-dependency Excel (.xlsx) Writer + Multi-Format Database Importer (.xlsx, .csv, .tsv, .json).
 */
object ExcelExporter {

    private data class SheetData(val name: String, val rows: List<List<Any>>)
    private data class LoadAgg(var qty: Double = 0.0, var totalPieces: Int = 0, var totalValue: Double = 0.0, var orderCount: Int = 0)

    // ==================== DATABASE TEMPLATES ====================
    fun exportMerchantsTemplateXlsx(context: Context): File {
        val rows = listOf(
            listOf("اسم التاجر", "رقم الموبايل", "العنوان", "وقت التوصيل", "المورد"),
            listOf("ماركت المثال", "01012345678", "شارع الجمهورية - المرج", "بعد العصر", "شركة الهدى للتجارة والتوزيع"),
            listOf("ألبان النور", "01198765432", "عين شمس الشرقية", "على مدار اليوم", "شركة الهدى 2 (جملة الجملة)")
        )
        val dir = File(context.cacheDir, "exports").apply { mkdirs() }
        val file = File(dir, "Template_Merchants_DB.xlsx")
        writeXlsx(file, listOf(SheetData("قاعدة التجار", rows)))
        return file
    }

    fun exportProductsTemplateXlsx(context: Context): File {
        val rows = listOf(
            listOf("اسم المنتج", "سعر البيع", "سعر الشراء", "عدد القطع", "الرصيد بالمخزن"),
            listOf("بيورتي مياه طبيعية - 1.5 لتر", 88.0, 82.0, 12, 20),
            listOf("توب مشروب غازي بطعم الكولا - 1 لتر", 66.0, 61.0, 6, 15)
        )
        val dir = File(context.cacheDir, "exports").apply { mkdirs() }
        val file = File(dir, "Template_Products_DB.xlsx")
        writeXlsx(file, listOf(SheetData("قاعدة المنتجات", rows)))
        return file
    }

    // ==================== MULTI-FORMAT DATABASE IMPORTER (.xlsx / .csv / .tsv / .json) ====================
    fun parseMerchantsFromStream(input: InputStream): List<MerchantProfile> {
        val bytes = input.readBytes()
        if (bytes.isEmpty()) return emptyList()
        if (isZipBytes(bytes)) {
            return rowsToMerchants(readFirstXlsxSheet(bytes))
        }
        val text = decodeTextBytes(bytes).trim()
        if (text.startsWith("{") || text.startsWith("[")) {
            return parseMerchantsJson(text)
        }
        return rowsToMerchants(parseDelimitedText(text))
    }

    fun parseMerchantsFromText(text: String): List<MerchantProfile> {
        val t = text.trim()
        if (t.isBlank()) return emptyList()
        if (t.startsWith("{") || t.startsWith("[")) return parseMerchantsJson(t)
        return rowsToMerchants(parseDelimitedText(t))
    }

    fun parseProductsFromStream(input: InputStream): List<CatalogProduct> {
        val bytes = input.readBytes()
        if (bytes.isEmpty()) return emptyList()
        if (isZipBytes(bytes)) {
            return rowsToProducts(readFirstXlsxSheet(bytes))
        }
        val text = decodeTextBytes(bytes).trim()
        if (text.startsWith("{") || text.startsWith("[")) {
            return parseProductsJson(text)
        }
        return rowsToProducts(parseDelimitedText(text))
    }

    fun parseProductsFromText(text: String): List<CatalogProduct> {
        val t = text.trim()
        if (t.isBlank()) return emptyList()
        if (t.startsWith("{") || t.startsWith("[")) return parseProductsJson(t)
        return rowsToProducts(parseDelimitedText(t))
    }

    private fun isZipBytes(b: ByteArray): Boolean = b.size >= 4 && b[0] == 0x50.toByte() && b[1] == 0x4B.toByte()

    private fun decodeTextBytes(b: ByteArray): String {
        val s = String(b, Charsets.UTF_8)
        return if (s.startsWith("\uFEFF")) s.substring(1) else s
    }

    private fun parseMerchantsJson(text: String): List<MerchantProfile> {
        val out = mutableListOf<MerchantProfile>()
        val arr = if (text.startsWith("[")) JSONArray(text) else {
            val obj = JSONObject(text)
            obj.optJSONArray("merchants") ?: obj.optJSONArray("data") ?: obj.optJSONArray("customers") ?: JSONArray()
        }
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val name = pickJsonStr(o, listOf("merchantName", "name", "merchant", "التاجر", "اسم التاجر", "الاسم"))
            val phone = pickJsonStr(o, listOf("phone", "mobile", "tel", "الموبايل", "التليفون", "الهاتف", "رقم الموبايل", "رقم الهاتف"))
            val addr = pickJsonStr(o, listOf("branchAddress", "address", "العنوان", "عنوان الفرع"))
            val del = pickJsonStr(o, listOf("preferredDeliveryTime", "deliveryTime", "وقت التوصيل", "التوصيل"))
            val sup = pickJsonStr(o, listOf("supplierName", "supplier", "المورد"))
            if (name.isNotBlank() && phone.isNotBlank()) out.add(MerchantProfile(phone, name, addr, del, sup))
        }
        return out
    }

    private fun parseProductsJson(text: String): List<CatalogProduct> {
        val out = mutableListOf<CatalogProduct>()
        val arr = if (text.startsWith("[")) JSONArray(text) else {
            val obj = JSONObject(text)
            obj.optJSONArray("catalog") ?: obj.optJSONArray("products") ?: obj.optJSONArray("items") ?: obj.optJSONArray("data") ?: JSONArray()
        }
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val name = pickJsonStr(o, listOf("name", "productName", "product", "المنتج", "اسم المنتج", "الصنف", "الاسم"))
            val price = pickJsonNum(o, listOf("avgPrice", "price", "sellPrice", "unitPrice", "السعر", "سعر البيع"))
            val cost = pickJsonNum(o, listOf("costPrice", "cost", "buyPrice", "سعر الشراء", "التكلفة"))
            val pcs = pickJsonNum(o, listOf("piecesPerUnit", "pieces", "القطع", "عدد القطع")).toInt()
            val stock = pickJsonNum(o, listOf("stockQty", "stock", "qty", "الرصيد", "المخزون", "الكمية"))
            if (name.isNotBlank()) out.add(CatalogProduct(name, pcs, price, cost, stockQty = stock))
        }
        return out
    }

    private fun pickJsonStr(o: JSONObject, keys: List<String>): String {
        for (k in keys) {
            if (o.has(k)) {
                val v = o.optString(k, "").trim()
                if (v.isNotBlank()) return v
            }
        }
        return ""
    }

    private fun pickJsonNum(o: JSONObject, keys: List<String>): Double {
        for (k in keys) {
            if (o.has(k)) {
                val v = o.optString(k, "").replace(Regex("[^0-9.]"), "").toDoubleOrNull()
                if (v != null && v > 0.0) return v
            }
        }
        return 0.0
    }

    private fun rowsToMerchants(rows: List<List<String>>): List<MerchantProfile> {
        if (rows.isEmpty()) return emptyList()
        val first = rows[0].map { ProductDictionary.normalizeArabic(it).lowercase() }
        var nameCol = first.indexOfFirst { it.contains("تاجر") || it.contains("اسم") || it.contains("عميل") || it.contains("name") || it.contains("merchant") }
        var phoneCol = first.indexOfFirst { it.contains("موبايل") || it.contains("تليفون") || it.contains("هاتف") || it.contains("رقم") || it.contains("phone") || it.contains("mobile") || it.contains("tel") }
        var addrCol = first.indexOfFirst { it.contains("عنوان") || it.contains("فرع") || it.contains("منطق") || it.contains("address") }
        var delCol = first.indexOfFirst { it.contains("توصيل") || it.contains("وقت") || it.contains("delivery") }
        var supCol = first.indexOfFirst { it.contains("مورد") || it.contains("supplier") }

        val hasHeader = (nameCol != -1 || phoneCol != -1 || addrCol != -1)
        val startIdx = if (hasHeader) 1 else 0

        val out = mutableListOf<MerchantProfile>()
        for (i in startIdx until rows.size) {
            val r = rows[i].map { it.trim() }
            if (r.all { it.isBlank() }) continue

            // If no header was present, auto-detect phone column per row!
            var ph = if (phoneCol in r.indices) r[phoneCol] else ""
            var usedPhoneIdx = phoneCol
            if (!ProductDictionary.isValidEgyptianMobile(ProductDictionary.normalizeEgyptianPhone(ph))) {
                val autoIdx = r.indexOfFirst { ProductDictionary.isValidEgyptianMobile(ProductDictionary.normalizeEgyptianPhone(it)) }
                if (autoIdx != -1) { ph = r[autoIdx]; usedPhoneIdx = autoIdx }
            }
            val nm = if (nameCol in r.indices && nameCol != usedPhoneIdx) r[nameCol]
            else r.withIndex().firstOrNull { it.index != usedPhoneIdx && it.value.isNotBlank() }?.value ?: ""
            val ad = if (addrCol in r.indices && addrCol != usedPhoneIdx) r[addrCol]
            else r.withIndex().firstOrNull { it.index != usedPhoneIdx && it.value != nm && it.value.length >= 4 }?.value ?: ""
            val dl = if (delCol in r.indices) r[delCol] else ""
            val sp = if (supCol in r.indices) r[supCol] else ""

            if (nm.isNotBlank() && ph.isNotBlank()) out.add(MerchantProfile(ph, nm, ad, dl, sp))
        }
        return out
    }

    private fun rowsToProducts(rows: List<List<String>>): List<CatalogProduct> {
        if (rows.isEmpty()) return emptyList()
        val first = rows[0].map { ProductDictionary.normalizeArabic(it).lowercase() }
        var nameCol = first.indexOfFirst { it.contains("منتج") || it.contains("صنف") || it.contains("اسم") || it.contains("product") || it.contains("item") || it.contains("name") }
        var priceCol = first.indexOfFirst { (it.contains("سعر") && !it.contains("شراء") && !it.contains("تكلف")) || it.contains("بيع") || it.contains("price") }
        var costCol = first.indexOfFirst { it.contains("شراء") || it.contains("تكلف") || it.contains("cost") || it.contains("buy") }
        var pcsCol = first.indexOfFirst { it.contains("قطع") || it.contains("عبو") || it.contains("pieces") || it.contains("pcs") }
        var stockCol = first.indexOfFirst { it.contains("رصيد") || it.contains("مخز") || it.contains("كمي") || it.contains("stock") || it.contains("qty") }

        val hasHeader = (nameCol != -1 || priceCol != -1 || costCol != -1)
        val startIdx = if (hasHeader) 1 else 0
        if (!hasHeader) {
            nameCol = 0; priceCol = 1; costCol = 2; pcsCol = 3; stockCol = 4
        } else if (nameCol == -1) {
            nameCol = 0
        }

        fun numAt(r: List<String>, idx: Int): Double {
            if (idx !in r.indices) return 0.0
            return ProductDictionary.toAsciiDigits(r[idx]).replace(",", "").replace(Regex("[^0-9.]"), "").toDoubleOrNull() ?: 0.0
        }

        val out = mutableListOf<CatalogProduct>()
        for (i in startIdx until rows.size) {
            val r = rows[i].map { it.trim() }
            if (r.all { it.isBlank() } || nameCol !in r.indices) continue
            val name = r[nameCol]
            if (name.length < 2) continue
            out.add(
                CatalogProduct(
                    name = name,
                    piecesPerUnit = numAt(r, pcsCol).toInt(),
                    avgPrice = numAt(r, priceCol),
                    costPrice = numAt(r, costCol),
                    stockQty = numAt(r, stockCol)
                )
            )
        }
        return out
    }

    private fun parseDelimitedText(text: String): List<List<String>> {
        val lines = text.lines().filter { it.trim().isNotBlank() }
        if (lines.isEmpty()) return emptyList()
        val sample = lines[0]
        val delim = when {
            sample.contains('\t') -> '\t'
            sample.contains('|') -> '|'
            sample.count { it == ';' } > sample.count { it == ',' } -> ';'
            sample.contains(',') -> ','
            else -> '-'
        }
        return lines.map { line -> splitCsvLine(line, delim) }
    }

    private fun splitCsvLine(line: String, delim: Char): List<String> {
        val res = mutableListOf<String>()
        val sb = StringBuilder()
        var inQuotes = false
        var i = 0
        while (i < line.length) {
            val c = line[i]
            if (c == '"') {
                if (inQuotes && i + 1 < line.length && line[i + 1] == '"') { sb.append('"'); i += 2; continue }
                inQuotes = !inQuotes
            } else if (c == delim && !inQuotes) {
                res.add(sb.toString().trim()); sb.setLength(0)
            } else {
                sb.append(c)
            }
            i++
        }
        res.add(sb.toString().trim())
        return res
    }

    /**
     * Pure Kotlin .xlsx reader (parses sharedStrings.xml + sheet1.xml using Android's built-in XmlPullParser).
     */
    private fun readFirstXlsxSheet(zipBytes: ByteArray): List<List<String>> {
        var sharedXml: ByteArray? = null
        var sheetXml: ByteArray? = null
        ZipInputStream(ByteArrayInputStream(zipBytes)).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                val nm = entry.name.lowercase()
                if (nm == "xl/sharedstrings.xml") sharedXml = zis.readBytes()
                else if (nm == "xl/worksheets/sheet1.xml" || (sheetXml == null && nm.startsWith("xl/worksheets/sheet") && nm.endsWith(".xml"))) {
                    sheetXml = zis.readBytes()
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }
        val sBytes = sheetXml ?: return emptyList()

        val sharedStrings = mutableListOf<String>()
        if (sharedXml != null) {
            val p = Xml.newPullParser()
            p.setInput(ByteArrayInputStream(sharedXml), "UTF-8")
            var event = p.eventType
            var inSi = false
            val cur = StringBuilder()
            while (event != XmlPullParser.END_DOCUMENT) {
                if (event == XmlPullParser.START_TAG) {
                    if (p.name == "si") { inSi = true; cur.setLength(0) }
                    else if (inSi && p.name == "t") cur.append(p.nextText())
                } else if (event == XmlPullParser.END_TAG && p.name == "si") {
                    sharedStrings.add(cur.toString()); inSi = false
                }
                event = p.next()
            }
        }

        val rows = mutableListOf<List<String>>()
        val p = Xml.newPullParser()
        p.setInput(ByteArrayInputStream(sBytes), "UTF-8")
        var event = p.eventType
        var curRow: MutableList<String>? = null
        var cellType = ""
        var cellCol = 0
        while (event != XmlPullParser.END_DOCUMENT) {
            if (event == XmlPullParser.START_TAG) {
                when (p.name) {
                    "row" -> curRow = mutableListOf()
                    "c" -> {
                        cellType = p.getAttributeValue(null, "t") ?: ""
                        val ref = p.getAttributeValue(null, "r") ?: ""
                        cellCol = colRefToIndex(ref, curRow?.size ?: 0)
                    }
                    "v" -> {
                        val raw = p.nextText()
                        val valStr = if (cellType == "s") {
                            sharedStrings.getOrElse(raw.toIntOrNull() ?: -1) { raw }
                        } else {
                            // Strip trailing ".0" on whole Excel numbers (critical for phone numbers stored as numbers!)
                            if (raw.endsWith(".0") && raw.indexOf('E', ignoreCase = true) == -1) raw.dropLast(2)
                            else if (raw.contains('E', ignoreCase = true)) {
                                raw.toBigDecimalOrNull()?.toPlainString()?.removeSuffix(".0") ?: raw
                            } else raw
                        }
                        curRow?.let { putAtCol(it, cellCol, valStr) }
                    }
                    "t" -> {
                        if (cellType == "inlineStr") {
                            val valStr = p.nextText()
                            curRow?.let { putAtCol(it, cellCol, valStr) }
                        }
                    }
                }
            } else if (event == XmlPullParser.END_TAG && p.name == "row") {
                curRow?.let { if (it.any { cell -> cell.isNotBlank() }) rows.add(it) }
                curRow = null
            }
            event = p.next()
        }
        return rows
    }

    private fun colRefToIndex(ref: String, fallback: Int): Int {
        val letters = ref.takeWhile { it.isLetter() }.uppercase()
        if (letters.isEmpty()) return fallback
        var col = 0
        for (ch in letters) col = col * 26 + (ch.code - 'A'.code + 1)
        return (col - 1).coerceAtLeast(0)
    }

    private fun putAtCol(row: MutableList<String>, col: Int, value: String) {
        while (row.size <= col) row.add("")
        row[col] = value.trim()
    }

    // ==================== EXCEL EXPORTERS (INVOICES, ANALYTICS, STATEMENT, INVENTORY) ====================
    fun exportInvoicesToXlsx(context: Context, invoices: JSONArray, selectedOrderIds: Set<String>? = null): File {
        val filtered = mutableListOf<JSONObject>()
        for (i in 0 until invoices.length()) {
            val inv = invoices.getJSONObject(i)
            if (selectedOrderIds == null || selectedOrderIds.isEmpty() || selectedOrderIds.contains(inv.optString("orderId"))) {
                filtered.add(inv)
            }
        }

        val summaryRows = mutableListOf<List<Any>>(
            listOf("رقم الطلبية", "التاجر", "الموبايل", "العنوان", "وقت التوصيل", "المورد", "تاريخ الفاتورة", "الوقت", "الإجمالي الصافي", "الخصم", "رصيد كرتونة", "المطلوب نقدي", "المطلوب آجل", "طريقة الدفع", "حالة التسليم")
        )
        val detailRows = mutableListOf<List<Any>>(
            listOf("رقم الطلبية", "التاجر", "تاريخ الفاتورة", "الوقت", "المنتج", "الكمية", "الوحدة", "القطع/وحدة", "السعر بعد الضريبة", "إجمالي السطر")
        )
        val loadMap = linkedMapOf<Pair<String, String>, LoadAgg>()
        val collectRows = mutableListOf<List<Any>>(
            listOf("م", "التاجر", "الموبايل", "العنوان", "وقت التوصيل", "إجمالي الفاتورة", "خصم رصيد كرتونة", "تحصيل نقدي", "تحصيل آجل", "المحصل فعلياً", "تم التسليم")
        )

        var grandNet = 0.0; var grandDisc = 0.0; var grandKartona = 0.0; var grandCash = 0.0; var grandCredit = 0.0

        filtered.forEachIndexed { idx, inv ->
            val orderId = inv.optString("orderId", "")
            val merchant = inv.optString("merchantName", "")
            val phone = inv.optString("phone", "")
            val address = inv.optString("branchAddress", "")
            val delTime = inv.optString("preferredDeliveryTime", "")
            val supplier = inv.optString("supplierName", "")
            val invDate = inv.optString("invoiceDateIso", "").ifBlank { inv.optString("createdAt", "") }
            val invTime = inv.optString("invoiceTime", "")
            val net = inv.optDouble("netTotal", 0.0)
            val disc = inv.optDouble("discount", 0.0)
            val kCred = inv.optDouble("kartonaCredit", 0.0)
            val cash = inv.optDouble("cashToCollect", 0.0)
            val cred = inv.optDouble("creditToCollect", 0.0)
            val payType = inv.optString("paymentTypeSummary", "")
            val done = inv.optBoolean("deliveryDone", false)
            val collected = inv.optDouble("collectedAmount", 0.0)

            grandNet += net; grandDisc += disc; grandKartona += kCred; grandCash += cash; grandCredit += cred

            summaryRows.add(listOf(orderId, merchant, phone, address, delTime, supplier, invDate, invTime, net, disc, kCred, cash, cred, payType, if (done) "تم" else "قيد التسليم"))
            collectRows.add(listOf(idx + 1, merchant, phone, address, delTime, net, kCred, cash, cred, collected, if (done) "نعم" else "لا"))

            val items = inv.optJSONArray("items") ?: JSONArray()
            for (j in 0 until items.length()) {
                val it = items.getJSONObject(j)
                val pName = it.optString("productName", "")
                val qty = it.optDouble("quantity", 0.0)
                val unit = it.optString("unit", "كرتونة")
                val pcs = it.optInt("piecesPerUnit", 0)
                val price = it.optDouble("unitPrice", 0.0)
                val lineTot = it.optDouble("lineTotal", 0.0)

                detailRows.add(listOf(orderId, merchant, invDate, invTime, pName, qty, unit, pcs, price, lineTot))
                val agg = loadMap.getOrPut(Pair(pName, unit)) { LoadAgg() }
                agg.qty += qty; agg.totalPieces += (qty * pcs).toInt(); agg.totalValue += lineTot; agg.orderCount += 1
            }
        }

        summaryRows.add(listOf("الإجمالي", "${filtered.size} فاتورة", "", "", "", "", "", "", grandNet, grandDisc, grandKartona, grandCash, grandCredit, "", ""))
        collectRows.add(listOf("", "الإجمالي الكلي", "", "", "", grandNet, grandKartona, grandCash, grandCredit, "", ""))

        val loadingRows = mutableListOf<List<Any>>(listOf("المنتج", "الوحدة", "إجمالي الكمية المطلوبة", "إجمالي القطع", "عدد الفواتير", "إجمالي القيمة"))
        var totalUnits = 0.0; var totalVal = 0.0
        loadMap.entries.sortedBy { it.key.first }.forEach { (k, v) ->
            totalUnits += v.qty; totalVal += v.totalValue
            loadingRows.add(listOf(k.first, k.second, v.qty, v.totalPieces, v.orderCount, v.totalValue))
        }
        loadingRows.add(listOf("إجمالي التحميل", "", totalUnits, "", filtered.size, totalVal))

        val sheets = listOf(
            SheetData("ملخص الفواتير", summaryRows), SheetData("كشف التحميل", loadingRows),
            SheetData("كشف التحصيل", collectRows), SheetData("تفاصيل الأصناف", detailRows)
        )
        val dir = File(context.cacheDir, "exports").apply { mkdirs() }
        val stamp = SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(Date())
        val outFile = File(dir, "KartonaScan_$stamp.xlsx")
        writeXlsx(outFile, sheets)
        return outFile
    }

    fun exportAnalyticsToXlsx(context: Context, payloadJson: String): File {
        val root = JSONObject(payloadJson)
        val sheets = mutableListOf<SheetData>()
        fun parseSheet(key: String, fallbackName: String) {
            val sObj = root.optJSONObject(key) ?: return
            val name = sObj.optString("name", fallbackName).take(31)
            val rowsArr = sObj.optJSONArray("rows") ?: return
            val rows = mutableListOf<List<Any>>()
            for (i in 0 until rowsArr.length()) {
                val rArr = rowsArr.getJSONArray(i)
                val row = mutableListOf<Any>()
                for (j in 0 until rArr.length()) {
                    val v = rArr.get(j)
                    row.add(if (v is Number) v else v.toString())
                }
                rows.add(row)
            }
            if (rows.isNotEmpty()) sheets.add(SheetData(name, rows))
        }
        parseSheet("pnl", "الأرباح والخسائر"); parseSheet("brands", "ملخص الماركات")
        parseSheet("brandSizesFlavors", "الأحجام والأطعم"); parseSheet("products", "تفصيل الأصناف")
        parseSheet("movements", "حركة الفواتير"); parseSheet("merchants", "كشف التجار")
        if (sheets.isEmpty()) sheets.add(SheetData("التحليلات", listOf(listOf("لا توجد بيانات"))))
        val dir = File(context.cacheDir, "exports").apply { mkdirs() }
        val stamp = SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(Date())
        val outFile = File(dir, "KartonaAnalytics_$stamp.xlsx")
        writeXlsx(outFile, sheets)
        return outFile
    }

    fun exportProductStatementXlsx(context: Context, statementJson: String): File {
        val root = JSONObject(statementJson)
        val sheets = mutableListOf<SheetData>()
        fun readRows(key: String, sheetName: String) {
            val arr = root.optJSONArray(key) ?: return
            val rows = mutableListOf<List<Any>>()
            for (i in 0 until arr.length()) {
                val r = arr.getJSONArray(i)
                val list = mutableListOf<Any>()
                for (j in 0 until r.length()) { val v = r.get(j); list.add(if (v is Number) v else v.toString()) }
                rows.add(list)
            }
            if (rows.isNotEmpty()) sheets.add(SheetData(sheetName, rows))
        }
        readRows("summaryRows", "فاتورة الصنف"); readRows("tierRows", "شرائح الأسعار"); readRows("movementRows", "حركة الفواتير")
        val dir = File(context.cacheDir, "exports").apply { mkdirs() }
        val stamp = SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(Date())
        val outFile = File(dir, "ProductStatement_$stamp.xlsx")
        writeXlsx(outFile, sheets)
        return outFile
    }

    fun exportInventoryToXlsx(context: Context, inventoryJson: String): File {
        val root = JSONObject(inventoryJson)
        val sheets = mutableListOf<SheetData>()
        fun readRows(key: String, sheetName: String) {
            val arr = root.optJSONArray(key) ?: return
            val rows = mutableListOf<List<Any>>()
            for (i in 0 until arr.length()) {
                val r = arr.getJSONArray(i)
                val list = mutableListOf<Any>()
                for (j in 0 until r.length()) { val v = r.get(j); list.add(if (v is Number) v else v.toString()) }
                rows.add(list)
            }
            if (rows.isNotEmpty()) sheets.add(SheetData(sheetName, rows))
        }
        readRows("summaryRows", "ملخص الجرد"); readRows("allRows", "جرد كل الأصناف"); readRows("lowRows", "النواقص والمنخفض")
        val dir = File(context.cacheDir, "exports").apply { mkdirs() }
        val stamp = SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(Date())
        val outFile = File(dir, "KartonaInventory_$stamp.xlsx")
        writeXlsx(outFile, sheets)
        return outFile
    }

    private fun writeXlsx(file: File, sheets: List<SheetData>) {
        ZipOutputStream(FileOutputStream(file)).use { zos ->
            fun addEntry(path: String, content: String) {
                zos.putNextEntry(ZipEntry(path)); zos.write(content.toByteArray(Charsets.UTF_8)); zos.closeEntry()
            }
            val sheetOverrides = sheets.indices.joinToString("\n") { i ->
                """  <Override PartName="/xl/worksheets/sheet${i + 1}.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>"""
            }
            addEntry("[Content_Types].xml", """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
  <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
  <Default Extension="xml" ContentType="application/xml"/>
  <Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/>
  <Override PartName="/xl/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml"/>
$sheetOverrides
</Types>""")
            addEntry("_rels/.rels", """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
  <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/>
</Relationships>""")
            val sheetTags = sheets.mapIndexed { i, s ->
                val cleanName = s.name.replace(Regex("[\\\\/*?:\\[\\]]"), " ").take(31).ifBlank { "Sheet${i + 1}" }
                """    <sheet name="${xmlEsc(cleanName)}" sheetId="${i + 1}" r:id="rId${i + 1}"/>"""
            }.joinToString("\n")
            addEntry("xl/workbook.xml", """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
  <sheets>
$sheetTags
  </sheets>
</workbook>""")
            val relTags = sheets.indices.joinToString("\n") { i ->
                """  <Relationship Id="rId${i + 1}" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet${i + 1}.xml"/>"""
            }
            addEntry("xl/_rels/workbook.xml.rels", """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
$relTags
  <Relationship Id="rId${sheets.size + 1}" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles" Target="styles.xml"/>
</Relationships>""")
            addEntry("xl/styles.xml", """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<styleSheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
  <fonts count="3">
    <font><sz val="11"/><name val="Arial"/></font>
    <font><b/><sz val="11"/><color rgb="FFFFFFFF"/><name val="Arial"/></font>
    <font><b/><sz val="11"/><color rgb="FF0F172A"/><name val="Arial"/></font>
  </fonts>
  <fills count="4">
    <fill><patternFill patternType="none"/></fill>
    <fill><patternFill patternType="gray125"/></fill>
    <fill><patternFill patternType="solid"><fgColor rgb="FF0F766E"/></patternFill></fill>
    <fill><patternFill patternType="solid"><fgColor rgb="FFE2E8F0"/></patternFill></fill>
  </fills>
  <borders count="2">
    <border><left/><right/><top/><bottom/><diagonal/></border>
    <border>
      <left style="thin"><color rgb="FFCBD5E1"/></left>
      <right style="thin"><color rgb="FFCBD5E1"/></right>
      <top style="thin"><color rgb="FFCBD5E1"/></top>
      <bottom style="thin"><color rgb="FFCBD5E1"/></bottom>
      <diagonal/>
    </border>
  </borders>
  <cellXfs count="4">
    <xf numFmtId="0" fontId="0" fillId="0" borderId="0"/>
    <xf numFmtId="0" fontId="1" fillId="2" borderId="1" applyFont="1" applyFill="1" applyBorder="1" applyAlignment="1"><alignment horizontal="center" vertical="center" wrapText="1"/></xf>
    <xf numFmtId="0" fontId="0" fillId="0" borderId="1" applyBorder="1" applyAlignment="1"><alignment horizontal="right" vertical="center" wrapText="1"/></xf>
    <xf numFmtId="0" fontId="2" fillId="3" borderId="1" applyFont="1" applyFill="1" applyBorder="1" applyAlignment="1"><alignment horizontal="center" vertical="center"/></xf>
  </cellXfs>
</styleSheet>""")

            sheets.forEachIndexed { i, sheet ->
                val sb = StringBuilder()
                sb.append("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
  <sheetViews><sheetView rightToLeft="1" workbookViewId="0"/></sheetViews>
  <sheetData>
""")
                sheet.rows.forEachIndexed { rIdx, row ->
                    val rNum = rIdx + 1
                    val styleId = when {
                        rIdx == 0 -> 1
                        rIdx == sheet.rows.lastIndex && sheet.rows.size > 2 -> 3
                        else -> 2
                    }
                    sb.append("""    <row r="$rNum">""")
                    row.forEachIndexed { cIdx, v ->
                        val ref = "${colLetter(cIdx)}$rNum"
                        when (v) {
                            is Number -> sb.append("""<c r="$ref" s="$styleId"><v>$v</v></c>""")
                            else -> sb.append("""<c r="$ref" t="inlineStr" s="$styleId"><is><t>${xmlEsc(v.toString())}</t></is></c>""")
                        }
                    }
                    sb.append("</row>\n")
                }
                sb.append("  </sheetData>\n</worksheet>")
                addEntry("xl/worksheets/sheet${i + 1}.xml", sb.toString())
            }
        }
    }

    private fun colLetter(idx: Int): String {
        var n = idx; val sb = StringBuilder()
        while (n >= 0) { sb.insert(0, ('A'.code + (n % 26)).toChar()); n = n / 26 - 1 }
        return sb.toString()
    }

    private fun xmlEsc(s: String): String = s
        .replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
        .replace("\"", "&quot;").replace("'", "&apos;")
}
