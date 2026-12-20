package it.rizzopii.app

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import it.rizzopii.core.AnalyzeResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.NumberFormat
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private lateinit var model: ModelManager
    private lateinit var modelBox: LinearLayout
    private lateinit var modelStatus: TextView
    private lateinit var modelBar: ProgressBar
    private lateinit var modelButton: Button
    private lateinit var sourceInfo: TextView
    private lateinit var input: EditText
    private lateinit var runButton: Button
    private lateinit var runBar: ProgressBar
    private lateinit var runStatus: TextView
    private lateinit var resultBox: LinearLayout
    private lateinit var summary: TextView
    private lateinit var output: TextView

    /** Testo caricato da un PDF (o condiviso): non passa dall'EditText, che con 100k caratteri rallenta. */
    private var loadedText: String? = null
    private var loadedName: String = "documento"
    private var result: AnalyzeResult? = null
    private var pollJob: Job? = null

    private val pickPdf = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) loadPdf(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        model = ModelManager(this)

        modelBox = findViewById(R.id.modelBox)
        modelStatus = findViewById(R.id.modelStatus)
        modelBar = findViewById(R.id.modelBar)
        modelButton = findViewById(R.id.modelButton)
        sourceInfo = findViewById(R.id.sourceInfo)
        input = findViewById(R.id.input)
        runButton = findViewById(R.id.runButton)
        runBar = findViewById(R.id.runBar)
        runStatus = findViewById(R.id.runStatus)
        resultBox = findViewById(R.id.resultBox)
        summary = findViewById(R.id.summary)
        output = findViewById(R.id.output)

        findViewById<Button>(R.id.openPdf).setOnClickListener { pickPdf.launch(arrayOf("application/pdf")) }
        findViewById<Button>(R.id.settings).setOnClickListener { showSettings() }
        findViewById<Button>(R.id.clear).setOnClickListener { clearInput() }
        modelButton.setOnClickListener { model.startDownload(); watchDownload() }
        runButton.setOnClickListener { runAnalysis() }
        findViewById<Button>(R.id.copy).setOnClickListener { copyResult() }
        findViewById<Button>(R.id.shareText).setOnClickListener { shareText() }
        findViewById<Button>(R.id.shareFile).setOnClickListener { shareFile() }

        refreshModel()
        handleIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        refreshModel()
    }

    // ----------------------------------------------------------- input condiviso
    private fun handleIntent(i: Intent?) {
        if (i == null) return
        when (i.action) {
            Intent.ACTION_SEND -> {
                @Suppress("DEPRECATION")
                val stream = i.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
                val text = i.getStringExtra(Intent.EXTRA_TEXT)
                when {
                    stream != null && (i.type == "application/pdf" || stream.toString().endsWith(".pdf", true)) -> loadPdf(stream)
                    stream != null -> loadTextFile(stream)
                    text != null -> { clearInput(); input.setText(text) }
                }
            }
            Intent.ACTION_VIEW -> i.data?.let { loadPdf(it) }
        }
        i.action = null
    }

    private fun displayName(uri: Uri): String {
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) return c.getString(0) ?: "documento"
        }
        return uri.lastPathSegment ?: "documento"
    }

    private fun loadPdf(uri: Uri) {
        val name = displayName(uri)
        sourceInfo.text = "Leggo $name…"
        sourceInfo.visibility = View.VISIBLE
        lifecycleScope.launch {
            val text = try {
                withContext(Dispatchers.IO) { PdfText.extract(this@MainActivity, uri) }
            } catch (e: Exception) {
                sourceInfo.text = "Non riesco a leggere $name: ${e.message}"
                return@launch
            }
            if (text.isBlank()) {
                sourceInfo.text = "$name non contiene testo selezionabile (probabilmente è una scansione): serve prima un OCR."
                return@launch
            }
            setLoaded(text, name)
        }
    }

    private fun loadTextFile(uri: Uri) {
        lifecycleScope.launch {
            val text = withContext(Dispatchers.IO) {
                contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) }
            } ?: return@launch
            setLoaded(text, displayName(uri))
        }
    }

    private fun setLoaded(text: String, name: String) {
        loadedText = text
        loadedName = name.substringBeforeLast('.')
        input.setText("")
        input.isEnabled = false
        input.hint = "Testo del documento caricato"
        sourceInfo.text = "$name · ${fmt(text.length.toLong())} caratteri"
        sourceInfo.visibility = View.VISIBLE
        resultBox.visibility = View.GONE
    }

    private fun clearInput() {
        loadedText = null
        loadedName = "testo"
        input.isEnabled = true
        input.setText("")
        input.hint = getString(R.string.input_hint)
        sourceInfo.visibility = View.GONE
        resultBox.visibility = View.GONE
        result = null
    }

    // ----------------------------------------------------------- modello
    private fun refreshModel() {
        if (model.isReady()) {
            modelBox.visibility = View.GONE
            runButton.isEnabled = true
            return
        }
        modelBox.visibility = View.VISIBLE
        runButton.isEnabled = false
        val p = model.progress()
        if (p.done > 0 && !p.finished) watchDownload()
        else if (p.finished) verifyModel()
        else {
            modelStatus.text = getString(R.string.model_missing, fmtMb(ModelManager.TOTAL_BYTES))
            modelBar.visibility = View.GONE
            modelButton.visibility = View.VISIBLE
        }
    }

    private fun watchDownload() {
        if (pollJob?.isActive == true) return
        modelButton.visibility = View.GONE
        modelBar.visibility = View.VISIBLE
        pollJob = lifecycleScope.launch {
            while (isActive) {
                val p = withContext(Dispatchers.IO) { model.progress() }
                modelBar.max = 1000
                modelBar.progress = (p.done * 1000 / p.total).toInt()
                modelStatus.text = "Scarico il modello: ${fmtMb(p.done)} di ${fmtMb(p.total)}"
                if (p.failed) {
                    modelStatus.text = "Download interrotto. Controlla la connessione e riprova."
                    modelButton.text = "Riprova"
                    modelButton.visibility = View.VISIBLE
                    return@launch
                }
                if (p.finished) { verifyModel(); return@launch }
                delay(1000)
            }
        }
    }

    private fun verifyModel() {
        modelBar.visibility = View.VISIBLE
        modelBar.isIndeterminate = true
        modelStatus.text = "Verifico i file del modello…"
        lifecycleScope.launch {
            val err = withContext(Dispatchers.IO) { model.verify() }
            modelBar.isIndeterminate = false
            if (err != null) {
                modelStatus.text = "Verifica fallita: $err"
                modelButton.text = "Riscarica"
                modelButton.visibility = View.VISIBLE
            } else refreshModel()
        }
    }

    // ----------------------------------------------------------- analisi
    private fun runAnalysis() {
        val text = loadedText ?: input.text.toString()
        if (text.isBlank()) {
            Toast.makeText(this, "Apri un PDF o incolla un testo", Toast.LENGTH_SHORT).show()
            return
        }
        val keep = Prefs.keep(this)
        runButton.isEnabled = false
        runBar.visibility = View.VISIBLE
        runBar.isIndeterminate = true
        runStatus.text = "Carico il modello…"
        runStatus.visibility = View.VISIBLE
        resultBox.visibility = View.GONE
        lifecycleScope.launch {
            val r = try {
                withContext(Dispatchers.Default) {
                    val engine = Anonymizer.get(model.dir)
                    engine.analyze(text, keep, true) { done, total ->
                        runOnUiThread {
                            runBar.isIndeterminate = false
                            runBar.max = total
                            runBar.progress = done
                            runStatus.text = "Analizzo: parte $done di $total"
                        }
                    }
                }
            } catch (e: Throwable) {
                runStatus.text = "Errore: ${e.message}"
                runBar.visibility = View.GONE
                runButton.isEnabled = true
                return@launch
            }
            result = r
            runBar.visibility = View.GONE
            runStatus.visibility = View.GONE
            runButton.isEnabled = true
            showResult(r, keep)
        }
    }

    private fun showResult(r: AnalyzeResult, keep: Set<String>) {
        val parts = r.byLabel.entries.joinToString(" · ") { (k, v) -> "${Prefs.ALL_TAGS[k] ?: k}: $v" }
        val kept = keep.joinToString(", ") { Prefs.ALL_TAGS[it] ?: it }
        summary.text = buildString {
            append("${r.entities.size} dati sostituiti con ${r.mapping.size} segnaposto.\n")
            if (parts.isNotEmpty()) append(parts).append('\n')
            if (kept.isNotEmpty()) append("Lasciati in chiaro: $kept.\n")
            append("Controlla a mano intestazioni, piè di pagina e cognomi prima di condividere.")
        }
        val t = r.anonymizedText
        output.text = if (t.length > 40_000) t.substring(0, 40_000) + "\n\n[… anteprima troncata: copia o condividi per avere tutto il testo]" else t
        resultBox.visibility = View.VISIBLE
    }

    private fun copyResult() {
        val r = result ?: return
        getSystemService(ClipboardManager::class.java)
            .setPrimaryClip(ClipData.newPlainText("Testo anonimizzato", r.anonymizedText))
        Toast.makeText(this, "Copiato", Toast.LENGTH_SHORT).show()
    }

    private fun shareText() {
        val r = result ?: return
        if (r.anonymizedText.length > 200_000) { shareFile(); return }
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, r.anonymizedText)
        }
        startActivity(Intent.createChooser(send, "Condividi il testo anonimizzato"))
    }

    private fun shareFile() {
        val r = result ?: return
        val dir = File(cacheDir, "shared").apply { mkdirs(); listFiles()?.forEach { it.delete() } }
        val f = File(dir, "${loadedName.ifBlank { "testo" }}_anonimizzato.txt".replace(Regex("[^\\p{L}\\p{N} ._-]"), "_"))
        f.writeText(r.anonymizedText)
        val uri = FileProvider.getUriForFile(this, "$packageName.files", f)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_STREAM, uri)
            clipData = ClipData.newRawUri(f.name, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(Intent.createChooser(send, "Condividi il file anonimizzato"))
    }

    // ----------------------------------------------------------- impostazioni
    private fun showSettings() {
        val tags = Prefs.ALL_TAGS.keys.toList()
        val keep = Prefs.keep(this).toMutableSet()
        val checked = tags.map { it in keep }.toBooleanArray()
        AlertDialog.Builder(this)
            .setTitle("Lascia in chiaro")
            .setMultiChoiceItems(tags.map { Prefs.ALL_TAGS.getValue(it) }.toTypedArray(), checked) { _, i, on ->
                if (on) keep.add(tags[i]) else keep.remove(tags[i])
            }
            .setPositiveButton("Salva") { _, _ -> Prefs.setKeep(this, keep) }
            .setNeutralButton("Predefiniti") { _, _ -> Prefs.setKeep(this, Prefs.DEFAULT_KEEP) }
            .setNegativeButton("Annulla", null)
            .show()
    }

    private fun fmt(n: Long) = NumberFormat.getIntegerInstance(Locale.ITALY).format(n)
    private fun fmtMb(b: Long) = "${fmt(b / 1_000_000)} MB"
}
