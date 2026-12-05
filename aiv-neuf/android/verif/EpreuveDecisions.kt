// EpreuveDecisions.kt — AV12 à AV15 : pedigree et moteur de décisions R1 à R7 (manifeste AIV v1.6).
package com.jaivu.aiv.verif

import com.jaivu.aiv.coeur.CertitudeFiche
import com.jaivu.aiv.coeur.CleMoyenne
import com.jaivu.aiv.coeur.MoyennesAuBaton
import com.jaivu.aiv.coeur.ChangementPedigree
import com.jaivu.aiv.coeur.CorrectionFiche
import com.jaivu.aiv.coeur.Domaines
import com.jaivu.aiv.coeur.FaitJuge
import com.jaivu.aiv.coeur.FichePedigree
import com.jaivu.aiv.coeur.IssueRegle
import com.jaivu.aiv.coeur.MoteurDecisions
import com.jaivu.aiv.coeur.MoyenAds
import com.jaivu.aiv.coeur.RegistrePedigree
import com.jaivu.aiv.coeur.RegleDecision
import com.jaivu.aiv.coeur.ReglesDecisions
import com.jaivu.aiv.coeur.RessourceSensible
import com.jaivu.aiv.coeur.RolePedigree
import com.jaivu.aiv.coeur.VerdictDecision
import java.io.File

object EpreuveDecisions {

    private fun lireConfig(): String {
        val chemins = listOf("app/src/main/assets/catalogues/regles-decisions.json",
            "../app/src/main/assets/catalogues/regles-decisions.json")
        val f = chemins.map { File(it) }.firstOrNull { it.isFile } ?: throw IllegalStateException("regles-decisions.json introuvable")
        return f.readText()
    }

    private fun fiche(
        paquet: String, roles: Set<RolePedigree>, regles: ReglesDecisions,
        certitude: CertitudeFiche = CertitudeFiche.SURE, version: Long = 1L,
        permissions: Set<String> = emptySet(), vues: Set<String> = emptySet()
    ) = FichePedigree(paquet, version, setOf("aa11"), roles, permissions, emptySet(),
        regles.domainesEditeur(paquet), certitude, vues)

