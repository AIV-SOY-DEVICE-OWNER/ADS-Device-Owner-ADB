package com.jarvis.jaiview.porte.epreuves

import com.jaivu.porte.*
import com.jaivu.porte.epreuves.*
import com.jarvis.jaiview.porte.*
import java.security.*
import java.security.spec.*

/**
 * Canal des testeurs (permis « support_testeur ») et JV13 (connecteur du client, LECTURE SEULEMENT).
 * Référence JS du permis : site/seance-guide/support-testeur.mjs (mêmes règles).
 */
@Suppress("UNCHECKED_CAST")
class EpreuvesClient {
    private val pre = "aiv-apigateway-v1\n"
    private val inst = "5e1f0c3a9b7d4e2f8a6c1b0d3e5f7a9c"

    private fun signeur(graine: String): Pair<ByteArray, (ByteArray) -> ByteArray> {
        val seed = MessageDigest.getInstance("SHA-256").digest(graine.toByteArray())
        val priv = KeyFactory.getInstance("Ed25519").generatePrivate(EdECPrivateKeySpec(NamedParameterSpec.ED25519, seed))
        val kpg = KeyPairGenerator.getInstance("Ed25519")
        kpg.initialize(NamedParameterSpec.ED25519, object : SecureRandom() { override fun nextBytes(b: ByteArray) { seed.copyInto(b) } })
        val pub = LigneApiGateway.cleBrute("ed25519", kpg.generateKeyPair().public.encoded)
        return pub to { o: ByteArray -> Signature.getInstance("Ed25519").run { initSign(priv); update(o); sign() } }
    }
    private fun jeton(m: Map<String, Any?>, signe: (ByteArray) -> ByteArray): String {
        val corps = Json.canonique(m)
        return pre + corps + "\n" + LigneApiGateway.b64(signe(Json.versUtf8(pre + corps)))
    }
    private fun objet(vararg extra: Pair<String, Any?>, sans: String? = null): Map<String, Any?> {
        val m = linkedMapOf<String, Any?>("v" to 1L, "sorte" to "support_testeur", "inst" to inst, "emis_utc" to 1796100000L, "expire_utc" to 1798692000L)
        for ((k, v) in extra) m[k] = v
        if (sans != null) m.remove(sans)
        return m
    }
    private fun refuse(f: () -> Unit) = try { f(); false } catch (_: LigneApiGateway.Erreur) { true }

    fun tout() {
        Banc.groupe("Canal des testeurs (support_testeur)")
        val (pub, signe) = signeur("aiv-apigateway-vecteur-site")
        val (_, autre) = signeur("une-autre-cle")
        Banc.cas("permis bon : lu, inst rendu, toString sans le texte") {
            val p = PermisSupport.lire(pre, jeton(objet(), signe), pub, inst)
            verifie(p.inst == inst && p.expireUtc == 1798692000L); verifie(!p.toString().contains(pre.trim()))
        }
        Banc.cas("refus : autre clé, autre inst, sorte seance_guide, clé en trop, clé manquante, durée nulle") {
            verifie(refuse { PermisSupport.lire(pre, jeton(objet(), autre), pub, inst) })
            verifie(refuse { PermisSupport.lire(pre, jeton(objet(), signe), pub, "0".repeat(32)) })
            verifie(refuse { PermisSupport.lire(pre, jeton(objet("sorte" to "seance_guide"), signe), pub, inst) })
            verifie(refuse { PermisSupport.lire(pre, jeton(objet("plafond" to 30L), signe), pub, inst) })
            verifie(refuse { PermisSupport.lire(pre, jeton(objet(sans = "expire_utc"), signe), pub, inst) })
            verifie(refuse { PermisSupport.lire(pre, jeton(objet("expire_utc" to 1796100000L), signe), pub, inst) })
            verifie(refuse { PermisSupport.lire(pre, "x".repeat(PermisSupport.TEXTE_MAX + 1), pub, inst) })
        }

        Banc.groupe("JV13 : connecteur du client (lecture seule)")
        val source = object : SourceClient {
            override fun etat() = listOf(SourceClient.EtatApp("aiv", "vert", ""), SourceClient.EtatApp("ads", "orange", "Shizuku arrêté"))
            override fun anomalies(max: Int) = List(30) { SourceClient.Anomalie(100L - it, "com.exemple", 90L, "micro ouvert écran éteint") }
            override fun apps() = listOf(SourceClient.AppPermissions("com.exemple", "Exemple", 3))
            override fun permissions(paquet: String) = if (paquet == "com.exemple") listOf(SourceClient.Permission("RECORD_AUDIO", "micro", "accordée", "écouter le micro")) else emptyList()
            override fun sites(paquet: String): List<SourceClient.Site>? = null
        }
        val o = OutilsClient(source)
        Banc.cas("5 outils, tous readOnlyHint, aucun outil de projet ni d'action") {
            val l = o.liste()
            verifie(l.map { it["name"] } == OutilsClient.NOMS)
            verifie(l.all { (it["annotations"] as Map<String, Any?>)["readOnlyHint"] == true })
            verifie(Json.canonique(l).isNotEmpty())
        }
        Banc.cas("lectures en mots ; source muette = « indisponible », jamais inventé") {
            verifie(o.appeler("etat_telephone", emptyMap<String, Any?>()).contains("ads : orange — Shizuku arrêté"))
            verifie(o.appeler("anomalies_recentes", mapOf("nombre" to 3L)).lines().size == 3)
            verifie(o.appeler("permissions_app", mapOf("paquet" to "com.exemple")).contains("RECORD_AUDIO"))
            verifie(try { o.appeler("sites_app", mapOf("paquet" to "com.exemple")); false } catch (e: ErreurOutil) { e.message!!.contains("indisponible") })
        }
        Banc.cas("refus : outil inconnu, argument inconnu, paquet mal formé, nombre hors bornes") {
            verifie(try { o.appeler("ecrire_message", emptyMap<String, Any?>()); false } catch (_: NoSuchElementException) { true })
            verifie(try { o.appeler("etat_telephone", mapOf("x" to 1L)); false } catch (_: ErreurOutil) { true })
            verifie(try { o.appeler("permissions_app", mapOf("paquet" to "../etc")); false } catch (_: ErreurOutil) { true })
            verifie(try { o.appeler("anomalies_recentes", mapOf("nombre" to 99L)); false } catch (_: ErreurOutil) { true })
        }
    }
}
