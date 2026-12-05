// MoteurDecisions.kt — AV13 et AV14 (manifeste AIV v1.6, signé par Erick au n° 13480) : les règles R1 à R7 du 22 nov.
//
// Référence : aiv-neuf/REFERENCE-MOTEUR-CORRELATION-CLOUD.md §3 (validée par Erick le 22 nov.). Écrit à neuf.
//
//   Règle  Priorité  Décision  Ce qu'elle teste
//   R6     600       DENIED    le nom de la destination est sur la liste des domaines surveillés (liste vide = muette)
//   R3     500       DENIED    caméra ou micro pris alors que l'app n'est PAS devant l'utilisateur, et que son pedigree
//                              ne le prévoit pas. AV14 : TOUTES les apps, plus seulement les apps système
//   R7     450       WATCH     pedigree changé à la mise à jour (permissions, composants exportés, signataires)
//   R4     400       DENIED    trafic d'une app absente de l'inventaire (file d'approbation)
//   R5     300       WATCH     octets envoyés ≥ seuil fixe, POUR TOUTES LES APPS, Termux compris
//   R1     200       WATCH     destination ni chez l'éditeur de l'app, ni déjà vue pour cette version
//   R2     100       WATCH     lecture des contacts sans la synchronisation attendue
//
// Principes (Erick, 22 nov. et 3 déc.) :
//   * la priorité la plus haute parmi les règles DÉCLENCHÉES donne le verdict ;
//   * « inconnu » ne devient JAMAIS « non » : un fait manquant rend la règle INDÉCIDABLE ;
//   * aucune règle déclenchée et tout décidé : ALLOW. Aucune règle déclenchée mais au moins une indécidable : WATCH
//     « observation insuffisante », qui n'est PAS compté comme constat ;
//   * une fiche DEVINÉE, ou un écart seulement CORRÉLÉ dans le temps, ne donne jamais DENIED : WATCH au plus ;
//   * règle d'or : aucune exemption par app. Une app protégée est jugée comme les autres ; seule l'ACTION lui est
//     interdite (actionPermise = false) ;
//   * AV17 : chaque décision dit « ce qui aurait été fait » (le moyen d'ADS proposé). Rien n'est exécuté ici. Un
//     interrupteur par verdict (config, tout à off au départ) dit si ADS pourrait l'appliquer pour vrai ;
//   * AV19 : chaque décision porte la révision du moteur qui l'a produite (le rejeu recalcule les décisions, jamais
//     les événements) ;
//   * AV15 : deux phrases simples par décision, tirées des gabarits de la config. Pas de nom de règle, pas de code.
//
// LA MOYENNE AU BÂTON (décision d'Erick, 3 déc.)
//   * Chaque fois qu'une app se fait noter (une règle déclenchée), elle reçoit une note = priorité / 100 de la règle :
//     R2 = 1, R1 = 2, R5 = 3, R4 = 4, R7 = 4,5, R3 = 5, R6 = 6. Le maximum est 6.
//   * Sa moyenne au bâton = somme des notes / nombre de fois notée, en % de 6. L'événement courant y compte.
//   * Le verdict FINAL d'un événement noté est la zone de sa moyenne (bornes dans la config, « zones_moyenne ») :
//     ≤ 33 % ALLOW ; entre les deux WATCH ; ≥ 66 % DENIED. Une app qui glisse remonte ; une app souvent prise reste
//     DENIED même sur un coup plus léger, parce que sa moyenne ne baisse pas.
//   * Un événement NON noté (ALLOW décidé, ou WATCH « observation insuffisante ») ne compte pas dans la moyenne.
//   * La moyenne se bâtit UNIQUEMENT sur ce que l'app FAIT (les événements observés), JAMAIS sur les permissions qu'elle
//     déclare. Erick : « c'est versus ce qu'elle en fait ». Une permission déclarée n'est pas un coup.
//   * Elle est tenue par app (paquet + signataire), dans un objet pur sérialisable : on la persiste, et le rejeu (AV19)
//     la recalcule depuis zéro.
//   * Ce qui ne change pas : une fiche devinée ou un écart seulement corrélé ne donne jamais DENIED final ; une app
//     protégée n'a jamais d'action ; les interrupteurs restent à off ; « ce qui aurait été fait » est rempli.
package com.jaivu.aiv.coeur

