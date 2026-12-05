package com.jarvis.jaiview.coeur

import android.content.Context
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyInfo
import android.security.keystore.KeyProperties
import androidx.annotation.RequiresApi
import java.io.File
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.util.Base64

/**
 * Clé de propriétaire d'Erick (décision D4, 22 nov. 2026).
 *
 * Paire Ed25519 née dans le Keystore Android du téléphone : la partie privée n'en sort jamais
 * (non exportable). Chaque signature demande l'empreinte ou le code du téléphone (30 s).
 * Elle signe la table de la porte : Ed25519 sur `porte-table-v1\n` + octets exacts du fichier,
 * comme `outils/signer_table.py` de la porte. Rien de définitif : la clé disparaît si l'app
 * est désinstallée, et une nouvelle table peut être signée par une nouvelle clé.
 */
object CleProprietaire {
    const val ALIAS = "jarvis_proprietaire_ed25519"
    private const val KEYSTORE = "AndroidKeyStore"
    val PREFIXE_TABLE: ByteArray = "porte-table-v1\n".toByteArray(Charsets.UTF_8)
    /** Durée de validité de la confirmation (empreinte / code) pour une signature. */
    const val DUREE_AUTH_S = 30

    fun disponible(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU

    private fun ks(): KeyStore = KeyStore.getInstance(KEYSTORE).apply { load(null) }

    fun existe(): Boolean = disponible() && try { ks().containsAlias(ALIAS) } catch (_: Exception) { false }

    /** Crée la clé. Refuse s'il y en a déjà une (on n'écrase jamais la clé du propriétaire). */
    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    fun creer() {
        check(!existe()) { "cle_existe_deja" }
        val spec = KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_SIGN)
            .setAlgorithmParameterSpec(ECGenParameterSpec("ed25519"))
            .setDigests(KeyProperties.DIGEST_NONE)
            .setUserAuthenticationRequired(true)
            .setUserAuthenticationParameters(
                DUREE_AUTH_S,
                KeyProperties.AUTH_BIOMETRIC_STRONG or KeyProperties.AUTH_DEVICE_CREDENTIAL
            )
            .build()
        KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, KEYSTORE).apply { initialize(spec) }.generateKeyPair()
    }

    /** Clé publique brute (32 octets), le format de la porte (`proprietaire.pub` en base64). */
    fun publiqueBrute(): ByteArray? {
        if (!existe()) return null
        val spki = ks().getCertificate(ALIAS)?.publicKey?.encoded ?: return null
        // SubjectPublicKeyInfo Ed25519 = 12 octets d'en-tête + 32 octets de clé.
        if (spki.size != 44) return null
        return spki.copyOfRange(12, 44)
    }

    fun publiqueB64(): String? = publiqueBrute()?.let { Base64.getEncoder().encodeToString(it) }

    /** Empreinte comme la porte : sha256 de la clé brute, 16 premiers hexa, par groupes de 4. */
    fun empreinte(brute: ByteArray): String {
        val h = MessageDigest.getInstance("SHA-256").digest(brute).joinToString("") { "%02x".format(it) }.take(16)
        return h.chunked(4).joinToString("-")
    }

    /** Où vit la clé : « StrongBox », « TEE », « logiciel » ou « ? ». */
    fun niveau(): String = try {
        val k = ks().getKey(ALIAS, null) as PrivateKey
        // Clé Ed25519 : KeyFactory du Keystore peut refuser k.algorithm → on essaie aussi « EC »
        // (24 nov. : l'écran affichait « ? »).
        val info = listOf(k.algorithm, KeyProperties.KEY_ALGORITHM_EC).firstNotNullOf { alg ->
            try { KeyFactory.getInstance(alg, KEYSTORE).getKeySpec(k, KeyInfo::class.java) } catch (_: Exception) { null }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) when (info.securityLevel) {
            KeyProperties.SECURITY_LEVEL_STRONGBOX -> "StrongBox"
            KeyProperties.SECURITY_LEVEL_TRUSTED_ENVIRONMENT -> "TEE"
            KeyProperties.SECURITY_LEVEL_SOFTWARE -> "logiciel"
            KeyProperties.SECURITY_LEVEL_UNKNOWN_SECURE -> "TEE"
            else -> "?"
        } else "?"
    } catch (_: Exception) { "?" }

    /** Signe la table (octets exacts). Lève UserNotAuthenticatedException si la confirmation manque. */
    fun signerTable(octets: ByteArray): String {
        val k = ks().getKey(ALIAS, null) as PrivateKey
        val s = Signature.getInstance("Ed25519").apply { initSign(k); update(PREFIXE_TABLE); update(octets) }
        return Base64.getEncoder().encodeToString(s.sign())
    }

    /** Signe des octets déjà préfixés (enveloppe de la porte). Même règle d'empreinte (30 s). */
    fun signerOctets(octets: ByteArray): String {
        val k = ks().getKey(ALIAS, null) as PrivateKey
        val s = Signature.getInstance("Ed25519").apply { initSign(k); update(octets) }
        return Base64.getEncoder().encodeToString(s.sign())
    }

    /** La dernière table signée gardée ici, si sa signature est bien celle de cette clé. */
    fun derniereTable(contexte: Context): Pair<ResumeTable, ByteArray>? {
        val d = dossierRemise(contexte)
        val motif = Regex("^table-serie-(\\d+)\\.json$")
        return d.listFiles()?.filter { motif.matches(it.name) && File(d, it.name + ".sig").exists() }
            ?.mapNotNull { f ->
                val octets = f.readBytes()
                val sig = File(d, f.name + ".sig").readText().trim()
                val r = ResumeTable.lire(octets)
                if (r != null && verifier(octets, sig)) r to octets else null
            }?.maxByOrNull { it.first.serie }
    }

    /** Revérifie la signature avec la clé publique du Keystore (aucune clé privée). */
    fun verifier(octets: ByteArray, signatureB64: String): Boolean = try {
        val pub = ks().getCertificate(ALIAS).publicKey
        Signature.getInstance("Ed25519").run {
            initVerify(pub); update(PREFIXE_TABLE); update(octets); verify(Base64.getDecoder().decode(signatureB64))
        }
    } catch (_: Exception) { false }

    /** Dossier de l'app lisible par le shell (Android/data/<app>/files/porte), pour la remise au serveur. */
    fun dossierRemise(contexte: Context): File =
        File(contexte.getExternalFilesDir(null) ?: contexte.filesDir, "porte").apply { mkdirs() }
}

