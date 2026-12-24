package familyhub.hubkit.tabs

import java.text.BreakIterator

/** The characters of [text] as a person sees them: a letter with its combining marks, an emoji with its modifiers. */
fun graphemes(text: String): List<String> {
    val breaks = BreakIterator.getCharacterInstance()
    breaks.setText(text)
    return generateSequence(breaks.first() to breaks.next()) { (_, end) -> end to breaks.next() }
        .takeWhile { (_, end) -> end != BreakIterator.DONE }
        .map { (start, end) -> text.substring(start, end) }
        .toList()
}
