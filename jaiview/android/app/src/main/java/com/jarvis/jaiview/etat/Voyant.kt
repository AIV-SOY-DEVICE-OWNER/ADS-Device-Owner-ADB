package com.jarvis.jaiview.etat

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Paint
import android.provider.Settings
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import com.jarvis.jaiview.FenetreJv
import com.jarvis.jaiview.R
import com.jaivu.design.R as D

/**
 * Le voyant d'état, le même partout (cadre claude.ai du 26 nov.) : pilule, point 12 dp, un mot
 * « Actif / Inactif » accordé. Tous les voyants ont la MÊME largeur : dans une liste, ils tombent sur
 * la même colonne à droite ; le texte de la ligne prend la place restante (2 lignes puis « … »).
 * Couleur inconnue (catalogue absent) = jaune : jamais un vert sans preuve.
 */
object Voyant {
    fun couleurPoint(c: Context, x: Couleur): Int = c.getColor(when (x) {
        Couleur.VERT -> D.color.jv_ok; Couleur.JAUNE -> D.color.jv_attention
        Couleur.ORANGE -> D.color.jv_action; Couleur.ROUGE -> D.color.jv_grave
    })

    fun fond(c: Context, x: Couleur): Int = c.getColor(when (x) {
        Couleur.VERT -> D.color.jv_fond; Couleur.JAUNE, Couleur.ORANGE -> D.color.jv_attention_fond; Couleur.ROUGE -> D.color.jv_grave_fond
    })

    private fun px(c: Context, id: Int) = c.resources.getDimensionPixelSize(id)

    /** Largeur commune : le mot le plus long du catalogue + point + marges. */
    private fun largeur(c: Context): Int {
        val k = EtatsJarvis.cat
        val langue = EtatsJarvis.langue(c)
        val mots = if (k == null) listOf(c.getString(R.string.jv_voyant_inactif)) else (k.actif.values + k.inactif.values).map { it.en(langue) }
        val p = Paint().apply { textSize = c.resources.getDimension(R.dimen.jarvis_voyant_texte) }
        val texte = mots.maxOf { p.measureText(it) }.toInt() + 2
        return texte + px(c, R.dimen.jarvis_voyant_marge) * 2 + px(c, R.dimen.jarvis_voyant_ecart) + (12 * c.resources.displayMetrics.density).toInt()
    }

    /** Pose couleur et mot sur [v] ; un toucher ouvre la fenêtre d'état (sauf [ouvrir] = false). */
    fun poser(v: TextView, couleur: Couleur?, genre: String = "m", ouvrir: Boolean = true) {
        val c = v.context
        val x = couleur ?: Couleur.JAUNE
        val k = EtatsJarvis.cat
        v.text = k?.mot(x, genre)?.en(EtatsJarvis.langue(c)) ?: c.getString(R.string.jv_voyant_inactif)
        v.setBackgroundResource(R.drawable.jarvis_voyant)
        v.minHeight = px(c, R.dimen.jarvis_voyant_hauteur)
        v.gravity = Gravity.CENTER_VERTICAL
        v.setPaddingRelative(px(c, R.dimen.jarvis_voyant_marge), 0, px(c, R.dimen.jarvis_voyant_marge), 0)
        v.compoundDrawablePadding = px(c, R.dimen.jarvis_voyant_ecart)
        v.setTextSize(TypedValue.COMPLEX_UNIT_PX, c.resources.getDimension(R.dimen.jarvis_voyant_texte))
        v.setTextColor(c.getColor(D.color.jv_texte))
        v.isSingleLine = true
        val point = c.getDrawable(R.drawable.jarvis_voyant_point)?.mutate()
        point?.setTint(couleurPoint(c, x))
        v.setCompoundDrawablesRelativeWithIntrinsicBounds(point, null, null, null)
        val l = largeur(c); v.minWidth = l; v.maxWidth = l; v.width = l
        v.contentDescription = v.text
        if (ouvrir) v.setOnClickListener { (it.context as? Activity)?.let { a -> FenetreEtats.montrer(a) } } else v.setOnClickListener(null)
    }

    fun nouveau(c: Context): TextView = TextView(c).apply {
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { marginStart = px(c, R.dimen.jarvis_voyant_ecart) }
    }

