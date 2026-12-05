// EpreuveNiveaux.kt — niveaux A1–A5 (règle V22, décisions E1–E6), catégories, empreinte, R7.
package com.jaivu.aiv.verif

import com.jaivu.aiv.coeur.*
import java.io.File

object EpreuveNiveaux {

    private fun catalogue(): String {
        val chemins = listOf("app/src/main/assets/catalogues/regles-niveaux-aiv.json",
            "../app/src/main/assets/catalogues/regles-niveaux-aiv.json")
        val f = chemins.map { File(it) }.firstOrNull { it.isFile }
            ?: System.getenv("AIV_RACINE")?.let { File(it, chemins[0]) }
        return f!!.readText()
    }

    private fun p(nom: String, fr: String? = null, en: String? = null, accordee: Boolean? = true, langue: String? = "fr") =
        PermissionDeclaree(nom, accordee, fr, if (fr != null) langue else null, en)

    @JvmStatic
    fun main(args: Array<String>) {
        val h = Harnais("Niveaux A1–A5, catégories, empreinte, R7")
        val r = ReglesNiveaux.charger(catalogue())
        h.egal("catalogue : 22 permissions A5", 22, r.listeA5.size)
        h.egal("catalogue : 4 sensibles A3 (E1)", setOf("RECEIVE_BOOT_COMPLETED", "READ_LOGS", "READ_PHONE_STATE", "PACKAGE_USAGE_STATS"), r.sensiblesA3)

        // Validation stricte : jamais de valeurs par défaut.
        fun refuse(nom: String, texte: String) = h.verifier(nom, runCatching { ReglesNiveaux.charger(texte) }.isFailure)
        refuse("catalogue vide refusé", "{}")
        refuse("mauvais schéma refusé", catalogue().replace("aiv-regles-niveaux/1", "autre/1"))
        refuse("liste A5 vide refusée", catalogue().replace(Regex("\"liste_a5\": \\[[^]]*]"), "\"liste_a5\": []"))
        refuse("nom de permission invalide refusé", catalogue().replace("\"SYSTEM_ALERT_WINDOW\"", "\"SYSTEM ALERT\""))

        fun niv(vararg perms: PermissionDeclaree, play: ListesPlay? = null, vc: Long = 1) =
            NiveauxApps.niveauApp(perms.toList(), vc, r, play)

        // A5
        h.egal("A5 par nom", Niveau.A5, niv(p("android.permission.WRITE_SECURE_SETTINGS")).niveau)
        h.egal("A5 : nom hors android.permission ignoré", null, niv(p("com.x.permission.WRITE_SECURE_SETTINGS")).niveau)
        // A3
        h.egal("A3 sensible (E1) READ_PHONE_STATE", Niveau.A3, niv(p("android.permission.READ_PHONE_STATE")).niveau)
        h.egal("A3 sensible PACKAGE_USAGE_STATS", Niveau.A3, niv(p("android.permission.PACKAGE_USAGE_STATS")).niveau)
        h.egal("A3 par texte français (accents, majuscules)", Niveau.A3,
            niv(p("com.x.P", fr = "Permet d'agir À VOTRE INSU sur le téléphone.")).niveau)
        h.egal("A3 par texte anglais", Niveau.A3, niv(p("com.x.P", en = "Allows the app to do this without asking.")).niveau)
        h.egal("A3 annulé par une négation", null,
            niv(p("com.x.P", fr = "Ne permet pas d'agir à votre insu.")).niveau)
        // A4 = A3 + avertissement (E5)
        h.egal("A4 : avertissement SEUL ne suffit pas (E5)", null,
            niv(p("com.x.P", fr = "Les applications malveillantes peuvent s'en servir.")).niveau)
        h.egal("A4 : A3 + avertissement", Niveau.A4,
            niv(p("com.x.P", fr = "Agit à votre insu ; des applications malveillantes peuvent s'en servir.")).niveau)
        h.egal("A4 : sensible A3 + avertissement anglais", Niveau.A4,
            niv(p("android.permission.READ_LOGS", en = "Malicious apps may read private data.")).niveau)
        // E2 : autre langue = indéterminée, jamais plus bas
        val de = niv(p("com.x.P", fr = "Ohne Ihr Wissen", langue = "de"))
        h.egal("E2 : description allemande seule → indéterminée", null, de.niveau)
        h.egal("E2 : motif = description_indisponible", "description_indisponible", de.permissions[0].motif)
        h.verifier("E2 : description indisponible signalée", de.permissions[0].descriptionIndisponible)
        h.egal("E2 : allemand + anglais lisible → l'anglais compte", Niveau.A3,
            niv(p("com.x.P", fr = "Ohne Ihr Wissen", langue = "de", en = "Acts without your knowledge.")).niveau)
        h.egal("sans description mais sensible → A3 quand même", Niveau.A3, niv(p("android.permission.READ_LOGS")).niveau)
        // Une permission refusée garde son niveau
        h.egal("permission refusée garde A5", Niveau.A5, niv(p("android.permission.SYSTEM_ALERT_WINDOW", accordee = false)).niveau)
        // Plus haut niveau
        val app = niv(p("android.permission.READ_LOGS"), p("android.permission.MANAGE_USERS"), p("com.x.Inconnue", en = "Does stuff."))
        h.egal("niveau de l'app = le plus haut", Niveau.A5, app.niveau)
        h.egal("permissions sans règle comptées", 1, app.sansRegle)
        h.egal("règle gardée = a5_liste", "a5_liste", app.permissions.first { it.nom.endsWith("MANAGE_USERS") }.regle)
        // A1 / A2 : jamais un 0 trompeur
        h.egal("A1 non vérifié sans liste → null (pas 0)", null, app.parNiveau[Niveau.A1])
        h.egal("A2 non vérifié sans liste → null (pas 0)", null, app.parNiveau[Niveau.A2])
        h.egal("A3 compté", 1, app.parNiveau[Niveau.A3])
        h.egal("visibilité NON_VERIFIEE sans liste", Visibilite.NON_VERIFIEE, app.visibilite)
        h.verifier("app sans aucune règle = indéterminée", niv(p("com.x.Q", en = "Plain text.")).indeterminee)
        // A1 exige l'égalité exacte
        val n1 = "com.x.N1"; val n2 = "com.x.N2"
        val egale = ListesPlay(1, setOf(n1, n2), setOf(n1, n2))
        h.egal("A1 : liste principale = permissions → A1", Niveau.A1, niv(p(n1, en = "a"), p(n2, en = "b"), play = egale).niveau)
        val partielle = ListesPlay(1, setOf(n1), setOf(n1, n2))
        h.egal("A1 sans égalité exacte → indéterminée", null,
            niv(p(n1, en = "a"), p(n2, en = "b"), play = ListesPlay(1, setOf(n1), setOf(n1))).niveau)
        h.egal("A2 l'emporte sur A1 partiel", Niveau.A2, niv(p(n1, en = "a"), p(n2, en = "b"), play = partielle).niveau)
        h.egal("A2 depuis « toutes »", Niveau.A2, niv(p(n1, en = "a"), p(n2, en = "b"), play = partielle).permissions.first { it.nom == n2 }.niveau)
        h.egal("autre version → non vérifiée", Visibilite.NON_VERIFIEE, niv(p(n1), play = egale, vc = 2).visibilite)
        h.egal("liste contradictoire", Visibilite.CONTRADICTOIRE, niv(p(n1), play = ListesPlay(1, setOf(n2), setOf(n1))).visibilite)

        // Tri
        val l = listOf(Triple(null, "Zed", "z"), Triple(Niveau.A3, "été", "e"), Triple(Niveau.A5, "Beta", "b"),
            Triple(Niveau.A3, "Ete", "d"), Triple(Niveau.A5, "alpha", "a")).sortedWith(NiveauxApps.comparateur())
        h.egal("tri : A5 d'abord, nom français, paquet, indéterminées à la fin",
            listOf("a", "b", "d", "e", "z"), l.map { it.third })

        // Catégories
        h.egal("UID réservé → Android", CategorieApp.ANDROID, CategoriesApps.categorie(1000, 1, true, false))
        h.egal("UID partagé → Android", CategorieApp.ANDROID, CategoriesApps.categorie(10123, 2, false, false))
        h.egal("UID absent → Android", CategorieApp.ANDROID, CategoriesApps.categorie(null, 1, false, false))
        h.egal("préinstallée → Système", CategorieApp.SYSTEME, CategoriesApps.categorie(10050, 1, true, false))
        h.egal("système mise à jour → Système", CategorieApp.SYSTEME, CategoriesApps.categorie(10050, 1, false, true))
        h.egal("le reste → Utilisateur", CategorieApp.UTILISATEUR, CategoriesApps.categorie(10300, 1, false, false))
        h.egal("profil secondaire UID 1010300 → Utilisateur", CategorieApp.UTILISATEUR, CategoriesApps.categorie(1010300, 1, false, false))

        // Empreinte
        fun fiche(perms: List<PermissionEmpreinte>, sig: List<String> = listOf("aa"), comps: List<ComposantEmpreinte> = emptyList(), vc: Long = 1) =
            FicheEmpreinte("com.x", vc, 10200, true, sig, emptyList(), mapOf("installateur" to "com.android.vending"), perms, comps)
        val pa = PermissionEmpreinte("A", true, "dangerous"); val pb = PermissionEmpreinte("B", false, "normal")
        val f1 = fiche(listOf(pa, pb)); val f2 = fiche(listOf(pb, pa))
        h.egal("empreinte stable quel que soit l'ordre", EmpreinteApp.empreinte(f1), EmpreinteApp.empreinte(f2))
        h.verifier("empreinte : 64 hex", EmpreinteApp.empreinte(f1).matches(Regex("^[0-9a-f]{64}$")))
        h.verifier("empreinte sans aucun texte traduit (la fiche n'a pas de champ description)",
            FicheEmpreinte::class.java.declaredFields.none { it.name.contains("description", true) || it.name.contains("libelle", true) })
        h.verifier("forme canonique sans ambiguïté (préfixe de longueur)",
            EmpreinteApp.empreinte(fiche(listOf(PermissionEmpreinte("AB", true, "x")))) != EmpreinteApp.empreinte(fiche(listOf(PermissionEmpreinte("A", true, "Bx")))))
        // R7
        h.egal("identiques → aucun changement", 0, EmpreinteApp.comparer(mapOf("com.x" to f1), mapOf("com.x" to f2)).size)
        val neuve = EmpreinteApp.comparer(emptyMap(), mapOf("com.x" to f1))
        h.egal("app neuve", TypeChangementApp.APP_NEUVE, neuve.single().type)
        h.egal("app disparue", TypeChangementApp.APP_DISPARUE, EmpreinteApp.comparer(mapOf("com.x" to f1), emptyMap()).single().type)
        val accordee = EmpreinteApp.comparer(mapOf("com.x" to f1), mapOf("com.x" to fiche(listOf(pa, pb.copy(accordee = true))))).single()
        h.egal("permission accordée détectée", listOf("B"), accordee.permissionsAccordees)
        h.verifier("R7 sur permission accordée", accordee.declencheR7)
        val sig = EmpreinteApp.comparer(mapOf("com.x" to f1), mapOf("com.x" to fiche(listOf(pa, pb), sig = listOf("bb")))).single()
        h.verifier("R7 sur signataire changé", sig.signatairesChanges && sig.declencheR7)
        val exp = EmpreinteApp.comparer(mapOf("com.x" to f1),
            mapOf("com.x" to fiche(listOf(pa, pb), comps = listOf(ComposantEmpreinte("S", "service", true, null, null, null))))).single()
        h.egal("composant exporté ajouté", listOf("service/S"), exp.exportesAjoutes)
        val ver = EmpreinteApp.comparer(mapOf("com.x" to f1), mapOf("com.x" to fiche(listOf(pa, pb), vc = 2))).single()
        h.verifier("simple changement de version : changée mais pas R7", ver.type == TypeChangementApp.APP_CHANGEE && !ver.declencheR7)

        // Objet `app` et libellé `niveau` (schéma strict)
        val objApp = ValidateurApp.objet(accordee, CategorieApp.UTILISATEUR, EmpreinteApp.empreinte(f1))
        h.verifier("objet app conforme", ValidateurApp.valide(objApp))
        h.verifier("objet app neuve conforme", ValidateurApp.valide(ValidateurApp.objet(neuve.single(), null, null)))
        val trafique = ValeurJson.Objet((objApp.enObjet()!! + ("note" to ValeurJson.Texte("libre"))))
        h.verifier("champ inconnu refusé", !ValidateurApp.valide(trafique))
        h.verifier("type inconnu refusé", !ValidateurApp.valide(ValeurJson.Objet(mapOf("type" to ValeurJson.Texte("X")))))
        h.verifier("nom de permission avec espace refusé", !ValidateurApp.valide(ValeurJson.Objet(mapOf(
            "type" to ValeurJson.Texte("APP_CHANGEE"), "permissions_ajoutees" to ValeurJson.Liste(listOf(ValeurJson.Texte("a b")))))))
        h.verifier("niveau A4 permis", ValidateurApp.niveauValide(ValeurJson.Texte("A4")))
        h.verifier("niveau « 0 » refusé (jamais de 0 trompeur)", !ValidateurApp.niveauValide(ValeurJson.Texte("0")))
        h.verifier("catalogue : app_changee porte app et niveau",
            CatalogueEvenements.donneeAutorisee("app_changee", Donnee.APP) && CatalogueEvenements.donneeAutorisee("app_changee", Donnee.NIVEAU))
        h.verifier("catalogue : flux_ouvert porte niveau", CatalogueEvenements.donneeAutorisee("flux_ouvert", Donnee.NIVEAU))
        h.verifier("catalogue : app_neuve refuse flux", !CatalogueEvenements.donneeAutorisee("app_neuve", Donnee.FLUX))

        val code = h.bilan()
        if (code != 0) kotlin.system.exitProcess(code)
    }
}
