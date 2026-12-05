package com.jarvis.nav.jaiview

import android.app.Application
import com.jaivu.design.commun.CadreJaivu

/** Cadre commun (apparence partagée, langue, texte adaptatif) posé avant le premier écran. */
class JaiViewApp : Application() {
    override fun onCreate() {
        super.onCreate()
        CadreJaivu.installer(this, BuildConfig.PERMISSION_FAMILLE, null)
    }
}
