package com.jarvis.jaiview.donnees

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/** Une chose que l'assistant retient sur toi. */
data class Souvenir(val id: String, val texte: String, val tMs: Long)

data class Projet(val id: String, val nom: String, val creeMs: Long)

enum class Auteur { TOI, IA }

data class Message(val auteur: Auteur, val texte: String, val voix: Boolean, val tMs: Long)

data class Conversation(
    val id: String,
    val titre: String,
    val poste: String,
    val projet: String?,
    val messages: List<Message>,
    /** Canal du panneau (« anomalies » ou « bugs »), null pour une conversation ordinaire. */
    val canal: String? = null
)

/**
 * Le dépôt local de JARVIS : projets, conversations, avis. Un seul fichier JSON dans le
 * stockage privé de l'app, réécrit d'un bloc (fichier temporaire puis renommage) pour ne
 * jamais laisser un fichier à moitié écrit.
 *
 * PATCH_CHANTIER : les projets vivront dans OSS (ajout seulement, versionnés) quand le cloud
 * sera relié. Ici, ils restent sur le téléphone. Rien ne sort.
 *
 * Tout ce qui est relu est validé ; une entrée hors forme est ignorée, jamais devinée.
 */
class Depot private constructor(private val fichier: File, private val partieMax: Int, private val totalMax: Int) {

    private val projets = ArrayList<Projet>()
    private val conversations = ArrayList<Conversation>()
    private val avis = JSONArray()
    private val souvenirs = ArrayList<Souvenir>()

    init { charger() }

    @Synchronized fun projets(): List<Projet> = projets.toList()

    @Synchronized fun conversation(id: String): Conversation? = conversations.firstOrNull { it.id == id }

    /** Conversations d'un poste hors projets, la plus récente d'abord. */
    @Synchronized fun conversationsDuPoste(poste: String): List<Conversation> =
        conversations.filter { it.poste == poste && it.projet == null && it.canal == null }.sortedByDescending { dernier(it) }

    /** Conversations d'un canal du panneau (Anomalies, Bugs / Support client), la plus récente d'abord. */
    @Synchronized fun conversationsDuCanal(canal: String): List<Conversation> =
        conversations.filter { it.canal == canal }.sortedByDescending { dernier(it) }

    @Synchronized fun conversationDuProjet(projet: String): Conversation? =
        conversations.firstOrNull { it.projet == projet }

    private fun dernier(c: Conversation): Long = c.messages.lastOrNull()?.tMs ?: 0L

    /** Crée un projet et sa conversation. Rend null si le nom est vide ou trop long. */
    @Synchronized fun creerProjet(nom: String, posteDefaut: String, maintenantMs: Long): Projet? {
        val n = nettoyer(nom, NOM_MAX) ?: return null
        val p = Projet(nouvelId(), n, maintenantMs)
        projets += p
        conversations += Conversation(nouvelId(), n, posteDefaut, p.id, emptyList())
        ecrire()
        return p
    }

    /** Retire un ancien projet local et sa conversation (27 nov. 2026). Rend faux si le projet n'existe pas. */
    @Synchronized fun supprimerProjet(id: String): Boolean {
        val avant = projets.size
        projets.removeAll { it.id == id }
        conversations.removeAll { it.projet == id }
        if (projets.size == avant) return false
        ecrire()
        return true
    }

    @Synchronized fun nouvelleConversation(poste: String, titre: String, canal: String? = null): Conversation {
        val c = Conversation(nouvelId(), nettoyer(titre, NOM_MAX) ?: "…", poste, null, emptyList(),
            canal?.takeIf { it in CANAUX })
        conversations += c
        ecrire()
        return c
    }

    /** Ajoute un message ; la première question donne son titre à une conversation sans projet. */
    @Synchronized fun ajouter(conversationId: String, m: Message, titreSiNouveau: String?): Conversation? {
        val i = conversations.indexOfFirst { it.id == conversationId }
        if (i < 0) return null
        // 0.18.0 : un long message est GARDÉ (découpé à l'écriture), plus jamais jeté au-delà de 20 000 caractères.
        val texte = nettoyer(m.texte, totalMax) ?: run {
            if (!m.texte.isBlank()) com.jarvis.jaiview.etat.EtatsJarvis.mesurer("depot", "non_garde")
            return conversations[i]
        }
        val c = conversations[i]
        val titre = if (c.messages.isEmpty() && c.projet == null && titreSiNouveau != null)
            nettoyer(titreSiNouveau, NOM_MAX) ?: c.titre else c.titre
        conversations[i] = c.copy(titre = titre, messages = c.messages + m.copy(texte = texte))
        ecrire()
        return conversations[i]
    }

    // ---- Mémoire : ce que l'assistant retient. Visible, modifiable, effaçable. ----------

