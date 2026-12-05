package com.jarvis.jaiview

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PersistableBundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import androidx.fragment.app.Fragment
import com.jarvis.jaiview.coeur.Connecteurs
import com.jarvis.jaiview.porte.LigneConnecteur
import com.jaivu.design.R as D

/**
 * Compte › Connecteurs claude.ai (0.17.2) : un nom → Créer (pouce) → l'adresse montrée UNE fois, à copier.
 * Fenêtre FLAG_SECURE (ni capture, ni enregistrement, ni aperçu des apps récentes) tant qu'elle est ouverte.
 * Presse-papiers : marqué sensible (API 33+), vidé après `presse_papiers_s` et à la fermeture s'il contient encore l'adresse.
 * L'adresse n'est jamais gardée : elle disparaît avec la fenêtre (tableau effacé).
 */
class ConnecteursEcran(private val f: Fragment) {
    private val c = f.requireContext()
    private val principal = Handler(Looper.getMainLooper())
    private val d = FenetreJv(c)
    private lateinit var liste: LinearLayout
    private lateinit var message: TextView
    private lateinit var champ: EditText
    private var adresse: CharArray? = null
    /** Le membre choisi ; pour chaque « compte/dépôt » de la config, son droit ("" = aucun) et ses préfixes de branche. */
    private var membreChoisi: String? = null
    private val acces = LinkedHashMap<String, String>()
    private val branches = LinkedHashMap<String, EditText>()
    /** Pour pré-remplir le formulaire avec les accès d'un connecteur à modifier : dépôt → coche de ce droit. */
    private val cocher = LinkedHashMap<String, (String) -> Unit>()
    /** Le connecteur en cours de modification (null = le bouton principal crée). */
    private var enModif: Connecteurs.Fiche? = null
    private lateinit var principalBtn: Button
    private lateinit var persona: EditText
    private var copiee = false
    private var echeance = 0L
    private val etiquette = "jarvis-connecteur-" + System.nanoTime()

    private fun dp(v: Int) = (v * c.resources.displayMetrics.density).toInt()
    private fun s(id: Int, vararg a: Any) = c.getString(id, *a)

