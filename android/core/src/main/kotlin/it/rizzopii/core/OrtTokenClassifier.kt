package it.rizzopii.core

import ai.djl.huggingface.tokenizers.HuggingFaceTokenizer
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import org.json.JSONObject
import java.io.Closeable
import java.io.File
import java.nio.LongBuffer
import kotlin.math.exp

/**
 * Port di src/app/onnx_ner.py (OnnxTokenClassifier): stessa tokenizzazione (tokenizer.json
 * con la libreria Rust `tokenizers`, qui tramite DJL), stesso grafo ONNX fp32, stessa
 * aggregazione "simple" della pipeline di transformers.
 *
 * Cartella del modello: config.json, tokenizer.json, tokenizer_config.json,
 * onnx/model.onnx (+ onnx/model.onnx_data accanto).
 */
class OrtTokenClassifier(modelDir: File, threads: Int = 0) : TokenClassifier, Closeable {

    private val id2label: Map<Int, String>
    private val tokenizer: HuggingFaceTokenizer
    private val env: OrtEnvironment = OrtEnvironment.getEnvironment()
    private val session: OrtSession
    private val hasMask: Boolean

    init {
        val cfg = JSONObject(File(modelDir, "config.json").readText())
        val m = cfg.getJSONObject("id2label")
        id2label = m.keys().asSequence().associate { it.toInt() to m.getString(it) }

        var maxLen = 0L
        val tc = File(modelDir, "tokenizer_config.json")
        if (tc.isFile) {
            maxLen = JSONObject(tc.readText()).optLong("model_max_length", 0L)
        }
        val b = HuggingFaceTokenizer.builder()
            .optTokenizerPath(File(modelDir, "tokenizer.json").toPath())
            .optAddSpecialTokens(true)
            .optPadding(false)
        if (maxLen in 1 until 1_000_000_000L) b.optTruncation(true).optMaxLength(maxLen.toInt())
        else b.optTruncation(false)
        tokenizer = b.build()

        val onnx = listOf("onnx/model.onnx", "model.onnx").map { File(modelDir, it) }.firstOrNull { it.isFile }
            ?: throw IllegalStateException("model.onnx non trovato in $modelDir")
        val so = OrtSession.SessionOptions().apply {
            setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
            if (threads > 0) setIntraOpNumThreads(threads)
        }
        session = env.createSession(onnx.absolutePath, so)
        hasMask = "attention_mask" in session.inputNames
    }

    private fun tag(name: String): Pair<String, String> = when {
        name.startsWith("B-") -> "B" to name.substring(2)
        name.startsWith("I-") -> "I" to name.substring(2)
        else -> "I" to name
    }

    override fun predict(text: String): List<ModelSpan> {
        val enc = tokenizer.encode(text)
        val ids = enc.ids
        val n = ids.size
        val shape = longArrayOf(1, n.toLong())
        val feeds = HashMap<String, OnnxTensor>()
        feeds["input_ids"] = OnnxTensor.createTensor(env, LongBuffer.wrap(ids), shape)
        if (hasMask) feeds["attention_mask"] = OnnxTensor.createTensor(env, LongBuffer.wrap(enc.attentionMask), shape)
        val logits: Array<FloatArray> = try {
            session.run(feeds, setOf("logits")).use { res ->
                @Suppress("UNCHECKED_CAST")
                ((res.get(0) as OnnxTensor).value as Array<Array<FloatArray>>)[0]
            }
        } finally {
            feeds.values.forEach { it.close() }
        }

        // offset del tokenizer: code point (come Python) -> UTF-16
        val cp2u = Py.codePointToUtf16(text)
        val spans = enc.charTokenSpans
        val special = enc.specialTokenMask

        data class Tok(val label: String, val score: Float, val s: Int, val e: Int)
        val tokens = ArrayList<Tok>()
        for (idx in 0 until n) {
            if (special[idx] != 0L) continue
            val sp = spans[idx] ?: continue
            val row = logits[idx]
            var mx = Float.NEGATIVE_INFINITY
            for (x in row) if (x > mx) mx = x
            val ex = FloatArray(row.size) { exp((row[it] - mx).toDouble()).toFloat() }
            var sum = 0f
            for (x in ex) sum += x
            var k = 0
            for (j in 1 until ex.size) if (ex[j] > ex[k]) k = j
            val s = cp2u[sp.start.coerceIn(0, cp2u.size - 1)]
            val e = cp2u[sp.end.coerceIn(0, cp2u.size - 1)]
            tokens.add(Tok(id2label.getValue(k), ex[k] / sum, s, e))
        }

        val groups = ArrayList<MutableList<Tok>>()
        var cur = ArrayList<Tok>()
        for (t in tokens) {
            if (cur.isNotEmpty()) {
                val (bi, tg) = tag(t.label)
                val (_, lastTag) = tag(cur.last().label)
                if (tg == lastTag && bi != "B") { cur.add(t); continue }
                groups.add(cur)
            }
            cur = arrayListOf(t)
        }
        if (cur.isNotEmpty()) groups.add(cur)

        val out = ArrayList<ModelSpan>()
        for (g in groups) {
            val label = g[0].label.split("-", limit = 2).last()
            if (label == "O") continue
            val score = g.map { it.score.toDouble() }.filter { !it.isNaN() }.let { if (it.isEmpty()) Double.NaN else it.average() }
            out.add(ModelSpan(label, g.first().s, g.last().e, score))
        }
        return out
    }

    override fun close() {
        session.close()
        tokenizer.close()
    }
}
