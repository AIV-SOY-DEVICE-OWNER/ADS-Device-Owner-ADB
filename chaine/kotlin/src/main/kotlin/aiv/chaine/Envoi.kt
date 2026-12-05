package aiv.chaine

import java.io.IOException
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.Signature
import java.security.spec.X509EncodedKeySpec
import java.util.Base64

/**
 * BF19 (manifeste P3 v0.7 ; décision d'Erick du 29 nov. : AIV envoie EN DIRECT à apigateway.aiv.soy).
 * Outils purs de l'envoi : corps d'une requête, entrée `inscription`, lecture d'une réponse, vérification d'un point de
 * contrôle C2SP signé par la clé ÉPINGLÉE de la passerelle. Aucune dépendance : le JDK seulement (aussi dans AIV).
 */
object Envoi {
    class Reponse(val code: Int, val corps: ByteArray) { fun texte() = String(corps, Charsets.UTF_8) }

    /** Le transport. Une panne lève IOException ; un refus de la passerelle est une Reponse (code ≠ 200). */
    interface Http {
        fun get(chemin: String): Reponse
        fun post(chemin: String, corps: ByteArray, type: String): Reponse
    }

    /** Ce que le téléphone sait de la passerelle, fixé au build : origine du journal, nom de la clé, clé publique Ed25519. */
    class Cle(val origine: String, val nomCle: String, val pub: ByteArray)

    /** L'état de l'envoi, gardé par l'appelant (fichier) entre deux réveils. */
    class Etat(var inscrit: Boolean = false, var prochainSeq: Long = 0, var derniereIndex: Long = -1, var confirmeJusqua: Long = -1)

    class PointDeControle(val taille: Long, val racine: ByteArray)

    private val b64 = Base64.getEncoder()
    private const val PREFIXE_SPKI = "302a300506032b6570032100"

    /** uint32 gros-boutiste (longueur de l'entrée) ‖ entrée ‖ bloc (route POST entree de la passerelle). */
    fun corps(entree: ByteArray, bloc: ByteArray?): ByteArray {
        val n = entree.size
        val tete = byteArrayOf((n ushr 24).toByte(), (n ushr 16).toByte(), (n ushr 8).toByte(), n.toByte())
        return tete + entree + (bloc ?: ByteArray(0))
    }

    /** Entrée `inscription` (annexe, liste fermée), clés triées comme le JSON canonique, signée par le téléphone. */
    fun inscription(telCle: ByteArray, cleReprisePub: ByteArray, attestationB64: String, utcS: Long, signer: (ByteArray) -> ByteArray): ByteArray {
        require(Regex("^[A-Za-z0-9+/]+={0,2}$").matches(attestationB64)) { "attestation" }
        val json = "{\"attestation\":\"$attestationB64\",\"cle_reprise_pub\":\"${b64.encodeToString(cleReprisePub)}\",\"sorte\":\"inscription\"," +
            "\"tel_cle\":\"${b64.encodeToString(telCle)}\",\"utc\":$utcS,\"v\":1}"
        val m = Bloc.PREFIXE + json.toByteArray()
        return m + "\n".toByteArray() + b64.encode(signer(m))
    }

    /** Un champ simple (texte, entier ou booléen) d'une réponse JSON de NOTRE passerelle ; null s'il manque. */
    fun champ(json: String, cle: String): String? =
        Regex("\"" + Regex.escape(cle) + "\"\\s*:\\s*(\"([^\"\\\\]*)\"|-?[0-9]+|true|false)").find(json)?.let { it.groupValues[2].ifEmpty { it.groupValues[1] } }

    /** Le champ h d'une entrée `bloc` (sa 2e ligne est le JSON). */
    fun hDe(entree: ByteArray): String? = String(entree, Charsets.UTF_8).split("\n").getOrNull(1)?.let { champ(it, "h") }

    fun idCle(nomCle: String, pub: ByteArray): ByteArray =
        MessageDigest.getInstance("SHA-256").digest((nomCle + "\n").toByteArray() + byteArrayOf(1) + pub).copyOf(4)

