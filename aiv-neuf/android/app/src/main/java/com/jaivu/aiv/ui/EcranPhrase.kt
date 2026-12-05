// EcranPhrase.kt — l'écran des 24 mots (lot 3 du moteur, 26 nov. 2026 ; plan partie 5 §1).
//
// CE QUE FAIT L'ÉCRAN
//   1. avertissement « qui perd les 24 mots perd tout » ;
//   2. 256 bits tirés du générateur sûr → 24 mots montrés UNE fois ;
//   3. vérification : quelques mots redemandés au hasard, par BOUTONS de choix ;
//   4. seulement après : graine → trois clés → Keystore, puis tout est remis à zéro en mémoire.
// Tant que l'étape 3 n'est pas réussie, RIEN n'est créé : quitter l'écran jette la phrase, et la
// prochaine ouverture en tire une autre.
//
// RÈGLES TENUES ICI (décisions d'Erick)
//   * FLAG_SECURE posé AVANT d'afficher quoi que ce soit : pas de capture, pas d'aperçu dans les
//     apps récentes. Limite connue : FLAG_SECURE ne bloque PAS un service d'accessibilité ; l'écran
//     se marque donc aussi « sensible » sur Android 14+ (`accessibilityDataSensitive`) [à vérifier
//     sur le téléphone].
//   * Jamais journalisé : ce fichier n'importe pas `android.util.Log` et n'écrit aucun événement.
//   * Presse-papiers jamais utilisé : aucun `ClipboardManager` ; le texte n'est pas sélectionnable.
//   * Aucun champ de saisie : le clavier (et son apprentissage des mots) ne voit jamais la phrase.
//   * Pas de WebView. Rien dans l'état sauvegardé de l'activité. Rien sur disque.
//   * La phrase n'existe que comme tableau d'indices, effacé à la sortie.
//
// CE QUI N'EST PAS FAIT ICI
//   Lot 7 (clics) : les boutons de choix portent un mot comme texte. Le service d'accessibilité
//   d'AIV ne lit rien aujourd'hui ; quand il lira les libellés cliqués, il devra ignorer cet écran.
//   Personne n'ouvre encore cet écran (aucun lien depuis l'écran principal ni au premier
//   lancement), et les identifiants existants ne passent pas encore sur K_ident. C'est le
//   branchement, à décider avec Erick avant la construction A.
//
// JAMAIS COMPILÉ NI EXÉCUTÉ (consigne du 26 nov.).
// Sources :
//   https://developer.android.com/reference/android/view/WindowManager.LayoutParams#FLAG_SECURE
//   https://developer.android.com/reference/android/view/View#setAccessibilityDataSensitive(int)
//   https://developer.android.com/reference/android/app/Activity#setRecentsScreenshotEnabled(boolean)
package com.jaivu.aiv.ui

import android.app.Activity
import android.content.Context
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.jaivu.aiv.R
import com.jaivu.aiv.coeur.Bip39
import com.jaivu.aiv.coeur.BornesIdent
import com.jaivu.aiv.coeur.ClesPhrase
import com.jaivu.aiv.coeur.ContratIdent
import com.jaivu.aiv.coeur.LecteurBornesIdent
import com.jaivu.aiv.coeur.ListeBip39
import com.jaivu.aiv.crypto.ClesPhraseKeystore
import java.security.SecureRandom
import java.text.Normalizer

class EcranPhrase : AppCompatActivity() {

    private enum class Etape { AVERTISSEMENT, MOTS, VERIFICATION, FIN }

    private val hasard = SecureRandom()
    private var bornes: BornesIdent? = null
    private var liste: ListeBip39? = null

    /** La phrase : 24 indices dans la liste. Jamais une String, jamais sauvegardée. */
    private var indices: IntArray? = null
    private var etape = Etape.AVERTISSEMENT
    private var positions = IntArray(0)
    private var question = 0
    private var compteCree = false

    private lateinit var texte: TextView
    private lateinit var zone: LinearLayout
    private lateinit var message: TextView
    private lateinit var bouton: Button
    private lateinit var fermer: Button

