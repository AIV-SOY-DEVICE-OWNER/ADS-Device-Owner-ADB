// EpreuveFaitsAnomalie.kt — PA03 (P1 4.17) : chaque groupe d'anomalies sort ses faits, « inconnu » quand un fait manque.
// Épreuve sur les VRAIES anomalies 128 (Firefox) et 129 (Services Google Play) du 27 nov. : les 4 événements
// ci-dessous sont copiés tels quels du journal du téléphone (segments 36 et 37, numéros 302751, 302770, 303540, 303545).
// Rejouées dans le moteur, elles donnent deux alertes consécutives, à 20:08 et 20:38 (heure locale) : la capture
// d'Erick de l'anomalie 128 est de 20:10.
package com.jaivu.aiv.verif

import com.jaivu.aiv.coeur.*

object EpreuveFaitsAnomalie {
    // Flux TCP de Firefox vers 34.54.185.247:443 (preuve de l'anomalie 128).
    private const val F128 = """{"schema":"journal-cellulaire/2","event_version":2,"event_id":"4965d566285dc55ff1d994125782f2f5","seq":302751,"boot_id":"fa1758b39b148aa7ab408961e4eae605","elapsed_ms":192963484,"utc":1795828083874,"category":"reseau","event":"flux_ouvert","severity":"info","source":"aiv","package":"org.mozilla.firefox","data":{"flux":{"observation_type":"FLOW_OPEN","flow_correlation_id":"bc371f755d700a40ca667d2fd6e447bd","native_flow_id":478,"ip_version":4,"protocol":"TCP","local_ip":"10.111.0.2","local_port":40964,"remote_ip":"34.54.185.247","port":443,"uid":10369,"uid_lookup_attempts":1,"packages":["org.mozilla.firefox"],"app_identity":{"package_name":"org.mozilla.firefox","uid":10369,"version_code":2016188623,"first_install_ms":1794684051522,"current_signer_sha256":["a78b62a5165b4494b2fead9e76a280d22d937fee6251aece599446b2ea319b04"],"signing_history_sha256":["a78b62a5165b4494b2fead9e76a280d22d937fee6251aece599446b2ea319b04"],"system_app":false,"updated_system_app":false},"attribution_status":"ATTRIBUTED_PACKAGE","first_observed_elapsed_ms":192961612,"transport":"Wi-Fi","confidence":{"connection":"OBSERVÉ","uid":"OBSERVÉ","package":"ATTRIBUÉ","volume":"INCONNU","dns_question":"INCONNU","tls_name":"INCONNU"}},"niveau":"A3"}}"""
    // Accès RECORD_AUDIO de Firefox, app à l'écran (top-s), 10 091 ms.
    private const val A128 = """{"schema":"journal-cellulaire/2","event_version":2,"event_id":"d475f5123f9d0525b6bd7b9d3765fe18","seq":302770,"boot_id":"fa1758b39b148aa7ab408961e4eae605","elapsed_ms":193007345,"utc":1795828127734,"category":"acces","event":"acces_appops","severity":"info","source":"aiv","package":"org.mozilla.firefox","data":{"niveau":"A3","appops":{"op":"RECORD_AUDIO","type":"acces","uid":6011,"etat_app":"top-s","acces_elapsed_ms":192961477,"duree_ms":10091,"releve":4793}}}"""
    // Flux UDP de Services Google Play vers 216.239.35.12:123 (preuve de l'anomalie 129).
    private const val F129 = """{"schema":"journal-cellulaire/2","event_version":2,"event_id":"c26e901f34513ec948286077c3cba8d3","seq":303540,"boot_id":"fa1758b39b148aa7ab408961e4eae605","elapsed_ms":194742931,"utc":1795829863321,"category":"reseau","event":"flux_ouvert","severity":"info","source":"aiv","package":"com.google.android.gms","data":{"flux":{"observation_type":"FLOW_OPEN","flow_correlation_id":"4d54f994d283ae498e9ae5727344447c","native_flow_id":613,"ip_version":4,"protocol":"UDP","local_ip":"10.111.0.2","local_port":51029,"remote_ip":"216.239.35.12","port":123,"uid":10261,"uid_lookup_attempts":1,"packages":["com.google.android.gms"],"app_identity":{"package_name":"com.google.android.gms","uid":10261,"version_code":263436035,"first_install_ms":1672574514684,"current_signer_sha256":["5f2391277b1dbd489000467e4c2fa6af802430080457dce2f618992e9dfb5402"],"signing_history_sha256":["f0fd6c5b410f25cb25c3b53346c8972fae30f8ee7411df910480ad6b2d60db83","7ce83c1b71f3d572fed04c8d40c5cb10ff75e6d87d9df6fbd53f0468c2905053","5f2391277b1dbd489000467e4c2fa6af802430080457dce2f618992e9dfb5402"],"system_app":true,"updated_system_app":true},"attribution_status":"ATTRIBUTED_PACKAGE","first_observed_elapsed_ms":194741776,"transport":"Wi-Fi","confidence":{"connection":"OBSERVÉ","uid":"OBSERVÉ","package":"ATTRIBUÉ","volume":"INCONNU","dns_question":"INCONNU","tls_name":"INCONNU"}},"niveau":"A5"}}"""
    // Accès FINE_LOCATION de Services Google Play (fg-s), durée non donnée par AppOps.
    private const val A129 = """{"schema":"journal-cellulaire/2","event_version":2,"event_id":"abcdc9c26473cef01c32ec176fbb818c","seq":303545,"boot_id":"fa1758b39b148aa7ab408961e4eae605","elapsed_ms":194764801,"utc":1795829885191,"category":"acces","event":"acces_appops","severity":"info","source":"aiv","package":"com.google.android.gms","data":{"niveau":"A5","appops":{"op":"FINE_LOCATION","type":"acces","uid":6011,"etat_app":"fg-s","acces_elapsed_ms":194741720,"duree_ms":null,"releve":4820}}}"""