/** Les verdicts du 22 nov. : ça passe, on regarde, bloc. */
enum class VerdictDecision(val cle: String) { ALLOW("allow"), WATCH("watch"), DENIED("deny") }

/** Les sept règles, avec leur priorité et leur décision validées le 22 nov. */
enum class RegleDecision(val priorite: Int, val decision: VerdictDecision) {
    R6(600, VerdictDecision.DENIED),
    R3(500, VerdictDecision.DENIED),
    R7(450, VerdictDecision.WATCH),
    R4(400, VerdictDecision.DENIED),
    R5(300, VerdictDecision.WATCH),
    R1(200, VerdictDecision.WATCH),
    R2(100, VerdictDecision.WATCH)
}

/** Ce qu'une règle conclut d'un fait. Une règle qui ne s'applique pas au fait n'apparaît pas. */
enum class IssueRegle { DECLENCHEE, NON, INDECIDABLE }

/**
 * Un fait à juger, déjà réduit par la couche Android ou par l'import (aucun événement brut ici).
 * Un champ null = « pas observé » : il rend indécidables les règles qui en ont besoin, jamais « non ».
 */
data class FaitJuge(
    val seq: Long,
    val utcMs: Long,
    val paquet: String,
    /** Le nom de l'app à afficher (null = le paquet). */
    val libelle: String? = null,
    /** La fiche de l'app pour la version observée (null = pas de fiche : indécidable pour R1 et R3). */
    val fiche: FichePedigree? = null,
    /** L'app est dans la liste des apps protégées (lue chez ADS). Ne change PAS le verdict. */
    val protegee: Boolean = false,
    /** Accès sensible (AppOps) : la ressource prise, et l'état de l'app à ce moment (« top » = devant toi). */
    val ressource: RessourceSensible? = null,
    val etatApp: String? = null,
    /** Trafic : le nom de la destination (TLS ou DNS), les octets envoyés sur la fenêtre, et l'inventaire. */
    val destination: String? = null,
    val octetsEnvoyes: Long? = null,
    val dansInventaire: Boolean? = null,
    /** Lecture des contacts (R2) et synchronisation attendue (null = pas observable). */
    val lectureContacts: Boolean = false,
    val syncContactsAttendue: Boolean? = null,
    /** La fiche de la version d'avant, quand le fait est une mise à jour (R7). */
    val ficheAvant: FichePedigree? = null,
    /** Vrai si le lien entre les faits ne tient qu'à leur proximité dans le temps. */
    val seulementCorrele: Boolean = false
)

/** Le moyen d'ADS proposé (AV17, AV18). « aucun » = on montre seulement. */
enum class MoyenAds(val cle: String) {
    AUCUN("aucun"),
    RETRAIT_APPOPS("retrait_appops"),
    ARRET_FORCE("arret_force"),
    COUPURE_RESEAU("coupure_reseau"),
    SUSPENSION("suspension");

    companion object {
        fun de(cle: String): MoyenAds? = values().firstOrNull { it.cle == cle }
    }
}

/** La clé d'une moyenne au bâton : une app, un signataire (null = inconnu). */
data class CleMoyenne(val paquet: String, val signataire: String?)

/** La moyenne au bâton d'une app : somme des priorités (note × 100) et nombre de fois notée. */
data class MoyenneAuBaton(val cle: CleMoyenne, val sommePriorites: Long = 0L, val fois: Int = 0) {
    /** Ajoute un coup (une règle déclenchée). */
    fun avec(regle: RegleDecision): MoyenneAuBaton = copy(sommePriorites = sommePriorites + regle.priorite, fois = fois + 1)

    /** La moyenne en % de la note maximale (6) ; null si jamais notée. */
    fun pourcent(): Double? = if (fois == 0) null else sommePriorites.toDouble() / fois / NOTE_MAX_PRIORITE * 100.0

