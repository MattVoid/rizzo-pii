package it.rizzopii.core

import java.util.Locale
import java.util.regex.Pattern

/**
 * Piccoli equivalenti delle funzioni di stringa di Python usate da src/app (detectors.py,
 * app.py). Servono perche' il port deve dare gli STESSI span della versione desktop:
 * str.isalnum()/isspace() e le classi \w \d \s \b di `re` sono Unicode in Python, mentre
 * in Java sono ASCII se non lo si chiede esplicitamente.
 *
 * Tutti gli indici di questo modulo sono indici UTF-16 di String (quelli di Kotlin); la
 * conversione da/verso i code point di Python avviene solo dove serve (offset del
 * tokenizer, test di parita').
 */
internal object Py {

    /** `str.isalnum()` su un carattere: lettere, cifre decimali e altri numerici. */
    fun isAlnum(c: Char): Boolean {
        if (c.isLetterOrDigit()) return true
        val t = Character.getType(c)
        return t == Character.LETTER_NUMBER.toInt() || t == Character.OTHER_NUMBER.toInt()
    }

    /** `str.isspace()` su un carattere. */
    fun isSpace(c: Char): Boolean =
        c.isWhitespace() || c == '\u0085' || c == '\u00A0' || c == '\u2007' || c == '\u202F' ||
            c in '\u001C'..'\u001F'

    /** `str.isdigit()` (approssimato con le cifre decimali Unicode). */
    fun isDigit(c: Char): Boolean = Character.isDigit(c)

    fun isAscii(c: Char): Boolean = c.code < 128

    fun strip(s: String): String {
        var a = 0
        var b = s.length
        while (a < b && isSpace(s[a])) a++
        while (b > a && isSpace(s[b - 1])) b--
        return s.substring(a, b)
    }

    /** `str.casefold()`, abbastanza vicino per la chiave di deduplica dei placeholder. */
    fun casefold(s: String): String = s.lowercase(Locale.ROOT).replace("ß", "ss")

    private val unicodeFlagSupported: Boolean = try {
        Pattern.compile("a", Pattern.UNICODE_CHARACTER_CLASS)
        true
    } catch (e: IllegalArgumentException) {
        false   // Android: ICU e' gia' Unicode per \w \d \s \b, il flag non esiste
    }

    /** Compila come `re.compile` di Python su str (classi Unicode). */
    fun rx(pattern: String, ignoreCase: Boolean = false): Pattern {
        var flags = if (ignoreCase) Pattern.CASE_INSENSITIVE or Pattern.UNICODE_CASE else 0
        if (unicodeFlagSupported) flags = flags or Pattern.UNICODE_CHARACTER_CLASS
        return Pattern.compile(pattern, flags)
    }

    /** Mappa indice di code point -> indice UTF-16 (lunghezza = numero di code point + 1). */
    fun codePointToUtf16(s: String): IntArray {
        val n = s.codePointCount(0, s.length)
        val out = IntArray(n + 1)
        var i = 0
        var cp = 0
        while (i < s.length) {
            out[cp++] = i
            i += Character.charCount(s.codePointAt(i))
        }
        out[n] = s.length
        return out
    }

    /** Indice UTF-16 -> indice di code point. */
    fun utf16ToCodePoint(s: String, idx: Int): Int = s.codePointCount(0, idx)
}
