package com.jarvis.jaiview.coeur

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.fragment.app.Fragment
import org.json.JSONArray
import org.json.JSONObject
import java.util.Base64

/**
 * Projets à plusieurs, sur la porte (23 nov. 2026). Chacun écrit SOUS SON NOM : Erick (sa session
 * de 12 h), Claude dans Termux (claude-termux), claude.ai (claude-ai, par son connecteur).
 * Seul Erick crée un projet et choisit ses membres. Chaque message reste signé par son auteur ;
 * la réponse de la porte est vérifiée avec sa clé (table signée).
 */
object ProjetsPorte {
    private val principal = Handler(Looper.getMainLooper())
    private const val PREFS = "projets_porte"
    private const val CLE_LISTE = "liste"
    private const val CLE_SUPPRIMES = "supprimes"
    private val HEX32 = Regex("^[0-9a-f]{32}$")

    data class Fiche(val id: String, val titre: String, val membres: List<String>, val nb: Int, val ferme: Int = 0, val pause: Int = 0)
    data class Msg(val n: Int, val de: String, val ts: Long, val action: String, val texte: String, val signatureOk: Boolean, val parSession: Boolean)
    data class Etape(val id: String, val titre: String, val attitre: String, val de: String, val fait: Boolean, val cochePar: String, val cocheTs: Long)
    data class Fichier(val id: String, val nom: String, val de: String, val ts: Long, val taille: Int, val complet: Boolean)

    const val PARTIE_MAX = 8000
    const val PARTIES_MAX = 24

    /** Étapes rendues par la porte (validation stricte : id hex, textes bornés). */
    fun etapes(etat: JSONObject): List<Etape> {
        val a = etat.optJSONArray("etapes") ?: return emptyList()
        return (0 until minOf(a.length(), 500)).mapNotNull { i ->
            val o = a.optJSONObject(i) ?: return@mapNotNull null
            val id = o.optString("etape"); if (!HEX32.matches(id)) return@mapNotNull null
            Etape(id, o.optString("titre").take(200), o.optString("attitre").take(40), o.optString("de").take(40),
                o.optBoolean("fait"), o.optString("coche_par").take(40), o.optLong("coche_ts"))
        }
    }

    fun fichiers(etat: JSONObject): List<Fichier> {
        val a = etat.optJSONArray("fichiers") ?: return emptyList()
        return (0 until minOf(a.length(), 200)).mapNotNull { i ->
            val o = a.optJSONObject(i) ?: return@mapNotNull null
            val id = o.optString("fichier"); if (!HEX32.matches(id)) return@mapNotNull null
            Fichier(id, o.optString("nom").take(120), o.optString("de").take(40), o.optLong("ts"), o.optInt("taille"), o.optBoolean("complet"))
        }
    }

    /** Texte d'un fichier : chaque partie revérifiée avec la clé de son auteur, puis recollée. Null si une signature manque. */
    fun texteFichier(ctx: Context, etat: JSONObject): Pair<String, Boolean>? {
        val a = etat.optJSONArray("envois") ?: return null
        val de = etat.optJSONObject("fichier")?.optString("de") ?: return null
        val pub = cleDe(ctx, de)
        val auts = etat.optJSONArray("autorisations")
        val b = StringBuilder(); var tousOk = pub != null
        for (i in 0 until minOf(a.length(), PARTIES_MAX)) {
            val o = a.optJSONObject(i) ?: return null
            if (o.optString("de") != de) return null
            // signée par sa clé, ou par une session qu'il a autorisée (autorisation jointe par la porte)
            if (pub == null || !(Guichet.envoiSigne(o, pub) || parSession(o, auts?.optJSONObject(i), de, pub))) tousOk = false
            b.append(try { JSONObject(o.optString("corps")).optString("texte") } catch (_: Exception) { return null })
        }
        return b.toString() to tousOk
    }

    /** Chaîne auteur → autorisation de session (signée par sa clé) → envoi (signé par la session). */
    private fun parSession(o: JSONObject, aut: JSONObject?, de: String, pub: ByteArray): Boolean = try {
        val ca = JSONObject(aut!!.optString("corps"))
        require(aut.optString("genre") == "session" && aut.optString("de") == de)
        require(o.optLong("ts") >= aut.optLong("ts") - 300 && o.optLong("ts") <= ca.getLong("expire"))
        val cle = Base64.getDecoder().decode(ca.getString("cle")).also { require(it.size == 32) }
        Guichet.envoiSigne(aut, pub) && Guichet.envoiSigne(o, cle)
    } catch (_: Exception) { false }

