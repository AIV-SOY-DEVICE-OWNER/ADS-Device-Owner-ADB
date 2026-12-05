package com.jarvis.jaiview.porte.epreuves

import com.jaivu.porte.Json
import com.jaivu.porte.epreuves.*
import com.jarvis.jaiview.etat.*
import java.io.File

/**
 * 0.18.0 : pastille d'état de JARVIS (catalogue LIVRÉ, assets/etats-jarvis.json). Petites épreuves :
 * 4 couleurs, grâce 3 min, retour au vert, « tout tourne = tout vert », signal au changement seulement,
 * codes acceptés par ADS (sa table fermée, lecture seule), pourcentage, découpe, raisons, disque.
 */
@Suppress("UNCHECKED_CAST")
class EpreuvesPastille(private val catalogue: File, private val tableAds: File?) {
    private val S = 1000L
    fun tout() {
        Banc.groupe("Pastille d'état")
        val cat = LectureCatalogue.lire(catalogue.readBytes())
        Banc.cas("catalogue livré lu strictement ; grâce 180 s") { verifie(cat.graceS == 180L) { "grâce ${cat.graceS}" } }
        Banc.cas("catalogue : un écart = refusé") {
            val brut = catalogue.readText().replaceFirst("\"genre\": \"f\"", "\"genre\": \"x\"")
            verifie(try { LectureCatalogue.lire(brut.toByteArray()); false } catch (_: CatalogueRefuse) { true })
        }
        if (tableAds != null && tableAds.exists()) Banc.cas("chaque code envoyé est dans la table d'ADS, même couleur") {
            val t = (Json.lire(Json.utf8(tableAds.readBytes()), true, 16) as Map<String, Any?>)["recus"] as Map<String, Any?>
            val j = t["jarvis"] as Map<String, Any?>
            for ((code, c) in cat.codesAds()) {
                val a = j[code] as? Map<String, Any?> ?: throw Echec("code absent chez ADS : $code")
                verifie(a["couleur"] == c.code) { "$code : ${c.code} ici, ${a["couleur"]} chez ADS" }
            }
        } else Banc.notes.add("table d'ADS absente : comparaison non faite")

        val apres = 181 * S
        Banc.cas("4 couleurs, au moins 10 états, une ligne = sa cause, l'app = la pire") {
            val m = Moteur(cat, 0)
            toutOk(m, apres)
            val pose = listOf("micro" to "retire", "heure" to "hors_fenetre", "projet_refus" to "refusee", "fichiers" to "grande",
                "veille" to "sans_session", "notifs" to "refusees", "porte" to "fermee", "entree" to "ecoute",
                "depot" to "illisible", "ecriture" to "impossible")
            verifie(pose.size >= 10)
            for ((e, mo) in pose) m.mesurer(e, mo, apres)
            val vues = m.vues(apres).associateBy { it.def.code }
            for ((e, mo) in pose) verifie(vues.getValue(e).couleur == cat.etat(e)!!.motifs.getValue(mo).couleur) { "$e" }
            verifie(vues.values.map { it.couleur }.toSet() == Couleur.entries.toSet()) { "4 couleurs" }
            verifie(m.couleurApp(apres) == Couleur.ROUGE)
            verifie(vues.getValue("lien").couleur == Couleur.VERT) { "une ligne n'est colorée que par sa cause" }
        }
        Banc.cas("grâce 3 min : jaune et orange en vert « lancement », aucun signal ; le rouge passe") {
            val m = Moteur(cat, 0)
            m.mesurer("notifs", "refusees", 10 * S); m.mesurer("micro", "retire", 10 * S)
            verifie(m.vue(cat.etat("notifs")!!, 10 * S).motif == Moteur.LANCEMENT)
            verifie(m.couleurApp(10 * S) == Couleur.VERT) { "grâce" }
            verifie(m.signaux(10 * S).isEmpty()) { "signal pendant la grâce" }
            m.mesurer("depot", "illisible", 20 * S)
            val s = m.signaux(20 * S)
            verifie(s.size == 1 && s[0].code == "jarvis.depot_illisible" && s[0].couleur == Couleur.ROUGE && s[0].avant == null && s[0].seq == 1L)
            val apresGrace = m.signaux(180 * S).map { it.code }.toSet()
            verifie(apresGrace == setOf("jarvis.notif_refusee", "jarvis.micro_retire")) { "$apresGrace" }
        }
        Banc.cas("non mesuré après la grâce = jaune (jamais vert sans preuve)") {
            val m = Moteur(cat, 0)
            verifie(m.couleurApp(10 * S) == Couleur.VERT)
            verifie(m.vue(cat.etat("porte")!!, apres).couleur == Couleur.JAUNE)
            verifie(m.vue(cat.etat("signature")!!, apres).couleur == Couleur.VERT) { "événement : vert tant que rien n'arrive" }
        }
        Banc.cas("retour au vert : par la mesure suivante, et seul après retour_vert_s") {
            val m = Moteur(cat, 0); toutOk(m, apres); m.signaux(apres)
            m.mesurer("notifs", "refusees", apres)
            verifie(m.signaux(apres).single().let { it.code == "jarvis.notif_refusee" && it.couleur == Couleur.ORANGE })
            m.mesurer("notifs", "ok", apres + S)
            val s = m.signaux(apres + S).single()
            verifie(s.couleur == Couleur.VERT && s.avant == Couleur.ORANGE) { "retour vert signalé" }
            m.mesurer("heure", "hors_fenetre", apres + 2 * S)
            verifie(m.signaux(apres + 2 * S).single().couleur == Couleur.JAUNE)
            val r = cat.etat("heure")!!.retourVertS * S
            verifie(m.vue(cat.etat("heure")!!, apres + 2 * S + r - 1).couleur == Couleur.JAUNE)
            verifie(m.vue(cat.etat("heure")!!, apres + 2 * S + r).couleur == Couleur.VERT)
            verifie(m.signaux(apres + 2 * S + r).single().couleur == Couleur.VERT)
            for (d in cat.etats) for (mo in d.motifs.values) if (mo.couleur != Couleur.VERT)
                verifie(d.evenement || d.retourVertS > 0 || d.motifs.values.any { it.couleur == Couleur.VERT }) { "${d.code} sans retour" }
        }
        Banc.cas("tout tourne = tout vert : 30 min de mesures bonnes, 0 signal") {
            val m = Moteur(cat, 0)
            var n = 0
            for (minute in 0..30) { toutOk(m, minute * 60 * S); n += m.signaux(minute * 60 * S).size }
            verifie(n == 0) { "$n signaux" }
            verifie(m.couleurApp(31 * 60 * S) == Couleur.VERT)
            verifie(m.vues(31 * 60 * S).all { it.couleur == Couleur.VERT }) { m.vues(31 * 60 * S).filter { it.couleur != Couleur.VERT }.joinToString { it.def.code } }
        }
        Banc.cas("au changement seulement ; seq +1 ; mémoire reprise sans renvoi ; renvoi à ADS = non verts seuls") {
            val m = Moteur(cat, 0); toutOk(m, apres)
            m.mesurer("micro", "retire", apres); m.mesurer("micro", "retire", apres + S)
            val s1 = m.signaux(apres + S); verifie(s1.size == 1 && s1[0].seq == 1L)
            m.mesurer("micro", "retire", apres + 2 * S); verifie(m.signaux(apres + 2 * S).isEmpty())
            val m2 = Moteur(cat, 0); toutOk(m2, apres); m2.mesurer("micro", "retire", apres); m2.importer(m.exporter())
            verifie(m2.signaux(apres).isEmpty() && m2.seq == 1L) { "relancé : rien renvoyé" }
            val r = m2.renvoi(apres); verifie(r.size == 1 && r[0].code == "jarvis.micro_retire" && r[0].seq == 2L)
            m2.importer("x;y"); verifie(m2.seq == 2L) { "mémoire hors forme ignorée" }
        }
        Banc.cas("pourcentage : 0 étape = aucune étape ; arrondi vers le bas") {
            verifie(Avancement.pourcent(0, 0) == null)
            verifie(Avancement.pourcent(0, 4) == 0 && Avancement.pourcent(1, 3) == 33 && Avancement.pourcent(199, 200) == 99 && Avancement.pourcent(5, 5) == 100)
            verifie(Avancement.pourcent(9, 5) == 100 && cat.aucuneEtape.fr == "aucune étape")
        }
        Banc.cas("étapes du manifeste coché : lecture, retirée, pourcentage sur le manifeste seulement") {
            val t = "# MANIFESTE — X — v1.3\n\n## 5. DÉCIDÉ\n\nA1. pas une étape\n\n## 6. ÉTAPES\n\n- M1. Cocher la v1.1 — attitrée à erick\n" +
                "M2. Blockchain : v1.3 [RETIRÉE]\nT1-T2-T4. Ménage — attitrée à claude-termux\nM1. doublon ignoré\n(rien)\n## JOURNAL\nZ9. hors section\n"
            val l = EtapesManifeste.lire(t)
            verifie(l.map { it.id } == listOf("M1", "M2", "T1-T2-T4")) { "ids ${l.map { it.id }}" }
            verifie(l[0].attitre == "erick" && l[0].titre == "Cocher la v1.1" && l[1].retiree && l[1].titre == "Blockchain : v1.3") { "lignes $l" }
            verifie(EtapesManifeste.lire("## ÉTAPES\n").isEmpty() && EtapesManifeste.lire("rien").isEmpty())
            val porte = listOf("M1. Cocher la v1.1" to true, "M2. Blockchain : v1.3" to true, "Z9. ajoutée à la main" to true)
            val c = EtapesManifeste.compter(l, porte)!!
            verifie(c.faites == 1 && c.total == 2) { "compte ${c.faites}/${c.total}" }   // M2 retirée ; T1-T2-T4 pas créée = non faite ; Z9 hors manifeste
            verifie(EtapesManifeste.manquantes(l, porte.map { it.first }).map { it.id } == listOf("T1-T2-T4"))
            verifie(EtapesManifeste.place(l, "M2. Blockchain : v1.3") == EtapesManifeste.Place.RETIREE && EtapesManifeste.place(l, "Z9. ajoutée") == EtapesManifeste.Place.HORS)
            verifie(EtapesManifeste.compter(emptyList(), porte) == null)
        }
        Banc.cas("découpe d'un long message : rien perdu, aucune paire coupée") {
            val max = cat.messagePartieMax
            val s = "a".repeat(max - 1) + "😀" + "  \n  ".repeat(3000) + "é".repeat(max)
            val p = Decoupe.couper(s, max)
            verifie(p.size >= 3 && p.all { Decoupe.partieValide(it, max) }) { "parties" }
            verifie(p.none { Character.isHighSurrogate(it.last()) }) { "paire coupée" }
            verifie(Decoupe.recoller(p) == s) { "recollage" }
            verifie(Decoupe.partieValide("   ", max) && !Decoupe.partieValide("a\u0000", max))
        }
        Banc.cas("raisons brutes → mots justes ; inconnue = phrase générique") {
            verifie(Raisons.trouver(cat, "hors_delai")?.etat == "heure")
            verifie(Raisons.trouver(cat, "porte_fermee : cle_proprietaire_absente")?.etat == "porte")
            verifie(Raisons.trouver(cat, "session_refusee_expiree")?.motif == "refusee")
            verifie(Raisons.texte(cat, "zzz_inconnu", "fr") == cat.raisonInconnue.fr)
            verifie(!Raisons.texte(cat, "pause", "fr").contains("pause_"))
        }
        Banc.cas("disque : seuils du catalogue") {
            verifie(Disque.motif(cat, cat.disqueJauneMo) == "ok" && Disque.motif(cat, cat.disqueJauneMo - 1) == "basse" && Disque.motif(cat, cat.disqueRougeMo - 1) == "pleine")
        }
    }

    /** « Tout tourne » : chaque état mesuré non-événement reçoit son premier motif vert. */
    private fun toutOk(m: Moteur, t: Long) {
        for (d in m.cat.etats) if (!d.evenement) m.mesurer(d.code, d.ok.nom, t)
    }
}

/** Lancement séparé (verif-pastille.sh) : <catalogue> [table ADS]. */
fun mainPastille(args: Array<String>) {
    EpreuvesPastille(File(args[0]), args.getOrNull(1)?.let { File(it) }).tout()
    for ((g, n) in Banc.parGroupe) println("  %-24s %4d ok  %d échec".format(g, n[0], n[1]))
    for (x in Banc.notes) println("  note : $x")
    for (e in Banc.echecs) println("ÉCHEC  $e")
    println("épreuves pastille : ${Banc.ok} réussies, ${Banc.echecs.size} en échec")
    if (Banc.echecs.isNotEmpty()) kotlin.system.exitProcess(1)
}

object PrincipalPastille { @JvmStatic fun main(args: Array<String>) = mainPastille(args) }
