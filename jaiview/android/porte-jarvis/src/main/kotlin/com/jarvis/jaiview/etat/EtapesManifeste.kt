package com.jarvis.jaiview.etat

import java.text.Normalizer

/**
 * 27 nov. 2026 (décision d'Erick, 4 réponses) : le manifeste COCHÉ crée les étapes du projet.
 *  - Forme : une section « ## ÉTAPES » ; une ligne par étape : « ID. Titre — attitrée à qui ».
 *    L'ID (lettres et chiffres, ex. « M1 », « T1-T2-T4 ») ne change jamais : une nouvelle version du manifeste
 *    garde les étapes déjà cochées au lieu de les recréer. L'étape de la porte porte « ID. Titre » comme titre.
 *  - Une ligne qui finit par « [RETIRÉE] » : l'étape reste (trace gardée) mais ne compte plus.
 *  - Le pourcentage compte seulement les étapes du manifeste coché (non retirées).
 * Kotlin pur (pas d'Android) : épreuves dans porte-jarvis/verif.sh.
 */
object EtapesManifeste {
    const val TITRE_MAX = 200      // = projetEtapeMax de la porte
    const val ETAPES_MAX = 500     // = projetEtapesMax de la porte

    data class Ligne(val id: String, val titre: String, val attitre: String, val retiree: Boolean) {
        /** Titre tel qu'il est écrit dans l'étape de la porte : « ID. Titre ». */
        val titreComplet: String get() = "$id. $titre"
    }

    /** Dans le manifeste coché, retirée, ou absente (étape ajoutée à la main : ne compte pas). */
    enum class Place { DANS, RETIREE, HORS }

    data class Compte(val faites: Int, val total: Int)

    private const val ID = "[A-Za-z][A-Za-z0-9]{0,5}(?:-[A-Za-z][A-Za-z0-9]{0,5})*"
    private val DEBUT = Regex("^($ID)\\.\\s+(.+)$")
    private val ID_DU_TITRE = Regex("^($ID)\\.\\s")
    private val PUCE = Regex("^\\s*(?:[-*•]\\s+)?(?:\\[[ xX]]\\s+)?")
    private val RETIREE = Regex("\\s*\\[\\s*RETIR[éÉeE]{1,2}\\s*]\\s*$", RegexOption.IGNORE_CASE)
    private val ATTITREE = Regex("\\s+[—–-]+\\s+attitr[éÉeE]{1,2}\\s+à\\s+([A-Za-z0-9_.-]{1,40})\\s*$", RegexOption.IGNORE_CASE)
    private val SECTION = Regex("^(?:\\d+[.)]?\\s*)?ETAPES?\\s*(?:[(:—–-].*)?$")

    private fun sansAccents(s: String): String = Normalizer.normalize(s, Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")

    private fun estSectionEtapes(ligne: String): Boolean {
        val t = ligne.trim()
        if (!t.startsWith("#")) return false
        return SECTION.matches(sansAccents(t.trimStart('#').trim()).uppercase())
    }

    /** Les étapes écrites dans la première section « ÉTAPES » du texte d'un manifeste. Vide = pas de section. */
    fun lire(texte: String): List<Ligne> {
        val sortie = ArrayList<Ligne>()
        val vus = HashSet<String>()
        var dedans = false
        for (brut in texte.lineSequence()) {
            val l = brut.trimEnd()
            if (!dedans) { if (estSectionEtapes(l)) dedans = true; continue }
            if (l.trimStart().startsWith("#")) break
            val m = DEBUT.find(l.replace(PUCE, "").trim()) ?: continue
            val id = m.groupValues[1]
            var reste = m.groupValues[2].trim()
            var retiree = false
            var qui = ""
            repeat(2) {
                RETIREE.find(reste)?.let { retiree = true; reste = reste.removeRange(it.range).trim() }
                ATTITREE.find(reste)?.let { qui = it.groupValues[1]; reste = reste.removeRange(it.range).trim() }
            }
            reste = reste.filter { !Character.isISOControl(it) }.trim()
            if (reste.isEmpty() || !vus.add(id.uppercase())) continue
            sortie += Ligne(id, reste.take(TITRE_MAX - id.length - 2).trim(), qui, retiree)
            if (sortie.size >= ETAPES_MAX) break
        }
        return sortie
    }

    /** L'identifiant écrit au début du titre d'une étape de la porte (« M1. Cocher… » → « M1 »), ou null. */
    fun idDuTitre(titre: String): String? = ID_DU_TITRE.find(titre)?.groupValues?.get(1)

    private fun memeId(a: String, b: String) = a.equals(b, ignoreCase = true)

    /** Les étapes du manifeste (non retirées) qui n'existent pas encore dans la porte : à créer. */
    fun manquantes(lignes: List<Ligne>, titresExistants: List<String>): List<Ligne> {
        val ids = titresExistants.mapNotNull { idDuTitre(it) }
        return lignes.filter { !it.retiree && ids.none { x -> memeId(x, it.id) } }
    }

    /** Où se place une étape de la porte par rapport au manifeste coché. */
    fun place(lignes: List<Ligne>, titre: String): Place {
        val id = idDuTitre(titre) ?: return Place.HORS
        val l = lignes.firstOrNull { memeId(it.id, id) } ?: return Place.HORS
        return if (l.retiree) Place.RETIREE else Place.DANS
    }

    /**
     * Faites / total, comptés sur les étapes du manifeste coché seulement (une étape du manifeste pas encore créée compte
     * comme non faite). null si le manifeste n'a pas de section d'étapes : l'appelant compte alors toutes les étapes.
     * `etapes` = (titre, fait) des étapes de la porte.
     */
    fun compter(lignes: List<Ligne>, etapes: List<Pair<String, Boolean>>): Compte? {
        if (lignes.isEmpty()) return null
        val actives = lignes.filter { !it.retiree }
        val faites = actives.count { l -> etapes.any { (t, fait) -> fait && idDuTitre(t)?.let { memeId(it, l.id) } == true } }
        return Compte(faites, actives.size)
    }
}
