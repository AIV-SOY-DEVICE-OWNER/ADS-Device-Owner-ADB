package com.jarvis.jaiview.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.util.AttributeSet
import android.view.View

/**
 * Onde sonore de la dictée (maquette « Jaivu — dictée en cours ») : des barres arrondies qui
 * bougent avec la voix, de droite à gauche. Quand on se tait, elles restent en petits points :
 * le micro écoute toujours.
 */
class OndeSonore @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {
    private val crayon = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }
    private val niveaux = ArrayDeque<Float>()
    private val d = resources.displayMetrics.density
    var couleur: Int
        get() = crayon.color
        set(v) { crayon.color = v; invalidate() }

    /** Nouveau volume (dB du reconnaisseur, environ -2 à 10). */
    fun pousser(db: Float) {
        val n = ((db + 2f) / 12f).coerceIn(0f, 1f)
        // Deux barres par mesure (la 1re à mi-chemin) : l'onde défile deux fois plus vite, sans à-coups.
        val avant = niveaux.lastOrNull() ?: n
        niveaux.addLast((avant + n) / 2f); niveaux.addLast(n)
        val max = (width / (PAS * d)).toInt().coerceAtLeast(8)
        while (niveaux.size > max) niveaux.removeFirst()
        invalidate()
    }

    fun vider() { niveaux.clear(); invalidate() }

    private companion object { const val PAS = 4.5f }

    override fun onDraw(c: Canvas) {
        val pas = PAS * d
        crayon.strokeWidth = 2.5f * d
        val milieu = height / 2f
        val max = (width / pas).toInt()
        val liste = niveaux.toList()
        for (i in 0 until max) {
            val n = liste.getOrNull(liste.size - max + i) ?: 0f
            val h = (n * (height - 4 * d)).coerceAtLeast(0.5f * d)
            val x = i * pas + pas / 2
            c.drawLine(x, milieu - h / 2, x, milieu + h / 2, crayon)
        }
    }
}
