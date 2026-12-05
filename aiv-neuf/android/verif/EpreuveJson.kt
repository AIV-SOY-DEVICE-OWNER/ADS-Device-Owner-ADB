// EpreuveJson.kt — le lecteur/écrivain JSON : ce qu'il accepte, ce qu'il refuse.
//
// Ces épreuves existent parce que le JSON est la seule chose qui traverse TOUTE la
// chaîne : configuration, journal, corps d'envoi, accusé. Un défaut ici est un défaut
// partout. Et un analyseur trop permissif est un vecteur : 10 000 niveaux
// d'imbrication, c'est une pile saturée.
package com.jaivu.aiv.verif

import com.jaivu.aiv.coeur.Json
import com.jaivu.aiv.coeur.ObjetJson
import com.jaivu.aiv.coeur.ValeurJson

/** Épreuves du lecteur/écrivain JSON. */
object EpreuveJson {

    @JvmStatic
    fun main(args: Array<String>) {
        val h = Harnais("JSON — lecture, écriture, refus")

        // ── lecture nominale ────────────────────────────────────────────────
        val objet = Json.analyserObjet("""{"a":1,"b":"x","c":true,"d":null,"e":[1,2]}""")
        h.nonNul("objet simple", objet)
        if (objet != null) {
            h.egal("entier", 1L, objet.entier("a"))
            h.egal("chaîne", "x", objet.texte("b"))
            h.egal("booléen", true, objet.booleen("c"))
            h.egal("liste", 2, objet.liste("e")?.size)
            h.egal("listeEntiers", listOf(1L, 2L), objet.listeEntiers("e"))
            h.egal("champ absent → null", null, objet.entier("zzz"))
            h.egal("mauvais type → null", null, objet.entier("b"))
            h.verifier("contient", objet.contient("a") && !objet.contient("zzz"))
        }

        // ── refus ───────────────────────────────────────────────────────────
        h.nul("texte null", Json.analyser(null))
        h.nul("texte vide", Json.analyser(""))
        h.nul("JSON cassé", Json.analyser("{a:1}"))
        h.nul("accolade non fermée", Json.analyser("{\"a\":1"))
        h.nul("virgule finale", Json.analyser("{\"a\":1,}"))
        h.nul("clé en double", Json.analyser("{\"a\":1,\"a\":2}"))
        h.nul("traîne après la racine", Json.analyser("{} {}"))
        h.nul("caractère de contrôle en chaîne", Json.analyser("{\"a\":\"x\u0001y\"}"))
        h.nul("nombre NaN", Json.analyser("{\"a\":NaN}"))
        h.nul("nombre infini", Json.analyser("{\"a\":Infinity}"))
        h.nul("tableau trop long", Json.analyser((1..5000).joinToString(",", "[", "]")))

        // ── profondeur ──────────────────────────────────────────────────────
        val profond = "{\"a\":" .repeat(Json.PROFONDEUR_MAX + 2) + "1" + "}".repeat(Json.PROFONDEUR_MAX + 2)
        h.nul("imbrication au-delà de la borne", Json.analyser(profond))
        val acceptable = "{\"a\":".repeat(20) + "1" + "}".repeat(20)
        h.nonNul("imbrication sous la borne", Json.analyser(acceptable))

        // ── échappements ────────────────────────────────────────────────────
        val echappe = Json.analyserObjet("""{"a":"x\ny\tz\"q\\r\u00e9"}""")
        h.egal("échappements", "x\ny\tz\"q\\ré", echappe?.texte("a"))

        // ── écriture ────────────────────────────────────────────────────────
        val ecrit = Json.ecrire(
            ValeurJson.Objet(
                linkedMapOf(
                    "n" to ValeurJson.Nombre(42.0),
                    "s" to ValeurJson.Texte("a\"b\\c\nd"),
                    "b" to ValeurJson.Booleen(false),
                    "z" to ValeurJson.Nul,
                    "l" to ValeurJson.Liste(listOf(ValeurJson.Nombre(1.0)))
                )
            )
        )
        val relu = Json.analyserObjet(ecrit)
        h.nonNul("écriture relisible", relu)
        h.egal("aller-retour nombre", 42L, relu?.entier("n"))
        h.egal("aller-retour chaîne", "a\"b\\c\nd", relu?.texte("s"))
        h.egal("aller-retour booléen", false, relu?.booleen("b"))
        h.egal("aller-retour liste", 1, relu?.liste("l")?.size)
        h.verifier("écriture compacte (aucun espace)", !ecrit.contains(" "))

        // ── nombres entiers : refus des décimaux ────────────────────────────
        val decimaux = Json.analyserObjet("""{"entier":3,"decimal":3.5,"grand":9007199254740993}""")
        h.egal("entier exact", 3L, decimaux?.entier("entier"))
        h.nul("décimal refusé en entier", decimaux?.entier("decimal"))
        h.nul("au-delà de 2^53 refusé", decimaux?.entier("grand"))

        // ── constructeur d'accès typé ───────────────────────────────────────
        val acces = ObjetJson(
            linkedMapOf(
                "liste" to ValeurJson.Liste(
                    listOf(ValeurJson.Texte("a"), ValeurJson.Texte("b"))
                )
            )
        )
        h.egal("listeTextes", listOf("a", "b"), acces.listeTextes("liste"))
        val mixte = ObjetJson(
            linkedMapOf(
                "liste" to ValeurJson.Liste(listOf(ValeurJson.Texte("a"), ValeurJson.Nombre(1.0)))
            )
        )
        h.nul("listeTextes refuse un mélange", mixte.listeTextes("liste"))

        val code = h.bilan()
        if (code != 0) kotlin.system.exitProcess(code)
    }
}