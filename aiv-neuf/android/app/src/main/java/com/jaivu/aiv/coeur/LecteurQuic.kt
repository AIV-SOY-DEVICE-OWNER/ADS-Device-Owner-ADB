// LecteurQuic.kt — le nom du site annoncé dans le premier paquet QUIC (HTTP/3).
//
// POURQUOI
// En QUIC, le ClientHello TLS (qui porte le nom du site, « SNI ») voyage dans les paquets
// « Initial ». Ils sont chiffrés, mais avec une clé que TOUT LE MONDE peut calculer : elle est
// dérivée de l'identifiant de connexion écrit en clair (RFC 9001, section 5.2). Ce n'est pas
// une protection, c'est un brouillage contre les intermédiaires maladroits. Lire ce nom ici,
// c'est exactement ce qu'AIV lit déjà en TCP : le nom annoncé, rien d'autre.
//
// CE QUI N'EST JAMAIS LU
// Seuls les paquets Initial du CLIENT, version 1, au plus quelques-uns par connexion. Les
// paquets suivants (Handshake, 1-RTT) ont des clés secrètes : ils ne sont ni lus ni tentés.
// Du ClientHello, on ne garde que le nom et la présence de l'extension ECH.
//
// Tout écart (autre version, paquet abîmé, trame inconnue) donne « pas de nom » : jamais
// d'exception vers l'appelant.
package com.jaivu.aiv.coeur

import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

object LecteurQuic {

    /** QUIC version 1 (RFC 9000). Les autres versions ne sont pas lues. */
    const val VERSION_1 = 1L

    /** Sel de la version 1 (RFC 9001, section 5.2). */
    private val SEL_V1 = hex("38762cf7f55934b34d179ae6a4c80cadccbb7f0a")

    /** Au plus ce nombre d'octets de ClientHello réassemblés (les ClientHello post-quantiques font ~1,8 Ko). */
    const val CRYPTO_MAX = 16_384

    /** Au plus ce nombre de datagrammes lus par connexion. */
    const val DATAGRAMMES_MAX = 4

    sealed class Resultat {
        class Trouve(val nom: String, val ech: Boolean) : Resultat()
        object PasEncore : Resultat()
        object Absent : Resultat()
    }

    class Cles(val cle: ByteArray, val iv: ByteArray, val hp: ByteArray)

    /** Clés « client Initial » dérivées de l'identifiant de connexion de destination. */
    fun clesClient(dcid: ByteArray): Cles {
        val initial = hmac(SEL_V1, dcid)
        val client = expandLabel(initial, "client in", 32)
        return Cles(expandLabel(client, "quic key", 16), expandLabel(client, "quic iv", 12), expandLabel(client, "quic hp", 16))
    }

    /**
     * Réassemble le ClientHello d'UNE connexion, datagramme après datagramme.
     * Non partagé entre fils : un assembleur par connexion, sur le fil du suivi.
     */
    class Assembleur {
        private var cles: Cles? = null
        private var vus = 0
        private var fini = false
        private val morceaux = java.util.TreeMap<Int, ByteArray>()
        private var total = 0

        fun ajouter(datagramme: ByteArray): Resultat {
            if (fini) return Resultat.Absent
            vus += 1
            if (vus > DATAGRAMMES_MAX) { fini = true; return Resultat.Absent }
            try {
                var pos = 0
                // Un datagramme peut contenir plusieurs paquets « collés » (RFC 9000, 12.2).
                while (pos < datagramme.size) {
                    val fin = paquet(datagramme, pos) ?: break
                    pos = fin
                }
            } catch (_: Exception) {
                fini = true
                return Resultat.Absent
            }
            val r = essayer()
            if (r !is Resultat.PasEncore) fini = true
            else if (vus >= DATAGRAMMES_MAX) { fini = true; return Resultat.Absent }
            return r
        }

