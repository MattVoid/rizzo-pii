package it.rizzopii.app

import android.content.Context
import android.net.Uri
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import it.rizzopii.core.Engine
import it.rizzopii.core.OrtTokenClassifier
import java.io.File

/** Motore caricato una volta sola per processo: aprire 1,2 GB di pesi costa qualche secondo. */
object Anonymizer {
    @Volatile private var engine: Engine? = null
    private var clf: OrtTokenClassifier? = null

    @Synchronized
    fun get(modelDir: File): Engine {
        engine?.let { return it }
        val c = OrtTokenClassifier(modelDir, threads = Runtime.getRuntime().availableProcessors().coerceIn(1, 4))
        clf = c
        return Engine(c).also { engine = it }
    }
}

object PdfText {
    @Volatile private var init = false

    /** Testo del PDF (strato di testo: le scansioni senza OCR restano vuote). */
    fun extract(ctx: Context, uri: Uri): String {
        if (!init) { PDFBoxResourceLoader.init(ctx.applicationContext); init = true }
        val input = ctx.contentResolver.openInputStream(uri) ?: error("PDF non leggibile")
        input.use { s ->
            PDDocument.load(s).use { doc ->
                val stripper = PDFTextStripper()
                return stripper.getText(doc)
            }
        }
    }
}

object Prefs {
    /** Tag di default lasciati in chiaro: importi, date e ore servono per analizzare una sentenza. */
    val DEFAULT_KEEP = setOf("AMOUNT", "DATE", "TIME")

    val ALL_TAGS = linkedMapOf(
        "FULLNAME" to "Nomi e cognomi",
        "AGE" to "Età",
        "GENDER" to "Genere",
        "EMAIL" to "Email",
        "TELEPHONENUM" to "Telefoni",
        "STREET" to "Vie e indirizzi",
        "BUILDINGNUM" to "Numeri civici",
        "ZIPCODE" to "CAP",
        "CITY" to "Città",
        "PROVINCE" to "Province",
        "IBAN" to "IBAN",
        "CREDITCARDNUMBER" to "Carte di credito",
        "AMOUNT" to "Importi",
        "CF" to "Codici fiscali",
        "PIVA" to "Partite IVA",
        "CATASTO" to "Dati catastali",
        "DOCID" to "Numeri di atti (R.G., Prot., Rep.)",
        "ID_DOC" to "Documenti d'identità",
        "ORG" to "Enti e società",
        "DATE" to "Date",
        "TIME" to "Ore",
        "TARGA" to "Targhe",
        "URL" to "Siti web",
        "IPADDR" to "Indirizzi IP",
    )

    fun keep(ctx: Context): Set<String> =
        ctx.getSharedPreferences("settings", Context.MODE_PRIVATE)
            .getStringSet("keep", DEFAULT_KEEP)!!.toSet()

    fun setKeep(ctx: Context, tags: Set<String>) =
        ctx.getSharedPreferences("settings", Context.MODE_PRIVATE).edit().putStringSet("keep", tags).apply()
}
