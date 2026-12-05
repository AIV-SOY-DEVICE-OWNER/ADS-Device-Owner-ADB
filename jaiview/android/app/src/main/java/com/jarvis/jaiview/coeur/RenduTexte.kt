package com.jarvis.jaiview.coeur

import android.content.Context
import android.graphics.Typeface
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.RelativeSizeSpan
import android.text.style.StyleSpan
import android.text.style.TypefaceSpan
import com.jarvis.jaiview.R

/**
 * Rendu maison d'un petit sous-ensemble de Markdown dans les bulles (0.15.0, n° 368) :
 * « # / ## / ### titre », « **gras** », « - » ou « * » en tête de ligne (puce), « 1. » (gardé tel quel),
 * `code` et blocs ``` (police à chasse fixe). Tout le reste est du texte brut : aucune balise, aucun lien
 * ni image n'est interprété. Les tailles viennent de res/values/jv_rendu_texte.xml.
 */
object RenduTexte {
    private val TITRE = Regex("^(#{1,6})\\s+(.*)$")
    private val PUCE = Regex("^(\\s*)[-*+]\\s+(.*)$")
    private val GRAS = Regex("\\*\\*(.+?)\\*\\*|__(.+?)__")
    private val CODE = Regex("`([^`\n]+)`")
    private const val LIGNE_MAX = 20000

    fun rendre(ctx: Context, brut: String): CharSequence {
        val r = ctx.resources
        val tailles = intArrayOf(r.getInteger(R.integer.jv_md_titre1_pct), r.getInteger(R.integer.jv_md_titre2_pct), r.getInteger(R.integer.jv_md_titre3_pct))
        val puce = ctx.getString(R.string.jv_md_puce)
        val sb = SpannableStringBuilder()
        var dansCode = false
        val lignes = brut.split('\n')
        lignes.forEachIndexed { i, l0 ->
            val l = if (l0.length > LIGNE_MAX) l0.take(LIGNE_MAX) else l0
            val finLigne = if (i < lignes.size - 1) "\n" else ""
            if (l.trimStart().startsWith("```")) { dansCode = !dansCode; return@forEachIndexed }
            if (dansCode) {
                val d = sb.length; sb.append(l).append(finLigne)
                sb.setSpan(TypefaceSpan("monospace"), d, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                return@forEachIndexed
            }
            val t = TITRE.matchEntire(l)
            if (t != null) {
                val d = sb.length
                enLigne(sb, t.groupValues[2].trimEnd().trimEnd('#').trimEnd())
                val niveau = t.groupValues[1].length
                sb.setSpan(StyleSpan(Typeface.BOLD), d, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                sb.setSpan(RelativeSizeSpan(tailles[minOf(niveau, 3) - 1] / 100f), d, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                sb.append(finLigne)
                return@forEachIndexed
            }
            val p = PUCE.matchEntire(l)
            if (p != null && !l.trimStart().startsWith("**")) {
                sb.append(p.groupValues[1]).append(puce); enLigne(sb, p.groupValues[2]); sb.append(finLigne)
                return@forEachIndexed
            }
            enLigne(sb, l); sb.append(finLigne)
        }
        return sb
    }

    /** Gras et code dans une ligne ; les signes sont retirés, le texte reste. */
    private fun enLigne(sb: SpannableStringBuilder, l: String) {
        var i = 0
        while (i < l.length) {
            val g = GRAS.find(l, i); val c = CODE.find(l, i)
            val m = listOfNotNull(g, c).minByOrNull { it.range.first }
            if (m == null) { sb.append(l, i, l.length); return }
            sb.append(l, i, m.range.first)
            val d = sb.length
            if (m === g) {
                sb.append(m.groupValues[1].ifEmpty { m.groupValues[2] })
                sb.setSpan(StyleSpan(Typeface.BOLD), d, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            } else {
                sb.append(m.groupValues[1])
                sb.setSpan(TypefaceSpan("monospace"), d, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            i = m.range.last + 1
        }
    }

    /** Réflexion découpée en étapes lisibles : un paragraphe (séparé par une ligne vide) = une étape. */
    fun etapesReflexion(ctx: Context, reflexion: String): List<String> {
        val max = ctx.resources.getInteger(R.integer.jv_reflexion_etapes_max)
        val parts = reflexion.split(Regex("\n\\s*\n")).map { it.trim() }.filter { it.isNotEmpty() }
        if (parts.size <= max) return parts
        return parts.take(max - 1) + parts.drop(max - 1).joinToString("\n\n")
    }
}