    @JvmStatic
    fun main(args: Array<String>) {
        val h = Harnais("Moteur de décisions R1–R7 et pedigree (AV12–AV15)")
        val regles = ReglesDecisions.lire(lireConfig())
        val m = MoteurDecisions(regles)

        // La config livrée : interrupteurs tous à off, R6 muette, ordre des priorités du 22 nov.
        h.verifier("interrupteurs tous à off au départ", regles.interrupteurs.values.none { it })
        h.egal("ordre des priorités R6>R3>R7>R4>R5>R1>R2",
            listOf("R6", "R3", "R7", "R4", "R5", "R1", "R2"), RegleDecision.values().sortedByDescending { it.priorite }.map { it.name })
        h.egal("op AppOps du micro → micro", RessourceSensible.MICRO, regles.ressourceDeOp("android:record_audio"))
        h.verifier("famille → *.aiv.soy", Domaines.correspond("apigateway.aiv.soy", regles.domainesEditeur("com.jarvis.jaiview")))
        h.verifier("pas de sous-chaîne trompeuse", !Domaines.correspond("evilaiv.soy", listOf("*.aiv.soy")))

        // 1. Jarvis : micro devant toi + notre passerelle → ALLOW (anomalie n° 58).
        val jarvis = fiche("com.jarvis.jaiview", setOf(RolePedigree.VOIX, RolePedigree.ASSISTANT), regles)
        val d1 = m.juger(FaitJuge(1, 0, "com.jarvis.jaiview", "Jarvis", jarvis, protegee = true,
            ressource = RessourceSensible.MICRO, etatApp = "top-tpd", destination = "apigateway.aiv.soy",
            octetsEnvoyes = 4_000, dansInventaire = true))
        h.egal("Jarvis micro + aiv.soy → ALLOW", VerdictDecision.ALLOW, d1.verdict)
        h.verifier("ALLOW n'est pas un constat", !d1.constat)
        h.verifier("phrases sans nom de règle ni code", !Regex("\\bR[1-7]\\b|top|tpd").containsMatchIn(d1.quoi + d1.pourquoi))

        // 2. ChatGPT devant toi + micro, mais ça part chez Anthropic → R1 WATCH.
        val chatgpt = fiche("com.openai.chatgpt", setOf(RolePedigree.ASSISTANT, RolePedigree.VOIX), regles)
        val d2 = m.juger(FaitJuge(2, 0, "com.openai.chatgpt", "ChatGPT", chatgpt, ressource = RessourceSensible.MICRO,
            etatApp = "top", destination = "api.anthropic.com", octetsEnvoyes = 30_000, dansInventaire = true, seulementCorrele = true))
        h.egal("ChatGPT → Anthropic : WATCH", VerdictDecision.WATCH, d2.verdict)
        h.egal("… par R1", RegleDecision.R1, d2.regle)
        h.verifier("… phrase avec la destination", d2.quoi.contains("api.anthropic.com"))
        val d2b = m.juger(FaitJuge(3, 0, "com.openai.chatgpt", "ChatGPT", chatgpt, destination = "chatgpt.com",
            octetsEnvoyes = 30_000, dansInventaire = true))
        h.egal("ChatGPT → chatgpt.com : ALLOW", VerdictDecision.ALLOW, d2b.verdict)

        // 3. App photo en arrière-plan + micro → R3 DENIED (AV14 : toutes les apps).
        val photo = fiche("com.exemple.photo", setOf(RolePedigree.PHOTO), regles)
        val d3 = m.juger(FaitJuge(4, 0, "com.exemple.photo", "Photo", photo, ressource = RessourceSensible.MICRO, etatApp = "bg"))
        h.egal("photo + micro en arrière-plan → DENIED", VerdictDecision.DENIED, d3.verdict)
        h.egal("… par R3", RegleDecision.R3, d3.regle)
        h.egal("… aurait été fait : retrait AppOps", MoyenAds.RETRAIT_APPOPS, d3.ceQuiAuraitEteFait)
        h.verifier("… interrupteurs à off : rien d'appliqué", !d3.appliquee)
        h.verifier("… action permise (app non protégée)", d3.actionPermise)
        val d3cam = m.juger(FaitJuge(5, 0, "com.exemple.photo", "Photo", photo, ressource = RessourceSensible.CAMERA, etatApp = "bg"))
        h.egal("photo + caméra en arrière-plan : prévu → ALLOW", VerdictDecision.ALLOW, d3cam.verdict)

        // 4. Firefox (navigateur) + micro devant toi → ALLOW.
        val firefox = fiche("org.mozilla.firefox", setOf(RolePedigree.NAVIGATEUR), regles)
        val d4 = m.juger(FaitJuge(6, 0, "org.mozilla.firefox", "Firefox", firefox, ressource = RessourceSensible.MICRO, etatApp = "top"))
        h.egal("Firefox + micro devant toi → ALLOW", VerdictDecision.ALLOW, d4.verdict)

        // 5. Fiche devinée → jamais DENIED.
        val devinee = fiche("com.exemple.photo", setOf(RolePedigree.PHOTO), regles, CertitudeFiche.DEVINEE)
        val d5 = m.juger(FaitJuge(7, 0, "com.exemple.photo", null, devinee, ressource = RessourceSensible.MICRO, etatApp = "bg"))
        h.egal("fiche devinée → WATCH", VerdictDecision.WATCH, d5.verdict)
        h.verifier("… marqué adouci, sans moyen proposé", d5.adouci && d5.ceQuiAuraitEteFait == null)
        val corrigee = devinee.corrigee(CorrectionFiche(setOf(RolePedigree.PHOTO), null, "erick:essai", 1L))
        h.egal("fiche corrigée par Erick → sûre → DENIED", VerdictDecision.DENIED,
            m.juger(FaitJuge(8, 0, "com.exemple.photo", null, corrigee, ressource = RessourceSensible.MICRO, etatApp = "bg")).verdict)

        // 6. App protégée DENIED → action interdite, verdict inchangé (règle d'or).
        val termuxFiche = fiche("com.termux", setOf(RolePedigree.AUTRE), regles)
        val d6 = m.juger(FaitJuge(9, 0, "com.termux", "Termux", termuxFiche, protegee = true,
            ressource = RessourceSensible.MICRO, etatApp = "bg"))
        h.egal("protégée : même verdict DENIED", VerdictDecision.DENIED, d6.verdict)
        h.verifier("… action_permise = false", !d6.actionPermise)
        h.verifier("… jamais appliquée, même interrupteur à on", !MoteurDecisions(regles.copy(interrupteurs =
            VerdictDecision.values().associateWith { true })).juger(FaitJuge(9, 0, "com.termux", null, termuxFiche, protegee = true,
            ressource = RessourceSensible.MICRO, etatApp = "bg")).appliquee)

        // 7. R7 : permissions changées à la mise à jour.
        val v1 = fiche("com.exemple.jeu", setOf(RolePedigree.AUTRE), regles, version = 10, permissions = setOf("android.permission.INTERNET"))
        val v2 = fiche("com.exemple.jeu", setOf(RolePedigree.AUTRE), regles, version = 11,
            permissions = setOf("android.permission.INTERNET", "android.permission.READ_CONTACTS"))
        val ch = ChangementPedigree.comparer(v1, v2)
        h.verifier("comparateur : READ_CONTACTS ajoutée", ch != null && ch.permissionsAjoutees == setOf("android.permission.READ_CONTACTS"))
        val d7 = m.juger(FaitJuge(10, 0, "com.exemple.jeu", "Jeu", v2, ficheAvant = v1))
        h.egal("R7 : verdict de la règle WATCH", VerdictDecision.WATCH, d7.verdictRegle)
        h.egal("… par R7", RegleDecision.R7, d7.regle)
        h.egal("… premier coup à 4,5/6 = 75 % → DENIED final", VerdictDecision.DENIED, d7.verdict)
        h.egal("… aurait été fait : arrêt forcé (moyen de la moyenne)", MoyenAds.ARRET_FORCE, d7.ceQuiAuraitEteFait)
        h.verifier("… phrase lisible", d7.quoi.contains("READ_CONTACTS"))
        val reg = RegistrePedigree()
        h.nul("registre : première fiche, pas de précédente", reg.enregistrer(v1))
        h.egal("registre : la mise à jour rend la précédente", 10L, reg.enregistrer(v2)?.versionCode)
        h.verifier("registre : adresse nouvelle = NEW_FOR_APP", reg.noterDestination(v2.cle, "cdn.exemple.com"))
        h.verifier("registre : la même ensuite = connue", !reg.noterDestination(v2.cle, "CDN.exemple.com."))

        // 8. R5 au seuil, Termux compris (aucune exemption).
        val seuil = regles.seuilOctetsEnvoyes
        val d8 = m.juger(FaitJuge(11, 0, "com.termux", "Termux", termuxFiche.copy(adressesVues = setOf("github.com")), protegee = true,
            destination = "github.com", octetsEnvoyes = seuil, dansInventaire = true))
        h.egal("R5 au seuil, Termux compris → WATCH", VerdictDecision.WATCH, d8.verdict)
        h.egal("… par R5", RegleDecision.R5, d8.regle)
        val d8b = m.juger(FaitJuge(12, 0, "com.termux", "Termux", termuxFiche.copy(adressesVues = setOf("github.com")), protegee = true,
            destination = "github.com", octetsEnvoyes = seuil - 1, dansInventaire = true))
        h.egal("sous le seuil → ALLOW", VerdictDecision.ALLOW, d8b.verdict)

        // 9. Fait manquant → indécidable, jamais « non ».
        val d9 = m.juger(FaitJuge(13, 0, "com.exemple.photo", null, photo, ressource = RessourceSensible.MICRO, etatApp = null))
        h.egal("état inconnu → R3 indécidable", IssueRegle.INDECIDABLE, d9.issues[RegleDecision.R3])
        h.egal("… WATCH « observation insuffisante »", VerdictDecision.WATCH, d9.verdict)
        h.verifier("… pas compté comme constat", !d9.constat)
        val d9b = m.juger(FaitJuge(14, 0, "com.inconnue", null, null, destination = "x.exemple.net", octetsEnvoyes = 10, dansInventaire = null))
        h.egal("sans fiche ni inventaire : R1 et R4 indécidables",
            listOf(IssueRegle.INDECIDABLE, IssueRegle.INDECIDABLE), listOf(d9b.issues[RegleDecision.R1], d9b.issues[RegleDecision.R4]))
        h.egal("contacts sans synchro observable → indécidable", IssueRegle.INDECIDABLE,
            m.juger(FaitJuge(15, 0, "com.exemple.jeu", null, v2, lectureContacts = true)).issues[RegleDecision.R2])

        // 10. Interrupteurs : off → rien d'appliqué mais « aurait été fait » ; R4 l'emporte sur R1 (priorité).
        val d10 = m.juger(FaitJuge(16, 0, "com.inconnue", null, fiche("com.inconnue", setOf(RolePedigree.AUTRE), regles),
            destination = "x.exemple.net", octetsEnvoyes = 10, dansInventaire = false))
        h.egal("app hors inventaire → R4 DENIED (avant R1)", RegleDecision.R4, d10.regle)
        h.egal("… aurait été fait : suspension", MoyenAds.SUSPENSION, d10.ceQuiAuraitEteFait)
        h.verifier("… off : rien d'appliqué", !d10.appliquee)
        val on = MoteurDecisions(regles.copy(interrupteurs = mapOf(VerdictDecision.ALLOW to false,
            VerdictDecision.WATCH to false, VerdictDecision.DENIED to true)))
        h.verifier("interrupteur deny à on → appliquée", on.juger(FaitJuge(16, 0, "com.inconnue", null,
            fiche("com.inconnue", setOf(RolePedigree.AUTRE), regles), destination = "x.exemple.net", octetsEnvoyes = 10,
            dansInventaire = false)).appliquee)
        h.verifier("révision du moteur portée par la décision", d10.revisionMoteur == regles.revision)

        // R6 : liste surveillée.
        val r6 = MoteurDecisions(regles.copy(domainesSurveilles = listOf("traqueur.exemple")))
        h.egal("R6 → DENIED", RegleDecision.R6, r6.juger(FaitJuge(17, 0, "com.openai.chatgpt", null, chatgpt,
            destination = "a.traqueur.exemple", octetsEnvoyes = 1, dansInventaire = true)).regle)

        // Lecture stricte : un champ inconnu de verdict ou un rôle inventé refuse tout le fichier.
        var refus = 0
        try { ReglesDecisions.lire(lireConfig().replace("\"photo\", \"appel\"", "\"photo\", \"licorne\"")) } catch (_: IllegalArgumentException) { refus++ }
        try { ReglesDecisions.lire(lireConfig().replace("\"aiv-decisions/1\"", "\"aiv-decisions/0\"")) } catch (_: IllegalArgumentException) { refus++ }
        try { ReglesDecisions.lire("{") } catch (_: IllegalArgumentException) { refus++ }
        h.egal("config fausse refusée (3 cas)", 3, refus)

        // Moyenne au bâton (Erick, 3 déc.) : note = priorité / 100, moyenne en % de 6, zones de la config.
        h.egal("zones lues de la config", listOf(33.0, 66.0), listOf(regles.allowMaxPct, regles.denyMinPct))
        fun ficheX(p: String) = fiche(p, setOf(RolePedigree.AUTRE), regles)
        fun coupR4(p: String, seq: Long) = FaitJuge(seq, 0, p, null, ficheX(p), destination = "x.exemple.net", octetsEnvoyes = 10, dansInventaire = false)
        fun coupR1(p: String, seq: Long) = FaitJuge(seq, 0, p, null, ficheX(p), destination = "x.exemple.net", octetsEnvoyes = 10, dansInventaire = true)
        fun coupR3(p: String, seq: Long) = FaitJuge(seq, 0, p, null, ficheX(p), ressource = RessourceSensible.MICRO, etatApp = "bg")
        val mo = MoyennesAuBaton()
        for (i in 1..10) m.juger(coupR4("app.a", i.toLong()), mo)
        val a = m.juger(coupR3("app.a", 11), mo)
        h.verifier("a) 10 × 4 puis R3 : ≥ 66 % → DENIED", a.verdict == VerdictDecision.DENIED && (a.moyennePct ?: 0.0) >= 66.0,
            "moyenne ${a.moyennePct}")
        h.egal("a) … notée 11 fois", 11, a.foisNotee)
        for (i in 1..10) m.juger(coupR1("app.b", i.toLong()), mo)
        val b = m.juger(coupR3("app.b", 11), mo)
        h.egal("b) 10 × 2 puis R3 : WATCH, il glisse", VerdictDecision.WATCH, b.verdict)
        h.verifier("b) … moyenne d'environ 40 %", (b.moyennePct ?: 0.0) in 35.0..42.0, "moyenne ${b.moyennePct}")
        h.egal("b) … la règle, elle, disait DENIED", VerdictDecision.DENIED, b.verdictRegle)
        h.verifier("b) … la phrase cite la moyenne en mots", b.pourquoi.contains("quelques fois"))
        for (i in 1..10) m.juger(coupR3("app.c", i.toLong()), mo)
        val c = m.juger(coupR4("app.c", 11), mo)
        h.egal("c) toujours DENIED, puis un coup à 4 : reste DENIED", VerdictDecision.DENIED, c.verdict)
        val d = r6.juger(FaitJuge(1, 0, "app.d", null, ficheX("app.d"), destination = "a.traqueur.exemple",
            octetsEnvoyes = 1, dansInventaire = true), MoyennesAuBaton())
        h.verifier("d) premier coup R6 seul : 100 % → DENIED", d.verdict == VerdictDecision.DENIED && d.moyennePct == 100.0 && d.foisNotee == 1)
        val avantAllow = mo.de(CleMoyenne("app.a", "aa11")).fois
        val nonNote = m.juger(FaitJuge(12, 0, "app.a", null, ficheX("app.a").copy(adressesVues = setOf("ok.exemple.net")),
            destination = "ok.exemple.net", octetsEnvoyes = 10, dansInventaire = true), mo)
        h.verifier("non noté (ALLOW) : ne compte pas", nonNote.verdict == VerdictDecision.ALLOW && nonNote.foisNotee == 0 &&
            mo.de(CleMoyenne("app.a", "aa11")).fois == avantAllow)
        val insuff = m.juger(FaitJuge(13, 0, "app.a", null, ficheX("app.a"), ressource = RessourceSensible.MICRO, etatApp = null), mo)
        h.verifier("non noté (insuffisant) : ne compte pas", !insuff.constat && mo.de(CleMoyenne("app.a", "aa11")).fois == avantAllow)
        val devX = fiche("app.e", setOf(RolePedigree.AUTRE), regles, CertitudeFiche.DEVINEE)
        val e = m.juger(FaitJuge(1, 0, "app.e", null, devX, ressource = RessourceSensible.MICRO, etatApp = "bg"), mo)
        h.verifier("fiche devinée : jamais DENIED final, même à 83 %", e.verdict == VerdictDecision.WATCH && e.adouci)
        val g = m.juger(coupR3("com.termux", 1).copy(protegee = true), mo)
        h.verifier("protégée : DENIED final, action interdite, aurait été fait rempli",
            g.verdict == VerdictDecision.DENIED && !g.actionPermise && !g.appliquee && g.ceQuiAuraitEteFait != null &&
                g.revisionMoteur == regles.revision)
        val relue = MoyennesAuBaton.deJson(mo.versJson())
        h.egal("moyennes : JSON relu à l'identique", mo.toutes(), relue.toutes())
        var refusM = 0
        try { MoyennesAuBaton.deJson("{}") } catch (_: IllegalArgumentException) { refusM++ }
        h.egal("moyennes : JSON faux refusé", 1, refusM)

        val code = h.bilan()
        if (code != 0) kotlin.system.exitProcess(code)
    }
}