    /** Vérifie un point de contrôle (note C2SP à 3 lignes) avec la clé épinglée. Rend null au moindre écart. */
    fun verifierPointDeControle(note: ByteArray, cle: Cle): PointDeControle? = try {
        val t = String(note, Charsets.UTF_8)
        val coupe = t.indexOf("\n\n")
        require(coupe > 0)
        val corps = t.substring(0, coupe + 1)
        val l = corps.removeSuffix("\n").split("\n")
        require(l.size == 3 && l[0] == cle.origine && Regex("^[0-9]{1,19}$").matches(l[1]))
        val racine = Base64.getDecoder().decode(l[2]); require(racine.size == 32)
        val sigLigne = t.substring(coupe + 2).removeSuffix("\n")
        val p = sigLigne.split(" ")
        require(p.size == 3 && p[0] == "—" && p[1] == cle.nomCle)
        val s = Base64.getDecoder().decode(p[2]); require(s.size == 68)
        require(s.copyOf(4).contentEquals(idCle(cle.nomCle, cle.pub)))
        val pk = KeyFactory.getInstance("Ed25519").generatePublic(X509EncodedKeySpec(Bloc.unhex(PREFIXE_SPKI) + cle.pub))
        val v = Signature.getInstance("Ed25519").apply { initVerify(pk); update(corps.toByteArray(Charsets.UTF_8)) }
        require(v.verify(s.copyOfRange(4, 68)))
        PointDeControle(l[1].toLong(), racine)
    } catch (_: Exception) { null }
}

/**
 * Envoie, dans l'ordre, l'inscription du téléphone puis ses blocs fermés. Ne saute JAMAIS un bloc : un refus arrête tout.
 * Reprend où il en était (Etat). Un bloc dont la réponse s'est perdue est reconnu par GET copie/<h>.
 * Un envoi n'est « confirmé » que si un point de contrôle SIGNÉ par la clé épinglée le couvre.
 */
class Envoyeur(
    private val http: Envoi.Http,
    journal: String,
    private val cle: Envoi.Cle,
    private val telCle: ByteArray,
    private val cleReprisePub: ByteArray,
    private val signer: (ByteArray) -> ByteArray,
    private val etat: Envoi.Etat,
    private val lireBloc: (Long) -> Pair<ByteArray, ByteArray>?,   // (entrée, octets) du bloc n°seq, null s'il n'existe pas
    private val maintenantS: () -> Long,
    private val sauver: (Envoi.Etat) -> Unit = {},
) {
    private val j = "/v1/$journal"
    class Bilan(val envoyes: Int, val confirme: Boolean, val refus: String?)

    fun envoyer(max: Int = 50): Bilan {
        var envoyes = 0
        try {
            if (!etat.inscrit) inscrire()?.let { return Bilan(0, false, it) }
            while (envoyes < max) {
                val (e, b) = lireBloc(etat.prochainSeq) ?: break
                val r = http.post("$j/entree", Envoi.corps(e, b), "application/octet-stream")
                val txt = r.texte()
                if (r.code == 200 && Envoi.champ(txt, "accepte") == "true") {
                    etat.derniereIndex = Envoi.champ(txt, "index")?.toLong() ?: etat.derniereIndex
                } else {
                    val refus = Envoi.champ(txt, "refus") ?: "http_${r.code}"
                    // La réponse d'un envoi précédent s'est perdue : le bloc est déjà là-bas.
                    val h = Envoi.hDe(e)
                    if (refus != "prec_h_casse" || h == null || http.get("$j/copie/$h").code != 200) return Bilan(envoyes, false, refus)
                }
                etat.prochainSeq += 1; envoyes += 1; sauver(etat)
            }
            if (etat.prochainSeq == 0L) return Bilan(0, false, null)
            val pdc = http.get("$j/point-de-controle")
            val p = if (pdc.code == 200) Envoi.verifierPointDeControle(pdc.corps, cle) else null
            if (p == null) return Bilan(envoyes, false, "point_de_controle")
            if (p.taille > etat.derniereIndex) { etat.confirmeJusqua = etat.prochainSeq - 1; sauver(etat) }
            return Bilan(envoyes, etat.confirmeJusqua == etat.prochainSeq - 1, null)
        } catch (_: IOException) {
            return Bilan(envoyes, false, "reseau")
        }
    }

    /** Attestation (journal d'essai) puis entrée `inscription`. Rend le refus, ou null si c'est fait. */
    private fun inscrire(): String? {
        val a = http.post("$j/attester", "{\"tel_cle\":\"${Base64.getEncoder().encodeToString(telCle)}\"}".toByteArray(), "application/json")
        val at = Envoi.champ(a.texte(), "attestation")
        if (a.code != 200 || at == null) return Envoi.champ(a.texte(), "refus") ?: "http_${a.code}"
        val r = http.post("$j/entree", Envoi.corps(Envoi.inscription(telCle, cleReprisePub, at, maintenantS(), signer), null), "application/octet-stream")
        val refus = Envoi.champ(r.texte(), "refus")
        if (!(r.code == 200 && Envoi.champ(r.texte(), "accepte") == "true") && refus != "deja_inscrit") return refus ?: "http_${r.code}"
        etat.inscrit = true; sauver(etat)
        return null
    }
}