    @Synchronized fun souvenirs(): List<Souvenir> = souvenirs.toList()

    @Synchronized fun ajouterSouvenir(texte: String, tMs: Long): Souvenir? {
        val t = nettoyer(texte, SOUVENIR_MAX) ?: return null
        val s = Souvenir(nouvelId(), t, tMs)
        souvenirs += s; ecrire(); return s
    }

    @Synchronized fun modifierSouvenir(id: String, texte: String): Boolean {
        val i = souvenirs.indexOfFirst { it.id == id }
        val t = nettoyer(texte, SOUVENIR_MAX)
        if (i < 0 || t == null) return false
        souvenirs[i] = souvenirs[i].copy(texte = t); ecrire(); return true
    }

    @Synchronized fun effacerSouvenir(id: String) {
        if (souvenirs.removeAll { it.id == id }) ecrire()
    }

    @Synchronized fun effacerTousLesSouvenirs() {
        souvenirs.clear(); ecrire()
    }

    /** Avis « mauvaise réponse » : gardé ici seulement. Rien n'est envoyé. */
    @Synchronized fun garderAvis(conversationId: String, raison: String, precision: String, tMs: Long) {
        avis.put(JSONObject().put("conversation", conversationId).put("raison", raison)
            .put("precision", nettoyer(precision, TEXTE_MAX) ?: "").put("t", tMs))
        ecrire()
    }

    private fun nouvelId() = UUID.randomUUID().toString()

    /** Vrai si le fichier n'a pas pu être mis de côté : on n'écrit plus par-dessus (rien n'est jamais écrasé). */
    @Volatile private var lectureSeule = false
    /** Entrées écartées au chargement : une copie du fichier est gardée avant la première réécriture. */
    private var ecartees = 0

    private fun charger() {
        val o = try {
            if (!fichier.exists()) return
            JSONObject(fichier.readText(Charsets.UTF_8))
        } catch (e: Exception) {
            // 0.18.0 : fichier illisible = MIS DE CÔTÉ (jamais remplacé par du vide), état rouge.
            mettreDeCote("illisible")
            com.jarvis.jaiview.etat.EtatsJarvis.mesurer("depot", "illisible")
            return
        }
        o.optJSONArray("projets")?.let { t ->
            for (i in 0 until t.length()) {
                val p = t.optJSONObject(i) ?: continue
                val id = p.optString("id"); val nom = nettoyer(p.optString("nom"), NOM_MAX)
                if (ID.matches(id) && nom != null) projets += Projet(id, nom, p.optLong("cree"))
            }
        }
        o.optJSONArray("conversations")?.let { t ->
            for (i in 0 until t.length()) {
                val c = t.optJSONObject(i) ?: continue
                val id = c.optString("id"); val poste = c.optString("poste")
                val titre = nettoyer(c.optString("titre"), NOM_MAX) ?: run { ecartees++; null } ?: continue
                if (!ID.matches(id) || !POSTE.matches(poste)) { ecartees++; continue }
                val projet = c.optString("projet", "").takeIf { ID.matches(it) }
                val messages = ArrayList<Message>()
                c.optJSONArray("messages")?.let { mt ->
                    for (j in 0 until mt.length()) {
                        val m = mt.optJSONObject(j) ?: continue
                        val auteur = Auteur.values().firstOrNull { it.name == m.optString("auteur") } ?: continue
                        val texte = lireTexte(m) ?: run { ecartees++; null } ?: continue
                        messages += Message(auteur, texte, m.optBoolean("voix"), m.optLong("t"))
                    }
                }
                conversations += Conversation(id, titre, poste, projet, messages,
                    c.optString("canal", "").takeIf { it in CANAUX })
            }
        }
        o.optJSONArray("souvenirs")?.let { t ->
            for (i in 0 until t.length()) {
                val s = t.optJSONObject(i) ?: continue
                val id = s.optString("id"); val texte = nettoyer(s.optString("texte"), SOUVENIR_MAX)
                if (ID.matches(id) && texte != null) souvenirs += Souvenir(id, texte, s.optLong("t"))
            }
        }
        o.optJSONArray("avis")?.let { t -> for (i in 0 until t.length()) t.optJSONObject(i)?.let { avis.put(it) } }
    }

    /** Texte d'un message relu : « texte » puis, s'il a été découpé, « suite » (parties validées une à une). */
    private fun lireTexte(m: JSONObject): String? {
        val premiere = m.optString("texte")
        val suite = m.optJSONArray("suite") ?: return nettoyer(premiere, totalMax)
        val parties = ArrayList<String>().apply { add(premiere) }
        for (k in 0 until suite.length()) parties += suite.optString(k)
        if (!parties.all { com.jarvis.jaiview.etat.Decoupe.partieValide(it, partieMax) }) return null
        return com.jarvis.jaiview.etat.Decoupe.recoller(parties).takeIf { it.length <= totalMax }
    }

