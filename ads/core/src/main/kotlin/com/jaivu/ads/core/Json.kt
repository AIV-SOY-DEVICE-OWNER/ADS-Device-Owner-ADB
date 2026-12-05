package com.jaivu.ads.core

/**
 * JSON minimal, ordonné, déterministe — ZÉRO dépendance.
 *
 * Pourquoi pas org.json ? `org.json` n'existe pas hors Android (donc invisible pour le
 * module `:core` vérifiable) et ne garantit pas l'ordre des clés. Ici l'ordre d'insertion
 * est conservé : deux exécutions produisent exactement le même texte, ce qui rend une
 * empreinte ou un test reproductible.
 *
 * Portée volontairement réduite : objets, tableaux, chaînes, entiers 64 bits, booléens,
 * null. Pas de flottants : aucun champ du contrat n'en a besoin (une durée est en
 * millisecondes entières, une version est du texte).
 */
sealed class JsonValue {
    /** Rendu compact. Aucun espace superflu. */
    abstract fun render(): String

    override fun toString(): String = render()

    /** Raccourci : la valeur est-elle un objet ? */
    fun asObjectOrNull(): JsonObj? = this as? JsonObj
}

object JsonNull : JsonValue() {
    override fun render(): String = "null"
}

data class JsonBool(val value: Boolean) : JsonValue() {
    override fun render(): String = if (value) "true" else "false"
}

data class JsonNum(val value: Long) : JsonValue() {
    override fun render(): String = value.toString()
}

data class JsonStr(val value: String) : JsonValue() {
    override fun render(): String = Json.quote(value)
}

class JsonArr : JsonValue() {
    private val liste = ArrayList<JsonValue>()

    fun add(value: JsonValue): JsonArr {
        liste.add(value)
        return this
    }

    fun add(value: String): JsonArr = add(JsonStr(value))
    fun add(value: Long): JsonArr = add(JsonNum(value))
    fun add(value: Int): JsonArr = add(JsonNum(value.toLong()))
    fun add(value: Boolean): JsonArr = add(JsonBool(value))
    fun add(value: JsonArr): JsonArr = add(value as JsonValue)
    fun add(value: JsonObj): JsonArr = add(value as JsonValue)

    fun size(): Int = liste.size
    fun isEmpty(): Boolean = liste.isEmpty()

    /** Lecture ordonnée (tests, diagnostics). Copie défensive. */
    val items: List<JsonValue> get() = ArrayList(liste)

    fun toList(): List<JsonValue> = items

    /** Accès typé pratique pour les tests et les lecteurs de réponse. */
    fun stringAt(index: Int): String? = (liste.getOrNull(index) as? JsonStr)?.value
    fun objAt(index: Int): JsonObj? = (liste.getOrNull(index) as? JsonObj)
    fun valueAt(index: Int): JsonValue? = liste.getOrNull(index)

    /** Copie : permet de construire un tableau à partir d'une liste existante. */
    fun copyFrom(values: Collection<String>): JsonArr {
        values.forEach { add(it) }
        return this
    }

    override fun render(): String = liste.joinToString(",", "[", "]") { it.render() }
}

class JsonObj : JsonValue() {
    private val entries = LinkedHashMap<String, JsonValue>()

    fun put(key: String, value: JsonValue): JsonObj {
        entries[key] = value
        return this
    }

    fun put(key: String, value: String?): JsonObj {
        entries[key] = if (value == null) JsonNull else JsonStr(value)
        return this
    }

    fun put(key: String, value: Long?): JsonObj {
        entries[key] = if (value == null) JsonNull else JsonNum(value)
        return this
    }

    fun put(key: String, value: Int?): JsonObj = put(key, value?.toLong())

    fun put(key: String, value: Boolean): JsonObj {
        entries[key] = JsonBool(value)
        return this
    }

    fun putStringList(key: String, values: Collection<String>): JsonObj {
        entries[key] = Json.strings(values)
        return this
    }

    fun get(key: String): JsonValue? = entries[key]

    fun str(key: String): String? = (entries[key] as? JsonStr)?.value

    /** Alias de lecture : certains appelants écrivent `string(...)`. */
    fun string(key: String): String? = str(key)

    fun num(key: String): Long? = (entries[key] as? JsonNum)?.value

    fun long(key: String): Long? = num(key)

    fun bool(key: String): Boolean? = (entries[key] as? JsonBool)?.value

    fun obj(key: String): JsonObj? = entries[key] as? JsonObj

    fun arr(key: String): JsonArr? = entries[key] as? JsonArr

    fun array(key: String): JsonArr? = arr(key)

    fun keys(): Set<String> = entries.keys

    fun size(): Int = entries.size

    /** Copie superficielle : enrichir un document sans muter l'original. */
    fun copyShallow(): JsonObj {
        val out = JsonObj()
        entries.forEach { (k, v) -> out.put(k, v) }
        return out
    }

    override fun render(): String =
        entries.entries.joinToString(",", "{", "}") { (k, v) -> Json.quote(k) + ":" + v.render() }
}

/** Constructeur d'objet : `json { put("a", 1) }`. */
fun json(block: JsonObj.() -> Unit): JsonObj {
    val out = JsonObj()
    out.block()
    return out
}

object Json {

    fun num(value: Long): JsonNum = JsonNum(value)
    fun num(value: Int): JsonNum = JsonNum(value.toLong())
    fun string(value: String): JsonStr = JsonStr(value)

    fun obj(vararg pairs: Pair<String, JsonValue>): JsonObj {
        val out = JsonObj()
        pairs.forEach { (k, v) -> out.put(k, v) }
        return out
    }

