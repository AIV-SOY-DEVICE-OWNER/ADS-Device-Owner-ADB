package com.jaivu.ads.ui

import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.View
import android.widget.ImageView
import android.widget.TextView
import com.jaivu.ads.R

/**
 * Réglages (design 7.4) : apparence, niveau de détail, personnaliser, à propos.
 * Préférences d'affichage, plus (1.7.0) la liste des états et le bouton du gardien (démarrer /
 * arrêter, confirmé) ; « Envoyer maintenant » seulement si une destination d'envoi existe.
 */
class ReglagesActivity : JvActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_reglages)
        val racine = findViewById<View>(R.id.racine)
        Jv.marges(racine, racine)
        Jv.barreRetour(this, R.string.jv_menu_reglages)

        // Bloc commun aux 4 apps : Sombre / Clair / Téléphone + Appliquer partout (cadre design 2026-11-23).
        com.jaivu.design.commun.Apparence.brancher(findViewById(com.jaivu.design.R.id.jv_apparence_bloc))

        val detail = listOf<TextView>(findViewById(R.id.seg_utilisateur), findViewById(R.id.seg_ti))
        Jv.selecteur(detail, if (ThemeJaivu.vueTI(this)) 1 else 0)
        detail.forEachIndexed { i, segment ->
            segment.setOnClickListener {
                ThemeJaivu.definirDetail(this, i == 1)
                Jv.selecteur(detail, i)
            }
        }

        val tailles = listOf(ThemeJaivu.PETIT, ThemeJaivu.NORMAL, ThemeJaivu.GRAND)
        val segmentsTaille = listOf<TextView>(
            findViewById(R.id.seg_petit), findViewById(R.id.seg_normal), findViewById(R.id.seg_grand)
        )
        Jv.selecteur(segmentsTaille, tailles.indexOf(ThemeJaivu.taille(this)))
        segmentsTaille.forEachIndexed { i, segment ->
            segment.setOnClickListener {
                if (ThemeJaivu.taille(this) != tailles[i]) {
                    ThemeJaivu.definirTaille(this, tailles[i])
                    recreate()
                }
            }
        }

        rond(R.id.rond_orange, R.id.rond_orange_fond, R.id.rond_orange_coche,
            ThemeJaivu.ORANGE, getColor(com.jaivu.design.R.color.jv_action), getColor(com.jaivu.design.R.color.jv_sur_action))
        rond(R.id.rond_lavande, R.id.rond_lavande_fond, R.id.rond_lavande_coche,
            ThemeJaivu.LAVANDE, getColor(com.jaivu.design.R.color.jv_action_lavande), getColor(com.jaivu.design.R.color.jv_sur_action))
        rond(R.id.rond_neutre, R.id.rond_neutre_fond, R.id.rond_neutre_coche,
            ThemeJaivu.NEUTRE, getColor(com.jaivu.design.R.color.jv_texte), getColor(com.jaivu.design.R.color.jv_fond))

        transfert()
        gardien()
        findViewById<TextView>(R.id.valeur_app).setText(R.string.app_name)
        findViewById<TextView>(R.id.valeur_version).text = try {
            packageManager.getPackageInfo(packageName, 0).versionName ?: getString(R.string.unknown)
        } catch (_: Exception) {
            getString(R.string.unknown)
        }
    }

    /**
     * Un rond de couleur d'action : 44 dp, et pour le rond choisi la coche et un anneau `texte`
     * de 2 dp décalé de 2 dp.
     */
    override fun onResume() {
        super.onResume()
        // 1.7.0 : même liste des états que la fenêtre du voyant (sans « Fermer » ni autres apps).
        FenetreEtats(this, findViewById(R.id.reglages_etats)).remplir(fermer = false, autres = false, bouton = false)
        etatGardien()
        afficherVerrou()
    }

    /**
     * 1.7.0 : « Arrêter le gardien » (avant : dans le panneau) — confirmé ; « Démarrer » s'il est
     * arrêté. « Envoyer maintenant » n'existe que si une destination d'envoi est choisie.
     */
    private fun gardien() {
        // Go d'Erick (2 déc.) : « Accès du Terminal », série jarvis seulement, sous le bouton du gardien.
        if (com.jaivu.ads.shell.AccesTerminal.actif()) {
            val g = findViewById<android.widget.Button>(R.id.reglages_gardien)
            (g.parent as? android.widget.LinearLayout)?.let { bloc ->
                bloc.addView(android.widget.Button(this).apply {
                    setText(R.string.jv_menu_acces_terminal); Jv.bouton(this, false)
                    setOnClickListener { startActivity(android.content.Intent(this@ReglagesActivity, AccesTerminalActivity::class.java)) }
                }, bloc.indexOfChild(g) + 1)
                // Alerte de claude-ai (2 déc.) : série jarvis seulement (asset alerte-claude.json).
                if (com.jaivu.ads.guardian.AlerteClaudeAi.disponible(this)) bloc.addView(android.widget.Button(this).apply {
                    setText(R.string.jv_menu_alerte_claude); Jv.bouton(this, false)
                    setOnClickListener { startActivity(android.content.Intent(this@ReglagesActivity, AlerteClaudeActivity::class.java)) }
                }, bloc.indexOfChild(g) + 2)
            }
        }
        // AD2 et AD4 (2 déc.) : tournée des permissions et installation, sous le bouton du gardien (toutes les séries).
        run {
            val g = findViewById<android.widget.Button>(R.id.reglages_gardien)
            (g.parent as? android.widget.LinearLayout)?.let { bloc ->
                for ((t, cl) in listOf(R.string.jv_menu_installation to InstallationActivity::class.java,
                                       R.string.jv_menu_tournee to TourneePermissionsActivity::class.java,
                                       R.string.jv_menu_approbation to ApprobationActivity::class.java))
                    bloc.addView(android.widget.Button(this).apply {
                        setText(t); Jv.bouton(this, false)
                        setOnClickListener { startActivity(android.content.Intent(this@ReglagesActivity, cl)) }
                    }, bloc.indexOfChild(g) + 1)
            }
        }
        verrou()
        findViewById<android.widget.Button>(R.id.reglages_gardien).setOnClickListener {
            if (com.jaivu.ads.guardian.GuardianService.isRunning()) {
                Jv.confirmer(this, R.string.jv_confirmer_arret_titre, R.string.jv_confirmer_arret_texte, R.string.jv_menu_arreter) {
                    com.jaivu.ads.guardian.GuardianService.stop(this); message(R.string.msg_guardian_stopped); etatGardien()
                }
            } else {
                val ok = com.jaivu.ads.guardian.GuardianService.start(this, com.jaivu.ads.guardian.GuardianService.Reason.USER)
                message(if (ok) R.string.msg_guardian_started else R.string.msg_guardian_refused); etatGardien()
            }
        }
        findViewById<android.widget.Button>(R.id.reglages_envoyer).setOnClickListener {
            com.jaivu.ads.work.GuardWorker.scheduleImmediate(this, com.jaivu.ads.work.GuardWorker.Reason.USER)
            message(R.string.msg_send_started)
        }
    }

    /**
     * V9 (Erick, 3 déc.) : l'interrupteur du verrou des mises à jour, ÉTEINT par défaut, sous le bouton du gardien.
     * Allumer : confirmé. Éteindre : l'empreinte (capteur seulement), parce qu'éteindre libère les apps de la famille
     * mises en pause, comme « Approuver ». activer() tourne hors du fil principal.
     */
    private var verrouInterrupteur: android.widget.Switch? = null
    private var verrouAide: TextView? = null
    private var verrouReglage = false

    private fun verrou() {
        val g = findViewById<android.widget.Button>(R.id.reglages_gardien)
        val bloc = g.parent as? android.widget.LinearLayout ?: return
        val d = resources.displayMetrics.density
        val interrupteur = android.widget.Switch(this).apply {
            setText(R.string.jv_verrou_titre)
            textSize = 16f
            setTextColor(getColor(com.jaivu.design.R.color.jv_texte))
            minHeight = (48 * d).toInt()
            setPadding(0, (12 * d).toInt(), 0, 0)
        }
        val aide = TextView(this).apply {
            textSize = 14f
            setTextColor(getColor(com.jaivu.design.R.color.jv_texte_secondaire))
            setPadding(0, (4 * d).toInt(), 0, (8 * d).toInt())
        }
        bloc.addView(interrupteur, bloc.indexOfChild(g) + 1)
        bloc.addView(aide, bloc.indexOfChild(interrupteur) + 1)
        verrouInterrupteur = interrupteur; verrouAide = aide
        interrupteur.setOnCheckedChangeListener { _, oui ->
            if (verrouReglage) return@setOnCheckedChangeListener
            afficherVerrou()   // rien ne change tant que ce n'est pas confirmé
            if (oui) Jv.confirmer(this, R.string.jv_verrou_allumer_titre, R.string.jv_verrou_allumer_texte, R.string.jv_verrou_allumer) {
                changerVerrou(true)
            } else empreinteVerrou { changerVerrou(false) }
        }
        afficherVerrou()
    }

    private fun afficherVerrou() {
        val actif = com.jaivu.ads.approbation.VerrouMisesAJour.actif(this)
        verrouReglage = true
        verrouInterrupteur?.isChecked = actif
        verrouReglage = false
        val enPause = try { com.jaivu.ads.approbation.ApprobationApps.misesAJourEnPause(this).size } catch (_: Exception) { 0 }
        verrouAide?.text = getString(if (actif) R.string.jv_verrou_aide_allume else R.string.jv_verrou_aide_eteint) +
            if (enPause > 0) "\n" + getString(R.string.jv_verrou_en_pause, enPause) else ""
    }

    private fun changerVerrou(oui: Boolean) {
        val app = applicationContext
        Thread {
            try { com.jaivu.ads.approbation.VerrouMisesAJour.activer(app, oui) } catch (_: Exception) { }
            runOnUiThread {
                if (isFinishing) return@runOnUiThread
                afficherVerrou()
                message(if (oui) R.string.jv_verrou_allume_msg else R.string.jv_verrou_eteint_msg)
            }
        }.start()
    }

    private fun empreinteVerrou(siOk: () -> Unit) {
        if (android.os.Build.VERSION.SDK_INT < 30) { message(R.string.jv_acces_sans_capteur); return }
        android.hardware.biometrics.BiometricPrompt.Builder(this)
            .setTitle(getString(R.string.jv_acces_empreinte_titre))
            .setSubtitle(getString(R.string.jv_verrou_eteindre_empreinte))
            .setAllowedAuthenticators(android.hardware.biometrics.BiometricManager.Authenticators.BIOMETRIC_STRONG)
            .setNegativeButton(getString(android.R.string.cancel), mainExecutor) { _, _ -> }
            .build()
            .authenticate(android.os.CancellationSignal(), mainExecutor, object : android.hardware.biometrics.BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: android.hardware.biometrics.BiometricPrompt.AuthenticationResult?) { siOk() }
            })
    }

    private fun etatGardien() {
        val actif = com.jaivu.ads.guardian.GuardianService.isRunning()
        findViewById<android.widget.Button>(R.id.reglages_gardien).setText(if (actif) R.string.jv_menu_arreter else R.string.action_start_guardian)
        val destination = com.jaivu.ads.config.AdsConfigProvider.config()?.cloudEndpoint?.isNotEmpty() == true
        findViewById<View>(R.id.reglages_envoyer).visibility = if (destination) View.VISIBLE else View.GONE
    }

    private fun message(id: Int) {
        findViewById<TextView>(R.id.reglages_message).apply { setText(id); visibility = View.VISIBLE }
    }

    /** Carte du transfert de propriété : contrôles lus sur le téléphone, puis bouton confirmé. */
    private fun transfert() {
        if (!com.jaivu.ads.guardian.Transfert.disponible()) return
        findViewById<View>(R.id.carte_transfert).visibility = View.VISIBLE
        val bouton = findViewById<android.widget.Button>(R.id.transfert_lancer)
        val resultat = findViewById<TextView>(R.id.transfert_resultat)
        fun relire() {
            val c = com.jaivu.ads.guardian.Transfert.controles(this)
            findViewById<TextView>(R.id.transfert_controles).text =
                c.joinToString("\n") { (if (it.ok) "✓ " else "✗ ") + it.libelle }
            bouton.isEnabled = c.all { it.ok }
            bouton.alpha = if (bouton.isEnabled) 1f else 0.45f
        }
        relire()
        bouton.setOnClickListener {
            Jv.confirmer(this, R.string.ads_transfert_titre, R.string.ads_transfert_confirmer, R.string.ads_transfert_bouton) {
                resultat.text = com.jaivu.ads.guardian.Transfert.transferer(this)
                resultat.visibility = View.VISIBLE
                relire()
            }
        }
    }

    private fun rond(zone: Int, fond: Int, coche: Int, couleur: String, plein: Int, encre: Int) {
        val choisi = ThemeJaivu.couleurAction(this) == couleur
        val d = resources.displayMetrics.density
        findViewById<View>(fond).background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(plein)
        }
        findViewById<View>(zone).apply {
            background = if (!choisi) null else GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(android.graphics.Color.TRANSPARENT)
                setStroke((ANNEAU_DP * d).toInt(), getColor(com.jaivu.design.R.color.jv_texte))
            }
            isSelected = choisi
            setOnClickListener {
                if (ThemeJaivu.couleurAction(this@ReglagesActivity) != couleur) {
                    ThemeJaivu.definirCouleurAction(this@ReglagesActivity, couleur)
                    recreate()
                }
            }
        }
        findViewById<ImageView>(coche).apply {
            visibility = if (choisi) View.VISIBLE else View.GONE
            setColorFilter(encre)
        }
    }

    private companion object {
        /** Épaisseur de l'anneau du rond choisi (design 7.4). */
        const val ANNEAU_DP = 2
    }
}