    companion object {
        /** La note maximale (R6 = 6), en priorité (× 100). */
        val NOTE_MAX_PRIORITE: Int = RegleDecision.values().maxOf { it.priorite }
    }
}

/** Toutes les moyennes, par app. Pur, sérialisable en JSON (persistance, puis recalcul au rejeu AV19). */
class MoyennesAuBaton(initiales: Collection<MoyenneAuBaton> = emptyList()) {
    private val parApp = LinkedHashMap<CleMoyenne, MoyenneAuBaton>()
    init { for (m in initiales) parApp[m.cle] = m }

    fun de(cle: CleMoyenne): MoyenneAuBaton = parApp[cle] ?: MoyenneAuBaton(cle)

    /** Note un coup et rend la moyenne à jour (le coup courant compris). */
    fun noter(cle: CleMoyenne, regle: RegleDecision): MoyenneAuBaton {
        val m = de(cle).avec(regle)
        parApp[cle] = m
        return m
    }

    fun toutes(): List<MoyenneAuBaton> = parApp.values.toList()

    fun versJson(): String = Json.ecrire(ValeurJson.Liste(parApp.values.map { m ->
        ValeurJson.Objet(linkedMapOf(
            "paquet" to ValeurJson.Texte(m.cle.paquet),
            "signataire" to (m.cle.signataire?.let { ValeurJson.Texte(it) } ?: ValeurJson.Nul),
            "somme" to ValeurJson.Nombre(m.sommePriorites.toDouble()),
            "fois" to ValeurJson.Nombre(m.fois.toDouble())
        ))
    }))

    companion object {
        /** Relecture stricte : une entrée fausse refuse tout (on recalcule alors au rejeu). */
        fun deJson(texte: String?): MoyennesAuBaton {
            val l = Json.analyser(texte)?.enListe() ?: throw IllegalArgumentException("moyennes: liste attendue")
            return MoyennesAuBaton(l.map { v ->
                val o = v.enObjet()?.let { ObjetJson(it) } ?: throw IllegalArgumentException("moyennes: objet attendu")
                val paquet = o.texte("paquet") ?: throw IllegalArgumentException("moyennes: paquet")
                val somme = o.entier("somme") ?: throw IllegalArgumentException("moyennes: somme")
                val fois = o.entier("fois") ?: throw IllegalArgumentException("moyennes: fois")
                require(somme >= 0 && fois in 0L..Int.MAX_VALUE.toLong()) { "moyennes: bornes" }
                MoyenneAuBaton(CleMoyenne(paquet, o.texte("signataire")), somme, fois.toInt())
            })
        }
    }
}

/** Une décision du moteur. */
data class Decision(
    val seq: Long,
    val utcMs: Long,
    val paquet: String,
    /** Le verdict FINAL : la zone de la moyenne au bâton pour un événement noté, sinon celui de la règle. */
    val verdict: VerdictDecision,
    /** Le verdict de la règle seule (avant la moyenne). */
    val verdictRegle: VerdictDecision,
    /** La moyenne au bâton de l'app en %, le coup courant compris ; null si l'événement n'est pas noté. */
    val moyennePct: Double?,
    /** Nombre de fois que l'app a été notée, le coup courant compris (0 si non noté). */
    val foisNotee: Int,
    /** La règle qui a donné le verdict (null = ALLOW ou observation insuffisante). */
    val regle: RegleDecision?,
    /** L'issue de chaque règle qui s'appliquait au fait. */
    val issues: Map<RegleDecision, IssueRegle>,
    /** Vrai si c'est un constat (faux pour ALLOW et pour « observation insuffisante »). */
    val constat: Boolean,
    /** Vrai si le verdict a été baissé de DENIED à WATCH (fiche devinée ou simple corrélation dans le temps). */
    val adouci: Boolean,
    val revisionMoteur: Int,
    /** AV17 : ce qu'ADS aurait fait. null = rien à faire. */
    val ceQuiAuraitEteFait: MoyenAds?,
    /** Faux pour une app protégée : jamais d'action, même interrupteur à on. */
    val actionPermise: Boolean,
    /** Vrai seulement si l'interrupteur du verdict est à on, l'action permise et un moyen proposé. */
    val appliquee: Boolean,
    /** AV15 : ce qui s'est passé, et pourquoi on te le montre. */
    val quoi: String,
    val pourquoi: String
)

