// MoteurCorrelation.kt — moteur de corrélation d'AIV (noyau pur, code neuf).
//
// Mécanique (spécification : MECANIQUE-AIV-2.3.16.md, aucune ligne reprise) :
//   1. admission par lots de 64 événements, dans l'ordre des numéros de séquence ;
//   2. chaque lot est engagé EN UNE FOIS : point de contrôle, compteurs, groupes et alertes
//      ensemble ; en cas d'échec de l'engagement, rien ne change et on réessaie (nombre borné) ;
//   3. les alertes ne sont publiées qu'APRÈS l'engagement de leur lot ; si un lot ne peut pas
//      être engagé, la mémoire récente des règles est vidée (le lot sera rejoué) ;
//   4. le pedigree (l'acteur) est calculé UNE fois par événement ;
//   5. un flux sans acteur reste UNKNOWN : aucune attribution par approximation.
// Le même moteur tourne sur le téléphone et dans le cloud : seul le stockage change.
//
// LES RÈGLES (1.7.1)
//   * `seuil_flux_atteint` (règle d'origine) : RETIRÉE du déclenchement en 1.7.1 (choix d'Erick).
//     Le compte simple par acteur reste tenu (il est affiché), mais il ne sonne plus. Les
//     alertes déjà publiées sous ce nom restent dans l'état et restent lisibles.
//   * `volume_envoye` (ancienne AIV « volume ») : somme des DELTAS d'octets envoyés (tx) des
//     flux d'une app sur une fenêtre glissante (seaux d'une seconde) ≥ seuil. Delta = tx du
//     cumul − tx du relevé précédent du MÊME flux, même démarrage, tx qui n'a pas reculé, écart
//     ≤ fenêtre ; l'ouverture du flux vaut 0 octet ; sans base connue, delta = 0 (jamais le
//     cumul entier). Sonne AU PASSAGE du seuil ; réarmée quand la fenêtre redescend dessous.
//   * `echecs_reseau` (ancienne AIV « failures ») : flux FERMÉS en erreur de socket (code 5) ou
//     injoignables (8) — les erreurs locales du tunnel (4, 6) ne comptent pas —, par
//     app et par destination (adresse:port protocole), ≥ seuil sur la même fenêtre. Annulée si
//     un chemin réussi (ni erreur, ni injoignable, ni réinitialisé, tx > 0, rx > 0) de la même
//     app vers la même destination a été vu dans la fenêtre. Même passage / réarmement.
//   * `acces_sensible_reseau` : un accès AppOps sensible (liste en configuration) et un instant
//     MESURÉ d'un flux réseau du même acteur (ouverture, premier envoi, première réception,
//     dernier paquet) à ± `appops_rapproche_ms`, sur la même horloge (même démarrage). C'est la
//     règle « sensitive-action-network » de l'ancienne AIV SANS le clic : la nouvelle AIV ne
//     journalise aucun clic. Un rapprochement dans le temps n'est jamais une preuve.
//
// LES GROUPES
// Un constat est rangé dans un groupe : règle + identité de l'app (paquet, UID, signataire,
// version, première installation) + sujet. Une répétition fait +1 sur les occurrences. Le
// changement d'état est le signal : accès sensible → la pastille sonne à la création du groupe ;
// volume et échecs → elle sonne à chaque PASSAGE du seuil (pas à chaque relevé au-dessus).
package com.jaivu.aiv.coeur

/** Taille d'un lot d'admission (mécanique : 64). */
const val TAILLE_LOT_CORRELATION = 64

/** Nombre maximal d'essais d'engagement d'un même lot avant d'arrêter la passe. */
const val ESSAIS_ENGAGEMENT_MAX = 3

/** Raison d'une alerte : un acteur a atteint le seuil d'événements (règle d'origine). */
const val RAISON_SEUIL_FLUX = "seuil_flux_atteint"

/** Raison d'une alerte : envoi d'une app au-dessus du seuil sur la fenêtre (1.7.1). */
const val RAISON_VOLUME_ENVOYE = "volume_envoye"

/** Raison d'une alerte : échecs réseau répétés d'une app vers une destination (1.7.1). */
const val RAISON_ECHECS_RESEAU = "echecs_reseau"

/** Raison d'une alerte : accès AppOps sensible près d'un flux réseau du même acteur. */
const val RAISON_ACCES_SENSIBLE_RESEAU = "acces_sensible_reseau"

