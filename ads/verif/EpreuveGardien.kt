// Lot 2 (PA48, PA50) : épreuve JVM pure de com.jaivu.ads.core.gardien.Gardien, sur des sorties réelles d'Android.
import com.jaivu.ads.core.gardien.Gardien

private var ok = 0; private var ko = 0
private fun cas(nom: String, c: Boolean) { if (c) ok++ else { ko++; println("ÉCHEC  $nom") } }

fun main() {
    val comp = "com.jarvis.ads/com.jaivu.ads.guardian.AdsAdminReceiver"
    // Sorties relevées sur le téléphone d'Erick (1er déc. 2026, noms de comptes remplacés).
    val comptes4 = """Accounts: 4
    Account {name=a@x, type=com.google}
    Account {name=b, type=com.osp.app.signin}
    Account {name=c, type=com.reddit.account}
    Account {name=d, type=com.reddit.account}
"""
    val comptes0 = "User UserInfo{0:Owner:c13}:\n  Accounts: 0\n"
    val users1 = "Users:\n\tUserInfo{0:Owner:c13} running\n"
    val users2 = users1 + "\tUserInfo{95:Secure Folder:10001010} running\n"
    val ownersAds = "User 0: admin=com.jarvis.ads/com.jaivu.ads.guardian.AdsAdminReceiver,DeviceOwner\n"
    val ownersAucun = "no owners\n"

    val b1 = Gardien.conditions(comptes4, users1, ownersAucun, comp)
    cas("4 comptes : bloque, comptes", b1.bloquants == listOf(Gardien.BLOQUE_COMPTES))
    cas("4 comptes : types seulement, comptés", b1.typesComptes == mapOf("com.google" to 1, "com.osp.app.signin" to 1, "com.reddit.account" to 2))
    cas("aucun nom de compte gardé", !b1.toString().contains("a@x"))
    cas("téléphone propre : rien ne bloque", Gardien.conditions(comptes0, users1, ownersAucun, comp).bloquants.isEmpty())
    cas("dossier sécurisé (2e utilisateur) : bloque", Gardien.conditions(comptes0, users2, ownersAucun, comp).bloquants == listOf(Gardien.BLOQUE_UTILISATEURS))
    cas("déjà gardien (ADS) : rien à faire", Gardien.conditions(comptes4, users1, ownersAds, comp).bloquants == listOf(Gardien.DEJA_GARDIEN))
    cas("déjà gardien, forme courte .Classe", Gardien.conditions(comptes0, users1, "User 0: admin=com.jaivu.ads/.guardian.AdsAdminReceiver,DeviceOwner", "com.jaivu.ads/com.jaivu.ads.guardian.AdsAdminReceiver").bloquants == listOf(Gardien.DEJA_GARDIEN))
    cas("autre propriétaire : bloque d'abord", Gardien.conditions(comptes4, users2, "User 0: admin=com.autre/.R,DeviceOwner", comp).bloquants == listOf(Gardien.BLOQUE_AUTRE_PROPRIETAIRE, Gardien.BLOQUE_UTILISATEURS, Gardien.BLOQUE_COMPTES))
    cas("sortie absente : lecture impossible", Gardien.conditions(null, users1, ownersAucun, comp).bloquants == listOf(Gardien.LECTURE_IMPOSSIBLE))
    cas("sortie vide : lecture impossible, jamais ok", Gardien.conditions("", "", "", comp).bloquants == listOf(Gardien.LECTURE_IMPOSSIBLE))
    cas("dpm illisible avec comptes lisibles : lecture impossible", Gardien.conditions(comptes4, users1, "erreur", comp).bloquants == listOf(Gardien.LECTURE_IMPOSSIBLE))
    cas("motif : Success", Gardien.motifSortiePose("Success: Device owner set to package ComponentInfo{...}") == "accepte")
    cas("motif : comptes", Gardien.motifSortiePose("java.lang.IllegalStateException: Not allowed to set the device owner because there are already some accounts on the device.") == Gardien.BLOQUE_COMPTES)
    cas("motif : utilisateurs", Gardien.motifSortiePose("Not allowed to set the device owner because there are already several users on the device.") == Gardien.BLOQUE_UTILISATEURS)
    cas("motif : déjà un propriétaire", Gardien.motifSortiePose("java.lang.IllegalStateException: Trying to set the device owner, but device owner is already set.") == Gardien.BLOQUE_AUTRE_PROPRIETAIRE)
    cas("motif : déjà configuré", Gardien.motifSortiePose("Not allowed to set the device owner because the device has already been provisioned.") == "deja_configure")
    cas("verdict : Success écrit mais pas gardien = non posé", Gardien.verdictPose(false, "accepte") == "non_pose_accepte")
    cas("verdict : gardien après = posé", Gardien.verdictPose(true, "refus") == "pose")
    cas("retrait complet", Gardien.verdictRetrait(false, false) == "retire")
    cas("retrait : admin reste", Gardien.verdictRetrait(false, true) == "retire_admin_reste")
    cas("retrait raté", Gardien.verdictRetrait(true, true) == "encore_gardien")
    println("Gardien (lot 2) : $ok réussies, $ko en échec")
    if (ko > 0) kotlin.system.exitProcess(1)
}
