package com.jarvis.jaiview

import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ScrollView
import android.widget.TextView
import androidx.fragment.app.Fragment
import com.jarvis.jaiview.donnees.Config

/**
 * JV2 (manifeste Jarvis/Jaivu v1.2) : le terminal de Claude Code EN DIRECT dans Jarvis, en lecture seulement.
 * Le texte vient du Terminal (fournisseur « <paquet>.ecran », permission FAMILLE + même signature), relu chaque
 * seconde tant que l'écran est visible. Rien n'est gardé ni envoyé : l'écran montre, c'est tout.
 * Série jarvis seulement (config.json ne nomme pas de Terminal chez les clients).
 */
class TerminalDirectFragment : Fragment() {
    private val principal = Handler(Looper.getMainLooper())
    @Volatile private var visible = false
    private var dernier = ""

    private val tic = object : Runnable {
        override fun run() {
            if (!visible) return
            val c = context?.applicationContext ?: return
            Thread {
                val r = lire(c)
                principal.post { if (visible) { afficher(r); principal.postDelayed(this, PERIODE_MS) } }
            }.start()
        }
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View =
        inflater.inflate(R.layout.fragment_terminal, container, false)

    override fun onViewCreated(vue: View, savedInstanceState: Bundle?) {
        vue.findViewById<TextView>(R.id.terminal_etat).setText(R.string.jv_direct_titre)
        vue.findViewById<TextView>(R.id.terminal_aide).setText(R.string.jv_direct_aide)
        vue.findViewById<TextView>(R.id.terminal_texte).setText(R.string.jv_direct_lecture)
    }

    override fun onStart() { super.onStart(); visible = true; principal.post(tic) }
    override fun onStop() { visible = false; principal.removeCallbacks(tic); super.onStop() }

    private class Releve(val etat: String?, val texte: String)

    /** Une lecture du Terminal ; etat null = Terminal absent, pas signé par la même clé, ou permission refusée. */
    private fun lire(c: android.content.Context): Releve {
        for (p in Config.de(c).paquetsTerminal) {
            val memeCle = try { c.packageManager.checkSignatures(c.packageName, p) == android.content.pm.PackageManager.SIGNATURE_MATCH } catch (_: Exception) { false }
            if (!memeCle) continue
            try {
                c.contentResolver.query(Uri.parse("content://$p.ecran"), null, null, null, null)?.use { cur ->
                    if (cur.moveToFirst()) {
                        val e = cur.getString(cur.getColumnIndexOrThrow("etat"))
                        val t = cur.getString(cur.getColumnIndexOrThrow("texte")).orEmpty()
                        return Releve(e, t)
                    }
                }
            } catch (_: Exception) { }
        }
        return Releve(null, "")
    }

    private fun afficher(r: Releve) {
        val v = view ?: return
        val etat = v.findViewById<TextView>(R.id.terminal_etat)
        val texte = v.findViewById<TextView>(R.id.terminal_texte)
        val defile = v.findViewById<ScrollView>(R.id.terminal_defile)
        etat.setText(when (r.etat) {
            null -> R.string.jv_direct_absent
            "active" -> R.string.jv_direct_actif
            "finie" -> R.string.jv_direct_finie
            else -> R.string.jv_direct_aucune
        })
        val t = if (r.etat == null || r.texte.isEmpty()) getString(if (r.etat == null) R.string.jv_direct_absent_aide else R.string.jv_direct_vide) else r.texte
        if (t == dernier) return
        // On suit le bas seulement si l'utilisateur y était déjà (il peut remonter lire sans être ramené en bas).
        val enBas = defile.getChildAt(0)?.let { defile.scrollY + defile.height >= it.height - 48 } ?: true
        dernier = t
        texte.text = t
        if (enBas) defile.post { defile.fullScroll(View.FOCUS_DOWN) }
    }

    companion object { private const val PERIODE_MS = 1000L }
}
