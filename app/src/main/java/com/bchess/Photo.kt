package com.bchess

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.util.Base64
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL

/** At most 1600 pixels on the longer side, upright. */
fun loadPhoto(ctx: Context, uri: Uri): Bitmap {
    if (Build.VERSION.SDK_INT >= 28) return ImageDecoder.decodeBitmap(ImageDecoder.createSource(ctx.contentResolver, uri)) { d, info, _ ->
        val big = maxOf(info.size.width, info.size.height)
        if (big > 1600) d.setTargetSize(info.size.width * 1600 / big, info.size.height * 1600 / big)
        d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
    }
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    ctx.contentResolver.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it, null, bounds) }
    val options = BitmapFactory.Options().apply { inSampleSize = maxOf(1, maxOf(bounds.outWidth, bounds.outHeight) / 1600) }
    return ctx.contentResolver.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it, null, options)!! }
}

/** Free reading on the phone (printed text works best). Words are put back together line by line. */
fun readText(photo: Bitmap, done: (String) -> Unit, failed: (String) -> Unit) {
    TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS).process(InputImage.fromBitmap(photo, 0))
        .addOnSuccessListener { result ->
            val words = result.textBlocks.flatMap { it.lines }.flatMap { it.elements }.mapNotNull { e -> e.boundingBox?.let { e.text to it } }
            val rows = mutableListOf<MutableList<Pair<String, android.graphics.Rect>>>()
            for (w in words.sortedBy { it.second.centerY() }) {
                val row = rows.lastOrNull()
                if (row != null && w.second.centerY() - row.last().second.centerY() < w.second.height() * 6 / 10) row.add(w)
                else rows.add(mutableListOf(w))
            }
            done(rows.joinToString("\n") { row -> row.sortedBy { it.second.left }.joinToString(" ") { it.first } })
        }
        .addOnFailureListener { failed(it.message ?: "Text could not be read") }
}

/** Optional reading with Claude, using the player's own API key. Call from a background thread. */
fun askClaude(key: String, photo: Bitmap, question: String): String {
    val jpeg = ByteArrayOutputStream().also { photo.compress(Bitmap.CompressFormat.JPEG, 85, it) }.toByteArray()
    val image = JSONObject().put("type", "image").put("source", JSONObject().put("type", "base64")
        .put("media_type", "image/jpeg").put("data", Base64.encodeToString(jpeg, Base64.NO_WRAP)))
    val content = JSONArray().put(image).put(JSONObject().put("type", "text").put("text", question))
    val body = JSONObject().put("model", "claude-sonnet-5-6").put("max_tokens", 8000)
        .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", content)))
    val c = URL("https://api.anthropic.com/v1/messages").openConnection() as HttpURLConnection
    c.connectTimeout = 20000; c.readTimeout = 120000; c.requestMethod = "POST"; c.doOutput = true
    c.setRequestProperty("content-type", "application/json")
    c.setRequestProperty("x-api-key", key)
    c.setRequestProperty("anthropic-version", "2023-06-01")
    c.outputStream.use { it.write(body.toString().toByteArray()) }
    if (c.responseCode != 200) error("Claude API error ${c.responseCode}: ${c.errorStream?.bufferedReader()?.readText()?.take(200)}")
    val reply = JSONObject(c.inputStream.bufferedReader().readText()).getJSONArray("content")
    return (0 until reply.length()).map { reply.getJSONObject(it) }.filter { it.getString("type") == "text" }.joinToString("\n") { it.getString("text") }
}
