package familyhub.hubkit.confirm

import java.util.BitSet

/**
 * A site's HTML `pattern` as the phone checks a password it made: the whole value must match (`fh:docs/CONTRACT.md`,
 * "Minting a bundle").
 *
 * The platform's own regular expressions cannot be used: a pattern comes from a web page, one like `(([a-z])+)+!` makes
 * them backtrack for ages, and on Android a match that runs cannot be stopped (`java.util.regex` copies the text and
 * matches it in native code; iOS's `NSRegularExpression` can be stopped, and the iPhone app does it). This one never
 * backtracks: it walks the pattern with the set of all places in the value it may have reached, and asks `expired` on
 * the way.
 *
 * It reads what such patterns are made of: characters, classes, groups, alternatives, repeats, lookaheads, `^`, `$` and
 * `\b`. Anything else (backreferences, lookbehinds, `\p{…}`, sets inside a class) is a pattern this phone cannot compile,
 * which the contract tells it to ignore: the receiver's check when it fills the form is what counts.
 */
class SitePattern private constructor(private val root: Node) {
    /** Whether [value] matches from its start to its end; false once [expired] says so. */
    fun matches(value: String, expired: () -> Boolean = { false }): Boolean = try {
        Walk(value, expired).ends(root, BitSet().apply { set(0) })[value.length]
    } catch (_: Expired) {
        false
    }

    private class Expired : Exception() {
        override fun fillInStackTrace(): Throwable = this
    }

    private sealed interface Node {
        class Characters(val set: BitSet) : Node
        class Sequence(val nodes: List<Node>) : Node
        class Alternatives(val nodes: List<Node>) : Node

        /** [max] null: any number. */
        class Repeat(val node: Node, val min: Int, val max: Int?) : Node
        class Lookahead(val node: Node, val holds: Boolean) : Node
        object Start : Node
        object End : Node

        /** `\b`, or `\B` when [holds] is false. */
        class WordEdge(val holds: Boolean) : Node
    }

    private class Walk(private val value: String, private val expired: () -> Boolean) {
        /** Every place in the value [node] may end at when it begins at one of [from]. */
        fun ends(node: Node, from: BitSet): BitSet {
            if (from.isEmpty) return from
            if (expired()) throw Expired()
            return when (node) {
                is Node.Characters -> BitSet().apply {
                    each(from) { if (it < value.length && node.set[value[it].code]) set(it + 1) }
                }
                is Node.Sequence -> node.nodes.fold(from) { places, next -> ends(next, places) }
                is Node.Alternatives -> BitSet().apply { node.nodes.forEach { or(ends(it, from)) } }
                is Node.Repeat -> repeated(node, from)
                is Node.Lookahead -> kept(from) { !ends(node.node, BitSet().apply { set(it) }).isEmpty == node.holds }
                Node.Start -> kept(from) { it == 0 }
                Node.End -> kept(from) { it == value.length }
                is Node.WordEdge -> kept(from) { (isWord(it - 1) != isWord(it)) == node.holds }
            }
        }

        // A place never moves back, so a set that stays the same stays so for every further repeat: both loops end after
        // about as many rounds as the value has characters, whatever the counts say.
        private fun repeated(node: Node.Repeat, from: BitSet): BitSet {
            var places = from
            for (i in 0 until node.min) {
                val next = ends(node.node, places)
                if (next == places) break
                places = next
                if (places.isEmpty) return places
            }
            var left = node.max?.let { it - node.min }
            while (left != 0) {
                val more = (places.clone() as BitSet).apply { or(ends(node.node, places)) }
                if (more == places) break
                places = more
                left = left?.minus(1)
            }
            return places
        }

        private fun isWord(at: Int) = at in value.indices && WORD[value[at].code]

        private inline fun kept(from: BitSet, holds: (Int) -> Boolean) =
            BitSet().apply { each(from) { if (holds(it)) set(it) } }

        private inline fun each(places: BitSet, act: (Int) -> Unit) {
            var place = places.nextSetBit(0)
            while (place >= 0) {
                act(place)
                place = places.nextSetBit(place + 1)
            }
        }
    }

    /** What this file does not read, or no pattern at all. */
    private class Unreadable : Exception()

    private class Reader(private val text: String) {
        private var at = 0

        fun whole(): Node = alternatives().also { if (at != text.length) throw Unreadable() }

        private fun peek(): Char? = text.getOrNull(at)

        private fun next(): Char = text.getOrNull(at++) ?: throw Unreadable()

        private fun take(prefix: String): Boolean = text.startsWith(prefix, at).also { if (it) at += prefix.length }

        private fun alternatives(): Node {
            val all = mutableListOf(sequence())
            while (take("|")) all += sequence()
            return all.singleOrNull() ?: Node.Alternatives(all)
        }

