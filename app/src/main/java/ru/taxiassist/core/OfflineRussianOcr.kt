package ru.taxiassist.core

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import com.googlecode.tesseract.android.TessBaseAPI
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Russian OCR fully on-device. The traineddata file is bundled into app assets at build time.
 * Images are enlarged and contrast-normalized before OCR; no image or text leaves the device.
 */
object OfflineRussianOcr {
    /** Runs the bundled Russian Tesseract model directly on an in-memory screen capture. */
    suspend fun recognizeBitmap(context: Context, bitmap: Bitmap): String = withContext(Dispatchers.IO) {
        val temp = File(context.cacheDir, "taxi-ocr-${System.nanoTime()}.jpg")
        try {
            temp.outputStream().use { output ->
                check(bitmap.compress(Bitmap.CompressFormat.JPEG, 92, output)) {
                    "Не удалось подготовить снимок для русского OCR"
                }
            }
            recognize(context, temp)
        } finally {
            temp.delete()
        }
    }

    suspend fun recognize(context: Context, imageFile: File): String = withContext(Dispatchers.IO) {
        val tessDir = File(context.filesDir, "tesseract")
        val dataDir = File(tessDir, "tessdata")
        if (!dataDir.exists()) dataDir.mkdirs()
        val trainedData = File(dataDir, "rus.traineddata")
        if (!trainedData.exists()) {
            context.assets.open("tessdata/rus.traineddata").use { input ->
                trainedData.outputStream().use { output -> input.copyTo(output) }
            }
        }

        val source = BitmapFactory.decodeFile(imageFile.absolutePath)
            ?: throw IllegalArgumentException("Не удалось открыть изображение")
        val scale = minOf(2.0f, maxOf(1.35f, 1800f / source.height.toFloat()))
        val processed = Bitmap.createBitmap(
            (source.width * scale).toInt().coerceAtLeast(1),
            (source.height * scale).toInt().coerceAtLeast(1),
            Bitmap.Config.ARGB_8888
        )
        try {
            val color = ColorMatrix().apply {
                setSaturation(0f)
                postConcat(ColorMatrix(floatArrayOf(
                    1.30f, 0f, 0f, 0f, -24f,
                    0f, 1.30f, 0f, 0f, -24f,
                    0f, 0f, 1.30f, 0f, -24f,
                    0f, 0f, 0f, 1f, 0f
                )))
            }
            Canvas(processed).drawBitmap(
                source, null, android.graphics.Rect(0, 0, processed.width, processed.height),
                Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                    colorFilter = ColorMatrixColorFilter(color)
                }
            )

            val api = TessBaseAPI()
            try {
                check(api.init(tessDir.absolutePath + File.separator, "rus", TessBaseAPI.OEM_LSTM_ONLY)) {
                    "Не удалось инициализировать офлайн-распознавание"
                }
                api.setImage(processed)
                api.setPageSegMode(TessBaseAPI.PageSegMode.PSM_AUTO)
                val automatic = api.getUTF8Text().orEmpty().trim()
                api.setPageSegMode(TessBaseAPI.PageSegMode.PSM_SPARSE_TEXT)
                val sparse = api.getUTF8Text().orEmpty().trim()
                if (score(sparse) > score(automatic)) sparse else automatic
            } finally {
                api.clear()
                api.recycle()
            }
        } finally {
            processed.recycle()
            source.recycle()
        }
    }

    private fun score(text: String): Int {
        val letters = text.count { it.isLetter() }
        val digits = text.count { it.isDigit() }
        val keywords = listOf("подача", "пассажир", "улица", "шоссе", "принять", "комфорт", "точка")
            .sumOf { keyword -> if (text.contains(keyword, ignoreCase = true)) 80L else 0L }
        return letters + digits * 2 + keywords.toInt()
    }
}