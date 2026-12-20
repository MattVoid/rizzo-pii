package it.rizzopii.app

import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import java.io.File
import java.security.MessageDigest

/**
 * Modello Rizzo-PII v1.5.0 (ONNX fp32, ~1,2 GB) scaricato da Hugging Face al primo avvio.
 * Stessi file, commit e sha256 dell'app desktop (tauri/src-tauri/src/model.rs): ogni file
 * e' verificato prima di essere usato.
 *
 * Il download passa dal DownloadManager di Android: continua in background, riprende
 * dopo un'interruzione e mostra la notifica di sistema.
 */
class ModelManager(private val ctx: Context) {

    data class ModelFile(val rel: String, val size: Long, val sha256: String)

    companion object {
        const val REPO = "rizzoaiacademy/rizzo-pii-0.3B"
        const val VERSION = "1.5.0"
        const val COMMIT = "8cc0815c52357cb9ff58cb08f139115a9d2e43c5"
        val FILES = listOf(
            ModelFile("config.json", 3137, "6b9d5bdd4a194d40fb40c53fdc302e225514cd7940d97f657c4082454ee7e91b"),
            ModelFile("special_tokens_map.json", 1051, "6e3204c5a4004719c185007a745d1940471a6fb02521cfa0a00306dbb6bc5903"),
            ModelFile("tokenizer_config.json", 46469, "3b66ca84514d9aacf4b90c65a61e561127c6c21d81bbf4e8ba9d46a4c15ac82d"),
            ModelFile("tokenizer.json", 34363286, "a0ab5772a8c5450f45a66c95985d6df2205bf09449ba7ff7bb46de034eaa118a"),
            ModelFile("onnx/model.onnx", 568606, "9d0fcfa86ec0751ecb737bb51d882be723c9998d4872137570bb4b5c5a02effe"),
            ModelFile("onnx/model.onnx_data", 1230259200, "dc7dbe401863292ebf1e7e396fd438424891b83fc6f2b877247b2550a7418b24"),
        )
        val TOTAL_BYTES = FILES.sumOf { it.size }
        private const val PREFS = "model"
    }

    /** Cartella del modello: dati privati dell'app su memoria esterna (nessun permesso). */
    val dir: File = File(ctx.getExternalFilesDir(null) ?: ctx.filesDir, "model-$VERSION")
    private val marker = File(dir, ".verified")
    private val dm = ctx.getSystemService(DownloadManager::class.java)
    private val prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun isReady(): Boolean = marker.isFile && FILES.all { File(dir, it.rel).length() == it.size }

    private fun url(rel: String) = "https://huggingface.co/$REPO/resolve/$COMMIT/$rel"

    /** Avvia (o riprende) i download dei file mancanti. */
    fun startDownload() {
        File(dir, "onnx").mkdirs()
        for (f in FILES) {
            val dest = File(dir, f.rel)
            if (dest.length() == f.size) continue
            val running = prefs.getLong(f.rel, -1L)
            if (running >= 0 && status(running) in setOf(DownloadManager.STATUS_RUNNING, DownloadManager.STATUS_PENDING, DownloadManager.STATUS_PAUSED)) continue
            dest.delete()
            val req = DownloadManager.Request(Uri.parse(url(f.rel)))
                .setTitle("Modello Rizzo-PII: ${f.rel.substringAfterLast('/')}")
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE)
                .setDestinationUri(Uri.fromFile(dest))
                .setAllowedOverMetered(true)
                .setAllowedOverRoaming(false)
            prefs.edit().putLong(f.rel, dm.enqueue(req)).apply()
        }
    }

    private fun status(id: Long): Int {
        dm.query(DownloadManager.Query().setFilterById(id)).use { c ->
            if (!c.moveToFirst()) return -1
            return c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
        }
    }

    data class Progress(val done: Long, val total: Long, val failed: Boolean, val finished: Boolean)

    fun progress(): Progress {
        var done = 0L
        var failed = false
        var finished = true
        for (f in FILES) {
            val dest = File(dir, f.rel)
            if (dest.length() == f.size && !isDownloading(f)) { done += f.size; continue }
            finished = false
            val id = prefs.getLong(f.rel, -1L)
            if (id < 0) continue
            dm.query(DownloadManager.Query().setFilterById(id)).use { c ->
                if (c.moveToFirst()) {
                    val st = c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
                    if (st == DownloadManager.STATUS_FAILED) failed = true
                    done += c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR)).coerceAtLeast(0)
                }
            }
        }
        return Progress(done, TOTAL_BYTES, failed, finished)
    }

    private fun isDownloading(f: ModelFile): Boolean {
        val id = prefs.getLong(f.rel, -1L)
        return id >= 0 && status(id) in setOf(DownloadManager.STATUS_RUNNING, DownloadManager.STATUS_PENDING, DownloadManager.STATUS_PAUSED)
    }

    /** Verifica gli sha256 (una volta sola, poi resta il marcatore). Lento: da chiamare fuori dal main thread. */
    fun verify(onFile: (String) -> Unit = {}): String? {
        for (f in FILES) {
            val dest = File(dir, f.rel)
            onFile(f.rel)
            if (dest.length() != f.size) return "${f.rel}: dimensione errata"
            if (sha256(dest) != f.sha256) {
                dest.delete()
                return "${f.rel}: il file non corrisponde a quello pubblicato, va riscaricato"
            }
        }
        marker.writeText(COMMIT)
        return null
    }

    fun cancelAndReset() {
        for (f in FILES) {
            val id = prefs.getLong(f.rel, -1L)
            if (id >= 0) dm.remove(id)
        }
        prefs.edit().clear().apply()
        dir.deleteRecursively()
    }

    private fun sha256(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered(1 shl 20).use { inp ->
            val buf = ByteArray(1 shl 20)
            while (true) {
                val n = inp.read(buf)
                if (n < 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }
}
