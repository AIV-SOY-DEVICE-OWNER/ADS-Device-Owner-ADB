// EcranSauvegarde.kt — AV10 (manifeste AIV v1.1) : la sauvegarde du journal sur Google One et la phrase de secours
// de 24 mots pour la récupérer. Données et actions : sauvegarde/SauvegardeGoogle (AV9, claude-termux), crypto/
// ClesPhraseKeystore et coeur/IdentV1 (Bip39, ClesPhrase). L'écran montre et transmet ; il ne garde rien.
//
// MÊMES RÈGLES QUE L'ÉCRAN DES 24 MOTS (EcranPhrase) :
//   * FLAG_SECURE avant tout affichage, pas d'aperçu dans les apps récentes, écran « sensible » (Android 14+).
//   * Jamais journalisé (pas d'android.util.Log ici), jamais le presse-papiers.
//   * AUCUN champ de saisie : les mots se tapent sur le clavier d'AIV (lettres en boutons), jamais sur celui du téléphone,
//     qui apprendrait les mots. La phrase n'existe qu'en indices, effacés dès que les clés sont posées ou à la sortie.
//   * Rien dans l'état sauvegardé de l'activité.
//
// CE QUE FAIT L'ÉCRAN
//   1. L'état de la sauvegarde (fichiers envoyés, en attente, dernier envoi, erreur) et l'accord Google Drive.
//   2. Pas encore de phrase sur ce téléphone : « Créer ma phrase de secours » (EcranPhrase) ou « J'ai déjà mes 24 mots ».
//   3. Récupérer : les 24 mots (téléphone neuf), puis la liste des fichiers sur Google One, puis « Tout récupérer ».
//      Les fichiers récupérés vont dans journal-recupere/ (jamais dans journal/, pour qu'ils ne repartent pas).
package com.jaivu.aiv.ui

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.GridLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.jaivu.aiv.R
import com.jaivu.aiv.coeur.Bip39
import com.jaivu.aiv.coeur.ClesPhrase
import com.jaivu.aiv.coeur.ContratIdent
import com.jaivu.aiv.coeur.LecteurBornesIdent
import com.jaivu.aiv.coeur.ListeBip39
import com.jaivu.aiv.crypto.ClesPhraseKeystore
import com.jaivu.aiv.sauvegarde.SauvegardeGoogle
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import com.jaivu.design.R as D

