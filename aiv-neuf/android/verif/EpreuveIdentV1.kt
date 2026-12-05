// EpreuveIdentV1.kt — identifiants et clés des 24 mots (coeur/IdentV1.kt), lot 3 du moteur.
//
// ÉTAT : NON EXÉCUTÉ. Écrit le 26 nov. 2026 sans compiler (consigne d'Erick : aucun kotlinc, aucun
// java, aucun Gradle avant une version achevée). La preuve faite pour de vrai est celle du jumeau
// Python (`aiv-neuf/verif/ident/epreuves.py`). Cette épreuve prouvera, quand compiler sera permis,
// que le Kotlin donne les MÊMES mots, graines, clés, identifiants, lignes de table et refus.
//
// Les vecteurs viennent de `aiv-neuf/verif/ident/vecteurs.json` : vecteurs officiels BIP39 (anglais,
// trezor/python-mnemonic), RFC 5869 cas 1 à 3, et valeurs d'ESSAI fictives du jumeau. Aucune phrase
// réelle. Les listes de mots sont lues dans les ressources de l'app.
//
// Pli de casse : le JDK n'a pas le pli Unicode complet (sur le téléphone : ICU, `UCharacter.foldCase`).
// Ici on passe `lowercase(Locale.ROOT)` et on ne juge que les vecteurs marqués `pli_simple`.
package com.jaivu.aiv.verif

import com.jaivu.aiv.coeur.ArretContenu
import com.jaivu.aiv.coeur.ArretIdent
import com.jaivu.aiv.coeur.Bip39
import com.jaivu.aiv.coeur.BornesIdent
import com.jaivu.aiv.coeur.CanoniqueContenu
import com.jaivu.aiv.coeur.ClesPhrase
import com.jaivu.aiv.coeur.ComposantsCopie
import com.jaivu.aiv.coeur.ContratIdent
import com.jaivu.aiv.coeur.Hkdf
import com.jaivu.aiv.coeur.IdentV1
import com.jaivu.aiv.coeur.LecteurBornesIdent
import com.jaivu.aiv.coeur.ListeBip39
import com.jaivu.aiv.coeur.TableIdent
import java.io.File
import java.io.IOException
import java.util.Base64
import java.util.Locale

object EpreuveIdentV1 {

    /** Chemins relatifs à la racine du projet Android (voir lancer-verif.sh). */
    private const val VECTEURS = "../verif/ident/vecteurs.json"
    private const val CONFIG = "app/src/main/assets/config.json"
    private const val ASSETS = "app/src/main/assets/"
    private const val VECTEURS_OCTETS_MAX = 4 * 1024 * 1024
    private const val VECTEURS_PROFONDEUR = 8

    private val pliSimple: (String) -> String = { s -> s.lowercase(Locale.ROOT) }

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

    private fun textes(v: Any?): List<String> {
        val sortie = ArrayList<String>()
        for (x in liste(v)) sortie.add(x as String)
        return sortie
    }

    private fun octetsHexa(s: String): ByteArray {
        val sortie = ByteArray(s.length / 2)
        for (i in sortie.indices) sortie[i] = s.substring(2 * i, 2 * i + 2).toInt(16).toByte()
        return sortie
    }

    /** « OK » ou `CODE@champ`. */
    private fun resume(action: () -> Unit): String = try {
        action()
        "OK"
    } catch (arret: ArretIdent) {
        arret.resume()
    }

    private fun finir(h: Harnais) {
        val code = h.bilan()
        if (code != 0) kotlin.system.exitProcess(code)
    }

