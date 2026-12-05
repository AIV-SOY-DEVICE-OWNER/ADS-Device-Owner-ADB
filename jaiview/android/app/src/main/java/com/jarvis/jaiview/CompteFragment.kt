package com.jarvis.jaiview

import android.app.Dialog
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.fragment.app.Fragment
import com.jarvis.jaiview.coeur.CleProprietaire
import com.jarvis.jaiview.coeur.ResumeTable
import java.io.File
import com.jaivu.design.R as D

/**
 * Mon compte : la clé de propriétaire (D4). Créer la clé dans le Keystore, voir la clé publique,
 * signer une table de la porte APRÈS l'avoir vue (qui existe, qui commande qui). Les modèles
 * ne sont pas dans la table : ils se règlent dans Réglages > Modèles des postes.
 * Aucune touche n'est appuyée à la place d'Erick : chaque signature demande son empreinte ou son code.
 */
class CompteFragment : Fragment() {

    private val choisirTable = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let { ouvrirTable(it) } }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View =
        inflater.inflate(R.layout.fragment_compte, container, false)

    override fun onViewCreated(vue: View, savedInstanceState: Bundle?) {
        // JV12 : Jaivu (clients) n'a ni clé du propriétaire, ni table à signer, ni porte : la carte n'existe pas chez eux.
        if (!BuildConfig.OPTION_CLE_PROPRIETAIRE) {
            vue.findViewById<View>(R.id.carte_cle).visibility = View.GONE
            vue.findViewById<TextView>(R.id.compte_etat).setText(R.string.jv_compte_pas_active)
            vue.findViewById<TextView>(R.id.compte_appariement).setText(R.string.jv_compte_pas_active)
            vue.findViewById<TextView>(R.id.compte_aide).setText(R.string.jv_compte_aide_client)
            return
        }
        vue.findViewById<Button>(R.id.cle_creer).setOnClickListener { creer() }
        vue.findViewById<Button>(R.id.cle_signer).setOnClickListener { choisirTable.launch(arrayOf("application/json", "application/octet-stream", "text/plain")) }
        vue.findViewById<Button>(R.id.session_fermer).setOnClickListener { fermerSession() }
        // Porte locale (0.16.0) : état, réglages en clair, signature par l'empreinte d'Erick seulement.
        vue.findViewById<Button>(R.id.porte_locale).apply {
            visibility = if (com.jarvis.jaiview.coeur.PorteJarvis.disponible(requireContext())) View.VISIBLE else View.GONE
            setOnClickListener { PorteEcran(this@CompteFragment).montrer() }
        }
        // 3 déc. 2026 : membres externes ajoutés ou retirés PARTOUT en un geste (table, série, projets, postes).
        vue.findViewById<Button>(R.id.membres_externes).apply {
            visibility = if (com.jarvis.jaiview.coeur.PorteJarvis.disponible(requireContext())) View.VISIBLE else View.GONE
            setOnClickListener { MembresEcran(this@CompteFragment).montrer() }
        }
        // 0.17.2 : connecteurs claude.ai « adresse signée » (série jarvis seulement : asset connecteurs.json).
        vue.findViewById<Button>(R.id.connecteurs_claude).apply {
            visibility = if (com.jarvis.jaiview.coeur.Connecteurs.disponible(requireContext())) View.VISIBLE else View.GONE
            setOnClickListener { ConnecteursEcran(this@CompteFragment).montrer() }
        }
        afficher()
    }

    private fun afficher(message: String? = null) {
        val v = view ?: return
        val etat = v.findViewById<TextView>(R.id.cle_etat)
        val pub = CleProprietaire.publiqueBrute()
        val dispo = CleProprietaire.disponible()
        // État réel (24 nov.) : relié à la porte si guichet + table signée + clé présente ; le compte
        // client (achat) est une autre chose, pas encore ouvert.
        val table = CleProprietaire.derniereTable(requireContext())?.first
        // Porte dans l'app : « relié » seulement si elle est OUVERTE (déjà construite au lancement).
        val rg = com.jarvis.jaiview.coeur.Guichet.reglages(requireContext())
        val relie = pub != null && table != null && rg != null && (!rg.local || com.jarvis.jaiview.coeur.PorteJarvis.ouverteSiPrete())
        v.findViewById<TextView>(R.id.compte_etat).text = getString(if (relie) R.string.jv_compte_relie_proprio else R.string.jv_compte_pas_relie)
        v.findViewById<TextView>(R.id.compte_appariement).text =
            if (relie) getString(R.string.jv_compte_appariement_proprio, table!!.serie) else getString(R.string.jv_reg_appariement_etat)
        v.findViewById<TextView>(R.id.compte_aide).setText(if (relie) R.string.jv_compte_aide_proprio else R.string.jv_compte_aide)
        etat.text = when {
            !dispo -> getString(R.string.jv_cle_indisponible)
            pub == null -> getString(R.string.jv_cle_aucune)
            else -> getString(when (CleProprietaire.niveau()) {
                "StrongBox" -> R.string.jv_cle_materiel_strongbox
                "TEE" -> R.string.jv_cle_materiel_tee
                "logiciel" -> R.string.jv_cle_materiel_non
                else -> R.string.jv_cle_materiel_inconnu
            })
        }
        v.findViewById<TextView>(R.id.cle_empreinte).text = pub?.let { getString(R.string.jv_cle_empreinte, CleProprietaire.empreinte(it)) } ?: ""
        v.findViewById<TextView>(R.id.cle_publique).text = CleProprietaire.publiqueB64() ?: ""
        v.findViewById<Button>(R.id.cle_creer).visibility = if (dispo && pub == null) View.VISIBLE else View.GONE
        v.findViewById<Button>(R.id.cle_signer).visibility = if (pub != null) View.VISIBLE else View.GONE
        v.findViewById<TextView>(R.id.cle_message).text = message ?: ""
        val ctx = requireContext()
        val active = com.jarvis.jaiview.coeur.Session.active(ctx)
        v.findViewById<TextView>(R.id.session_etat).text = if (active)
            getString(R.string.jv_session_active, java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT).format(java.util.Date(com.jarvis.jaiview.coeur.Session.fin(ctx) * 1000)))
        else getString(R.string.jv_session_aucune)
        v.findViewById<Button>(R.id.session_fermer).visibility = if (active) View.VISIBLE else View.GONE
    }

    private fun fermerSession() {
        val ctx = requireContext().applicationContext
        val principal = android.os.Handler(android.os.Looper.getMainLooper())
        Thread {
            val r = com.jarvis.jaiview.coeur.Session.fermer(ctx)
            principal.post { if (isAdded) afficher(if (r == null) getString(R.string.jv_session_fermee) else getString(R.string.jv_session_fermee_local, com.jarvis.jaiview.etat.EtatsJarvis.mots(requireContext(), r))) }
        }.start()
    }

    private fun creer() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        try {
            CleProprietaire.creer()
            val f = File(CleProprietaire.dossierRemise(requireContext()), "erick.pub")
            f.writeText(CleProprietaire.publiqueB64() + "\n")
            afficher(getString(R.string.jv_cle_creee, f.absolutePath))
        } catch (e: Exception) {
            afficher(getString(R.string.jv_cle_erreur, e.javaClass.simpleName + " " + (e.message ?: "")))
        }
    }

    private fun ouvrirTable(uri: Uri) {
        val octets = try {
            requireContext().contentResolver.openInputStream(uri)?.use { it.readBytes() }
        } catch (_: Exception) { null }
        if (octets == null || ResumeTable.lire(octets) == null) { afficher(getString(R.string.jv_cle_table_illisible)); return }
        preparer(octets)
    }

    /** Montre la table telle quelle, puis signe CES octets-là (jamais une copie réécrite). */
    private fun preparer(octets: ByteArray) {
        val resume = ResumeTable.lire(octets) ?: run { afficher(getString(R.string.jv_cle_table_illisible)); return }
        val moi = CleProprietaire.publiqueBrute()?.let { CleProprietaire.empreinte(it) }
        var texte = resume.texte()
        if (moi != null) texte = texte.replace(moi, moi + " " + getString(R.string.jv_cle_toi))
        val d = FenetreJv(requireContext())
        d.setContentView(R.layout.jv_confirmation_longue)
        d.findViewById<TextView>(R.id.confirmation_titre).setText(R.string.jv_cle_confirmer_titre)
        d.findViewById<TextView>(R.id.confirmation_texte).text = texte
        d.findViewById<View>(R.id.confirmation_annuler).setOnClickListener { d.dismiss() }
        d.findViewById<Button>(R.id.confirmation_action).apply {
            setText(R.string.jv_cle_confirmer_action)
            setOnClickListener { d.dismiss(); confirmerPuisSigner(octets, resume.serie) }
        }
        d.window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        d.show()
    }

    /** Empreinte ou code du téléphone, puis signature dans les 30 s de validité de la clé. */
    private fun confirmerPuisSigner(octets: ByteArray, serie: Int) {
        com.jarvis.jaiview.coeur.Empreinte.confirmer(this, getString(R.string.jv_cle_auth_titre), getString(R.string.jv_cle_auth_sous),
            ok = { signer(octets, serie) }, echec = { afficher(getString(R.string.jv_cle_erreur, com.jarvis.jaiview.etat.EtatsJarvis.mots(requireContext(), it))) })
    }

    private fun signer(octets: ByteArray, serie: Int) {
        try {
            val sig = CleProprietaire.signerTable(octets)
            if (!CleProprietaire.verifier(octets, sig)) { afficher(getString(R.string.jv_cle_erreur, "verification")); return }
            val dossier = CleProprietaire.dossierRemise(requireContext())
            // La table signée et sa signature, côte à côte, pour la remise au serveur.
            File(dossier, "table-serie-$serie.json").writeBytes(octets)
            val f = File(dossier, "table-serie-$serie.json.sig")
            f.writeText(sig + "\n")
            afficher(getString(R.string.jv_cle_signee, f.absolutePath))
        } catch (e: Exception) {
            afficher(getString(R.string.jv_cle_erreur, e.javaClass.simpleName + " " + (e.message ?: "")))
        }
    }
}