/** Les réglages du moteur, lus de assets/catalogues/regles-decisions.json (schéma aiv-decisions/1). */
data class ReglesDecisions(
    val revision: Int,
    val interrupteurs: Map<VerdictDecision, Boolean>,
    val seuilOctetsEnvoyes: Long,
    val domainesSurveilles: List<String>,
    val opsAppOps: Map<RessourceSensible, Set<String>>,
    val ressourcesPrevues: Map<RessourceSensible, Set<RolePedigree>>,
    val etatsDevant: Set<String>,
    val moyens: Map<RegleDecision, MoyenAds>,
    /** Moyen proposé quand la MOYENNE rend DENIED alors que la règle n'en propose pas. */
    val moyenMoyenneDeny: MoyenAds,
    /** Zones de la moyenne au bâton : ≤ allowMaxPct ALLOW ; ≥ denyMinPct DENIED ; WATCH entre les deux. */
    val allowMaxPct: Double,
    val denyMinPct: Double,
    val editeurs: List<Editeur>,
    val textes: Map<String, Map<String, String>>
) {
    data class Editeur(val nom: String, val paquets: List<String>, val domaines: List<String>)

    /** Les domaines de l'éditeur d'un paquet (« com.jarvis.* » couvre toute la série). Vide = inconnu. */
    fun domainesEditeur(paquet: String): List<String> = editeurs.filter { e ->
        e.paquets.any { m -> if (m.endsWith(".*")) paquet.startsWith(m.dropLast(1)) else m == paquet }
    }.flatMap { it.domaines }

    /** La ressource d'une opération AppOps (« android:record_audio » → micro), ou null si elle n'est pas surveillée. */
    fun ressourceDeOp(op: String): RessourceSensible? = opsAppOps.entries.firstOrNull { op in it.value }?.key

    companion object {
        const val SCHEMA = "aiv-decisions/1"

        /** Lecture stricte : un champ absent, d'un mauvais type ou hors bornes refuse TOUT le fichier. */
        fun lire(texte: String?): ReglesDecisions {
            val o = Json.analyserObjet(texte) ?: throw IllegalArgumentException("decisions: JSON illisible")
            require(o.texte("schema") == SCHEMA) { "decisions: schéma attendu $SCHEMA" }
            val revision = o.entier("revision") ?: throw IllegalArgumentException("decisions: revision")
            require(revision in 1L..1_000_000L) { "decisions: revision hors bornes" }
            val inter = o.objet("interrupteurs") ?: throw IllegalArgumentException("decisions: interrupteurs")
            require(inter.champs.keys == VerdictDecision.values().map { it.cle }.toSet()) { "decisions: interrupteurs allow/watch/deny" }
            val interrupteurs = VerdictDecision.values().associateWith {
                inter.booleen(it.cle) ?: throw IllegalArgumentException("decisions: interrupteur ${it.cle}")
            }
            val seuil = o.entier("r5_seuil_octets_envoyes") ?: throw IllegalArgumentException("decisions: seuil R5")
            require(seuil in 1L..(1L shl 40)) { "decisions: seuil R5 hors bornes" }
            val surveilles = o.listeTextes("r6_domaines_surveilles") ?: throw IllegalArgumentException("decisions: domaines R6")
            val ops = o.objet("ops_appops") ?: throw IllegalArgumentException("decisions: ops_appops")
            val opsAppOps = RessourceSensible.values().associateWith {
                (ops.listeTextes(it.cle) ?: throw IllegalArgumentException("decisions: ops ${it.cle}")).toSet()
            }
            val prevues = o.objet("ressources_prevues") ?: throw IllegalArgumentException("decisions: ressources_prevues")
            val ressourcesPrevues = RessourceSensible.values().associateWith { r ->
                (prevues.listeTextes(r.cle) ?: throw IllegalArgumentException("decisions: prévues ${r.cle}")).map {
                    RolePedigree.de(it) ?: throw IllegalArgumentException("decisions: rôle inconnu $it")
                }.toSet()
            }
            val etatsDevant = (o.listeTextes("etats_devant") ?: throw IllegalArgumentException("decisions: etats_devant")).toSet()
            require(etatsDevant.isNotEmpty()) { "decisions: etats_devant vide" }
            val m = o.objet("moyens") ?: throw IllegalArgumentException("decisions: moyens")
            val moyens = RegleDecision.values().associateWith { r ->
                val cle = m.texte(r.name) ?: throw IllegalArgumentException("decisions: moyen ${r.name}")
                MoyenAds.de(cle) ?: throw IllegalArgumentException("decisions: moyen inconnu $cle")
            }
            val mm = o.texte("moyen_moyenne_deny") ?: throw IllegalArgumentException("decisions: moyen_moyenne_deny")
            val moyenMoyenneDeny = MoyenAds.de(mm)?.takeIf { it != MoyenAds.AUCUN }
                ?: throw IllegalArgumentException("decisions: moyen_moyenne_deny inconnu")
            val z = o.objet("zones_moyenne") ?: throw IllegalArgumentException("decisions: zones_moyenne")
            val allowMax = z.entier("allow_max_pct") ?: throw IllegalArgumentException("decisions: allow_max_pct")
            val denyMin = z.entier("deny_min_pct") ?: throw IllegalArgumentException("decisions: deny_min_pct")
            require(allowMax in 0L..100L && denyMin in 0L..100L && allowMax < denyMin) { "decisions: zones hors bornes" }
            val editeurs = (o.liste("editeurs") ?: throw IllegalArgumentException("decisions: editeurs")).map { v ->
                val e = v.enObjet()?.let { ObjetJson(it) } ?: throw IllegalArgumentException("decisions: éditeur")
                Editeur(
                    e.texte("nom") ?: throw IllegalArgumentException("decisions: éditeur sans nom"),
                    e.listeTextes("paquets") ?: throw IllegalArgumentException("decisions: éditeur sans paquets"),
                    e.listeTextes("domaines") ?: throw IllegalArgumentException("decisions: éditeur sans domaines")
                )
            }
            val t = o.objet("textes") ?: throw IllegalArgumentException("decisions: textes")
            val textes = t.champs.mapValues { (langue, v) ->
                val obj = v.enObjet() ?: throw IllegalArgumentException("decisions: textes $langue")
                obj.mapValues { (cle, x) -> x.enTexte() ?: throw IllegalArgumentException("decisions: texte $langue/$cle") }
            }
            val requises = RegleDecision.values().flatMap { listOf("${it.name}.quoi", "${it.name}.pourquoi") } +
                listOf("ALLOW.quoi", "ALLOW.pourquoi", "INSUFFISANT.quoi", "INSUFFISANT.pourquoi",
                    "MOYENNE.rare", "MOYENNE.parfois", "MOYENNE.souvent") +
                RessourceSensible.values().map { "ressource.${it.cle}" }
            require(textes.containsKey("fr")) { "decisions: textes fr manquants" }
            for ((langue, l) in textes) for (cle in requises) require(l.containsKey(cle)) { "decisions: texte $langue/$cle manquant" }
            return ReglesDecisions(revision.toInt(), interrupteurs, seuil, surveilles, opsAppOps, ressourcesPrevues,
                etatsDevant, moyens, moyenMoyenneDeny, allowMax.toDouble(), denyMin.toDouble(), editeurs, textes)
        }
    }
}

