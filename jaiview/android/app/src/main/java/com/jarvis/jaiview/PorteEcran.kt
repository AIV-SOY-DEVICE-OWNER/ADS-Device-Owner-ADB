package com.jarvis.jaiview

import android.app.Dialog
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.TextView
import androidx.fragment.app.Fragment
import com.jarvis.jaiview.coeur.CleProprietaire
import com.jarvis.jaiview.coeur.Empreinte
import com.jarvis.jaiview.coeur.Guichet
import com.jarvis.jaiview.coeur.PorteJarvis
import com.jarvis.jaiview.coeur.ProjetsPorte
import com.jarvis.jaiview.coeur.ServiceEntree
import com.jarvis.jaiview.porte.CoeurPorte
import com.jarvis.jaiview.porte.MigrationDepot
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import com.jaivu.design.R as D

/**
 * « Porte locale » (Compte) : ce qu'Erick voit et décide, rien d'automatique.
 *  - l'état réel (ouverte + série, ou fermée + motif) et ce qui a été refusé au démarrage ;
 *  - la clé de la porte et celle que la table signée inscrit (elles doivent être la même) ;
 *  - les réglages EN CLAIR, puis « Signer avec mon empreinte » : CleProprietaire signe ces octets-là
 *    après l'empreinte, et la porte reçoit la série (proposer). La table n'est jamais signée ici ;
 *  - le choix de liaison (porte dans l'app, ou ancien guichet HTTP) ;
 *  - l'import de l'ancien depot.json (lecture seule, copie figée gardée).
 */
class PorteEcran(private val f: Fragment) {
    private val principal = Handler(Looper.getMainLooper())
    private val ctx = f.requireContext().applicationContext
    private lateinit var d: Dialog
    private var prep: CoeurPorte.Preparation? = null

    fun montrer() {
        d = FenetreJv(f.requireContext())
        d.setContentView(R.layout.fenetre_porte)
        d.findViewById<View>(R.id.porte_fermer).setOnClickListener { d.dismiss() }
        d.findViewById<Button>(R.id.porte_signer).setOnClickListener { signer() }
        d.findViewById<Button>(R.id.porte_transport).setOnClickListener {
            Guichet.choisirTransport(ctx, if (Guichet.transport(ctx) == Guichet.TRANSPORT_LOCAL) Guichet.TRANSPORT_GUICHET else Guichet.TRANSPORT_LOCAL)
            relire(null)
        }
        d.findViewById<Button>(R.id.porte_importer).setOnClickListener { importer() }
        // 0.17.0 : entrée locale (127.0.0.1) dans un service au premier plan, démarrée/arrêtée ici seulement.
        d.findViewById<Button>(R.id.porte_entree).setOnClickListener {
            if (ServiceEntree.ouverte()) ServiceEntree.arreter(ctx) else ServiceEntree.demarrer(ctx)
            principal.postDelayed({ relire(null) }, 800)
        }
        d.window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        d.show()
        relire(null)
    }

    private fun s(id: Int, vararg a: Any): String = f.getString(id, *a)

    private class Vue(val ouverte: Boolean, val etat: String, val texte: String, val signable: Boolean, val prep: CoeurPorte.Preparation?)

    /** Tout se lit hors du fil principal (fichiers, Keystore), puis s'affiche. */
    private fun relire(message: String?) {
        Thread {
            val v = try { calculer() } catch (e: Exception) { Vue(false, s(R.string.jv_porte_fermee, e.javaClass.simpleName), "", false, null) }
            principal.post {
                if (!f.isAdded || !d.isShowing) return@post
                prep = v.prep
                d.findViewById<TextView>(R.id.porte_etat).text = v.etat
                d.findViewById<TextView>(R.id.porte_texte).text = v.texte
                d.findViewById<TextView>(R.id.porte_message).text = message ?: ""
                d.findViewById<Button>(R.id.porte_signer).apply { visibility = if (v.ouverte && !v.signable) View.GONE else View.VISIBLE; isEnabled = v.signable }
                d.findViewById<Button>(R.id.porte_importer).isEnabled = v.ouverte
                val entreeDispo = ServiceEntree.disponible(ctx)
                d.findViewById<TextView>(R.id.porte_entree_etat).apply {
                    visibility = if (entreeDispo) View.VISIBLE else View.GONE
                    text = if (ServiceEntree.ouverte()) s(R.string.jv_entree_etat_ouverte, ServiceEntree.conf(ctx)?.hoteTexte ?: "?", ServiceEntree.port())
                           else s(R.string.jv_entree_etat_fermee, ServiceEntree.motif.ifEmpty { "—" })
                }
                d.findViewById<Button>(R.id.porte_entree).apply {
                    visibility = if (entreeDispo) View.VISIBLE else View.GONE
                    isEnabled = v.ouverte || ServiceEntree.ouverte()
                    text = s(if (ServiceEntree.ouverte()) R.string.jv_entree_fermer else R.string.jv_entree_ouvrir)
                }
                d.findViewById<Button>(R.id.porte_transport).text =
                    s(if (Guichet.transport(ctx) == Guichet.TRANSPORT_LOCAL) R.string.jv_porte_transport_local else R.string.jv_porte_transport_guichet)
            }
        }.start()
    }

