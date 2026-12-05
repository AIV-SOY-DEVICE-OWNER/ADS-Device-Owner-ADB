package com.jarvis.jaiview.ligne

import android.content.Context
import com.jarvis.jaiview.coeur.CleProprietaire
import com.jarvis.jaiview.coeur.Connecteurs
import com.jarvis.jaiview.coeur.JournalTerminal
import com.jarvis.jaiview.coeur.LignesConnecteurs
import com.jarvis.jaiview.coeur.PorteJarvis
import com.jarvis.jaiview.coeur.Suivi
import com.jarvis.jaiview.porte.LigneApiGateway
import com.jarvis.jaiview.porte.LigneConnecteur
import com.jarvis.jaiview.porte.OutilsMcp
import com.jarvis.jaiview.porte.PassageMcp
import com.jarvis.jaiview.porte.PorteMembre
import com.jarvis.jaiview.porte.RegistreConnecteurs
import com.jarvis.jaiview.porte.ReglagesMcp
import com.jarvis.jaiview.porte.ServeurMcp
import java.security.SecureRandom
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * Le passage d'un appel MCP arrivé par la ligne (annexe v0.2, §6) au serveur MCP de Jarvis, branché comme claude-termux
 * l'a décrit au n° 2239 :
 * - un seul RegistreConnecteurs par processus, nourri par la copie locale des lignes ACCEPTÉES par la porte
 *   (LignesConnecteurs), chaque ligne revérifiée par la signature d'Erick (cleProprietaire) ;
 * - un seul PassageMcp ; rafraichir() = porte ouverte ET copie relue sans erreur ;
 * - serveurDe(membre) : un ServeurMcp SEULEMENT si le Keystore a la clé de ce membre ET si c'est celle de la série signée
 *   (PorteJarvis.signeurExterne) ; la porte est appelée en processus (PorteJarvis.repondre), jamais par HTTP.
 * Rien du contenu d'un appel n'est écrit au journal.
 */
object Passage {
    private val rnd = SecureRandom()
    private fun hex32() = ByteArray(16).also { rnd.nextBytes(it) }.joinToString("") { "%02x".format(it) }

    private class Pieces(val passage: PassageMcp, val registre: RegistreConnecteurs, val serveurDe: (String) -> ServeurMcp?, var lues: Int = 0)
    @Volatile private var pieces: Pieces? = null