    /**
     * Envoi signé par la CLÉ du propriétaire (empreinte), jamais une session : pour ce qui est définitif
     * (supprimer un projet). La porte refuse la même demande signée par une session.
     * `suivre` : gardé pour les appelants ; JV5 (lot 0) : l'avis part de PorteJarvis.repondre pour TOUT envoi accepté.
     */
    fun envoyerParCle(f: Fragment, corps: JSONObject, titre: String, texte: String, ok: (JSONObject) -> Unit, echec: (String) -> Unit, suivre: Boolean = false) {
        val ctx = f.requireContext().applicationContext
        val r = Guichet.reglages(ctx) ?: return echec("guichet_absent")
        Guichet.refusLocal(r)?.let { return echec(it) }
        val (table, _) = CleProprietaire.derniereTable(ctx) ?: return echec("table_non_signee")
        Empreinte.confirmer(f, titre, texte, ok = {
            val prep = try {
                val e = Guichet.signer(Guichet.enveloppe(r.nom, "porte", "projet", corps.toString()), SigneurProprietaire)
                e to Guichet.signer(Guichet.releve(r.nom, e["id"] as String, 0), SigneurProprietaire)
            } catch (_: Exception) { null }
            if (prep == null) { echec("signature_impossible"); return@confirmer }
            Thread {
                try {
                    val rep = Guichet.envoyer(r, prep.first, listOf(prep.second), table.porte, null)
                    if (!rep.optBoolean("acceptee")) { principal.post { echec(rep.optString("raison")) }; return@Thread }
                    val etat = rep.optJSONObject("etat") ?: JSONObject()
                    garder(ctx, etat)
                    principal.post { ok(etat) }
                    // JV5 : l'avis « projet qui bouge » part de PorteJarvis.repondre (Suivi.avis), plus d'ici.
                } catch (e: Guichet.Echec) { principal.post { echec(e.raison) } }
                catch (e: Exception) { principal.post { echec(e.javaClass.simpleName) } }
            }.start()
        }, echec = echec)
    }

    private fun cleDe(ctx: Context, de: String): ByteArray? {
        PorteJarvis.cleExterneEnVigueur(de)?.let { return it }
        val octets = CleProprietaire.derniereTable(ctx)?.second
        return try { Base64.getDecoder().decode(JSONObject(String(octets!!, Charsets.UTF_8)).getJSONObject("identites").getJSONObject(de).getString("cle")) }
        catch (_: Exception) { ServeursMcp.liste(ctx).firstOrNull { it.nom == de }?.let { try { Base64.getDecoder().decode(it.cle) } catch (_: Exception) { null } } }
            ?.takeIf { it.size == 32 }
    }

    /** Ce qu'Erick peut inviter : les identités de la table signée, sauf lui-même. */
    /** Postes attendus (res/values) absents de la table signée du téléphone : la fenêtre Membres le dit. */
    fun postesManquants(ctx: Context): List<String> {
        val table = CleProprietaire.derniereTable(ctx)?.first?.identites?.map { it.first }?.toSet() ?: emptySet()
        return ctx.resources.getStringArray(com.jarvis.jaiview.R.array.jv_postes_attendus).filter { it !in table }
    }

    fun invitables(ctx: Context): List<Pair<String, String>> {
        val table = CleProprietaire.derniereTable(ctx)?.first?.identites
            ?.filter { it.second != "proprietaire" }?.map { it.first to it.second } ?: emptyList()
        // + les serveurs MCP externes créés ici (délégués par la clé d'Erick)
        return table + ServeursMcp.liste(ctx).filter { s -> table.none { it.first == s.nom } }.map { it.nom to "externe" }
    }

    fun proprietaire(ctx: Context): String = CleProprietaire.derniereTable(ctx)?.first?.identites
        ?.firstOrNull { it.second == "proprietaire" }?.first ?: "erick"

    fun listeGardee(ctx: Context): List<Fiche> = try {
        lireListe(JSONArray(ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(CLE_LISTE, "[]")))
    } catch (_: Exception) { emptyList() }