    fun montrer() {
        val r = Connecteurs.reglages(c)
        d.window?.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        f.activity?.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        champ = EditText(c).apply {
            setBackgroundResource(D.drawable.jv_champ_chat); setTextColor(c.getColor(D.color.jv_texte)); minHeight = dp(48)
            hint = s(R.string.jv_connecteurs_nom_indice); setPadding(dp(14), dp(8), dp(14), dp(8)); isSingleLine = true
            r?.let { filters = arrayOf(android.text.InputFilter.LengthFilter(it.nomMax)) }
        }
        message = TextView(c).apply { setTextAppearance(D.style.jv_libelle); setPadding(0, dp(8), 0, 0) }
        liste = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
        val boite = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL; setBackgroundResource(D.drawable.jv_carte); setPadding(dp(20), dp(20), dp(20), dp(16))
            addView(TextView(c).apply { setTextAppearance(D.style.jv_etat); setText(R.string.jv_connecteurs_titre) })
            addView(TextView(c).apply { setTextAppearance(D.style.jv_libelle); setText(R.string.jv_connecteurs_aide); setPadding(0, dp(8), 0, 0) })
            addView(champ, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(12) })
            choix(this, r)
            principalBtn = Button(c, null, 0, D.style.jv_BoutonPrincipal).apply { setText(R.string.jv_connecteurs_creer); setOnClickListener { if (enModif != null) enregistrer() else creer() } }
            addView(principalBtn,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) })
            addView(message)
            addView(liste)
            addView(Button(c, null, 0, D.style.jv_BoutonSecondaire).apply { setText(R.string.jv_connecteurs_fermer); setOnClickListener { d.dismiss() } },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { gravity = Gravity.END; topMargin = dp(12) })
        }
        d.setContentView(ScrollView(c).apply { addView(android.widget.FrameLayout(c).apply { setPadding(dp(20), dp(20), dp(20), dp(20)); addView(boite) }) })
        d.setOnDismissListener { oublier() }
        d.window?.decorView?.viewTreeObserver?.addOnWindowFocusChangeListener { focus -> if (focus) viderSiNotre(false) }
        d.show()
        remplir()
        if (r == null) message.text = s(R.string.jv_connecteurs_refus, com.jarvis.jaiview.etat.EtatsJarvis.mots(c, "connecteurs_absent"))
    }

    /** Au nom de qui agit le connecteur, son persona, puis l'accès GitHub de chaque dépôt, compte par compte (aucun par défaut). */
    private fun choix(boite: LinearLayout, r: LigneConnecteur.Reglages?) {
        fun titre(id: Int) = TextView(c).apply { setTextAppearance(D.style.jv_etat); setText(id); setPadding(0, dp(16), 0, 0) }
        fun libelle(t: String) = TextView(c).apply { setTextAppearance(D.style.jv_libelle); text = t; setPadding(0, dp(4), 0, 0) }
        fun groupe(options: List<Pair<String, String>>, choisi: String, quand: (String) -> Unit) = RadioGroup(c).apply {
            orientation = if (options.size > 3) RadioGroup.VERTICAL else RadioGroup.HORIZONTAL
            var aCocher = View.NO_ID
            for ((valeur, texte) in options) {
                val b = RadioButton(c).apply { id = View.generateViewId(); text = texte; setTextColor(c.getColor(D.color.jv_texte)); minHeight = dp(48) }
                addView(b)
                if (valeur == choisi) aCocher = b.id
                b.setOnCheckedChangeListener { _, on -> if (on) quand(valeur) }
            }
            if (aCocher != View.NO_ID) check(aCocher)
            tag = options.map { it.first }
        }
        fun saisie(indice: String, lignes: Int, max: Int?) = EditText(c).apply {
            setBackgroundResource(D.drawable.jv_champ_chat); setTextColor(c.getColor(D.color.jv_texte)); minHeight = dp(48)
            hint = indice; setPadding(dp(14), dp(8), dp(14), dp(8))
            if (lignes > 1) { isSingleLine = false; minLines = lignes; gravity = Gravity.TOP or Gravity.START } else isSingleLine = true
            max?.let { filters = arrayOf(android.text.InputFilter.LengthFilter(it)) }
        }
        fun pleine() = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) }

        val membres = Connecteurs.membresExternes(c)
        membreChoisi = membres.firstOrNull()
        boite.addView(titre(R.string.jv_connecteurs_membre_titre))
        if (membres.isEmpty()) boite.addView(libelle(s(R.string.jv_connecteurs_membre_aucun)))
        else boite.addView(groupe(membres.map { it to it }, membreChoisi ?: "") { membreChoisi = it })

        boite.addView(titre(R.string.jv_connecteurs_persona_titre))
        boite.addView(libelle(s(R.string.jv_connecteurs_persona_aide)))
        persona = saisie(s(R.string.jv_connecteurs_persona_indice), 3, r?.personaMax)
        boite.addView(persona, pleine())

        val depots = r?.githubDepots.orEmpty()
        if (depots.isEmpty()) return
        boite.addView(titre(R.string.jv_connecteurs_github_titre))
        boite.addView(libelle(s(R.string.jv_connecteurs_comptes_aide)))
        val options = listOf("" to s(R.string.jv_connecteurs_github_aucun), LigneConnecteur.LECTURE to s(R.string.jv_connecteurs_github_lecture),
            LigneConnecteur.BRANCHES to s(R.string.jv_connecteurs_github_branches), LigneConnecteur.ECRITURE to s(R.string.jv_connecteurs_github_ecriture))
        for ((compte, duCompte) in depots.groupBy { LigneConnecteur.compteDe(it) }) {
            boite.addView(TextView(c).apply { setTextAppearance(D.style.jv_etat); text = compte; setPadding(0, dp(16), 0, 0) })
            for (qualifie in duCompte) {
                acces[qualifie] = ""
                val prefixes = saisie(s(R.string.jv_connecteurs_branches_indice), 1, null).apply { visibility = View.GONE }
                branches[qualifie] = prefixes
                boite.addView(TextView(c).apply { setTextAppearance(D.style.jv_texte_carte); text = LigneConnecteur.depotDe(qualifie); setPadding(0, dp(8), 0, 0) })
                val g = groupe(options, "") {
                    acces[qualifie] = it
                    prefixes.visibility = if (it == LigneConnecteur.BRANCHES) View.VISIBLE else View.GONE
                }
                cocher[qualifie] = { v -> val i = options.indexOfFirst { it.first == v }.coerceAtLeast(0); g.check(g.getChildAt(i).id) }
                boite.addView(g)
                boite.addView(prefixes, pleine())
            }
        }
    }

    /** Les préfixes tapés, séparés par des virgules ou des espaces, sans doublon ; vide = règle du site. */
    private fun prefixes(qualifie: String): List<String> =
        branches[qualifie]?.text?.toString().orEmpty().split(',', ' ', '\n').map { it.trim() }.filter { it.isNotEmpty() }.distinct()

    private fun droitTexte(d: String) = s(when (d) {
        LigneConnecteur.ECRITURE -> R.string.jv_connecteurs_github_ecriture
        LigneConnecteur.BRANCHES -> R.string.jv_connecteurs_github_branches
        else -> R.string.jv_connecteurs_github_lecture
    })
    private fun accesTexte(l: List<LigneConnecteur.Acces>) =
        if (l.isEmpty()) s(R.string.jv_connecteurs_github_aucun) else l.joinToString(", ") { a ->
            a.compte + "/" + a.depot + " (" + droitTexte(a.droit).lowercase() + (if (a.branches.isEmpty()) "" else " : " + a.branches.joinToString(" ")) + ")"
        }

    private fun remplir() {
        liste.removeAllViews()
        // Seuls les connecteurs actifs sont montrés : les révoqués restent dans la porte (refusés), pas à l'écran.
        val l = Connecteurs.liste(c).filter { it.actif }
        val court = Connecteurs.reglages(c)?.empreinteAffichee ?: 64
        if (l.isEmpty()) liste.addView(TextView(c).apply { setTextAppearance(D.style.jv_libelle); setText(R.string.jv_connecteurs_aucun); setPadding(0, dp(12), 0, 0) })
        for (x in l) {
            liste.addView(LinearLayout(c).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(10), 0, 0)
                addView(TextView(c).apply {
                    setTextAppearance(D.style.jv_texte_carte)
                    text = s(if (x.actif) R.string.jv_connecteurs_actif else R.string.jv_connecteurs_revoque, x.nom, x.empreinte.take(court)) +
                        (if (x.membre.isNotEmpty()) "\n" + s(R.string.jv_connecteurs_resume, x.membre, accesTexte(x.github)) else "")
                }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                if (x.actif) addView(Button(c, null, 0, D.style.jv_BoutonSecondaire).apply { setText(R.string.jv_connecteurs_modifier); setOnClickListener { preparerModif(x) } })
                if (x.actif) addView(Button(c, null, 0, D.style.jv_BoutonGrave).apply { setText(R.string.jv_connecteurs_revoquer); setOnClickListener { revoquer(x) } })
            })
        }
    }

    private fun creer() {
        val nom = champ.text.toString().trim()
        val r = Connecteurs.reglages(c) ?: return
        if (!com.jarvis.jaiview.porte.LigneConnecteur.nomValide(r, nom)) { champ.error = s(R.string.jv_connecteurs_nom_invalide, r.nomMax); return }
        val membre = membreChoisi ?: run { message.text = s(R.string.jv_connecteurs_refus, com.jarvis.jaiview.etat.EtatsJarvis.mots(c, "membre_sans_cle")); return }
        val gh = acces.filter { it.value.isNotEmpty() }.map { (qualifie, droit) ->
            LigneConnecteur.Acces(LigneConnecteur.compteDe(qualifie), LigneConnecteur.depotDe(qualifie), droit,
                if (droit == LigneConnecteur.BRANCHES) prefixes(qualifie) else emptyList())
        }
        val texte = persona.text.toString().trim()
        if (!LigneConnecteur.personaValide(r, texte)) { persona.error = s(R.string.jv_connecteurs_persona_invalide, r.personaMax); return }
        message.text = s(R.string.jv_connecteurs_en_cours)
        // Le pouce confirme AUSSI le membre, le persona et les accès : ils sont écrits dans la fenêtre de confirmation.
        val sous = s(R.string.jv_connecteurs_resume, membre, accesTexte(gh)) +
            (if (texte.isEmpty()) "" else "\n" + s(R.string.jv_connecteurs_persona_resume, texte)) + "\n" + s(R.string.jv_connecteurs_auth_sous)
        Connecteurs.creer(f, nom, membre, gh, texte, s(R.string.jv_connecteurs_auth_titre, nom), sous, ok = { res ->
            if (!d.isShowing) { res.adresse.fill('\u0000'); return@creer }
            champ.setText(""); persona.setText(""); message.text = ""   // les accès restent : un 2e connecteur pareil se crée vite
            remplir()
            montrerAdresse(res.adresse, r.pressePapiersS)
            // 3 déc. : le connecteur d'un Terminal part tout seul vers ce Terminal (rien à copier ni à taper).
            if (membre in Connecteurs.TERMINAUX) Connecteurs.envoyerAuTerminal(c, membre, res.adresse) { code ->
                if (d.isShowing) message.text = when (code) {
                    1 -> s(R.string.jv_connecteurs_terminal_ok, membre)
                    3 -> s(R.string.jv_connecteurs_terminal_debian, membre)
                    0 -> s(R.string.jv_connecteurs_terminal_absent, membre)
                    else -> s(R.string.jv_connecteurs_terminal_echec, membre, code)
                }
            }
        }, echec = { message.text = s(R.string.jv_connecteurs_refus, com.jarvis.jaiview.etat.EtatsJarvis.mots(c, it)) })
    }

    /** Pose les accès et le persona du connecteur dans le formulaire ; le bouton principal enregistre pour lui. */
    private fun preparerModif(x: Connecteurs.Fiche) {
        enModif = x
        champ.setText(x.nom); champ.isEnabled = false
        persona.setText(x.persona)
        for ((q, f) in cocher) {
            val a = x.github.firstOrNull { it.compte + "/" + it.depot == q }
            f(a?.droit ?: "")
            branches[q]?.setText(a?.branches?.joinToString(", ").orEmpty())
        }
        principalBtn.text = s(R.string.jv_connecteurs_enregistrer, x.nom)
        message.text = s(R.string.jv_connecteurs_modif_aide, x.nom)
    }

    private fun finModif() {
        enModif = null; champ.setText(""); champ.isEnabled = true; persona.setText("")
        principalBtn.setText(R.string.jv_connecteurs_creer)
    }

    private fun enregistrer() {
        val x = enModif ?: return
        val r = Connecteurs.reglages(c) ?: return
        val gh = acces.filter { it.value.isNotEmpty() }.map { (qualifie, droit) ->
            LigneConnecteur.Acces(LigneConnecteur.compteDe(qualifie), LigneConnecteur.depotDe(qualifie), droit,
                if (droit == LigneConnecteur.BRANCHES) prefixes(qualifie) else emptyList())
        }
        val texte = persona.text.toString().trim()
        if (!LigneConnecteur.personaValide(r, texte)) { persona.error = s(R.string.jv_connecteurs_persona_invalide, r.personaMax); return }
        message.text = s(R.string.jv_connecteurs_en_cours)
        // Un seul enregistrement à la fois : deux lignes en vol pourraient être rangées dans le désordre.
        principalBtn.isEnabled = false
        val sous = s(R.string.jv_connecteurs_resume, x.membre, accesTexte(gh)) +
            (if (texte.isEmpty()) "" else "\n" + s(R.string.jv_connecteurs_persona_resume, texte))
        Connecteurs.modifier(f, x, gh, texte, s(R.string.jv_connecteurs_modif_titre, x.nom), sous, ok = {
            principalBtn.isEnabled = true
            if (d.isShowing) { finModif(); message.text = s(R.string.jv_connecteurs_modif_ok, x.nom); remplir() }
        }, echec = { principalBtn.isEnabled = true; if (d.isShowing) message.text = s(R.string.jv_connecteurs_refus, com.jarvis.jaiview.etat.EtatsJarvis.mots(c, it)) })
    }

    private fun revoquer(x: Connecteurs.Fiche) {
        Connecteurs.revoquer(f, x, s(R.string.jv_connecteurs_rev_titre, x.nom), s(R.string.jv_connecteurs_rev_sous), ok = {
            if (enModif?.empreinte == x.empreinte) finModif()
            if (d.isShowing) { message.text = s(R.string.jv_connecteurs_revoque_ok, x.nom); remplir() }
        }, echec = { if (d.isShowing) message.text = s(R.string.jv_connecteurs_refus, com.jarvis.jaiview.etat.EtatsJarvis.mots(c, it)) })
    }

    /** L'adresse, une seule fois, dans cette fenêtre sécurisée ; Copier = presse-papiers sensible, vidé après le délai. */
    private fun montrerAdresse(a: CharArray, delaiS: Int) {
        adresse?.fill('\u0000'); adresse = a
        liste.addView(LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL; setPadding(0, dp(16), 0, 0)
            addView(TextView(c).apply { setTextAppearance(D.style.jv_etat); setText(R.string.jv_connecteurs_url_titre) })
            addView(TextView(c).apply {
                setTextAppearance(D.style.jv_valeur); typeface = android.graphics.Typeface.MONOSPACE; setText(a, 0, a.size)
                setPadding(0, dp(8), 0, 0); setTextIsSelectable(false); isSaveEnabled = false
            })
            addView(TextView(c).apply { setTextAppearance(D.style.jv_libelle); setText(R.string.jv_connecteurs_url_aide); setPadding(0, dp(8), 0, 0) })
            addView(Button(c, null, 0, D.style.jv_BoutonPrincipal).apply {
                setText(R.string.jv_connecteurs_copier)
                setOnClickListener { copier(delaiS); message.text = s(R.string.jv_connecteurs_copie, delaiS) }
            })
        }, 0)
    }

    private fun presse() = c.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager

    private fun copier(delaiS: Int) {
        val a = adresse ?: return
        val clip = ClipData.newPlainText(etiquette, String(a))
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU)
            clip.description.extras = PersistableBundle().apply { putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true) }
        presse().setPrimaryClip(clip)
        copiee = true
        echeance = android.os.SystemClock.elapsedRealtime() + delaiS * 1000L
        principal.postDelayed({ viderSiNotre(false) }, delaiS * 1000L)
    }

    /**
     * Vide le presse-papiers seulement s'il contient encore NOTRE adresse (étiquette unique de cette fenêtre).
     * Android 10+ interdit de lire/vider le presse-papiers quand Jarvis n'est pas devant (Erick colle dans claude.ai) :
     * l'effacement n'est alors pas compté comme fait ; il est refait au retour dans la fenêtre (focus) et à la fermeture.
     */
    private fun viderSiNotre(force: Boolean) {
        if (!copiee) return
        if (!force && android.os.SystemClock.elapsedRealtime() < echeance) return
        try {
            val p = presse()
            val desc = p.primaryClipDescription
            if (desc == null && !force && this.d.window?.decorView?.hasWindowFocus() != true) return   // Jarvis pas devant : on réessaiera
            if (desc?.label?.toString() == etiquette) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) p.clearPrimaryClip()
                else p.setPrimaryClip(ClipData.newPlainText("", ""))
            }
            copiee = false
        } catch (_: Exception) {}
    }

    private fun oublier() {
        viderSiNotre(true)
        principal.removeCallbacksAndMessages(null)
        adresse?.fill('\u0000'); adresse = null
        f.activity?.window?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        if (f.isAdded) try { liste.removeAllViews() } catch (_: Exception) {}
    }
}