    /**
     * 3.1 (53) : UN serveur MCP par membre, gardé entre les appels, avec sa mémoire (OutilsMcp relit les projets à partir
     * du dernier n° lu). Avant, chaque appel rebâtissait tout et relisait les 5 projets depuis le n° 0 : « initialize »
     * prenait 5 à 7 s par la ligne, et claude.ai abandonnait avant la réponse. Le serveur gardé ne sert que tant que la clé
     * du membre en vigueur (série signée) ET la clé de la porte sont les mêmes ; sinon il est rebâti (ou retiré).
     */
    private class Servi(val cles: String, val serveur: ServeurMcp)
    private val servis = HashMap<String, Servi>()
    private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }

    @Synchronized private fun pieces(c: Context): Pieces? {
        pieces?.let { return it }
        val r = ReglagesLigne.lire(c) ?: return null
        val rl = LigneConnecteur.lireReglages(c.assets.open("connecteurs.json").use { it.readBytes() }, Connecteurs.baseUrl(c) ?: return null)
        val rm = ReglagesMcp.lire(c.assets.open("mcp-jarvis.json").use { it.readBytes() })
        val proprio = CleProprietaire.publiqueBrute() ?: return null
        val registre = RegistreConnecteurs(rl, proprio, r.proprietaire, r.connecteurForme, r.ligneConnecteurMax)
        val utc = { System.currentTimeMillis() / 1000 }
        val interdits = { setOfNotNull(Connecteurs.projetConnu(c), Suivi.projetConnu(c)) + registre.projets }
        val serveurDe = { membre: String ->
            val s = PorteJarvis.signeurExterne(c, membre)
            val clePorte = PorteJarvis.clePorteEnVigueur()
            synchronized(servis) {
                if (s == null || clePorte == null) { servis.remove(membre); null }
                else {
                    val cles = hex(s.publique()) + ":" + hex(clePorte)
                    servis[membre]?.takeIf { it.cles == cles }?.serveur ?: run {
                        val p = PorteMembre(rm, membre, { o -> s.signer(o) }, { b -> PorteJarvis.repondre(b) }, clePorte, utc, ::hex32)
                        ServeurMcp(rm, OutilsMcp(rm, p, r.proprietaire, proprio, interdits, ::hex32, github = { t -> GithubLigne.demander(t, r.githubAttenteS) }), membre, utc)
                            .also { servis[membre] = Servi(cles, it) }
                    }
                }
            }
        }
        lateinit var ici: Pieces
        val rafraichir = { PorteJarvis.clePorteEnVigueur() != null && relire(c, ici) }
        val journal = { quoi: String, champs: Map<String, Any?> ->
            JournalTerminal.ecrire("ligne-apigateway", "$ $quoi " + champs.filterKeys { it != "source" }.entries.joinToString(" ") { "${it.key}=${it.value}" })
        }
        ici = Pieces(PassageMcp(r.cheminMcp, registre, rafraichir, serveurDe, journal), registre, serveurDe)
        pieces = ici
        return ici
    }

    /** Relit les lignes ajoutées depuis la dernière fois ; chacune repasse par la vérification de la signature d'Erick. */
    @Suppress("UNCHECKED_CAST")
    @Synchronized private fun relire(c: Context, p: Pieces): Boolean = try {
        val toutes = LignesConnecteurs.toutes(c)
        for (t in toutes.drop(p.lues)) {
            val m = com.jaivu.porte.Json.lire(t, true, 8) as Map<String, Any?>
            val pid = m["pid"] as String
            p.registre.trouverProjet(pid)
            p.registre.appliquer(pid, m)?.let { raison -> JournalTerminal.ecrire("ligne-apigateway", "$ ligne de connecteur rejetée : $raison") }
        }
        p.lues = toutes.size
        true
    } catch (e: Exception) {
        JournalTerminal.ecrire("ligne-apigateway", "$ copie des lignes illisible (${e.javaClass.simpleName})"); false
    }

    /**
     * À l'ouverture de la ligne : lit la mémoire de chaque membre externe AVANT le premier appel, pour que « initialize »
     * réponde vite. Écrit au journal le temps pris (rien du contenu).
     */
    fun prechauffer(c: Context) {
        try {
            val p = pieces(c) ?: return
            for (membre in PorteJarvis.conf(c)?.clesExternes?.keys.orEmpty()) {
                val t0 = System.currentTimeMillis()
                val s = p.serveurDe(membre) ?: continue
                s.instructions()
                JournalTerminal.ecrire("ligne-apigateway", "$ mémoire prête pour $membre (${System.currentTimeMillis() - t0} ms)")
            }
        } catch (e: Exception) {
            JournalTerminal.ecrire("ligne-apigateway", "$ préchauffage impossible (${e.javaClass.simpleName})")
        }
    }

    fun servir(c: Context, a: LigneApiGateway.Appel): String = try {
        val p = pieces(c) ?: return erreur(a, "Jarvis : réglages, inscription ou clé du propriétaire absents")
        val t0 = System.currentTimeMillis()
        p.passage.servir(a).also {
            val ms = System.currentTimeMillis() - t0
            if (ms >= 2000) JournalTerminal.ecrire("ligne-apigateway", "$ appel lent : $ms ms")
        }
    } catch (e: Exception) {
        JournalTerminal.ecrire("ligne-apigateway", "$ passage impossible (${e.javaClass.simpleName})")
        erreur(a, "Jarvis : passage impossible (${e.javaClass.simpleName})")
    }

    private fun erreur(a: LigneApiGateway.Appel, message: String): String {
        val corps = org.json.JSONObject().put("jsonrpc", "2.0").put("id", org.json.JSONObject.NULL)
            .put("error", org.json.JSONObject().put("code", -32005).put("message", message)).toString()
        return LigneApiGateway.reponse(a.id, 503, "application/json", null, corps.toByteArray(Charsets.UTF_8))
    }
}

