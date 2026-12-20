package it.rizzopii.core

import java.util.regex.Pattern

/**
 * Port 1:1 di src/app/detectors.py: rete REGEX + CHECKSUM che affianca il modello.
 * Le regex sono le stesse dell'originale; i commenti di dettaglio sono la' e non si
 * ripetono qui. Ogni scostamento dal comportamento Python e' un bug: lo verifica il
 * test di parita' (android/parity) contro app.analyze().
 */
object Detectors {

    // ------------------------------------------------------------------ checksum
    fun ibanOk(raw: String): Boolean {
        val s = rxIbanSep.matcher(raw).replaceAll("").uppercase()
        if (s.length !in 15..34) return false
        val r = s.substring(4) + s.substring(0, 4)
        var mod = 0
        for (c in r) {
            val chunk: String = if (c.isLetter()) (c.code - 55).toString()
            else if (Character.isDigit(c)) Character.digit(c, 10).toString()
            else return false
            for (d in chunk) {
                val v = Character.digit(d, 10)
                if (v < 0) return false
                mod = (mod * 10 + v) % 97
            }
        }
        return mod == 1
    }

    private fun digitsOf(s: String): String = buildString {
        for (c in s) if (Character.isDigit(c)) append(Character.digit(c, 10))
    }

    fun pivaOk(p: String): Boolean {
        val d = digitsOf(p)
        if (d.length != 11) return false
        var t = 0
        for (i in 0 until 10) {
            val c = d[i] - '0'
            if (i % 2 == 0) t += c else {
                val x = c * 2
                t += if (x > 9) x - 9 else x
            }
        }
        return (10 - t % 10) % 10 == d[10] - '0'
    }

    private val CF_ODD: Map<Char, Int> = mapOf(
        '0' to 1, '1' to 0, '2' to 5, '3' to 7, '4' to 9, '5' to 13, '6' to 15, '7' to 17, '8' to 19,
        '9' to 21, 'A' to 1, 'B' to 0, 'C' to 5, 'D' to 7, 'E' to 9, 'F' to 13, 'G' to 15, 'H' to 17,
        'I' to 19, 'J' to 21, 'K' to 2, 'L' to 4, 'M' to 18, 'N' to 20, 'O' to 11, 'P' to 3, 'Q' to 6,
        'R' to 8, 'S' to 12, 'T' to 14, 'U' to 16, 'V' to 10, 'W' to 22, 'X' to 25, 'Y' to 24, 'Z' to 23,
    )

    fun cfOk(raw: String): Boolean {
        val c = Py.strip(raw).uppercase()
        if (c.length != 16 || !c.all { Py.isAlnum(it) }) return false
        var t = 0
        for (i in 0 until 15) {
            val ch = c[i]
            t += if (i % 2 == 0) {
                CF_ODD[ch] ?: return false
            } else {
                if (Character.isDigit(ch)) Character.digit(ch, 10) else ch.code - 65
            }
        }
        return (65 + Math.floorMod(t, 26)).toChar() == c[15]
    }

    fun luhnOk(s: String): Boolean {
        val d = digitsOf(s)
        if (d.length !in 13..19) return false
        var tot = 0
        var alt = false
        for (ch in d.reversed()) {
            var n = ch - '0'
            if (alt) {
                n *= 2
                if (n > 9) n -= 9
            }
            tot += n
            alt = !alt
        }
        return tot % 10 == 0
    }

    // ------------------------------------------------------------------ detector
    private class Det(val label: String, val rx: Pattern, val validator: ((String) -> Boolean)?, val strict: Boolean)

    private val rxIbanSep = Py.rx("""[\s.\-]""")

