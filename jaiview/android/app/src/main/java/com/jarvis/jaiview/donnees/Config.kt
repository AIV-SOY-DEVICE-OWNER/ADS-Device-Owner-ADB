package com.jarvis.jaiview.donnees

import android.content.Context
import org.json.JSONObject

/** Un poste du cloud (Jarvis, les 2 chefs, les 4 postes). Nom lu dans la config, jamais en dur. */
data class Poste(val id: String, val nom: String)

/**
 * Lecture stricte de assets/config.json. Aucune clé, aucune adresse : seulement des noms.
 * Une valeur hors forme est rejetée ; si la config entière est illisible, on garde une
 * config vide (aucun poste, aucun paquet) plutôt que d'inventer des valeurs.
 */
class Config private constructor(
    val modele: String?,
    val posteDefaut: String,
    val postes: List<Poste>,
    val paquetsAiv: List<String>,
    val paquetsAds: List<String>,
    val paquetsNavigateur: List<String> = emptyList(),
    /** JV9 : le Terminal (série jarvis seulement ; vide chez les clients). */
    val paquetsTerminal: List<String> = emptyList()
) {
    fun poste(id: String): Poste? = postes.firstOrNull { it.id == id }

    /** Les postes autres que celui par défaut (les 6 du menu « Agent »). */
    fun autresPostes(): List<Poste> = postes.filter { it.id != posteDefaut }

    companion object {
        private val ID = Regex("^[a-z0-9][a-z0-9.\\-]{0,63}$")
        private val PAQUET = Regex("^[a-z][a-z0-9_]*(\\.[a-z][a-z0-9_]*)+$")
        private const val NOM_MAX = 40

        @Volatile private var instance: Config? = null

        fun de(context: Context): Config = instance ?: synchronized(this) {
            instance ?: lire(context.applicationContext).also { instance = it }
        }

        private fun lire(context: Context): Config = try {
            val texte = context.assets.open("config.json").bufferedReader(Charsets.UTF_8).use { it.readText() }
            analyser(JSONObject(texte))
        } catch (_: Exception) {
            Config(null, "jarvis", emptyList(), emptyList(), emptyList())
        }

        private fun analyser(o: JSONObject): Config {
            val modele = o.optString("modele_assistant", "").takeIf { ID.matches(it) }
            val postes = ArrayList<Poste>()
            val tableau = o.optJSONArray("postes")
            if (tableau != null) for (i in 0 until tableau.length()) {
                val p = tableau.optJSONObject(i) ?: continue
                val id = p.optString("id", "")
                val nom = p.optString("nom", "").trim()
                if (ID.matches(id) && nom.isNotEmpty() && nom.length <= NOM_MAX && postes.none { it.id == id }) {
                    postes += Poste(id, nom)
                }
            }
            val defaut = o.optString("poste_defaut", "").takeIf { d -> postes.any { it.id == d } }
                ?: postes.firstOrNull()?.id ?: "jarvis"
            val apps = o.optJSONObject("apps")
            fun paquets(cle: String): List<String> {
                val t = apps?.optJSONArray(cle) ?: return emptyList()
                return (0 until t.length()).map { t.optString(it, "") }.filter { PAQUET.matches(it) }
            }
            return Config(modele, defaut, postes, paquets("aiv"), paquets("ads"), paquets("navigateur"), paquets("terminal"))
        }
    }
}
