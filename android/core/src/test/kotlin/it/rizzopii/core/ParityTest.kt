package it.rizzopii.core

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * Confronta il port Kotlin con la versione desktop Python (android/parity/reference.py).
 * Gira solo se sono impostate PARITY_REF (JSON di riferimento) e, per le parti col
 * modello, PARITY_MODEL_DIR. In CI le imposta il workflow android.yml.
 */
class ParityTest {

    private val refPath = System.getenv("PARITY_REF")
    private val modelDir = System.getenv("PARITY_MODEL_DIR")

    private fun cases(): List<JSONObject> {
        val arr = JSONArray(File(refPath).readText())
        return (0 until arr.length()).map { arr.getJSONObject(it) }
    }

    private fun key(label: String, s: Int, e: Int) = "$label[$s,$e)"

    private fun cp(text: String, i: Int) = Py.utf16ToCodePoint(text, i)

    private fun refList(a: JSONArray): List<String> =
        (0 until a.length()).map { a.getJSONObject(it) }.map { key(it.getString("label"), it.getInt("start"), it.getInt("end")) }

    private fun report(what: String, text: String, exp: List<String>, got: List<String>): String? {
        if (exp == got) return null
        return "[$what] ${text.take(70)}…\n  python: ${exp - got.toSet()}\n  kotlin: ${got - exp.toSet()}"
    }

    @Test
    fun regexParity() {
        assumeTrue(refPath != null)
        val diffs = cases().mapNotNull { c ->
            val text = c.getString("text")
            val got = Detectors.detectRegex(text).map { key(it.label, cp(text, it.start), cp(text, it.end)) }
            report("regex", text, refList(c.getJSONArray("regex")), got)
        }
        if (diffs.isNotEmpty()) fail(diffs.joinToString("\n"))
    }

    @Test
    fun modelAndAnalyzeParity() {
        assumeTrue(refPath != null && modelDir != null)
        val clf = OrtTokenClassifier(File(modelDir))
        val engine = Engine(clf)
        val diffs = ArrayList<String>()
        var checked = 0
        for (c in cases()) {
            val text = c.getString("text")
            val (mEnts, _) = engine.detectModel(text)
            val gotModel = mEnts.map { key(it.label, cp(text, it.start), cp(text, it.end)) }
            report("model", text, refList(c.getJSONArray("model")), gotModel)?.let { diffs.add(it) }

            val an = c.getJSONObject("analyze")
            for (name in an.keys()) {
                val ref = an.getJSONObject(name)
                val ex = ref.getJSONArray("excluded").let { a -> (0 until a.length()).map { a.getString(it) }.toSet() }
                val r = engine.analyze(text, ex, true)
                val exp = ref.getJSONArray("entities").let { a ->
                    (0 until a.length()).map { a.getJSONObject(it) }
                        .map { key(it.getString("label"), it.getInt("start"), it.getInt("end")) + it.getString("ph") }
                }
                val got = r.entities.map { key(it.label, cp(text, it.start), cp(text, it.end)) + it.ph }
                report("analyze/$name", text, exp, got)?.let { diffs.add(it) }
                if (r.anonymizedText != ref.getString("anonymized_text")) {
                    diffs.add("[testo/$name] ${text.take(70)}…\n  python: ${ref.getString("anonymized_text").take(300)}\n  kotlin: ${r.anonymizedText.take(300)}")
                }
                checked++
            }
        }
        clf.close()
        println("Parita': $checked analisi confrontate, ${diffs.size} differenze")
        if (diffs.isNotEmpty()) fail(diffs.joinToString("\n"))
    }

    @Test
    fun checksums() {
        assertTrue(Detectors.ibanOk("IT60X0542811101000000123456"))
        assertTrue(!Detectors.ibanOk("IT60X0542811101000000123457"))
        assertTrue(Detectors.luhnOk("4111 1111 1111 1111"))
        assertEquals(listOf("ciao", "mondo"), Engine.chunkText("ciao mondo").map { it.first }.flatMap { it.split(" ") })
    }
}