    private val DETECTORS: List<Det> = listOf(
        Det("EMAIL", Py.rx("""[A-Za-z0-9._%+\-]+@[A-Za-z0-9.\-]+\.[A-Za-z]{2,}"""), null, true),
        Det("CF", Py.rx("""\b[A-Za-z]{6}\d{2}[A-Za-z]\d{2}[A-Za-z]\d{3}[A-Za-z]\b"""), ::cfOk, false),
        Det("CF", Py.rx("""\b[A-Za-z]{6}[\dLMNPQRSTUVlmnpqrstuv]{2}[A-Za-z]""" +
            """[\dLMNPQRSTUVlmnpqrstuv]{2}[A-Za-z]""" +
            """[\dLMNPQRSTUVlmnpqrstuv]{3}[A-Za-z]\b"""), ::cfOk, true),
        Det("IBAN", Py.rx("""\b[A-Za-z]{2}\d{2}[A-Za-z0-9]{11,30}\b"""), ::ibanOk, true),
        Det("CREDITCARDNUMBER", Py.rx("""(?<!\d)\d(?:[ .\-]?\d){12,18}(?!\d)"""), ::luhnOk, true),
        Det("PIVA", Py.rx("""(?<!\d)\d{11}(?!\d)"""), ::pivaOk, true),
        Det("TELEPHONENUM", Py.rx("""(?<![\w.])(?:\+39[\s.\-]?)?(?:3\d{2}[\s.\-]?\d{3}[\s.\-]?\d{3,4}""" +
            """|0\d{1,3}[\s.\-]?\d{5,8})(?![\w])"""), null, true),
        Det("AMOUNT", Py.rx("""(?:€|EUR|euro)\s?\d{1,3}(?:[.\s]\d{3})*(?:,\d{2})?""" +
            """|\d{1,3}(?:\.\d{3})*,\d{2}\s?(?:€|EUR|euro)""", ignoreCase = true), null, true),
        Det("TARGA", Py.rx("""\b[A-Za-z]{2}[\s-]?\d{3}[\s-]?[A-Za-z]{2}\b"""), null, true),
        Det("URL", Py.rx("""(?:https?|ftp)://[^\s<>"']+""" +
            """|www\.[A-Za-z0-9\-._~%]+\.[A-Za-z]{2,}(?:/[^\s<>"']*)?""" +
            """|\b(?:[A-Za-z0-9](?:[A-Za-z0-9\-]*[A-Za-z0-9])?\.)+""" +
            """(?:it|com|net|org|eu|info|io|dev|app|gov|edu|cloud|online|site|blog)""" +
            """\b(?:/[^\s<>"']*)?""", ignoreCase = true), null, true),
        Det("IPADDR", Py.rx("""\b(?:25[0-5]|2[0-4]\d|1\d\d|[1-9]?\d)""" +
            """(?:\.(?:25[0-5]|2[0-4]\d|1\d\d|[1-9]?\d)){3}""" +
            """(?:/(?:3[0-2]|[12]?\d))?""" +
            """(?:\s*-\s*(?:25[0-5]|2[0-4]\d|1\d\d|[1-9]?\d)""" +
            """(?:\.(?:25[0-5]|2[0-4]\d|1\d\d|[1-9]?\d)){3})?""" +
            """\b"""), null, true),
        Det("DOCID", Py.rx("""\b(?:R\.?G\.?\s*N\.?R\.?|R\.?G\.?|RG|Prot\.?|protocollo""" +
            """|Rep\.?|repertorio)""" +
            """(?:\s*(?:n\.?|num\.?|nro\.?))?""" +
            """\s*\d{1,8}(?:[/\-]\d{2,4})?\b""", ignoreCase = true), null, true),
        Det("DATE", Py.rx("""(?<!\d)(?:0?[1-9]|[12]\d|3[01])[/.\-]""" +
            """(?:0?[1-9]|1[0-2])[/.\-](?:19|20)\d{2}""" +
            """(?:\s+\d{1,2}[:.]\d{2})?(?!\d)"""), null, true),
    )

    val SOFT_REGEX_LABELS = setOf("DATE")

    private const val URL_TRAIL = ".,;:!?)]}»\"'"

    private val IBAN_LEN: Map<String, Int> = (
        "AD24 AE23 AL28 AT20 AZ28 BA20 BE16 BG22 BH22 BI27 BR29 BY28 CH21 CR22 CY28 CZ24 " +
            "DE22 DJ27 DK18 DO28 EE20 EG29 ES24 FI18 FK18 FO18 FR27 GB22 GE22 GI23 GL18 GR27 " +
            "GT28 HN28 HR21 HU28 IE22 IL23 IQ23 IS26 IT27 JO30 KW30 KZ20 LB28 LC32 LI21 LT20 " +
            "LU20 LV21 LY25 MC27 MD24 ME22 MK19 MN20 MR27 MT31 MU30 NI28 NL18 NO15 OM23 PK24 " +
            "PL28 PS29 PT25 QA29 RO24 RS22 RU33 SA24 SC31 SD18 SE24 SI19 SK24 SM27 SO23 ST25 " +
            "SV28 TL23 TN24 TR26 UA29 VA22 VG24 XK20 YE30"
        ).split(" ").associate { it.substring(0, 2) to it.substring(2).toInt() }

    private val IBAN_HEAD = Py.rx("""(?<![A-Za-z0-9])[A-Za-z]{2}\d{2}""")
    private const val IBAN_MAX_SEP = 3
    private const val IBAN_RUN = 5
    private val rxIbanGroups = Py.rx("""[\s.\-]+""")

    private fun ibanChar(c: Char) = Py.isAscii(c) && Py.isAlnum(c)