/** Catégorie des événements réseau (non comptés par le compteur d'origine). */
private const val CATEGORIE_RESEAU = "reseau"

/**
 * Une alerte de corrélation : ce qui fait sonner la pastille.
 *
 * @property seqDeclencheur numéro de l'ÉVÉNEMENT qui a déclenché (sert à « vue / non vue »)
 * @property numero numéro propre de l'ANOMALIE (1, 2, 3…), croissant, jamais réutilisé ;
 *   0 = pas encore numérotée (état écrit avant 1.7.2, numéroté à la relecture)
 */
data class AlerteCorrelation(
    val acteur: String,
    val seqDeclencheur: Long,
    val raison: String,
    val numero: Long = 0L
)

/** Identité d'une app au moment du constat (null = non relevée). */
data class IdentiteActeur(
    val uid: Int,
    /** Empreinte SHA-256 du signataire courant, ou null si Android ne l'a pas donnée. */
    val signataire: String?,
    val versionCode: Long,
    val premiereInstallMs: Long
)

/**
 * PA03 (P1 4.17) : les faits PRÉCIS d'un accès sensible rapproché d'un échange réseau, pris à la
 * PREMIÈRE occurrence du groupe (celle qui a fait sonner). null = fait non relevé (« inconnu » à l'écran).
 *
 * @property accesUtcMs heure murale de l'ACCÈS lui-même (tirée de son elapsedRealtime), pas celle du relevé
 * @property ecartMs accès moins instant réseau le plus proche, en ms : NÉGATIF = l'accès vient AVANT l'échange
 * @property dureeAccesMs durée de l'accès selon AppOps
 * @property etatApp état de l'app au moment de l'accès selon AppOps (« top » = à l'écran, « fg » = service de premier plan…)
 */
data class PrecisionsAcces(
    val accesUtcMs: Long?,
    val ecartMs: Long?,
    val dureeAccesMs: Long?,
    val etatApp: String?
)

/**
 * Un groupe d'anomalies.
 *
 * @property sujet destination ou sujet du constat (« événements », « CAMERA hôte:443 TCP »…)
 * @property preuves numéros des événements conservés (le premier, puis les plus récents)
 * @property niveau niveau A1..A5 de l'app au moment du premier constat, ou null
 */
data class GroupeAnomalie(
    val regle: String,
    val gravite: String,
    val paquet: String,
    val identite: IdentiteActeur?,
    val sujet: String,
    val occurrences: Int,
    val premierSeq: Long,
    val dernierSeq: Long,
    val premierUtcMs: Long,
    val dernierUtcMs: Long,
    val niveau: String?,
    val preuves: List<Long>,
    /** PA03 : faits précis de la première occurrence (règle accès + réseau seulement), null sinon. */
    val precisions: PrecisionsAcces? = null
) {
    /** Clé du groupe : règle + identité de l'app + sujet. */
    fun cle(): String = cleDe(regle, paquet, identite, sujet)

    companion object {
        fun cleDe(regle: String, paquet: String, i: IdentiteActeur?, sujet: String): String =
            "$regle|$paquet|${i?.uid ?: "-"}|${i?.signataire ?: "-"}|${i?.versionCode ?: "-"}|${i?.premiereInstallMs ?: "-"}|$sujet"
    }
}

/**
 * État persistant du moteur.
 *
 * @property pointControle dernier numéro de séquence ENGAGÉ (-1 si rien)
 * @property compteParActeur nombre d'événements comptés par acteur (UNKNOWN exclu)
 * @property inconnus nombre d'événements sans acteur, conservés tels quels
 * @property alertes alertes déjà publiées, pour ne jamais les publier deux fois
 * @property groupes groupes d'anomalies (1.7.0)
 * @property prochainNumero numéro de la prochaine anomalie (1.7.2) ; survit aux alertes
 *   retirées par la borne de 500 : un numéro n'est jamais donné deux fois
 */
data class EtatCorrelation(
    val pointControle: Long = -1L,
    val compteParActeur: Map<String, Int> = emptyMap(),
    val inconnus: Int = 0,
    val alertes: List<AlerteCorrelation> = emptyList(),
    val groupes: List<GroupeAnomalie> = emptyList(),
    val prochainNumero: Long = 1L
) {
    /** Le prochain numéro libre, même si l'état a été construit sans [prochainNumero] à jour. */
    fun numeroLibre(): Long = maxOf(prochainNumero, (alertes.maxOfOrNull { it.numero } ?: 0L) + 1L, 1L)
}

