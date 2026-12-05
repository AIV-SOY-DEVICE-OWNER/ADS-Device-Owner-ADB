// EcranApplications.kt — onglet « Applications » : trois blocs (Android, Système, Utilisateur),
// niveaux A1–A5, liste triée, fenêtre de détail et dossier complet. Code neuf.
// Spec : aiv-neuf/specs/NIVEAUX-A1-A5-SPEC-NOUVELLE-AIV.md §5.
//
// Aucun nombre inventé : A1/A2 sans listes Google Play → « non vérifié » ; compteur « vu dans le
// journal » sans données d'ADS → « non vérifié (ADS) » ; inventaire pas encore fait → on le dit.
package com.jaivu.aiv.ui

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.jaivu.aiv.AivApplication
import com.jaivu.aiv.R
import com.jaivu.aiv.coeur.CategorieApp
import com.jaivu.aiv.coeur.Niveau
import com.jaivu.aiv.coeur.NiveauxApps
import com.jaivu.aiv.collecte.InventaireApps
import com.jaivu.design.R as D

class EcranApplications(private val a: Activity, private val app: AivApplication) {

    private val d = a.resources.displayMetrics.density
    private fun px(v: Int) = (v * d).toInt()

    fun couleur(n: Niveau?): Int = a.getColor(when (n) {
        Niveau.A1 -> R.color.aiv_niveau_a1
        Niveau.A2 -> R.color.aiv_niveau_a2
        Niveau.A3 -> R.color.aiv_niveau_a3
        Niveau.A4 -> R.color.aiv_niveau_a4
        Niveau.A5 -> R.color.aiv_niveau_a5
        null -> R.color.aiv_niveau_aucun
    })

    private fun nomCategorie(c: CategorieApp) = a.getString(when (c) {
        CategorieApp.ANDROID -> R.string.aiv_cat_android
        CategorieApp.SYSTEME -> R.string.aiv_cat_systeme
        CategorieApp.UTILISATEUR -> R.string.aiv_cat_utilisateur
    })

    private fun texteCategorie(c: CategorieApp) = a.getString(when (c) {
        CategorieApp.ANDROID -> R.string.aiv_cat_android_texte
        CategorieApp.SYSTEME -> R.string.aiv_cat_systeme_texte
        CategorieApp.UTILISATEUR -> R.string.aiv_cat_utilisateur_texte
    })

    private fun texte(t: CharSequence, taille: Float = 14f, gras: Boolean = false, couleur: Int = a.getColor(D.color.jv_texte)) =
        TextView(a).apply {
            text = t; textSize = taille; setTextColor(couleur)
            if (gras) setTypeface(typeface, Typeface.BOLD)
        }

