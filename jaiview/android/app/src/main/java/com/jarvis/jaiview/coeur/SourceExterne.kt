package com.jarvis.jaiview.coeur

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.fragment.app.Fragment
import com.jaivu.porte.Json
import com.jarvis.jaiview.R
import com.jarvis.jaiview.porte.ConversationExterne
import org.json.JSONObject
import java.io.File
import java.util.Base64

/**
 * Source de réponse EXTERNE (0.17.0) : un membre « externe » de la table signée (ex. claude-termux,
 * affiché « Jarvis-code »). La question d'Erick part comme un message « ecrire » signé par sa session
 * dans le projet « conversation » (Erick + le membre) ; la réponse est le premier message du membre
 * après elle, signé par SA clé (revérifiée avec la table signée). Aucune autre voie : la table n'a
 * pas de route vers un externe (voir ConversationExterne).
 * Délai `attente_s` dépassé : « … ne répond pas encore », sans planter ; on guette encore jusqu'à
 * `veille_max_s`, et la réponse tardive est gardée, notifiée et montrée si l'écran est là.
 * Point d'accroche du futur réveil par ADS : ligne « en_attente » dans le fichier d'état local.
 */
class SourceExterne(private val fragment: Fragment, private val membre: String,
                    /** 3 déc. : le poste dont ce membre est le MODÈLE (état signé de la porte) ; la question porte sa marque « [poste] ». */
                    private val posteRelais: String? = null) : SourceReponse {
    private val principal = Handler(Looper.getMainLooper())
    @Volatile private var arrete = false
    @Volatile private var detache = false
    @Volatile private var garde: ((String) -> Unit)? = null

    companion object {
        const val ASSET = "sources-externes.json"
        private const val PREFS = "sources_externes"
        const val CLE_CHOIX = "source_conversation"
        /** Une seule veille par membre : chaque question prend un nouveau numéro, l'ancienne veille s'arrête. */
        private val generations = HashMap<String, Int>()
        @Synchronized private fun nouvelle(membre: String): Int = ((generations[membre] ?: 0) + 1).also { generations[membre] = it }
        @Synchronized private fun courante(membre: String, g: Int): Boolean = generations[membre] == g

        fun reglages(c: Context): ConversationExterne.Reglages? =
            try { ConversationExterne.lireReglages(c.assets.open(ASSET).use { it.readBytes() }) } catch (_: Exception) { null }
                ?.let { r ->
                    // 3 déc. : sources d'origine non retirées + membres ajoutés « source » (MembresExternes).
                    ConversationExterne.Reglages(com.jarvis.jaiview.porte.MembresAjoutes.sources(MembresExternes.etat(c), r.sources),
                        r.attenteS, r.intervalleS, r.intervalleLentS, r.veilleMaxS, r.fichierAttente, r.relais)
                }

        /** Clé brute du membre, seulement s'il est « externe » dans la table signée du téléphone. */
        fun cleDe(c: Context, membre: String): ByteArray? = try {
            val o = JSONObject(String(CleProprietaire.derniereTable(c)!!.second, Charsets.UTF_8)).getJSONObject("identites").getJSONObject(membre)
            require(o.getString("type") == "externe")
            // 0.17.1 : la clé désignée par la série signée (clesExternes) passe avant celle de la table
            PorteJarvis.cleExterneEnVigueur(membre) ?: Base64.getDecoder().decode(o.getString("cle")).takeIf { it.size == 32 }
        } catch (_: Exception) { null }

        /** Les sources proposées dans Réglages : celles de l'asset présentes comme « externe » dans la table. */
        fun proposees(c: Context): List<ConversationExterne.Source> =
            reglages(c)?.sources?.filter { cleDe(c, it.membre) != null } ?: emptyList()

        /** Le choix d'Erick (Réglages > Assistant > Source) ; null = aucune source externe. */
        fun choisie(c: Context): ConversationExterne.Source? {
            val m = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(CLE_CHOIX, null) ?: return null
            return proposees(c).firstOrNull { it.membre == m }
        }

        /** 3 déc. : membre retiré par Erick : s'il était la source choisie, plus de source externe. */
        fun oublierChoix(c: Context, membre: String) {
            val p = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            if (p.getString(CLE_CHOIX, null) == membre) p.edit().remove(CLE_CHOIX).apply()
            oublier(c, membre)
        }

        fun oublier(c: Context, membre: String) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove("conv_$membre").apply()

        /** Le projet « conversation » (Erick + le membre) : gardé, sinon retrouvé (titre + créateur + membres), sinon créé. */
        fun projetConversation(c: Context, src: ConversationExterne.Source, proprio: String, envoi: (String) -> JSONObject): String {
            val prefs = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            prefs.getString("conv_${src.membre}", null)?.takeIf { Regex("^[0-9a-f]{32}$").matches(it) }?.let { return it }
            val a = envoi(ConversationExterne.corpsLire("", 0)).optJSONObject("etat")?.optJSONArray("projets")
            for (i in 0 until (a?.length() ?: 0)) {
                val f = a!!.getJSONObject(i)
                val m = f.optJSONArray("membres")
                if (f.optString("titre") == src.titreConversation && f.optString("createur") == proprio && m?.length() == 1 && m.optString(0) == src.membre && f.optLong("ferme") == 0L)
                    return f.getString("projet").also { prefs.edit().putString("conv_${src.membre}", it).apply() }
            }
            val pid = ProjetsPorte.nouvelId()
            val cr = envoi(ConversationExterne.corpsCreer(pid, src.titreConversation, src.membre))
            if (!cr.optBoolean("acceptee")) throw Guichet.Echec(cr.optString("raison"))
            prefs.edit().putString("conv_${src.membre}", pid).apply()
            return pid
        }

        /**
         * 0.17.1 : après un réglage ACCEPTÉ par la porte (poste → modèle), Erick le déclare dans la conversation
         * de chaque membre externe (signé par sa session) : l'externe sait ainsi, de source sûre, de quels postes
         * il est le modèle (et quand il ne l'est plus). Rend le nombre de déclarations écrites. Hors du fil principal.
         */
        fun declarerModele(c: Context, r: Guichet.Reglages, sg: Signeur, pubPorte: ByteArray, poste: String, modele: String): Int {
            val conf = reglages(c) ?: return 0
            fun un(corps: String): JSONObject {
                val e = Guichet.signer(Guichet.enveloppe(r.nom, "porte", "projet", corps), sg)
                return Guichet.envoyer(r, e, listOf(Guichet.signer(Guichet.releve(r.nom, e["id"] as String, 0), sg)), pubPorte, sg.entete)
            }
            fun envoi(corps: String): JSONObject = LectureTranches.completer(c, corps, un(corps), ::un)   // 0.17.3
            var n = 0
            val prefs = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            for (src in proposees(c)) {
                // seulement quand ce membre DEVIENT le modèle du poste, ou cesse de l'être (révocation)
                val cleDecl = "decl_${src.membre}_$poste"
                if (modele != src.membre && !prefs.getBoolean(cleDecl, false)) continue
                val pid = projetConversation(c, src, r.nom, ::envoi)
                val rep = envoi(ConversationExterne.corpsEcrire(pid, com.jarvis.jaiview.porte.RelaisPoste.declaration(conf.relais, poste, modele)))
                if (rep.optBoolean("acceptee")) { n++; prefs.edit().putBoolean(cleDecl, modele == src.membre).apply() }
                else throw Guichet.Echec(rep.optString("raison"))
                JournalTerminal.ecrire(src.membre, "$ déclaration à ${src.membre} : modèle de $poste = $modele — " + if (rep.optBoolean("acceptee")) "accepté n° ${rep.optInt("n")}" else "REFUSÉ ${rep.optString("raison")}")
            }
            return n
        }

        fun choisir(c: Context, membre: String?) {
            c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().apply { if (membre == null) remove(CLE_CHOIX) else putString(CLE_CHOIX, membre) }.apply()
        }
    }

    override fun demander(poste: String, question: String, rappels: SourceReponse.Rappels): Boolean = demander(poste, question, rappels, emptyList())

    override fun demander(poste: String, question: String, rappels: SourceReponse.Rappels, images: List<ImageJointe>): Boolean {
        val ctx = fragment.requireContext().applicationContext
        val conf = reglages(ctx) ?: return false
        val src = conf.sources.firstOrNull { it.membre == membre } ?: return false
        val cle = cleDe(ctx, membre) ?: return false
        val r = Guichet.reglages(ctx) ?: return false
        val (table, _) = CleProprietaire.derniereTable(ctx) ?: return false
        arrete = false; detache = false
        val gardeIci = garde; garde = null
        val debut = System.currentTimeMillis()
        val prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        fun ui(f: () -> Unit) = principal.post { if (!arrete && !detache && fragment.isAdded) f() }
        fun t(l: String) = JournalTerminal.ecrire(membre, l)
        var annonce = false
        fun pasEncore() {
            if (annonce) return
            annonce = true
            com.jarvis.jaiview.etat.EtatsJarvis.mesurer("source", "muette")
            JournalTerminal.finAttente(membre)
            val texte = ctx.getString(R.string.jv_externe_pas_encore, src.nom)
            ui { rappels.morceau(texte); rappels.fin(((System.currentTimeMillis() - debut) / 1000).toInt()) }
        }
        fun finir(texte: String, vraieReponse: Boolean, montre: String = texte) {
            JournalTerminal.finAttente(membre)
            if (vraieReponse && !arrete) {
                try { gardeIci?.invoke(texte) } catch (_: Exception) {}
                try { Notifs.reponse(ctx, src.nom, texte) } catch (_: Exception) {}
            }
            if (!annonce) {
                annonce = true
                ui { rappels.morceau(montre); rappels.fin(((System.currentTimeMillis() - debut) / 1000).toInt()) }
            } else if (vraieReponse) ui { rappels.tardive(montre) }
        }
        fun accroche(etat: String, pid: String, n: Long) = try {
            val f = File(ctx.filesDir, conf.fichierAttente)
            f.parentFile?.mkdirs()
            f.appendBytes(ConversationExterne.ligneAttente(etat, membre, pid, n, System.currentTimeMillis() / 1000))
        } catch (_: Exception) {}

        val gen = nouvelle(membre)
        Session.obtenir(fragment, ok = { sg ->
            Thread {
                try {
                    fun un(corps: String): JSONObject {
                        val e = Guichet.signer(Guichet.enveloppe(r.nom, "porte", "projet", corps), sg)
                        return Guichet.envoyer(r, e, listOf(Guichet.signer(Guichet.releve(r.nom, e["id"] as String, 0), sg)), table.porte, sg.entete)
                    }
                    fun envoi(corps: String): JSONObject = LectureTranches.completer(ctx, corps, un(corps), ::un)   // 0.17.3
                    fun trouverOuCreer(): String = projetConversation(ctx, src, r.nom, ::envoi).also { t("$ conversation ${JournalTerminal.court(it)} (erick + $membre)") }
                    var pid = trouverOuCreer()
                    val questionMarquee = if (posteRelais != null) com.jarvis.jaiview.porte.RelaisPoste.marquer(conf.relais, posteRelais, question) else question
                    // 3 déc. : les images partent d'abord, comme fichiers du projet ; la question dit à l'agent lesquelles lire.
                    fun avecImages(p: String): String? {
                        if (images.isEmpty()) return questionMarquee
                        val lignes = ArrayList<String>()
                        for ((k, im) in images.withIndex()) {
                            ui { rappels.etape(ctx.getString(R.string.jv_externe_image_envoi, k + 1, images.size), null) }
                            val fid = deposerImage(p, im, ::envoi) ?: return null
                            lignes += ctx.getString(R.string.jv_externe_image_ligne, im.nom, p, fid)
                        }
                        return (if (question.isEmpty() && posteRelais == null) "" else questionMarquee + "\n\n") + lignes.joinToString("\n")
                    }
                    var q = avecImages(pid)
                    var rep = if (q == null) JSONObject().put("acceptee", false).put("raison", "image_refusee") else envoi(ConversationExterne.corpsEcrire(pid, q))
                    if (!rep.optBoolean("acceptee") && rep.optString("raison") in setOf("projet_inconnu", "projet_ferme")) {
                        oublier(ctx, membre); pid = trouverOuCreer()
                        q = avecImages(pid)
                        rep = if (q == null) JSONObject().put("acceptee", false).put("raison", "image_refusee") else envoi(ConversationExterne.corpsEcrire(pid, q))
                    }
                    if (!rep.optBoolean("acceptee")) { t("  porte : REFUSÉ ${rep.optString("raison")}"); finir(ctx.getString(R.string.jv_externe_refus, com.jarvis.jaiview.etat.EtatsJarvis.mots(ctx, rep.optString("raison"))), false); return@Thread }
                    val nQ = rep.optLong("n")
                    t("$ message erick → $membre (conversation ${JournalTerminal.court(pid)}, n° $nQ), signé par la session")
                    ui { rappels.etape(ctx.getString(R.string.jv_externe_envoye, src.nom), ctx.getString(R.string.jv_externe_envoye_detail, nQ)) }
                    accroche("en_attente", pid, nQ)
                    JournalTerminal.attente(membre, debut)
                    ui { rappels.attente(debut) }
                    val veille = ConversationExterne.Veille(conf, membre, cle, Guichet.PREFIXE_ORDRE.toString(Charsets.UTF_8),
                        lire = { apres ->
                            val lu = envoi(ConversationExterne.corpsLire(pid, apres))
                            if (!lu.optBoolean("acceptee")) { t("  lecture : REFUSÉE ${lu.optString("raison")}"); null }
                            else (Json.lire(lu.optJSONObject("etat")?.toString() ?: "{}", true, 64) as? Map<String, Any?>)
                        },
                        maintenantS = { System.currentTimeMillis() / 1000 }, pause = { Thread.sleep(it) },
                        arrete = { arrete }, courante = { courante(membre, gen) })
                    // 3 déc. (voix en continu) : chaque morceau marqué ⏩ s'affiche et se lit dès qu'il arrive.
                    var morceaux = false
                    val enMorceau: (String) -> Unit = { p0 ->
                        val p = sansMarque(conf, p0)
                        morceaux = true
                        if (!annonce) ui { rappels.morceau(p + "\n\n") } else ui { rappels.tardive(p) }
                    }
                    when (val fin = veille.tourner(nQ, morceau = enMorceau) { pasEncore() }) {
                        is ConversationExterne.Fin.Reponse -> {
                            veille.ecartes.forEach { t("  message n° $it se dit de $membre sans sa signature : ÉCARTÉ") }
                            if (veille.ecartes.isNotEmpty()) com.jarvis.jaiview.etat.EtatsJarvis.mesurer("signatures", "reponse")
                            com.jarvis.jaiview.etat.EtatsJarvis.mesurer("source", "ok")
                            t("  réponse n° ${fin.n} de $membre : signature ✓ (${fin.texte.length} car.)")
                            accroche("repondu", pid, nQ)
                            ui { rappels.etape(ctx.getString(R.string.jv_externe_signee, src.nom), null) }
                            finir(sansMarque(conf, fin.texte), true, sansMarque(conf, if (morceaux) fin.dernier else fin.texte))
                            return@Thread
                        }
                        ConversationExterne.Fin.Abandon -> { accroche("abandon", pid, nQ); t("  pas de réponse de $membre, veille terminée") }
                        ConversationExterne.Fin.Remplacee -> t("  veille de la question n° $nQ remplacée par une nouvelle question")
                        ConversationExterne.Fin.Arret -> Unit
                    }
                    JournalTerminal.finAttente(membre)
                } catch (e: Guichet.Echec) {
                    t("  échec : ${e.raison}"); finir(ctx.getString(R.string.jv_externe_refus, com.jarvis.jaiview.etat.EtatsJarvis.mots(ctx, e.raison)), false)
                } catch (e: InterruptedException) {
                    JournalTerminal.finAttente(membre)
                } catch (e: Exception) {
                    t("  échec : ${e.javaClass.simpleName}"); finir(ctx.getString(R.string.jv_externe_refus, com.jarvis.jaiview.etat.EtatsJarvis.mots(ctx, e.javaClass.simpleName)), false)
                }
            }.start()
        }, echec = { t("$ session : pas ouverte ($it)"); finir(ctx.getString(R.string.jv_externe_refus, com.jarvis.jaiview.etat.EtatsJarvis.mots(ctx, it)), false) })
        return true
    }

    /** La réponse du membre pour CE poste arrive marquée « [poste] » : la marque n'est ni montrée ni lue. */
    private fun sansMarque(conf: ConversationExterne.Reglages, t: String): String {
        val p = posteRelais ?: return t
        val (poste, reste) = com.jarvis.jaiview.porte.RelaisPoste.lireMarque(conf.relais, t) ?: return t
        return if (poste == p) reste else t
    }

    /** Une image en fichier du projet (parties de ProjetsPorte.PARTIE_MAX). Rend l'id du fichier, ou null si la porte refuse. */
    private fun deposerImage(pid: String, im: ImageJointe, envoi: (String) -> JSONObject): String? {
        val parties = im.texte.chunked(ProjetsPorte.PARTIE_MAX)
        if (parties.isEmpty() || parties.size > ProjetsPorte.PARTIES_MAX) return null
        val fid = ProjetsPorte.nouvelId()
        for ((i, t) in parties.withIndex()) {
            val corps = Json.canonique(linkedMapOf("action" to "fichier", "projet" to pid, "fichier" to fid, "nom" to im.nom,
                "partie" to (i + 1).toLong(), "parties" to parties.size.toLong(), "texte" to t))
            val r = envoi(corps)
            if (!r.optBoolean("acceptee")) { JournalTerminal.ecrire(membre, "  image « ${im.nom} » : REFUSÉE ${r.optString("raison")}"); return null }
        }
        JournalTerminal.ecrire(membre, "$ image « ${im.nom} » déposée (${parties.size} partie(s), fichier ${JournalTerminal.court(fid)})")
        return fid
    }

    override fun arreter() { arrete = true }
    /** L'écran s'en va : la veille continue (la réponse tardive sera gardée et notifiée). */
    override fun detacher() { detache = true }
    override fun garder(f: (String) -> Unit) { garde = f }
}
