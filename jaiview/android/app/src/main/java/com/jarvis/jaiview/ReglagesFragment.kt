package com.jarvis.jaiview

import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.app.Dialog
import android.text.Editable
import android.text.TextWatcher
import android.widget.Button
import android.widget.EditText
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.widget.SwitchCompat
import com.jarvis.jaiview.donnees.Depot
import com.jarvis.jaiview.donnees.Souvenir
import androidx.fragment.app.Fragment
import com.jarvis.jaiview.donnees.Config
import com.jarvis.jaiview.donnees.Reglages
import com.jarvis.jaiview.donnees.Reglages.Apparence
import com.jarvis.jaiview.donnees.Reglages.Couleur
import com.jarvis.jaiview.donnees.Reglages.Taille
import com.jarvis.jaiview.donnees.Reglages.Vue
import com.jaivu.design.R as D

/**
 * Réglages (maquette Reglages-Jaivu). Chaque choix est enregistré tout de suite et revient tel
 * quel à la réouverture. Apparence, taille et couleur redessinent l'app aussitôt.
 */
class ReglagesFragment : Fragment() {

    /** L'activité redessine l'app quand un choix d'affichage change. */
    interface Hote { fun redessiner(); fun ouvrirExemple() }

    private val reglages by lazy { Reglages(requireContext()) }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View =
        inflater.inflate(R.layout.fragment_reglages, container, false)

    override fun onViewCreated(vue: View, savedInstanceState: Bundle?) {
        com.jaivu.design.commun.Apparence.brancher(vue.findViewById(D.id.jv_apparence_bloc))
        LangueTest.brancher(this, vue)
        groupe(vue, listOf(R.id.vue_utilisateur, R.id.vue_ti), Vue.values().toList(), reglages.vue) {
            reglages.vue = it
        }
        groupe(vue, listOf(R.id.taille_petit, R.id.taille_normal, R.id.taille_grand), Taille.values().toList(), reglages.taille) {
            reglages.taille = it
            (activity as? Hote)?.redessiner()
        }
        couleurs(vue)
        personnalisation(vue)
        voixEtDictee(vue)
        memoire(vue)
        // Série jaivu (commerciale) : pas de porte, pas de postes à régler.
        if (com.jarvis.jaiview.coeur.Guichet.reglages(requireContext()) == null) vue.findViewById<View>(R.id.modeles_carte).visibility = View.GONE
        else modelesPostes(vue)
        if (com.jarvis.jaiview.coeur.ServeursMcp.connecteur(requireContext()) == null) vue.findViewById<View>(R.id.mcp_carte).visibility = View.GONE
        else serveursMcp(vue)

        // Le modèle réel de Jarvis = celui retenu par la porte (état signé), pas un nom écrit dans l'app.
        val modeleJarvis = etatVerifie()?.optJSONObject("modeles")?.optJSONObject(Config.de(requireContext()).posteDefaut)?.optString("modele").orEmpty()
        vue.findViewById<TextView>(R.id.reg_modele).text = modeleJarvis.ifEmpty {
            if (com.jarvis.jaiview.coeur.Guichet.reglages(requireContext()) != null) getString(R.string.jv_mp_aucun) else Config.de(requireContext()).modele ?: ""
        }
        if (com.jarvis.jaiview.coeur.Guichet.reglages(requireContext()) != null) vue.findViewById<TextView>(R.id.reg_pied).setText(R.string.jv_reg_pied_porte)
        sourceConversation(vue)
        vue.findViewById<TextView>(R.id.reg_version).text = versionApp()
        vue.findViewById<View>(R.id.reg_exemple).setOnClickListener { (activity as? Hote)?.ouvrirExemple() }
    }

    // ---- JV3 : voix de Jarvis et service de dictée ------------------------------------------

    private var essaiVoix: android.speech.tts.TextToSpeech? = null

    override fun onDestroyView() {
        essaiVoix?.let { runCatching { it.stop(); it.shutdown() } }
        essaiVoix = null
        super.onDestroyView()
    }

    private fun voixEtDictee(vue: View) {
        val c = requireContext()
        vue.findViewById<View>(R.id.voix_installer).setOnClickListener {
            val i = android.content.Intent(android.speech.tts.TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA)
            try { startActivity(i) } catch (_: Exception) {
                try { startActivity(android.content.Intent("com.android.settings.TTS_SETTINGS")) } catch (_: Exception) { }
            }
        }
        essaiVoix = android.speech.tts.TextToSpeech(c.applicationContext) { etat ->
            view?.post { if (isAdded) remplirVoix(vue, etat == android.speech.tts.TextToSpeech.SUCCESS) }
        }
        remplirDictee(vue)
    }

