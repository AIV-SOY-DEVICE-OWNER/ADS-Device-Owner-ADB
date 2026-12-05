package com.jaivu.ads.ui

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import com.jaivu.ads.R
import com.jaivu.ads.installation.ProgrammeInstallation
import com.jaivu.ads.installation.ProgrammeInstallation.Etape
import com.jaivu.ads.installation.ProgrammeInstallation.EtatInstallation

/**
 * AD4 — Écran d'installation (manifeste ADS v1.1, 2 déc. 2026) : un cercle qui tourne et « Étape n sur N ».
 * ADS avance seul (AD3, ProgrammeInstallation de claude-termux) ; l'écran montre l'étape en cours en mots et,
 * seulement quand Android exige le client (« a_toucher »), UN bouton qui ouvre le bon écran d'Android.
 * Chaque étape est mesurée par AD3, jamais supposée : l'écran ne coche rien lui-même.
 */
class InstallationActivity : JvActivity() {
    private lateinit var liste: LinearLayout
    private var dernier: EtatInstallation? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_liste_jv)
        val racine = findViewById<View>(R.id.racine)
        Jv.marges(racine, racine)
        Jv.barreRetour(this, R.string.jv_menu_installation)
        liste = findViewById(R.id.liste)
        liste.addView(ProgressBar(this).apply { isIndeterminate = true })
        ProgrammeInstallation.observer(this, this) { e -> if (e != dernier) { dernier = e; remplir(e) } }
    }

    private fun remplir(e: EtatInstallation) {
        liste.removeAllViews()
        val fini = e.enCours == null
        val enTete = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, 8, 0, 8) }
        if (!fini) enTete.addView(ProgressBar(this).apply { isIndeterminate = true }, LinearLayout.LayoutParams(72, 72))
        enTete.addView(texte(if (fini) getString(R.string.jv_install_fini) else getString(R.string.jv_install_etape_n_sur, e.n, e.total), true)
            .apply { textSize = 20f; setPadding(24, 0, 0, 0) })
        liste.addView(enTete)

        val courante = e.etapes.firstOrNull { it.id == e.enCours }
        if (courante != null) {
            liste.addView(texte(chaine("jv_install_${courante.id}_titre", courante.id), true).apply { textSize = 17f; setPadding(0, 24, 0, 4) })
            liste.addView(texte(chaine("jv_install_${courante.id}_aide", ""), false).apply { textSize = 14f })
            courante.motif?.let { m -> motif(m)?.let { liste.addView(texte(it, false)) } }
            bouton(courante)?.let { liste.addView(it) }
        }

        liste.addView(texte(getString(R.string.jv_install_toutes), true).apply { setPadding(0, 36, 0, 8) })
        for (et in e.etapes.filter { it.etat != ProgrammeInstallation.SAUTEE }) {
            val signe = when (et.etat) {
                ProgrammeInstallation.FAIT -> "✓"; ProgrammeInstallation.EN_COURS -> "…"
                ProgrammeInstallation.A_TOUCHER -> "☞"; ProgrammeInstallation.ECHEC -> "✗"; else -> "○"
            }
            liste.addView(texte("$signe  " + chaine("jv_install_${et.id}_titre", et.id) + "  ·  " + etat(et.etat), et.id == e.enCours))
        }
    }

    /** Le seul bouton : une étape « a_toucher » (écran d'Android), ou la tournée des permissions (écran d'ADS). */
    private fun bouton(et: Etape): Button? {
        val tournee = et.id == "tournee_permissions"
        if (et.etat != ProgrammeInstallation.A_TOUCHER && !tournee) return null
        return Button(this).apply {
            setText(if (tournee) R.string.jv_install_voir_tournee else R.string.jv_install_toucher)
            Jv.bouton(this, true)
            setOnClickListener {
                if (tournee) startActivity(Intent(this@InstallationActivity, TourneePermissionsActivity::class.java))
                else if (!ProgrammeInstallation.toucher(this@InstallationActivity, et.id))
                    liste.addView(texte(getString(R.string.jv_install_rien_a_ouvrir), false), 1)
            }
        }
    }

    private fun etat(e: String): String = chaine("jv_install_etat_$e", e)

    /** Motif connu = phrase ; motif inconnu (verdict brut de l'installateur) = dit tel quel, jamais caché. */
    private fun motif(m: String): String? {
        val id = resources.getIdentifier("jv_install_motif_$m", "string", packageName)
        return if (id != 0) getString(id) else getString(R.string.jv_install_motif_brut, m)
    }

    private fun chaine(nom: String, defaut: String): String {
        val id = resources.getIdentifier(nom, "string", packageName)
        return if (id != 0) getString(id) else defaut
    }

    private fun texte(t: String, fort: Boolean) = TextView(this).apply {
        text = t
        textSize = if (fort) 15f else 12f
        setPadding(0, 6, 0, 6)
        if (fort) setTypeface(typeface, android.graphics.Typeface.BOLD)
        setTextColor(getColor(if (fort) com.jaivu.design.R.color.jv_texte else com.jaivu.design.R.color.jv_texte_secondaire))
    }
}
