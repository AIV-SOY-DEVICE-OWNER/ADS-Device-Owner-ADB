// FenetreEtats.kt — remplit la fenêtre des états (layout ads_fenetre_etats) : 1.7.0, 26 nov. 2026.
// Lecture seule : la fenêtre LIT les états (EtatsAds.vues) ; seul le bouton de réparation agit, sur
// un toucher, et seulement par une commande de la liste fermée (enum Commande). Les mots viennent
// du catalogue (etats-ads.json, fr/en) ; aucun code brut n'est montré.
package com.jaivu.ads.ui

import android.app.Activity
import android.content.Intent
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import com.jaivu.ads.BuildConfig
import com.jaivu.ads.R
import com.jaivu.ads.core.etat.Commande
import com.jaivu.ads.core.etat.Couleur
import com.jaivu.ads.core.etat.Vue
import com.jaivu.ads.etat.EtatsAds
import com.jaivu.ads.etat.Ouvrir
import com.jaivu.ads.guardian.Guardian
import com.jaivu.ads.guardian.GuardianService

class FenetreEtats(private val activity: Activity, private val racine: View) {

    /** Commandes qu'un toucher du bouton plein peut lancer (sûres, réversibles), et leur mot. */
    private val boutons = linkedMapOf(
        Commande.GARDIEN_DEMARRER to R.string.ads_reparer_gardien,
        Commande.TRIO_REVEIL to R.string.ads_reparer_aiv,
        Commande.OUVRIR_JARVIS to R.string.ads_reparer_ouvrir_jarvis,
        Commande.OUVRIR_NAVIGATEUR to R.string.ads_reparer_ouvrir_nav,
        Commande.MAINTIEN_TERMUX to R.string.ads_reparer_maintien
    )

    /**
     * @param fermer  montre « Fermer » (fenêtre ouverte par un voyant) ; l'accueil ne le montre pas
     * @param autres  montre la section des autres apps
     * @param bouton  montre le bouton de réparation
     */
    fun remplir(fermer: Boolean, autres: Boolean = true, bouton: Boolean = true) {
        val c = activity
        val cat = EtatsAds.catalogue(c)
        val langue = EtatsAds.langue(c)
        val couleurApp = EtatsAds.couleurApp(c)
        Jv.voyant(racine.findViewById(R.id.etat_voyant), couleurApp, "m", ouvrir = false)

        val vues = EtatsAds.vues(c).sortedByDescending { it.couleur.rang }
        val phrase = racine.findViewById<TextView>(R.id.etat_phrase)
        val pire = vues.firstOrNull { it.couleur != Couleur.VERT }
        if (cat == null) {
            phrase.visibility = View.VISIBLE
            phrase.text = c.getString(R.string.ads_etats_catalogue_absent)
        } else if (pire != null) {
            phrase.visibility = View.VISIBLE
            phrase.text = pire.def.nom.en(langue) + " : " + pire.message(cat, langue)
            phrase.setTextColor(Jv.couleurPoint(c, pire.couleur))
        } else {
            phrase.visibility = View.GONE
        }

        val liste = racine.findViewById<LinearLayout>(R.id.etat_liste)
        liste.removeAllViews()
        // Une seule pastille (en haut). La liste ne montre que ce qui est en défaut : plus d'arbre de Noël.
        if (cat != null) for (v in vues) if (v.couleur != Couleur.VERT) liste.addView(ligne(v, liste))

        val blocAutres = racine.findViewById<View>(R.id.etat_bloc_autres)
        blocAutres.visibility = if (autres) View.VISIBLE else View.GONE
        if (autres) {
            val l = racine.findViewById<LinearLayout>(R.id.etat_autres)
            l.removeAllViews()
            for ((role, paquet) in listOf("aiv" to BuildConfig.PAQUET_AIV, "jarvis" to BuildConfig.PAQUET_JARVIS,
                "nav" to BuildConfig.LIEN_NAVIGATEUR) + (if (BuildConfig.PAQUET_TERMINAL.isNotEmpty())
                listOf("terminal" to BuildConfig.PAQUET_TERMINAL) else emptyList())) {
                val rangee = activity.layoutInflater.inflate(R.layout.ads_ligne_etat, l, false)
                rangee.findViewById<TextView>(R.id.ligne_nom).text = cat?.apps?.get(role)?.en(langue) ?: role
                rangee.findViewById<TextView>(R.id.ligne_message).visibility = View.GONE
                // L'état de chacune des autres apps (AIV, Jarvis, JaiView) se voit toujours : point + un mot
                // (« Actif » / « Inactif »). Erick, 27 nov. 2026 : on doit les voir sur l'accueil.
                Jv.voyant(rangee.findViewById(R.id.ligne_voyant), EtatsAds.couleurAutre(c, role), "m", ouvrir = false)
                rangee.setOnClickListener {
                    try { com.jaivu.design.commun.RetourApp.ouvrir(activity, paquet) } catch (_: Exception) { }
                }
                l.addView(rangee)
            }
        }

        val b = racine.findViewById<Button>(R.id.etat_reparer)
        val reparation = if (bouton) vues.firstOrNull { it.couleur != Couleur.VERT && it.commande in boutons } else null
        if (reparation == null) {
            b.visibility = View.GONE
        } else {
            b.visibility = View.VISIBLE
            b.setText(boutons.getValue(reparation.commande))
            b.setOnClickListener { reparer(reparation.commande) }
        }
        racine.findViewById<Button>(R.id.etat_fermer).apply {
            visibility = if (fermer) View.VISIBLE else View.GONE
            setOnClickListener { activity.finish() }
        }
    }