    private fun lireListe(a: JSONArray): List<Fiche> = (0 until minOf(a.length(), 200)).mapNotNull { i ->
        val o = a.optJSONObject(i) ?: return@mapNotNull null
        val id = o.optString("projet"); if (!HEX32.matches(id)) return@mapNotNull null
        val m = o.optJSONArray("membres") ?: JSONArray()
        Fiche(id, o.optString("titre").take(120), (0 until minOf(m.length(), 12)).map { m.optString(it).take(40) }, o.optInt("nb"), o.optInt("ferme"), o.optInt("pause").coerceAtLeast(0))
    }

    // ---- 0.18.0 : avancement (étapes cochées / étapes), gardé à chaque lecture d'un projet ----
    private const val PREFS_AVANCEMENT = "projets_avancement"

    /** Note le compte d'étapes d'un état de projet rendu par la porte (il contient TOUTES les étapes). */
    fun noterEtapes(ctx: Context, id: String, etat: JSONObject) {
        if (!HEX32.matches(id) || !etat.has("etapes")) return
        noterListe(ctx, id, etapes(etat))
    }

    /**
     * 27 nov. (Erick) : si le projet a un manifeste coché avec une section d'étapes, le compte se fait sur les étapes DU MANIFESTE
     * (non retirées) ; sinon sur toutes les étapes de la porte, comme avant.
     */
    fun noterListe(ctx: Context, id: String, l: List<Etape>) {
        if (!HEX32.matches(id)) return
        val c = manifesteEtapes(ctx, id)?.second?.let { com.jarvis.jaiview.etat.EtapesManifeste.compter(it, l.map { e -> e.titre to e.fait }) }
        val f = c?.faites ?: l.count { it.fait }
        val t = c?.total ?: l.size
        ctx.getSharedPreferences(PREFS_AVANCEMENT, Context.MODE_PRIVATE).edit().putString(id, "$f/$t").apply()
    }

    // ---- 27 nov. : les étapes écrites dans le manifeste COCHÉ (gardées avec l'empreinte du manifeste lu) ----
    private const val PREFS_MANIF_ETAPES = "projets_manifeste_etapes"

    fun noterManifesteEtapes(ctx: Context, id: String, empreinte: String, lignes: List<com.jarvis.jaiview.etat.EtapesManifeste.Ligne>) {
        if (!HEX32.matches(id)) return
        val a = JSONArray()
        for (l in lignes) a.put(JSONObject().put("i", l.id).put("t", l.titre).put("q", l.attitre).put("r", l.retiree))
        ctx.getSharedPreferences(PREFS_MANIF_ETAPES, Context.MODE_PRIVATE).edit()
            .putString(id, JSONObject().put("e", empreinte).put("l", a).toString()).apply()
    }

    /** (empreinte du manifeste lu, ses étapes), ou null : jamais lu. */
    fun manifesteEtapes(ctx: Context, id: String): Pair<String, List<com.jarvis.jaiview.etat.EtapesManifeste.Ligne>>? = try {
        val o = JSONObject(ctx.getSharedPreferences(PREFS_MANIF_ETAPES, Context.MODE_PRIVATE).getString(id, null) ?: return null)
        val a = o.getJSONArray("l")
        val l = (0 until minOf(a.length(), com.jarvis.jaiview.etat.EtapesManifeste.ETAPES_MAX)).map {
            val x = a.getJSONObject(it)
            com.jarvis.jaiview.etat.EtapesManifeste.Ligne(x.getString("i"), x.getString("t"), x.optString("q"), x.optBoolean("r"))
        }
        o.getString("e") to l   // liste vide = manifeste lu, sans section d'étapes (on ne le relit pas)
    } catch (_: Exception) { null }

    fun oublierManifesteEtapes(ctx: Context, id: String) {
        ctx.getSharedPreferences(PREFS_MANIF_ETAPES, Context.MODE_PRIVATE).edit().remove(id).apply()
    }

    /** Vrai si toutes les étapes comptées sont faites (au moins une) : le texte du projet passe au vert dans le menu. */
    fun toutFait(ctx: Context, id: String): Boolean = avancement(ctx, id)?.let { (f, t) -> t > 0 && f == t } ?: false

    /** (faites, total), ou null si ce projet n'a jamais été lu ici (inconnu : rien n'est affiché). */
    fun avancement(ctx: Context, id: String): Pair<Int, Int>? {
        val v = ctx.getSharedPreferences(PREFS_AVANCEMENT, Context.MODE_PRIVATE).getString(id, null) ?: return null
        val p = v.split("/"); if (p.size != 2) return null
        val f = p[0].toIntOrNull() ?: return null; val t = p[1].toIntOrNull() ?: return null
        return if (f in 0..t && t in 0..500) f to t else null
    }

