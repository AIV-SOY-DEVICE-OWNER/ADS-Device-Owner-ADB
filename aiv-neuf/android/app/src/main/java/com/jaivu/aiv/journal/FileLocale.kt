// FileLocale.kt — la file d'envoi : un index en mémoire, des lignes chiffrées sur disque.
//
// POURQUOI DEUX REPRÉSENTATIONS
// Le journal (sur disque, chiffré) est la VÉRITÉ. La file (en mémoire) est un INDEX
// des lignes pas encore acquittées. On ne peut pas se contenter du disque : relire et
// déchiffrer 20 000 lignes à chaque passage coûterait de la batterie pour rien. On ne
// peut pas se contenter de la mémoire : un arrêt du processus perdrait les
// événements pas encore envoyés.
//
// Donc : on écrit sur disque d'abord ([JournalScelle]), on indexe ensuite, et
// l'accusé de la porte retire des DEUX (l'index et le disque). Un événement n'est
// jamais « dans la file » sans être sur le disque.
//
// LA BORNE EST DANS config.json
// `file_max_evenements` et `file_max_octets`. La politique (refuser puis jeter) est
// dans [PolitiqueFile], testée séparément. Ce fichier l'applique et tient les
// compteurs.
//
// CE QUE CETTE CLASSE N'EXPOSE PAS
// Le contenu des événements, sauf par [prochain] qui rend l'événement décodé au
// moment de l'envoyer. Aucun journal de log ne reçoit un événement : on ne peut pas
// « tracer pour déboguer » et oublier de retirer le traçage.
package com.jaivu.aiv.journal

import com.jaivu.aiv.coeur.CodecJournal
import com.jaivu.aiv.coeur.ConfigAiv
import com.jaivu.aiv.coeur.DecisionBornage
import com.jaivu.aiv.coeur.EvenementJournal
import com.jaivu.aiv.coeur.PolitiqueFile

/** Une entrée de la file : l'événement, son identifiant et sa place sur le disque. */
data class EntreeFile(
    val evenement: EvenementJournal,
    val segment: String,
    val decalage: Long,
    val octets: Long
)

/**
 * Une ligne de la mémoire tampon, pour l'écran Journal : un événement encore sur le
 * téléphone, en attente d'envoi ([envoye] faux) ou déjà confirmé par OSS et gardé
 * pendant la grâce ([envoye] vrai).
 */
data class LigneTampon(val evenement: EvenementJournal, val envoye: Boolean)

/** Bilan d'un ajout à la file. */
sealed class ResultatAjout {
    /** Ajouté. */
    object Ok : ResultatAjout()

    /** Refusé : la file a atteint son seuil (le fait est signalé, pas silencieux). */
    data class Refuse(val raison: String) : ResultatAjout()

    /** Écrit sur disque mais illisible à la relecture : anomalie du Keystore. */
    object Illisible : ResultatAjout()

    /** File pleine : écrit dans le débordement SQLite (25 nov.). Rien n'est perdu ; il remontera. */
    object Deborde : ResultatAjout()
}

/**
 * File d'envoi bornée.
 *
 * @param journal journal chiffré (la vérité sur disque)
 * @param config configuration validée (les bornes)
 */