    fun arr(values: Collection<JsonValue>): JsonArr {
        val out = JsonArr()
        values.forEach { out.add(it) }
        return out
    }

    fun strings(values: Collection<String>): JsonArr {
        val out = JsonArr()
        values.forEach { out.add(JsonStr(it)) }
        return out
    }

    /** Échappement conforme à la RFC 8259 (guillemets, barre oblique inverse, contrôles). */
    fun quote(raw: String): String {
        val sb = StringBuilder(raw.length + 2)
        sb.append('"')
        for (c in raw) {
            when (c) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                '\b' -> sb.append("\\b")
                '\u000C' -> sb.append("\\f")
                else ->
                    if (c < ' ') sb.append("\\u").append(c.code.toString(16).padStart(4, '0'))
                    else sb.append(c)
            }
        }
        sb.append('"')
        return sb.toString()
    }

    /**
     * Analyse un texte JSON. Renvoie **null** si le texte est invalide : l'appelant décide
     * (un accusé de réception illisible vaut un refus, jamais un effacement).
     * Utiliser [parseStrict] quand une erreur doit être signalée par une exception.
     */
    fun parse(text: String): JsonValue? = try {
        Parser(text).parseDocument()
    } catch (_: Exception) {
        null
    }

    /** Variante stricte : lève IllegalArgumentException avec un motif sans la donnée. */
    fun parseStrict(text: String): JsonValue =
        try {
            Parser(text).parseDocument()
        } catch (t: Exception) {
            throw IllegalArgumentException("JSON invalide (${t::class.simpleName})")
        }

    fun parseObject(text: String): JsonObj? = parse(text) as? JsonObj

    private class Parser(private val src: String) {
        private var pos = 0

        fun parseDocument(): JsonValue {
            skipWhitespace()
            val value = parseValue()
            skipWhitespace()
            if (pos != src.length) throw IllegalStateException("données après la fin")
            return value
        }

        private fun parseValue(): JsonValue {
            skipWhitespace()
            if (pos >= src.length) throw IllegalStateException("fin de texte inattendue")
            return when (val c = src[pos]) {
                '{' -> parseObject()
                '[' -> parseArray()
                '"' -> JsonStr(parseString())
                't' -> literal("true", JsonBool(true))
                'f' -> literal("false", JsonBool(false))
                'n' -> literal("null", JsonNull)
                else -> {
                    if (c == '-' || c in '0'..'9') parseNumber()
                    else throw IllegalStateException("caractère inattendu")
                }
            }
        }

        private fun literal(word: String, value: JsonValue): JsonValue {
            if (!src.startsWith(word, pos)) throw IllegalStateException("littéral invalide")
            pos += word.length
            return value
        }

        private fun parseNumber(): JsonNum {
            val start = pos
            if (pos < src.length && src[pos] == '-') pos++
            while (pos < src.length && src[pos] in '0'..'9') pos++
            if (start == pos) throw IllegalStateException("nombre invalide")
            val text = src.substring(start, pos)
            if (text == "-") throw IllegalStateException("nombre invalide")
            // Un point ou un exposant signale un flottant : refusé (hors contrat).
            if (pos < src.length && (src[pos] == '.' || src[pos] == 'e' || src[pos] == 'E')) {
                throw IllegalStateException("flottant hors contrat")
            }
            return JsonNum(text.toLongOrNull() ?: throw IllegalStateException("nombre trop grand"))
        }

        private fun parseString(): String {
            if (src[pos] != '"') throw IllegalStateException("chaîne attendue")
            pos++
            val sb = StringBuilder()
            while (true) {
                if (pos >= src.length) throw IllegalStateException("chaîne non terminée")
                val c = src[pos++]
                when (c) {
                    '"' -> return sb.toString()
                    '\\' -> {
                        if (pos >= src.length) throw IllegalStateException("échappement invalide")
                        when (val e = src[pos++]) {
                            '"' -> sb.append('"')
                            '\\' -> sb.append('\\')
                            '/' -> sb.append('/')
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                if (pos + 4 > src.length) {
                                    throw IllegalStateException("unicode invalide")
                                }
                                sb.append(src.substring(pos, pos + 4).toInt(16).toChar())
                                pos += 4
                            }
                            else -> throw IllegalStateException("échappement invalide")
                        }
                    }
                    else -> sb.append(c)
                }
            }
        }

        private fun parseArray(): JsonArr {
            expect('[')
            val out = JsonArr()
            skipWhitespace()
            if (peek() == ']') {
                pos++
                return out
            }
            while (true) {
                out.add(parseValue())
                skipWhitespace()
                when (peek()) {
                    ',' -> {
                        pos++
                        skipWhitespace()
                    }
                    ']' -> {
                        pos++
                        return out
                    }
                    else -> throw IllegalStateException(", ou ] attendu")
                }
            }
        }

        private fun parseObject(): JsonObj {
            expect('{')
            val out = JsonObj()
            skipWhitespace()
            if (peek() == '}') {
                pos++
                return out
            }
            while (true) {
                skipWhitespace()
                val key = parseString()
                skipWhitespace()
                expect(':')
                out.put(key, parseValue())
                skipWhitespace()
                when (peek()) {
                    ',' -> {
                        pos++
                        skipWhitespace()
                    }
                    '}' -> {
                        pos++
                        return out
                    }
                    else -> throw IllegalStateException(", ou } attendu")
                }
            }
        }

        private fun peek(): Char? = if (pos < src.length) src[pos] else null

        private fun expect(c: Char) {
            if (pos >= src.length || src[pos] != c) throw IllegalStateException("$c attendu")
            pos++
        }

        private fun skipWhitespace() {
            while (pos < src.length && src[pos].isWhitespace()) pos++
        }
    }
}