    /** « 3/5 · 60 % », « aucune étape », ou null (inconnu). */
    fun texteAvancement(ctx: Context, id: String): String? {
        val (f, t) = avancement(ctx, id) ?: return null
        val pc = com.jarvis.jaiview.etat.Avancement.pourcent(f, t)
            ?: return com.jarvis.jaiview.etat.EtatsJarvis.cat?.aucuneEtape?.en(com.jarvis.jaiview.etat.EtatsJarvis.langue(ctx)) ?: ctx.getString(com.jarvis.jaiview.R.string.jv_projet_aucune_etape)
        return ctx.getString(com.jarvis.jaiview.R.string.jv_projet_avancement, f, t, pc)
    }

    fun nouvelId(): String = ByteArray(16).also { java.security.SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }

    /** Envoie un corps « projet » signé par la session (une empreinte au plus). `ok` reçoit l'état rendu par la porte. */
    fun envoyer(f: Fragment, corps: JSONObject, ok: (JSONObject) -> Unit, echec: (String) -> Unit) = envoyer(f, corps, true, ok, echec)

    /** `suivre` : gardé pour les appelants ; JV5 : l'avis part de PorteJarvis.repondre (Suivi.avis). */
    fun envoyer(f: Fragment, corps: JSONObject, suivre: Boolean, ok: (JSONObject) -> Unit, echec: (String) -> Unit) {
        val ctx = f.requireContext().applicationContext
        val r = Guichet.reglages(ctx) ?: return echec("guichet_absent")
        val (table, _) = CleProprietaire.derniereTable(ctx) ?: return echec("table_non_signee")
        Session.obtenir(f, ok = { sg ->
            Thread {
                try {
                    fun un(c: String): JSONObject {
                        val e = Guichet.signer(Guichet.enveloppe(r.nom, "porte", "projet", c), sg)
                        return Guichet.envoyer(r, e, listOf(Guichet.signer(Guichet.releve(r.nom, e["id"] as String, 0), sg)), table.porte, sg.entete)
                    }
                    // 0.17.3 : une lecture trop grande pour être signée d'un seul tenant est relue par tranches signées.
                    val rep = LectureTranches.completer(ctx, corps.toString(), un(corps.toString()), ::un)
                    if (!rep.optBoolean("acceptee")) { principal.post { echec(rep.optString("raison")) }; return@Thread }
                    val etat = rep.optJSONObject("etat") ?: JSONObject()
                    garder(ctx, etat)
                    principal.post { ok(etat) }
                } catch (e: Guichet.Echec) { principal.post { echec(e.raison) } }
                catch (e: Exception) { principal.post { echec(e.javaClass.simpleName) } }
            }.start()
        }, echec = { echec(it) })
    }

    /** Garde la liste rendue par la porte, ou met à jour la fiche du projet rendu (pour le panneau). */
    @Synchronized private fun garder(ctx: Context, etat: JSONObject) {
        val prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        // La liste rendue par la porte fait foi ; un projet supprimé n'y figure plus : sa pierre tombale est alors inutile.
        etat.optJSONArray("projets")?.let {
            prefs.edit().putString(CLE_LISTE, it.toString()).apply()
            val presents = (0 until minOf(it.length(), 200)).map { i -> it.optJSONObject(i)?.optString("projet").orEmpty() }.toSet()
            val pierres = prefs.getStringSet(CLE_SUPPRIMES, emptySet()).orEmpty()
            if (pierres.any { p -> p !in presents }) prefs.edit().putStringSet(CLE_SUPPRIMES, pierres.filter { p -> p in presents }.toSet()).apply()
            return
        }
        etat.optString("supprime").takeIf { HEX32.matches(it) }?.let { sid ->
            val a = try { JSONArray(prefs.getString(CLE_LISTE, "[]")) } catch (_: Exception) { JSONArray() }
            val n = JSONArray()
            for (i in 0 until minOf(a.length(), 200)) a.optJSONObject(i)?.takeIf { it.optString("projet") != sid }?.let { n.put(it) }
            // Une lecture partie AVANT la suppression peut revenir APRÈS et remettre le projet dans la liste : pierre tombale.
            val pierres = (prefs.getStringSet(CLE_SUPPRIMES, emptySet()).orEmpty() + sid).toList().takeLast(50).toSet()
            prefs.edit().putString(CLE_LISTE, n.toString()).putStringSet(CLE_SUPPRIMES, pierres).apply()
            ctx.getSharedPreferences(PREFS_AVANCEMENT, Context.MODE_PRIVATE).edit().remove(sid).apply()
            ctx.getSharedPreferences("projets_manifeste", Context.MODE_PRIVATE).edit().remove(sid).apply()
            return
        }
        val f = etat.optJSONObject("projet") ?: return
        if (!HEX32.matches(f.optString("projet"))) return
        if (f.optString("projet") in prefs.getStringSet(CLE_SUPPRIMES, emptySet()).orEmpty()) return
        val a = try { JSONArray(prefs.getString(CLE_LISTE, "[]")) } catch (_: Exception) { JSONArray() }
        val n = JSONArray().put(f)
        for (i in 0 until minOf(a.length(), 199)) a.optJSONObject(i)?.takeIf { it.optString("projet") != f.optString("projet") }?.let { n.put(it) }
        prefs.edit().putString(CLE_LISTE, n.toString()).apply()
    }