/** Réglages de la règle accès sensible + réseau (valeurs de la configuration). */
data class ReglesAcces(
    val opsSensibles: Set<String>,
    /** Écart maximal (±) entre l'accès et un instant mesuré du flux. */
    val rapprocheMs: Long,
    /** Durée gardée en mémoire : les accès arrivent avec le retard d'un relevé. */
    val retentionMs: Long
)

/** Réglages des règles volume et échecs (valeurs de la configuration). */
data class ReglesReseau(
    /** Seuil d'envoi sur la fenêtre, en octets (`anomalie_volume_mib` × 1 048 576). */
    val volumeOctets: Long,
    /** Fenêtre glissante, en ms (`anomalie_fenetre_ms`). */
    val fenetreMs: Long,
    /** Nombre de flux en échec vers une même destination (`anomalie_echecs_seuil`). */
    val echecsSeuil: Int
) {
    init {
        require(volumeOctets > 0 && fenetreMs >= 1_000L && echecsSeuil > 0) { "réglages réseau invalides" }
    }
}

/** Échec d'un engagement : rien n'a été écrit. */
class ErreurEngagement(message: String) : Exception(message)

/**
 * Stockage du moteur. [engager] doit être ATOMIQUE : tout le lot et le nouvel état
 * sont écrits, ou rien ne l'est. Une exception signifie « rien n'a été écrit ».
 */
interface StockageCorrelation {
    fun charger(): EtatCorrelation

    @Throws(ErreurEngagement::class)
    fun engager(lot: List<EvenementJournal>, nouvelEtat: EtatCorrelation)
}

/**
 * Bilan d'une passe.
 *
 * @property arret `null` si toute la passe est allée au bout, sinon le motif
 */
data class BilanCorrelation(
    val lotsEngages: Int,
    val evenementsEngages: Int,
    val echecsEngagement: Int,
    val alertesPubliees: List<AlerteCorrelation>,
    val arret: String?
)

/** Mémoire récente des règles (non persistée : une relance d'AIV la vide, c'est dit). */
internal class MemoireRecente {
    class Instant(val seq: Long, val bootId: String, val flux: String, val ms: Long, val utc: Long, val sujet: String,
                  val identite: IdentiteActeur?, val niveau: String?)
    class Acces(val seq: Long, val bootId: String, val ms: Long, val utc: Long, val op: String,
                val niveau: String?, var apparie: Boolean, val accesUtc: Long?, val duree: Long?, val etat: String?)

    val flux = LinkedHashMap<String, ArrayDeque<Instant>>()
    val acces = LinkedHashMap<String, ArrayDeque<Acces>>()

    /** Dernier tx connu d'un flux ouvert (base du delta). */
    class Base(val bootId: String, val tx: Long, val ms: Long)
    /** Seau d'une seconde d'une fenêtre : total et numéros des événements qui l'ont nourri. */
    class Seau(val seconde: Long, var total: Long, val premierSeq: Long, var dernierSeq: Long)
    /** Fenêtre glissante d'une clé (app, ou app + destination), sur un seul démarrage. */
    class Fenetre(val bootId: String) {
        val seaux = ArrayDeque<Seau>()
        var dessus = false
        fun total(): Long = seaux.sumOf { it.total }
        fun elaguer(maintenant: Long, fenetreMs: Long) {
            val limite = (maintenant - fenetreMs) / 1000L
            while (seaux.isNotEmpty() && seaux.first().seconde <= limite) seaux.removeFirst()
        }
        fun ajouter(ms: Long, valeur: Long, seq: Long) {
            val s = ms / 1000L
            val dernier = seaux.lastOrNull()
            if (dernier != null && dernier.seconde >= s) { dernier.total += valeur; dernier.dernierSeq = seq }
            else seaux.addLast(Seau(s, valeur, seq, seq))
        }
        fun seqs(): List<Long> = seaux.flatMap { listOf(it.premierSeq, it.dernierSeq) }.distinct()
    }
    val bases = LinkedHashMap<String, Base>()
    val volume = LinkedHashMap<String, Fenetre>()
    val echecs = LinkedHashMap<String, Fenetre>()
    /** Dernier chemin réussi par app + destination : démarrage et instant. */
    val succes = LinkedHashMap<String, Pair<String, Long>>()