class EcranSauvegarde : Activity() {
    private lateinit var zone: LinearLayout
    private var liste: ListeBip39? = null
    /** La phrase en cours de saisie : indices seulement (-1 = pas encore choisi). Jamais une String, jamais sauvegardée. */
    private var indices = IntArray(0)
    private var position = 0
    private var prefixe = StringBuilder()
    private var fichiers: List<SauvegardeGoogle.FichierSauve>? = null
    private var message: String? = null

    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(com.jaivu.design.commun.Apparence.contexte(base))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(null)   // aucun état d'une vie précédente n'est repris
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) setRecentsScreenshotEnabled(false)
        zone = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(px(20), px(28), px(20), px(28)) }
        val defile = ScrollView(this).apply { setBackgroundColor(getColor(D.color.jv_fond)); addView(zone) }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) defile.setAccessibilityDataSensitive(View.ACCESSIBILITY_DATA_SENSITIVE_YES)
        setContentView(defile)
        liste = try {
            val b = LecteurBornesIdent.lire(assets.open("config.json").use { it.readBytes() }.toString(Charsets.UTF_8))
            val chemin = b?.liste(b.langueDefaut)
            if (b == null || chemin == null) null else ListeBip39.charger(b.langueDefaut, assets.open(chemin).use { it.readBytes() })
        } catch (_: Exception) { null }
        accueil()
    }

    // ---- 1. Accueil : état, accord, phrase --------------------------------------------------------------

    private fun accueil() {
        effacerPhrase()
        zone.removeAllViews()
        titre(R.string.aiv_sauv_titre)
        message?.let { para(it, fort = true) }
        val e = SauvegardeGoogle.etat(this)
        if (!e.actif) {
            para(getString(R.string.aiv_sauv_sans_phrase))
            bouton(R.string.aiv_sauv_creer, true) { startActivityForResult(Intent(this, EcranPhrase::class.java), CODE_PHRASE) }
            bouton(R.string.aiv_sauv_deja_mots, false) { commencerSaisie() }
            return
        }
        para(getString(R.string.aiv_sauv_etat, e.envoyes, e.enAttente,
            if (e.dernierEnvoiUtcMs > 0) SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(e.dernierEnvoiUtcMs)) else "—"))
        e.derniereErreur?.let { para(getString(R.string.aiv_sauv_erreur, it)) }
        para(getString(R.string.aiv_sauv_explication))
        bouton(R.string.aiv_sauv_autoriser, false) {
            SauvegardeGoogle.demanderAccord(this) { ok -> message = getString(if (ok) R.string.aiv_sauv_accord_ok else R.string.aiv_sauv_accord_attente); accueil() }
        }
        bouton(R.string.aiv_sauv_recuperer, true) { listerFichiers() }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        when (requestCode) {
            SauvegardeGoogle.CODE_ACCORD -> {
                val ok = SauvegardeGoogle.apresAccord(this, data)
                message = getString(if (ok) R.string.aiv_sauv_accord_ok else R.string.aiv_sauv_accord_refuse)
                if (ok && fichiers == null && attenteListe) { attenteListe = false; listerFichiers() } else accueil()
            }
            CODE_PHRASE -> { message = null; accueil() }
        }
    }

    // ---- 2. Les 24 mots, sur le clavier d'AIV ----------------------------------------------------------

    private fun commencerSaisie() {
        if (liste == null || !ClesPhraseKeystore.lisible()) { message = getString(R.string.aiv_sauv_indisponible); accueil(); return }
        if (ClesPhraseKeystore.entamees()) { message = getString(R.string.aiv_sauv_deja_cles); accueil(); return }
        indices = IntArray(ContratIdent.MOTS_PHRASE) { -1 }
        position = 0; prefixe.setLength(0)
        saisie()
    }

    private fun saisie() {
        val l = liste ?: return
        zone.removeAllViews()
        titre(R.string.aiv_sauv_saisie_titre)
        para(getString(R.string.aiv_sauv_saisie_aide))
        para(getString(R.string.aiv_sauv_mot_n, position + 1, indices.size), fort = true)
        val choisi = indices[position]
        para(if (choisi >= 0 && prefixe.isEmpty()) l.mot(choisi) else prefixe.toString().ifEmpty { "…" }, fort = true, taille = 22f)
        // Les mots qui commencent par ces lettres (8 au plus) : toucher pour choisir.
        if (prefixe.isNotEmpty()) {
            val p = prefixe.toString()
            val trouves = (0 until ContratIdent.MOTS_LISTE).asSequence().filter { l.mot(it).startsWith(p) }.take(8).toList()
            if (trouves.isEmpty()) para(getString(R.string.aiv_sauv_aucun_mot))
            val rang = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            for (i in trouves) rang.addView(Button(this, null, 0, D.style.jv_BoutonSecondaire).apply {
                text = l.mot(i); isAllCaps = false
                setOnClickListener { choisir(i) }
            })
            zone.addView(rang)
        }
        // Le clavier d'AIV : 26 lettres (la liste anglaise BIP39 n'a que a-z).
        val grille = GridLayout(this).apply { columnCount = 7; setPadding(0, px(8), 0, px(8)) }
        for (ch in 'a'..'z') grille.addView(Button(this).apply {
            text = ch.toString(); isAllCaps = false; minWidth = px(40); minimumWidth = px(40)
            setOnClickListener { if (prefixe.length < 8) { prefixe.append(ch); saisie() } }
        })
        zone.addView(grille)
        val bas = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        bas.addView(Button(this).apply { setText(R.string.aiv_sauv_effacer_lettre); setOnClickListener { if (prefixe.isNotEmpty()) { prefixe.setLength(prefixe.length - 1); saisie() } } })
        bas.addView(Button(this).apply {
            setText(R.string.aiv_sauv_mot_precedent); isEnabled = position > 0
            setOnClickListener { prefixe.setLength(0); position--; saisie() }
        })
        bas.addView(Button(this).apply {
            setText(R.string.aiv_sauv_mot_suivant); isEnabled = indices[position] >= 0 && position < indices.size - 1
            setOnClickListener { prefixe.setLength(0); position++; saisie() }
        })
        zone.addView(bas)
        bouton(R.string.aiv_sauv_annuler, false) { message = null; accueil() }
    }

    private fun choisir(i: Int) {
        indices[position] = i
        prefixe.setLength(0)
        if (position < indices.size - 1) { position++; saisie(); return }
        verifierPhrase()
    }

    /** Les 24 mots sont là : la somme de contrôle de BIP39 dit si un mot est faux ; sinon, les clés sont posées. */
    private fun verifierPhrase() {
        val l = liste ?: return
        val valide = try { Bip39.entropieDepuisIndices(indices).fill(0); true } catch (_: Exception) { false }
        if (!valide) {
            zone.removeAllViews()
            titre(R.string.aiv_sauv_saisie_titre)
            para(getString(R.string.aiv_sauv_phrase_fausse), fort = true)
            bouton(R.string.aiv_sauv_relire, true) { position = 0; prefixe.setLength(0); saisie() }
            bouton(R.string.aiv_sauv_annuler, false) { message = null; accueil() }
            return
        }
        var graine: ByteArray? = null
        var cles: ClesPhrase? = null
        val ok = try {
            val g = Bip39.graine(indices, l); graine = g
            val c = ClesPhrase.depuisGraine(g); cles = c
            ClesPhraseKeystore.importer(c)
        } catch (_: Exception) { false } finally { graine?.fill(0); cles?.effacer(); effacerPhrase() }
        message = getString(if (ok) R.string.aiv_sauv_cles_posees else R.string.aiv_sauv_cles_echec)
        if (ok) listerFichiers() else accueil()
    }

    // ---- 3. Récupérer depuis Google One -----------------------------------------------------------------

    private var attenteListe = false

    private fun listerFichiers() {
        zone.removeAllViews()
        titre(R.string.aiv_sauv_titre)
        para(getString(R.string.aiv_sauv_lecture))
        val c = applicationContext
        Thread {
            val l = try { SauvegardeGoogle.lister(c) } catch (_: Exception) { null }
            runOnUiThread {
                if (l == null) {
                    // Sans accord Google, on le demande ; la liste reprend au retour.
                    attenteListe = true
                    SauvegardeGoogle.demanderAccord(this) { ok -> if (ok) { attenteListe = false; listerFichiers() } }
                    zone.removeAllViews(); titre(R.string.aiv_sauv_titre); para(getString(R.string.aiv_sauv_accord_attente))
                    bouton(R.string.aiv_sauv_annuler, false) { attenteListe = false; message = null; accueil() }
                    return@runOnUiThread
                }
                fichiers = l
                montrerFichiers(l)
            }
        }.start()
    }

    private fun montrerFichiers(l: List<SauvegardeGoogle.FichierSauve>) {
        zone.removeAllViews()
        titre(R.string.aiv_sauv_titre)
        message?.let { para(it, fort = true) }
        if (l.isEmpty()) { para(getString(R.string.aiv_sauv_aucun_fichier)); bouton(R.string.aiv_sauv_retour, false) { message = null; accueil() }; return }
        val total = l.sumOf { it.octets }
        para(getString(R.string.aiv_sauv_trouves, l.size, total / 1024))
        bouton(R.string.aiv_sauv_tout_recuperer, true) { recuperer(l) }
        bouton(R.string.aiv_sauv_retour, false) { message = null; accueil() }
    }

    private fun recuperer(l: List<SauvegardeGoogle.FichierSauve>) {
        zone.removeAllViews()
        titre(R.string.aiv_sauv_titre)
        val avance = para(getString(R.string.aiv_sauv_avance, 0, l.size))
        val c = applicationContext
        Thread {
            val dossier = File(c.filesDir, DOSSIER_RECUPERE).apply { mkdirs() }
            var ok = 0; var refuses = 0; var deja = 0
            for ((n, f) in l.withIndex()) {
                val nom = f.nom.removeSuffix(".aivs") + ".aivj"
                val cible = File(dossier, nom)
                if (!NOM_SUR.matches(nom)) { refuses++; continue }
                if (cible.exists()) { deja++; continue }
                val b = try { SauvegardeGoogle.recuperer(c, f) } catch (_: Exception) { null }
                if (b == null) refuses++ else { try { cible.writeBytes(b); ok++ } catch (_: Exception) { refuses++ } }
                runOnUiThread { avance.text = getString(R.string.aiv_sauv_avance, n + 1, l.size) }
            }
            runOnUiThread {
                message = getString(R.string.aiv_sauv_bilan, ok, deja, refuses)
                if (ok == 0 && refuses > 0 && deja == 0) message += "\n" + getString(R.string.aiv_sauv_mauvaise_phrase)
                accueil()
            }
        }.start()
    }

    // ---- outils -----------------------------------------------------------------------------------------

    private fun effacerPhrase() { indices.fill(-1); indices = IntArray(0); prefixe.setLength(0); position = 0 }

    override fun onSaveInstanceState(outState: Bundle) { super.onSaveInstanceState(outState); outState.clear() }
    override fun onDestroy() { effacerPhrase(); if (::zone.isInitialized) zone.removeAllViews(); super.onDestroy() }

    private fun px(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun titre(t: Int) { zone.addView(TextView(this).apply { setText(t); textSize = 22f; setTypeface(typeface, Typeface.BOLD); setTextColor(getColor(D.color.jv_texte)); setPadding(0, 0, 0, px(12)) }) }
    private fun para(t: String, fort: Boolean = false, taille: Float = 15f): TextView = TextView(this).apply {
        text = t; textSize = taille; setTextColor(getColor(if (fort) D.color.jv_texte else D.color.jv_texte_secondaire))
        if (fort) setTypeface(typeface, Typeface.BOLD)
        setTextIsSelectable(false); setPadding(0, px(6), 0, px(6)); gravity = Gravity.START
    }.also { zone.addView(it) }
    private fun bouton(t: Int, principal: Boolean, quoi: () -> Unit) {
        zone.addView(Button(this, null, 0, if (principal) D.style.jv_BoutonPrincipal else D.style.jv_BoutonSecondaire).apply {
            setText(t); setOnClickListener { quoi() }
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = px(10) }
        })
    }

    private companion object {
        const val CODE_PHRASE = 4918
        const val DOSSIER_RECUPERE = "journal-recupere"
        val NOM_SUR = Regex("^segment-[A-Za-z0-9_.-]{1,80}\\.aivj$")
    }
}