        /** Lit un paquet long en-tête à [debut]. Retourne la position après lui, ou null pour s'arrêter. */
        private fun paquet(d: ByteArray, debut: Int): Int? {
            val l = Lecteur(d, debut)
            val premier = l.u8()
            if (premier and 0x80 == 0) return null            // en-tête court : clés secrètes, on s'arrête
            val version = l.u32()
            if (version != VERSION_1) return null
            val type = (premier shr 4) and 0x03
            val lgDcid = l.u8(); if (lgDcid > 20) return null
            val dcid = l.octets(lgDcid)
            val lgScid = l.u8(); if (lgScid > 20) return null
            l.sauter(lgScid)
            if (type != 0) {                                  // pas Initial : on saute s'il a une longueur
                if (type == 3) return null                     // Retry : pas de longueur, on s'arrête
                val lg = l.varint(); l.sauter(lg.toInt()); return l.pos
            }
            val lgJeton = l.varint(); if (lgJeton > 2048) return null
            l.sauter(lgJeton.toInt())
            val longueur = l.varint().toInt()
            val debutPn = l.pos
            val finPaquet = debutPn + longueur
            if (longueur < 20 || finPaquet > d.size) return null
            // Les clés viennent du DCID du PREMIER Initial du client (il ne change pas tant que
            // le serveur n'a pas répondu ; s'il change, les clés restent celles du premier).
            val k = cles ?: clesClient(dcid).also { cles = it }

            // Protection d'en-tête : masque = AES-ECB(hp, échantillon), échantillon à pn+4.
            if (debutPn + 4 + 16 > d.size) return null
            val masque = aesEcb(k.hp, d.copyOfRange(debutPn + 4, debutPn + 20))
            val premierClair = premier xor (masque[0].toInt() and 0x0f)
            val lgPn = (premierClair and 0x03) + 1
            val entete = d.copyOfRange(debut, debutPn + lgPn)
            entete[0] = premierClair.toByte()
            var pn = 0L
            for (i in 0 until lgPn) {
                val b = (d[debutPn + i].toInt() xor masque[1 + i].toInt()) and 0xff
                entete[debutPn - debut + i] = b.toByte()
                pn = (pn shl 8) or b.toLong()
            }
            val nonce = k.iv.copyOf()
            for (i in 0 until 8) nonce[11 - i] = (nonce[11 - i].toInt() xor ((pn shr (8 * i)) and 0xff).toInt()).toByte()
            val chiffre = d.copyOfRange(debutPn + lgPn, finPaquet)
            val clair = aesGcm(k.cle, nonce, entete, chiffre) ?: return null
            trames(clair)
            return finPaquet
        }

        private fun trames(p: ByteArray) {
            val l = Lecteur(p, 0)
            while (l.pos < p.size) {
                when (val t = l.varint()) {
                    0x00L, 0x01L -> {}                          // PADDING, PING
                    0x02L, 0x03L -> {                           // ACK (rare dans un Initial client)
                        l.varint(); l.varint()
                        val n = l.varint(); l.varint()
                        if (n > 64) throw IllegalStateException("ack trop long")
                        for (i in 0 until n.toInt()) { l.varint(); l.varint() }
                        if (t == 0x03L) { l.varint(); l.varint(); l.varint() }
                    }
                    0x06L -> {                                  // CRYPTO
                        val decalage = l.varint()
                        val lg = l.varint()
                        if (decalage + lg > CRYPTO_MAX) throw IllegalStateException("trop long")
                        val o = l.octets(lg.toInt())
                        if (!morceaux.containsKey(decalage.toInt())) { morceaux[decalage.toInt()] = o; total += o.size }
                        if (total > CRYPTO_MAX) throw IllegalStateException("trop long")
                    }
                    else -> return                              // trame inattendue : on n'en lit pas plus
                }
            }
        }

        /** Rassemble les octets contigus depuis 0 et tente de lire le ClientHello. */
        private fun essayer(): Resultat {
            val tampon = java.io.ByteArrayOutputStream()
            var attendu = 0
            for ((dec, o) in morceaux) {
                if (dec > attendu) break
                val depuis = attendu - dec
                if (depuis < o.size) { tampon.write(o, depuis, o.size - depuis); attendu = dec + o.size }
            }
            return NomClientHello.lire(tampon.toByteArray())
        }
    }

    // ---- outils cryptographiques (javax.crypto : rien d'écrit à la main) ----------------------

    private fun hmac(cle: ByteArray, donnees: ByteArray): ByteArray =
        Mac.getInstance("HmacSHA256").run { init(SecretKeySpec(cle, "HmacSHA256")); doFinal(donnees) }

    /** HKDF-Expand-Label de TLS 1.3 (RFC 8446, 7.1), contexte vide. */
    fun expandLabel(secret: ByteArray, etiquette: String, longueur: Int): ByteArray {
        val complet = ("tls13 $etiquette").toByteArray(Charsets.US_ASCII)
        val info = byteArrayOf((longueur shr 8).toByte(), longueur.toByte(), complet.size.toByte()) + complet + byteArrayOf(0)
        val sortie = java.io.ByteArrayOutputStream()
        var t = ByteArray(0)
        var i = 1
        while (sortie.size() < longueur) {
            t = hmac(secret, t + info + byteArrayOf(i.toByte()))
            sortie.write(t); i += 1
        }
        return sortie.toByteArray().copyOf(longueur)
    }

