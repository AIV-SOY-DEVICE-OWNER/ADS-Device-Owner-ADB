package com.jarvis.jaiview

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ScrollView
import android.widget.TextView
import androidx.fragment.app.Fragment
import com.jarvis.jaiview.coeur.JournalTerminal
import com.jarvis.jaiview.donnees.Config

/**
 * Terminal d'un poste (version d'Erick seulement, jamais dans Jaivu). Montre les commandes
 * faites avec ce poste — envois signés, décisions de la porte, relèves, réponses vérifiées,
 * réglages, session — et les GARDE (fichier par poste). Se met à jour en direct.
 * Le raisonnement interne du poste viendra quand le serveur le publiera.
 */
class TerminalFragment : Fragment() {
    private var poste = ""
    private val maj: () -> Unit = { afficher() }
    private val horloge = android.os.Handler(android.os.Looper.getMainLooper())
    /** L'attente en cours s'affiche en UNE ligne vivante, avec chronomètre (pas des lignes répétées). */
    private val tic = object : Runnable {
        override fun run() = afficher()  // afficher() reprogramme le tic tant que l'attente dure
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View =
        inflater.inflate(R.layout.fragment_terminal, container, false)

    override fun onViewCreated(vue: View, savedInstanceState: Bundle?) {
        poste = requireArguments().getString(ARG_POSTE).orEmpty()
        val nom = Config.de(requireContext()).poste(poste)?.nom ?: poste
        vue.findViewById<TextView>(R.id.terminal_etat).text = getString(R.string.jv_terminal_titre)
        vue.findViewById<TextView>(R.id.terminal_aide).text = getString(R.string.jv_terminal_aide, nom)
        afficher()
    }

    override fun onStart() { super.onStart(); JournalTerminal.abonner(poste, maj); afficher() }
    override fun onStop() { JournalTerminal.desabonner(poste, maj); horloge.removeCallbacks(tic); super.onStop() }

    private fun afficher() {
        val v = view ?: return
        val depuis = JournalTerminal.attenteDepuis(poste)
        val nom = Config.de(requireContext()).poste(poste)?.nom ?: poste
        val vivante = depuis?.let { getString(R.string.jv_terminal_attente, nom, ((System.currentTimeMillis() - it) / 1000).toInt().coerceAtLeast(0)) }
        val texte = JournalTerminal.lire(poste) + (vivante?.let { it + "\n" } ?: "")
        v.findViewById<TextView>(R.id.terminal_texte).text = texte.ifEmpty { getString(R.string.jv_terminal_vide) }
        horloge.removeCallbacks(tic)
        if (depuis != null) horloge.postDelayed(tic, 1000L)
        v.findViewById<ScrollView>(R.id.terminal_defile).post { v.findViewById<ScrollView>(R.id.terminal_defile)?.fullScroll(View.FOCUS_DOWN) }
    }

    companion object {
        const val ARG_POSTE = "poste"
        fun pour(poste: String) = TerminalFragment().apply { arguments = Bundle().apply { putString(ARG_POSTE, poste) } }
    }
}
