package com.jaivu.ads.ui

import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import com.jaivu.ads.R
import com.jaivu.ads.approbation.ApprobationApps
import com.jaivu.ads.approbation.ApprobationApps.AppEnAttente

/**
 * a) du n° 8833 (choix d'Erick, 2 déc. : SUSPENDRE) — « Nouvelle app à approuver ». Données et actions de
 * ApprobationApps (claude-termux) ; l'écran montre et transmet, il ne décide rien.
 * - Chaque nouvelle app en pause : son nom, qui l'a installée, quand, et les permissions sensibles qu'elle demande,
 *   avec leur sens en mots (mêmes textes que la tournée, jv_perm_sens_<nom>).
 * - « Approuver » demande d'abord l'empreinte (capteur seulement), puis lève la pause.
 * - « Désinstaller » demande une confirmation ; ADS désinstalle comme gardien.
 * - Une mise à jour n'arrive jamais ici : seules les NOUVELLES apps sont suspendues.
 */
class ApprobationActivity : JvActivity() {
    private lateinit var liste: LinearLayout
    private var apps: List<AppEnAttente>? = null
    private var message: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_liste_jv)
        val racine = findViewById<View>(R.id.racine)
        Jv.marges(racine, racine)
        Jv.barreRetour(this, R.string.jv_approbation_titre)
        liste = findViewById(R.id.liste)
        liste.addView(texte(getString(R.string.jv_approbation_lecture), false))
        ApprobationApps.observer(this, this) { l -> if (l != apps) { apps = l; remplir() } }
    }

    private fun remplir() {
        liste.removeAllViews()
        liste.addView(texte(getString(R.string.jv_approbation_explication), false))
        message?.let { liste.addView(texte(it, true)) }
        val l = apps.orEmpty()
        if (l.isEmpty()) { liste.addView(texte(getString(R.string.jv_approbation_aucune), true)); return }
        // V9 : les apps de la famille mises en pause par le verrou des mises à jour ont leur propre texte, sans « Désinstaller ».
        val famille = try { ApprobationApps.misesAJourEnPause(this).toSet() } catch (_: Exception) { emptySet() }
        for (a in l) {
            liste.addView(texte(a.nom, true).apply { setPadding(0, 28, 0, 4) })
            val source = a.installateur?.let { getString(R.string.jv_approbation_source, nomApp(it)) } ?: getString(R.string.jv_approbation_source_inconnue)
            val depuis = ((android.os.SystemClock.elapsedRealtime() - a.installeeMs) / 60_000L).coerceAtLeast(0)
            liste.addView(texte(a.paquet + "\n" + source + "\n" + getString(R.string.jv_approbation_depuis, depuis.toInt()), false))
            liste.addView(texte(getString(if (a.suspendue) R.string.jv_approbation_en_pause else R.string.jv_approbation_pas_en_pause), false))
            if (a.paquet in famille) liste.addView(texte(getString(R.string.jv_approbation_maj_famille), true))
            if (a.permissions.isEmpty()) liste.addView(texte(getString(R.string.jv_approbation_aucune_permission), false))
            else {
                liste.addView(texte(getString(R.string.jv_approbation_permissions, a.permissions.size), false))
                for (p in a.permissions) {
                    val nom = p.substringAfterLast('.')
                    liste.addView(texte("• " + (sens(nom) ?: nom), false).apply { setTextColor(getColor(com.jaivu.design.R.color.jv_texte)) })
                }
            }
            val rangee = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, 8, 0, 8) }
            rangee.addView(bouton(R.string.jv_approbation_approuver, true) { empreinte(a.nom) { agir(a, true) } },
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            if (a.paquet !in famille) rangee.addView(bouton(R.string.jv_approbation_desinstaller, false) {
                Jv.confirmer(this, R.string.jv_approbation_desinstaller_titre, R.string.jv_approbation_desinstaller_texte,
                    R.string.jv_approbation_desinstaller) { agir(a, false) }
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = 16 })
            liste.addView(rangee)
        }
    }

    private fun agir(a: AppEnAttente, approuver: Boolean) {
        val c = applicationContext
        Thread {
            val r = try { if (approuver) ApprobationApps.approuver(c, a.paquet) else ApprobationApps.desinstaller(c, a.paquet) }
                    catch (_: Exception) { ApprobationApps.Resultat(false, ApprobationApps.INCONNUE) }
            runOnUiThread {
                message = if (r.ok) getString(if (approuver) R.string.jv_approbation_approuvee else R.string.jv_approbation_desinstallee, a.nom)
                          else getString(R.string.jv_approbation_refus, a.nom, chaine("jv_approbation_motif_" + r.motif, r.motif))
                apps = null; remplir()
            }
        }.start()
    }

    /** Capteur seulement (pas de code de l'écran), comme « Alerte de claude-ai » et « Accès du Terminal ». */
    private fun empreinte(sousTitre: String, siOk: () -> Unit) {
        if (Build.VERSION.SDK_INT < 30) { message = getString(R.string.jv_acces_sans_capteur); remplir(); return }
        BiometricPrompt.Builder(this)
            .setTitle(getString(R.string.jv_acces_empreinte_titre))
            .setSubtitle(getString(R.string.jv_approbation_empreinte, sousTitre))
            .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG)
            .setNegativeButton(getString(android.R.string.cancel), mainExecutor) { _, _ -> }
            .build()
            .authenticate(CancellationSignal(), mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult?) { siOk() }
            })
    }

    private fun nomApp(paquet: String): String = try {
        packageManager.getApplicationLabel(packageManager.getApplicationInfo(paquet, 0)).toString()
    } catch (_: Exception) { paquet }

    private fun sens(nom: String): String? =
        nom.lowercase(java.util.Locale.ROOT).takeIf { Regex("^[a-z0-9_]{1,80}$").matches(it) }?.let { chaine("jv_perm_sens_$it", "") }?.ifEmpty { null }

    private fun chaine(nom: String, defaut: String): String {
        val id = resources.getIdentifier(nom, "string", packageName)
        return if (id != 0) getString(id) else defaut
    }

    private fun bouton(t: Int, fort: Boolean, quoi: () -> Unit) = Button(this).apply {
        setText(t); Jv.bouton(this, fort); setOnClickListener { quoi() }
    }

    private fun texte(t: String, fort: Boolean) = TextView(this).apply {
        text = t
        textSize = if (fort) 15f else 12f
        setPadding(0, 6, 0, 6)
        if (fort) setTypeface(typeface, android.graphics.Typeface.BOLD)
        setTextColor(getColor(if (fort) com.jaivu.design.R.color.jv_texte else com.jaivu.design.R.color.jv_texte_secondaire))
    }
}
