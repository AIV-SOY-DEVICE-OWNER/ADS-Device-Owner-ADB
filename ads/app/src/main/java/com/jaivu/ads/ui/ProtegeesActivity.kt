// ProtegeesActivity.kt — « Apps protégées » : liste visible et modifiable (décision d'Erick, 22 nov.).
// Code neuf. La famille est affichée verrouillée ; les autres se retirent ; on ajoute une app
// installée. ADS n'agit jamais sur une app de cette liste. Chaque changement est envoyé à AIV.
package com.jaivu.ads.ui

import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.jaivu.ads.R
import com.jaivu.ads.guardian.AppsProtegees

class ProtegeesActivity : JvActivity() {

    private lateinit var liste: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_protegees)
        val racine = findViewById<View>(R.id.racine)
        Jv.marges(racine, racine)
        Jv.barreRetour(this, R.string.jv_menu_protegees)
        liste = findViewById(R.id.protegees_liste)
        findViewById<Button>(R.id.protegees_ajouter).apply {
            Jv.bouton(this, true)
            setOnClickListener { choisirApp() }
        }
        remplir()
    }

    private fun nom(paquet: String): String = try {
        packageManager.getApplicationLabel(packageManager.getApplicationInfo(paquet, 0)).toString()
    } catch (_: Exception) { getString(R.string.jv_protegee_non_installee) }

    private fun remplir() {
        liste.removeAllViews()
        val p = AppsProtegees.de(this)
        if (p == null) {
            liste.addView(texte(getString(R.string.jv_protegees_erreur, AppsProtegees.erreur ?: "?"), false))
            return
        }
        for (paquet in p.liste(this)) {
            val ligne = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, 16, 0, 16) }
            val bloc = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            bloc.addView(texte(nom(paquet), true))
            bloc.addView(texte(paquet + if (p.retirable(paquet)) "" else " · " + getString(R.string.jv_protegee_famille), false))
            ligne.addView(bloc, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            if (p.retirable(paquet)) {
                ligne.addView(Button(this).apply {
                    setText(R.string.jv_protegee_retirer)
                    Jv.bouton(this, false)
                    setOnClickListener {
                        Jv.confirmer(this@ProtegeesActivity, R.string.jv_protegee_retirer_titre, R.string.jv_protegee_retirer_texte, R.string.jv_protegee_retirer) {
                            p.retirer(this@ProtegeesActivity, paquet); remplir()
                        }
                    }
                })
            }
            liste.addView(ligne)
        }
    }

    private fun texte(t: String, fort: Boolean) = TextView(this).apply {
        text = t
        textSize = if (fort) 15f else 12f
        if (fort) setTypeface(typeface, android.graphics.Typeface.BOLD)
        setTextColor(getColor(if (fort) com.jaivu.design.R.color.jv_texte else com.jaivu.design.R.color.jv_texte_secondaire))
    }

    /** Apps installées avec une icône de lancement, absentes de la liste. */
    private fun choisirApp() {
        val p = AppsProtegees.de(this) ?: return
        val deja = p.liste(this).toSet()
        val apps = packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
            .map { it.activityInfo.packageName }.distinct().filter { it !in deja }
            .map { it to nom(it) }.sortedBy { it.second.lowercase() }
        if (apps.isEmpty()) return
        AlertDialog.Builder(this)
            .setTitle(R.string.jv_protegees_ajouter)
            .setItems(apps.map { "${it.second}\n${it.first}" }.toTypedArray()) { _, i ->
                p.ajouter(this, apps[i].first); remplir()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }
}