    private fun ligne(v: Vue, parent: LinearLayout): View {
        val cat = EtatsAds.catalogue(activity)!!
        val langue = EtatsAds.langue(activity)
        val rangee = activity.layoutInflater.inflate(R.layout.ads_ligne_etat, parent, false)
        rangee.findViewById<TextView>(R.id.ligne_nom).text = v.def.nom.en(langue)
        rangee.findViewById<View>(R.id.ligne_voyant).visibility = View.GONE
        val msg = rangee.findViewById<TextView>(R.id.ligne_message)
        msg.text = v.message(cat, langue)
        if (v.couleur != Couleur.VERT) {
            rangee.setBackgroundResource(R.drawable.ads_ligne_alerte)
            rangee.background?.mutate()?.setTint(Jv.couleurFond(activity, v.couleur))
            msg.setTextColor(Jv.couleurPoint(activity, v.couleur))
        }
        return rangee
    }

    private fun reparer(commande: Commande) {
        val c = activity
        val ok: Boolean = when (commande) {
            Commande.GARDIEN_DEMARRER -> GuardianService.start(c, GuardianService.Reason.USER)
            Commande.TRIO_REVEIL -> { Thread { try { Guardian.keeper(c)?.tick(allowRelaunch = true) } catch (_: Exception) { } }.start(); true }
            Commande.OUVRIR_JARVIS -> Ouvrir.jarvis(c, automatique = false)
            Commande.OUVRIR_NAVIGATEUR -> Ouvrir.navigateur(c)
            Commande.MAINTIEN_TERMUX -> {
                val conf = com.jaivu.ads.shell.MaintienConfig.de(c)
                conf != null && com.jaivu.ads.shell.MaintienTermux.demander(c, conf, com.jaivu.ads.shell.MaintienConfig.ARG_MAINTENIR) == null
            }
            else -> false
        }
        racine.findViewById<TextView>(R.id.etat_message_action).apply {
            setText(if (ok) R.string.ads_reparation_partie else R.string.ads_reparation_refusee)
            visibility = View.VISIBLE
        }
        racine.postDelayed({ remplir(racine.findViewById<View>(R.id.etat_fermer).visibility == View.VISIBLE) }, 1500L)
    }

    companion object {
        fun ouvrir(activity: Activity) = activity.startActivity(Intent(activity, EtatsActivity::class.java))
    }
}