    fun detectIban(text: String): List<Entity> {
        val ents = ArrayList<Entity>()
        val m = IBAN_HEAD.matcher(text)
        while (m.find()) {
            val n = IBAN_LEN[m.group().substring(0, 2).uppercase()]
            var i = m.start()
            if (n == null || (i > 0 && Py.isAlnum(text[i - 1]))) continue
            var nChars = 0
            var sep = 0
            var run = 0
            var nl = 0
            var grp = false
            val start = i
            while (i < text.length && nChars < n) {
                val c = text[i]
                if (ibanChar(c)) {
                    nChars++; run++; sep = 0
                } else if (sep < IBAN_MAX_SEP && run <= IBAN_RUN && (c == '.' || c == '-' || Py.isSpace(c))) {
                    sep++; run = 0; grp = true
                    if (Py.isSpace(c) && c != ' ' && c != '\t' && c != '\u00A0') nl++
                    if (nl > 1) break
                } else break
                i++
            }
            if (nChars < n || (i < text.length && ibanChar(text[i]))) continue
            if (grp) {
                val g = rxIbanGroups.split(text.substring(start, i), -1).filter { it.isNotEmpty() }
                val lens = g.dropLast(1).map { it.length }.toSet()
                if (lens.size > 1 || g.last().length > g.first().length) continue
            }
            if (ibanOk(text.substring(start, i))) {
                ents.add(Entity("IBAN", start, i, 1.0, true, "regex"))
            }
        }
        ents.sortBy { it.start }
        for (k in 0 until ents.size - 1) {
            val a = ents[k]
            val b = ents[k + 1]
            if (b.start < a.end) {
                val newEnd = maxOf(a.end, b.end)
                b.start = a.start
                b.end = newEnd
                a.end = a.start
            }
        }
        return ents.filter { it.end > it.start }
    }

    private val CARD_LEN = intArrayOf(19, 18, 17, 16, 15, 14, 13)
    private const val CARD_CODA = 4

    private fun cardScadenza(coda: String): Boolean =
        coda.length in 2..4 && coda.substring(0, 2).toInt() in 1..12

    private fun cardSenzaScadenza(text: String, start: Int, end: Int): Pair<Int, Boolean> {
        val s = text.substring(start, end)
        val d = s.indices.filter { Py.isDigit(s[it]) }
        for (n in CARD_LEN) {
            val extra = d.size - n
            if (!(extra > 0 && extra <= CARD_CODA)) continue
            val taglio = d[n - 1] + 1
            if (s[taglio] in " .-" && cardScadenza(digitsOf(s.substring(taglio))) && luhnOk(s.substring(0, taglio))) {
                return Pair(start + taglio, true)
            }
        }
        return Pair(end, false)
    }

    /** Entita' della rete regex. validated=true solo quando il checksum passa. */
    fun detectRegex(text: String): MutableList<Entity> {
        val ents = ArrayList<Entity>(detectIban(text))
        for (det in DETECTORS) {
            val m = det.rx.matcher(text)
            while (m.find()) {
                val start = m.start()
                var end = m.end()
                if (det.label == "URL") {
                    while (end > start && text[end - 1] in URL_TRAIL) end--
                    if (end <= start) continue
                }
                var ok = det.validator?.invoke(m.group()) ?: false
                if (!ok && det.label == "CREDITCARDNUMBER") {
                    val r = cardSenzaScadenza(text, start, end)
                    end = r.first; ok = r.second
                }
                if (det.validator != null && det.strict && !ok) continue
                ents.add(Entity(det.label, start, end, if (ok) 1.0 else 0.9, ok, "regex"))
            }
        }
        return ents
    }

    private val TIME_RX = Py.rx("""(?<!\d)(?<!\d[.:])(?:[01]?\d|2[0-3])[:.][0-5]\d(?:[:.][0-5]\d)?""" +
        """(?!\d)(?![.:]\d)""")

    /** Estende le span TIME del modello all'ora intera che le contiene o le tocca. */
    fun completeTime(ents: List<Entity>, text: String) {
        val anchors = ents.filter { it.label == "TIME" }
        if (anchors.isEmpty()) return
        val spans = ArrayList<IntArray>()
        val m = TIME_RX.matcher(text)
        while (m.find()) spans.add(intArrayOf(m.start(), m.end()))
        val starts = spans.map { it[0] }
        for (e in anchors) {
            var j = bisectLeft(starts, e.end) - 1
            while (j >= 0 && spans[j][1] > e.start) {
                e.start = minOf(e.start, spans[j][0])
                e.end = maxOf(e.end, spans[j][1])
                j--
            }
        }
    }

    internal fun bisectLeft(a: List<Int>, x: Int): Int {
        var lo = 0
        var hi = a.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (a[mid] < x) lo = mid + 1 else hi = mid
        }
        return lo
    }
}