    /** Les voix installées pour la langue d'Android, sur le téléphone seulement (une voix « réseau » enverrait le texte). */
    private fun remplirVoix(vue: View, prete: Boolean) {
        val c = requireContext()
        val aide = vue.findViewById<TextView>(R.id.voix_aide)
        val liste = vue.findViewById<LinearLayout>(R.id.voix_liste)
        liste.removeAllViews()
        val tts = essaiVoix
        if (!prete || tts == null) { aide.setText(R.string.jv_regvoix_indisponible); return }
        val langue = java.util.Locale.getDefault().language
        val voix = try {
            tts.voices.orEmpty().filter { v ->
                v.locale.language == langue && !v.isNetworkConnectionRequired &&
                    android.speech.tts.TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in v.features.orEmpty()
            }.sortedWith(compareBy({ it.locale.country }, { it.name }))
        } catch (_: Exception) { emptyList() }
        aide.text = when {
            voix.isEmpty() -> getString(R.string.jv_regvoix_aucune)
            voix.size < 5 -> getString(R.string.jv_regvoix_aide) + "\n" + getString(R.string.jv_regvoix_peu, voix.size)
            else -> getString(R.string.jv_regvoix_aide)
        }
        val choisie = com.jarvis.jaiview.coeur.ChoixVoix.voix(c)
        val ti = reglages.vue == Vue.TI
        fun ligne(titre: String, nom: String, v: android.speech.tts.Voice?) {
            val l = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL; gravity = android.view.Gravity.CENTER_VERTICAL; minimumHeight = (48 * resources.displayMetrics.density).toInt() }
            val t = TextView(c, null, 0, D.style.jv_corps).apply {
                text = if (nom == choisie) titre + "   " + getString(R.string.jv_regvoix_choisie) else titre
                setOnClickListener { com.jarvis.jaiview.coeur.ChoixVoix.choisirVoix(c, nom); remplirVoix(vue, true) }
            }
            l.addView(t, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            l.addView(Button(c, null, 0, D.style.jv_BoutonSecondaire).apply {
                setText(R.string.jv_regvoix_ecouter)
                setOnClickListener {
                    try {
                        tts.language = java.util.Locale.getDefault()
                        if (v != null) tts.voice = v
                        tts.speak(getString(R.string.jv_regvoix_exemple), android.speech.tts.TextToSpeech.QUEUE_FLUSH, null, "essai")
                    } catch (_: Exception) { }
                }
            })
            liste.addView(l)
        }
        ligne(getString(R.string.jv_regvoix_defaut), "", null)
        voix.forEachIndexed { n, v ->
            val pays = v.locale.getDisplayCountry(java.util.Locale.getDefault()).ifEmpty { v.locale.toLanguageTag() }
            ligne(getString(R.string.jv_regvoix_n, n + 1, pays) + if (ti) "  (" + v.name + ")" else "", v.name, v)
        }
    }

    /** La dictée sur le téléphone (par défaut), ou un service installé, choisi après un avertissement. */
    private fun remplirDictee(vue: View) {
        val c = requireContext()
        val liste = vue.findViewById<LinearLayout>(R.id.dictee_liste)
        liste.removeAllViews()
        val choisi = com.jarvis.jaiview.coeur.ChoixVoix.dictee(c)
        val surTelephone = android.os.Build.VERSION.SDK_INT >= 31 && android.speech.SpeechRecognizer.isOnDeviceRecognitionAvailable(c)
        fun ligne(texte: String, actif: Boolean, action: () -> Unit) {
            liste.addView(TextView(c, null, 0, D.style.jv_corps).apply {
                text = if (actif) texte + "   " + getString(R.string.jv_regvoix_choisie) else texte
                minimumHeight = (48 * resources.displayMetrics.density).toInt(); gravity = android.view.Gravity.CENTER_VERTICAL
                setOnClickListener { action() }
            })
        }
        ligne(getString(if (surTelephone) R.string.jv_regvoix_telephone else R.string.jv_regvoix_telephone_absent), choisi == null) {
            com.jarvis.jaiview.coeur.ChoixVoix.choisirDictee(c, null); remplirDictee(vue)
        }
        for ((cn, nom) in com.jarvis.jaiview.coeur.ChoixVoix.services(c)) {
            ligne(getString(R.string.jv_regvoix_service, nom), cn == choisi) {
                if (cn == choisi) return@ligne
                android.app.AlertDialog.Builder(c)
                    .setTitle(R.string.jv_regvoix_avertir_titre)
                    .setMessage(R.string.jv_regvoix_avertir_texte)
                    .setPositiveButton(R.string.jv_regvoix_utiliser) { _, _ -> com.jarvis.jaiview.coeur.ChoixVoix.choisirDictee(c, cn); remplirDictee(vue) }
                    .setNegativeButton(android.R.string.cancel, null)
                    .show()
            }
        }
    }