    private fun carte(bord: Int = a.getColor(D.color.jv_bordure)) = LinearLayout(a).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(px(14), px(12), px(14), px(12))
        background = GradientDrawable().apply {
            setColor(a.getColor(D.color.jv_surface)); cornerRadius = px(12).toFloat(); setStroke(px(2), bord)
        }
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = px(10) }
    }

    /** Case d'un niveau : contour et texte de la couleur du niveau. */
    private fun caseNiveau(libelle: String, valeur: String, c: Int) = LinearLayout(a).apply {
        orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
        setPadding(px(4), px(6), px(4), px(6))
        background = GradientDrawable().apply { cornerRadius = px(8).toFloat(); setStroke(px(2), c) }
        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = px(4) }
        addView(texte(libelle, 12f, true, c).apply { gravity = Gravity.CENTER })
        addView(texte(valeur, 13f, true, c).apply { gravity = Gravity.CENTER })
    }

    /** Remplit l'onglet. [conteneur] est un LinearLayout vertical déjà dans un ScrollView. */
    fun remplir(conteneur: LinearLayout) {
        conteneur.removeAllViews()
        conteneur.addView(texte(a.getString(R.string.aiv_menu_applications), 22f, true))
        val bilan = app.inventaire.dernier
        if (bilan == null) {
            app.inventaireDemande.set(true)
            conteneur.addView(carte().apply { addView(texte(a.getString(R.string.aiv_apps_inventaire_en_cours))) })
            return
        }
        bilan.erreur?.let { conteneur.addView(carte(a.getColor(D.color.jv_grave)).apply { addView(texte(a.getString(R.string.aiv_apps_regles_invalides, it))) }) }
        conteneur.addView(carte().apply {
            addView(texte(a.getString(R.string.aiv_apps_entete, bilan.apps.size)))
            addView(texte(a.getString(R.string.aiv_apps_portee), 13f, couleur = a.getColor(D.color.jv_texte_secondaire)).apply { setPadding(0, px(6), 0, 0) })
        })
        for (cat in CategorieApp.values()) {
            val apps = bilan.apps.values.filter { it.categorie == cat }
            val c = carte()
            c.addView(texte(a.getString(R.string.aiv_apps_bloc_titre, nomCategorie(cat), apps.size), 17f, true))
            c.addView(texte(texteCategorie(cat), 13f, couleur = a.getColor(D.color.jv_texte_secondaire)))
            val ligne = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, px(8), 0, 0) }
            for (n in Niveau.values()) {
                val v = if (n == Niveau.A1 || n == Niveau.A2) a.getString(R.string.aiv_apps_non_verifie_court)
                else apps.count { it.niveau?.niveau == n }.toString()
                ligne.addView(caseNiveau(n.name, v, couleur(n)))
            }
            c.addView(ligne)
            val indet = apps.count { it.niveau != null && it.niveau.niveau == null }
            val indispo = apps.count { it.niveau == null }
            c.addView(texte(a.getString(R.string.aiv_apps_indeterminees, indet), 13f).apply { setPadding(0, px(6), 0, 0) })
            if (indispo > 0) c.addView(texte(a.getString(R.string.aiv_apps_niveau_indisponible, indispo), 13f, couleur = a.getColor(D.color.jv_grave)))
            val vus = app.famille.uidsVus()
            c.addView(if (vus == null) texte(a.getString(R.string.aiv_apps_vue_journal_non_verifie), 13f, couleur = a.getColor(D.color.jv_texte_secondaire))
                else { val n = apps.count { it.uid in vus }; texte(a.getString(R.string.aiv_apps_vue_journal, n, apps.size - n, app.famille.debutComptage()?.let { java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT).format(java.util.Date(it)) } ?: "?"), 13f) })
            c.isClickable = true
            c.setOnClickListener { listeBloc(conteneur, cat) }
            conteneur.addView(c)
        }
    }

    /** Liste d'un bloc : A5 → A1, puis indéterminées ; nom français, puis paquet. */
    private fun listeBloc(conteneur: LinearLayout, cat: CategorieApp) {
        val bilan = app.inventaire.dernier ?: return
        conteneur.removeAllViews()
        val retour = texte("← " + a.getString(R.string.aiv_menu_applications), 15f, true, a.getColor(D.color.jv_action_texte)).apply {
            setPadding(0, px(4), 0, px(8)); setOnClickListener { remplir(conteneur) }
        }
        conteneur.addView(retour)
        val apps = bilan.apps.values.filter { it.categorie == cat }
        conteneur.addView(texte(a.getString(R.string.aiv_apps_bloc_titre, nomCategorie(cat), apps.size), 20f, true))
        conteneur.addView(texte(a.getString(R.string.aiv_apps_liste_aide), 13f, couleur = a.getColor(D.color.jv_texte_secondaire)))
        val cmp = NiveauxApps.comparateur()
        val vus = app.famille.uidsVus()
        val protegees = app.famille.protegees()
        val depuisVus = app.famille.debutComptage()?.let { java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT).format(java.util.Date(it)) } ?: "?"
        for (f in apps.sortedWith { x, y -> cmp.compare(Triple(x.niveau?.niveau, x.nom, x.paquet), Triple(y.niveau?.niveau, y.nom, y.paquet)) }) {
            val n = f.niveau?.niveau
            val c = carte(couleur(n))
            val haut = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL }
            haut.addView(texte(f.nom, 15f, true).apply { layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f) })
            haut.addView(texte(n?.name ?: a.getString(R.string.aiv_apps_indeterminee_court), 15f, true, couleur(n)))
            c.addView(haut)
            c.addView(texte(f.paquet, 12f, couleur = a.getColor(D.color.jv_texte_secondaire)))
            val marques = ArrayList<String>()
            if (protegees?.contains(f.paquet) == true) marques.add(a.getString(R.string.aiv_apps_protegee))
            if (vus != null && f.uid !in vus) marques.add(a.getString(R.string.aiv_apps_jamais_vue, depuisVus))
            if (marques.isNotEmpty()) c.addView(texte(marques.joinToString(" · "), 12f, true, a.getColor(D.color.jv_info)))
            c.addView(texte(a.getString(R.string.aiv_apps_uid_permissions, f.uid, f.nombrePermissions), 12f, couleur = a.getColor(D.color.jv_texte_secondaire)))
            c.setOnClickListener { detail(f) }
            conteneur.addView(c)
        }
    }

    /** Fenêtre de détail d'une app. */
    private fun detail(f: InventaireApps.FicheApp) {
        val corps = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(px(18), px(8), px(18), px(8)) }
        val na = f.niveau
        val n = na?.niveau
        corps.addView(texte(if (na == null) a.getString(R.string.aiv_apps_niveau_indisponible_court)
            else if (n == null) a.getString(R.string.aiv_apps_indeterminee_long)
            else a.getString(R.string.aiv_apps_grade, n.name), 16f, true, couleur(n)))
        corps.addView(texte(a.getString(R.string.aiv_apps_portee_detail), 13f, couleur = a.getColor(D.color.jv_texte_secondaire)))
        corps.addView(texte(a.getString(R.string.aiv_apps_visibilite_non_verifiee), 13f).apply { setPadding(0, px(6), 0, px(6)) })
        if (na != null) {
            for (p in na.permissions.filter { it.niveau != null && it.niveau == n }.take(MAX_DETAIL)) {
                val def = f.definitions[p.nom]
                val (ret, _) = app.inventaire.retirable(def)
                val bloc = carte(couleur(p.niveau))
                bloc.addView(texte(p.nom.removePrefix("android.permission."), 14f, true))
                val desc = def?.descriptionLocale?.takeIf { it.isNotBlank() } ?: def?.descriptionAnglaise?.takeIf { it.isNotBlank() }
                bloc.addView(texte(desc ?: a.getString(R.string.aiv_apps_description_indisponible), 13f))
                bloc.addView(texte(a.getString(R.string.aiv_apps_source, NiveauxApps.SOURCE, p.regle ?: "—"), 12f, couleur = a.getColor(D.color.jv_texte_secondaire)))
                bloc.addView(texte(a.getString(when (p.accordee) {
                    true -> R.string.aiv_apps_etat_accordee; false -> R.string.aiv_apps_etat_refusee; null -> R.string.aiv_apps_etat_inconnu
                }), 12f, couleur = a.getColor(D.color.jv_texte_secondaire)))
                bloc.addView(texte(a.getString(if (p.accordee == false) R.string.aiv_apps_retirable_sans_objet else when (ret) {
                    InventaireApps.Retirable.OUI -> R.string.aiv_apps_retirable_oui
                    InventaireApps.Retirable.NON -> R.string.aiv_apps_retirable_non
                    InventaireApps.Retirable.INCONNU -> R.string.aiv_apps_retirable_inconnu
                }), 12f, true))
                corps.addView(bloc)
            }
            corps.addView(texte(a.getString(R.string.aiv_apps_sans_regle, na.sansRegle, na.descriptionsIndisponibles), 13f).apply { setPadding(0, px(8), 0, 0) })
        }
        AlertDialog.Builder(a)
            .setTitle(f.nom)
            .setView(ScrollView(a).apply { addView(corps) })
            .setPositiveButton(R.string.aiv_apps_dossier_complet) { _, _ -> dossier(f) }
            .setNegativeButton(R.string.fen_fermer, null)
            .show()
    }

    /** Dossier complet : JSON du schéma aiv-dossier-app/1 (calculé hors du fil principal : empreinte des APK). */
    private fun dossier(f: InventaireApps.FicheApp) {
        val texteDossier = TextView(a).apply {
            text = a.getString(R.string.aiv_apps_dossier_calcul)
            setTextIsSelectable(true); typeface = Typeface.MONOSPACE; textSize = 11f
            setPadding(px(16), px(16), px(16), px(16))
        }
        AlertDialog.Builder(a)
            .setTitle(a.getString(R.string.aiv_apps_dossier_titre, f.nom))
            .setView(ScrollView(a).apply { addView(texteDossier) })
            .setPositiveButton(R.string.aiv_reglages_android) { _, _ ->
                try { a.startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.fromParts("package", f.paquet, null))) } catch (_: Exception) { }
            }
            .setNegativeButton(R.string.fen_fermer, null)
            .show()
        Thread {
            val vus = app.famille.uidsVus()
            val vue = if (vus == null) a.getString(R.string.aiv_apps_vue_journal_valeur_non_verifie) else if (f.uid in vus) "oui" else "non"
            val json = try { app.inventaire.dossierComplet(f.paquet, vue) }
                catch (e: Exception) { a.getString(R.string.aiv_val_indisponible) }
            this@EcranApplications.a.runOnUiThread { texteDossier.text = json }
        }.apply { name = "aiv-dossier"; priority = Thread.MIN_PRIORITY }.start()
    }

    companion object {
        /** Au plus 5 permissions du niveau final dans la fenêtre (le dossier complet a tout). */
        const val MAX_DETAIL = 5
    }
}