    private val REGLES = ReglesAcces(setOf("READ_CONTACTS", "READ_SMS", "RECORD_AUDIO", "CAMERA", "FINE_LOCATION"), 3000L, 183_000L)

    private fun ev(l: String): EvenementJournal = CodecJournal.decoder(l) ?: throw IllegalStateException("ligne illisible")

    private fun rejouer(vararg lots: List<EvenementJournal>): EtatCorrelation {
        val s = StockageCorrelationMemoire()
        val m = MoteurCorrelation(s, reglesAcces = REGLES)
        for (l in lots) m.traiter(l)
        return s.charger()
    }

    @JvmStatic
    fun main(args: Array<String>) {
        val h = Harnais("Faits d'anomalie (PA03, 128 et 129)")

        // 1. Les vraies 128 et 129, dans l'ordre du journal.
        val etat = rejouer(listOf(ev(F128), ev(A128), ev(F129), ev(A129)))
        h.egal("deux alertes", 2, etat.alertes.size)
        val g128 = etat.groupes.single { it.paquet == "org.mozilla.firefox" }
        val g129 = etat.groupes.single { it.paquet == "com.google.android.gms" }
        val f128 = FaitsAnomalie.de(g128, etat.groupes)
        val f129 = FaitsAnomalie.de(g129, etat.groupes)

        h.egal("128 : l'accès", "RECORD_AUDIO", f128.acces)
        // Heure de l'ACCÈS (relevé 1795828127734 moins 45 868 ms écoulées), pas celle du relevé.
        h.egal("128 : heure de l'accès", 1795828081866L, f128.heureUtcMs)
        h.verifier("128 : c'est l'heure de l'accès", f128.heureEstCelleDeLAcces)
        h.egal("128 : écart exact", 135L, f128.ecartMs)
        h.egal("128 : avant l'échange réseau", FaitsAnomalie.Sens.AVANT, f128.sens)
        h.nul("128 : pas de nom de domaine connu", f128.nomDomaine)
        h.egal("128 : adresse", "34.54.185.247", f128.adresse)
        h.egal("128 : port", 443, f128.port)
        h.egal("128 : protocole", "TCP", f128.protocole)
        h.egal("128 : une fois", 1, f128.fois)
        h.egal("128 : durée", 10091L, f128.dureeAccesMs)
        h.egal("128 : à l'écran", "top-s", f128.etatApp)
        h.egal("128 : identité inchangée", emptyList<FaitsAnomalie.Changement>(), f128.changements)
        h.egal("128 : rien d'inconnu", emptyList<String>(), f128.inconnus)
        h.egal("128 : preuves", listOf(302751L, 302770L), f128.preuves)

        h.egal("129 : l'accès", "FINE_LOCATION", f129.acces)
        h.egal("129 : heure de l'accès", 1795829862110L, f129.heureUtcMs)
        h.egal("129 : écart exact", 56L, f129.ecartMs)
        h.egal("129 : avant", FaitsAnomalie.Sens.AVANT, f129.sens)
        h.egal("129 : adresse", "216.239.35.12", f129.adresse)
        h.egal("129 : port", 123, f129.port)
        h.egal("129 : protocole", "UDP", f129.protocole)
        h.egal("129 : premier plan sans écran", "fg-s", f129.etatApp)
        h.nul("129 : durée non donnée", f129.dureeAccesMs)
        h.egal("129 : seule la durée est inconnue", listOf(FaitsAnomalie.F_DUREE), f129.inconnus)

        // 2. Autre ordre d'arrivée : l'accès d'abord, le flux ensuite (chemin observerFlux). Mêmes faits.
        val fluxApres = ev(F128).copy(seq = 302771L)
        val etat2 = rejouer(listOf(ev(A128)), listOf(fluxApres))
        val f2 = FaitsAnomalie.de(etat2.groupes.single(), etat2.groupes)
        h.egal("ordre inverse : même écart", 135L, f2.ecartMs)
        h.egal("ordre inverse : même sens", FaitsAnomalie.Sens.AVANT, f2.sens)
        h.egal("ordre inverse : même heure d'accès", 1795828081866L, f2.heureUtcMs)
        h.egal("ordre inverse : même durée", 10091L, f2.dureeAccesMs)

        // 3. L'état sur disque garde les faits ; une ligne d'avant PA03 (15 colonnes) se relit encore.
        h.egal("aller-retour avec les faits", etat, CodecCorrelation.depuisTexte(CodecCorrelation.versTexte(etat)))
        val ancien = g128.copy(precisions = null)
        val e15 = EtatCorrelation(1L, groupes = listOf(ancien))
        val texte15 = CodecCorrelation.versTexte(e15)
        h.verifier("sans faits : 15 colonnes", texte15.lines().first { it.startsWith("g ") }.substring(2).split('\t').size == 15)
        h.egal("ligne d'avant PA03 relue", e15, CodecCorrelation.depuisTexte(texte15))
        val fAncien = FaitsAnomalie.de(ancien, listOf(ancien))
        h.egal("sans faits : écart, durée et état inconnus",
            listOf(FaitsAnomalie.F_ECART, FaitsAnomalie.F_DUREE, FaitsAnomalie.F_ETAT_APP), fAncien.inconnus)
        h.verifier("sans faits : l'heure est celle du relevé", !fAncien.heureEstCelleDeLAcces && fAncien.heureUtcMs == g128.premierUtcMs)
        h.egal("écart hors bornes = illisible", null, CodecCorrelation.depuisTexte(
            texte15.lines().joinToString("\n") { if (it.startsWith("g ")) it + "\t1\t700000\t1\ttop-s" else it }))
        h.nonNul("écart dans les bornes = lisible", CodecCorrelation.depuisTexte(
            texte15.lines().joinToString("\n") { if (it.startsWith("g ")) it + "\t1\t-135\t-\ttop-s" else it }))

        // 4. Faits manquants : hôte et protocole inconnus, identité non relevée.
        val sansRien = GroupeAnomalie(RAISON_ACCES_SENSIBLE_RESEAU, Gravite.AVERTISSEMENT, "com.exemple", null, "CAMERA ?:443 ?",
            1, 10, 10, 1000, 1000, null, listOf(10L), PrecisionsAcces(900L, 0L, 5L, "bg"))
        val fr = FaitsAnomalie.de(sansRien, listOf(sansRien))
        h.egal("inconnus : destination, protocole, identité",
            listOf(FaitsAnomalie.F_DESTINATION, FaitsAnomalie.F_PROTOCOLE, FaitsAnomalie.F_IDENTITE), fr.inconnus)
        h.egal("même instant", FaitsAnomalie.Sens.MEME_INSTANT, fr.sens)
        h.egal("port gardé même sans hôte", 443, fr.port)

        // 5. Ce qui a changé dans l'identité, même quand la nouvelle version parle à une autre adresse.
        val idA = IdentiteActeur(10369, "a".repeat(64), 100L, 5L)
        val avant = sansRien.copy(paquet = "org.mozilla.firefox", identite = idA, sujet = "RECORD_AUDIO 1.2.3.4:443 TCP", premierSeq = 1, dernierSeq = 2)
        val apres = avant.copy(identite = idA.copy(versionCode = 101L, signataire = "b".repeat(64)), sujet = "RECORD_AUDIO 5.6.7.8:443 TCP",
            premierSeq = 3, dernierSeq = 3)
        val fc = FaitsAnomalie.de(apres, listOf(avant, apres))
        h.egal("nouvelle version et autre signataire", listOf(
            FaitsAnomalie.Changement.Version(100L, 101L), FaitsAnomalie.Changement.Signataire("a".repeat(64), "b".repeat(64))), fc.changements)
        h.egal("le premier groupe n'a rien à comparer", emptyList<FaitsAnomalie.Changement>(), FaitsAnomalie.de(avant, listOf(avant, apres)).changements)

        // 6. Nom de domaine et IPv6.
        val dom = FaitsAnomalie.de(sansRien.copy(sujet = "RECORD_AUDIO claude.ai:443 UDP"), emptyList())
        h.egal("nom de domaine", "claude.ai", dom.nomDomaine); h.nul("pas d'adresse quand le nom est connu", dom.adresse)
        val v6 = FaitsAnomalie.de(sansRien.copy(sujet = "CAMERA 2607:f8b0:4004::1:443 UDP"), emptyList())
        h.egal("IPv6 : adresse", "2607:f8b0:4004::1", v6.adresse); h.egal("IPv6 : port", 443, v6.port)

        h.bilan()
    }
}
