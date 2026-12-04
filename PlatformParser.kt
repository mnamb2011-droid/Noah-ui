package com.kartonascan.app

import android.graphics.Bitmap
import org.json.JSONArray
import org.json.JSONObject

data class PaymentEntry(
    val method: String,
    val amount: Double,
    val status: String,
    val createdAt: String,
    val updatedAt: String
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("method", method)
        put("amount", amount)
        put("status", status)
        put("createdAt", createdAt)
        put("updatedAt", updatedAt)
    }
}

data class InvoiceItem(
    val sku: String,
    val productName: String,
    val rawProductName: String,
    val quantity: Double,
    val unit: String,
    val piecesPerUnit: Int,
    val unitPrice: Double,
    val lineTotal: Double,
    val notes: String,
    val mathOk: Boolean,
    val mathDiff: Double,
    val rowPreviewBase64: String,
    val matchedCatalog: Boolean = true,
    val matchConfidence: Double = 1.0,
    val suggestions: List<String> = emptyList()
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("sku", sku)
        put("productName", productName)
        put("rawProductName", rawProductName)
        put("quantity", quantity)
        put("unit", unit)
        put("piecesPerUnit", piecesPerUnit)
        put("unitPrice", unitPrice)
        put("lineTotal", lineTotal)
        put("notes", notes)
        put("mathOk", mathOk)
        put("mathDiff", mathDiff)
        put("rowPreviewBase64", rowPreviewBase64)
        put("matchedCatalog", matchedCatalog)
        put("matchConfidence", matchConfidence)
        put("suggestions", JSONArray(suggestions))
    }
}

data class ParsedInvoice(
    val platform: String,
    val orderId: String,
    val merchantName: String,
    val supplierName: String,
    val phone: String,
    val branchAddress: String,
    val preferredDeliveryTime: String,
    val merchantCode: String,
    val basicTotal: Double,
    val netTotal: Double,
    val discount: Double,
    val createdAt: String,
    val invoiceDateIso: String,
    val invoiceTime: String,
    val orderStatus: String,
    val notes: String,
    val payments: List<PaymentEntry>,
    val items: List<InvoiceItem>,
    val kartonaCredit: Double,
    val cashToCollect: Double,
    val creditToCollect: Double,
    val paymentTypeSummary: String,
    val itemsSum: Double,
    val paymentsSum: Double,
    val isMathValid: Boolean,
    val warnings: List<String>,
    val isDuplicate: Boolean = false,
    val headerPreviewBase64: String = "",
    val merchantFromDirectory: Boolean = false,
    val rawMerchantName: String = ""
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("platform", platform)
        put("orderId", orderId)
        put("merchantName", merchantName)
        put("supplierName", supplierName)
        put("phone", phone)
        put("branchAddress", branchAddress)
        put("preferredDeliveryTime", preferredDeliveryTime)
        put("merchantCode", merchantCode)
        put("basicTotal", basicTotal)
        put("netTotal", netTotal)
        put("discount", discount)
        put("createdAt", createdAt)
        put("invoiceDateIso", invoiceDateIso)
        put("invoiceTime", invoiceTime)
        put("orderStatus", orderStatus)
        put("notes", notes)
        put("kartonaCredit", kartonaCredit)
        put("cashToCollect", cashToCollect)
        put("creditToCollect", creditToCollect)
        put("paymentTypeSummary", paymentTypeSummary)
        put("itemsSum", itemsSum)
        put("paymentsSum", paymentsSum)
        put("isMathValid", isMathValid)
        put("isDuplicate", isDuplicate)
        put("headerPreviewBase64", headerPreviewBase64)
        put("merchantFromDirectory", merchantFromDirectory)
        put("rawMerchantName", rawMerchantName)
        put("warnings", JSONArray(warnings))
        put("payments", JSONArray().apply { payments.forEach { put(it.toJson()) } })
        put("items", JSONArray().apply { items.forEach { put(it.toJson()) } })
    }
}

interface PlatformParser {
    val platformId: String
    val platformDisplayName: String
    fun parse(bitmap: Bitmap, ocr: OcrBridge, dictionary: ProductDictionary): ParsedInvoice
}

object ParserRegistry {
    private val parsers = linkedMapOf<String, PlatformParser>(
        "kartona" to KartonaParser()
    )

    fun get(platformId: String): PlatformParser = parsers[platformId] ?: parsers["kartona"]!!

    fun listPlatformsJson(): JSONArray {
        val arr = JSONArray()
        parsers.values.forEach { p ->
            arr.put(JSONObject().apply {
                put("id", p.platformId)
                put("name", p.platformDisplayName)
                put("active", true)
            })
        }
        return arr
    }
}
