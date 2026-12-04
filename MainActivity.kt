package com.kartonascan.app

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.print.PrintAttributes
import android.print.PrintManager
import android.util.Base64
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream

class MainActivity : AppCompatActivity() {

    private lateinit var webView: WebView
    private lateinit var db: DatabaseHelper
    private lateinit var ocr: OcrBridge
    private lateinit var dictionary: ProductDictionary
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private var activePlatformId: String = "kartona"
    private var pendingSharedUris: List<Uri> = emptyList()
    private var pageReady = false

    private val pickImagesLauncher = registerForActivityResult(
        ActivityResultContracts.GetMultipleContents()
    ) { uris ->
        if (!uris.isNullOrEmpty()) processImageBatch(uris, activePlatformId)
    }

    private val importBackupLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                try {
                    val content = contentResolver.openInputStream(uri)?.bufferedReader()?.readText() ?: ""
                    val count = db.importFullBackupJson(content)
                    emitToJs("backupImported", JSONObject().apply { put("ok", true); put("count", count) })
                } catch (e: Exception) {
                    emitToJs("backupImported", JSONObject().apply { put("ok", false); put("error", e.message ?: "فشل الاستعادة") })
                }
            }
        }
    }

    private val importMerchantsDbLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                try {
                    val parsed = contentResolver.openInputStream(uri)?.use { ExcelExporter.parseMerchantsFromStream(it) } ?: emptyList()
                    val (okCount, skipped) = db.importMerchantsList(parsed, updateInvoices = true)
                    emitToJs("dbImported", JSONObject().apply {
                        put("type", "merchants"); put("ok", true); put("count", okCount); put("skipped", skipped)
                    })
                } catch (e: Exception) {
                    emitToJs("dbImported", JSONObject().apply {
                        put("type", "merchants"); put("ok", false); put("error", e.message ?: "فشل قراءة ملف التجار")
                    })
                }
            }
        }
    }

    private val importProductsDbLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                try {
                    val parsed = contentResolver.openInputStream(uri)?.use { ExcelExporter.parseProductsFromStream(it) } ?: emptyList()
                    val okCount = db.importProductsList(parsed)
                    emitToJs("dbImported", JSONObject().apply {
                        put("type", "products"); put("ok", true); put("count", okCount); put("skipped", 0)
                    })
                } catch (e: Exception) {
                    emitToJs("dbImported", JSONObject().apply {
                        put("type", "products"); put("ok", false); put("error", e.message ?: "فشل قراءة ملف المنتجات")
                    })
                }
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        db = DatabaseHelper(this)
        ocr = OcrBridge(this)
        dictionary = ProductDictionary(db)

        scope.launch { ocr.ensureInitialized() }

        webView = WebView(this)
        setContentView(webView)

        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = true
            useWideViewPort = true
            loadWithOverviewMode = true
        }
        webView.webChromeClient = WebChromeClient()
        webView.addJavascriptInterface(NativeBridge(), "AndroidBridge")
        webView.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView?, url: String?) {
                pageReady = true
                if (pendingSharedUris.isNotEmpty()) {
                    val toRun = pendingSharedUris
                    pendingSharedUris = emptyList()
                    processImageBatch(toRun, activePlatformId)
                }
            }
        }

        handleIncomingShareIntent(intent)
        webView.loadUrl("file:///android_asset/app.html")
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIncomingShareIntent(intent)
        if (pageReady && pendingSharedUris.isNotEmpty()) {
            val toRun = pendingSharedUris
            pendingSharedUris = emptyList()
            processImageBatch(toRun, activePlatformId)
        }
    }

    @Suppress("DEPRECATION")
    private fun handleIncomingShareIntent(intent: Intent?) {
        if (intent == null) return
        val uris = mutableListOf<Uri>()
        when (intent.action) {
            Intent.ACTION_SEND -> {
                val u = if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                else intent.getParcelableExtra(Intent.EXTRA_STREAM)
                if (u != null) uris.add(u)
            }
            Intent.ACTION_SEND_MULTIPLE -> {
                val list = if (Build.VERSION.SDK_INT >= 33) intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)
                else intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM)
                if (list != null) uris.addAll(list)
            }
        }
        if (uris.isNotEmpty()) pendingSharedUris = uris
    }

    private fun processImageBatch(uris: List<Uri>, platformId: String) {
        scope.launch {
            ocr.ensureInitialized()
            val parser = ParserRegistry.get(platformId)
            val total = uris.size

            emitToJs("batchStart", JSONObject().apply { put("total", total); put("platform", platformId) })

            uris.forEachIndexed { idx, uri ->
                emitToJs("batchProgress", JSONObject().apply { put("index", idx + 1); put("total", total) })
                try {
                    val bmp = decodeUriBitmap(uri)
                    if (bmp != null) {
                        val parsed = parser.parse(bmp, ocr, dictionary)
                        val dup = db.isOrderDuplicate(parsed.orderId)
                        val finalInv = parsed.copy(isDuplicate = dup)
                        bmp.recycle()
                        emitToJs("invoiceParsed", finalInv.toJson())
                    } else {
                        emitToJs("parseError", JSONObject().apply { put("index", idx + 1); put("message", "تعذر فتح الصورة رقم ${idx + 1}") })
                    }
                } catch (e: Exception) {
                    emitToJs("parseError", JSONObject().apply { put("index", idx + 1); put("message", e.message ?: "خطأ غير متوقع") })
                }
            }

            emitToJs("batchDone", JSONObject().apply { put("total", total) })
        }
    }

    private fun decodeUriBitmap(uri: Uri): Bitmap? {
        return contentResolver.openInputStream(uri)?.use { stream ->
            val opts = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888 }
            BitmapFactory.decodeStream(stream, null, opts)
        }
    }

    private fun emitToJs(eventName: String, payload: JSONObject) {
        val b64 = Base64.encodeToString(payload.toString().toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        runOnUiThread { webView.evaluateJavascript("window.__onNativeEvent('$eventName','$b64');", null) }
    }

    private fun shareFile(file: File, mimeType: String, chooserTitle: String) {
        val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(Intent.createChooser(shareIntent, chooserTitle))
    }

    inner class NativeBridge {

        @JavascriptInterface
        fun pickImages(platformId: String) {
            activePlatformId = platformId.ifBlank { "kartona" }
            runOnUiThread { pickImagesLauncher.launch("image/*") }
        }

        @JavascriptInterface
        fun getPlatforms(): String = ParserRegistry.listPlatformsJson().toString()

        @JavascriptInterface
        fun getAllInvoices(): String = db.getAllInvoicesJson().toString()

        @JavascriptInterface
        fun saveInvoice(invoiceJsonStr: String, overwrite: Boolean): String {
            return try {
                val obj = JSONObject(invoiceJsonStr)
                val id = db.saveInvoiceFromJson(obj, overwrite)
                JSONObject().apply { put("ok", id > 0); put("duplicate", id == -2L); put("id", id) }.toString()
            } catch (e: Exception) {
                JSONObject().apply { put("ok", false); put("error", e.message ?: "خطأ في الحفظ") }.toString()
            }
        }

        @JavascriptInterface
        fun updateInvoiceById(id: Long, invoiceJsonStr: String): String {
            return try {
                val ok = db.updateInvoiceById(id, JSONObject(invoiceJsonStr))
                JSONObject().apply {
                    put("ok", ok)
                    if (!ok) put("error", "تعذر التحديث — قد يكون رقم الطلبية مستخدماً في فاتورة أخرى")
                }.toString()
            } catch (e: Exception) {
                JSONObject().apply { put("ok", false); put("error", e.message ?: "خطأ في التعديل") }.toString()
            }
        }

        @JavascriptInterface
        fun deleteInvoice(id: Long): Boolean = db.deleteInvoice(id)

        @JavascriptInterface
        fun updateDelivery(id: Long, done: Boolean, collectedAmount: Double): Boolean =
            db.updateDeliveryStatus(id, done, collectedAmount)

        // --- Catalog, Costs, Stock & Aliases ---
        @JavascriptInterface
        fun getDictionary(): String = JSONArray(db.getAllDictionaryProducts()).toString()

        @JavascriptInterface
        fun getCatalogItems(): String = db.getAllCatalogJson().toString()

        @JavascriptInterface
        fun addDictionaryProduct(name: String): Boolean = db.addDictionaryProduct(name)

        @JavascriptInterface
        fun addCatalogProduct(name: String, piecesPerUnit: Int, avgPrice: Double): Boolean =
            db.addDictionaryProduct(name, piecesPerUnit, avgPrice, 0.0)

        @JavascriptInterface
        fun addCatalogProductFull(name: String, piecesPerUnit: Int, avgPrice: Double, costPrice: Double, stockQty: Double): Boolean =
            db.addDictionaryProduct(name, piecesPerUnit, avgPrice, costPrice, stockQty)

        @JavascriptInterface
        fun updateCatalogCost(name: String, costPrice: Double): Boolean = db.updateCatalogCost(name, costPrice)

        @JavascriptInterface
        fun bulkUpdateCatalogCosts(costsJsonStr: String): Int =
            try { db.bulkUpdateCatalogCosts(JSONObject(costsJsonStr)) } catch (_: Exception) { 0 }

        @JavascriptInterface
        fun updateStockQty(name: String, stockQty: Double, minStock: Double): Boolean =
            db.updateStockQty(name, stockQty, minStock)

        @JavascriptInterface
        fun bulkUpdateStock(stockJsonStr: String): Int =
            try { db.bulkUpdateStock(JSONObject(stockJsonStr)) } catch (_: Exception) { 0 }

        @JavascriptInterface
        fun deductStockMap(deductJsonStr: String): Int =
            try { db.deductStockMap(JSONObject(deductJsonStr)) } catch (_: Exception) { 0 }

        @JavascriptInterface
        fun deleteDictionaryProduct(name: String): Boolean = db.deleteDictionaryProduct(name)

        @JavascriptInterface
        fun learnAlias(rawName: String, canonicalName: String): Boolean = db.learnAlias(rawName, canonicalName)

        @JavascriptInterface
        fun getAliasesCount(): Int = db.getAliasesCount()

        @JavascriptInterface
        fun getUsedProductNames(): String = JSONArray(db.getUsedInvoiceProductNames()).toString()

        @JavascriptInterface
        fun mergeProducts(sourceName: String, targetName: String): Int = db.mergeProducts(sourceName, targetName)

        // --- Merchants & External Database Importers (Excel / CSV / JSON / Paste Text) ---
        @JavascriptInterface
        fun getMerchants(): String = db.getAllMerchantsJson().toString()

        @JavascriptInterface
        fun saveMerchant(merchantJsonStr: String): Boolean =
            try { db.saveMerchantFromJson(JSONObject(merchantJsonStr), updateExistingInvoices = true) } catch (_: Exception) { false }

        @JavascriptInterface
        fun deleteMerchant(phone: String): Boolean = db.deleteMerchant(phone)

        @JavascriptInterface
        fun importMerchantsFile() {
            runOnUiThread { importMerchantsDbLauncher.launch(arrayOf("*/*")) }
        }

        @JavascriptInterface
        fun importProductsFile() {
            runOnUiThread { importProductsDbLauncher.launch(arrayOf("*/*")) }
        }

        @JavascriptInterface
        fun importMerchantsText(text: String): String {
            return try {
                val parsed = ExcelExporter.parseMerchantsFromText(text)
                val (okCount, skipped) = db.importMerchantsList(parsed, updateInvoices = true)
                JSONObject().apply { put("ok", true); put("count", okCount); put("skipped", skipped) }.toString()
            } catch (e: Exception) {
                JSONObject().apply { put("ok", false); put("error", e.message ?: "خطأ في التحليل") }.toString()
            }
        }

        @JavascriptInterface
        fun importProductsText(text: String): String {
            return try {
                val parsed = ExcelExporter.parseProductsFromText(text)
                val okCount = db.importProductsList(parsed)
                JSONObject().apply { put("ok", true); put("count", okCount) }.toString()
            } catch (e: Exception) {
                JSONObject().apply { put("ok", false); put("error", e.message ?: "خطأ في التحليل") }.toString()
            }
        }

        @JavascriptInterface
        fun downloadMerchantsTemplate() {
            scope.launch {
                val f = ExcelExporter.exportMerchantsTemplateXlsx(this@MainActivity)
                runOnUiThread { shareFile(f, "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", "نموذج قاعدة التجار Excel") }
            }
        }

        @JavascriptInterface
        fun downloadProductsTemplate() {
            scope.launch {
                val f = ExcelExporter.exportProductsTemplateXlsx(this@MainActivity)
                runOnUiThread { shareFile(f, "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", "نموذج قاعدة المنتجات Excel") }
            }
        }

        // --- Exports, Backup & Print ---
        @JavascriptInterface
        fun exportExcel(selectedOrderIdsJson: String) {
            scope.launch {
                try {
                    val selected = mutableSetOf<String>()
                    val arr = JSONArray(selectedOrderIdsJson)
                    for (i in 0 until arr.length()) selected.add(arr.getString(i))
                    val file = ExcelExporter.exportInvoicesToXlsx(this@MainActivity, db.getAllInvoicesJson(), if (selected.isEmpty()) null else selected)
                    runOnUiThread { shareFile(file, "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", "مشاركة ملف Excel") }
                } catch (e: Exception) {
                    runOnUiThread { Toast.makeText(this@MainActivity, "فشل التصدير: ${e.message}", Toast.LENGTH_LONG).show() }
                }
            }
        }

        @JavascriptInterface
        fun exportAnalyticsExcel(payloadJson: String) {
            scope.launch {
                try {
                    val file = ExcelExporter.exportAnalyticsToXlsx(this@MainActivity, payloadJson)
                    runOnUiThread { shareFile(file, "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", "مشاركة ملف التحليلات Excel") }
                } catch (e: Exception) {
                    runOnUiThread { Toast.makeText(this@MainActivity, "فشل التصدير: ${e.message}", Toast.LENGTH_LONG).show() }
                }
            }
        }

        @JavascriptInterface
        fun exportProductStatementExcel(statementJson: String) {
            scope.launch {
                try {
                    val file = ExcelExporter.exportProductStatementXlsx(this@MainActivity, statementJson)
                    runOnUiThread { shareFile(file, "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", "مشاركة فاتورة الصنف Excel") }
                } catch (e: Exception) {
                    runOnUiThread { Toast.makeText(this@MainActivity, "فشل التصدير: ${e.message}", Toast.LENGTH_LONG).show() }
                }
            }
        }

        @JavascriptInterface
        fun exportInventoryExcel(inventoryJson: String) {
            scope.launch {
                try {
                    val file = ExcelExporter.exportInventoryToXlsx(this@MainActivity, inventoryJson)
                    runOnUiThread { shareFile(file, "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", "مشاركة ملف الجرد Excel") }
                } catch (e: Exception) {
                    runOnUiThread { Toast.makeText(this@MainActivity, "فشل تصدير الجرد: ${e.message}", Toast.LENGTH_LONG).show() }
                }
            }
        }

        @JavascriptInterface
        fun exportBackup() {
            scope.launch {
                try {
                    val dir = File(cacheDir, "exports").apply { mkdirs() }
                    val file = File(dir, "KartonaScan_Backup_${System.currentTimeMillis()}.json")
                    FileOutputStream(file).use { it.write(db.exportFullBackupJson().toByteArray(Charsets.UTF_8)) }
                    runOnUiThread { shareFile(file, "application/json", "حفظ النسخة الاحتياطية") }
                } catch (e: Exception) {
                    runOnUiThread { Toast.makeText(this@MainActivity, "فشل النسخ الاحتياطي: ${e.message}", Toast.LENGTH_LONG).show() }
                }
            }
        }

        @JavascriptInterface
        fun importBackup() {
            runOnUiThread { importBackupLauncher.launch(arrayOf("application/json", "text/plain", "*/*")) }
        }

        @JavascriptInterface
        fun logOcrCorrection(logJsonStr: String): Boolean = try {
            db.logOcrCorrectionFromJson(JSONObject(logJsonStr))
        } catch (_: Exception) { false }

        @JavascriptInterface
        fun getOcrErrorLogs(): String = db.getOcrErrorLogsJson().toString()

        @JavascriptInterface
        fun getOcrErrorLogsCount(): Int = db.getOcrErrorLogsCount()

        @JavascriptInterface
        fun clearOcrErrorLogs(): Boolean = db.clearOcrErrorLogs()

        @JavascriptInterface
        fun exportOcrErrorLogs() {
            scope.launch {
                try {
                    val dir = File(cacheDir, "exports").apply { mkdirs() }
                    val file = File(dir, "KartonaScan_OCR_Errors_${System.currentTimeMillis()}.json")
                    FileOutputStream(file).use { it.write(db.exportOcrErrorLogsJson().toByteArray(Charsets.UTF_8)) }
                    runOnUiThread { shareFile(file, "application/json", "تصدير سجل أخطاء المسح JSON") }
                } catch (e: Exception) {
                    runOnUiThread { Toast.makeText(this@MainActivity, "فشل تصدير سجل الأخطاء: ${e.message}", Toast.LENGTH_LONG).show() }
                }
            }
        }

        @JavascriptInterface
        fun printHtml(jobTitle: String, html: String) {
            runOnUiThread {
                val printWeb = WebView(this@MainActivity)
                printWeb.webViewClient = object : WebViewClient() {
                    override fun onPageFinished(view: WebView?, url: String?) {
                        val pm = getSystemService(Context.PRINT_SERVICE) as PrintManager
                        val adapter = printWeb.createPrintDocumentAdapter(jobTitle)
                        val attrs = PrintAttributes.Builder()
                            .setMediaSize(PrintAttributes.MediaSize.ISO_A4)
                            .setMinMargins(PrintAttributes.Margins.NO_MARGINS)
                            .build()
                        pm.print(jobTitle, adapter, attrs)
                    }
                }
                printWeb.loadDataWithBaseURL(null, html, "text/html", "UTF-8", null)
            }
        }

        @JavascriptInterface
        fun dialPhone(phone: String) {
            val clean = phone.replace(Regex("[^0-9+]"), "")
            if (clean.isBlank()) return
            runOnUiThread { startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:$clean"))) }
        }

        @JavascriptInterface
        fun openWhatsApp(phone: String, message: String) {
            var clean = phone.replace(Regex("[^0-9]"), "")
            if (clean.startsWith("01")) clean = "2$clean"
            if (clean.isBlank()) return
            val url = "https://wa.me/$clean?text=${Uri.encode(message)}"
            runOnUiThread { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
        }

        @JavascriptInterface
        fun shareText(text: String) {
            runOnUiThread {
                val i = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_TEXT, text)
                }
                startActivity(Intent.createChooser(i, "مشاركة الكشف"))
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        scope.cancel()
        ocr.close()
        db.close()
    }
}
