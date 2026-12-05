package com.jarvis.jaiview.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import android.view.animation.LinearInterpolator
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin

/**
 * L'anneau de réflexion autour du J (maquettes Jaivu-reflexion-*).
 *   - Réflexion en cours : l'anneau orange tourne et bascule, boucle d'environ 1 s.
 *   - Fin : il s'arrête à plat, c'est le logo.
 *   - « Supprimer les animations » activé dans Android : l'anneau reste immobile.
 * Tracés repris du dessin 512 × 512 de la maquette. Couleurs comme la maquette : J = texte,
 * point = info (changent avec sombre/clair), anneau = orange du logo (fixe).
 */
class AnneauReflexion @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : View(context, attrs) {

    private val glyphe = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 44f
        strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
        color = context.getColor(com.jaivu.design.R.color.jv_texte)
    }
    private val point = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = context.getColor(com.jaivu.design.R.color.jv_info)
    }
    private val anneau = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 34f
        color = context.getColor(com.jaivu.design.R.color.jv_icone_anneau)
    }
    private val j = Path().apply {
        moveTo(304f, 166f); lineTo(304f, 290f)
        arcTo(RectF(204f, 240f, 304f, 340f), 0f, 180f)
    }
    private val ovale = RectF()
    private var phase = 0f
    private var animateur: ValueAnimator? = null

    fun reflechir() {
        if (animateur != null) return
        if (!ValueAnimator.areAnimatorsEnabled()) { phase = 0f; invalidate(); return }
        animateur = ValueAnimator.ofFloat(0f, 3f).apply {
            duration = 3000L; repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener { phase = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    fun arreter() {
        animateur?.cancel(); animateur = null
        phase = 0f; invalidate()
    }

    override fun onDetachedFromWindow() { arreter(); super.onDetachedFromWindow() }

    override fun onDraw(canvas: Canvas) {
        val s = minOf(width, height) / 512f
        canvas.save()
        canvas.translate((width - 512f * s) / 2f, (height - 512f * s) / 2f)
        canvas.scale(s, s)
        canvas.drawPath(j, glyphe)
        canvas.drawCircle(212f, 182f, 26f, point)
        // Bascule : 0° → 70° → 0° par boucle d'1 s ; rotation lente pendant la réflexion.
        val t = phase % 1f
        val bascule = 70.0 * sin(PI * t).pow(1.5)
        val ry = (200.0 * cos(bascule * PI / 180.0)).toFloat()
        ovale.set(56f, 256f - ry, 456f, 256f + ry)
        canvas.rotate(-25f + 120f * phase, 256f, 256f)
        canvas.drawOval(ovale, anneau)
        canvas.restore()
    }
}