    fun liste(etat: JSONObject) = lireListe(etat.optJSONArray("projets") ?: JSONArray())

    /** Messages rendus par la porte ; la signature de chaque auteur est revérifiée avec SA clé de la table signée. */
    fun messages(ctx: Context, etat: JSONObject): List<Msg> {
        val octets = CleProprietaire.derniereTable(ctx)?.second
        val ids = try { JSONObject(String(octets!!, Charsets.UTF_8)).getJSONObject("identites") } catch (_: Exception) { null }
        val a = etat.optJSONArray("messages") ?: return emptyList()
        return (0 until minOf(a.length(), 200)).mapNotNull { i ->
            val m = a.optJSONObject(i) ?: return@mapNotNull null
            val o = m.optJSONObject("envoi") ?: return@mapNotNull null
            val c = try { JSONObject(o.optString("corps")) } catch (_: Exception) { return@mapNotNull null }
            val de = o.optString("de").take(40)
            // 0.17.1 : la clé désignée par la série signée (clesExternes) passe avant celle de la table
            val pub = PorteJarvis.cleExterneEnVigueur(de) ?: try { Base64.getDecoder().decode(ids!!.getJSONObject(de).getString("cle")) } catch (_: Exception) {
                // serveur MCP délégué : la clé que la délégation signée par Erick a fixée
                ServeursMcp.liste(ctx).firstOrNull { it.nom == de }?.let { try { Base64.getDecoder().decode(it.cle) } catch (_: Exception) { null } }
            }
            var parSession = false
            var sigOk = pub != null && pub.size == 32 && Guichet.envoiSigne(o, pub)
            if (!sigOk && pub != null) {
                // Signé par une session : l'autorisation jointe doit être signée par l'auteur (sa clé
                // de la table), viser cette clé de session, et couvrir l'heure du message.
                val aut = m.optJSONObject("autorisation")
                val cle = try {
                    val ca = JSONObject(aut!!.optString("corps"))
                    require(aut.optString("genre") == "session" && aut.optString("de") == de)
                    require(o.optLong("ts") >= aut.optLong("ts") - 300 && o.optLong("ts") <= ca.getLong("expire"))
                    Base64.getDecoder().decode(ca.getString("cle")).also { require(it.size == 32) }
                } catch (_: Exception) { null }
                if (cle != null && Guichet.envoiSigne(aut!!, pub) && Guichet.envoiSigne(o, cle)) { sigOk = true; parSession = true }
            }
            val texte = when (c.optString("action")) {
                "ecrire" -> c.optString("texte")
                "creer" -> c.optString("titre")
                "fermer" -> ""
                "archiver" -> c.optBoolean("archive").toString()
                "pause" -> c.optBoolean("pause").toString()
                "retirer_fichier" -> c.optString("fichier")
                "membres" -> (0 until (c.optJSONArray("membres")?.length() ?: 0)).joinToString(", ") { c.getJSONArray("membres").getString(it) }
                "etape" -> c.optString("titre") + if (c.optString("attitre").isNotEmpty()) "\u0000" + c.optString("attitre") else ""
                "cocher" -> c.optString("etape") + "\u0000" + c.optBoolean("fait")
                else -> return@mapNotNull null
            }.take(16000)
            Msg(m.optInt("n"), de, o.optLong("ts"), c.optString("action"), texte, sigOk, parSession)
        }
    }
}