        private fun sequence(): Node = Node.Sequence(
            buildList {
                while (peek() != null && peek() != '|' && peek() != ')') add(repeats(atom()))
            },
        )

        private fun atom(): Node = when (val c = next()) {
            '(' -> group()
            '[' -> Node.Characters(characterClass())
            '.' -> Node.Characters(ALL)
            '^' -> Node.Start
            '$' -> Node.End
            '\\' -> when {
                take("b") -> Node.WordEdge(true)
                take("B") -> Node.WordEdge(false)
                else -> Node.Characters(escape())
            }
            '*', '+', '?', '{', '}' -> throw Unreadable()
            else -> Node.Characters(one(c))
        }

        private fun group(): Node {
            val lookahead = if (take("?=")) true else if (take("?!")) false else null
            if (lookahead == null && !take("?:") && take("?")) {
                // A named group; `(?<=` and `(?<!` have no name.
                if (!take("<")) throw Unreadable()
                val name = text.substring(at, text.indexOf('>', at).also { if (it < 0) throw Unreadable() })
                if (name.isEmpty() || !name[0].isLetter() || !name.all(Char::isLetterOrDigit)) throw Unreadable()
                at += name.length + 1
            }
            val inside = alternatives()
            if (!take(")")) throw Unreadable()
            return if (lookahead == null) inside else Node.Lookahead(inside, lookahead)
        }

        private fun repeats(node: Node): Node {
            val (min, max) = when {
                take("*") -> 0 to null
                take("+") -> 1 to null
                take("?") -> 0 to 1
                take("{") -> counts()
                else -> return node
            }
            // A lazy repeat matches the same whole values; a possessive one does not.
            take("?")
            if (peek() == '+' || peek() == '*' || peek() == '?' || peek() == '{') throw Unreadable()
            return Node.Repeat(node, min, max)
        }

        private fun counts(): Pair<Int, Int?> {
            val min = number()
            val max = if (!take(",")) min else if (peek() == '}') null else number()
            if (!take("}") || max != null && max < min) throw Unreadable()
            return min to max
        }

        private fun number(): Int {
            val from = at
            while (peek() in '0'..'9') at++
            return text.substring(from, at).toIntOrNull() ?: throw Unreadable()
        }

        private fun characterClass(): BitSet {
            val negated = take("^")
            if (peek() == ']') throw Unreadable()
            val set = BitSet()
            while (!take("]")) {
                val low = classItem()
                if (peek() == '-' && text.getOrNull(at + 1).let { it != null && it != ']' } && low.cardinality() == 1) {
                    at++
                    val high = classItem()
                    if (high.cardinality() != 1) throw Unreadable()
                    val range = low.nextSetBit(0)..high.nextSetBit(0)
                    if (range.isEmpty()) throw Unreadable()
                    set.set(range.first, range.last + 1)
                } else {
                    set.or(low)
                }
            }
            return if (negated) not(set) else set
        }

        private fun classItem(): BitSet {
            // Sets inside a class, and what other dialects write between them.
            if (peek() == '[' || text.startsWith("&&", at) || text.startsWith("--", at)) throw Unreadable()
            return if (take("\\")) escape() else one(next())
        }

        /** After the backslash. */
        private fun escape(): BitSet = when (val c = next()) {
            'd' -> DIGIT
            'D' -> not(DIGIT)
            'w' -> WORD
            'W' -> not(WORD)
            's' -> SPACE
            'S' -> not(SPACE)
            in 'a'..'z', in 'A'..'Z', in '0'..'9' -> throw Unreadable()
            else -> one(c)
        }
    }

    companion object {
        /** ASCII: a pattern is printable ASCII, and so is every value it checks. */
        private const val SIZE = 128
        private val ALL = BitSet().apply { set(0, SIZE) }
        private val DIGIT = of(('0'..'9').toList())
        private val WORD = of(('a'..'z') + ('A'..'Z') + ('0'..'9') + '_')
        private val SPACE = of(listOf(' ', '\t', '\n', '\r', '\u000B', '\u000C'))

        private fun of(characters: List<Char>) = BitSet().apply { characters.forEach { set(it.code) } }

        private fun one(character: Char) = BitSet().apply { set(character.code) }

        private fun not(set: BitSet) = (ALL.clone() as BitSet).apply { andNot(set) }

        /** The [pattern] read; null for an empty one and for one this phone cannot compile. */
        fun read(pattern: String): SitePattern? = if (pattern.isEmpty()) {
            null
        } else {
            try {
                SitePattern(Reader(pattern).whole())
            } catch (_: Unreadable) {
                null
            }
        }
    }
}
