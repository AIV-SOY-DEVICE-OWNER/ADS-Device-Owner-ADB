// EmpreinteApp.kt — empreinte d'une application et règle R7 (app neuve, changée, disparue).
// Code neuf, noyau pur (aucun android.*). Spec : NIVEAUX-A1-A5-SPEC-NOUVELLE-AIV.md §7.
//
// L'empreinte ne contient AUCUN texte traduit (descriptions, libellés) : un changement de
// langue du téléphone ne doit jamais faire croire qu'une app a changé (défaut de l'ancienne).
// Forme canonique : champs triés, chaque valeur préfixée par sa longueur (aucune ambiguïté de
// découpage), puis SHA-256.
package com.jaivu.aiv.coeur

import java.security.MessageDigest

data class PermissionEmpreinte(val nom: String, val accordee: Boolean?, val protection: String)

data class ComposantEmpreinte(
    val nom: String, val type: String, val exporte: Boolean,
    val permission: String?, val lecture: String?, val ecriture: String?
)

data class FicheEmpreinte(
    val paquet: String,
    val versionCode: Long,
    val uid: Int,
    val active: Boolean,
    val signataires: List<String>,
    val signatairesHistorique: List<String>,
    val sourceInstallation: Map<String, String>,
    val permissions: List<PermissionEmpreinte>,
    val composants: List<ComposantEmpreinte>
)

enum class TypeChangementApp { APP_NEUVE, APP_CHANGEE, APP_DISPARUE }

data class ChangementApp(
    val type: TypeChangementApp,
    val paquet: String,
    val permissionsAjoutees: List<String> = emptyList(),
    val permissionsRetirees: List<String> = emptyList(),
    val permissionsAccordees: List<String> = emptyList(),
    val permissionsRevoquees: List<String> = emptyList(),
    val signatairesChanges: Boolean = false,
    val exportesAjoutes: List<String> = emptyList(),
    val exportesRetires: List<String> = emptyList(),
    val versionAvant: Long? = null,
    val versionApres: Long? = null
) {
    /** R7 : changement de permissions, de composants exportés ou de signataires. */
    val declencheR7: Boolean
        get() = type == TypeChangementApp.APP_CHANGEE && (permissionsAjoutees.isNotEmpty() ||
            permissionsRetirees.isNotEmpty() || permissionsAccordees.isNotEmpty() ||
            permissionsRevoquees.isNotEmpty() || signatairesChanges ||
            exportesAjoutes.isNotEmpty() || exportesRetires.isNotEmpty())
}

object EmpreinteApp {

    const val SCHEMA = "aiv-empreinte-app/1"

    private fun champ(sb: StringBuilder, v: String?) {
        val t = v ?: "\u0000"
        sb.append(t.length).append(':').append(t)
    }

    fun canonique(f: FicheEmpreinte): String {
        val sb = StringBuilder(1024)
        champ(sb, SCHEMA); champ(sb, f.paquet); champ(sb, f.versionCode.toString())
        champ(sb, f.uid.toString()); champ(sb, f.active.toString())
        champ(sb, "sig"); for (s in f.signataires.sorted()) champ(sb, s)
        champ(sb, "sigh"); for (s in f.signatairesHistorique.sorted()) champ(sb, s)
        champ(sb, "src"); for ((k, v) in f.sourceInstallation.toSortedMap()) { champ(sb, k); champ(sb, v) }
        champ(sb, "perm")
        for (p in f.permissions.sortedBy { it.nom }) { champ(sb, p.nom); champ(sb, p.accordee?.toString()); champ(sb, p.protection) }
        champ(sb, "comp")
        for (c in f.composants.sortedWith(compareBy({ it.type }, { it.nom }))) {
            champ(sb, c.type); champ(sb, c.nom); champ(sb, c.exporte.toString())
            champ(sb, c.permission); champ(sb, c.lecture); champ(sb, c.ecriture)
        }
        return sb.toString()
    }

    fun empreinte(f: FicheEmpreinte): String =
        MessageDigest.getInstance("SHA-256").digest(canonique(f).toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it.toInt() and 0xff) }

    /**
     * Compare deux inventaires (paquet → fiche). Rend les changements ; rien si identiques.
     * Une app absente du nouvel inventaire est APP_DISPARUE (« désinstallation non établie »).
     */
    fun comparer(avant: Map<String, FicheEmpreinte>, apres: Map<String, FicheEmpreinte>): List<ChangementApp> {
        val out = ArrayList<ChangementApp>()
        for ((p, n) in apres.toSortedMap()) {
            val a = avant[p]
            if (a == null) { out.add(ChangementApp(TypeChangementApp.APP_NEUVE, p, versionApres = n.versionCode)); continue }
            if (empreinte(a) == empreinte(n)) continue
            val pa = a.permissions.associateBy { it.nom }
            val pn = n.permissions.associateBy { it.nom }
            val ea = a.composants.filter { it.exporte }.map { it.type + "/" + it.nom }.toSet()
            val en = n.composants.filter { it.exporte }.map { it.type + "/" + it.nom }.toSet()
            out.add(ChangementApp(
                TypeChangementApp.APP_CHANGEE, p,
                permissionsAjoutees = (pn.keys - pa.keys).sorted(),
                permissionsRetirees = (pa.keys - pn.keys).sorted(),
                permissionsAccordees = pn.filter { (k, v) -> pa[k]?.accordee == false && v.accordee == true }.keys.sorted(),
                permissionsRevoquees = pn.filter { (k, v) -> pa[k]?.accordee == true && v.accordee == false }.keys.sorted(),
                signatairesChanges = a.signataires.sorted() != n.signataires.sorted(),
                exportesAjoutes = (en - ea).sorted(),
                exportesRetires = (ea - en).sorted(),
                versionAvant = a.versionCode, versionApres = n.versionCode
            ))
        }
        for (p in (avant.keys - apres.keys).sorted()) out.add(ChangementApp(TypeChangementApp.APP_DISPARUE, p, versionAvant = avant[p]!!.versionCode))
        return out
    }
}
