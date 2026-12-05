// Épreuve JVM légère de la pastille d'état d'ADS 1.7.0 puis 1.7.1 (26 nov. 2026). Aucune dépendance Android.
// Simule des états de l'inventaire avec le VRAI catalogue (app/src/main/assets/etats-ads.json) et
// vérifie : la bonne couleur, UN signal au changement, AUCUN signal quand rien ne change, le message
// en mots (fr et en, sans code brut, sans « {…} » restant), la commande associée, la péremption,
// le retour au vert, et la validation stricte d'un signal reçu.
// Compilation :  kotlinc $(find core/src/main/kotlin -name '*.kt') verif/EpreuvePastille.kt -d /tmp/x.jar
// Lancement   :  java -cp /tmp/x.jar:<kotlin-stdlib> EpreuvePastilleKt app/src/main/assets/etats-ads.json [maintien-termux.json]
import com.jaivu.ads.core.etat.Catalogue
import com.jaivu.ads.core.etat.CatalogueLecteur
import com.jaivu.ads.core.etat.Commande
import com.jaivu.ads.core.etat.Couleur
import com.jaivu.ads.core.etat.EtatsRecus
import com.jaivu.ads.core.etat.Instant
import com.jaivu.ads.core.etat.MachineEtats
import com.jaivu.ads.core.etat.Memoire
import com.jaivu.ads.core.etat.SignalRecu
import com.jaivu.ads.core.etat.ValidationRecu
import java.io.File

private var ok = 0
private var ko = 0

private fun epreuve(nom: String, bloc: () -> Boolean) {
    val r = try { bloc() } catch (e: Exception) { println("  FAIL $nom : ${e.javaClass.simpleName}: ${e.message}"); ko++; return }
    if (r) { println("  ok   $nom"); ok++ } else { println("  FAIL $nom"); ko++ }
}

private const val BOOT = "b00t"
private fun t(s: Long) = Instant(BOOT, 7, 1_000_000L + s * 1000L, 1_800_000_000_000L + s * 1000L)

/** Une simulation : code, motif, couleur et commande attendues. */
/** Machine démarrée il y a plus que la grâce : on voit les vraies couleurs. */
private fun horsGrace(cat: Catalogue) = MachineEtats(cat, "com.jarvis.ads", emptyMap(), t(0).elapsedMs - (cat.graceS + 1) * 1000L, 0)
/** Machine qui démarre à t(0) : grâce en cours. */
private fun auDemarrage(cat: Catalogue) = MachineEtats(cat, "com.jarvis.ads", emptyMap(), t(0).elapsedMs, 0)

private data class Cas(val code: String, val motif: String, val couleur: Couleur, val commande: Commande, val valeurs: Map<String, Long> = emptyMap())

