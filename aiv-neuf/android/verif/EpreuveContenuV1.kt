// EpreuveContenuV1.kt — format `contenu/1` (coeur/ContenuV1.kt), lot 2 du moteur.
//
// Les vecteurs viennent du jumeau Python : `aiv-neuf/verif/contenu/vecteurs.json`
// (valeurs fictives). Cette épreuve prouve que le Kotlin donne les MÊMES octets, les mêmes
// empreintes et les mêmes refus (`CODE@champ`) que le Python.
//
// Le fichier de vecteurs est lu avec le lecteur strict du produit ([CanoniqueContenu]) : il
// ne contient ni nombre à virgule ni profondeur au-delà de 8.
package com.jaivu.aiv.verif

import com.jaivu.aiv.coeur.ArretContenu
import com.jaivu.aiv.coeur.BornesContenu
import com.jaivu.aiv.coeur.CanoniqueContenu
import com.jaivu.aiv.coeur.CatalogueContenu
import com.jaivu.aiv.coeur.ContenuV1
import com.jaivu.aiv.coeur.EnsemblesContenu
import com.jaivu.aiv.coeur.LecteurBornesContenu
import com.jaivu.aiv.coeur.PlafondsContenu
import com.jaivu.aiv.coeur.ResultatContenu
import java.io.File
import java.security.SecureRandom
import java.util.Base64

object EpreuveContenuV1 {

    /** Chemins relatifs à la racine du projet Android (voir lancer-verif.sh). */
    private const val VECTEURS = "../verif/contenu/vecteurs.json"
    private const val CONFIG = "app/src/main/assets/config.json"
    private const val VECTEURS_OCTETS_MAX = 4 * 1024 * 1024
    private const val VECTEURS_PROFONDEUR = 8
    private const val TIRAGES_ALEA = 64

    /** Champs d'une ligne signée (jaivu-acte) : aucun ne doit exister dans le contenu (Q1). */
    private val INTERDITS_Q1 = setOf("sig", "signature", "sceau", "alg", "cle")

    private fun carte(v: Any?): Map<String, Any?> {
        val sortie = LinkedHashMap<String, Any?>()
        val m = v as? Map<*, *> ?: return sortie
        for ((cle, valeur) in m) {
            if (cle is String) sortie[cle] = valeur
        }
        return sortie
    }

    private fun liste(v: Any?): List<Any?> {
        val sortie = ArrayList<Any?>()
        val l = v as? List<*> ?: return sortie
        for (x in l) sortie.add(x)
        return sortie
    }

    /** Copie profonde modifiable d'une valeur analysée. */
    private fun copie(v: Any?): Any? {
        if (v is Map<*, *>) {
            val m = LinkedHashMap<String, Any?>()
            for ((cle, valeur) in v) {
                if (cle is String) m[cle] = copie(valeur)
            }
            return m
        }
        if (v is List<*>) {
            val l = ArrayList<Any?>()
            for (x in v) l.add(copie(x))
            return l
        }
        return v
    }

    /** Applique une mutation (même règle que `appliquer` dans generer_vecteurs.py). */
    @Suppress("UNCHECKED_CAST")
    private fun muter(racine: MutableMap<String, Any?>, chemin: List<Any?>, op: String, valeur: Any?) {
        var courant: Any? = racine
        for (k in 0 until chemin.size - 1) {
            val pas = chemin[k]
            courant = if (pas is String) {
                (courant as Map<String, Any?>)[pas]
            } else {
                (courant as List<Any?>)[(pas as Long).toInt()]
            }
        }
        val dernier = chemin[chemin.size - 1]
        if (dernier is String) {
            val m = courant as MutableMap<String, Any?>
            if (op == "retirer") {
                m.remove(dernier)
            } else {
                m[dernier] = valeur
            }
        } else {
            val l = courant as MutableList<Any?>
            l[(dernier as Long).toInt()] = valeur
        }
    }

    private fun resume(r: ResultatContenu): String = when (r) {
        is ResultatContenu.Ok -> "OK"
        is ResultatContenu.Refus -> r.resume()
    }