    // ---- Source de réponse de la Conversation (0.17.0) ------------------------------------

    /** Aucune (porte / modèle des postes), ou un membre externe de la table signée (asset sources-externes.json). */
    private fun sourceConversation(vue: View) {
        val ctx = requireContext()
        if (com.jarvis.jaiview.coeur.Guichet.reglages(ctx) == null) return
        val proposees = com.jarvis.jaiview.coeur.SourceExterne.proposees(ctx)
        if (proposees.isEmpty()) return
        val ligne = vue.findViewById<View>(R.id.reg_source_ligne)
        ligne.visibility = View.VISIBLE
        fun maj() {
            val c = com.jarvis.jaiview.coeur.SourceExterne.choisie(ctx)
            vue.findViewById<TextView>(R.id.reg_source).text = if (c == null) getString(R.string.jv_reg_source_aucune)
                else getString(R.string.jv_reg_source_externe, c.nom, c.membre)
        }
        maj()
        ligne.setOnClickListener {
            // Fenêtre à pied fixe (FenetreJv), comme le choix des modèles.
            val d = FenetreJv(ctx)
            d.setContentView(R.layout.jv_confirmation_longue)
            d.findViewById<TextView>(R.id.confirmation_titre).setText(R.string.jv_reg_source)
            val zone = d.findViewById<TextView>(R.id.confirmation_texte)
            val parent = zone.parent as ViewGroup
            parent.removeView(zone)
            val colonne = android.widget.LinearLayout(ctx).apply { orientation = android.widget.LinearLayout.VERTICAL }
            val dp = resources.displayMetrics.density
            var choisi: String? = com.jarvis.jaiview.coeur.SourceExterne.choisie(ctx)?.membre
            val options = listOf<Pair<String?, String>>(null to getString(R.string.jv_reg_source_aucune)) +
                proposees.map { it.membre to getString(R.string.jv_reg_source_externe, it.nom, it.membre) }
            val lignes = ArrayList<TextView>()
            fun marquer() = lignes.forEachIndexed { i, v ->
                val oui = options[i].first == choisi
                v.setTextColor(ctx.getColor(if (oui) D.color.jv_action else D.color.jv_texte))
                v.text = (if (oui) "● " else "○ ") + options[i].second
            }
            options.forEach { (m, _) ->
                val v = TextView(ctx, null, 0, D.style.jv_valeur).apply {
                    setPadding(0, (10 * dp).toInt(), 0, (10 * dp).toInt()); setOnClickListener { choisi = m; marquer() }
                }
                lignes.add(v); colonne.addView(v)
            }
            marquer()
            parent.addView(colonne)
            d.findViewById<Button>(R.id.confirmation_action).apply {
                setText(R.string.jv_reg_source_retenir)
                setOnClickListener { com.jarvis.jaiview.coeur.SourceExterne.choisir(ctx, choisi); maj(); d.dismiss() }
            }
            d.findViewById<View>(R.id.confirmation_annuler).setOnClickListener { d.dismiss() }
            d.window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            d.show()
        }
    }

    // ---- Personnalisation de l'assistant -------------------------------------------------

    private fun personnalisation(vue: View) {
        vue.findViewById<TextView>(R.id.perso_titre).text =
            getString(R.string.jv_perso_titre, getString(R.string.jv_nom_assistant))
        groupe(vue, listOf(R.id.ton_neutre, R.id.ton_chaleureux, R.id.ton_direct), Reglages.Ton.values().toList(), reglages.ton) { reglages.ton = it }
        groupe(vue, listOf(R.id.style_simple, R.id.style_technique), Reglages.Style.values().toList(), reglages.style) { reglages.style = it }
        groupe(vue, listOf(R.id.longueur_courte, R.id.longueur_normale, R.id.longueur_detaillee), Reglages.Longueur.values().toList(), reglages.longueur) { reglages.longueur = it }
        groupe(vue, listOf(R.id.langue_auto, R.id.langue_francais, R.id.langue_anglais), Reglages.Langue.values().toList(), reglages.langue) { reglages.langue = it }
        // Les instructions sont gardées à chaque frappe : rien à valider, rien de perdu.
        champ(vue.findViewById(R.id.perso_a_propos), reglages.aPropos) { reglages.aPropos = it }
        champ(vue.findViewById(R.id.perso_facon), reglages.facon) { reglages.facon = it }
    }