    /** Copie du fichier tel quel, à côté (depot.<pourquoi>-<ms>.json) ; jamais un effacement. */
    private fun mettreDeCote(pourquoi: String): Boolean = try {
        val cible = File(fichier.parentFile, "depot.$pourquoi-${System.currentTimeMillis()}.json")
        if (pourquoi == "illisible") {
            if (!fichier.renameTo(cible)) fichier.copyTo(cible, overwrite = false)   // la copie suffit : l'original peut être réécrit
        } else fichier.copyTo(cible, overwrite = false)
        true
    } catch (_: Exception) { lectureSeule = true; false }

    private fun ecrire() {
        if (lectureSeule) { com.jarvis.jaiview.etat.EtatsJarvis.mesurer("depot", "non_garde"); return }
        if (ecartees > 0) { if (!mettreDeCote("avant-ecriture")) { com.jarvis.jaiview.etat.EtatsJarvis.mesurer("depot", "non_garde"); return }; ecartees = 0 }
        val o = JSONObject().put("schema", "jarvis-depot/1")
        o.put("projets", JSONArray().apply {
            projets.forEach { put(JSONObject().put("id", it.id).put("nom", it.nom).put("cree", it.creeMs)) }
        })
        o.put("conversations", JSONArray().apply {
            conversations.forEach { c ->
                put(JSONObject().put("id", c.id).put("titre", c.titre).put("poste", c.poste)
                    .put("projet", c.projet ?: "")
                    .put("canal", c.canal ?: "")
                    .put("messages", JSONArray().apply {
                        c.messages.forEach { m ->
                            val parties = com.jarvis.jaiview.etat.Decoupe.couper(m.texte, partieMax)
                            put(JSONObject().put("auteur", m.auteur.name).put("texte", parties[0])
                                .put("voix", m.voix).put("t", m.tMs).apply {
                                    if (parties.size > 1) put("suite", JSONArray().apply { parties.drop(1).forEach { put(it) } })
                                })
                        }
                    }))
            }
        })
        o.put("avis", avis)
        o.put("souvenirs", JSONArray().apply {
            souvenirs.forEach { put(JSONObject().put("id", it.id).put("texte", it.texte).put("t", it.tMs)) }
        })
        // 0.18.0 : écrit à côté, forcé sur le disque, puis remplacé d'un coup (jamais « effacer puis renommer »).
        // Disque plein ou erreur : l'ancien fichier reste entier, l'état passe rouge, l'app ne plante pas.
        try {
            val tmp = File(fichier.parentFile, fichier.name + ".tmp")
            java.io.FileOutputStream(tmp).use { f -> f.write(o.toString().toByteArray(Charsets.UTF_8)); f.fd.sync() }
            java.nio.file.Files.move(tmp.toPath(), fichier.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE)
            com.jarvis.jaiview.etat.EtatsJarvis.mesurer("ecriture", "ok")
        } catch (e: Exception) {
            com.jarvis.jaiview.etat.EtatsJarvis.mesurer("depot", "non_garde")
            com.jarvis.jaiview.etat.EtatsJarvis.mesurer("ecriture", "impossible")
        }
    }

    companion object {
        private val ID = Regex("^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$")
        private val POSTE = Regex("^[a-z0-9][a-z0-9.\\-]{0,63}$")
        const val NOM_MAX = 80
        const val SOUVENIR_MAX = 500
        const val CANAL_ANOMALIES = "anomalies"
        const val CANAL_BUGS = "bugs"
        private val CANAUX = setOf(CANAL_ANOMALIES, CANAL_BUGS)
        const val TEXTE_MAX = 20_000

        /** Enlève les caractères de contrôle et les espaces autour ; vide ou trop long = refusé. */
        fun nettoyer(s: String?, max: Int): String? {
            val t = s?.filter { it == '\n' || !it.isISOControl() }?.trim() ?: return null
            return if (t.isEmpty() || t.length > max) null else t
        }

        @Volatile private var instance: Depot? = null
        fun de(context: Context): Depot = instance ?: synchronized(this) {
            instance ?: run {
                // 0.18.0 : tailles lues au catalogue des états (découpe des longs messages) ; sans lui, l'ancienne borne.
                val cat = com.jarvis.jaiview.etat.EtatsJarvis.cat
                Depot(File(context.applicationContext.filesDir, "depot.json"), cat?.messagePartieMax ?: TEXTE_MAX, cat?.messageTotalMax ?: TEXTE_MAX)
            }.also { instance = it }
        }
    }
}
