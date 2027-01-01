package com.aymen.dexbridge.android.share

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import org.json.JSONObject
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.net.InetSocketAddress
import java.net.Socket

data class PullResult(
    val savedPath: String,
    val contentUri: Uri,
    val fileName: String,
    val sizeBytes: Long,
    val mimeType: String
)

object BinaryTransferClient {
    const val BINARY_DROP_PORT = 47893
    private const val BUFFER_SIZE = 131_072
    private const val PROGRESS_INTERVAL_MS = 160L

    fun resolveFileMetadata(context: Context, uri: Uri): Triple<String, Long, String> {
        var name: String? = null
        var size: Long = -1L
        val mime = context.contentResolver.getType(uri) ?: "application/octet-stream"
        context.contentResolver.query(
            uri,
            arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
            null,
            null,
            null
        )?.use { cursor ->
            if (cursor.moveToFirst()) {
                val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (nameIdx >= 0) name = cursor.getString(nameIdx)
                if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) size = cursor.getLong(sizeIdx)
            }
        }
        val safeName = sanitizeFileName(
            name?.takeIf { it.isNotBlank() }
                ?: uri.lastPathSegment?.substringAfterLast('/')
                ?: "GalaxDeck-File"
        )
        return Triple(safeName, size, mime)
    }

    fun sendFile(
        context: Context,
        uri: Uri,
        host: String,
        token: String,
        transferId: String? = null,
        isCancelled: () -> Boolean = { false },
        onProgress: (sentBytes: Long, totalBytes: Long) -> Unit = { _, _ -> }
    ): String? = runCatching {
        val (fileName, totalBytes, _) = resolveFileMetadata(context, uri)
        val headerObj = JSONObject()
            .put("token", token)
            .put("fileName", fileName)
        if (totalBytes >= 0L) headerObj.put("fileSize", totalBytes)
        if (!transferId.isNullOrBlank()) headerObj.put("transferId", transferId)
        val headerJson = headerObj.toString().toByteArray(Charsets.UTF_8)

        context.contentResolver.openInputStream(uri)?.use { input ->
            Socket().use { socket ->
                socket.connect(InetSocketAddress(host, BINARY_DROP_PORT), 5_000)
                socket.soTimeout = 30_000
                socket.tcpNoDelay = true
                DataOutputStream(socket.getOutputStream()).use { out ->
                    out.writeLong(headerJson.size.toLong())
                    out.write(headerJson)
                    val buffer = ByteArray(BUFFER_SIZE)
                    var totalSent = 0L
                    var lastReportMs = 0L
                    while (true) {
                        if (isCancelled()) return@runCatching null
                        val read = input.read(buffer)
                        if (read <= 0) break
                        out.write(buffer, 0, read)
                        totalSent += read
                        val now = System.currentTimeMillis()
                        if (now - lastReportMs >= PROGRESS_INTERVAL_MS) {
                            lastReportMs = now
                            onProgress(totalSent, totalBytes)
                        }
                    }
                    out.flush()
                    onProgress(totalSent, if (totalBytes > 0L) totalBytes else totalSent)
                }
            }
        } ?: return null
        fileName
    }.getOrNull()

    fun sendLocalFile(
        file: File,
        exportName: String,
        host: String,
        token: String,
        transferId: String? = null,
        isCancelled: () -> Boolean = { false },
        onProgress: (sentBytes: Long, totalBytes: Long) -> Unit = { _, _ -> }
    ): String? = runCatching {
        if (!file.exists() || !file.canRead()) return null
        val safeName = sanitizeFileName(exportName)
        val totalBytes = file.length()
        val headerObj = JSONObject()
            .put("token", token)
            .put("fileName", safeName)
            .put("fileSize", totalBytes)
        if (!transferId.isNullOrBlank()) headerObj.put("transferId", transferId)
        val headerJson = headerObj.toString().toByteArray(Charsets.UTF_8)

        file.inputStream().use { input ->
            Socket().use { socket ->
                socket.connect(InetSocketAddress(host, BINARY_DROP_PORT), 5_000)
                socket.soTimeout = 30_000
                socket.tcpNoDelay = true
                DataOutputStream(socket.getOutputStream()).use { out ->
                    out.writeLong(headerJson.size.toLong())
                    out.write(headerJson)
                    val buffer = ByteArray(BUFFER_SIZE)
                    var totalSent = 0L
                    var lastReportMs = 0L
                    while (true) {
                        if (isCancelled()) return@runCatching null
                        val read = input.read(buffer)
                        if (read <= 0) break
                        out.write(buffer, 0, read)
                        totalSent += read
                        val now = System.currentTimeMillis()
                        if (now - lastReportMs >= PROGRESS_INTERVAL_MS) {
                            lastReportMs = now
                            onProgress(totalSent, totalBytes)
                        }
                    }
                    out.flush()
                    onProgress(totalSent, totalBytes)
                }
            }
        }
        safeName
    }.getOrNull()

    /**
     * Pulls a file offered by the Mac over BinaryDropServer (port 47893) without ADB,
     * saving it into Download/GalaxDeck via MediaStore (no storage permission needed on API 29+).
     */
    fun pullOfferedFile(
        context: Context,
        host: String,
        token: String,
        offerId: String,
        fileName: String,
        mimeType: String = "application/octet-stream",
        isCancelled: () -> Boolean = { false },
        onProgress: (receivedBytes: Long, totalBytes: Long) -> Unit = { _, _ -> }
    ): PullResult? = runCatching {
        val safeName = sanitizeFileName(fileName)
        val cleanMime = mimeType.ifBlank { "application/octet-stream" }
        val headerJson = JSONObject()
            .put("token", token)
            .put("op", "pull")
            .put("offerId", offerId)
            .toString()
            .toByteArray(Charsets.UTF_8)

        Socket().use { socket ->
            socket.connect(InetSocketAddress(host, BINARY_DROP_PORT), 4_500)
            socket.soTimeout = 30_000
            socket.tcpNoDelay = true

            val out = DataOutputStream(socket.getOutputStream())
            out.writeLong(headerJson.size.toLong())
            out.write(headerJson)
            out.flush()

            val input = DataInputStream(socket.getInputStream())
            val size = input.readLong()
            if (size < 0L) return null

            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, safeName)
                put(MediaStore.Downloads.MIME_TYPE, cleanMime)
                put(
                    MediaStore.Downloads.RELATIVE_PATH,
                    "${Environment.DIRECTORY_DOWNLOADS}/GalaxDeck"
                )
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val itemUri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: return null

            try {
                resolver.openOutputStream(itemUri)?.use { fileOut ->
                    val buffer = ByteArray(BUFFER_SIZE)
                    var remaining = size
                    var received = 0L
                    var lastReportMs = 0L
                    while (remaining > 0L) {
                        if (isCancelled()) {
                            resolver.delete(itemUri, null, null)
                            return null
                        }
                        val toRead = minOf(buffer.size.toLong(), remaining).toInt()
                        val read = input.read(buffer, 0, toRead)
                        if (read <= 0) break
                        fileOut.write(buffer, 0, read)
                        remaining -= read
                        received += read
                        val now = System.currentTimeMillis()
                        if (now - lastReportMs >= PROGRESS_INTERVAL_MS) {
                            lastReportMs = now
                            onProgress(received, size)
                        }
                    }
                    fileOut.flush()
                    if (remaining > 0L) {
                        resolver.delete(itemUri, null, null)
                        return null
                    }
                    onProgress(size, size)
                } ?: run {
                    resolver.delete(itemUri, null, null)
                    return null
                }

                val done = ContentValues().apply {
                    put(MediaStore.Downloads.IS_PENDING, 0)
                }
                resolver.update(itemUri, done, null, null)
                PullResult(
                    savedPath = "/sdcard/Download/GalaxDeck/$safeName",
                    contentUri = itemUri,
                    fileName = safeName,
                    sizeBytes = size,
                    mimeType = cleanMime
                )
            } catch (t: Throwable) {
                resolver.delete(itemUri, null, null)
                throw t
            }
        }
    }.getOrNull()

    fun sanitizeFileName(raw: String): String {
        val base = File(raw).name
            .replace(Regex("[\\r\\n\\t\\x00]"), "")
            .trim()
        return base.ifBlank { "GalaxDeck-File" }
    }
}
