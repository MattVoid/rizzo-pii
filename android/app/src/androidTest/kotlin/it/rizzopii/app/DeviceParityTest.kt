package it.rizzopii.app

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import it.rizzopii.core.Engine
import it.rizzopii.core.OrtTokenClassifier
import org.json.JSONArray
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Sul dispositivo (emulatore in CI): tokenizer DJL nativo Android + ONNX Runtime Android
 * devono dare lo stesso testo anonimizzato della versione desktop Python.
 * Il workflow copia modello e riferimento nei file dell'app (files/parity/).
 */
@RunWith(AndroidJUnit4::class)
class DeviceParityTest {

    @Test
    fun sameOutputAsDesktop() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        // copiati con `run-as` nei file dell'app; in alternativa letti da /data/local/tmp
        val base = listOf(File(ctx.filesDir, "parity"), File("/data/local/tmp/parity"))
            .firstOrNull { File(it, "ref.json").canRead() } ?: File(ctx.filesDir, "parity")
        val ref = File(base, "ref.json")
        val modelDir = File(base, "model")
        assumeTrue("riferimento assente", ref.isFile && File(modelDir, "onnx/model.onnx").isFile)

        val t0 = System.currentTimeMillis()
        val clf = OrtTokenClassifier(modelDir, threads = 2)
        val engine = Engine(clf)
        Log.i("Parity", "modello caricato in ${System.currentTimeMillis() - t0} ms")

        val cases = JSONArray(ref.readText())
        val diffs = ArrayList<String>()
        var n = 0
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            val text = c.getString("text")
            val an = c.getJSONObject("analyze")
            for (name in an.keys()) {
                val r0 = an.getJSONObject(name)
                val ex = r0.getJSONArray("excluded").let { a -> (0 until a.length()).map { a.getString(it) }.toSet() }
                val t1 = System.currentTimeMillis()
                val r = engine.analyze(text, ex, true)
                Log.i("Parity", "caso $i/$name: ${text.length} caratteri in ${System.currentTimeMillis() - t1} ms")
                if (r.anonymizedText != r0.getString("anonymized_text")) {
                    diffs.add("caso $i/$name\n  python: ${r0.getString("anonymized_text").take(300)}\n  device: ${r.anonymizedText.take(300)}")
                }
                n++
            }
        }
        clf.close()
        Log.i("Parity", "$n analisi, ${diffs.size} differenze")
        if (diffs.isNotEmpty()) fail(diffs.joinToString("\n"))
    }
}