/** Le moteur : pur, sans état. Le même tourne sur le téléphone et dans le cloud. */
class MoteurDecisions(private val regles: ReglesDecisions, private val langue: String = "fr") {

    /** La zone d'une moyenne (en %). */
    fun zone(pct: Double): VerdictDecision = when {
        pct <= regles.allowMaxPct -> VerdictDecision.ALLOW
        pct >= regles.denyMinPct -> VerdictDecision.DENIED
        else -> VerdictDecision.WATCH
    }

    /**
     * Juge un fait. [moyennes] = les moyennes au bâton tenues par l'appelant ; elles sont MISES À JOUR quand le fait
     * est noté. null = une app neuve, jugée seule (sa moyenne est celle de ce seul coup).
     */
    fun juger(f: FaitJuge, moyennes: MoyennesAuBaton? = null): Decision {
        val issues = LinkedHashMap<RegleDecision, IssueRegle>()
        r6(f)?.let { issues[RegleDecision.R6] = it }
        r3(f)?.let { issues[RegleDecision.R3] = it }
        r7(f)?.let { issues[RegleDecision.R7] = it }
        r4(f)?.let { issues[RegleDecision.R4] = it }
        r5(f)?.let { issues[RegleDecision.R5] = it }
        r1(f)?.let { issues[RegleDecision.R1] = it }
        r2(f)?.let { issues[RegleDecision.R2] = it }

        val gagnante = issues.filterValues { it == IssueRegle.DECLENCHEE }.keys.maxByOrNull { it.priorite }
        val actionPermise = !f.protegee
        if (gagnante == null) {
            val insuffisant = issues.isEmpty() || issues.values.any { it == IssueRegle.INDECIDABLE }
            val verdict = if (insuffisant) VerdictDecision.WATCH else VerdictDecision.ALLOW
            val prefixe = if (insuffisant) "INSUFFISANT" else "ALLOW"
            return Decision(f.seq, f.utcMs, f.paquet, verdict, verdict, null, 0, null, issues, constat = false, adouci = false,
                revisionMoteur = regles.revision, ceQuiAuraitEteFait = null, actionPermise = actionPermise, appliquee = false,
                quoi = texte("$prefixe.quoi", f), pourquoi = texte("$prefixe.pourquoi", f))
        }

        // La moyenne au bâton : le coup courant compte ; seulement ce que l'app a FAIT.
        val cleMoyenne = CleMoyenne(f.paquet, f.fiche?.signataires?.minOrNull())
        val moyenne = moyennes?.noter(cleMoyenne, gagnante) ?: MoyenneAuBaton(cleMoyenne).avec(gagnante)
        val pct = moyenne.pourcent() ?: 100.0
        var verdict = zone(pct)
        var adouci = false
        val devinee = f.fiche?.certitudeEffective() == CertitudeFiche.DEVINEE
        if (verdict == VerdictDecision.DENIED && (f.seulementCorrele || (devinee && dependDeLaFiche(gagnante)))) {
            verdict = VerdictDecision.WATCH
            adouci = true
        }
        val moyen = if (verdict == VerdictDecision.DENIED)
            (regles.moyens[gagnante]?.takeIf { it != MoyenAds.AUCUN } ?: regles.moyenMoyenneDeny) else null
        val appliquee = moyen != null && actionPermise && regles.interrupteurs[verdict] == true
        val pourquoi = texte("${gagnante.name}.pourquoi", f) +
            (if (moyenne.fois > 1) " " + texte(when (zone(pct)) {
                VerdictDecision.DENIED -> "MOYENNE.souvent"
                VerdictDecision.WATCH -> "MOYENNE.parfois"
                VerdictDecision.ALLOW -> "MOYENNE.rare"
            }, f) else "")
        return Decision(f.seq, f.utcMs, f.paquet, verdict, gagnante.decision, pct, moyenne.fois, gagnante, issues,
            constat = true, adouci = adouci, revisionMoteur = regles.revision, ceQuiAuraitEteFait = moyen,
            actionPermise = actionPermise, appliquee = appliquee, quoi = texte("${gagnante.name}.quoi", f), pourquoi = pourquoi)
    }