    private fun finir(h: Harnais) {
        val code = h.bilan()
        if (code != 0) kotlin.system.exitProcess(code)
    }

    fun main(args: Array<String>) {
        val h = Harnais("Format contenu/1 (lot 2 du moteur)")

        val fichier = File(VECTEURS)
        if (!fichier.isFile) {
            h.ignorer("vecteurs contenu/1", "vecteurs.json introuvable depuis le dossier d'épreuve")
            finir(h)
            return
        }
        val lu: Any? = try {
            CanoniqueContenu.analyser(fichier.readBytes(), VECTEURS_OCTETS_MAX, VECTEURS_PROFONDEUR)
        } catch (arret: ArretContenu) {
            null
        }
        h.verifier("vecteurs lisibles par le lecteur strict", lu is Map<*, *>)
        val racine = carte(lu)
        val bornes: BornesContenu? = LecteurBornesContenu.depuisCarte(carte(racine["bornes"]))
        h.nonNul("bornes des vecteurs acceptées", bornes)
        if (bornes == null) {
            finir(h)
            return
        }

        // ── forme canonique générale (clés par point de code, échappements, 64 bits) ──
        for (v in liste(racine["canonique"])) {
            val c = carte(v)
            val nom = c["nom"] as String
            val entree = Base64.getDecoder().decode(c["entree_b64"] as String)
            val canonique: ByteArray? = try {
                CanoniqueContenu.octets(
                    CanoniqueContenu.analyser(entree, bornes.contenuMaxOctets, bornes.profondeurMax),
                    bornes.profondeurMax
                )
            } catch (arret: ArretContenu) {
                null
            }
            h.nonNul("canonique $nom : lisible", canonique)
            if (canonique != null) {
                h.egal("canonique $nom : octets", c["canonique_b64"], Base64.getEncoder().encodeToString(canonique))
                h.egal("canonique $nom : empreinte", c["sha256"], CanoniqueContenu.sha256Hex(canonique))
            }
        }

        // ── lignes acceptées : mêmes octets, même contenu_sha256, aller-retour ──
        val bases = LinkedHashMap<String, Map<String, Any?>>()
        for (v in liste(racine["acceptes"])) {
            val c = carte(v)
            val nom = c["nom"] as String
            val ligne = c["ligne"] as String
            val r = ContenuV1.analyser(ligne.toByteArray(Charsets.UTF_8), bornes)
            h.egal("accepté $nom", "OK", resume(r))
            if (r is ResultatContenu.Ok) {
                h.egal("accepté $nom : canonique(analyser(l)) == l", ligne, r.contenu.ligne)
                h.egal("accepté $nom : contenu_sha256", c["contenu_sha256"], r.contenu.contenuSha256())
                h.egal("accepté $nom : taille", c["octets"], r.contenu.octets().size.toLong())
                val refait = ContenuV1.composer(r.contenu.champs, bornes)
                h.verifier(
                    "accepté $nom : composer redonne la même ligne",
                    refait is ResultatContenu.Ok && refait.contenu.ligne == ligne
                )
                bases[nom] = r.contenu.champs
            }
        }

        // ── refus sur les octets (avant tout champ) ──
        for (v in liste(racine["refus_octets"])) {
            val c = carte(v)
            val entree = Base64.getDecoder().decode(c["entree_b64"] as String)
            h.egal("refus octets ${c["nom"]}", c["refus"], resume(ContenuV1.analyser(entree, bornes)))
        }

        // ── refus champ par champ : inconnu, absent, type faux, nul, hors forme, incohérent ──
        for (v in liste(racine["refus_mutations"])) {
            val c = carte(v)
            val base = bases[c["base"] as String]
            if (base == null) {
                h.verifier("refus ${c["nom"]} : base connue", false)
            } else {
                val mute = LinkedHashMap<String, Any?>()
                for ((cle, valeur) in base) mute[cle] = copie(valeur)
                muter(mute, liste(c["chemin"]), c["op"] as String, c["valeur"])
                h.egal("refus ${c["nom"]}", c["refus"], resume(ContenuV1.composer(mute, bornes)))
            }
        }

        // ── alea : 128 bits, 32 hexa, dans les octets hachés ──
        val source = SecureRandom()
        val forme = Regex("[0-9a-f]{32}")
        val tirages = HashSet<String>()
        var formesOk = true
        for (k in 0 until TIRAGES_ALEA) {
            val a = ContenuV1.aleaNeuf(source)
            if (!forme.matches(a)) formesOk = false
            tirages.add(a)
        }
        h.verifier("alea : 32 hexa minuscules", formesOk)
        h.egal("alea : tirages tous différents", TIRAGES_ALEA, tirages.size)
        val premier = bases.values.firstOrNull()
        if (premier != null) {
            val autre = LinkedHashMap<String, Any?>()
            for ((cle, valeur) in premier) autre[cle] = copie(valeur)
            autre["alea"] = ContenuV1.aleaNeuf(source)
            val a = ContenuV1.composer(premier, bornes)
            val b = ContenuV1.composer(autre, bornes)
            h.verifier(
                "alea : un autre alea donne une autre empreinte",
                a is ResultatContenu.Ok && b is ResultatContenu.Ok &&
                    a.contenu.contenuSha256() != b.contenu.contenuSha256()
            )
        }

        // ── catalogue : chaque type a sa définition, aucun champ de signature (Q1 = par bloc) ──
        h.egal("catalogue : types et définitions", EnsemblesContenu.TYPES, CatalogueContenu.TYPES.keys)
        var signature = false
        for (type in EnsemblesContenu.TYPES) {
            val champs = CatalogueContenu.champsDuType(type)
            h.nonNul("catalogue : champs du type $type", champs)
            if (champs != null) {
                for (champ in champs) {
                    if (INTERDITS_Q1.contains(champ.nom)) signature = true
                }
            }
        }
        h.verifier("catalogue : aucun champ de signature dans le contenu", !signature)

        // ── bornes : le fichier livré est lisible, et le lecteur est fermé ──
        val livre: String? = try {
            val f = File(CONFIG)
            if (f.isFile) f.readText() else null
        } catch (_: Exception) {
            null
        }
        if (livre == null) {
            h.ignorer("bornes livrées", "assets/config.json introuvable depuis le dossier d'épreuve")
        } else {
            val livrees = LecteurBornesContenu.lire(livre)
            h.nonNul("bornes livrées acceptées", livrees)
            if (livrees != null) {
                h.verifier(
                    "bornes livrées : taille sous le plafond du code",
                    livrees.contenuMaxOctets.toLong() <= PlafondsContenu.OCTETS_PLAFOND
                )
                h.verifier(
                    "bornes livrées : cibles mesurées en ordre",
                    livrees.contenuCibleOctets <= livrees.contenuCibleCentile99Octets &&
                        livrees.contenuCibleCentile99Octets <= livrees.contenuMaxOctets
                )
            }
        }
        val bornesBrutes = carte(racine["bornes"])
        for (cle in bornesBrutes.keys) {
            val sans = LinkedHashMap<String, Any?>(bornesBrutes)
            sans.remove(cle)
            h.nul("bornes sans $cle refusées", LecteurBornesContenu.depuisCarte(sans))
        }
        val enTrop = LinkedHashMap<String, Any?>(bornesBrutes)
        enTrop["cle_en_trop"] = 1L
        h.nul("bornes avec une clé inconnue refusées", LecteurBornesContenu.depuisCarte(enTrop))
        val tropGrand = LinkedHashMap<String, Any?>(bornesBrutes)
        tropGrand["contenu_max_octets"] = PlafondsContenu.OCTETS_PLAFOND + 1L
        h.nul("bornes au-delà de 65 535 octets refusées", LecteurBornesContenu.depuisCarte(tropGrand))
        val autreSchema = LinkedHashMap<String, Any?>(bornesBrutes)
        autreSchema["schema"] = "contenu/2"
        h.nul("bornes d'un autre schéma refusées", LecteurBornesContenu.depuisCarte(autreSchema))
        h.nul("bornes absentes refusées", LecteurBornesContenu.lire("{\"schema\":\"aiv-aiv/config/1\"}"))

        finir(h)
    }
}