// FT5 (3 déc.) : l'envoi tourne sur son propre fil (aiv-envoi) pendant que la boucle de collecte ajoute,
// remonte et fait le ménage. Les méthodes qui CHANGENT l'index ou la grâce sont @Synchronized sur la file
// (un seul verrou, jamais d'appel réseau ni de relecture du journal dessous). Les lectures d'un seul nombre
// (taille, enGrace, vide) restent sans verrou pour l'écran ; le chargement du démarrage reste comme avant.
class FileLocale(
    private val journal: JournalScelle,
    private val config: ConfigAiv,
    /** Fichier de la grâce d'effacement (null en épreuve : grâce en mémoire seulement). */
    private val fichierGrace: java.io.File? = null,
    /** Débordement durable (SQLite) quand la file est pleine — voir coeur/Debordement.kt. */
    private val debordement: com.jaivu.aiv.coeur.DepotDebordement? = null,
    /**
     * Réserve du téléphone (26 nov., lot 4) : reçoit la ligne d'un événement confirmé par le relais
     * quand il quitte la file d'envoi. Rend vrai si la ligne est sur le disque. Sans réserve
     * (null), RIEN ne quitte le journal d'envoi.
     */
    private val garde: ((String) -> Boolean)? = null,
    /** Appelé pour chaque événement accepté (file ou débordement) : le jumeau `contenu/1` (lot 4). */
    private val surAjout: ((EvenementJournal) -> Unit)? = null
) {

    /** Lignes rangées dans la réserve depuis le démarrage. */
    @Volatile var gardees: Long = 0L
        private set

    /** Écritures de réserve échouées depuis le démarrage (la ligne reste alors dans le journal). */
    @Volatile var gardeEchecs: Long = 0L
        private set

    private fun signalerAjout(evenement: EvenementJournal) {
        try { surAjout?.invoke(evenement) } catch (_: Exception) { }
    }

    /** Confirmés par le relais, gardés dans le journal d'envoi jusqu'à la fin de la grâce. */
    private val grace = com.jaivu.aiv.coeur.GraceEffacement(config.effacementGraceMs, config.fileMaxEvenements.toInt()).also { g ->
        try { g.chargerTexte(fichierGrace?.takeIf { it.exists() }?.readText(Charsets.UTF_8)) } catch (_: Exception) { }
    }

    /**
     * Mémoire tampon pour l'affichage : tout ce qui est encore sur le disque (en attente OU en
     * grâce), dans l'ordre d'écriture. Bornée par `file_max_evenements` (config). Aucun
     * déchiffrement en plus : on retient ce qui passe déjà par [ajouter] et [chargerDepuisDisque].
     */
    private val tampon = ArrayDeque<EvenementJournal>()
    private val confirmes = HashSet<String>()
    private val verrouTampon = Any()

    /**
     * Entrées retenues depuis le démarrage. Sert de curseur au flux de l'écran Journal : l'ordre du
     * tampon est celui d'arrivée, pas celui des numéros (une ligne remontée du débordement arrive
     * avec un ancien numéro), donc on compte les arrivées plutôt que de comparer des numéros.
     */
    private var retenues = 0L

    private fun retenir(evenement: EvenementJournal, envoye: Boolean) = synchronized(verrouTampon) {
        retenues += 1
        tampon.addLast(evenement)
        if (envoye) confirmes.add(evenement.eventId)
        while (tampon.size > config.fileMaxEvenements) confirmes.remove(tampon.removeFirst().eventId)
    }

    private fun oublier(ids: Set<String>) = synchronized(verrouTampon) {
        if (ids.isEmpty()) return@synchronized
        tampon.removeAll { it.eventId in ids }
        confirmes.removeAll(ids)
    }

    /** Copie de la mémoire tampon (le plus ancien en tête), pour l'écran Journal. */
    fun memoireTampon(): List<LigneTampon> = synchronized(verrouTampon) {
        tampon.map { LigneTampon(it, it.eventId in confirmes) }
    }

    /**
     * Ce que l'écran Journal reçoit : des lignes (la plus récente en tête), la taille de la mémoire
     * tampon pour compter les pages, et le curseur à redonner à [nouvelles].
     */
    class PageTampon(val lignes: List<LigneTampon>, val total: Int, val curseur: Long)

    /**
     * Une page, la plus récente en tête : les `saut` lignes les plus récentes sont passées, au plus
     * `n` sont rendues. Seule la page est copiée, quelle que soit la taille de la mémoire tampon.
     */
    fun page(saut: Int, n: Int): PageTampon = synchronized(verrouTampon) {
        val fin = tampon.size - saut
        val lignes = if (fin <= 0 || n <= 0) emptyList() else (fin - 1 downTo maxOf(0, fin - n)).map { ligneDe(it) }
        PageTampon(lignes, tampon.size, retenues)
    }

    /** Les lignes arrivées après `curseur`, la plus récente en tête, au plus `n`. */
    fun nouvelles(curseur: Long, n: Int): PageTampon = synchronized(verrouTampon) {
        val k = minOf((retenues - curseur).coerceAtLeast(0L), tampon.size.toLong(), n.toLong().coerceAtLeast(0L)).toInt()
        val lignes = (tampon.size - 1 downTo tampon.size - k).map { ligneDe(it) }
        PageTampon(lignes, tampon.size, retenues)
    }

    private fun ligneDe(i: Int): LigneTampon = tampon[i].let { LigneTampon(it, it.eventId in confirmes) }

    /** Nombre d'événements confirmés par OSS, en attente d'effacement final. */
    fun enGrace(): Int = grace.taille()

    /**
     * Confirmation d'OSS : l'événement sort de la file d'envoi (il ne repartira pas), mais
     * reste sur disque jusqu'à la fin de la grâce.
     */
    @Synchronized fun marquerConfirme(eventId: String, maintenant: com.jaivu.aiv.coeur.InstantMonotone): Boolean {
        val cible = index.firstOrNull { it.evenement.eventId == eventId } ?: return false
        index.remove(cible)
        grace.confirmer(eventId, maintenant)
        synchronized(verrouTampon) { confirmes.add(eventId) }
        return true
    }

    /** Écrit la grâce sur disque (une fois par passe d'envoi, pas à chaque événement). */
    @Synchronized fun garderGrace() {
        val f = fichierGrace ?: return
        try {
            val tmp = java.io.File(f.parentFile, f.name + ".tmp")
            tmp.writeText(grace.versTexte(), Charsets.UTF_8)
            if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
        } catch (_: Exception) { }
    }

    /**
     * Range dans la réserve ce dont la grâce est écoulée. Rend le nombre de lignes rangées.
     *
     * 26 nov. (lot 4, partie 11 du plan) : cette fonction EFFAÇAIT les événements six heures après
     * une simple confirmation du relais. Elle n'efface plus rien : chaque ligne est d'abord
     * RECOPIÉE dans la réserve (`files/garde`), puis seulement retirée du journal d'envoi. La
     * réserve n'est jamais vidée ici : elle attend un reçu vérifié (lot 9). Un arrêt entre la copie
     * et le retrait donne au pire une ligne en double dans la réserve, jamais une ligne perdue.
     */
    fun effacerApresGrace(maintenant: com.jaivu.aiv.coeur.InstantMonotone): Int {
        val ecrireGarde = garde ?: return 0
        // FT5 : la liste sous le verrou ; la relecture du journal (longue, déchiffrement) HORS du verrou, pour que
        // l'envoi, le VPN et l'écran n'attendent pas ; puis le verrou de nouveau pour mettre la grâce à jour.
        val expires = synchronized(this) { grace.expires(maintenant).toHashSet() }
        if (expires.isEmpty()) return 0
        val aRetirer = HashSet<Pair<String, Long>>()
        val ranges = HashSet<String>()
        var panne = false
        for (ligne in journal.relire(Int.MAX_VALUE)) {
            if (ligne.clair.isEmpty()) continue
            val evenement = CodecJournal.decoder(ligne.clair) ?: continue
            if (evenement.eventId !in expires) continue
            val copie = try { ecrireGarde(ligne.clair) } catch (_: Exception) { false }
            if (!copie) { gardeEchecs += 1; panne = true; break }
            aRetirer.add(ligne.segment to ligne.decalage)
            ranges.add(evenement.eventId)
        }
        val retirees = if (aRetirer.isEmpty()) 0 else journal.retirer(aRetirer)
        return synchronized(this) { finirGrace(retirees, aRetirer.size, panne, ranges, expires) }
    }

    private fun finirGrace(retirees: Int, voulues: Int, panne: Boolean, ranges: Set<String>, expires: Set<String>): Int {
        gardees += retirees
        // Le retrait a échoué pour certaines lignes : elles restent dans le journal ET dans la
        // liste de grâce ; on réessaiera (au pire un double dans la réserve).
        if (retirees < voulues) return retirees
        // Sans panne, un identifiant expiré introuvable sur le disque a déjà été rangé (arrêt entre
        // la copie et la mise à jour de la liste) : il sort aussi de la liste.
        val finis = if (panne) ranges else expires
        grace.oublier(finis)
        oublier(finis)
        garderGrace()
        return retirees
    }

    private val politique = PolitiqueFile(config.fileMaxEvenements, config.fileMaxOctets)

    /** Index en mémoire, dans l'ordre d'écriture (le plus ancien en tête). */
    private val index = ArrayDeque<EntreeFile>()

    /** Nombre d'ajouts refusés depuis le démarrage. */
    var refus: Long = 0L
        private set

    /** Nombre d'événements partis dans le débordement SQLite depuis le démarrage. */
    var debordes: Long = 0L
        private set

    /** Nombre d'événements remontés du débordement vers la file depuis le démarrage. */
    var remontes: Long = 0L
        private set

    /** Nombre de lignes du débordement en attente (0 sans débordement). */
    fun enDebordement(): Long = try { debordement?.taille() ?: 0L } catch (_: Exception) { -1L }

    /** Nombre d'événements jetés faute de place depuis le démarrage. */
    var jetes: Long = 0L
        private set

    /** Vrai si le dernier ajout a été refusé (pour n'écrire `file_saturee` qu'une fois). */
    var saturee: Boolean = false
        private set

    /** Nombre d'entrées en file. */
    fun taille(): Int = index.size

    /** Octets approximatifs en file. */
    @Synchronized fun octets(): Long {
        var total = 0L
        for (entree in index) total += entree.octets
        return total
    }

    /**
     * Charge l'index depuis le disque (au démarrage). Les lignes illisibles sont
     * laissées de côté : elles ne partiront jamais, et l'appelant les retirera.
     *
     * @param limite nombre maximal d'entrées à charger (on charge les plus anciennes,
     *        donc celles qui doivent partir en premier)
     */
    fun chargerDepuisDisque(limite: Int = Int.MAX_VALUE): Int {
        // 26 nov. (lot 4) : on charge TOUT le journal d'envoi. Avant, seules les `file_max` plus
        // anciennes lignes étaient indexées ; les suivantes, inconnues de l'index, pouvaient être
        // effacées par la purge. Le journal d'envoi reste borné : au-delà, la file déborde en SQLite.
        dernierChargement = "en_cours"
        // FT5 : la relecture (déchiffrement, long) se fait HORS du verrou dans une liste locale ; l'index n'est
        // remplacé qu'à la fin, sous le verrou (un envoi d'une instance précédente peut encore tourner).
        val charges = ArrayList<EntreeFile>()
        synchronized(verrouTampon) { tampon.clear(); confirmes.clear() }
        // Migration de l'ancien format, quarantaine, sceaux des queues : avant toute relecture.
        val preparation = journal.preparer()
        var lues = 0
        var illisibles = 0
        var nonDecodees = 0
        val lignes = journal.relire(limite)
        for (ligne in lignes) {
            if (ligne.clair.isEmpty()) { illisibles += 1; continue }
            val evenement = CodecJournal.decoder(ligne.clair)
            if (evenement == null) { nonDecodees += 1; continue }
            // Déjà confirmé par OSS : en grâce, il ne repart pas (mais reste dans le tampon).
            if (grace.contient(evenement.eventId)) { retenir(evenement, envoye = true); continue }
            retenir(evenement, envoye = false)
            charges.add(
                EntreeFile(
                    evenement = evenement,
                    segment = ligne.segment,
                    decalage = ligne.decalage,
                    octets = ligne.longueur.toLong()
                )
            )
        }
        synchronized(this) {
            index.clear()
            for (e in charges) if (!grace.contient(e.evenement.eventId)) { index.addLast(e); lues += 1 }
        }
        dernierChargement = "lignes=${lignes.size} relues=$lues illisibles=$illisibles non_decodees=$nonDecodees ${preparation.resume()} quarantaine_octets=${journal.octetsQuarantaine()}"
        return lues
    }

    /** Bilan du dernier chargement depuis le disque (compteurs seulement), pour le diagnostic. */
    @Volatile
    var dernierChargement: String = "aucun"
        private set

    /** Taille de la mémoire tampon affichée par l'écran Journal. */
    fun tailleTampon(): Int = synchronized(verrouTampon) { tampon.size }

    /**
     * Ajoute un événement : écriture disque d'abord (chiffrée), puis index.
     *
     * @throws com.jaivu.aiv.crypto.ErreurCoffre si le chiffrement échoue — RIEN
     *         n'est écrit en clair, c'est délibéré
     */
    @Synchronized fun ajouter(evenement: EvenementJournal, ligneEncodee: String): ResultatAjout {
        val decision = politique.avantEcriture(
            evenementsActuels = index.size.toLong(),
            octetsActuels = octets(),
            tailleNouvel = evenement.tailleEstimee()
        )
        // 25 nov. : avec un débordement, on ne refuse ni ne jette JAMAIS. File pleine (ou débordement
        // non vide, pour garder l'ordre) ⇒ SQLite. Seul un échec d'écriture SQLite donne un refus.
        val d = debordement
        if (d != null) {
            val vide = try { d.taille() == 0L } catch (_: Exception) { false }
            if (com.jaivu.aiv.coeur.PolitiqueDebordement.route(vide, decision) == com.jaivu.aiv.coeur.Route.DEBORDEMENT) {
                if (d.ajouter(evenement.seq, ligneEncodee)) {
                    debordes += 1
                    saturee = true
                    signalerAjout(evenement)
                    return ResultatAjout.Deborde
                }
                refus += 1
                return ResultatAjout.Refuse(RAISON_DEBORDEMENT)
            }
        }
        when (decision) {
            is DecisionBornage.Refuser -> {
                refus += 1
                saturee = true
                return ResultatAjout.Refuse(decision.raison)
            }
            is DecisionBornage.Jeter -> {
                // Décision de bornage « dure » : la file a dépassé la borne absolue.
                // On retire les plus anciens de l'INDEX ; le disque est purgé par
                // `purgerDisqueSiNecessaire`, appelé juste après par le service.
                var restant = decision.nombre
                while (restant > 0 && index.isNotEmpty()) {
                    index.removeFirst()
                    jetes += 1
                    restant -= 1
                }
            }
            DecisionBornage.Rien -> Unit
        }

        val ecrit = journal.ecrire(ligneEncodee)
        if (!ecrit) return ResultatAjout.Refuse(PolitiqueFile.RAISON_OCTETS)
        saturee = false
        index.addLast(
            EntreeFile(
                evenement = evenement,
                segment = dernierSegmentConnu(),
                decalage = -1L, // inconnu à l'écriture : la relecture le donnera
                octets = evenement.tailleEstimee()
            )
        )
        retenir(evenement, envoye = false)
        signalerAjout(evenement)
        return ResultatAjout.Ok
    }

    /**
     * Remonte du débordement SQLite vers la file, dans l'ordre, tant qu'il y a de la place
     * (sous le seuil de refus de la file). Une ligne ne quitte SQLite qu'APRÈS son écriture dans le
     * journal scellé. Une ligne déjà présente (arrêt entre les deux étapes) est seulement retirée.
     * Une ligne illisible n'est jamais retirée : on s'arrête dessus et elle reste comptée.
     *
     * @return nombre d'événements remontés
     */
    @Synchronized fun remonter(max: Int): Int {
        val d = debordement ?: return 0
        var faits = 0
        val connus = index.map { it.evenement.eventId }.toHashSet().apply { addAll(grace.identifiants()) }
        var arret = false
        while (!arret && faits < max) {
            val lot = try { d.premieres(minOf(LOT_REMONTEE, max - faits)) } catch (_: Exception) { emptyList() }
            if (lot.isEmpty()) break
            val ecrits = ArrayList<Long>()
            for (l in lot) {
                val ev = CodecJournal.decoder(l.ligne)
                if (ev == null) { arret = true; break }
                if (ev.eventId in connus) { ecrits.add(l.seq); continue }
                if (politique.avantEcriture(index.size.toLong(), octets(), ev.tailleEstimee()) != DecisionBornage.Rien) {
                    arret = true; break
                }
                if (!journal.ecrire(l.ligne)) { arret = true; break }
                index.addLast(EntreeFile(ev, dernierSegmentConnu(), -1L, ev.tailleEstimee()))
                retenir(ev, envoye = false)
                connus.add(ev.eventId)
                ecrits.add(l.seq)
                faits += 1
            }
            try { d.retirer(ecrits) } catch (_: Exception) { arret = true }
        }
        remontes += faits
        if (faits > 0 && enDebordement() == 0L) saturee = false
        return faits
    }

    /**
     * Prochain événement à envoyer : le plus ancien. Ne le retire PAS de la file —
     * il n'en sortira qu'avec un accusé exact ([retirerAcquitte]).
     */
    @Synchronized fun prochain(): EntreeFile? = index.firstOrNull()

    /**
     * Les `n` prochains événements, dans l'ordre. Sert à un passage d'envoi qui veut
     * préparer son lot sans modifier l'état.
     */
    @Synchronized fun premiers(n: Int): List<EntreeFile> = index.take(n)

    /**
     * Retire un événement acquitté : de l'index ET du disque.
     *
     * @param eventId l'identifiant ACQUITTÉ (contrôlé par l'appelant : c'est
     *        [com.jaivu.aiv.coeur.Accuse.Exact] qui autorise l'appel)
     * @return vrai si l'événement a été retiré de l'index
     */
    @Synchronized fun retirerAcquitte(eventId: String): Boolean {
        val cible = index.firstOrNull { it.evenement.eventId == eventId } ?: return false
        index.remove(cible)
        oublier(setOf(eventId)) // effacé du disque tout de suite : il quitte aussi le tampon
        if (cible.decalage >= 0L) {
            journal.retirer(setOf(cible.segment to cible.decalage))
        } else {
            // Le décalage n'était pas connu (écrit dans cette session) : on relit le
            // segment pour retrouver la ligne par son contenu décodé.
            purgerParIdentifiant(eventId)
        }
        return true
    }

    /**
     * Purge le disque des événements qui ne sont plus dans l'index. Appelée après
     * une décision de bornage « dure » ou une rotation.
     *
     * @return nombre de lignes retirées du disque
     */
    @Synchronized fun purgerDisqueSiNecessaire(): Int {
        // 26 nov. (lot 4) : ne retire PLUS rien. Cette purge effaçait toute ligne absente de l'index
        // (illisible, non décodée, ou simplement au-delà de la borne de chargement) : un effacement
        // sans reçu. Les lignes illisibles sont déjà mises en quarantaine par le journal scellé.
        return 0
    }

    /** Vrai si la file est vide (plus rien à envoyer). */
    fun vide(): Boolean = index.isEmpty()

    /** Résumé publiable : que des compteurs. */
    /** Vrai pendant le chargement depuis le disque (l'écran Journal le dit). */
    fun chargementEnCours(): Boolean = dernierChargement == "en_cours"

    /** Pose un sceau sur les dernières lignes (arrêt du service). */
    fun sceller() = journal.scellerMaintenant()

    @Synchronized fun resume(): String =
        "en_file=${index.size} en_grace=${grace.taille()} tampon=${tailleTampon()} octets=${octets()} refus=$refus jetes=$jetes debord=${enDebordement()} debordes=$debordes remontes=$remontes chargement=[$dernierChargement]"

    companion object {
        /** Refus dû à un échec d'écriture du débordement (disque plein ou SQLite en panne). */
        const val RAISON_DEBORDEMENT = "debordement_echec"
        private const val LOT_REMONTEE = 100
    }

    // ------------------------------------------------------------------ interne

    /**
     * Le segment où l'écriture vient d'avoir lieu. On le redemande au journal au lieu
     * de le calculer ici : le journal est seul responsable de sa rotation.
     */
    private fun dernierSegmentConnu(): String {
        val etat = journal.etat()
        return if (etat.segments <= 0) "" else JournalScelle.PREFIXE +
            (etat.segments - 1).toString().padStart(6, '0') + JournalScelle.SUFFIXE
    }

    /**
     * Retire du disque les lignes dont le contenu décodé porte cet identifiant. Utilisé
     * quand le décalage n'était pas connu (cas d'un événement écrit dans cette
     * session) : la relecture est bornée à une passe, et ne coûte que si un accusé
     * arrive pour un événement très récent.
     */
    private fun purgerParIdentifiant(eventId: String) {
        val aRetirer = HashSet<Pair<String, Long>>()
        for (ligne in journal.relire(config.fileMaxEvenements.toInt())) {
            if (ligne.clair.isEmpty()) continue
            val evenement = CodecJournal.decoder(ligne.clair) ?: continue
            if (evenement.eventId == eventId) {
                aRetirer.add(ligne.segment to ligne.decalage)
                break
            }
        }
        if (aRetirer.isNotEmpty()) journal.retirer(aRetirer)
    }
}
