// EpreuveFlux.kt — l'objet `flux` des observations réseau (décision d'Erick du 22 nov. 2026).
package com.jaivu.aiv.verif

import com.jaivu.aiv.coeur.CodecJournal
import com.jaivu.aiv.coeur.ContratPorte
import com.jaivu.aiv.coeur.Donnee
import com.jaivu.aiv.coeur.EvenementJournal
import com.jaivu.aiv.coeur.GardeViePrivee
import com.jaivu.aiv.coeur.SourceAiv
import com.jaivu.aiv.coeur.ValeurJson
import com.jaivu.aiv.coeur.ValidateurFlux

object EpreuveFlux {

    private fun t(v: String) = ValeurJson.Texte(v)
    private fun n(v: Long) = ValeurJson.Nombre(v.toDouble())

    private fun fluxFerme(): LinkedHashMap<String, ValeurJson> = linkedMapOf(
        "observation_type" to t("FLOW_CLOSED"),
        "flow_correlation_id" to t("276223d3c3b45609c2b6a880a787cc5e"),
        "native_flow_id" to n(2),
        "ip_version" to n(4),
        "protocol" to t("TCP"),
        "local_ip" to t("10.111.0.2"),
        "local_port" to n(58300),
        "remote_ip" to t("64.233.178.188"),
        "port" to n(5228),
        "uid" to n(10261),
        "packages" to ValeurJson.Liste(listOf(t("com.google.android.gms"))),
        "app_identity" to ValeurJson.Objet(linkedMapOf(
            "package_name" to t("com.google.android.gms"),
            "uid" to n(10261),
            "version_code" to n(263436035),
            "first_install_ms" to n(1672574514684),
            "current_signer_sha256" to ValeurJson.Liste(listOf(t("5f2391277b1dbd489000467e4c2fa6af802430080457dce2f618992e9dfb5402"))),
            "system_app" to ValeurJson.Booleen(true)
        )),
        "tls_sni" to t("mtalk.google.com"),
        "ech_extension_present" to ValeurJson.Booleen(false),
        "first_observed_elapsed_ms" to n(199911000),
        "first_outbound_elapsed_ms" to n(199911005),
        "first_inbound_elapsed_ms" to ValeurJson.Nul,
        "last_packet_elapsed_ms" to n(199971931),
        "tx_bytes" to n(2583), "rx_bytes" to n(2278), "tx_packets" to n(8), "rx_packets" to n(8), "bytes" to n(4861),
        "direction" to t("bidirectionnel"),
        "result" to t("ferme"),
        "error_code" to n(0),
        "attribution_status" to t("ATTRIBUTED_PACKAGE"),
        "confidence" to ValeurJson.Objet(linkedMapOf("uid" to t("OBSERVÉ"), "package" to t("ATTRIBUÉ"), "dns_question" to t("INCONNU"))),
        "transport" to t("Wi-Fi"),
        "uid_lookup_attempts" to n(1)
    )

    private fun evenement(flux: ValeurJson) = EvenementJournal(
        eventId = Epreuve.digestDe(7),
        seq = 7L,
        bootId = Epreuve.demarrageDe(1),
        elapsedMs = 199971931L,
        utcMillis = Epreuve.HEURE_2026_11_14,
        categorie = "reseau",
        evenement = "flux_ferme",
        gravite = "info",
        source = SourceAiv.AIV,
        paquet = "com.google.android.gms",
        donnees = mapOf(Donnee.FLUX to flux)
    )

    private fun avec(cle: String, v: ValeurJson?): ValeurJson {
        val m = fluxFerme()
        if (v == null) m.remove(cle) else m[cle] = v
        return ValeurJson.Objet(m)
    }

    @JvmStatic
    fun main(args: Array<String>) {
        val h = Harnais("Flux réseau — forme stricte, journal, envoi")

        // La douane générique refuse une IP (11 chiffres) : c'est pourquoi `flux` est typé.
        h.verifier("douane générique : une IP ressemble à un numéro", GardeViePrivee.valeurSuspecte("64.233.178.188"))

        val bon = ValeurJson.Objet(fluxFerme())
        h.verifier("flux conforme accepté", ValidateurFlux.valide(bon))

        // Refus : chaque écart refuse TOUT.
        h.verifier("champ inconnu refusé", !ValidateurFlux.valide(avec("url", t("/chemin?q=1"))))
        h.verifier("IP mal formée refusée", !ValidateurFlux.valide(avec("remote_ip", t("999.1.1.1"))))
        h.verifier("IP avec texte refusée", !ValidateurFlux.valide(avec("remote_ip", t("x@y.com"))))
        h.verifier("port hors bornes refusé", !ValidateurFlux.valide(avec("port", n(70000))))
        h.verifier("nom TLS avec espace refusé", !ValidateurFlux.valide(avec("tls_sni", t("a b.com"))))
        h.verifier("nom TLS avec chemin refusé", !ValidateurFlux.valide(avec("tls_sni", t("site.com/page"))))
        h.verifier("type d'observation inconnu refusé", !ValidateurFlux.valide(avec("observation_type", t("CONTENU"))))
        h.verifier("sans type d'observation refusé", !ValidateurFlux.valide(avec("observation_type", null)))
        h.verifier("empreinte courte refusée", !ValidateurFlux.valide(avec("app_identity",
            ValeurJson.Objet(mapOf("current_signer_sha256" to ValeurJson.Liste(listOf(t("abc"))))))))
        h.verifier("paquet invalide refusé", !ValidateurFlux.valide(avec("packages", ValeurJson.Liste(listOf(t("pas un paquet"))))))
        h.verifier("confiance hors ensemble refusée", !ValidateurFlux.valide(avec("confidence",
            ValeurJson.Objet(mapOf("uid" to t("PEUT-ÊTRE"))))))
        h.verifier("octets négatifs refusés", !ValidateurFlux.valide(avec("tx_bytes", n(-1))))
        h.verifier("IPv6 acceptée", ValidateurFlux.adresseIp("2607:f8b0:4004:c1b::bc"))

        // Journal : validé, encodé, relu à l'identique.
        val ev = evenement(bon)
        h.nul("événement flux validé par le journal", CodecJournal.valider(ev))
        val ligne = CodecJournal.encoder(ev)
        val relu = CodecJournal.decoder(ligne)
        h.nonNul("ligne relue", relu)
        h.egal("relu : même objet flux", ev.donnees[Donnee.FLUX], relu?.donnees?.get(Donnee.FLUX))
        h.verifier("refusé par le journal si le flux est faux", CodecJournal.valider(evenement(avec("port", t("443")))) != null)

        // Envoi : le contrôle de la porte accepte le flux validé (sinon la file bloquerait).
        h.nonNul("corps d'envoi construit avec le flux", ContratPorte.corps(ev, "0123456789abcdef0123456789abcdef"))

        val code = h.bilan()
        if (code != 0) kotlin.system.exitProcess(code)
    }
}