    private fun calculer(): Vue {
        val porte = PorteJarvis.porte()
        val ouverte = porte?.ouverte() == true
        val etat = if (ouverte) s(R.string.jv_porte_ouverte, porte!!.serie()) else s(R.string.jv_porte_fermee, PorteJarvis.motif())
        val t = StringBuilder()
        porte?.refusAuDemarrage?.forEach { (fichier, motif) -> t.append(s(R.string.jv_porte_refus_demarrage, fichier, motif)).append('\n') }
        if (porte == null) return Vue(false, etat, t.append(s(R.string.jv_porte_absente_aide)).toString(), false, null)
        val p = try { PorteJarvis.preparer(ctx) } catch (e: Guichet.Echec) { t.append(s(R.string.jv_porte_pas_de_table, e.raison)); return Vue(ouverte, etat, t.toString(), false, null) }
            catch (e: Exception) { t.append(s(R.string.jv_porte_pas_de_table, e.javaClass.simpleName)); return Vue(ouverte, etat, t.toString(), false, null) }
        t.append(s(R.string.jv_porte_cle_porte, p.clePorte)).append('\n')
        t.append(s(R.string.jv_porte_cle_table, p.nomTable, p.clePorteTable ?: "?")).append('\n')
        if (ouverte) porte!!.clePorte()?.let { (cle, source) -> t.append(s(R.string.jv_porte_cle_en_vigueur, cle, source)).append('\n') }
        if (!ouverte && p.parReglages) t.append('\n').append(s(R.string.jv_porte_cle_par_reglages)).append('\n')
        else if (!p.cleConcorde) t.append('\n').append(s(R.string.jv_porte_cle_differente)).append('\n')
        if (!ouverte) t.append('\n').append(s(R.string.jv_porte_a_signer, (p.doc["serie"] as Long))).append("\n\n").append(p.texte)
        // 0.17.1 : porte ouverte, mais les valeurs livrées changent quelque chose → nouvelle série à signer, différentiel d'abord.
        if (ouverte && p.aSigner) {
            t.append('\n').append(s(R.string.jv_porte_nouvelle_serie, p.doc["serie"] as Long, porte!!.serie())).append('\n')
            p.difference.forEach { t.append("  ").append(it).append('\n') }
            noteDifferentiel()?.let { t.append('\n').append(it).append('\n') }
            t.append('\n').append(s(R.string.jv_porte_a_signer, (p.doc["serie"] as Long))).append("\n\n").append(p.texte)
        }
        return Vue(ouverte, etat, t.toString(), (!ouverte || p.aSigner) && p.cleConcorde && CleProprietaire.existe(), p)
    }

    /** La note « _differentiel » des valeurs livrées (texte d'explication, jamais signé). */
    private fun noteDifferentiel(): String? = try {
        val conf = PorteJarvis.conf(ctx) ?: return null
        JSONObject(ctx.assets.open(conf.valeurs).bufferedReader().use { it.readText() }).optString("_differentiel").ifEmpty { null }
    } catch (_: Exception) { null }

    /** L'empreinte d'Erick d'abord ; ensuite seulement la signature des octets montrés, puis proposer(). */
    private fun signer() {
        val p = prep ?: return
        if (!p.cleConcorde) return
        Empreinte.confirmer(f, s(R.string.jv_porte_auth_titre), s(R.string.jv_porte_auth_sous, p.doc["serie"] as Long), ok = {
            Thread {
                val msg = try {
                    val r = PorteJarvis.signerEtProposer(p)
                    if (r.accepte) s(R.string.jv_porte_acceptee, r.serie) else s(R.string.jv_porte_refusee, r.motif + if (r.detail.isNotEmpty()) " (${r.detail})" else "")
                } catch (e: Exception) { s(R.string.jv_porte_refusee, e.javaClass.simpleName + " " + (e.message ?: "").take(120)) }
                principal.post { relire(msg) }
            }.start()
        }, echec = { relire(s(R.string.jv_porte_refusee, it)) })
    }