    private fun aesEcb(cle: ByteArray, bloc: ByteArray): ByteArray =
        Cipher.getInstance("AES/ECB/NoPadding").run { init(Cipher.ENCRYPT_MODE, SecretKeySpec(cle, "AES")); doFinal(bloc) }

    private fun aesGcm(cle: ByteArray, nonce: ByteArray, aad: ByteArray, chiffre: ByteArray): ByteArray? = try {
        Cipher.getInstance("AES/GCM/NoPadding").run {
            init(Cipher.DECRYPT_MODE, SecretKeySpec(cle, "AES"), GCMParameterSpec(128, nonce))
            updateAAD(aad)
            doFinal(chiffre)
        }
    } catch (_: Exception) { null }

    fun hex(s: String): ByteArray = ByteArray(s.length / 2) { s.substring(2 * it, 2 * it + 2).toInt(16).toByte() }

    /** Lecture bornée : toute sortie de tableau lève, et l'assembleur abandonne. */
    internal class Lecteur(private val d: ByteArray, var pos: Int) {
        fun u8(): Int { if (pos >= d.size) throw IndexOutOfBoundsException(); return d[pos++].toInt() and 0xff }
        fun u16(): Int = (u8() shl 8) or u8()
        fun u24(): Int = (u8() shl 16) or (u8() shl 8) or u8()
        fun u32(): Long = (u8().toLong() shl 24) or (u8().toLong() shl 16) or (u8().toLong() shl 8) or u8().toLong()
        fun varint(): Long {
            val b = u8(); val n = 1 shl (b shr 6)
            var v = (b and 0x3f).toLong()
            for (i in 1 until n) v = (v shl 8) or u8().toLong()
            return v
        }
        fun octets(n: Int): ByteArray {
            if (n < 0 || pos + n > d.size) throw IndexOutOfBoundsException()
            return d.copyOfRange(pos, pos + n).also { pos += n }
        }
        fun sauter(n: Int) { if (n < 0 || pos + n > d.size) throw IndexOutOfBoundsException(); pos += n }
        fun reste(): Int = d.size - pos
    }
}

/**
 * Nom annoncé (SNI) dans un message ClientHello TLS 1.3 SANS en-tête d'enregistrement
 * (forme QUIC : type 1, longueur sur 3 octets, puis le corps).
 */
object NomClientHello {
    private const val EXT_NOM = 0x0000
    private const val EXT_ECH = 0xfe0d

    fun lire(m: ByteArray): LecteurQuic.Resultat {
        if (m.size < 4) return LecteurQuic.Resultat.PasEncore
        if (m[0].toInt() != 1) return LecteurQuic.Resultat.Absent
        val lg = ((m[1].toInt() and 0xff) shl 16) or ((m[2].toInt() and 0xff) shl 8) or (m[3].toInt() and 0xff)
        if (lg > LecteurQuic.CRYPTO_MAX) return LecteurQuic.Resultat.Absent
        if (m.size < 4 + lg) return LecteurQuic.Resultat.PasEncore
        return try {
            val l = LecteurQuic.Lecteur(m.copyOfRange(4, 4 + lg), 0)
            l.sauter(2 + 32)                       // version, aléa
            l.sauter(l.u8())                       // identifiant de session
            l.sauter(l.u16())                      // suites
            l.sauter(l.u8())                       // compression
            val finExt = l.u16() + l.pos
            var nom: String? = null
            var ech = false
            while (l.pos + 4 <= finExt) {
                val type = l.u16(); val lgExt = l.u16()
                val corps = l.octets(lgExt)
                if (type == EXT_ECH) ech = true
                if (type == EXT_NOM && nom == null) nom = nomDe(corps)
            }
            if (nom != null) LecteurQuic.Resultat.Trouve(nom, ech) else LecteurQuic.Resultat.Absent
        } catch (_: Exception) { LecteurQuic.Resultat.Absent }
    }

    private fun nomDe(corps: ByteArray): String? {
        val l = LecteurQuic.Lecteur(corps, 0)
        val finListe = l.u16() + 2
        while (l.pos + 3 <= finListe) {
            val type = l.u8(); val n = l.u16()
            val o = l.octets(n)
            if (type == 0) {
                val s = String(o, Charsets.US_ASCII).lowercase()
                return if (ValidateurFlux.nomHote(s)) s else null
            }
        }
        return null
    }
}
