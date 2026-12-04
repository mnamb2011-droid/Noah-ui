package com.kartonascan.app

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import org.json.JSONArray
import org.json.JSONObject

data class MerchantProfile(
    val phone: String,
    val merchantName: String,
    val branchAddress: String,
    val preferredDeliveryTime: String,
    val supplierName: String
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("phone", phone)
        put("merchantName", merchantName)
        put("branchAddress", branchAddress)
        put("preferredDeliveryTime", preferredDeliveryTime)
        put("supplierName", supplierName)
    }
}

/**
 * V5 SQLite DatabaseHelper:
 * - Safe automatic migration up to v5 preserving all saved invoices!
 * - Seeds curated 53-product catalog, 20 verified Kartona merchants, and 140 clean OCR aliases
 * - Purges poisoned short aliases (< 11 chars) and guards against future alias poisoning
 * - 3-tier `findMerchantSmart()` (exact phone -> 1-digit Hamming phone rescue -> merchant name fallback)
 * - Bulk `importMerchantsList()` & `importProductsList()` for Excel/CSV/JSON database imports!
 */
class DatabaseHelper(context: Context) : SQLiteOpenHelper(context, "kartona_scan_pro.db", null, 5) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("""
            CREATE TABLE invoices (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                order_id TEXT UNIQUE NOT NULL,
                platform TEXT NOT NULL DEFAULT 'kartona',
                merchant_name TEXT,
                supplier_name TEXT,
                phone TEXT,
                branch_address TEXT,
                preferred_delivery_time TEXT,
                merchant_code TEXT,
                basic_total REAL DEFAULT 0,
                net_total REAL DEFAULT 0,
                discount REAL DEFAULT 0,
                kartona_credit REAL DEFAULT 0,
                cash_to_collect REAL DEFAULT 0,
                credit_to_collect REAL DEFAULT 0,
                payment_type_summary TEXT,
                created_at TEXT,
                invoice_date_iso TEXT DEFAULT '',
                invoice_time TEXT DEFAULT '',
                order_status TEXT,
                notes TEXT,
                delivery_done INTEGER DEFAULT 0,
                collected_amount REAL DEFAULT 0,
                saved_timestamp INTEGER NOT NULL
            )
        """.trimIndent())

        db.execSQL("""
            CREATE TABLE invoice_payments (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                invoice_id INTEGER NOT NULL,
                method TEXT,
                amount REAL DEFAULT 0,
                status TEXT,
                created_at TEXT,
                updated_at TEXT,
                FOREIGN KEY(invoice_id) REFERENCES invoices(id) ON DELETE CASCADE
            )
        """.trimIndent())

        db.execSQL("""
            CREATE TABLE invoice_items (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                invoice_id INTEGER NOT NULL,
                sku TEXT,
                product_name TEXT NOT NULL,
                quantity REAL DEFAULT 0,
                unit TEXT DEFAULT 'كرتونة',
                pieces_per_unit INTEGER DEFAULT 0,
                unit_price REAL DEFAULT 0,
                line_total REAL DEFAULT 0,
                notes TEXT,
                FOREIGN KEY(invoice_id) REFERENCES invoices(id) ON DELETE CASCADE
            )
        """.trimIndent())

        db.execSQL("""
            CREATE TABLE product_dictionary (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                name TEXT UNIQUE NOT NULL,
                pieces_per_unit INTEGER DEFAULT 0,
                avg_price REAL DEFAULT 0,
                cost_price REAL DEFAULT 0,
                brand TEXT DEFAULT '',
                category TEXT DEFAULT '',
                size_label TEXT DEFAULT '',
                flavor TEXT DEFAULT '',
                stock_qty REAL DEFAULT 0,
                min_stock REAL DEFAULT 5
            )
        """.trimIndent())

        createV2Tables(db)
        seedDefaultCatalog(db)
        seedVerifiedMerchantsAndAliases(db)
    }

    private fun createV2Tables(db: SQLiteDatabase) {
        db.execSQL("""
            CREATE TABLE IF NOT EXISTS product_aliases (
                raw_norm TEXT PRIMARY KEY,
                canonical_name TEXT NOT NULL
            )
        """.trimIndent())

        db.execSQL("""
            CREATE TABLE IF NOT EXISTS merchants (
                phone TEXT PRIMARY KEY,
                merchant_name TEXT NOT NULL,
                branch_address TEXT DEFAULT '',
                preferred_delivery_time TEXT DEFAULT '',
                supplier_name TEXT DEFAULT ''
            )
        """.trimIndent())
    }

    private fun seedDefaultCatalog(db: SQLiteDatabase) {
        for (prod in ProductDictionary.DEFAULT_CATALOG) {
            val attrs = ProductDictionary.parseAttributes(prod.name)
            val cv = ContentValues().apply {
                put("name", prod.name)
                put("pieces_per_unit", prod.piecesPerUnit)
                put("avg_price", prod.avgPrice)
                put("cost_price", prod.costPrice)
                put("brand", attrs.brand)
                put("category", attrs.category)
                put("size_label", attrs.sizeLabel)
                put("flavor", attrs.flavor)
                put("stock_qty", prod.stockQty)
                put("min_stock", prod.minStock)
            }
            val inserted = db.insertWithOnConflict("product_dictionary", null, cv, SQLiteDatabase.CONFLICT_IGNORE)
            if (inserted == -1L) {
                val upd = ContentValues().apply {
                    put("brand", attrs.brand); put("category", attrs.category)
                    put("size_label", attrs.sizeLabel); put("flavor", attrs.flavor)
                }
                db.update("product_dictionary", upd, "name = ? AND (brand IS NULL OR brand = '')", arrayOf(prod.name))
                val updMeta = ContentValues().apply {
                    put("pieces_per_unit", prod.piecesPerUnit); put("avg_price", prod.avgPrice)
                }
                db.update("product_dictionary", updMeta, "name = ? AND (pieces_per_unit = 0 OR avg_price < 15)", arrayOf(prod.name))
            }
        }
    }

    private fun seedVerifiedMerchantsAndAliases(db: SQLiteDatabase) {
        // 1. Seed 20 verified merchants (CONFLICT_IGNORE keeps user's later edits intact!)
        for (m in ProductDictionary.DEFAULT_MERCHANTS) {
            val cv = ContentValues().apply {
                put("phone", m.phone)
                put("merchant_name", m.merchantName)
                put("branch_address", m.branchAddress)
                put("preferred_delivery_time", m.preferredDeliveryTime)
                put("supplier_name", m.supplierName)
            }
            db.insertWithOnConflict("merchants", null, cv, SQLiteDatabase.CONFLICT_IGNORE)
        }
        // 2. Seed 140 curated safe OCR aliases
        for ((rawKey, canonical) in ProductDictionary.DEFAULT_ALIASES) {
            val normKey = ProductDictionary.normalizeForAlias(rawKey)
            if (ProductDictionary.isSafeAliasKey(normKey)) {
                val acv = ContentValues().apply {
                    put("raw_norm", normKey)
                    put("canonical_name", canonical)
                }
                db.insertWithOnConflict("product_aliases", null, acv, SQLiteDatabase.CONFLICT_IGNORE)
            }
        }
    }

    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        db.setForeignKeyConstraintsEnabled(true)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            try { db.execSQL("ALTER TABLE product_dictionary ADD COLUMN pieces_per_unit INTEGER DEFAULT 0") } catch (_: Exception) {}
            try { db.execSQL("ALTER TABLE product_dictionary ADD COLUMN avg_price REAL DEFAULT 0") } catch (_: Exception) {}
            createV2Tables(db)
        }
        if (oldVersion < 3) {
            try { db.execSQL("ALTER TABLE invoices ADD COLUMN invoice_date_iso TEXT DEFAULT ''") } catch (_: Exception) {}
            try { db.execSQL("ALTER TABLE product_dictionary ADD COLUMN cost_price REAL DEFAULT 0") } catch (_: Exception) {}
            try { db.execSQL("ALTER TABLE product_dictionary ADD COLUMN brand TEXT DEFAULT ''") } catch (_: Exception) {}
            try { db.execSQL("ALTER TABLE product_dictionary ADD COLUMN category TEXT DEFAULT ''") } catch (_: Exception) {}
            try { db.execSQL("ALTER TABLE product_dictionary ADD COLUMN size_label TEXT DEFAULT ''") } catch (_: Exception) {}
            try { db.execSQL("ALTER TABLE product_dictionary ADD COLUMN flavor TEXT DEFAULT ''") } catch (_: Exception) {}
        }
        if (oldVersion < 4) {
            try { db.execSQL("ALTER TABLE invoices ADD COLUMN invoice_time TEXT DEFAULT ''") } catch (_: Exception) {}
            try { db.execSQL("ALTER TABLE product_dictionary ADD COLUMN stock_qty REAL DEFAULT 0") } catch (_: Exception) {}
            try { db.execSQL("ALTER TABLE product_dictionary ADD COLUMN min_stock REAL DEFAULT 5") } catch (_: Exception) {}
        }
        if (oldVersion < 5) {
            seedDefaultCatalog(db)
            // Purge poisoned short/generic aliases from older versions (e.g. "0 مل", "لتر", "رجم")
            try {
                val badKeys = mutableListOf<String>()
                db.rawQuery("SELECT raw_norm FROM product_aliases", null).use { c ->
                    while (c.moveToNext()) {
                        val k = c.getString(0) ?: ""
                        if (!ProductDictionary.isSafeAliasKey(k)) badKeys.add(k)
                    }
                }
                for (bk in badKeys) db.delete("product_aliases", "raw_norm = ?", arrayOf(bk))
            } catch (_: Exception) {}

            // Fix any mis-saved avg_price < 15 on Big Green Apple 360ml
            try {
                val fixCv = ContentValues().apply { put("avg_price", 99.0) }
                db.update("product_dictionary", fixCv, "name = ? AND avg_price < 15", arrayOf("بيج مشروب غازي بطعم التفاح الاخضر - 360 مل"))
            } catch (_: Exception) {}

            seedVerifiedMerchantsAndAliases(db)
        }
    }

    fun isOrderDuplicate(orderId: String): Boolean {
        if (orderId.isBlank()) return false
        readableDatabase.rawQuery("SELECT id FROM invoices WHERE order_id = ? LIMIT 1", arrayOf(orderId)).use { c ->
            return c.moveToFirst()
        }
    }

    private fun buildInvoiceContentValues(json: JSONObject, orderId: String): Pair<ContentValues, Triple<Double, Double, Double>> {
        val paymentsArr = json.optJSONArray("payments") ?: JSONArray()
        var kartonaCredit = 0.0
        var cashToCollect = 0.0
        var creditToCollect = 0.0
        for (i in 0 until paymentsArr.length()) {
            val p = paymentsArr.getJSONObject(i)
            val m = p.optString("method", "")
            val amt = p.optDouble("amount", 0.0)
            when {
                m.contains("رصيد") -> kartonaCredit += amt
                m.contains("أجل") || m.contains("اجل") || m.contains("تقسيط") -> creditToCollect += amt
                else -> cashToCollect += amt
            }
        }
        if (paymentsArr.length() == 0) {
            kartonaCredit = json.optDouble("kartonaCredit", 0.0)
            creditToCollect = json.optDouble("creditToCollect", 0.0)
            cashToCollect = json.optDouble("cashToCollect", (json.optDouble("netTotal", 0.0) - kartonaCredit - creditToCollect).coerceAtLeast(0.0))
        }
        val paySummary = when {
            creditToCollect > 0.0 && cashToCollect > 0.0 -> "نقدي + آجل"
            creditToCollect > 0.0 -> "تقسيط / أجل"
            cashToCollect > 0.0 -> "نقداً"
            kartonaCredit > 0.0 -> "رصيد كرتونة"
            else -> json.optString("paymentTypeSummary", "نقداً")
        }

        val createdRaw = json.optString("createdAt", "").trim()
        val parsedDT = ProductDictionary.parseArabicDateTime(createdRaw, createdRaw)
        val dateIso = json.optString("invoiceDateIso", "").trim().ifBlank { parsedDT.dateIso }
        val invTime = json.optString("invoiceTime", "").trim().ifBlank { parsedDT.timeHm }
        val finalCreated = when {
            dateIso.isNotBlank() && invTime.isNotBlank() -> "$dateIso $invTime"
            dateIso.isNotBlank() -> dateIso
            else -> createdRaw
        }

        val cleanPhone = ProductDictionary.normalizeEgyptianPhone(json.optString("phone", ""))

        val cv = ContentValues().apply {
            put("order_id", orderId)
            put("platform", json.optString("platform", "kartona"))
            put("merchant_name", json.optString("merchantName", "").trim())
            put("supplier_name", json.optString("supplierName", "").trim())
            put("phone", cleanPhone)
            put("branch_address", json.optString("branchAddress", "").trim())
            put("preferred_delivery_time", json.optString("preferredDeliveryTime", "").trim())
            put("merchant_code", json.optString("merchantCode", ""))
            put("basic_total", json.optDouble("basicTotal", json.optDouble("netTotal", 0.0)))
            put("net_total", json.optDouble("netTotal", 0.0))
            put("discount", json.optDouble("discount", 0.0))
            put("kartona_credit", kartonaCredit)
            put("cash_to_collect", cashToCollect)
            put("credit_to_collect", creditToCollect)
            put("payment_type_summary", paySummary)
            put("created_at", finalCreated)
            put("invoice_date_iso", dateIso)
            put("invoice_time", invTime)
            put("order_status", json.optString("orderStatus", "مؤكد"))
            put("notes", json.optString("notes", ""))
            put("delivery_done", if (json.optBoolean("deliveryDone", false)) 1 else 0)
            put("collected_amount", json.optDouble("collectedAmount", 0.0))
            put("saved_timestamp", json.optLong("savedTimestamp", System.currentTimeMillis()))
        }
        return Pair(cv, Triple(kartonaCredit, cashToCollect, creditToCollect))
    }

    private fun writeInvoiceChildrenAndMerchant(db: SQLiteDatabase, invId: Long, json: JSONObject, payTriple: Triple<Double, Double, Double>) {
        val phone = ProductDictionary.normalizeEgyptianPhone(json.optString("phone", ""))
        val merchantName = json.optString("merchantName", "").trim()
        // Only auto-save to Merchants Directory if phone is a VALID 11-digit Egyptian mobile!
        if (ProductDictionary.isValidEgyptianMobile(phone) && merchantName.length >= 2) {
            val mcv = ContentValues().apply {
                put("phone", phone)
                put("merchant_name", merchantName)
                put("branch_address", json.optString("branchAddress", "").trim())
                put("preferred_delivery_time", json.optString("preferredDeliveryTime", "").trim())
                put("supplier_name", json.optString("supplierName", "").trim())
            }
            db.insertWithOnConflict("merchants", null, mcv, SQLiteDatabase.CONFLICT_REPLACE)
        }

        val paymentsArr = json.optJSONArray("payments") ?: JSONArray()
        if (paymentsArr.length() > 0) {
            for (i in 0 until paymentsArr.length()) {
                val p = paymentsArr.getJSONObject(i)
                val pcv = ContentValues().apply {
                    put("invoice_id", invId)
                    put("method", p.optString("method", "نقداً"))
                    put("amount", p.optDouble("amount", 0.0))
                    put("status", p.optString("status", "قيد الانتظار"))
                    put("created_at", p.optString("createdAt", ""))
                    put("updated_at", p.optString("updatedAt", ""))
                }
                db.insert("invoice_payments", null, pcv)
            }
        } else {
            val (kCred, cash, cred) = payTriple
            if (kCred > 0.0) db.insert("invoice_payments", null, ContentValues().apply {
                put("invoice_id", invId); put("method", "رصيد كرتونة"); put("amount", kCred); put("status", "قيد الانتظار")
            })
            if (cash > 0.0) db.insert("invoice_payments", null, ContentValues().apply {
                put("invoice_id", invId); put("method", "نقداً"); put("amount", cash); put("status", "قيد الانتظار")
            })
            if (cred > 0.0) db.insert("invoice_payments", null, ContentValues().apply {
                put("invoice_id", invId); put("method", "تقسيط / أجل"); put("amount", cred); put("status", "قيد الانتظار")
            })
        }

        val itemsArr = json.optJSONArray("items") ?: JSONArray()
        for (i in 0 until itemsArr.length()) {
            val it = itemsArr.getJSONObject(i)
            val pName = it.optString("productName", "").trim()
            val rawName = it.optString("rawProductName", "").trim()
            val icv = ContentValues().apply {
                put("invoice_id", invId)
                put("sku", it.optString("sku", ""))
                put("product_name", pName)
                put("quantity", it.optDouble("quantity", 0.0))
                put("unit", it.optString("unit", "كرتونة"))
                put("pieces_per_unit", it.optInt("piecesPerUnit", 0))
                put("unit_price", it.optDouble("unitPrice", 0.0))
                put("line_total", it.optDouble("lineTotal", 0.0))
                put("notes", it.optString("notes", ""))
            }
            db.insert("invoice_items", null, icv)

            // Guarded Alias Learning: NEVER store short/generic fragments!
            if (rawName.length >= 11 && pName.isNotBlank() && isOfficialCatalogProductInternal(db, pName)) {
                val normKey = ProductDictionary.normalizeForAlias(rawName)
                if (ProductDictionary.isSafeAliasKey(normKey)) {
                    val acv = ContentValues().apply {
                        put("raw_norm", normKey)
                        put("canonical_name", pName)
                    }
                    db.insertWithOnConflict("product_aliases", null, acv, SQLiteDatabase.CONFLICT_REPLACE)
                }
            }
        }
    }

    fun saveInvoiceFromJson(json: JSONObject, overwriteDuplicate: Boolean = false): Long {
        val db = writableDatabase
        val orderId = json.optString("orderId", "").trim().ifBlank { "MAN-" + System.currentTimeMillis() }

        db.beginTransaction()
        try {
            if (overwriteDuplicate) db.delete("invoices", "order_id = ?", arrayOf(orderId))
            else if (isOrderDuplicate(orderId)) return -2L
            val (cv, payTriple) = buildInvoiceContentValues(json, orderId)
            val invId = db.insert("invoices", null, cv)
            if (invId == -1L) return -1L
            writeInvoiceChildrenAndMerchant(db, invId, json, payTriple)
            db.setTransactionSuccessful()
            return invId
        } finally {
            db.endTransaction()
        }
    }

    fun updateInvoiceById(id: Long, json: JSONObject): Boolean {
        val db = writableDatabase
        val orderId = json.optString("orderId", "").trim().ifBlank { "MAN-$id" }

        db.beginTransaction()
        try {
            db.rawQuery("SELECT id FROM invoices WHERE order_id = ? AND id != ? LIMIT 1", arrayOf(orderId, id.toString())).use { c ->
                if (c.moveToFirst()) return false
            }
            var origTs = json.optLong("savedTimestamp", 0L)
            if (origTs <= 0L) {
                db.rawQuery("SELECT saved_timestamp FROM invoices WHERE id = ?", arrayOf(id.toString())).use { c ->
                    if (c.moveToFirst()) origTs = c.getLong(0)
                }
            }
            if (origTs > 0L) json.put("savedTimestamp", origTs)

            val (cv, payTriple) = buildInvoiceContentValues(json, orderId)
            if (db.update("invoices", cv, "id = ?", arrayOf(id.toString())) <= 0) return false

            db.delete("invoice_payments", "invoice_id = ?", arrayOf(id.toString()))
            db.delete("invoice_items", "invoice_id = ?", arrayOf(id.toString()))
            writeInvoiceChildrenAndMerchant(db, id, json, payTriple)

            db.setTransactionSuccessful()
            return true
        } finally {
            db.endTransaction()
        }
    }

    private fun isOfficialCatalogProductInternal(db: SQLiteDatabase, name: String): Boolean {
        db.rawQuery("SELECT 1 FROM product_dictionary WHERE name = ? LIMIT 1", arrayOf(name)).use { c ->
            return c.moveToFirst()
        }
    }

    fun getAllInvoicesJson(): JSONArray {
        val result = JSONArray()
        val db = readableDatabase
        db.rawQuery("SELECT * FROM invoices ORDER BY saved_timestamp DESC, id DESC", null).use { c ->
            while (c.moveToNext()) {
                val invId = c.getLong(c.getColumnIndexOrThrow("id"))
                val createdAt = c.getString(c.getColumnIndexOrThrow("created_at")) ?: ""
                val isoStored = c.getString(c.getColumnIndexOrThrow("invoice_date_iso")) ?: ""
                val timeStored = c.getString(c.getColumnIndexOrThrow("invoice_time")) ?: ""
                val parsed = ProductDictionary.parseArabicDateTime(createdAt, createdAt)
                val dateIso = isoStored.ifBlank { parsed.dateIso }
                val invTime = timeStored.ifBlank { parsed.timeHm }

                val obj = JSONObject().apply {
                    put("id", invId)
                    put("orderId", c.getString(c.getColumnIndexOrThrow("order_id")))
                    put("platform", c.getString(c.getColumnIndexOrThrow("platform")))
                    put("merchantName", c.getString(c.getColumnIndexOrThrow("merchant_name")) ?: "")
                    put("supplierName", c.getString(c.getColumnIndexOrThrow("supplier_name")) ?: "")
                    put("phone", c.getString(c.getColumnIndexOrThrow("phone")) ?: "")
                    put("branchAddress", c.getString(c.getColumnIndexOrThrow("branch_address")) ?: "")
                    put("preferredDeliveryTime", c.getString(c.getColumnIndexOrThrow("preferred_delivery_time")) ?: "")
                    put("merchantCode", c.getString(c.getColumnIndexOrThrow("merchant_code")) ?: "")
                    put("basicTotal", c.getDouble(c.getColumnIndexOrThrow("basic_total")))
                    put("netTotal", c.getDouble(c.getColumnIndexOrThrow("net_total")))
                    put("discount", c.getDouble(c.getColumnIndexOrThrow("discount")))
                    put("kartonaCredit", c.getDouble(c.getColumnIndexOrThrow("kartona_credit")))
                    put("cashToCollect", c.getDouble(c.getColumnIndexOrThrow("cash_to_collect")))
                    put("creditToCollect", c.getDouble(c.getColumnIndexOrThrow("credit_to_collect")))
                    put("paymentTypeSummary", c.getString(c.getColumnIndexOrThrow("payment_type_summary")) ?: "")
                    put("createdAt", createdAt)
                    put("invoiceDateIso", dateIso)
                    put("invoiceTime", invTime)
                    put("orderStatus", c.getString(c.getColumnIndexOrThrow("order_status")) ?: "")
                    put("notes", c.getString(c.getColumnIndexOrThrow("notes")) ?: "")
                    put("deliveryDone", c.getInt(c.getColumnIndexOrThrow("delivery_done")) == 1)
                    put("collectedAmount", c.getDouble(c.getColumnIndexOrThrow("collected_amount")))
                    put("savedTimestamp", c.getLong(c.getColumnIndexOrThrow("saved_timestamp")))
                }

                val pArr = JSONArray()
                db.rawQuery("SELECT * FROM invoice_payments WHERE invoice_id = ?", arrayOf(invId.toString())).use { pc ->
                    while (pc.moveToNext()) {
                        pArr.put(JSONObject().apply {
                            put("method", pc.getString(pc.getColumnIndexOrThrow("method")) ?: "")
                            put("amount", pc.getDouble(pc.getColumnIndexOrThrow("amount")))
                            put("status", pc.getString(pc.getColumnIndexOrThrow("status")) ?: "")
                            put("createdAt", pc.getString(pc.getColumnIndexOrThrow("created_at")) ?: "")
                            put("updatedAt", pc.getString(pc.getColumnIndexOrThrow("updated_at")) ?: "")
                        })
                    }
                }
                obj.put("payments", pArr)

                val iArr = JSONArray()
                db.rawQuery("SELECT * FROM invoice_items WHERE invoice_id = ?", arrayOf(invId.toString())).use { ic ->
                    while (ic.moveToNext()) {
                        iArr.put(JSONObject().apply {
                            put("sku", ic.getString(ic.getColumnIndexOrThrow("sku")) ?: "")
                            put("productName", ic.getString(ic.getColumnIndexOrThrow("product_name")) ?: "")
                            put("quantity", ic.getDouble(ic.getColumnIndexOrThrow("quantity")))
                            put("unit", ic.getString(ic.getColumnIndexOrThrow("unit")) ?: "كرتونة")
                            put("piecesPerUnit", ic.getInt(ic.getColumnIndexOrThrow("pieces_per_unit")))
                            put("unitPrice", ic.getDouble(ic.getColumnIndexOrThrow("unit_price")))
                            put("lineTotal", ic.getDouble(ic.getColumnIndexOrThrow("line_total")))
                            put("notes", ic.getString(ic.getColumnIndexOrThrow("notes")) ?: "")
                        })
                    }
                }
                obj.put("items", iArr)
                result.put(obj)
            }
        }
        return result
    }

    fun deleteInvoice(id: Long): Boolean = writableDatabase.delete("invoices", "id = ?", arrayOf(id.toString())) > 0

    fun updateDeliveryStatus(id: Long, done: Boolean, collectedAmount: Double): Boolean {
        val cv = ContentValues().apply {
            put("delivery_done", if (done) 1 else 0)
            put("collected_amount", collectedAmount)
        }
        return writableDatabase.update("invoices", cv, "id = ?", arrayOf(id.toString())) > 0
    }

    // ---------------- OFFICIAL CATALOG, COSTS & STOCK ----------------
    fun getAllCatalogProducts(): List<CatalogProduct> {
        val list = mutableListOf<CatalogProduct>()
        readableDatabase.rawQuery(
            "SELECT name, pieces_per_unit, avg_price, cost_price, brand, category, size_label, flavor, stock_qty, min_stock FROM product_dictionary ORDER BY name ASC",
            null
        ).use { c ->
            while (c.moveToNext()) {
                val nm = c.getString(0) ?: ""
                val b = c.getString(4) ?: ""
                val cat = c.getString(5) ?: ""
                val sz = c.getString(6) ?: ""
                val fl = c.getString(7) ?: ""
                val attrs = if (b.isBlank() || sz.isBlank()) ProductDictionary.parseAttributes(nm)
                else ProductAttributes(b, cat, sz, fl)
                list.add(
                    CatalogProduct(
                        name = nm, piecesPerUnit = c.getInt(1), avgPrice = c.getDouble(2), costPrice = c.getDouble(3),
                        brand = attrs.brand, category = attrs.category, sizeLabel = attrs.sizeLabel, flavor = attrs.flavor,
                        stockQty = c.getDouble(8), minStock = c.getDouble(9)
                    )
                )
            }
        }
        return list
    }

    fun getAllCatalogJson(): JSONArray {
        val arr = JSONArray()
        for (p in getAllCatalogProducts()) {
            arr.put(JSONObject().apply {
                put("name", p.name); put("piecesPerUnit", p.piecesPerUnit); put("avgPrice", p.avgPrice)
                put("costPrice", p.costPrice); put("brand", p.brand); put("category", p.category)
                put("sizeLabel", p.sizeLabel); put("flavor", p.flavor); put("stockQty", p.stockQty); put("minStock", p.minStock)
            })
        }
        return arr
    }

    fun getAllDictionaryProducts(): List<String> = getAllCatalogProducts().map { it.name }

    fun addDictionaryProduct(
        name: String, piecesPerUnit: Int = 0, avgPrice: Double = 0.0,
        costPrice: Double = 0.0, stockQty: Double = 0.0, minStock: Double = 5.0
    ): Boolean {
        val clean = name.trim()
        if (clean.isBlank()) return false
        val attrs = ProductDictionary.parseAttributes(clean)
        val cv = ContentValues().apply {
            put("name", clean); put("pieces_per_unit", piecesPerUnit); put("avg_price", avgPrice)
            put("cost_price", costPrice); put("brand", attrs.brand); put("category", attrs.category)
            put("size_label", attrs.sizeLabel); put("flavor", attrs.flavor)
            put("stock_qty", stockQty); put("min_stock", minStock)
        }
        return writableDatabase.insertWithOnConflict("product_dictionary", null, cv, SQLiteDatabase.CONFLICT_REPLACE) != -1L
    }

    /**
     * Bulk import products & prices from external Excel/CSV/JSON database.
     * Updates prices/costs/pieces/stock cleanly without wiping unspecified fields!
     */
    fun importProductsList(items: List<CatalogProduct>): Int {
        if (items.isEmpty()) return 0
        val db = writableDatabase
        var count = 0
        db.beginTransaction()
        try {
            for (p in items) {
                val clean = p.name.trim()
                if (clean.length < 2) continue
                val attrs = ProductDictionary.parseAttributes(clean)

                var exists = false
                db.rawQuery("SELECT 1 FROM product_dictionary WHERE name = ? LIMIT 1", arrayOf(clean)).use { c ->
                    exists = c.moveToFirst()
                }
                if (exists) {
                    val cv = ContentValues().apply {
                        if (p.piecesPerUnit > 0) put("pieces_per_unit", p.piecesPerUnit)
                        if (p.avgPrice > 0.0) put("avg_price", p.avgPrice)
                        if (p.costPrice > 0.0) put("cost_price", p.costPrice)
                        if (p.stockQty > 0.0) put("stock_qty", p.stockQty)
                        put("brand", attrs.brand); put("category", attrs.category)
                        put("size_label", attrs.sizeLabel); put("flavor", attrs.flavor)
                    }
                    if (db.update("product_dictionary", cv, "name = ?", arrayOf(clean)) > 0) count++
                } else {
                    val cv = ContentValues().apply {
                        put("name", clean)
                        put("pieces_per_unit", p.piecesPerUnit)
                        put("avg_price", p.avgPrice)
                        put("cost_price", p.costPrice)
                        put("brand", attrs.brand); put("category", attrs.category)
                        put("size_label", attrs.sizeLabel); put("flavor", attrs.flavor)
                        put("stock_qty", p.stockQty); put("min_stock", p.minStock)
                    }
                    if (db.insertWithOnConflict("product_dictionary", null, cv, SQLiteDatabase.CONFLICT_IGNORE) != -1L) count++
                }
            }
            db.setTransactionSuccessful()
            return count
        } finally {
            db.endTransaction()
        }
    }

    fun updateCatalogCost(name: String, costPrice: Double): Boolean {
        val clean = name.trim()
        if (clean.isBlank()) return false
        val cv = ContentValues().apply { put("cost_price", costPrice.coerceAtLeast(0.0)) }
        val updated = writableDatabase.update("product_dictionary", cv, "name = ?", arrayOf(clean))
        return if (updated > 0) true else addDictionaryProduct(clean, 0, 0.0, costPrice.coerceAtLeast(0.0))
    }

    fun updateStockQty(name: String, stockQty: Double, minStock: Double = -1.0): Boolean {
        val clean = name.trim()
        if (clean.isBlank()) return false
        val cv = ContentValues().apply {
            put("stock_qty", stockQty.coerceAtLeast(0.0))
            if (minStock >= 0.0) put("min_stock", minStock)
        }
        val updated = writableDatabase.update("product_dictionary", cv, "name = ?", arrayOf(clean))
        return if (updated > 0) true else addDictionaryProduct(clean, 0, 0.0, 0.0, stockQty.coerceAtLeast(0.0))
    }

    fun bulkUpdateStock(stockMapObj: JSONObject): Int {
        val db = writableDatabase
        var count = 0
        db.beginTransaction()
        try {
            val keys = stockMapObj.keys()
            while (keys.hasNext()) {
                val name = keys.next().trim()
                val qty = stockMapObj.optDouble(name, -1.0)
                if (name.isNotBlank() && qty >= 0.0) {
                    val cv = ContentValues().apply { put("stock_qty", qty) }
                    if (db.update("product_dictionary", cv, "name = ?", arrayOf(name)) > 0) count++
                }
            }
            db.setTransactionSuccessful()
            return count
        } finally {
            db.endTransaction()
        }
    }

    fun deductStockMap(deductObj: JSONObject): Int {
        val db = writableDatabase
        var count = 0
        db.beginTransaction()
        try {
            val keys = deductObj.keys()
            while (keys.hasNext()) {
                val name = keys.next().trim()
                val qty = deductObj.optDouble(name, 0.0)
                if (name.isNotBlank() && qty > 0.0) {
                    var cur = 0.0
                    db.rawQuery("SELECT stock_qty FROM product_dictionary WHERE name = ? LIMIT 1", arrayOf(name)).use { c ->
                        if (c.moveToFirst()) cur = c.getDouble(0)
                    }
                    val cv = ContentValues().apply { put("stock_qty", (cur - qty).coerceAtLeast(0.0)) }
                    if (db.update("product_dictionary", cv, "name = ?", arrayOf(name)) > 0) count++
                }
            }
            db.setTransactionSuccessful()
            return count
        } finally {
            db.endTransaction()
        }
    }

    fun bulkUpdateCatalogCosts(costsObj: JSONObject): Int {
        val db = writableDatabase
        var count = 0
        db.beginTransaction()
        try {
            val keys = costsObj.keys()
            while (keys.hasNext()) {
                val name = keys.next().trim()
                val cost = costsObj.optDouble(name, -1.0)
                if (name.isNotBlank() && cost >= 0.0) {
                    val cv = ContentValues().apply { put("cost_price", cost) }
                    val u = db.update("product_dictionary", cv, "name = ?", arrayOf(name))
                    if (u > 0) count++
                    else {
                        val attrs = ProductDictionary.parseAttributes(name)
                        val icv = ContentValues().apply {
                            put("name", name); put("cost_price", cost); put("brand", attrs.brand)
                            put("category", attrs.category); put("size_label", attrs.sizeLabel); put("flavor", attrs.flavor)
                        }
                        if (db.insertWithOnConflict("product_dictionary", null, icv, SQLiteDatabase.CONFLICT_IGNORE) != -1L) count++
                    }
                }
            }
            db.setTransactionSuccessful()
            return count
        } finally {
            db.endTransaction()
        }
    }

    fun deleteDictionaryProduct(name: String): Boolean {
        writableDatabase.delete("product_aliases", "canonical_name = ?", arrayOf(name))
        return writableDatabase.delete("product_dictionary", "name = ?", arrayOf(name)) > 0
    }

    // ---------------- ALIASES & MERGE TOOL ----------------
    fun resolveAlias(rawNorm: String): String? {
        if (!ProductDictionary.isSafeAliasKey(rawNorm)) return null
        readableDatabase.rawQuery("SELECT canonical_name FROM product_aliases WHERE raw_norm = ? LIMIT 1", arrayOf(rawNorm)).use { c ->
            if (c.moveToFirst()) return c.getString(0)
        }
        return null
    }

    fun learnAlias(rawName: String, canonicalName: String): Boolean {
        val key = ProductDictionary.normalizeForAlias(rawName)
        val target = canonicalName.trim()
        if (!ProductDictionary.isSafeAliasKey(key) || target.isBlank()) return false
        val cv = ContentValues().apply { put("raw_norm", key); put("canonical_name", target) }
        return writableDatabase.insertWithOnConflict("product_aliases", null, cv, SQLiteDatabase.CONFLICT_REPLACE) != -1L
    }

    fun getAliasesCount(): Int {
        readableDatabase.rawQuery("SELECT COUNT(*) FROM product_aliases", null).use { c ->
            return if (c.moveToFirst()) c.getInt(0) else 0
        }
    }

    fun getUsedInvoiceProductNames(): List<String> {
        val set = linkedSetOf<String>()
        readableDatabase.rawQuery("SELECT DISTINCT product_name FROM invoice_items ORDER BY product_name ASC", null).use { c ->
            while (c.moveToNext()) {
                val s = c.getString(0)?.trim() ?: ""
                if (s.isNotBlank()) set.add(s)
            }
        }
        return set.toList()
    }

    fun mergeProducts(sourceName: String, targetName: String): Int {
        val src = sourceName.trim()
        val dst = targetName.trim()
        if (src.isBlank() || dst.isBlank() || src == dst) return 0

        val db = writableDatabase
        db.beginTransaction()
        try {
            val attrs = ProductDictionary.parseAttributes(dst)
            val dstCv = ContentValues().apply {
                put("name", dst); put("brand", attrs.brand); put("category", attrs.category)
                put("size_label", attrs.sizeLabel); put("flavor", attrs.flavor)
            }
            db.insertWithOnConflict("product_dictionary", null, dstCv, SQLiteDatabase.CONFLICT_IGNORE)

            val updCv = ContentValues().apply { put("product_name", dst) }
            val updatedRows = db.update("invoice_items", updCv, "product_name = ?", arrayOf(src))

            val aliasUpd = ContentValues().apply { put("canonical_name", dst) }
            db.update("product_aliases", aliasUpd, "canonical_name = ?", arrayOf(src))

            val normSrc = ProductDictionary.normalizeForAlias(src)
            if (ProductDictionary.isSafeAliasKey(normSrc)) {
                val acv = ContentValues().apply { put("raw_norm", normSrc); put("canonical_name", dst) }
                db.insertWithOnConflict("product_aliases", null, acv, SQLiteDatabase.CONFLICT_REPLACE)
            }
            db.delete("product_dictionary", "name = ?", arrayOf(src))

            db.setTransactionSuccessful()
            return updatedRows
        } finally {
            db.endTransaction()
        }
    }

    // ---------------- SMART MERCHANTS DIRECTORY & BULK IMPORTER ----------------
    fun getAllMerchantProfiles(): List<MerchantProfile> {
        val list = mutableListOf<MerchantProfile>()
        readableDatabase.rawQuery(
            "SELECT phone, merchant_name, branch_address, preferred_delivery_time, supplier_name FROM merchants ORDER BY merchant_name ASC",
            null
        ).use { c ->
            while (c.moveToNext()) {
                list.add(MerchantProfile(c.getString(0) ?: "", c.getString(1) ?: "", c.getString(2) ?: "", c.getString(3) ?: "", c.getString(4) ?: ""))
            }
        }
        return list
    }

    fun getMerchantByPhone(phone: String): MerchantProfile? {
        val clean = ProductDictionary.normalizeEgyptianPhone(phone)
        if (!ProductDictionary.isValidEgyptianMobile(clean)) return null
        readableDatabase.rawQuery(
            "SELECT phone, merchant_name, branch_address, preferred_delivery_time, supplier_name FROM merchants WHERE phone = ? LIMIT 1",
            arrayOf(clean)
        ).use { c ->
            if (c.moveToFirst()) {
                return MerchantProfile(c.getString(0) ?: "", c.getString(1) ?: "", c.getString(2) ?: "", c.getString(3) ?: "", c.getString(4) ?: "")
            }
        }
        return null
    }

    /**
     * 3-Tier Smart Merchant Linking:
     * Tier 1: Exact 11-digit Egyptian phone match
     * Tier 2: 1-Digit Fuzzy Phone Rescue (Hamming distance == 1 on 11-digit phone + corroborating name/address OR unique match)
     * Tier 3: Fallback Merchant Name match (>= 0.78 similarity) when OCR completely dropped the phone!
     */
    fun findMerchantSmart(rawPhone: String, rawName: String, rawAddr: String): MerchantProfile? {
        val cleanPhone = ProductDictionary.normalizeEgyptianPhone(rawPhone)
        // Tier 1: Exact phone match
        if (ProductDictionary.isValidEgyptianMobile(cleanPhone)) {
            getMerchantByPhone(cleanPhone)?.let { return it }
        }

        val all = getAllMerchantProfiles()
        if (all.isEmpty()) return null

        // Tier 2: 1-digit Hamming phone rescue
        if (ProductDictionary.isValidEgyptianMobile(cleanPhone)) {
            val nearPhones = all.filter { ProductDictionary.hammingDistance(cleanPhone, it.phone) == 1 }
            if (nearPhones.size == 1) {
                val cand = nearPhones[0]
                val nameSim = ProductDictionary.textSimilarity(rawName, cand.merchantName)
                val addrSim = ProductDictionary.textSimilarity(rawAddr, cand.branchAddress)
                if (nameSim >= 0.40 || addrSim >= 0.35) return cand
            } else if (nearPhones.size > 1) {
                val best = nearPhones.maxByOrNull { ProductDictionary.textSimilarity(rawName, it.merchantName) }
                if (best != null && ProductDictionary.textSimilarity(rawName, best.merchantName) >= 0.55) return best
            }
        }

        // Tier 3: Name fallback when phone is missing/invalid
        if (!ProductDictionary.isValidEgyptianMobile(cleanPhone) && rawName.trim().length >= 3) {
            var bestM: MerchantProfile? = null
            var bestScore = 0.0
            for (m in all) {
                val s = ProductDictionary.textSimilarity(rawName, m.merchantName)
                if (s > bestScore) { bestScore = s; bestM = m }
            }
            if (bestM != null && bestScore >= 0.78) return bestM
        }
        return null
    }

    fun getAllMerchantsJson(): JSONArray {
        val arr = JSONArray()
        for (m in getAllMerchantProfiles()) arr.put(m.toJson())
        return arr
    }

    fun saveMerchantFromJson(json: JSONObject, updateExistingInvoices: Boolean = true): Boolean {
        val phone = ProductDictionary.normalizeEgyptianPhone(json.optString("phone", ""))
        val name = json.optString("merchantName", "").trim()
        val addr = json.optString("branchAddress", "").trim()
        val delTime = json.optString("preferredDeliveryTime", "").trim()
        val sup = json.optString("supplierName", "").trim()
        if (!ProductDictionary.isValidEgyptianMobile(phone) || name.isBlank()) return false

        val db = writableDatabase
        val cv = ContentValues().apply {
            put("phone", phone); put("merchant_name", name); put("branch_address", addr)
            put("preferred_delivery_time", delTime); put("supplier_name", sup)
        }
        val ok = db.insertWithOnConflict("merchants", null, cv, SQLiteDatabase.CONFLICT_REPLACE) != -1L
        if (ok && updateExistingInvoices) {
            val icv = ContentValues().apply {
                put("merchant_name", name)
                if (addr.isNotBlank()) put("branch_address", addr)
                if (delTime.isNotBlank()) put("preferred_delivery_time", delTime)
            }
            db.update("invoices", icv, "phone = ?", arrayOf(phone))
        }
        return ok
    }

    /**
     * Bulk import merchants from Excel/CSV/JSON database with strict Egyptian phone normalization.
     */
    fun importMerchantsList(list: List<MerchantProfile>, updateInvoices: Boolean = true): Pair<Int, Int> {
        if (list.isEmpty()) return Pair(0, 0)
        val db = writableDatabase
        var imported = 0
        var skippedInvalidPhone = 0
        db.beginTransaction()
        try {
            for (m in list) {
                val ph = ProductDictionary.normalizeEgyptianPhone(m.phone)
                val nm = m.merchantName.trim()
                if (!ProductDictionary.isValidEgyptianMobile(ph) || nm.isBlank()) {
                    skippedInvalidPhone++
                    continue
                }
                val cv = ContentValues().apply {
                    put("phone", ph); put("merchant_name", nm); put("branch_address", m.branchAddress.trim())
                    put("preferred_delivery_time", m.preferredDeliveryTime.trim()); put("supplier_name", m.supplierName.trim())
                }
                if (db.insertWithOnConflict("merchants", null, cv, SQLiteDatabase.CONFLICT_REPLACE) != -1L) {
                    imported++
                    if (updateInvoices) {
                        val icv = ContentValues().apply {
                            put("merchant_name", nm)
                            if (m.branchAddress.isNotBlank()) put("branch_address", m.branchAddress.trim())
                            if (m.preferredDeliveryTime.isNotBlank()) put("preferred_delivery_time", m.preferredDeliveryTime.trim())
                        }
                        db.update("invoices", icv, "phone = ?", arrayOf(ph))
                    }
                }
            }
            db.setTransactionSuccessful()
            return Pair(imported, skippedInvalidPhone)
        } finally {
            db.endTransaction()
        }
    }

    fun deleteMerchant(phone: String): Boolean = writableDatabase.delete("merchants", "phone = ?", arrayOf(phone.trim())) > 0

    // ---------------- FULL BACKUP & RESTORE ----------------
    fun exportFullBackupJson(): String {
        val root = JSONObject()
        root.put("app", "KartonaScanPro")
        root.put("version", 5)
        root.put("exportedAt", System.currentTimeMillis())
        root.put("invoices", getAllInvoicesJson())
        root.put("catalog", getAllCatalogJson())
        root.put("merchants", getAllMerchantsJson())

        val aliasesObj = JSONObject()
        readableDatabase.rawQuery("SELECT raw_norm, canonical_name FROM product_aliases", null).use { c ->
            while (c.moveToNext()) aliasesObj.put(c.getString(0), c.getString(1))
        }
        root.put("aliases", aliasesObj)
        return root.toString(2)
    }

    fun importFullBackupJson(jsonStr: String): Int {
        val root = JSONObject(jsonStr)
        var imported = 0
        val dict = root.optJSONArray("dictionary")
        if (dict != null) {
            for (i in 0 until dict.length()) addDictionaryProduct(dict.optString(i, ""))
        }
        val cat = root.optJSONArray("catalog")
        if (cat != null) {
            for (i in 0 until cat.length()) {
                val p = cat.getJSONObject(i)
                addDictionaryProduct(
                    p.optString("name", ""), p.optInt("piecesPerUnit", 0),
                    p.optDouble("avgPrice", 0.0), p.optDouble("costPrice", 0.0),
                    p.optDouble("stockQty", 0.0), p.optDouble("minStock", 5.0)
                )
            }
        }
        val aliases = root.optJSONObject("aliases")
        if (aliases != null) {
            val keys = aliases.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                learnAlias(k, aliases.optString(k, ""))
            }
        }
        val merchants = root.optJSONArray("merchants")
        if (merchants != null) {
            for (i in 0 until merchants.length()) saveMerchantFromJson(merchants.getJSONObject(i), updateExistingInvoices = false)
        }
        val invs = root.optJSONArray("invoices")
        if (invs != null) {
            for (i in 0 until invs.length()) {
                val res = saveInvoiceFromJson(invs.getJSONObject(i), overwriteDuplicate = true)
                if (res > 0) imported++
            }
        }
        return imported
    }
}
