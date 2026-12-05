// FICHIER GÉNÉRÉ par app/build.gradle.kts depuis hebergement.properties — ne pas modifier.
package com.jaivu.aiv.coeur

/** Hôtes de la porte, choisis au build (voir hebergement.properties). */
internal object HebergementGenere {
    val HOTES: Set<String> = setOf("127.0.0.1")
    const val PORT: Int = 8443
    /** SHA-256 du certificat (DER) accepté, vide = confiance système + nom d'hôte. */
    const val EPINGLE_SHA256: String = "b038c49bf9b641f8b5e1f4f38f8e5d7ea350438dc6e7c358134d112f71e9ece7"
}