    fun main(args: Array<String>) {
        val h = Harnais("Identifiants et clés des 24 mots (lot 3 du moteur)")

        val fichier = File(VECTEURS)
        if (!fichier.isFile) {
            h.ignorer("vecteurs ident/1", "vecteurs.json introuvable depuis le dossier d'épreuve")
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
        val bornes: BornesIdent? = LecteurBornesIdent.depuisCarte(carte(racine["bornes"]))
        h.nonNul("bornes des vecteurs acceptées", bornes)
        if (bornes == null) {
            finir(h)
            return
        }

        // ── bornes : celles de config.json sont celles des vecteurs ; refus au moindre écart ──
        val livrees = LecteurBornesIdent.lire(File(CONFIG).readText(Charsets.UTF_8))
        h.nonNul("config.json : bloc ident_v1 accepté", livrees)
        if (livrees != null) {
            h.egal("config : libelle_max_car", bornes.libelleMaxCar, livrees.libelleMaxCar)
            h.egal("config : paquet_max_car", bornes.paquetMaxCar, livrees.paquetMaxCar)
            h.egal("config : ligne_max_octets", bornes.ligneMaxOctets, livrees.ligneMaxOctets)
            h.egal("config : table_entrees_max", bornes.tableEntreesMax, livrees.tableEntreesMax)
            h.egal("config : langue_defaut", bornes.langueDefaut, livrees.langueDefaut)
        }
        val bornesBrutes = carte(racine["bornes"])
        for (cle in bornesBrutes.keys) {
            val sans = LinkedHashMap<String, Any?>(bornesBrutes)
            sans.remove(cle)
            h.nul("bornes sans $cle refusées", LecteurBornesIdent.depuisCarte(sans))
        }
        val enTrop = LinkedHashMap<String, Any?>(bornesBrutes)
        enTrop["cle_en_trop"] = 1L
        h.nul("bornes avec une clé inconnue refusées", LecteurBornesIdent.depuisCarte(enTrop))
        val autreSchema = LinkedHashMap<String, Any?>(bornesBrutes)
        autreSchema["schema"] = "ident/2"
        h.nul("bornes d'un autre schéma refusées", LecteurBornesIdent.depuisCarte(autreSchema))

        // ── listes : empreinte du contrat, 2 048 mots, aller-retour de chaque mot ──
        val octetsEn = File(ASSETS + bornes.listeEn).readBytes()
        val octetsFr = File(ASSETS + bornes.listeFr).readBytes()
        h.egal("liste anglaise : empreinte", ContratIdent.EMPREINTE_LISTE_EN, CanoniqueContenu.sha256Hex(octetsEn))
        h.egal("liste française : empreinte", ContratIdent.EMPREINTE_LISTE_FR, CanoniqueContenu.sha256Hex(octetsFr))
        h.egal("liste anglaise donnée pour française", "LISTE_INVALIDE@empreinte", resume { ListeBip39.charger("fr", octetsEn) })
        h.egal("langue hors contrat", "LISTE_INVALIDE@langue", resume { ListeBip39.charger("de", octetsEn) })
        val en = ListeBip39.charger(ContratIdent.LANGUE_EN, octetsEn)
        val fr = ListeBip39.charger(ContratIdent.LANGUE_FR, octetsFr)
        var allerRetour = true
        for (i in 0 until ContratIdent.MOTS_LISTE) {
            if (en.indice(en.mot(i)) != i || fr.indice(fr.mot(i)) != i) allerRetour = false
            val nfc = java.text.Normalizer.normalize(fr.mot(i), java.text.Normalizer.Form.NFC)
            if (fr.indice(nfc) != i) allerRetour = false
        }
        h.verifier("chaque mot retrouve son indice (NFKD et NFC)", allerRetour)

        // ── BIP39 : vecteurs officiels (anglais, passe « TREZOR ») ──
        for ((n, v) in liste(racine["bip39_officiels"]).withIndex()) {
            val c = carte(v)
            val entropie = octetsHexa(c["entropie"] as String)
            val phrase = c["phrase"] as String
            val indices = Bip39.indicesDepuisEntropie(entropie)
            val mots = ArrayList<String>()
            for (i in indices) mots.add(en.mot(i))
            h.egal("officiel $n : entropie → mots", phrase, mots.joinToString(" "))
            val relus = Bip39.indicesDepuisMots(phrase.split(" "), en, null)
            h.egal("officiel $n : mots → entropie", c["entropie"], CanoniqueContenu.hex(Bip39.entropieDepuisIndices(relus)))
            h.egal("officiel $n : graine", c["graine"], CanoniqueContenu.hex(Bip39.graine(relus, en, c["passe"] as String)))
        }

        // ── BIP39 français : 24 mots ↔ 256 bits, graine et clés égales au jumeau ──
        for ((n, v) in liste(racine["bip39_fr"]).withIndex()) {
            val c = carte(v)
            val entropie = octetsHexa(c["entropie"] as String)
            val indices = Bip39.indicesDepuisEntropie(entropie)
            val mots = ArrayList<String>()
            for (i in indices) mots.add(fr.mot(i))
            h.egal("français $n : 24 mots", 24, mots.size)
            h.egal("français $n : entropie → mots", textes(c["mots"]), mots)
            val relus = Bip39.indicesDepuisMots(mots, fr)
            h.egal("français $n : mots → 256 bits", c["entropie"], CanoniqueContenu.hex(Bip39.entropieDepuisIndices(relus)))
            val graine = Bip39.graine(relus, fr)
            h.egal("français $n : graine", c["graine"], CanoniqueContenu.hex(graine))
            val cles = ClesPhrase.depuisGraine(graine)
            val attendues = carte(c["cles"])
            h.egal("français $n : K_contenu", attendues["contenu"], CanoniqueContenu.hex(cles.contenu))
            h.egal("français $n : K_ident", attendues["ident"], CanoniqueContenu.hex(cles.ident))
            h.egal("français $n : K_table", attendues["table"], CanoniqueContenu.hex(cles.table))
            cles.effacer()
            h.egal("français $n : clés effacées", "00".repeat(32), CanoniqueContenu.hex(cles.ident))
        }
        for (v in liste(racine["bip39_refus"])) {
            val c = carte(v)
            val l = if (c["langue"] == "fr") fr else en
            h.egal("phrase refusée : ${c["nom"]}", c["refus"], resume { Bip39.indicesDepuisMots(textes(c["mots"]), l) })
        }
        h.egal("entropie de 31 octets", "ENTROPIE_INVALIDE@entropie", resume { Bip39.indicesDepuisEntropie(ByteArray(31)) })
        h.egal("graine de 63 octets", "CLE_INVALIDE@graine", resume { ClesPhrase.depuisGraine(ByteArray(63)) })

        // ── HKDF : RFC 5869, cas 1 à 3 ──
        for ((n, v) in liste(racine["hkdf"]).withIndex()) {
            val c = carte(v)
            val prk = Hkdf.extraire(octetsHexa(c["sel"] as String), octetsHexa(c["ikm"] as String))
            h.egal("RFC 5869 cas ${n + 1} : PRK", c["prk"], CanoniqueContenu.hex(prk))
            val okm = Hkdf.etendre(prk, octetsHexa(c["info"] as String), (c["l"] as Long).toInt())
            h.egal("RFC 5869 cas ${n + 1} : OKM", c["okm"], CanoniqueContenu.hex(okm))
        }

        // ── identifiants de copie ──
        val signataire = IdentV1.signataireDe(octetsHexa(racine["cle_ident"] as String))
        h.egal("clé de 16 octets refusée", "CLE_INVALIDE@cle", resume { IdentV1.signataireDe(ByteArray(16)) })
        h.egal("domaine réservé refusé", "DOMAINE_INCONNU@domaine", resume { IdentV1.id("personne", listOf("x"), signataire) })
        val vus = HashSet<String>()
        for (v in liste(racine["copies"])) {
            val c = carte(v)
            val copie = ComposantsCopie.depuisCarte(c["valeur"], bornes)
            val message = IdentV1.message(ContratIdent.DOMAINE_COPIE, copie.composants())
            h.egal("copie ${c["nom"]} : message", c["message_b64"], Base64.getEncoder().encodeToString(message))
            val id = IdentV1.copieId(copie, bornes, signataire)
            h.egal("copie ${c["nom"]} : id", c["id"], id)
            h.egal("copie ${c["nom"]} : même entrée → même id", id, IdentV1.copieId(copie, bornes, signataire))
            h.verifier("copie ${c["nom"]} : id différent des autres", vus.add(id))
        }
        for (v in liste(racine["copies_refus"])) {
            val c = carte(v)
            h.egal("copie refusée : ${c["nom"]}", c["refus"], resume { ComposantsCopie.depuisCarte(c["valeur"], bornes) })
        }

        // ── libellés ──
        for (v in liste(racine["libelles"])) {
            val c = carte(v)
            if (c["pli_simple"] == true) {
                h.egal("libellé ${c["nom"]} : normalisé", c["normalise"], IdentV1.normaliserLibelle(c["texte"] as String, bornes, pliSimple))
                h.egal("libellé ${c["nom"]} : id", c["id"], IdentV1.libelleId(c["texte"] as String, bornes, pliSimple, signataire))
            } else {
                h.ignorer("libellé ${c["nom"]}", "pli de casse complet : ICU sur le téléphone seulement")
            }
        }
        for (v in liste(racine["libelles_refus"])) {
            val c = carte(v)
            h.egal("libellé refusé : ${c["nom"]}", c["refus"], resume { IdentV1.libelleId(c["texte"] as String, bornes, pliSimple, signataire) })
        }

        // ── table : mêmes lignes, mêmes liens, même empreinte, ajout seul ──
        val vecteursTable = carte(racine["table"])
        val ecrites = ArrayList<String>()
        val table = TableIdent(bornes) { octets -> ecrites.add(String(octets, Charsets.UTF_8)) }
        for (v in liste(vecteursTable["operations"])) {
            val c = carte(v)
            val nom = c["nom"]
            val avant = ecrites.size
            val ajout = if (c["op"] == "copie") {
                table.copie(ComposantsCopie.depuisCarte(c["valeur"], bornes), c["vu_seq"] as Long, c["boot_id"] as String, c["elapsed_ms"] as Long, signataire)
            } else {
                table.libelle(c["texte"] as String, pliSimple, c["vu_seq"] as Long, c["boot_id"] as String, c["elapsed_ms"] as Long, signataire)
            }
            h.egal("table $nom : id", c["id"], ajout.id)
            h.egal("table $nom : ligne", c["ligne"], ajout.ligneAjoutee)
            h.egal("table $nom : lien copie_suit", c["suit"], ajout.suit)
            h.egal("table $nom : table_sha256", c["table_sha256"], table.tableSha256())
            h.egal("table $nom : une écriture si et seulement si entrée neuve", if (c["ligne"] == null) avant else avant + 1, ecrites.size)
            if (c["op"] == "libelle" && ajout.ligneAjoutee != null) {
                h.verifier("table $nom : Q5, pas de valeur", ajout.ligneAjoutee.contains("\"valeur\":null"))
            }
        }
        val lignes = textes(vecteursTable["lignes"])
        h.egal("table : lignes écrites = lignes du jumeau", lignes, ecrites.map { it.removeSuffix("\n") })
        val relue = TableIdent(bornes, null)
        var relectureOk = true
        for (l in lignes) {
            if (resume { relue.charger(l.toByteArray(Charsets.UTF_8)) } != "OK") relectureOk = false
        }
        h.verifier("table : relecture sans refus", relectureOk)
        h.egal("table : relecture, même table_sha256", vecteursTable["table_sha256"], relue.tableSha256())
        h.egal("table : bonne clé, 0 copie non recalculée", 0, relue.verifierCle(signataire))
        val autre = IdentV1.signataireDe(ByteArray(ContratIdent.CLE_OCTETS) { 7 })
        h.verifier("table : autre clé, aucune copie ne se recalcule", relue.verifierCle(autre) > 0)
        for (v in liste(racine["table_refus"])) {
            val c = carte(v)
            val t = TableIdent(bornes, null)
            val combien = (c["lignes_avant"] as Long).toInt()
            for (k in 0 until combien) t.charger(lignes[k].toByteArray(Charsets.UTF_8))
            val entree = Base64.getDecoder().decode(c["entree_b64"] as String)
            h.egal("relecture refusée : ${c["nom"]}", c["refus"], resume { t.charger(entree) })
            h.egal("relecture refusée : ${c["nom"]} : rien ajouté", combien, t.taille())
        }
        val fragile = TableIdent(bornes) { _ -> throw IOException("disque") }
        val premiere = carte(liste(racine["copies"])[0])
        h.egal(
            "écriture en échec : refus",
            "ECRITURE@table",
            resume { fragile.copie(ComposantsCopie.depuisCarte(premiere["valeur"], bornes), 1L, "11111111-2222-4333-8444-555555555555", 1L, signataire) }
        )
        h.egal("écriture en échec : rien en mémoire", 0, fragile.taille())

        finir(h)
    }
}
