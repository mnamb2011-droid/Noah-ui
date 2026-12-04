package com.kartonascan.app

import android.content.Context
import android.graphics.Bitmap
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.googlecode.tesseract.android.TessBaseAPI
import java.io.File
import java.io.FileOutputStream

class OcrBridge(private val context: Context) {

    private val latinRecognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    private var tessAra: TessBaseAPI? = null
    private var tessMixed: TessBaseAPI? = null
    private var tessDigits: TessBaseAPI? = null
    private val tessLock = Any()

    fun ensureInitialized() {
        synchronized(tessLock) {
            if (tessAra != null) return
            val baseDir = File(context.filesDir, "tesseract")
            val tessDataDir = File(baseDir, "tessdata")
            if (!tessDataDir.exists()) tessDataDir.mkdirs()

            copyAssetIfMissing("tessdata/ara.traineddata", File(tessDataDir, "ara.traineddata"))
            copyAssetIfMissing("tessdata/eng.traineddata", File(tessDataDir, "eng.traineddata"))

            val araApi = TessBaseAPI()
            if (araApi.init(baseDir.absolutePath, "ara")) {
                araApi.setVariable("preserve_interword_spaces", "1")
                tessAra = araApi
            } else {
                araApi.recycle()
            }

            val hasEng = File(tessDataDir, "eng.traineddata").exists()
            if (hasEng) {
                val mixApi = TessBaseAPI()
                if (mixApi.init(baseDir.absolutePath, "ara+eng")) {
                    mixApi.setVariable("preserve_interword_spaces", "1")
                    tessMixed = mixApi
                } else {
                    mixApi.recycle()
                }

                // Dedicated strict digit engine for phone & order ID cross-verification!
                val digApi = TessBaseAPI()
                if (digApi.init(baseDir.absolutePath, "eng")) {
                    digApi.setVariable("tessedit_char_whitelist", "+0123456789.,:- ")
                    tessDigits = digApi
                } else {
                    digApi.recycle()
                }
            }
        }
    }

    private fun copyAssetIfMissing(assetPath: String, destFile: File) {
        if (destFile.exists() && destFile.length() > 100_000) return
        try {
            context.assets.open(assetPath).use { input ->
                FileOutputStream(destFile).use { output ->
                    input.copyTo(output)
                }
            }
        } catch (_: Exception) {}
    }

    fun readLatin(bitmap: Bitmap): String {
        val prepared = GridSlicer.prepareForDigits(bitmap)
        return try {
            val image = InputImage.fromBitmap(prepared, 0)
            val result = Tasks.await(latinRecognizer.process(image))
            result.text.trim()
        } catch (_: Exception) {
            ""
        } finally {
            prepared.recycle()
        }
    }

    /**
     * Secondary strict digit-only Tesseract pass used when ML Kit drops a digit in phone numbers or order IDs.
     */
    fun readDigitsStrict(bitmap: Bitmap): String {
        ensureInitialized()
        val prepared = GridSlicer.prepareForDigits(bitmap)
        return try {
            synchronized(tessLock) {
                val api = tessDigits ?: return ""
                api.setPageSegMode(TessBaseAPI.PageSegMode.PSM_SINGLE_LINE)
                api.setImage(prepared)
                (api.getUTF8Text() ?: "").replace(Regex("\\s+"), " ").trim()
            }
        } catch (_: Exception) {
            ""
        } finally {
            prepared.recycle()
        }
    }

    fun readArabic(bitmap: Bitmap, singleLine: Boolean = false): String {
        ensureInitialized()
        val prepared = GridSlicer.prepareForOcr(
            bitmap,
            targetMinHeight = if (singleLine) 115 else 150,
            pad = 24,
            maxScale = 6.5f
        )
        return try {
            synchronized(tessLock) {
                val api = tessAra ?: tessMixed ?: return ""
                api.setPageSegMode(
                    if (singleLine) TessBaseAPI.PageSegMode.PSM_SINGLE_LINE
                    else TessBaseAPI.PageSegMode.PSM_SINGLE_BLOCK
                )
                api.setImage(prepared)
                val txt = api.getUTF8Text() ?: ""
                txt.replace(Regex("\\s+"), " ").trim()
            }
        } catch (_: Exception) {
            ""
        } finally {
            prepared.recycle()
        }
    }

