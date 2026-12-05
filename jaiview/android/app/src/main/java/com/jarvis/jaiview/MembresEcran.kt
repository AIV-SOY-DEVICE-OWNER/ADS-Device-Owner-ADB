package com.jarvis.jaiview

import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.fragment.app.Fragment
import com.jarvis.jaiview.coeur.Empreinte
import com.jarvis.jaiview.coeur.MembresExternes
import com.jaivu.design.R as D

/**
 * Membres externes, PARTOUT en un geste (3 déc. 2026, demande d'Erick : « quelqu'un qui les ajoute à une place,
 * qui sont partout »). Compte › Membres externes.
 *  - la liste : chaque membre externe en vigueur, « partout » s'il est « externe » dans la table signée, sinon
 *    « pas encore dans la table » (c'est pourquoi il n'apparaît pas dans les projets) avec « Mettre partout » ;
 *  - Ajouter partout (nom + nom affiché) ; Retirer (après confirmation).
 * Chaque geste demande UNE empreinte ; ensuite MembresExternes fait tout (fichier, table signée, série de la porte).
 */
class MembresEcran(private val f: Fragment) {
    private val c = f.requireContext()
    private val principal = Handler(Looper.getMainLooper())
    private val d = FenetreJv(c)
    private lateinit var liste: LinearLayout
    private lateinit var message: TextView
    private lateinit var nom: EditText
    private lateinit var affiche: EditText
    private var occupe = false

    private fun dp(v: Int) = (v * c.resources.displayMetrics.density).toInt()
    private fun s(id: Int, vararg a: Any) = c.getString(id, *a)

    private fun champ(indice: Int, max: Int) = EditText(c).apply {
        setBackgroundResource(D.drawable.jv_champ_chat); setTextColor(c.getColor(D.color.jv_texte)); minHeight = dp(48)
        hint = s(indice); setPadding(dp(14), dp(8), dp(14), dp(8)); isSingleLine = true
        filters = arrayOf(android.text.InputFilter.LengthFilter(max))
    }

    fun montrer() {
        nom = champ(R.string.jv_membres_nom_indice, 40)
        affiche = champ(R.string.jv_membres_affiche_indice, 40)
        message = TextView(c).apply { setTextAppearance(D.style.jv_libelle); setPadding(0, dp(8), 0, 0) }
        liste = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(8), 0, 0) }
        val large = { LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) } }
        val boite = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL; setBackgroundResource(D.drawable.jv_carte); setPadding(dp(20), dp(20), dp(20), dp(16))
            addView(TextView(c).apply { setTextAppearance(D.style.jv_etat); setText(R.string.jv_membres_titre) })
            addView(TextView(c).apply { setTextAppearance(D.style.jv_libelle); setText(R.string.jv_membres_aide); setPadding(0, dp(8), 0, 0) })
            addView(liste)
            addView(nom, large())
            addView(affiche, large())
            addView(Button(c, null, 0, D.style.jv_BoutonPrincipal).apply {
                setText(R.string.jv_membres_ajouter)
                setOnClickListener {
                    val n = nom.text.toString().trim(); val a = affiche.text.toString().trim().ifEmpty { n }
                    if (n.isNotEmpty()) geste(n, ajout = true, nomAffiche = a)
                }
            }, large())
            addView(message)
            addView(Button(c, null, 0, D.style.jv_BoutonSecondaire).apply { setText(R.string.jv_membres_fermer); setOnClickListener { d.dismiss() } },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { gravity = Gravity.END; topMargin = dp(12) })
        }
        d.setContentView(ScrollView(c).apply { addView(android.widget.FrameLayout(c).apply { setPadding(dp(20), dp(20), dp(20), dp(20)); addView(boite) }) })
        d.window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        d.show()
        relire(null)
    }

    /** La liste se lit hors du fil principal (fichiers, table signée), puis s'affiche. */
    private fun relire(texte: String?) {
        Thread {
            val lignes = try {
                MembresExternes.liste(c).map { (n, _) -> n to (MembresExternes.typeDansTable(c, n) == "externe") }
            } catch (_: Exception) { emptyList() }
            principal.post {
                if (!f.isAdded || !d.isShowing) return@post
                if (texte != null) message.text = texte
                liste.removeAllViews()
                for ((n, partout) in lignes) {
                    liste.addView(LinearLayout(c).apply {
                        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(4), 0, dp(4))
                        addView(TextView(c).apply {
                            setTextAppearance(D.style.jv_libelle); setTextColor(c.getColor(D.color.jv_texte))
                            text = s(R.string.jv_membres_ligne, n, s(if (partout) R.string.jv_membres_dans_table else R.string.jv_membres_pas_dans_table))
                        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                        if (!partout) addView(Button(c, null, 0, D.style.jv_BoutonSecondaire).apply {
                            setText(R.string.jv_membres_partout); setOnClickListener { geste(n, ajout = true, nomAffiche = n) }
                        })
                        addView(Button(c, null, 0, D.style.jv_BoutonSecondaire).apply {
                            setText(R.string.jv_membres_retirer); setOnClickListener { confirmerRetrait(n) }
                        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(6) })
                    })
                }
            }
        }.start()
    }

    private fun confirmerRetrait(n: String) {
        val q = FenetreJv(c)
        q.setContentView(R.layout.jv_confirmation_longue)
        q.findViewById<TextView>(R.id.confirmation_titre).setText(R.string.jv_membres_titre)
        q.findViewById<TextView>(R.id.confirmation_texte).text = s(R.string.jv_membres_retirer_q, n)
        q.findViewById<android.view.View>(R.id.confirmation_annuler).setOnClickListener { q.dismiss() }
        q.findViewById<Button>(R.id.confirmation_action).apply {
            setText(R.string.jv_membres_retirer); setOnClickListener { q.dismiss(); geste(n, ajout = false, nomAffiche = n) }
        }
        q.show()
    }

    /** L'empreinte d'Erick d'abord ; ensuite, dans les 30 s, tout le reste hors du fil principal. */
    private fun geste(n: String, ajout: Boolean, nomAffiche: String) {
        if (occupe) return
        Empreinte.confirmer(f, s(R.string.jv_membres_auth_titre), s(if (ajout) R.string.jv_membres_auth_ajout else R.string.jv_membres_auth_retrait, n), ok = {
            occupe = true
            message.setText(R.string.jv_membres_en_cours)
            Thread {
                val b = if (ajout) MembresExternes.ajouterPartout(c, n, nomAffiche) else MembresExternes.retirerPartout(c, n)
                val texte = when {
                    !b.ok -> s(R.string.jv_membres_refus, b.motif)
                    b.serieTable != null -> s(R.string.jv_membres_fait, n, b.serieTable, b.seriePorte ?: 0L)
                    else -> s(R.string.jv_membres_fait_sans_table, n, b.seriePorte ?: 0L)
                }
                principal.post { occupe = false; if (ajout && b.ok) { nom.setText(""); affiche.setText("") }; relire(texte) }
            }.start()
        }, echec = { relire(s(R.string.jv_membres_refus, it)) })
    }
}
