package com.jarvis.jaiview.porte

import com.jaivu.porte.Identites
import com.jaivu.porte.Json

/**
 * JV5 (lot 0, manifeste Jarvis/Jaivu v1.2, 2 déc. 2026) — logique PURE (JVM, sans Android).
 * Quand un projet bouge (message, étape, étape cochée, fichier), l'avis dit SEULEMENT : quel projet, quel n° de message,
 * qui l'a écrit, et qui en est membre. Jamais le texte. Il est tiré de la RÉPONSE de la porte (acceptée), qui porte la fiche
 * du projet et le miroir de l'envoi : aucune lecture de plus. Plus aucun projet n'est créé pour les notifications.
 * ADS reçoit l'avis par la notification « suivi » de Jarvis et réveille chaque membre, sauf l'auteur (AD7).
 * L'avis est une DONNÉE, jamais un ordre.
 */
object AvisProjet {
    data class Avis(
        val projet: String, val n: Long, val auteur: String, val membres: List<String>, val titre: String,
        /** Le déclencheur : l'action (ecrire, etape, cocher, fichier), l'étape touchée et son attitré s'il est dit. */
        val action: String = "ecrire", val etape: String? = null, val attitre: String? = null,
    )

    /** Les actions qui font « bouger » un projet. Créer, changer les membres, fermer : non (rien à relire pour un membre). */
    val ACTIONS = setOf("ecrire", "etape", "cocher", "fichier")
    const val MEMBRES_MAX = 30
    private val HEX32 = Regex("^[0-9a-f]{32}$")

    /**
     * L'avis d'une réponse de la porte, ou null : réponse refusée, pas une écriture de projet, forme inattendue, ou projet
     * dont le titre est exclu ([titresExclus] : le suivi d'avant, les connecteurs). Les membres comprennent le créateur.
     */
    @Suppress("UNCHECKED_CAST")
    fun de(reponse: ByteArray, titresExclus: Collection<String>): Avis? = try {
        val r = Json.lire(Json.utf8(reponse), false, 12) as Map<String, Any?>
        if (r["acceptee"] != true) null else {
            val etat = r["etat"] as Map<String, Any?>
            val fiche = etat["projet"] as Map<String, Any?>
            val miroir = etat["miroir"] as Map<String, Any?>
            val envoi = miroir["envoi"] as Map<String, Any?>
            val corps = Json.lire(envoi["corps"] as String, false, 8) as Map<String, Any?>
            val projet = fiche["projet"] as String
            val n = miroir["n"] as Long
            val auteur = envoi["de"] as String
            val titre = fiche["titre"] as String
            val membres = ((fiche["membres"] as List<Any?>).map { it as String } + listOfNotNull(fiche["createur"] as? String))
                .distinct().take(MEMBRES_MAX)
            val action = corps["action"] as String
            when {
                action !in ACTIONS -> null
                action == "cocher" && corps["fait"] != true -> null
                miroir["projet"] != projet || !HEX32.matches(projet) || n <= 0 -> null
                !Identites.nomValide(auteur) || !membres.all(Identites::nomValide) -> null
                titre in titresExclus -> null
                else -> Avis(projet, n, auteur, membres, titre, action,
                    (corps["etape"] as? String)?.takeIf { HEX32.matches(it) }, (corps["attitre"] as? String)?.takeIf { it.isNotEmpty() && Identites.nomValide(it) })
            }
        }
    } catch (_: Exception) { null }

    // ------------------------------------------------------------ règles de réveil dans API Gateway (décision d'Erick, 2 déc.)
    /*
     * Qui réveiller n'est PAS décidé dans l'APK : Jarvis envoie le déclencheur sur la ligne, API Gateway répond selon ses
     * règles configurables (tous les membres, le prochain attitré, seulement claude-terminal…). Sans réponse à temps :
     * repli = tous les membres permis sauf l'auteur ([aAvertir]).
     *   Jarvis → site : {"v":1,"sorte":"declencheur","id":hex16,"projet":hex32,"n":int,"auteur":nom,"action":…,"membres":[…],"titre":…,
     *                    "etape":hex32|"" ,"attitre":nom|""}
     *   site → Jarvis : {"v":1,"sorte":"reveil","id":hex16,"pour":[noms]}   (« pour » ⊆ membres ; vide = personne)
     */
    const val SORTE_DECLENCHEUR = "declencheur"
    const val SORTE_REVEIL = "reveil"
    private val ID = Regex("^[0-9a-f]{16}$")

    fun trameDeclencheur(id: String, a: Avis): String {
        require(ID.matches(id))
        return Json.canonique(linkedMapOf<String, Any?>("v" to 1L, "sorte" to SORTE_DECLENCHEUR, "id" to id, "projet" to a.projet, "n" to a.n,
            "auteur" to a.auteur, "action" to a.action, "membres" to a.membres, "titre" to a.titre.take(200),
            "etape" to (a.etape ?: ""), "attitre" to (a.attitre ?: "")))
    }

    /** L'id d'une trame « reveil », ou null (pour la remettre à celui qui l'attend). */
    @Suppress("UNCHECKED_CAST")
    fun idReveil(texte: String): String? = try {
        (Json.lire(texte, false, 4) as Map<String, Any?>).takeIf { it["sorte"] == SORTE_REVEIL }?.get("id") as? String
    } catch (_: Exception) { null }

    /** La décision de la passerelle, ou null si hors forme ; jamais quelqu'un qui n'est pas membre du projet. */
    @Suppress("UNCHECKED_CAST")
    fun lireReveil(texte: String, id: String, a: Avis): List<String>? = try {
        val o = Json.lire(texte, false, 4) as Map<String, Any?>
        val pour = (o["pour"] as List<Any?>).map { it as String }
        if (o.keys != setOf("v", "sorte", "id", "pour") || o["v"] != 1L || o["sorte"] != SORTE_REVEIL || o["id"] != id) null
        else if (pour.size > MEMBRES_MAX || !pour.all { it in a.membres }) null
        else pour.distinct()
    } catch (_: Exception) { null }

    /** Repli (passerelle muette) : les membres à avertir, tous sauf l'auteur (sinon les sessions Claude se réveilleraient l'une l'autre sans fin). */
    fun aAvertir(a: Avis, avertissables: Collection<String>): List<String> = a.membres.filter { it != a.auteur && it in avertissables }
}