    fun readArabicHeader(bitmap: Bitmap, singleLine: Boolean, allowEnglish: Boolean = false): String {
        ensureInitialized()
        val prepared = GridSlicer.prepareForOcr(
            bitmap,
            targetMinHeight = if (singleLine) 130 else 185,
            pad = 28,
            maxScale = 7.5f
        )
        return try {
            synchronized(tessLock) {
                val api = if (allowEnglish && tessMixed != null) tessMixed else (tessAra ?: tessMixed)
                if (api == null) return ""
                api.setPageSegMode(
                    if (singleLine) TessBaseAPI.PageSegMode.PSM_SINGLE_LINE
                    else TessBaseAPI.PageSegMode.PSM_SINGLE_BLOCK
                )
                api.setImage(prepared)
                val txt = api.getUTF8Text() ?: ""
                txt.replace(Regex("\\s+"), " ").trim()
            }
        } catch (_: Exception) {
            ""
        } finally {
            prepared.recycle()
        }
    }

    fun readArabicSparse(bitmap: Bitmap): String {
        ensureInitialized()
        val prepared = GridSlicer.prepareForOcr(
            bitmap,
            targetMinHeight = 190,
            pad = 30,
            maxScale = 7.5f
        )
        return try {
            synchronized(tessLock) {
                val api = tessAra ?: tessMixed ?: return ""
                api.setPageSegMode(TessBaseAPI.PageSegMode.PSM_SPARSE_TEXT)
                api.setImage(prepared)
                val txt = api.getUTF8Text() ?: ""
                txt.replace(Regex("\\s+"), " ").trim()
            }
        } catch (_: Exception) {
            ""
        } finally {
            prepared.recycle()
        }
    }

    fun readArabicDark(bitmap: Bitmap, singleLine: Boolean = false): String {
        ensureInitialized()
        val prepared = GridSlicer.prepareForOcr(
            bitmap,
            targetMinHeight = if (singleLine) 140 else 195,
            pad = 30,
            maxScale = 7.5f,
            gamma = 0.85
        )
        return try {
            synchronized(tessLock) {
                val api = tessAra ?: tessMixed ?: return ""
                api.setPageSegMode(
                    if (singleLine) TessBaseAPI.PageSegMode.PSM_SINGLE_LINE
                    else TessBaseAPI.PageSegMode.PSM_SINGLE_BLOCK
                )
                api.setImage(prepared)
                val txt = api.getUTF8Text() ?: ""
                txt.replace(Regex("\\s+"), " ").trim()
            }
        } catch (_: Exception) {
            ""
        } finally {
            prepared.recycle()
        }
    }

    fun readArabicBold(bitmap: Bitmap, singleLine: Boolean = false): String {
        ensureInitialized()
        val prepared = GridSlicer.prepareForOcr(
            bitmap,
            targetMinHeight = if (singleLine) 150 else 195,
            pad = 30,
            maxScale = 7.5f,
            gamma = 2.35
        )
        return try {
            synchronized(tessLock) {
                val api = tessAra ?: tessMixed ?: return ""
                api.setPageSegMode(
                    if (singleLine) TessBaseAPI.PageSegMode.PSM_SINGLE_LINE
                    else TessBaseAPI.PageSegMode.PSM_SINGLE_BLOCK
                )
                api.setImage(prepared)
                val txt = api.getUTF8Text() ?: ""
                txt.replace(Regex("\\s+"), " ").trim()
            }
        } catch (_: Exception) {
            ""
        } finally {
            prepared.recycle()
        }
    }

    fun close() {
        synchronized(tessLock) {
            try { tessAra?.recycle() } catch (_: Exception) {}
            try { tessMixed?.recycle() } catch (_: Exception) {}
            try { tessDigits?.recycle() } catch (_: Exception) {}
            tessAra = null
            tessMixed = null
            tessDigits = null
        }
        try { latinRecognizer.close() } catch (_: Exception) {}
    }
}