    private fun champ(e: EditText, valeur: String, garder: (String) -> Unit) {
        e.setText(valeur)
        e.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
            override fun afterTextChanged(s: Editable?) = garder(s?.toString().orEmpty())
        })
    }

    // ---- Mémoire : voir, modifier, effacer ; interrupteur pour la couper ----------------

    private val depot by lazy { Depot.de(requireContext()) }

    private fun memoire(vue: View) {
        val inter = vue.findViewById<SwitchCompat>(R.id.memoire_active)
        inter.isChecked = reglages.memoire
        inter.setOnCheckedChangeListener { _, actif -> reglages.memoire = actif; remplirMemoire(vue) }
        vue.findViewById<View>(R.id.memoire_ajouter).setOnClickListener { fenetreSouvenir(vue, null) }
        vue.findViewById<View>(R.id.memoire_tout_effacer).setOnClickListener { confirmerToutEffacer(vue) }
        remplirMemoire(vue)
    }

    private fun remplirMemoire(vue: View) {
        val liste = vue.findViewById<LinearLayout>(R.id.memoire_liste)
        liste.removeAllViews()
        val souvenirs = depot.souvenirs()
        vue.findViewById<TextView>(R.id.memoire_aide).setText(
            when {
                !reglages.memoire -> R.string.jv_memoire_coupee
                souvenirs.isEmpty() -> R.string.jv_memoire_vide
                else -> R.string.jv_memoire_aide
            }
        )
        vue.findViewById<View>(R.id.memoire_ajouter).isEnabled = reglages.memoire
        vue.findViewById<View>(R.id.memoire_tout_effacer).visibility = if (souvenirs.isEmpty()) View.GONE else View.VISIBLE
        for (s in souvenirs) {
            val ligne = layoutInflater.inflate(R.layout.ligne_souvenir, liste, false)
            ligne.findViewById<TextView>(R.id.souvenir_ligne_texte).text = s.texte
            ligne.findViewById<View>(R.id.souvenir_ligne_texte).setOnClickListener { fenetreSouvenir(vue, s) }
            ligne.findViewById<View>(R.id.souvenir_ligne_effacer).setOnClickListener {
                depot.effacerSouvenir(s.id); remplirMemoire(vue)
            }
            liste.addView(ligne)
        }
    }

    /** Ajouter (souvenir null) ou modifier un souvenir. */
    private fun fenetreSouvenir(vue: View, s: Souvenir?) {
        val d = FenetreJv(requireContext())
        d.setContentView(R.layout.fenetre_souvenir)
        d.findViewById<TextView>(R.id.souvenir_titre).setText(if (s == null) R.string.jv_memoire_ajouter else R.string.jv_memoire_modifier)
        val texte = d.findViewById<EditText>(R.id.souvenir_texte)
        s?.let { texte.setText(it.texte) }
        d.findViewById<Button>(R.id.souvenir_annuler).setOnClickListener { d.dismiss() }
        d.findViewById<Button>(R.id.souvenir_garder).setOnClickListener {
            val ok = if (s == null) depot.ajouterSouvenir(texte.text.toString(), System.currentTimeMillis()) != null
                     else depot.modifierSouvenir(s.id, texte.text.toString())
            if (ok) { d.dismiss(); remplirMemoire(vue) }
        }
        d.show()
    }

    private fun confirmerToutEffacer(vue: View) {
        val d = FenetreJv(requireContext())
        d.setContentView(R.layout.jv_confirmation)
        d.findViewById<TextView>(R.id.confirmation_titre).setText(R.string.jv_memoire_tout_effacer)
        d.findViewById<TextView>(R.id.confirmation_texte).setText(R.string.jv_memoire_tout_effacer_detail)
        d.findViewById<View>(R.id.confirmation_annuler).setOnClickListener { d.dismiss() }
        d.findViewById<Button>(R.id.confirmation_action).apply {
            setText(R.string.jv_effacer)
            setOnClickListener { depot.effacerTousLesSouvenirs(); d.dismiss(); remplirMemoire(vue) }
        }
        d.show()
    }

    // ---- Serveurs MCP externes -------------------------------------------------------------
    private fun serveursMcp(vue: View, message: String? = null) {
        val M = com.jarvis.jaiview.coeur.ServeursMcp
        val c = requireContext()
        val etat = vue.findViewById<TextView>(R.id.mcp_etat)
        etat.text = message; etat.visibility = if (message == null) View.GONE else View.VISIBLE
        val liste = vue.findViewById<LinearLayout>(R.id.mcp_liste)
        liste.removeAllViews()
        val maintenant = System.currentTimeMillis() / 1000
        val heure = java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT)
        fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
        fun echec(r: String) { if (isAdded) serveursMcp(vue, getString(R.string.jv_mcp_echec, com.jarvis.jaiview.etat.EtatsJarvis.mots(requireContext(), r))) }
        for (s in M.liste(c)) {
            val ouvert = s.accesFin > maintenant
            liste.addView(TextView(c).apply {
                setTextAppearance(D.style.jv_corps); setTextColor(c.getColor(D.color.jv_texte)); setPadding(0, dp(12), 0, dp(2))
                text = s.nom
            })
            liste.addView(TextView(c).apply {
                setTextAppearance(D.style.jv_texte_carte)
                setTextColor(c.getColor(if (ouvert) D.color.jv_texte_secondaire else D.color.jv_grave))
                text = if (ouvert) getString(R.string.jv_mcp_ouvert, heure.format(java.util.Date(s.accesFin * 1000))) else getString(R.string.jv_mcp_ferme)
            })
            fun bouton(t: Int, style: Int, action: () -> Unit) = Button(c, null, 0, style).apply {
                setText(t); setOnClickListener { action() }
            }.also { liste.addView(it, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) }) }
            bouton(R.string.jv_mcp_copier, D.style.jv_BoutonSecondaire) {
                (c.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager)
                    .setPrimaryClip(android.content.ClipData.newPlainText("MCP ${s.nom}", s.url))
                serveursMcp(vue, getString(R.string.jv_mcp_copie, s.nom))
            }
            bouton(if (ouvert) R.string.jv_mcp_fermer else R.string.jv_mcp_ouvrir, D.style.jv_BoutonSecondaire) {
                M.regler(this, s, !ouvert, ok = { if (isAdded) serveursMcp(vue) }, echec = ::echec)
            }
            bouton(R.string.jv_mcp_regenerer, D.style.jv_BoutonSecondaire) {
                serveursMcp(vue, getString(R.string.jv_mcp_creation, s.nom))
                M.creer(this, s.nom, ok = { sv ->
                    if (!isAdded) return@creer
                    (c.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager)
                        .setPrimaryClip(android.content.ClipData.newPlainText("MCP ${sv.nom}", sv.url))
                    serveursMcp(vue, getString(R.string.jv_mcp_regenere, sv.nom))
                }, echec = ::echec, regenerer = true)
            }
            bouton(R.string.jv_mcp_retirer, D.style.jv_BoutonGrave) {
                M.retirer(this, s, ok = { if (isAdded) serveursMcp(vue) }, echec = ::echec)
            }
        }
        vue.findViewById<Button>(R.id.mcp_ajouter).setOnClickListener {
            val d = FenetreJv(c)
            val champ = EditText(c).apply {
                hint = getString(R.string.jv_mcp_nom_indice); setSingleLine(); setTextColor(c.getColor(D.color.jv_texte))
                filters = arrayOf(android.text.InputFilter.LengthFilter(40))
            }
            val boite = LinearLayout(c).apply {
                orientation = LinearLayout.VERTICAL; setBackgroundResource(D.drawable.jv_carte); setPadding(dp(20), dp(20), dp(20), dp(20))
                addView(TextView(c).apply { setTextAppearance(D.style.jv_etat); setText(R.string.jv_mcp_ajouter) })
                addView(TextView(c).apply { setTextAppearance(D.style.jv_libelle); setText(R.string.jv_mcp_nom_aide); setPadding(0, dp(8), 0, dp(8)) })
                addView(champ)
                addView(LinearLayout(c).apply {
                    orientation = LinearLayout.HORIZONTAL; gravity = android.view.Gravity.END; setPadding(0, dp(16), 0, 0)
                    addView(Button(c, null, 0, D.style.jv_BoutonSecondaire).apply { setText(R.string.jv_annuler); setOnClickListener { d.dismiss() } })
                    addView(Button(c, null, 0, D.style.jv_BoutonPrincipal).apply {
                        setText(R.string.jv_mcp_creer)
                        setOnClickListener {
                            val nom = champ.text.toString().trim().lowercase()
                            if (!M.nomValide(nom) || M.liste(c).any { it.nom == nom }) { champ.error = getString(R.string.jv_mcp_nom_aide); return@setOnClickListener }
                            d.dismiss()
                            serveursMcp(vue, getString(R.string.jv_mcp_creation, nom))
                            M.creer(this@ReglagesFragment, nom, ok = { sv ->
                                if (!isAdded) return@creer
                                (c.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager)
                                    .setPrimaryClip(android.content.ClipData.newPlainText("MCP ${sv.nom}", sv.url))
                                // l'adresse est un secret : jamais affichée en entier (elle est copiée)
                                serveursMcp(vue, getString(R.string.jv_mcp_cree, sv.nom, sv.url.take(48) + "…"))
                            }, echec = ::echec)
                        }
                    })
                })
            }
            d.setContentView(android.widget.FrameLayout(c).apply { setPadding(dp(20), dp(20), dp(20), dp(20)); addView(boite) })
            d.show(); champ.requestFocus()
        }
    }

    private fun versionApp(): String = try {
        val ctx = requireContext()
        val info = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
        "${info.versionName} (${androidx.core.content.pm.PackageInfoCompat.getLongVersionCode(info)})"
    } catch (_: Exception) { "?" }

    /** Un groupe de segments lié à un choix enregistré : le choix courant est marqué. */
    private fun <E> groupe(vue: View, ids: List<Int>, valeurs: List<E>, actuel: E, quandChoisi: (E) -> Unit) {
        val segments = ids.map { vue.findViewById<TextView>(it) }
        JvSelecteur.marquer(segments, valeurs.indexOf(actuel))
        segments.forEachIndexed { i, s ->
            s.setOnClickListener {
                if (valeurs[i] == actuel && s.isSelected) return@setOnClickListener
                JvSelecteur.marquer(segments, i)
                quandChoisi(valeurs[i])
            }
        }
    }

    /** Couleur d'action : trois ronds de 44 dp, la coche sur le rond choisi. */
    private fun couleurs(vue: View) {
        val ronds = listOf(
            Triple(R.id.couleur_orange, Couleur.ORANGE, D.color.jv_action),
            Triple(R.id.couleur_lavande, Couleur.LAVANDE, D.color.jv_action_lavande),
            Triple(R.id.couleur_neutre, Couleur.NEUTRE, D.color.jv_texte)
        )
        fun marquer(choisie: Couleur) {
            for ((id, c, teinte) in ronds) {
                val b = vue.findViewById<ImageButton>(id)
                b.background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(requireContext().getColor(teinte))
                }
                if (c == choisie) {
                    b.setImageResource(D.drawable.jv_ic_coche)
                    b.imageTintList = android.content.res.ColorStateList.valueOf(requireContext().getColor(D.color.jv_fond))
                } else b.setImageDrawable(null)
                b.isSelected = c == choisie
            }
        }
        marquer(reglages.couleur)
        for ((id, c, _) in ronds) vue.findViewById<View>(id).setOnClickListener {
            if (reglages.couleur == c) return@setOnClickListener
            reglages.couleur = c
            marquer(c)
            (activity as? Hote)?.redessiner()
        }
    }

    // ---- Modèles des postes : réglage libre, envoyé signé à la porte ---------------------------

    private val ecouteur = android.os.Handler(android.os.Looper.getMainLooper())

    private fun etatVerifie(): org.json.JSONObject? =
        reglages.etatPorte.takeIf { it.isNotEmpty() }?.let { try { org.json.JSONObject(it) } catch (_: Exception) { null } }

    private fun modelesPostes(vue: View, message: String? = null) {
        val boite = vue.findViewById<android.widget.LinearLayout>(R.id.modeles_postes)
        boite.removeAllViews()
        val ctx = requireContext()
        val dp = resources.displayMetrics.density
        val etat = etatVerifie()
        val modeles = etat?.optJSONObject("modeles")
        val compteurs = etat?.optJSONObject("compteurs")
        for (p in Config.de(ctx).postes) {
            val ligne = android.widget.LinearLayout(ctx).apply {
                orientation = android.widget.LinearLayout.VERTICAL
                setPadding(0, (12 * dp).toInt(), 0, 0)
                isClickable = true
            }
            val haut = android.widget.LinearLayout(ctx).apply { orientation = android.widget.LinearLayout.HORIZONTAL }
            val modele = modeles?.optJSONObject(p.id)?.optString("modele").orEmpty()
            haut.addView(TextView(ctx, null, 0, D.style.jv_libelle).apply { text = p.nom },
                android.widget.LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            haut.addView(TextView(ctx, null, 0, D.style.jv_valeur).apply {
                text = modele.ifEmpty { getString(R.string.jv_mp_aucun) }
                gravity = android.view.Gravity.END
            }, android.widget.LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = (16 * dp).toInt() })
            ligne.addView(haut)
            // Compteur de jetons mesuré par la porte (usage rendu à chaque appel), par poste et par modèle.
            val c = compteurs?.optJSONObject(p.id)
            val texteCompteur = if (c == null || c.length() == 0) getString(R.string.jv_mp_jetons_aucun) else
                c.keys().asSequence().sorted().joinToString("\n") { m ->
                    val x = c.getJSONObject(m)
                    getString(R.string.jv_mp_jetons, m, x.optLong("entree"), x.optLong("sortie"), x.optLong("appels")) +
                        (x.optString("dernier_refus").takeIf { it.isNotEmpty() }?.let { " — " + getString(R.string.jv_mp_dernier_refus, com.jarvis.jaiview.etat.EtatsJarvis.mots(ctx, it)) } ?: "")
                }
            ligne.addView(TextView(ctx, null, 0, D.style.jv_libelle).apply { text = texteCompteur; textSize = 12f })
            ligne.setOnClickListener { choisirModele(vue, p.id, p.nom, modele) }
            boite.addView(ligne)
        }
        val quand = reglages.etatPorteQuand
        val pied = vue.findViewById<TextView>(R.id.modeles_etat)
        pied.text = (message?.let { it + "\n" } ?: "") + if (etat == null) getString(R.string.jv_mp_jamais) else
            getString(R.string.jv_mp_depuis, java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT, java.text.DateFormat.SHORT).format(java.util.Date(quand)))
        vue.findViewById<View>(R.id.modeles_actualiser).setOnClickListener { envoyerALaPorte(vue, null, null) }
    }

    /**
     * Modèles permis : UNIQUEMENT ceux de l'état signé par la porte (« modeles_permis »), vérifié à la
     * réception (Guichet.reponseSignee). Aucune liste de secours dans l'app : la porte est la seule source.
     */
    private fun modelesPermis(): List<String> {
        // 0.17.1 : porte dans l'app ouverte → la série en vigueur fait foi (sinon la liste restait celle d'avant la série 2)
        if (com.jarvis.jaiview.coeur.Guichet.transport(requireContext()) == com.jarvis.jaiview.coeur.Guichet.TRANSPORT_LOCAL)
            com.jarvis.jaiview.coeur.PorteJarvis.modelesPermisEnVigueur()?.let { return it }
        val a = etatVerifie()?.optJSONArray("modeles_permis") ?: return emptyList()
        return (0 until a.length()).mapNotNull { a.optString(it).takeIf { m -> m.isNotBlank() && m.length <= 100 && m.none { c -> c.isISOControl() } } }
    }

    /** Descriptions lisibles (asset modeles-descriptions.json, fr/en). Un modèle sans description s'affiche par son nom. */
    private fun descriptions(): org.json.JSONObject = try {
        org.json.JSONObject(requireContext().assets.open("modeles-descriptions.json").bufferedReader().use { it.readText() })
            .optJSONObject("modeles") ?: org.json.JSONObject()
    } catch (_: Exception) { org.json.JSONObject() }

    private fun description(d: org.json.JSONObject, modele: String): String? {
        val o = d.optJSONObject(modele) ?: return null
        val langue = resources.configuration.locales[0].language
        return o.optString(langue).ifEmpty { o.optString("en") }.ifEmpty { null }
    }

    private fun choisirModele(vue: View, id: String, nom: String, actuel: String) {
        val ctx = requireContext()
        val permis = modelesPermis()
        val d = FenetreJv(ctx)
        d.setContentView(R.layout.jv_confirmation_longue)
        d.findViewById<TextView>(R.id.confirmation_titre).text = getString(R.string.jv_mp_choisir, nom)
        val zone = d.findViewById<TextView>(R.id.confirmation_texte)
        val parent = zone.parent as ViewGroup
        parent.removeView(zone)
        val colonne = android.widget.LinearLayout(ctx).apply { orientation = android.widget.LinearLayout.VERTICAL }
        val dp = resources.displayMetrics.density
        var choisi: String? = actuel.takeIf { it in permis }
        val action = d.findViewById<Button>(R.id.confirmation_action)
        if (permis.isEmpty()) {
            // Liste pas encore reçue de la porte : on le dit, on propose d'actualiser. Rien de codé en dur.
            colonne.addView(TextView(ctx, null, 0, D.style.jv_valeur).apply { text = getString(R.string.jv_mp_liste_absente) })
            action.setText(R.string.jv_mp_actualiser)
            action.setOnClickListener { d.dismiss(); envoyerALaPorte(vue, null, null) }
        } else {
            colonne.addView(TextView(ctx, null, 0, D.style.jv_libelle).apply { text = getString(R.string.jv_mp_liste_aide, permis.size) })
            val desc = descriptions()
            val lignes = ArrayList<TextView>()
            fun marquer() = lignes.forEach { v ->
                val m = v.tag as String
                v.setTextColor(ctx.getColor(if (m == choisi) D.color.jv_action else D.color.jv_texte))
                v.text = (if (m == choisi) "● " else "○ ") + m + (description(desc, m)?.let { "\n" + it } ?: "")
            }
            permis.forEach { m ->
                val v = TextView(ctx, null, 0, D.style.jv_valeur).apply {
                    tag = m; setPadding(0, (10 * dp).toInt(), 0, (10 * dp).toInt())
                    setOnClickListener { choisi = m; marquer(); action.isEnabled = true }
                }
                lignes.add(v); colonne.addView(v)
            }
            marquer()
            action.setText(R.string.jv_mp_envoyer)
            action.isEnabled = choisi != null
            action.setOnClickListener {
                val m = choisi ?: return@setOnClickListener
                d.dismiss(); envoyerALaPorte(vue, id, m)
            }
        }
        parent.addView(colonne)  // le parent est déjà le ScrollView de la fenêtre
        d.findViewById<View>(R.id.confirmation_annuler).setOnClickListener { d.dismiss() }
        d.window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        d.show()
    }

    /** Réglage (poste + modèle) ou, si poste == null, simple demande d'état. Une seule empreinte. */
    private fun envoyerALaPorte(vue: View, poste: String?, modele: String?) {
        val ctx = requireContext().applicationContext
        val r = com.jarvis.jaiview.coeur.Guichet.reglages(ctx) ?: run { modelesPostes(vue, getString(R.string.jv_mp_sans_guichet)); return }
        val table = com.jarvis.jaiview.coeur.CleProprietaire.derniereTable(ctx)
            ?: run { modelesPostes(vue, getString(R.string.jv_mp_sans_table)); return }
        val pubPorte = table.first.porte
        com.jarvis.jaiview.coeur.Session.obtenir(this, ok = { sg ->
            val G = com.jarvis.jaiview.coeur.Guichet
            val signes = try {
                val envoi = if (poste != null) G.enveloppe(r.nom, poste, "reglage", modele!!) else G.enveloppe(r.nom, "porte", "etat", "")
                G.signer(envoi, sg)
                envoi to (1..r.relevesMax).map { G.signer(G.releve(r.nom, envoi["id"] as String, 0), sg) }
            } catch (e: Exception) { null }
            if (signes == null) { modelesPostes(vue, getString(R.string.jv_mp_echec, com.jarvis.jaiview.etat.EtatsJarvis.mots(requireContext(), "signature_impossible"))); return@obtenir }
            modelesPostes(vue, getString(R.string.jv_mp_en_cours))
            Thread {
                val texte = try {
                    val rep = G.envoyer(r, signes.first, signes.second, pubPorte, sg.entete)
                    com.jarvis.jaiview.coeur.JournalTerminal.ecrire(poste ?: "jarvis",
                        (if (poste != null) "$ réglage $poste → modèle $modele" else "$ état demandé à la porte") +
                        " — porte : " + (if (rep.optBoolean("acceptee")) "accepté n° ${rep.optInt("n")}" else "REFUSÉ ${rep.optString("raison")}"))
                    rep.optJSONObject("etat")?.let { reglages.etatPorte = it.toString() }
                    // 0.17.1 : réglage accepté → déclaré aux membres externes (ex. claude-termux) dans leur conversation.
                    val decl = if (rep.optBoolean("acceptee") && poste != null && modele != null)
                        try { com.jarvis.jaiview.coeur.SourceExterne.declarerModele(ctx, r, sg, pubPorte, poste, modele) }
                        catch (e: Exception) {
                            com.jarvis.jaiview.coeur.JournalTerminal.ecrire(poste, "$ déclaration du modèle de $poste : ÉCHEC ${e.javaClass.simpleName}")
                            ctx.getString(R.string.jv_mp_declaration_echec, (e as? com.jarvis.jaiview.coeur.Guichet.Echec)?.raison ?: e.javaClass.simpleName)
                        } else null
                    when {
                        rep.optBoolean("acceptee") && poste != null -> ctx.getString(R.string.jv_mp_accepte, poste, modele) + (decl?.let { "\n" + it } ?: "")
                        rep.optBoolean("acceptee") -> ctx.getString(R.string.jv_mp_actualise)
                        else -> ctx.getString(R.string.jv_mp_refuse, raisonClaire(ctx, rep.optString("raison")))
                    }
                } catch (e: com.jarvis.jaiview.coeur.Guichet.Echec) {
                    ctx.getString(R.string.jv_mp_echec, raisonClaire(ctx, e.raison))
                } catch (e: Exception) {
                    ctx.getString(R.string.jv_mp_echec, com.jarvis.jaiview.etat.EtatsJarvis.mots(ctx, e.javaClass.simpleName))
                }
                ecouteur.post { if (isAdded) view?.let { modelesPostes(it, texte) } }
            }.start()
        }, echec = { modelesPostes(vue, getString(R.string.jv_mp_echec, com.jarvis.jaiview.etat.EtatsJarvis.mots(requireContext(), it))) })
    }

    private fun raisonClaire(ctx: android.content.Context, r: String): String = when (r) {
        "modele_non_permis" -> ctx.getString(R.string.jv_mp_r_non_permis)
        "reglage_perime" -> ctx.getString(R.string.jv_mp_r_perime)
        "signature_invalide", "guichet_401_signature", "guichet_401_cle_inconnue" -> ctx.getString(R.string.jv_mp_r_signature)
        "hors_delai", "guichet_401_heure" -> ctx.getString(R.string.jv_mp_r_heure)
        "pas_de_reponse_de_la_porte" -> ctx.getString(R.string.jv_mp_r_porte_muette)
        "reponse_non_signee_par_la_porte" -> ctx.getString(R.string.jv_mp_r_non_signee)
        "guichet_429_plafond" -> ctx.getString(R.string.jv_mp_r_plafond)
        "verification_impossible" -> ctx.getString(R.string.jv_mp_r_verif_impossible)
        else -> r
    }
}