    companion object {
        /**
         * Bornes absolues de la mémoire (sécurité, pas un réglage). La mémoire couvre la durée de
         * rétention (un relevé AppOps de retard) : un navigateur actif y met des centaines
         * d'instants. Au-delà de la borne, le plus ancien sort (un rapprochement peut alors manquer).
         */
        const val PAR_ACTEUR_MAX = 2048
        const val ACTEURS_MAX = 64
        /** Flux ouverts suivis pour le delta d'envoi ; au-delà, le plus ancien sort (son prochain delta = 0). */
        const val BASES_MAX = 8192
        /** Fenêtres (apps ou app + destination) suivies ; au-delà, la plus ancienne sort. */
        const val FENETRES_MAX = 1024
    }
}

class MoteurCorrelation(
    private val stockage: StockageCorrelation,
    private val reglesAcces: ReglesAcces? = null,
    private val reglesReseau: ReglesReseau? = null,
    /** Identité d'une app au moment du constat (PackageManager sur le téléphone). */
    private val identite: (String) -> IdentiteActeur? = { null }
) {
    private var memoire = MemoireRecente()

    /** Traite les événements qui ne sont pas encore engagés. Idempotent. */
    fun traiter(evenements: List<EvenementJournal>): BilanCorrelation {
        var etat = stockage.charger()
        val enAttente = evenements
            .filter { it.seq > etat.pointControle }
            .sortedBy { it.seq }

        var lots = 0
        var engages = 0
        var echecs = 0
        val publiees = mutableListOf<AlerteCorrelation>()

        for (lot in enAttente.chunked(TAILLE_LOT_CORRELATION)) {
            val (nouvelEtat, alertesLot) = avancer(etat, lot, memoire)

            var reussi = false
            var essais = 0
            while (!reussi && essais < ESSAIS_ENGAGEMENT_MAX) {
                essais++
                try {
                    stockage.engager(lot, nouvelEtat)
                    reussi = true
                } catch (_: ErreurEngagement) {
                    echecs++
                }
            }
            if (!reussi) {
                // La mémoire a vu un lot qui n'est pas engagé : on la vide (on peut manquer un
                // rapprochement, jamais en inventer un ni en compter deux). Le lot sera rejoué.
                memoire = MemoireRecente()
                return BilanCorrelation(lots, engages, echecs, publiees.toList(), "engagement_echoue")
            }

            // Alertes publiées seulement maintenant : leur lot est engagé.
            etat = nouvelEtat
            publiees += alertesLot
            lots++
            engages += lot.size
        }
        return BilanCorrelation(lots, engages, echecs, publiees.toList(), null)
    }

    /** Calcule l'état après un lot, sans rien écrire sur le stockage (la mémoire récente, elle, avance). */
    private fun avancer(
        etat: EtatCorrelation,
        lot: List<EvenementJournal>,
        mem: MemoireRecente
    ): Pair<EtatCorrelation, List<AlerteCorrelation>> {
        val compte = etat.compteParActeur.toMutableMap()
        var inconnus = etat.inconnus
        val alertes = mutableListOf<AlerteCorrelation>()
        var numero = etat.numeroLibre()
        fun alerte(paquet: String, seq: Long, regle: String) { alertes += AlerteCorrelation(paquet, seq, regle, numero++) }
        val groupes = LinkedHashMap<String, GroupeAnomalie>()
        for (g in etat.groupes) groupes[g.cle()] = g

        fun constater(regle: String, gravite: String, paquet: String, ident: IdentiteActeur?, sujetBrut: String,
                      seq: Long, utcBrut: Long, niveau: String?, preuves: List<Long>, sonne: Boolean, prec: PrecisionsAcces?) {
            // Le sujet a une longueur bornée dans l'état sur disque (300) : un nom très long est coupé ici, à la vue.
            val sujet = sujetBrut.take(CodecCorrelation.SUJET_MAX)
            val utc = maxOf(0L, utcBrut)
            val cle = GroupeAnomalie.cleDe(regle, paquet, ident, sujet)
            val g = groupes[cle]
            if (g == null) {
                groupes[cle] = GroupeAnomalie(regle, gravite, paquet, ident, sujet, 1, seq, seq, utc, utc,
                    niveau, garderPreuves(emptyList(), preuves + seq), prec)
                alerte(paquet, seq, regle)
            } else {
                // Ordre par numéro de séquence ; l'heure murale n'est que celle de l'événement le plus récent.
                val plusRecent = seq >= g.dernierSeq
                groupes[cle] = g.copy(
                    occurrences = g.occurrences + 1, dernierSeq = maxOf(g.dernierSeq, seq),
                    dernierUtcMs = if (plusRecent) utc else g.dernierUtcMs, preuves = garderPreuves(g.preuves, preuves + seq),
                    // Les faits précis restent ceux de la première occurrence ; un groupe d'avant PA03 prend les premiers connus.
                    precisions = g.precisions ?: prec
                )
                // Volume et échecs : chaque passage du seuil sonne (le groupe garde l'historique).
                if (sonne) alerte(paquet, seq, regle)
            }
        }

        for (evenement in lot) {
            if (evenement.categorie == CATEGORIE_RESEAU) {
                if (reglesAcces != null) observerFlux(evenement, mem, reglesAcces, ::constater)
                if (reglesReseau != null) observerReseau(evenement, mem, reglesReseau, ::constater)
                continue
            }
            if (evenement.categorie == Categorie.ACCES) {
                // Les accès AppOps ne font PAS partie du compte d'origine (sinon chaque app
                // relevée franchirait le seuil) : ils nourrissent la règle accès + réseau.
                if (reglesAcces != null) observerAcces(evenement, mem, reglesAcces, ::constater)
                continue
            }
            // Pedigree calculé une seule fois, ici.
            val acteur = evenement.paquet?.takeIf { it.isNotEmpty() }
            if (acteur == null) {
                inconnus++
                continue
            }
            // Compte simple tenu pour l'affichage ; il ne déclenche plus rien depuis 1.7.1.
            compte[acteur] = (compte[acteur] ?: 0) + 1
        }
        val nouvelEtat = EtatCorrelation(
            pointControle = lot.last().seq,
            compteParActeur = compte,
            inconnus = inconnus,
            alertes = etat.alertes + alertes,
            groupes = groupes.values.sortedBy { it.dernierSeq }.takeLast(CodecCorrelation.GROUPES_MAX),
            prochainNumero = numero
        )
        return nouvelEtat to alertes
    }

    private fun identiteSure(paquet: String): IdentiteActeur? = try { identite(paquet) } catch (_: Exception) { null }

    private fun niveauDe(e: EvenementJournal): String? =
        e.donnees[Donnee.NIVEAU]?.enTexte()?.takeIf { it in ValidateurApp.NIVEAUX }

    private fun observerFlux(
        e: EvenementJournal, mem: MemoireRecente, r: ReglesAcces,
        constater: (String, String, String, IdentiteActeur?, String, Long, Long, String?, List<Long>, Boolean, PrecisionsAcces?) -> Unit
    ) {
        val paquet = e.paquet ?: return
        val f = e.donnees[Donnee.FLUX]?.enObjet() ?: return
        val instants = instantsMesures(f)
        if (instants.isEmpty()) return
        val sujet = SujetFlux.destination(f)
        val ident = identiteDuFlux(f, paquet)
        val niveau = niveauDe(e)
        val idFlux = f["flow_correlation_id"]?.enTexte() ?: "seq${e.seq}"
        val file = mem.flux.getOrPut(paquet) { ArrayDeque() }
        for (t in instants) {
            // Un cumul répète le premier envoi et la première réception : un instant n'est gardé qu'une fois par flux.
            if (file.any { it.flux == idFlux && it.ms == t && it.bootId == e.bootId }) continue
            file.addLast(MemoireRecente.Instant(e.seq, e.bootId, idFlux, t, e.utcMillis, sujet, ident, niveau))
        }
        val plusRecent = instants.max()
        elaguer(mem, paquet, e.bootId, plusRecent, r.retentionMs)
        // Un accès déjà en mémoire (rare : il arrive d'habitude après le flux) et pas encore apparié.
        for (a in mem.acces[paquet].orEmpty()) {
            if (a.apparie || a.bootId != e.bootId) continue
            if (instants.none { kotlin.math.abs(it - a.ms) <= r.rapprocheMs }) continue
            a.apparie = true
            val instant = instants.minByOrNull { kotlin.math.abs(it - a.ms) }
            constater(RAISON_ACCES_SENSIBLE_RESEAU, Gravite.AVERTISSEMENT, paquet, ident ?: identiteSure(paquet),
                "${a.op} $sujet", maxOf(a.seq, e.seq), if (a.seq > e.seq) a.utc else e.utcMillis, a.niveau ?: niveau, listOf(a.seq, e.seq), false,
                PrecisionsAcces(a.accesUtc, instant?.let { a.ms - it }, a.duree, a.etat))
        }
    }

    private fun observerAcces(
        e: EvenementJournal, mem: MemoireRecente, r: ReglesAcces,
        constater: (String, String, String, IdentiteActeur?, String, Long, Long, String?, List<Long>, Boolean, PrecisionsAcces?) -> Unit
    ) {
        val a = ContratAppOps.lire(e.paquet, e.donnees[Donnee.APPOPS]) ?: return
        if (a.type != ContratAppOps.TYPE_ACCES || a.operation !in r.opsSensibles) return
        val niveau = niveauDe(e)
        // Le flux le plus proche, sur la même horloge (même démarrage), à ± rapprochement.
        val proche = mem.flux[a.paquet].orEmpty()
            .filter { it.bootId == e.bootId && kotlin.math.abs(it.ms - a.accesElapsedMs) <= r.rapprocheMs }
            .minByOrNull { kotlin.math.abs(it.ms - a.accesElapsedMs) }
        // Heure murale de l'accès : celle du relevé, moins le temps écoulé depuis l'accès (même horloge, même démarrage).
        val accesUtc = (e.utcMillis - (e.elapsedMs - a.accesElapsedMs)).takeIf { a.accesElapsedMs <= e.elapsedMs && it > 0L }
        val memo = MemoireRecente.Acces(e.seq, e.bootId, a.accesElapsedMs, e.utcMillis, a.operation, niveau, proche != null,
            accesUtc, a.dureeMs, a.etatApp)
        val file = mem.acces.getOrPut(a.paquet) { ArrayDeque() }
        file.addLast(memo)
        while (file.size > MemoireRecente.PAR_ACTEUR_MAX) file.removeFirst()
        if (proche != null) {
            constater(RAISON_ACCES_SENSIBLE_RESEAU, Gravite.AVERTISSEMENT, a.paquet, proche.identite ?: identiteSure(a.paquet),
                "${a.operation} ${proche.sujet}", maxOf(e.seq, proche.seq), if (proche.seq > e.seq) proche.utc else e.utcMillis,
                niveau ?: proche.niveau, listOf(proche.seq, e.seq), false,
                PrecisionsAcces(accesUtc, a.accesElapsedMs - proche.ms, a.dureeMs, a.etatApp))
        }
    }

    /**
     * Règles volume et échecs sur un événement réseau. L'horloge est celle de l'événement
     * (elapsedRealtime du téléphone) et une fenêtre ne vaut que pour un démarrage.
     */
    private fun observerReseau(
        e: EvenementJournal, mem: MemoireRecente, r: ReglesReseau,
        constater: (String, String, String, IdentiteActeur?, String, Long, Long, String?, List<Long>, Boolean, PrecisionsAcces?) -> Unit
    ) {
        val f = e.donnees[Donnee.FLUX]?.enObjet() ?: return
        val type = f["observation_type"]?.enTexte() ?: return
        val idFlux = f["flow_correlation_id"]?.enTexte() ?: return
        val maintenant = e.elapsedMs
        val paquet = e.paquet?.takeIf { it.isNotEmpty() }

        // ── base et delta d'envoi (même si l'app est inconnue : la base sert au prochain relevé) ──
        var delta = 0L
        when (type) {
            "FLOW_OPEN" -> mem.bases[idFlux] = MemoireRecente.Base(e.bootId, 0L, maintenant)
            "FLOW_UPDATE", "FLOW_CLOSED" -> {
                val tx = f["tx_bytes"]?.enEntier()
                val avant = mem.bases.remove(idFlux)
                if (tx != null && avant != null && avant.bootId == e.bootId && tx >= avant.tx &&
                    maintenant >= avant.ms && maintenant - avant.ms <= r.fenetreMs) delta = tx - avant.tx
                if (tx != null && type == "FLOW_UPDATE") mem.bases[idFlux] = MemoireRecente.Base(e.bootId, tx, maintenant)
            }
        }
        while (mem.bases.size > MemoireRecente.BASES_MAX) mem.bases.remove(mem.bases.keys.first())
        if (paquet == null) return

        val ident = identiteDuFlux(f, paquet)
        val niveau = niveauDe(e)

        // ── volume : passage du seuil, réarmement sous le seuil ──
        val fv = fenetre(mem.volume, paquet, e.bootId)
        fv.elaguer(maintenant, r.fenetreMs)
        if (fv.total() < r.volumeOctets) fv.dessus = false
        if (delta > 0) {
            fv.ajouter(maintenant, delta, e.seq)
            if (!fv.dessus && fv.total() >= r.volumeOctets) {
                fv.dessus = true
                constater(RAISON_VOLUME_ENVOYE, Gravite.AVERTISSEMENT, paquet, ident ?: identiteSure(paquet), SUJET_VOLUME,
                    e.seq, e.utcMillis, niveau, fv.seqs(), true, null)
            }
        }

        // ── échecs : par app + destination ; un chemin réussi vers la même destination annule ──
        if (type != "FLOW_UPDATE" && type != "FLOW_CLOSED") return
        val dest = destinationAdresse(f) ?: return
        val cle = "$paquet|$dest"
        val resultat = f["result"]?.enTexte()
        val tx = f["tx_bytes"]?.enEntier() ?: 0L
        val rx = f["rx_bytes"]?.enEntier() ?: 0L
        val fe = fenetre(mem.echecs, cle, e.bootId)
        fe.elaguer(maintenant, r.fenetreMs)
        if (fe.total() < r.echecsSeuil) fe.dessus = false
        if (resultat in RESULTATS_ECHEC) {
            // Une erreur LOCALE du tunnel (code 4) ou de l'envoi vers l'app (code 6) n'est pas un échec du chemin.
            val echecChemin = resultat == "injoignable" || f["error_code"]?.enEntier() == CODE_ERREUR_SOCKET
            if (type != "FLOW_CLOSED" || !echecChemin) return
            fe.ajouter(maintenant, 1L, e.seq)
            val ok = mem.succes[cle]?.let { (boot, ms) -> boot == e.bootId && maintenant - ms <= r.fenetreMs } == true
            if (!ok && !fe.dessus && fe.total() >= r.echecsSeuil) {
                fe.dessus = true
                constater(RAISON_ECHECS_RESEAU, Gravite.AVERTISSEMENT, paquet, ident ?: identiteSure(paquet), dest,
                    e.seq, e.utcMillis, niveau, fe.seqs(), true, null)
            }
        } else if (resultat != "reinitialise" && tx > 0 && rx > 0) {
            mem.succes.remove(cle)
            mem.succes[cle] = e.bootId to maintenant
            while (mem.succes.size > MemoireRecente.FENETRES_MAX) mem.succes.remove(mem.succes.keys.first())
        }
    }

    private fun fenetre(table: LinkedHashMap<String, MemoireRecente.Fenetre>, cle: String, bootId: String): MemoireRecente.Fenetre {
        val f = table[cle]
        if (f != null && f.bootId == bootId) {
            // Ordre d'usage : la fenêtre la moins récemment servie sort en premier si la borne est atteinte.
            table.remove(cle); table[cle] = f
            return f
        }
        val neuve = MemoireRecente.Fenetre(bootId)
        table.remove(cle); table[cle] = neuve
        while (table.size > MemoireRecente.FENETRES_MAX) table.remove(table.keys.first())
        return neuve
    }

    /** Retire de la mémoire ce qui est trop ancien, d'un autre démarrage, ou au-delà des bornes. */
    private fun elaguer(mem: MemoireRecente, paquet: String, bootId: String, plusRecent: Long, retentionMs: Long) {
        val limite = plusRecent - retentionMs
        mem.flux[paquet]?.let { f ->
            f.removeAll { it.bootId != bootId || it.ms < limite }
            while (f.size > MemoireRecente.PAR_ACTEUR_MAX) f.removeFirst()
        }
        mem.acces[paquet]?.removeAll { it.bootId != bootId || it.ms < limite }
        while (mem.flux.size > MemoireRecente.ACTEURS_MAX) mem.flux.remove(mem.flux.keys.first())
        while (mem.acces.size > MemoireRecente.ACTEURS_MAX) mem.acces.remove(mem.acces.keys.first())
    }

    companion object {
        /** Sujet des groupes de la règle d'origine. */
        const val SUJET_SEUIL = "evenements"

        /** Sujet des groupes volume : tout l'envoi de l'app, toutes destinations. */
        const val SUJET_VOLUME = "envoi"

        /** Résultats de fermeture qui ne sont jamais un succès (3 = fermeture normale). */
        val RESULTATS_ECHEC = setOf("erreur", "injoignable")

        /**
         * Seul code « erreur » compté comme échec du chemin : erreur du socket vers internet
         * (connexion refusée, coupée, tuyau rompu). Les codes 4 (erreur interne du tunnel) et
         * 6 (envoi vers l'app impossible) sont locaux. « injoignable » (8) compte toujours.
         */
        const val CODE_ERREUR_SOCKET = 5L

        /**
         * Destination par ADRESSE (jamais par nom : un échec n'a souvent pas de nom TLS, un succès
         * en a un ; le nom séparerait les deux) : « adresse:port protocole ».
         */
        fun destinationAdresse(f: Map<String, ValeurJson>): String? {
            val ip = f["remote_ip"]?.enTexte() ?: return null
            val port = f["port"]?.enEntier() ?: return null
            val proto = f["protocol"]?.enTexte() ?: return null
            return "$ip:$port $proto"
        }

        /**
         * Instants MESURÉS d'un flux (jamais « le flux était ouvert à ce moment ») : ouverture,
         * premier envoi, première réception, dernier paquet. Un flux réinitialisé localement
         * (RST fabriqué par le tunnel) n'est pas un échange avec le réseau : aucun instant.
         */
        fun instantsMesures(f: Map<String, ValeurJson>): List<Long> {
            if (f["result"]?.enTexte() == "reinitialise") return emptyList()
            val type = f["observation_type"]?.enTexte()
            val cles = when (type) {
                "FLOW_OPEN" -> listOf("first_observed_elapsed_ms")
                "FLOW_UPDATE", "FLOW_CLOSED" -> listOf("first_outbound_elapsed_ms", "first_inbound_elapsed_ms", "last_packet_elapsed_ms")
                else -> emptyList()
            }
            return cles.mapNotNull { f[it]?.enEntier()?.takeIf { v -> v > 0L } }.distinct()
        }

        /** Identité forte lue dans le flux (app_identity), ou null si incomplète ou autre paquet. */
        fun identiteDuFlux(f: Map<String, ValeurJson>, paquet: String): IdentiteActeur? {
            val i = f["app_identity"]?.enObjet() ?: return null
            if (i["package_name"]?.enTexte() != paquet) return null
            val uid = i["uid"]?.enEntier()?.toInt() ?: return null
            val version = i["version_code"]?.enEntier() ?: return null
            val install = i["first_install_ms"]?.enEntier() ?: return null
            val signataire = i["current_signer_sha256"]?.enListe()?.firstOrNull()?.enTexte()
            return IdentiteActeur(uid, signataire, version, install)
        }

        /** Garde le premier, puis les plus récents (au plus [CodecCorrelation.PREUVES_MAX]). */
        fun garderPreuves(avant: List<Long>, ajout: List<Long>): List<Long> {
            val tout = (avant + ajout).distinct().sorted()
            if (tout.size <= CodecCorrelation.PREUVES_MAX) return tout
            return listOf(tout.first()) + tout.takeLast(CodecCorrelation.PREUVES_MAX - 1)
        }
    }
}

