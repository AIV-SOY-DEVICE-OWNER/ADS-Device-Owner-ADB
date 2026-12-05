// Mini org.json d'épreuve (objets plats + tableaux), assez pour RelaisSegment. Jamais livré.
package org.json
class JSONArray { val l = ArrayList<Any?>(); fun put(v: Any?): JSONArray { l.add(v); return this }
    override fun toString() = l.joinToString(",", "[", "]") { JSONObject.enc(it) } }
class JSONObject() {
    val m = LinkedHashMap<String, Any?>()
    constructor(s: String) : this() {
        val t = s.trim().removePrefix("{").removeSuffix("}")
        Regex("\"([^\"]+)\"\\s*:\\s*(\"([^\"]*)\"|-?[0-9]+|true|false|null)").findAll(t).forEach { r ->
            val v = r.groupValues[2]
            m[r.groupValues[1]] = when { v.startsWith("\"") -> r.groupValues[3]; v == "true" -> true; v == "false" -> false; v == "null" -> null; else -> v.toLong() }
        }
    }
    fun put(k: String, v: Any?): JSONObject { m[k] = v; return this }
    fun optString(k: String) = m[k]?.toString() ?: ""
    fun optLong(k: String, d: Long) = (m[k] as? Number)?.toLong() ?: d
    override fun toString() = m.entries.joinToString(",", "{", "}") { "\"${it.key}\":" + enc(it.value) }
    companion object { fun enc(v: Any?): String = when (v) { null -> "null"; is String -> "\"" + v.replace("\\", "\\\\").replace("\"", "\\\"") + "\""; is Number, is Boolean -> v.toString(); else -> v.toString() } }
}