/**
 * Les trames « github » sur la ligne (annexe v0.3, §6 bis) : la demande part par la ligne, la réponse « github_reponse »
 * revient par son id. Le site vérifie tout (installation permise, dépôts, droit, chemin) et écrit au journal AVANT le jeton.
 */
object GithubLigne {
    private val attentes = ConcurrentHashMap<String, CompletableFuture<String>>()
    private val rnd = SecureRandom()

    /**
     * AG16 : le transport des outils GitHub d'OutilsMcp. [t] = la trame « github » SANS v/sorte/id (forme vérifiée par
     * LigneApiGateway.github) ; rend la « github_reponse » lue SANS v/sorte/id, ou null si la ligne est coupée ou muette
     * au-delà de [attenteS]. Une réponse que la porte ne connaît pas (502 du site, refus d'une autre sorte) rend
     * {statut, refus} : l'outil dit alors « refusé par le site » au lieu de « Jarvis hors ligne ».
     */
    @Suppress("UNCHECKED_CAST")
    fun demander(t: Map<String, Any?>, attenteS: Long): Map<String, Any?>? {
        val id = ByteArray(8).also { rnd.nextBytes(it) }.joinToString("") { "%02x".format(it) }
        val trame = LigneApiGateway.github(id, t)
        val f = CompletableFuture<String>()
        attentes[id] = f
        if (!ServiceLigne.envoyer(trame)) { attentes.remove(id); return null }
        val texte = try { f.get(attenteS, TimeUnit.SECONDS) } catch (_: Exception) { null } finally { attentes.remove(id) } ?: return null
        return try { LigneApiGateway.lireGithubReponse(texte).second } catch (_: LigneApiGateway.Erreur) {
            val o = try { com.jaivu.porte.Json.lire(texte, false, 6) as? Map<String, Any?> } catch (_: Exception) { null }
            val refus = (o?.get("refus") as? String)?.take(40)?.takeIf { Regex("^[a-z_]{1,40}$").matches(it) } ?: "reponse_illisible"
            linkedMapOf("statut" to ((o?.get("statut") as? Long) ?: 502L), "refus" to refus)
        }
    }

    fun recevoir(texte: String) {
        val id = try { org.json.JSONObject(texte).optString("id") } catch (_: Exception) { return }
        attentes.remove(id)?.complete(texte)
    }
}

/**
 * Règles de réveil dans API Gateway (décision d'Erick, 2 déc. 2026) : la trame « declencheur » part par la ligne, la
 * décision « reveil » revient par son id. Rien d'autre que ce que AvisProjet met dans la trame (jamais le texte).
 */
object ReveilLigne {
    private val attentes = ConcurrentHashMap<String, CompletableFuture<String>>()

    /** La réponse « reveil » brute, ou null si la ligne est coupée ou muette au-delà de [attenteS]. */
    fun demander(trame: String, id: String, attenteS: Long): String? {
        val f = CompletableFuture<String>()
        attentes[id] = f
        if (!ServiceLigne.envoyer(trame)) { attentes.remove(id); return null }
        return try { f.get(attenteS, TimeUnit.SECONDS) } catch (_: Exception) { null } finally { attentes.remove(id) }
    }

    fun recevoir(texte: String) {
        val id = com.jarvis.jaiview.porte.AvisProjet.idReveil(texte) ?: return
        attentes.remove(id)?.complete(texte)
    }
}
