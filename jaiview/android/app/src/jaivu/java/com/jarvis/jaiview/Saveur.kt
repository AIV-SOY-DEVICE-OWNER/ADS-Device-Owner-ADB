package com.jarvis.jaiview

import android.app.Application
import android.content.Context

/** 3.1 (54) : série jaivu, pas de ligne vers apigateway : rien au lancement, voyant « sans objet ». */
object Saveur {
    @Suppress("UNUSED_PARAMETER") fun auLancement(app: Application) { }
    @Suppress("UNUSED_PARAMETER") fun motifLigne(c: Context): String = "non_demandee"
    /** JV15 : série jaivu, pas encore de ligne (claude-termux la branche). */
    @Suppress("UNUSED_PARAMETER") fun demarrerLigne(c: Context) { }
}
