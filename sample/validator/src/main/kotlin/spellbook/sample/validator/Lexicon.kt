package spellbook.sample.validator

/**
 * A lexicon in TaskPaper form, as Lexicon and MindFlare write them: one lemma per line as `name:`, nested by tabs;
 * `+ a.b.c` under a lemma makes it a kind of `a.b.c`, taking on its children; `= a.b.c` makes it another name for
 * `a.b.c`. Only what validation needs is read.
 */
class Lexicon private constructor(val root: Lemma) {

    class Lemma(val name: String, val parent: Lemma?) {
        val own = LinkedHashMap<String, Lemma>()
        val types = ArrayList<String>()
        var synonym: String? = null
        val path: String get() = if (parent == null) name else "${parent.path}.$name"
        override fun toString() = path
    }

    /** The lemma at a dotted [path] from the root, following synonyms and inherited children; null if there is none. */
    fun find(path: String): Lemma? {
        val parts = path.split('.')
        if (parts.first() != root.name) return null
        var lemma = root
        for (part in parts.drop(1)) lemma = children(lemma)[part] ?: return null
        return lemma
    }

    /** What [lemma] stands for: itself, or what it is another name for. */
    fun resolve(lemma: Lemma, seen: Set<Lemma> = emptySet()): Lemma {
        val target = lemma.synonym ?: return lemma
        check(lemma !in seen) { "Synonyms go round in a circle at ${lemma.path}" }
        return resolve(find(target) ?: error("${lemma.path} = $target, which isn't in the lexicon"), seen + lemma)
    }

    /** The lemmas [lemma] is a kind of, directly. */
    fun types(lemma: Lemma): List<Lemma> = resolve(lemma).types.map { find(it) ?: error("${lemma.path} + $it, which isn't in the lexicon") }

    /** Whether [lemma] is, or is a kind of, [type], however indirectly. */
    fun isA(lemma: Lemma, type: Lemma, seen: MutableSet<Lemma> = HashSet()): Boolean {
        val l = resolve(lemma)
        if (l == type) return true
        if (!seen.add(l)) return false
        return types(l).any { isA(it, type, seen) }
    }

    /** [lemma]'s children: its own, and those of every lemma it is a kind of. */
    fun children(lemma: Lemma, seen: MutableSet<Lemma> = HashSet()): Map<String, Lemma> {
        val l = resolve(lemma)
        if (!seen.add(l)) return emptyMap()
        val all = LinkedHashMap<String, Lemma>()
        for (type in types(l)) all.putAll(children(type, seen))
        all.putAll(l.own)
        return all
    }

    companion object {
        fun parse(text: String): Lexicon {
            var root: Lemma? = null
            val open = ArrayList<Lemma>() // the lemma open at each depth
            text.lines().forEachIndexed { i, raw ->
                if (raw.isBlank()) return@forEachIndexed
                val depth = raw.takeWhile { it == '\t' }.length
                val line = raw.trim()
                fun fail(why: String): Nothing = error("Line ${i + 1}: $why: $raw")
                when {
                    line.startsWith("+ ") || line.startsWith("= ") -> {
                        val lemma = open.getOrNull(depth) ?: fail("nothing to attach this to")
                        if (line[0] == '+') lemma.types += line.drop(2).trim() else lemma.synonym = line.drop(2).trim()
                    }
                    line.endsWith(":") -> {
                        val name = line.dropLast(1)
                        if (!name.matches(Regex("[A-Za-z][A-Za-z0-9_]*"))) fail("not a lemma name")
                        val lemma = if (depth == 0) {
                            if (root != null) fail("a second root")
                            Lemma(name, null).also { root = it }
                        } else {
                            val parent = open.getOrNull(depth - 1) ?: fail("indented too far")
                            Lemma(name, parent).also { parent.own[name] = it }
                        }
                        while (open.size > depth) open.removeAt(open.size - 1)
                        open += lemma
                    }
                    else -> fail("neither a lemma, a + nor a =")
                }
            }
            return Lexicon(root ?: error("An empty lexicon"))
        }
    }
}