/** Résumé d'une table à signer (postes et identités, sans modèles), pour qu'Erick voie ce qu'il signe. Validation stricte. */
data class ResumeTable(
    val serie: Int,
    val empreintePorte: String,
    val identites: List<Triple<String, String, String>>, // nom, type, empreinte
    val porte: ByteArray,
    val routes: Map<String, List<String>>
) {
    companion object {
        const val TAILLE_MAX = 256 * 1024
        private val NOM = Regex("^[a-z][a-z0-9-]{1,39}$")

        fun lire(octets: ByteArray): ResumeTable? = try {
            require(octets.size in 2..TAILLE_MAX)
            val o = org.json.JSONObject(String(octets, Charsets.UTF_8))
            require(o.getInt("v") == 1)
            // Les modèles ne sont plus dans la table (réglage à part) : une table qui en porte est refusée.
            require(!o.has("modeles"))
            val serie = o.getInt("serie"); require(serie >= 1)
            val porte = Base64.getDecoder().decode(o.getString("porte")); require(porte.size == 32)
            val ids = o.getJSONObject("identites")
            val liste = ids.keys().asSequence().sorted().map { nom ->
                require(NOM.matches(nom))
                val f = ids.getJSONObject(nom)
                val cle = Base64.getDecoder().decode(f.getString("cle")); require(cle.size == 32)
                Triple(nom, f.getString("type").take(20), CleProprietaire.empreinte(cle))
            }.toList()
            require(liste.isNotEmpty() && liste.size <= 50)
            val r = o.getJSONObject("routes")
            val routes = r.keys().asSequence().associateWith { k ->
                val a = r.getJSONArray(k); (0 until a.length()).map { a.getString(it) }
            }
            ResumeTable(serie, CleProprietaire.empreinte(porte), liste, porte, routes)
        } catch (_: Exception) { null }
    }

    fun texte(): String = buildString {
        append("Série ").append(serie).append('\n')
        append("Porte : ").append(empreintePorte).append("\n\n")
        for ((nom, type, emp) in identites) {
            append(nom).append(" (").append(type).append(") ").append(emp)
            append('\n')
        }
        append('\n')
        for ((de, a) in routes.toSortedMap()) append("ordres : ").append(de).append(" → ").append(a.joinToString(", ")).append('\n')
    }
}