    // Taille du texte commune JAIVU (comme les autres écrans d'AIV).
    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(com.jaivu.design.commun.Apparence.contexte(base))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        // `null` : aucun état d'une vie précédente n'est repris.
        super.onCreate(null)
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) setRecentsScreenshotEnabled(false)
        setContentView(R.layout.ecran_phrase)
        val racine = findViewById<View>(R.id.phrase_racine)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            racine.setAccessibilityDataSensitive(View.ACCESSIBILITY_DATA_SENSITIVE_YES)
        }
        texte = findViewById(R.id.phrase_texte)
        zone = findViewById(R.id.phrase_zone)
        message = findViewById(R.id.phrase_message)
        bouton = findViewById(R.id.phrase_bouton)
        fermer = findViewById(R.id.phrase_fermer)
        fermer.setOnClickListener { quitter() }

        val b = lireBornes()
        val l = if (b == null) null else chargerListe(b)
        if (b == null || l == null) {
            finir(R.string.phrase_indisponible)
            return
        }
        if (!ClesPhraseKeystore.lisible()) {
            finir(R.string.phrase_indisponible)
            return
        }
        if (ClesPhraseKeystore.entamees()) {
            finir(R.string.phrase_deja)
            return
        }
        bornes = b
        liste = l
        val entropie = ByteArray(ContratIdent.ENTROPIE_OCTETS)
        hasard.nextBytes(entropie)
        indices = try {
            Bip39.indicesDepuisEntropie(entropie)
        } catch (erreur: Exception) {
            null
        } finally {
            entropie.fill(0)
        }
        if (indices == null) {
            finir(R.string.phrase_indisponible)
            return
        }
        montrerAvertissement()
    }

    private fun lireBornes(): BornesIdent? = try {
        LecteurBornesIdent.lire(assets.open(FICHIER_CONFIG).use { it.readBytes() }.toString(Charsets.UTF_8))
    } catch (erreur: Exception) {
        null
    }

    private fun chargerListe(b: BornesIdent): ListeBip39? = try {
        val chemin = b.liste(b.langueDefaut)
        if (chemin == null) null else ListeBip39.charger(b.langueDefaut, assets.open(chemin).use { it.readBytes() })
    } catch (erreur: Exception) {
        null
    }

    private fun montrerAvertissement() {
        etape = Etape.AVERTISSEMENT
        zone.removeAllViews()
        texte.setText(R.string.phrase_avertissement)
        bouton.visibility = View.VISIBLE
        bouton.setText(R.string.phrase_bouton_montrer)
        bouton.setOnClickListener { montrerMots() }
    }

    private fun montrerMots() {
        val ind = indices ?: return
        val l = liste ?: return
        etape = Etape.MOTS
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        zone.removeAllViews()
        texte.setText(R.string.phrase_consigne_mots)
        for (k in ind.indices) {
            val ligne = layoutInflater.inflate(R.layout.ligne_phrase_mot, zone, false) as TextView
            // La liste est rangée en NFKD (accents détachés) : NFC pour l'affichage seulement.
            ligne.text = getString(R.string.phrase_mot_ligne, k + 1, Normalizer.normalize(l.mot(ind[k]), Normalizer.Form.NFC))
            zone.addView(ligne)
        }
        bouton.visibility = View.VISIBLE
        bouton.setText(R.string.phrase_bouton_ecrits)
        bouton.setOnClickListener { commencerVerification() }
    }

    private fun commencerVerification() {
        val ind = indices ?: return
        val b = bornes ?: return
        // Positions distinctes, tirées au hasard (mélange de Fisher-Yates sur 0..23).
        val ordre = IntArray(ind.size) { it }
        for (i in ordre.size - 1 downTo 1) {
            val j = hasard.nextInt(i + 1)
            val t = ordre[i]
            ordre[i] = ordre[j]
            ordre[j] = t
        }
        val combien = if (b.motsRedemandes < ordre.size) b.motsRedemandes else ordre.size
        positions = ordre.copyOf(combien)
        question = 0
        message.visibility = View.GONE
        montrerQuestion()
    }

    private fun montrerQuestion() {
        val ind = indices ?: return
        val l = liste ?: return
        val b = bornes ?: return
        etape = Etape.VERIFICATION
        zone.removeAllViews()
        bouton.visibility = View.GONE
        val position = positions[question]
        val bon = ind[position]
        texte.text = getString(R.string.phrase_question, question + 1, positions.size, position + 1)
        // Le bon mot + d'autres mots de la liste, tous différents, dans un ordre au hasard.
        val choix = ArrayList<Int>(b.choixParMot)
        choix.add(bon)
        while (choix.size < b.choixParMot) {
            val autre = hasard.nextInt(ContratIdent.MOTS_LISTE)
            if (!choix.contains(autre)) choix.add(autre)
        }
        for (i in choix.size - 1 downTo 1) {
            val j = hasard.nextInt(i + 1)
            val t = choix[i]
            choix[i] = choix[j]
            choix[j] = t
        }
        for (indice in choix) {
            val b2 = layoutInflater.inflate(R.layout.bouton_phrase_choix, zone, false) as Button
            b2.text = Normalizer.normalize(l.mot(indice), Normalizer.Form.NFC)
            b2.setOnClickListener { repondre(indice == bon) }
            zone.addView(b2)
        }
    }

    private fun repondre(juste: Boolean) {
        if (etape != Etape.VERIFICATION) return
        if (!juste) {
            // Mauvais mot : on remontre les 24 mots, et la vérification repart de zéro.
            message.setText(R.string.phrase_erreur_mot)
            message.visibility = View.VISIBLE
            montrerMots()
            return
        }
        question += 1
        if (question < positions.size) montrerQuestion() else creerCompte()
    }

    private fun creerCompte() {
        val ind = indices
        val l = liste
        var graine: ByteArray? = null
        var cles: ClesPhrase? = null
        val ok = try {
            if (ind == null || l == null) {
                false
            } else {
                val g = Bip39.graine(ind, l)
                graine = g
                val c = ClesPhrase.depuisGraine(g)
                cles = c
                ClesPhraseKeystore.importer(c)
            }
        } catch (erreur: Exception) {
            false
        } finally {
            graine?.fill(0)
            cles?.effacer()
        }
        compteCree = ok
        finir(if (ok) R.string.phrase_fait else R.string.phrase_echec_cles)
    }

    /** Dernier état de l'écran : plus de phrase en mémoire, un texte, le bouton Fermer. */
    private fun finir(texteId: Int) {
        effacer()
        etape = Etape.FIN
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        zone.removeAllViews()
        message.visibility = View.GONE
        bouton.visibility = View.GONE
        texte.setText(texteId)
        setResult(if (compteCree) Activity.RESULT_OK else Activity.RESULT_CANCELED)
    }

    private fun quitter() {
        finish()
    }

    private fun effacer() {
        indices?.fill(0)
        indices = null
        positions.fill(0)
        positions = IntArray(0)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        // Rien de cet écran ne doit survivre dans l'état sauvegardé par Android.
        outState.clear()
    }

    override fun onDestroy() {
        effacer()
        if (::zone.isInitialized) zone.removeAllViews()
        super.onDestroy()
    }

    private companion object {
        const val FICHIER_CONFIG = "config.json"
    }
}
