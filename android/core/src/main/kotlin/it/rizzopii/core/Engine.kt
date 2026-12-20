package it.rizzopii.core

/** Un'entita' trovata nel testo: indici UTF-16, fine esclusa. */
data class Entity(
    var label: String,
    var start: Int,
    var end: Int,
    val score: Double,
    val validated: Boolean,
    val source: String,          // "modello" | "regex"
    var ph: String? = null,
)

/** Un'entita' grezza del modello su un singolo pezzo di testo (indici UTF-16 del pezzo). */
data class ModelSpan(val label: String, val start: Int, val end: Int, val score: Double)

/** Il modello di token classification: implementato con ONNX Runtime in [OrtTokenClassifier]. */
fun interface TokenClassifier {
    fun predict(text: String): List<ModelSpan>
}

data class AnalyzeResult(
    val anonymizedText: String,
    val entities: List<Entity>,
    val mapping: Map<String, String>,
    val nChunks: Int,
    val byLabel: Map<String, Int>,
)

/**
 * Port di app.py: chunk_text, detect_model, _merge, analyze.
 * Stessi parametri della versione desktop (120 parole per pezzo, 20 di sovrapposizione).
 */
class Engine(private val nlp: TokenClassifier) {

    companion object {
        const val MAX_WORDS = 120
        const val OVERLAP = 20
        private val rxWord = Py.rx("""\S+""")
        private val rxSpaces = Py.rx("""\s+""")

        /** [(pezzo, offset)] senza tagliare parole. */
        fun chunkText(text: String, maxWords: Int = MAX_WORDS, overlap: Int = OVERLAP): List<Pair<String, Int>> {
            val words = ArrayList<IntArray>()
            val m = rxWord.matcher(text)
            while (m.find()) words.add(intArrayOf(m.start(), m.end()))
            if (words.isEmpty()) return emptyList()
            val chunks = ArrayList<Pair<String, Int>>()
            val step = maxOf(1, maxWords - overlap)
            var i = 0
            while (i < words.size) {
                val last = minOf(words.size, i + maxWords) - 1
                val start = words[i][0]
                val end = words[last][1]
                chunks.add(Pair(text.substring(start, end), start))
                if (i + maxWords >= words.size) break
                i += step
            }
            return chunks
        }

        private fun isWord(c: Char) = Py.isAlnum(c) || c == '_'

        private fun regexPriority(e: Entity) =
            if (e.source == "regex" && e.label !in Detectors.SOFT_REGEX_LABELS) 1 else 0

        /** Fusione greedy senza sovrapposizioni, poi allineamento ai confini di parola. */
        fun merge(cands: List<Entity>, text: String): List<Entity> {
            val order = cands.sortedWith(
                compareByDescending<Entity> { if (it.validated) 1 else 0 }
                    .thenByDescending { regexPriority(it) }
                    .thenByDescending { it.score }
                    .thenByDescending { it.end - it.start }
            )
            val kept = ArrayList<Entity>()
            for (e in order) {
                // bisect_right su start
                var lo = 0
                var hi = kept.size
                while (lo < hi) {
                    val mid = (lo + hi) ushr 1
                    if (e.start < kept[mid].start) hi = mid else lo = mid + 1
                }
                val i = lo
                if ((i > 0 && kept[i - 1].end > e.start) || (i < kept.size && kept[i].start < e.end)) continue
                kept.add(i, e)
            }
            for (e in kept) {
                while (e.start < e.end && Py.isSpace(text[e.start])) e.start++
                while (e.end > e.start && Py.isSpace(text[e.end - 1])) e.end--
            }
            val trimmed = kept.filter { it.end > it.start }
            for (e in trimmed) {
                while (e.start > 0 && isWord(text[e.start - 1]) && isWord(text[e.start])) e.start--
                while (e.end < text.length && isWord(text[e.end]) && isWord(text[e.end - 1])) e.end++
            }
            val sorted = trimmed.sortedWith(compareBy<Entity> { it.start }.thenBy { -(it.end - it.start) })
            val merged = ArrayList<Entity>()
            for (e in sorted) {
                val last = merged.lastOrNull()
                if (last != null && e.start < last.end) {
                    last.end = maxOf(last.end, e.end); continue
                }
                if (last != null && e.start == last.end && e.label == last.label) {
                    last.end = e.end; continue
                }
                merged.add(e)
            }
            return merged
        }

        private fun norm(s: String): String = Py.casefold(rxSpaces.matcher(Py.strip(s)).replaceAll(" "))
    }

    fun detectModel(text: String, progress: ((Int, Int) -> Unit)? = null): Pair<MutableList<Entity>, Int> {
        val chunks = chunkText(text)
        val ents = ArrayList<Entity>()
        chunks.forEachIndexed { k, (chunk, off) ->
            for (s in nlp.predict(chunk)) {
                ents.add(Entity(s.label, s.start + off, s.end + off, s.score, false, "modello"))
            }
            progress?.invoke(k + 1, chunks.size)
        }
        return Pair(ents, chunks.size)
    }

    /**
     * excluded = tag da NON anonimizzare (restano in chiaro).
     * mappingEnabled=false -> nessun dizionario placeholder->valore.
     */
    fun analyze(
        text: String,
        excluded: Set<String> = emptySet(),
        mappingEnabled: Boolean = true,
        progress: ((Int, Int) -> Unit)? = null,
    ): AnalyzeResult {
        val (modelEnts, nChunks) = detectModel(text, progress)
        Detectors.completeTime(modelEnts, text)
        var cands: List<Entity> = modelEnts + Detectors.detectRegex(text)
        if (excluded.isNotEmpty()) cands = cands.filter { it.label !in excluded }
        val kept = merge(cands, text)

        val counters = HashMap<String, Int>()
        val seen = HashMap<Pair<String, String>, String>()
        val mapping = LinkedHashMap<String, String>()
        for (e in kept) {
            val v = text.substring(e.start, e.end)
            val key = Pair(e.label, norm(v))
            val known = seen[key]
            if (known != null) {
                e.ph = known
            } else {
                val n = (counters[e.label] ?: 0) + 1
                counters[e.label] = n
                val ph = "[${e.label}_$n]"
                seen[key] = ph
                if (mappingEnabled) mapping[ph] = v
                e.ph = ph
            }
        }
        val sb = StringBuilder()
        val byLabel = LinkedHashMap<String, Int>()
        var pos = 0
        for (e in kept) {
            if (e.start > pos) sb.append(text, pos, e.start)
            sb.append(e.ph)
            byLabel[e.label] = (byLabel[e.label] ?: 0) + 1
            pos = e.end
        }
        if (pos < text.length) sb.append(text, pos, text.length)
        val sortedByLabel = byLabel.entries.sortedByDescending { it.value }.associate { it.key to it.value }
        return AnalyzeResult(sb.toString(), kept, mapping, nChunks, sortedByLabel)
    }
}