    /** Met [ligne] dans une rangée de 52 dp avec un voyant à droite (colonne commune). Rend le voyant. */
    fun envelopper(ligne: TextView): TextView {
        (ligne.getTag(R.id.jarvis_voyant_de_ligne) as? TextView)?.let { return it }
        val parent = ligne.parent as ViewGroup
        val index = parent.indexOfChild(ligne)
        val lp = ligne.layoutParams
        parent.removeViewAt(index)
        val rangee = LinearLayout(ligne.context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = px(ligne.context, R.dimen.jarvis_ligne_voyant)
        }
        parent.addView(rangee, index, ViewGroup.MarginLayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            if (lp is ViewGroup.MarginLayoutParams) setMargins(lp.leftMargin, lp.topMargin, lp.rightMargin, lp.bottomMargin)
        })
        ligne.isSingleLine = false; ligne.maxLines = 2; ligne.ellipsize = TextUtils.TruncateAt.END
        rangee.addView(ligne, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val v = nouveau(ligne.context)
        rangee.addView(v)
        ligne.setTag(R.id.jarvis_voyant_de_ligne, v)
        return v
    }
}

/** Fenêtre d'état : icône, nom, voyant ; phrase en mots ; liste des états ; un seul bouton plein ; « Fermer ». */
object FenetreEtats {
    fun montrer(a: Activity) {
        val k = EtatsJarvis.cat
        val langue = EtatsJarvis.langue(a)
        val d = FenetreJv(a)
        d.setContentView(R.layout.fenetre_etats)
        val app = EtatsJarvis.couleurApp()
        Voyant.poser(d.findViewById(R.id.etats_voyant), app, "m", ouvrir = false)
        val vues = EtatsJarvis.vues()
        val pire = vues.filter { it.couleur != Couleur.VERT }.maxByOrNull { it.couleur.rang }
        d.findViewById<TextView>(R.id.etats_phrase).text = when {
            k == null -> a.getString(R.string.jv_etats_sans_catalogue)
            pire == null -> k.toutVa.en(langue)
            else -> pire.def.nom.en(langue) + " : " + pire.texte.en(langue)
        }
        val liste = d.findViewById<LinearLayout>(R.id.etats_liste)
        val pad = (12 * a.resources.displayMetrics.density).toInt()
        // Les lignes qui clochent d'abord (la pire en tête), puis les vertes.
        for (v in vues.sortedWith(compareByDescending<Vue> { it.couleur.rang })) {
            val bloc = LinearLayout(a).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(pad, pad / 2, pad, pad / 2)
                if (v.couleur != Couleur.VERT) setBackgroundColor(Voyant.fond(a, v.couleur))
            }
            val rangee = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                minimumHeight = a.resources.getDimensionPixelSize(R.dimen.jarvis_ligne_voyant) }
            val nom = TextView(a).apply {
                text = v.def.nom.en(langue); setTextAppearance(D.style.jv_corps)
                maxLines = 2; ellipsize = TextUtils.TruncateAt.END
            }
            rangee.addView(nom, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            val vo = Voyant.nouveau(a); Voyant.poser(vo, v.couleur, v.def.genre, ouvrir = false); rangee.addView(vo)
            bloc.addView(rangee)
            if (v.couleur != Couleur.VERT || v.motif == Moteur.LANCEMENT) bloc.addView(TextView(a).apply {
                text = v.texte.en(langue); setTextAppearance(D.style.jv_libelle)
            })
            liste.addView(bloc)
        }
        d.findViewById<Button>(R.id.etats_fermer).setOnClickListener { d.dismiss() }
        val reparer = pire?.reparer.orEmpty()
        val bouton = d.findViewById<Button>(R.id.etats_reparer)
        if (k != null && reparer.isNotEmpty() && k.reparations.containsKey(reparer)) {
            bouton.visibility = View.VISIBLE
            bouton.text = k.reparations.getValue(reparer).en(langue)
            bouton.setOnClickListener { d.dismiss(); reparer(a, reparer) }
        }
        d.show()
    }

    /** Liste FERMÉE d'actions de réparation (ouvrir un écran) ; aucune n'est tirée d'un message. */
    private fun reparer(a: Activity, quoi: String) {
        when (quoi) {
            "ouvrir_compte" -> (a as? Hote)?.ouvrirPage("compte")
            "ouvrir_reglages" -> (a as? Hote)?.ouvrirPage("reglages")
            "ouvrir_notifs" -> ouvrir(a, Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, a.packageName))
            "ouvrir_android" -> ouvrir(a, Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.fromParts("package", a.packageName, null)))
            "ouvrir_stockage" -> ouvrir(a, Intent(Settings.ACTION_INTERNAL_STORAGE_SETTINGS))
        }
    }

    private fun ouvrir(a: Activity, i: Intent) {
        try { a.startActivity(i) } catch (_: Exception) {
            try { a.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.fromParts("package", a.packageName, null))) } catch (_: Exception) {}
        }
    }

    /** L'activité qui sait ouvrir ses pages. */
    interface Hote { fun ouvrirPage(page: String) }
}