    // ---- Import de depot.json : lecture seule, signé par la session (une empreinte au plus) ----------
    private fun importer() {
        val conf = PorteJarvis.conf(ctx) ?: return
        Thread {
            val r = PorteJarvis.porte()?.actuelle()?.r
            val c = PorteJarvis.coeur()
            val res: Pair<List<MigrationDepot.Import>, String>? = try {
                val dep = File(ctx.filesDir, conf.fichierDepot)
                if (r == null || c == null) null
                else if (!dep.isFile) emptyList<MigrationDepot.Import>() to s(R.string.jv_porte_import_rien)
                else {
                    val octets = dep.readBytes()
                    val fige = MigrationDepot.figer(c.stockage, conf.dossierImport, octets)
                    val lu = MigrationDepot.lire(c.stockage.lire(fige)!!, r.projetTitreMax, r.projetTexteMax, r.profondeurJsonMax)
                    val deja = MigrationDepot.dejaImportes(c.stockage, conf.registreImport)
                    lu.imports.filter { it.pid !in deja } to s(R.string.jv_porte_import_lu, lu.imports.size, lu.ecartes.size,
                        lu.ecartes.joinToString(", ") { it.second })
                }
            } catch (e: MigrationDepot.Erreur) { emptyList<MigrationDepot.Import>() to s(R.string.jv_porte_refusee, e.motif) }
            catch (e: Exception) { emptyList<MigrationDepot.Import>() to s(R.string.jv_porte_refusee, e.javaClass.simpleName) }
            principal.post {
                if (res == null) { relire(s(R.string.jv_porte_fermee, PorteJarvis.motif())); return@post }
                if (res.first.isEmpty()) { relire(res.second); return@post }
                importerUn(res.first, 0, 0, res.second, conf)
            }
        }.start()
    }

    private fun texteMessage(m: MigrationDepot.Msg): String = s(R.string.jv_porte_import_message,
        s(if (m.auteur == "TOI") R.string.jv_porte_import_toi else R.string.jv_porte_import_ia),
        java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT, java.text.DateFormat.SHORT).format(java.util.Date(m.tMs)), m.texte)

    private fun importerUn(liste: List<MigrationDepot.Import>, i: Int, faits: Int, entete: String, conf: PorteJarvis.Conf) {
        if (!f.isAdded) return
        if (i >= liste.size) { relire(entete + "\n" + s(R.string.jv_porte_import_fini, faits, liste.size)); return }
        val im = liste[i]
        val c = PorteJarvis.coeur() ?: return
        fun noter(ok: Boolean, detail: String) = Thread {
            try { MigrationDepot.noter(c.stockage, conf.registreImport, im.pid, if (ok) MigrationDepot.RESULTAT_OK else MigrationDepot.RESULTAT_REFUS, detail) } catch (_: Exception) {}
        }.start()
        d.findViewById<TextView>(R.id.porte_message).text = s(R.string.jv_porte_import_en_cours, i + 1, liste.size, im.titre)
        val creer = JSONObject().put("action", "creer").put("projet", im.pid).put("titre", im.titre).put("membres", JSONArray())
        fun messages(k: Int) {
            if (k >= im.messages.size) { noter(true, ""); importerUn(liste, i + 1, faits + 1, entete, conf); return }
            ProjetsPorte.envoyer(f, JSONObject().put("action", "ecrire").put("projet", im.pid).put("texte", texteMessage(im.messages[k])), false,
                ok = { messages(k + 1) }, echec = { r -> noter(false, r); importerUn(liste, i + 1, faits, entete, conf) })
        }
        ProjetsPorte.envoyer(f, creer, ok = { messages(0) }, echec = { r ->
            // « projet_existe » sans « ok » au registre = un import précédent interrompu : noté refus,
            // jamais « ok » (des messages peuvent manquer). Erick le voit dans le décompte.
            noter(false, r); importerUn(liste, i + 1, faits, entete, conf)
        })
    }
}