    /** Les règles dont la conclusion repose sur les rôles ou l'éditeur d'une fiche. */
    private fun dependDeLaFiche(r: RegleDecision): Boolean = r == RegleDecision.R3 || r == RegleDecision.R1

    private fun r6(f: FaitJuge): IssueRegle? {
        val d = f.destination ?: return null
        return if (Domaines.correspond(d, regles.domainesSurveilles)) IssueRegle.DECLENCHEE else IssueRegle.NON
    }

    private fun r3(f: FaitJuge): IssueRegle? {
        val r = f.ressource ?: return null
        val etat = f.etatApp ?: return IssueRegle.INDECIDABLE
        // AppOps peut préciser l'état (« top-tpd ») : « top-… » reste « devant toi ».
        if (regles.etatsDevant.any { etat == it || etat.startsWith("$it-") }) return IssueRegle.NON
        val fiche = f.fiche ?: return IssueRegle.INDECIDABLE
        val prevus = regles.ressourcesPrevues[r].orEmpty()
        return if (fiche.rolesEffectifs().any { it in prevus }) IssueRegle.NON else IssueRegle.DECLENCHEE
    }

    private fun r7(f: FaitJuge): IssueRegle? {
        val avant = f.ficheAvant ?: return null
        val apres = f.fiche ?: return IssueRegle.INDECIDABLE
        val c = ChangementPedigree.comparer(avant, apres) ?: return IssueRegle.INDECIDABLE
        return if (c.vide()) IssueRegle.NON else IssueRegle.DECLENCHEE
    }

