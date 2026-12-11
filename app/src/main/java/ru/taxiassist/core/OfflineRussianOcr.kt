package ru.taxiassist.core

import android.content.Context
import android.graphics.BitmapFactory
import com.googlecode.tesseract.android.TessBaseAPI
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Russian OCR fully on-device. The traineddata file is bundled into app assets at build time.
 * No image or OCR text is sent to a network service.
 */
object OfflineRussianOcr {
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
        val bitmap = BitmapFactory.decodeFile(imageFile.absolutePath)
            ?: throw IllegalArgumentException("Не удалось открыть изображение")
        val api = TessBaseAPI()
        try {
            check(api.init(context.filesDir.absolutePath + File.separator, "rus", TessBaseAPI.OEM_LSTM_ONLY)) {
                "Не удалось инициализировать офлайн-распознавание"
            }
            api.setPageSegMode(TessBaseAPI.PageSegMode.PSM_AUTO)
            api.setImage(bitmap)
            api.getUTF8Text().orEmpty().trim()
        } finally {
            api.clear()
            api.recycle()
            bitmap.recycle()
        }
    }
}