/** Destination d'un flux en texte court : nom TLS, sinon question DNS, sinon adresse ; port et protocole. */
object SujetFlux {
    fun destination(f: Map<String, ValeurJson>): String {
        val hote = f["tls_sni"]?.enTexte() ?: f["dns_question"]?.enTexte() ?: f["remote_ip"]?.enTexte() ?: "?"
        val port = f["port"]?.enEntier()
        val proto = f["protocol"]?.enTexte() ?: "?"
        return if (port != null) "$hote:$port $proto" else "$hote $proto"
    }
}

/** Stockage en mémoire, pour les épreuves (même contrat : atomique, rien si échec). */
class StockageCorrelationMemoire(
    private var etat: EtatCorrelation = EtatCorrelation()
) : StockageCorrelation {
    /** Nombre d'engagements à faire échouer (injection de panne pour les épreuves). */
    var pannesAVenir: Int = 0

    /** Journal durable simulé : numéros de séquence écrits, dans l'ordre. */
    val journal: MutableList<Long> = mutableListOf()

    override fun charger(): EtatCorrelation = etat

    override fun engager(lot: List<EvenementJournal>, nouvelEtat: EtatCorrelation) {
        if (pannesAVenir > 0) {
            pannesAVenir--
            throw ErreurEngagement("panne injectée")
        }
        // Commit atomique : journal et état changent ensemble.
        journal += lot.map { it.seq }
        etat = nouvelEtat
    }
}