    private fun trafic(f: FaitJuge): Boolean = f.destination != null || f.octetsEnvoyes != null

    private fun r4(f: FaitJuge): IssueRegle? {
        if (!trafic(f)) return null
        val dans = f.dansInventaire ?: return IssueRegle.INDECIDABLE
        return if (dans) IssueRegle.NON else IssueRegle.DECLENCHEE
    }

    private fun r5(f: FaitJuge): IssueRegle? {
        if (!trafic(f)) return null
        val o = f.octetsEnvoyes ?: return IssueRegle.INDECIDABLE
        return if (o >= regles.seuilOctetsEnvoyes) IssueRegle.DECLENCHEE else IssueRegle.NON
    }

    private fun r1(f: FaitJuge): IssueRegle? {
        val d = f.destination ?: return null
        val fiche = f.fiche ?: return IssueRegle.INDECIDABLE
        if (fiche.chezEditeur(d) || fiche.dejaVue(d)) return IssueRegle.NON
        return IssueRegle.DECLENCHEE
    }

    private fun r2(f: FaitJuge): IssueRegle? {
        if (!f.lectureContacts) return null
        val sync = f.syncContactsAttendue ?: return IssueRegle.INDECIDABLE
        return if (sync) IssueRegle.NON else IssueRegle.DECLENCHEE
    }

    private fun texte(cle: String, f: FaitJuge): String {
        val l = regles.textes[langue] ?: regles.textes.getValue("fr")
        val gabarit = l[cle] ?: regles.textes.getValue("fr")[cle] ?: cle
        val ressource = f.ressource?.let { l["ressource.${it.cle}"] } ?: ""
        val changement = changementLisible(f)
        return gabarit
            .replace("{app}", f.libelle ?: f.paquet)
            .replace("{ressource}", ressource)
            .replace("{destination}", f.destination ?: "")
            .replace("{octets}", octetsLisibles(f.octetsEnvoyes))
            .replace("{changement}", changement)
    }

    private fun changementLisible(f: FaitJuge): String {
        val avant = f.ficheAvant ?: return ""
        val apres = f.fiche ?: return ""
        val c = ChangementPedigree.comparer(avant, apres) ?: return ""
        val morceaux = ArrayList<String>()
        if (c.permissionsAjoutees.isNotEmpty()) morceaux += "+" + c.permissionsAjoutees.sorted().joinToString(", ") { it.substringAfterLast('.') }
        if (c.permissionsRetirees.isNotEmpty()) morceaux += "−" + c.permissionsRetirees.sorted().joinToString(", ") { it.substringAfterLast('.') }
        if (c.composantsAjoutes.isNotEmpty() || c.composantsRetires.isNotEmpty()) morceaux += "${c.composantsAjoutes.size + c.composantsRetires.size} composant(s)"
        if (c.signatairesChanges) morceaux += if (langue == "fr") "signataire changé" else "new signer"
        return morceaux.joinToString(" ; ")
    }

    private fun octetsLisibles(o: Long?): String = when {
        o == null -> ""
        o >= 1L shl 20 -> "${o / (1L shl 20)} Mo"
        o >= 1L shl 10 -> "${o / (1L shl 10)} Ko"
        else -> "$o o"
    }
}
