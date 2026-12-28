package io.github.g4uc.tabcad.kt

import android.content.Context
import android.content.res.Resources
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.util.concurrent.ConcurrentHashMap

/** The languages of the interface, in the order of the columns of assets/texts.txt. */
enum class Language(val code: String, val title: String) {
    English("en", "English"), Slovak("sk", "Slovenčina"), Czech("cs", "Čeština"), German("de", "Deutsch"), French("fr", "Français");

    /** Which form of a noun goes with a number: 0 = one, 1 = few, 2 = many */
    internal fun form(n: Double) = when (this) {
        Slovak, Czech -> if (n == 1.0) 0 else if (n in 2.0..4.0 && n % 1 == 0.0) 1 else 2
        French -> if (n < 2) 0 else 1
        else -> if (n == 1.0) 0 else 1
    }
}

/**
 * The texts of the app. The code has them in English, and that is also their name in assets/texts.txt, where the other languages are.
 * texts/check.py stops the build when one is missing there. Files and names in them never depend on the language.
 */
object Texts {
    /** What is loaded for one language: the [words] of the interface and what the C++ core has [said]. [shapes] finds its messages that have values in them. */
    private class Book(val language: Language, val words: Map<String, String> = emptyMap(), val said: Map<String, String> = emptyMap(), val shapes: List<Pair<Regex, String>> = emptyList()) { val found = ConcurrentHashMap<String, String>() }
    private var book by mutableStateOf(Book(Language.English))
    private lateinit var app: Context
    val language get() = book.language
    val english get() = book.language == Language.English

    /** The language of the device, or English where the app does not have it */
    val ofDevice get() = of(Resources.getSystem().configuration.locales[0].language) ?: Language.English
    private fun of(code: String) = Language.entries.firstOrNull { it.code == code }

    /** [code] is empty for the language of the device. */
    fun use(code: String, context: Context = app) {
        app = context.applicationContext
        val next = of(code) ?: ofDevice
        if (next == book.language) return
        book = if (next == Language.English) Book(next) else read(next)
        trace("language ${next.code}")
    }

    private fun read(language: Language): Book {
        val words = HashMap<String, String>(3000)
        val said = HashMap<String, String>(1500)
        val shapes = ArrayList<Pair<Regex, String>>()
        app.assets.open("texts.txt").bufferedReader().useLines { lines ->
            var messages = false
            for (line in lines) {
                if (line.startsWith("#")) { messages = line.startsWith("# core"); continue }
                val cells = line.split(" | ")
                if (cells.size != Language.entries.size) continue
                (if (messages) said else words)[cells[0]] = cells[language.ordinal]
                if (messages && '{' in cells[0]) shapes += Regex(cells[0].split(HOLE).joinToString(if (NAME.matches(cells[0])) "(\\d+)" else "(.+?)") { if (it.isEmpty()) "" else Regex.escape(it) }, RegexOption.DOT_MATCHES_ALL) to cells[0]
            }
        }
        return Book(language, words, said, shapes)
    }

    /** "Fillet@tree" is the name that the layout with the tree has for it, and "Top§plane" the one that Top has as a plane. */
    private fun Map<String, String>.find(text: String) = (if (treeStyle) this["$text@tree"] else null) ?: this[text]

    internal fun text(text: String, with: Array<out Any>): String {
        val b = book
        val found = b.words.find(text) ?: text.substringBefore('§').also { if (debug && b.language != Language.English) trace("no words for $text") }
        return if (with.isEmpty()) found else fill(b, found, with.map(Any::toString))
    }

    /** For the tests: a text of the app that is shown as it stands in the code */
    fun missed(text: String) { if (!english && book.words.find(text).let { it != null && it != text }) trace("left in English: $text") }

    /** The values stand as they are: a name or a version is no number that needs a comma. */
    private fun fill(b: Book, text: String, with: List<String>): String {
        val forms = text.split(" ~ ")
        val one = if (forms.size == 1) text else forms[(with.firstNotNullOfOrNull { it.toDoubleOrNull() } ?: 1.0).let(b.language::form).coerceAtMost(forms.lastIndex)]
        return HOLE.replace(one) { m -> with.getOrNull(m.groupValues[1].toInt()) ?: m.value }
    }

    /** A message of the core. Its values are put into the sentence of the other language; what stands in quotes is a name that the user gave. */
    fun core(text: String): String {
        val b = book
        if (b.language == Language.English || text.isEmpty()) return text
        val key = if (treeStyle) "$text@tree" else text
        b.found[key]?.let { return it }
        val made = b.said.find(text) ?: b.shapes.firstNotNullOfOrNull { (shape, name) ->
            shape.matchEntire(text)?.let { m -> fill(b, b.said.find(name) ?: name, m.groupValues.drop(1).map { if ('"' in name) it else core(it) }) }
        } ?: number(text, b).also { if (debug) trace("core says $text") }
        if (b.found.size > 2000) b.found.clear()
        b.found[key] = made
        return made
    }

    /** Numbers have a comma in all languages but English. */
    private fun number(text: String, b: Book) = if (b.language != Language.English && NUMBER.matches(text)) text.replace('.', ',') else text
    /** What was typed, as it is shown: the comma would mean something else between the values of a function. */
    fun typed(text: String) = if (english || '(' in text) text else text.replace('.', ',')

    /** The same for what the core wrote beside a drawing, where a driven size stands in brackets */
    fun drawn(text: String) = if (english) text else POINT.replace(text, ",")
    private val POINT = Regex("(?<=\\d)\\.(?=\\d)")

    /** Sketch{0}: a name that the core made, with its number */
    private val NAME = Regex("[A-Za-z -]*\\{0\\}")
    private val HOLE = Regex("\\{(\\d)\\}")
    private val NUMBER = Regex("-?\\d+\\.\\d+( ?[^\\d.,]{1,4})?")
}

/** [text] in the language of the interface, with the values for its {0}, {1}, ... */
fun tr(text: String, vararg with: Any): String = Texts.text(text, with)
/** The same for what the C++ core says */
fun core(text: String): String = Texts.core(text)
/** A name inside a sentence, where it is written small. German writes nouns large everywhere, and an abbreviation stays as it is. */
fun inside(name: String) = when (Texts.language) {
    Language.English -> name.lowercase()
    Language.German -> name
    else -> if (name.length > 1 && name[1].isLowerCase()) name.replaceFirstChar { it.lowercase() } else name
}
