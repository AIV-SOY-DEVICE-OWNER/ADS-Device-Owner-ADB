// Collecteur.kt — ce qu'AIV observe réellement, sans privilège, sans contenu.
//
// CE QU'AIV PEUT VOIR, ET CE QU'IL NE PEUT PAS VOIR (à lire avant d'ajouter une ligne)
// AIV n'est pas Device Owner (c'est ADS) et n'a pas `READ_LOGS`. Il ne lit donc PAS
// logcat, et il ne peut pas savoir qu'une application a planté ou a été tuée par le
// système. Ce qu'il observe, sans aucune permission dangereuse :
//
//   * l'écran : `ACTION_SCREEN_ON` / `ACTION_SCREEN_OFF` (broadcasts système, aucune
//     permission) ;
//   * le verrouillage : `KeyguardManager.isKeyguardLocked` (lisible) et
//     `ACTION_USER_PRESENT` ;
//   * les installations et désinstallations : `ACTION_PACKAGE_ADDED` /
//     `ACTION_PACKAGE_REMOVED` avec un schéma `package` (aucune permission, mais il
//     faut déclarer un `<queries>` minimal — voir le manifeste) ;
//   * le débogage sans fil : `Settings.Global.ADB_ENABLED` (lisible) ;
//   * le Device Owner : `DevicePolicyManager.getDeviceOwner` (lisible) ;
//   * son propre tunnel VPN, sa propre file, ses propres envois.
//
// CE QUE CES OBSERVATIONS NE CONTIENNENT PAS
//  - `ACTION_PACKAGE_ADDED` donne un nom de paquet technique. C'est le NOM du paquet,
//    pas le nom de l'application, pas son contenu, pas sa liste de données. Un paquet
//    est une identité technique publique (visible dans les réglages du téléphone) —
//    et c'est ce que l'analyseur attend (rôle `paquet`).
//  - `ACTION_SCREEN_ON` ne donne rien : seulement l'instant monotone.
//  - Un déverrouillage ne dit pas qui a déverrouillé ni comment, et ne donne jamais
//    accès au contenu affiché.
//
// LE RYTHME
// La période de collecte vient du fichier (`collecte_periode_ms`). Les événements
// « poussés » (broadcasts) sont écrits dès réception ; les événements « sondés »
// (état d'écran, verrouillage, débogage, Device Owner) sont relus à chaque passe et
// n'écrivent QUE si l'état a CHANGÉ. Sans cette comparaison, un téléphone immobile
// produirait un événement par minute pour rien : c'est exactement le journal qui
// gonfle dont Erick ne veut plus.
package com.jaivu.aiv.collecte

import android.app.KeyguardManager
import android.app.admin.DevicePolicyManager
import android.content.Context
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import com.jaivu.aiv.coeur.ConfigAiv
import com.jaivu.aiv.coeur.Donnees
import com.jaivu.aiv.coeur.FabriqueEvenement
import com.jaivu.aiv.coeur.ResultatFabrication
import com.jaivu.aiv.coeur.TrioContrat

/** Ce que l'état sondé a de différent depuis la dernière passe. */
data class ChangementsEtat(
    val ecranAllume: Boolean? = null,
    val verrouille: Boolean? = null,
    val adbActif: Boolean? = null,
    val deviceOwner: String? = null
) {
    /** Vrai si au moins un changement mérite un événement. */
    fun vide(): Boolean =
        ecranAllume == null && verrouille == null && adbActif == null && deviceOwner == null
}

/**
 * Collecteur : lit l'état du téléphone et fabrique les événements correspondants.
 *
 * @param context contexte d'application
 * @param config configuration validée
 * @param fabrique fabrique d'événements (horloge et `event_id` injectés)
 */