fun main(args: Array<String>) {
    val cat: Catalogue = CatalogueLecteur.lire(File(args.getOrElse(0) { "app/src/main/assets/etats-ads.json" }).readText())
    println("[catalogue : ${cat.etats.size} états, ${cat.recus.values.sumOf { it.size }} codes reçus]")

    epreuve("chaque motif a un message fr et en, sans code brut") {
        cat.etats.all { d -> d.motifs.values.all { m ->
            listOf("fr", "en").all { l ->
                val txt = com.jaivu.ads.core.etat.Formule.texte(m.texte.en(l), mapOf("age" to 65_000L, "duree" to 3_700_000L, "n" to 3L, "seuil" to 200_000L, "pct" to 81L, "tentative" to 2L), l)
                !txt.contains("{") && !txt.contains(d.code) && !txt.contains("?")
            } } }
    }

    val cas = listOf(
        Cas("ads.gardien", "arrete", Couleur.ORANGE, Commande.GARDIEN_DEMARRER),
        Cas("ads.device_owner", "perdu", Couleur.ROUGE, Commande.NOTIFIER_PERSONNE),
        Cas("ads.tampon", "perdu", Couleur.ROUGE, Commande.REVEIL_IA, mapOf("n" to 1L)),
        Cas("ads.batterie", "non_exemptee", Couleur.JAUNE, Commande.NOTIFIER_PERSONNE),
        Cas("aiv.vie", "muette", Couleur.ORANGE, Commande.TRIO_REVEIL, mapOf("duree" to 200_000L)),
        Cas("aiv.trou", "ouvert", Couleur.JAUNE, Commande.AUCUNE, mapOf("duree" to 60_000L)),
        Cas("jarvis.entree_locale", "fermee", Couleur.ORANGE, Commande.OUVRIR_JARVIS),
        Cas("aiv.relais", "ferme", Couleur.ORANGE, Commande.REVEIL_IA),
        Cas("ads.stockage", "critique", Couleur.JAUNE, Commande.AUCUNE, mapOf("n" to 500_001L, "seuil" to 500_000L)),
        Cas("ads.espace_releves", "proche", Couleur.JAUNE, Commande.NOTIFIER_PERSONNE, mapOf("n" to 2000L)),
        Cas("ads.evenements", "refuse", Couleur.ROUGE, Commande.REVEIL_IA, mapOf("n" to 1L)),
        Cas("ads.lien_shell", "tombe", Couleur.ORANGE, Commande.LIEN_RECONNEXION),
        Cas("aiv.accessibilite", "coupee", Couleur.ORANGE, Commande.NOTIFIER_PERSONNE),
        Cas("termux.claude_code", "absent", Couleur.ORANGE, Commande.MAINTIEN_TERMUX),
        Cas("compagnon.jarvis", "arrete", Couleur.JAUNE, Commande.OUVRIR_JARVIS)
    )
    println("[${cas.size} états simulés]")
    for (c in cas) {
        val m = horsGrace(cat)
        val premier = m.mesurer(c.code, "ok", emptyMap(), t(1))
        epreuve("${c.code} : vert d'abord, un signal (démarrage)") { premier != null && premier.couleur == Couleur.VERT }
        epreuve("${c.code} : vert remesuré = aucun signal") { m.mesurer(c.code, "ok", emptyMap(), t(2)) == null }
        val s = m.mesurer(c.code, c.motif, c.valeurs, t(3))
        epreuve("${c.code}/${c.motif} : couleur ${c.couleur.code}, un seul signal, commande ${c.commande.code}") {
            s != null && s.couleur == c.couleur && s.couleurAvant == Couleur.VERT && s.commande == c.commande && s.seq == 2L
        }
        epreuve("${c.code}/${c.motif} : même mesure = aucun signal") { m.mesurer(c.code, c.motif, c.valeurs, t(4)) == null }
        val v = m.vues(t(5)).first { it.def.code == c.code }
        epreuve("${c.code}/${c.motif} : message en mots (fr, en)") {
            val fr = v.message(cat, "fr"); val en = v.message(cat, "en")
            fr.length > 10 && en.length > 10 && fr != en && !fr.contains('{') && !fr.contains(c.code) && !fr.contains(c.motif.takeIf { it.contains('_') } ?: "§")
        }
        epreuve("${c.code}/${c.motif} : voyant « Inactif » accordé, couleur de l'app au moins ${c.couleur.code}") {
            v.mot(cat, "fr").startsWith("Inacti") && m.couleurApp(t(5)).rang >= c.couleur.rang
        }
        epreuve("${c.code} : retour au vert = un signal") { m.mesurer(c.code, "ok", emptyMap(), t(6))?.couleur == Couleur.VERT }
    }

    println("[règles transversales]")
    epreuve("non mesuré : vert « lancement » pendant la grâce, aucun signal, jaune non mesuré après") {
        val m = auDemarrage(cat)
        val v = m.vues(t(10)).first { it.def.code == "ads.gardien" }
        val pendant = m.evaluer(t(10)).none { it.code == "ads.gardien" }
        val apres = m.evaluer(t(cat.graceS + 1)).firstOrNull { it.code == "ads.gardien" }
        v.couleur == Couleur.VERT && v.motif == MachineEtats.LANCEMENT && pendant && apres?.couleur == Couleur.JAUNE && apres.motif == MachineEtats.NON_MESURE
    }
    epreuve("mesure périmée : un vert trop vieux devient jaune (un signal), puis plus rien") {
        val m = horsGrace(cat)
        m.mesurer("termux.vie", "ok", emptyMap(), t(1))
        val d = cat.def("termux.vie")!!.perimeS
        val avant = m.evaluer(t(d)).none { it.code == "termux.vie" }
        val s = m.evaluer(t(d + 2)).filter { it.code == "termux.vie" }
        val encore = m.evaluer(t(d + 60)).none { it.code == "termux.vie" }
        avant && s.size == 1 && s[0].couleur == Couleur.JAUNE && s[0].motif == MachineEtats.PERIME && encore
    }
    epreuve("événement : vert sans mesure, rouge au refus, retour au vert après retour_vert_s") {
        val m = horsGrace(cat)
        val d = cat.def("ads.evenements")!!
        val vert = m.vues(t(1)).first { it.def.code == d.code }.couleur == Couleur.VERT
        val rouge = m.mesurer(d.code, "refuse", mapOf("n" to 1L), t(2))?.couleur == Couleur.ROUGE
        val retour = m.evaluer(t(2 + d.retourVertS + 1)).firstOrNull { it.code == d.code }?.couleur == Couleur.VERT
        vert && rouge && retour
    }
    epreuve("redémarrage du processus : mémoire persistée = aucun signal pour un état inchangé") {
        val m = MachineEtats(cat, "com.jarvis.ads", mapOf("ads.batterie" to Memoire(Couleur.JAUNE, "non_exemptee")), t(0).elapsedMs - (cat.graceS + 1) * 1000L, 41)
        m.mesurer("ads.batterie", "non_exemptee", emptyMap(), t(1)) == null && m.seq == 41L
    }
    epreuve("changement de motif à même couleur = un signal (l'état a changé)") {
        val m = horsGrace(cat)
        m.mesurer("aiv.vie", "muette", emptyMap(), t(1))
        m.mesurer("aiv.vie", "absente", emptyMap(), t(2))?.couleur == Couleur.ORANGE
    }
    epreuve("couleur de l'app = la pire") {
        val m = horsGrace(cat)
        cat.etats.forEach { if (!it.evenement) m.mesurer(it.code, it.motifOk.nom, emptyMap(), t(1)) }
        val vert = m.couleurApp(t(2)) == Couleur.VERT
        m.mesurer("ads.batterie", "non_exemptee", emptyMap(), t(3)); val jaune = m.couleurApp(t(3)) == Couleur.JAUNE
        m.mesurer("ads.lot_reseau", "perdu", emptyMap(), t(4)); val rouge = m.couleurApp(t(4)) == Couleur.ROUGE
        vert && jaune && rouge && m.couleurSujet("ads", t(4)) == Couleur.ROUGE && m.couleurSujet("aiv", t(4)) == Couleur.VERT
    }
    epreuve("signal au format commun (app, code, couleur, heure mesurée boot_id + elapsed_ms)") {
        val m = horsGrace(cat)
        val j = m.mesurer("ads.gardien", "arrete", emptyMap(), t(9))!!.versJson()
        j.str("app") == "com.jarvis.ads" && j.str("code") == "ads.gardien" && j.str("couleur") == "orange" &&
            j.str("boot_id") == BOOT && j.num("elapsed_ms") == t(9).elapsedMs && j.num("wall_ms") == t(9).wallMs && j.num("seq") == 1L
    }

    println("[1.7.1 : grâce de 3 min, retour au vert, tout tourne = tout vert]")
    epreuve("grâce = 3 min (180 s, lue dans le catalogue)") { cat.graceS == 180L }
    epreuve("grâce : retard/panne non rouge = vert « lancement », aucun signal ni notification") {
        val m = auDemarrage(cat)
        val a = m.mesurer("ads.gardien", "arrete", emptyMap(), t(5))
        val b = m.mesurer("aiv.vie", "jamais", emptyMap(), t(6))
        val c = m.mesurer("ads.lien_shell", "connexion", emptyMap(), t(7))
        val toutes = m.evaluer(t(100))
        a == null && b == null && c == null && toutes.all { it.couleur == Couleur.VERT } && m.couleurApp(t(100)) == Couleur.VERT &&
            m.vues(t(100)).all { it.couleur == Couleur.VERT }
    }
    epreuve("grâce : une vraie perte (rouge) sort quand même du vert, avec son signal") {
        val m = auDemarrage(cat)
        m.mesurer("ads.lot_reseau", "perdu", emptyMap(), t(5))?.couleur == Couleur.ROUGE && m.couleurApp(t(6)) == Couleur.ROUGE
    }
    epreuve("après la grâce : la panne encore là devient visible (un signal)") {
        val m = auDemarrage(cat)
        m.mesurer("ads.gardien", "arrete", emptyMap(), t(5))
        m.evaluer(t(cat.graceS + 1)).firstOrNull { it.code == "ads.gardien" }?.couleur == Couleur.ORANGE
    }
    epreuve("après la grâce : un état bien mesuré vert ne signale rien de plus") {
        val m = auDemarrage(cat)
        m.mesurer("ads.batterie", "ok", emptyMap(), t(5))
        m.evaluer(t(cat.graceS + 1)).none { it.code == "ads.batterie" }
    }
    epreuve("retour au vert automatique : chaque état « événement » a un retour_vert_s > 0") {
        cat.etats.filter { it.evenement }.all { it.retourVertS > 0 }
    }
    epreuve("sans boucle : le gardien n'a plus de « retard », seulement en place ou arrêté") {
        cat.etats.first { it.code == "ads.gardien" }.motifs.keys == setOf("ok", "arrete")
    }
    epreuve("sans boucle : « Tours du gardien » (événement) reste vert bien après 15 min, jamais « périmé »") {
        val m = horsGrace(cat)
        m.mesurer("ads.tour", "ok", emptyMap(), t(1))
        m.vues(t(2000)).first { it.def.code == "ads.tour" }.couleur == Couleur.VERT &&
            m.vues(t(100_000)).first { it.def.code == "ads.tour" }.couleur == Couleur.VERT
    }
    epreuve("retour au vert automatique : chaque état non vert revient au vert à sa mesure ok") {
        cat.etats.all { d ->
            d.motifs.values.filter { it.couleur != Couleur.VERT }.all { mo ->
                val m = horsGrace(cat)
                m.mesurer(d.code, mo.nom, emptyMap(), t(1))
                val v = m.vues(t(2)).first { it.def.code == d.code }.couleur == mo.couleur
                v && m.mesurer(d.code, d.motifOk.nom, emptyMap(), t(3))?.couleur == Couleur.VERT
            }
        }
    }
    epreuve("retour au vert automatique : lot réseau perdu revient seul au vert (sans redémarrage)") {
        val m = horsGrace(cat); val d = cat.def("ads.lot_reseau")!!
        m.mesurer(d.code, "perdu", emptyMap(), t(1))
        m.evaluer(t(1 + d.retourVertS + 1)).firstOrNull { it.code == d.code }?.couleur == Couleur.VERT
    }
    epreuve("pas de destination d'envoi = vert (envoi, badge, réseau)") {
        listOf("ads.envoi" to "sans_destination", "ads.badge" to "inutile", "ads.reseau" to "sans_objet")
            .all { (c, mo) -> cat.def(c)!!.motifs.getValue(mo).couleur == Couleur.VERT }
    }
    epreuve("ADS collecte sans AIV : la couleur va sur la ligne d'AIV, pas sur ADS") {
        val m = horsGrace(cat)
        cat.etats.forEach { if (!it.evenement) m.mesurer(it.code, it.motifOk.nom, emptyMap(), t(1)) }
        m.mesurer("aiv.tunnel", "tombe", emptyMap(), t(2)); m.mesurer("aiv.trou", "ouvert", emptyMap(), t(2))
        m.couleurSujet("ads", t(3)) == Couleur.VERT && m.couleurSujet("aiv", t(3)) == Couleur.ORANGE
    }
    epreuve("tout tourne = tout vert (chaque état mesuré ok, 30 min de tours d'une minute)") {
        val m = horsGrace(cat)
        var signauxNonVerts = 0
        for (minute in 0..30) {
            val tt = t(1 + minute * 60L)
            cat.etats.forEach { if (!it.evenement) m.mesurer(it.code, it.motifOk.nom, emptyMap(), tt)?.let { s -> if (s.couleur != Couleur.VERT) signauxNonVerts++ } }
            m.evaluer(tt).forEach { s -> if (s.couleur != Couleur.VERT) signauxNonVerts++ }
        }
        val fin = t(1 + 30 * 60L)
        signauxNonVerts == 0 && m.couleurApp(fin) == Couleur.VERT && m.vues(fin).all { it.couleur == Couleur.VERT } &&
            listOf("ads", "aiv", "jarvis", "nav", "termux").all { (m.couleurSujet(it, fin) ?: Couleur.VERT) == Couleur.VERT }
    }

    println("[1.7.1 : tampon mémoire devant SQLite — coupure simulée]")
    epreuve("coupure : rien perdu, ordre gardé, retour normal") {
        val base = ArrayList<Int>(); var coupee = false
        val ecrire: (Int) -> Boolean = { if (coupee) false else { base.add(it); true } }
        val tp = com.jaivu.ads.core.TamponOrdonne<Int>(cat.tamponMemoire)
        for (i in 1..10) tp.ecrire(i, ecrire)
        coupee = true
        for (i in 11..60) tp.ecrire(i, ecrire)              // la base refuse : tout attend en mémoire
        val pendant = tp.taille == 50 && base.size == 10 && tp.perdus == 0L
        coupee = false
        for (i in 61..70) tp.ecrire(i, ecrire)              // la base revient : l'attente passe d'abord
        pendant && tp.taille == 0 && base == (1..70).toList() && tp.perdus == 0L
    }
    epreuve("coupure sans nouvel événement : le tour suivant vide l'attente dans l'ordre") {
        val base = ArrayList<Int>(); var coupee = true
        val tp = com.jaivu.ads.core.TamponOrdonne<Int>(10)
        for (i in 1..5) tp.ecrire(i) { if (coupee) false else { base.add(it); true } }
        coupee = false
        tp.vider { base.add(it); true } == 5 && base == listOf(1, 2, 3, 4, 5)
    }
    epreuve("tampon plein = perte réelle, comptée (jamais silencieuse), le reste garde son ordre") {
        val base = ArrayList<Int>()
        val tp = com.jaivu.ads.core.TamponOrdonne<Int>(3)
        val r = (1..5).map { i -> tp.ecrire(i) { false } }
        tp.vider { base.add(it); true }
        r == listOf(true, true, true, false, false) && tp.perdus == 2L && base == listOf(1, 2, 3)
    }
    epreuve("base qui lève une exception = traitée comme un refus (rien perdu)") {
        val tp = com.jaivu.ads.core.TamponOrdonne<Int>(4)
        tp.ecrire(1) { throw IllegalStateException("disque") } && tp.taille == 1
    }

    println("[récepteur : validation stricte]")
    fun extras(vararg p: Pair<String, Any?>) = mapOf<String, Any?>("v" to 1, "code" to "aiv.envoi_bloque", "couleur" to "orange",
        "boot_id" to "kabc", "elapsed_ms" to 900_000L, "seq" to 5L) + p
    epreuve("signal d'AIV juste : accepté") { ValidationRecu.valider(cat, "aiv", "com.jarvis.aiv", extras(), "kabc", 1_000_000L) is SignalRecu }
    epreuve("retour au vert accepté") { ValidationRecu.valider(cat, "aiv", "com.jarvis.aiv", extras("couleur" to "vert"), "kabc", 1_000_000L) is SignalRecu }
    val refus = mapOf(
        "champ inconnu (texte libre)" to (extras("texte" to "bonjour") to ValidationRecu.REFUS_CHAMP),
        "code hors table" to (extras("code" to "aiv.inventé") to ValidationRecu.REFUS_CODE),
        "code d'une autre app" to (extras("code" to "jarvis.porte_fermee") to ValidationRecu.REFUS_CODE),
        "couleur pas celle du code" to (extras("couleur" to "rouge") to ValidationRecu.REFUS_COULEUR),
        "autre démarrage" to (extras("boot_id" to "kautre") to ValidationRecu.REFUS_DEMARRAGE),
        "démarrage inconnu" to (extras("boot_id" to "") to ValidationRecu.REFUS_DEMARRAGE),
        "app qui se fait passer pour une autre" to (extras("app" to "com.jarvis.jaiview") to ValidationRecu.REFUS_APP),
        "heure du futur" to (extras("elapsed_ms" to 2_000_000L) to ValidationRecu.REFUS_HEURE),
        "version inconnue" to (extras("v" to 2) to ValidationRecu.REFUS_VERSION),
        "seq nul" to (extras("seq" to 0L) to ValidationRecu.REFUS_SEQ)
    )
    for ((nom, p) in refus) epreuve("refus : $nom → ${p.second}") { ValidationRecu.valider(cat, "aiv", "com.jarvis.aiv", p.first, "kabc", 1_000_000L) == p.second }
    epreuve("reçus : journal au changement de couleur seulement, trou de numérotation compté") {
        val r = EtatsRecus()
        val a = r.recevoir(SignalRecu("aiv", "aiv.envoi_bloque", Couleur.ORANGE, null, 1, 1))
        val b = r.recevoir(SignalRecu("aiv", "aiv.envoi_bloque", Couleur.ORANGE, null, 2, 2))
        val c = r.recevoir(SignalRecu("aiv", "aiv.envoi_bloque", Couleur.VERT, null, 3, 5))
        a && !b && c && r.trous["aiv"] == 2L && r.couleur("aiv") == Couleur.VERT
    }

    // Cohérence avec le réglage du maintien : chaque « etat » nommé là existe ici avec son motif.
    // 2 déc. 2026 : 5 liens (témoin et port « connecteur » retirés).
    args.getOrNull(1)?.let { f ->
        val texte = File(f).readText()
        val paires = Regex("\"etat\"\\s*:\\s*\"([a-z._]+)\"[^}]*?\"motif_si_absent\"\\s*:\\s*\"([a-z_]+)\"").findAll(texte).map { it.groupValues[1] to it.groupValues[2] }.toList()
        epreuve("maintien-termux.json : ${paires.size} liens état/motif valides") {
            paires.size == 5 && paires.all { (c, m) -> cat.def(c)?.motifs?.containsKey(m) == true && cat.def(c)?.motifs?.containsKey("ok") == true }
        }
    }

    println("[boot_id commun aux 4 apps : com.jaivu.design.commun.SignalFamille]")
    epreuve("même noyau = même boot_id, empreinte seulement, repli sur le compte, sinon vide") {
        val n = "3f2c1a4b-1111-4222-8333-0123456789ab"
        val a = com.jaivu.design.commun.SignalFamille.bootId(n, 9)
        val b = com.jaivu.design.commun.SignalFamille.bootId(n.uppercase() + "\n", 3)
        val c = com.jaivu.design.commun.SignalFamille.bootId("illisible", 9)
        a == b && a.length == 33 && a.startsWith("k") && !a.contains("3f2c1a4b") &&
            c.startsWith("c") && c != a && com.jaivu.design.commun.SignalFamille.bootId(null, -1) == ""
    }

    println("\n$ok réussies, $ko échouées")
    if (ko > 0) System.exit(1)
}