class Collecteur(
    context: Context,
    private val config: ConfigAiv,
    private val fabrique: FabriqueEvenement
) {

    private val appContext: Context = context.applicationContext

    // État précédent, en mémoire seulement : au redémarrage, on réémet l'état courant
    // (c'est un fait, pas un doublon).
    private var dernierEcranAllume: Boolean? = null
    private var dernierVerrouille: Boolean? = null
    private var dernierAdbActif: Boolean? = null
    private var dernierDeviceOwner: String? = null

    /** Événements produits lors de la dernière passe (compteur de diagnostic). */
    var produits: Long = 0L
        private set

    /** Événements refusés par le codec (anomalie de programmation, comptée). */
    var refuses: Long = 0L
        private set

    /**
     * Une passe de sondage : lit l'état, compare, émet ce qui a changé.
     *
     * @param emettre fonction d'écriture (fournie par le service : elle gère la file et
     *        la borne). Elle reçoit l'événement fabriqué.
     */
    fun passer(emettre: (ResultatFabrication.Ok) -> Unit) {
        val changements = detecterChangements()
        if (!changements.vide()) {
            forcerEtatCourant()
        }
        // Écran
        when (changements.ecranAllume) {
            true -> emettreSiPossible("ecran_change", Donnees.etat("allume"), emettre)
            false -> emettreSiPossible("ecran_change", Donnees.etat("eteint"), emettre)
            null -> Unit
        }
        // Verrouillage
        when (changements.verrouille) {
            true -> emettreSiPossible("ecran_verrouille", Donnees.etat("verrouille"), emettre)
            false -> emettreSiPossible("ecran_verrouille", Donnees.etat("deverrouille"), emettre)
            null -> Unit
        }
        // Débogage sans fil (un outil du propriétaire en a besoin : on CONSTATE)
        when (changements.adbActif) {
            true -> emettreSiPossible("debogage_sans_fil_actif", Donnees.etat("actif"), emettre)
            false -> emettreSiPossible("debogage_sans_fil_actif", Donnees.etat("inactif"), emettre)
            null -> Unit
        }
        // Device Owner : c'est ADS qui doit l'être. Un autre paquet est un signal grave.
        val proprietaire = changements.deviceOwner
        if (proprietaire != null) {
            val libelle = when (proprietaire) {
                TrioContrat.ADS_PAQUET -> "ads"
                "" -> "aucun"
                else -> "autre"
            }
            emettreSiPossible("device_owner_change", Donnees.etat(libelle), emettre)
        }
    }

    /**
     * Événement poussé : une installation. Le nom de paquet est le NOM TECHNIQUE
     * qu'Android déclare — jamais un libellé d'application.
     *
     * @param paquet nom de paquet technique (validé par le codec)
     */
    fun installation(paquet: String?, emettre: (ResultatFabrication.Ok) -> Unit) {
        if (paquet == null) return
        // AIV est un outil du propriétaire : on ne le signale pas comme une nouveauté
        // inquiétante. Il reste dans le journal (c'est un fait), mais sans gravité
        // relevée.
        emettreSiPossible("application_installee", emptyMap(), emettre, paquet = paquet)
    }

    /**
     * Événement poussé : une désinstallation.
     *
     * @param paquet nom de paquet technique
     * @param remplacement vrai si Android signale un remplacement (mise à jour)
     */
    fun desinstallation(paquet: String?, remplacement: Boolean, emettre: (ResultatFabrication.Ok) -> Unit) {
        if (paquet == null) return
        // Une mise à jour n'est pas une disparition : on ne l'écrit pas comme telle.
        if (remplacement) return
        emettreSiPossible("application_desinstallee", emptyMap(), emettre, paquet = paquet)
    }

    /**
     * Événement poussé : l'écran s'est allumé ou éteint (broadcast).
     *
     * @param allume vrai si l'écran vient de s'allumer
     */
    fun ecran(allume: Boolean, emettre: (ResultatFabrication.Ok) -> Unit) {
        // On met à jour l'état mémorisé pour que la prochaine passe ne le réémette pas.
        dernierEcranAllume = allume
        emettreSiPossible(
            "ecran_change",
            Donnees.etat(if (allume) "allume" else "eteint"),
            emettre
        )
    }

    /** Événement poussé : le téléphone a été déverrouillé par le propriétaire. */
    fun deverrouille(emettre: (ResultatFabrication.Ok) -> Unit) {
        dernierVerrouille = false
        emettreSiPossible("ecran_verrouille", Donnees.etat("deverrouille"), emettre)
    }

    // ------------------------------------------------------------------ état

    /** État d'écran courant, ou null si le système ne le dit pas. */
    fun ecranAllume(): Boolean? = try {
        val gestion = appContext.getSystemService(Context.POWER_SERVICE) as? PowerManager
        gestion?.isInteractive
    } catch (_: Exception) {
        null
    }

    /** Verrouillage courant, ou null si le système ne le dit pas. */
    fun verrouille(): Boolean? = try {
        val gestion = appContext.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
        gestion?.isKeyguardLocked
    } catch (_: Exception) {
        null
    }

    /** Vrai si le débogage sans fil (ADB) est activé, ou null si illisible. */
    fun adbActif(): Boolean? = try {
        Settings.Global.getInt(appContext.contentResolver, Settings.Global.ADB_ENABLED, 0) != 0
    } catch (_: Exception) {
        null
    }

    /**
     * Paquet Device Owner, ou null si illisible. Une chaîne vide signifie « aucun
     * Device Owner » : c'est un fait distinct de « je ne sais pas ».
     */
    fun deviceOwner(): String? = try {
        val gestion = appContext.getSystemService(Context.DEVICE_POLICY_SERVICE) as? DevicePolicyManager
        if (gestion == null) null else try { (gestion.javaClass.getMethod("getDeviceOwner").invoke(gestion) as? String) ?: "" } catch (_: Exception) { null }
    } catch (_: Exception) {
        null
    }

    /**
     * Compare l'état courant à l'état mémorisé. Rend ce qui a CHANGÉ : c'est ce qui
     * évite d'écrire un événement par minute sur un téléphone immobile.
     */
    fun detecterChangements(): ChangementsEtat {
        val ecran = ecranAllume()
        val verrou = verrouille()
        val adb = adbActif()
        val proprietaire = deviceOwner()
        return ChangementsEtat(
            ecranAllume = if (ecran != null && ecran != dernierEcranAllume) ecran else null,
            verrouille = if (verrou != null && verrou != dernierVerrouille) verrou else null,
            adbActif = if (adb != null && adb != dernierAdbActif) adb else null,
            deviceOwner = if (proprietaire != null && proprietaire != dernierDeviceOwner) proprietaire else null
        )
    }

    /** Mémorise l'état courant comme référence pour la prochaine comparaison. */
    private fun forcerEtatCourant() {
        dernierEcranAllume = ecranAllume()
        dernierVerrouille = verrouille()
        dernierAdbActif = adbActif()
        dernierDeviceOwner = deviceOwner()
    }

    /** Réinitialise la mémoire d'état (après un redémarrage : tout est nouveau). */
    fun reinitialiserMemoire() {
        dernierEcranAllume = null
        dernierVerrouille = null
        dernierAdbActif = null
        dernierDeviceOwner = null
    }

    // ------------------------------------------------------------------ émission

    private fun emettreSiPossible(
        evenement: String,
        donnees: Map<String, com.jaivu.aiv.coeur.ValeurJson>,
        emettre: (ResultatFabrication.Ok) -> Unit,
        paquet: String? = null
    ) {
        when (val resultat = fabrique.creer(evenement, paquet = paquet, donnees = donnees)) {
            is ResultatFabrication.Ok -> {
                produits += 1
                emettre(resultat)
            }
            is ResultatFabrication.Refus -> {
                // Un refus ici est une anomalie de PROGRAMMATION (l'appelant a demandé une
                // donnée que le catalogue n'autorise pas). On la compte : c'est un
                // défaut à corriger, pas un cas d'exécution.
                refuses += 1
            }
        }
    }

    /** Résumé publiable : que des compteurs. */
    fun resume(): String = "produits=$produits refuses=$refuses"

    companion object {
        /** Actions système écoutées par le manifeste (rappel, pas une configuration). */
        const val ACTION_ECRAN_ALLUME = android.content.Intent.ACTION_SCREEN_ON

        /** Action système : écran éteint. */
        const val ACTION_ECRAN_ETEINT = android.content.Intent.ACTION_SCREEN_OFF

        /** Action système : téléphone déverrouillé. */
        const val ACTION_UTILISATEUR_PRESENT = android.content.Intent.ACTION_USER_PRESENT

        /** Action système : application installée. */
        const val ACTION_PAQUET_AJOUTE = android.content.Intent.ACTION_PACKAGE_ADDED

        /** Action système : application retirée. */
        const val ACTION_PAQUET_RETIRE = android.content.Intent.ACTION_PACKAGE_REMOVED

        /** Vrai si l'appareil est assez récent pour la variante moderne des API de paquets. */
        fun moderne(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
    }
}