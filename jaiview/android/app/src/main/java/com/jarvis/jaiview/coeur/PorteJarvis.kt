package com.jarvis.jaiview.coeur

import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import androidx.annotation.RequiresApi
import com.jaivu.porte.DocumentReglages
import com.jaivu.porte.Horloge
import com.jaivu.porte.Instant
import com.jaivu.porte.PorteLocale
import com.jaivu.porte.Signeur
import com.jarvis.jaiview.porte.CoeurPorte
import org.json.JSONObject
import java.io.File
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.Signature
import java.security.spec.ECGenParameterSpec

/**
 * La porte EN PROCESSUS (série jarvis), à la place du guichet HTTP : aucun réseau.
 *  - Stockage : filesDir/<dossier_porte>, ajout seul, fichiers neufs atomiques.
 *  - Horloge : boot_id + elapsedRealtime (référence) ; l'heure UTC sert seulement au `ts` signé.
 *  - Clé de la porte : Ed25519 née dans le Keystore (alias de la config), propre à la porte, sans
 *    empreinte (la porte signe chaque réponse).
 *  - Journaliste : file des actes avant/après, en ajout seul (remise à AIV : plus tard).
 *  - Postes : absents.
 * Ancrage : SHA-256 complet de la clé publique d'Erick (CleProprietaire). Sans elle : fermée.
 * Toujours appelée HORS du fil principal (lecture de fichiers, Keystore).
 */
object PorteJarvis {
    data class Conf(
        val dossierPorte: String, val dossierActes: String, val nomActes: String, val dossierImport: String,
        val registreImport: String, val fichierDepot: String, val aliasCle: String, val valeurs: String,
        val modeleNomTable: String, val fichierBootId: String,
        /** 0.17.1 : membre externe → alias Keystore de SA clé neuve (désignée par la série signée, champ clesExternes). */
        val clesExternes: Map<String, String> = emptyMap(),
        /** 0.17.2 : taille max signable par le Keystore (config signature_max_octets). */
        val signatureMax: Int = Int.MAX_VALUE,
    )

    private val NOM = Regex("^[A-Za-z0-9._-]{1,80}$")
    private val CHEMIN = Regex("^[A-Za-z0-9._-]{1,80}(/[A-Za-z0-9._-]{1,80}){0,3}$")
    private val ALIAS = Regex("^[a-z][a-z0-9_]{2,63}$")
    const val MOTIF_SANS_CLE = "cle_proprietaire_absente"
    const val MOTIF_ANDROID = "android_trop_ancien"
    const val MOTIF_CONFIG = "config_porte_locale_absente"

    @Volatile private var ctxApp: Context? = null
    @Volatile private var coeur: CoeurPorte? = null
    @Volatile var motifAbsence: String = MOTIF_CONFIG; private set

    fun init(c: Context) { ctxApp = c.applicationContext }

    /**
     * Construit la porte en arrière-plan au lancement : elle existe AVANT la première enveloppe signée
     * (sinon une lecture signée juste avant son démarrage serait refusée « hors_delai »).
     * Rien n'est signé par Erick ici : seule la clé de la porte est créée si elle manque.
     */
    fun demarrer(c: Context) { init(c); if (conf(c) != null) Thread { coeur() }.start() }

    /**
     * La configuration EN VIGUEUR : celle des assets, dont les membres externes sont fusionnés avec les ajouts et
     * retraits d'Erick (MembresExternes, 3 déc. 2026). Tous les usages (série signée, connecteurs, réveil) passent ici.
     */
    fun conf(c: Context): Conf? = confOrigine(c)?.let { o ->
        o.copy(clesExternes = com.jarvis.jaiview.porte.MembresAjoutes.cles(MembresExternes.etat(c), o.clesExternes, o.aliasCle))
    }

    /** Lecture stricte de assets/porte-locale.json ; null si absente ou hors forme (série jaivu : absente). */
    fun confOrigine(c: Context): Conf? = try {
        val o = JSONObject(c.assets.open("porte-locale.json").bufferedReader().use { it.readText() })
        require(o.getString("schema") == "jarvis-porte-locale/1")
        fun n(k: String) = o.getString(k).also { require(NOM.matches(it) && it != "." && it != "..") }
        fun ch(k: String) = o.getString(k).also { require(CHEMIN.matches(it) && !it.split('/').any { s -> s == "." || s == ".." }) }
        val modele = o.getString("modele_nom_table")
        require(CHEMIN.matches(modele.replace("%d", "0")) && modele.split("%d").size == 2)
        val boot = o.getString("fichier_boot_id"); require(boot.startsWith("/proc/") && !boot.contains(".."))
        Conf(n("dossier_porte"), n("dossier_actes"), n("nom_actes"), n("dossier_import"), ch("nom_registre_import"),
            n("fichier_depot"), o.getString("alias_cle_porte").also { require(ALIAS.matches(it)) }, n("valeurs_reglages"), modele, boot,
            o.optJSONObject("cles_externes")?.let { ce ->
                ce.keys().asSequence().associateWith { m -> ce.getString(m) }.also { mm ->
                    require(mm.all { (m, a) -> com.jaivu.porte.Identites.nomValide(m) && ALIAS.matches(a) && a != o.getString("alias_cle_porte") } && mm.values.toSet().size == mm.size)
                }
            } ?: emptyMap(),
            o.getInt("signature_max_octets").also { require(it in 1024..(1 shl 20)) })
    } catch (_: Exception) { null }

    /** 0.18.0 : borne de signature du Keystore (config), lue une fois ; sans config (série jaivu) : aucune. */
    @Volatile private var borne: Int = 0
    fun signatureMax(): Int {
        if (borne > 0) return borne
        val c = ctxApp ?: return Int.MAX_VALUE
        return (conf(c)?.signatureMax ?: Int.MAX_VALUE).also { borne = it }
    }

    fun disponible(c: Context): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && conf(c) != null

    /** La porte de ce processus, construite au premier usage. Null = pas de porte (motif dans [motifAbsence]). */
    @Synchronized fun coeur(): CoeurPorte? {
        coeur?.let { return it }
        val c = ctxApp ?: return null
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) { motifAbsence = MOTIF_ANDROID; return null }
        val conf = conf(c) ?: run { motifAbsence = MOTIF_CONFIG; return null }
        val pub = CleProprietaire.publiqueBrute() ?: run { motifAbsence = MOTIF_SANS_CLE; return null }
        return try {
            val h = HorlogeAndroid(conf.fichierBootId)
            val k = SigneurKeystore(conf.aliasCle, conf.signatureMax)
            k.publique() // la clé de la porte existe (créée une fois) avant d'ouvrir quoi que ce soit
            CoeurPorte(c.filesDir, conf.dossierPorte, conf.dossierActes, conf.nomActes, DocumentReglages.empreinteCle(pub), h, k)
                .also { coeur = it }
        } catch (e: Exception) {
            // Jamais de plantage : le motif s'affiche dans Compte > Porte locale.
            motifAbsence = "porte_locale_erreur_" + e.javaClass.simpleName; null
        }
    }

    /** L'envoi en processus : octets canoniques → réponse JSON (signée par la porte si elle est ouverte). */
    fun repondre(brut: ByteArray): ByteArray {
        val c = coeur() ?: throw Guichet.Echec("porte_locale_absente_$motifAbsence")
        return c.repondre(brut).also { rep -> ctxApp?.let { Suivi.avis(it, rep) } }
    }

    /**
     * 0.17.1 : la clé EN VIGUEUR d'un membre externe désignée par la série signée (`clesExternes`), si la porte
     * de ce processus est prête et ouverte (sans rien construire : sûr sur le fil principal). Null = la table fait foi.
     */
    fun cleExterneEnVigueur(nom: String): ByteArray? =
        coeur?.porte?.actuelle()?.r?.clesExternes?.get(nom)?.let { java.util.Base64.getDecoder().decode(it) }?.takeIf { it.size == 32 }

    /** Les modèles permis de la série en vigueur (porte de ce processus, prête et ouverte) ; null sinon. */
    fun modelesPermisEnVigueur(): List<String>? = coeur?.porte?.actuelle()?.r?.modelesPermis

    fun ouverte(): Boolean = coeur()?.porte?.ouverte() == true
    /** Sans rien construire (fil principal) : faux tant que la porte n'est pas prête. */
    fun ouverteSiPrete(): Boolean = coeur?.porte?.ouverte() == true
    fun motif(): String = coeur()?.porte?.motifFermeture ?: motifAbsence
    fun porte(): PorteLocale? = coeur()?.porte

    /**
     * La clé de porte qui fait foi (32 octets) : `clePorte` de la série signée par l'empreinte d'Erick,
     * sinon celle de la table. Lue dans la porte de CE processus, qui a déjà vérifié la série. Null si fermée.
     */
    /**
     * AG04 (n° 2239) : le signeur Keystore d'un membre externe, SEULEMENT si sa clé est celle que la série signée par Erick
     * désigne (clesExternes) ; sinon null (jamais servi au nom d'un autre).
     */
    fun signeurExterne(c: Context, membre: String): Signeur? {
        val conf = conf(c) ?: return null
        val alias = conf.clesExternes[membre] ?: return null
        coeur() ?: return null   // la porte de ce processus, construite au besoin (cleExterneEnVigueur ne construit rien)
        val enVigueur = cleExterneEnVigueur(membre) ?: return null
        val s = try { SigneurKeystore(alias, conf.signatureMax) } catch (_: Exception) { return null }
        return if (java.security.MessageDigest.isEqual(s.publique(), enVigueur)) s else null
    }

    fun clePorteEnVigueur(): ByteArray? = coeur()?.porte?.clePorte()?.first?.let { java.util.Base64.getDecoder().decode(it) }?.takeIf { it.size == 32 }

    /** Prépare la série à faire signer, à partir des valeurs livrées et de la table DÉJÀ signée du téléphone. */
    fun preparer(ctx: Context): CoeurPorte.Preparation {
        val c = coeur() ?: throw Guichet.Echec("porte_locale_absente_$motifAbsence")
        val conf = conf(ctx)!!
        val (resume, octets) = CleProprietaire.derniereTable(ctx) ?: throw Guichet.Echec("aucune_table_signee")
        val sig = File(CleProprietaire.dossierRemise(ctx), "table-serie-${resume.serie}.json.sig").readBytes()
        // 3 déc. : tout membre externe (table, ajouté, ou serveur MCP créé ici) devient un modèle permis des postes.
        val modelesExternes = (conf.clesExternes.keys + MembresExternes.externesDeLaTable(ctx) + ServeursMcp.liste(ctx).map { it.nom }).toSortedSet()
        val valeurs = com.jarvis.jaiview.porte.MembresAjoutes.avecModelesExternes(ctx.assets.open(conf.valeurs).use { it.readBytes() }, modelesExternes)
        // 3 déc. : seuls les membres « externe » dans la table signée entrent dans la série (sinon la porte refuse
        // TOUTE la série : un membre ajouté mais pas encore coché bloquerait aussi les modèles, etc.).
        val externes = conf.clesExternes.filterKeys { MembresExternes.typeDansTable(ctx, it) == "externe" }
        return c.preparer(valeurs, CleProprietaire.publiqueBrute()!!, octets, sig, resume.serie.toLong(), conf.modeleNomTable, clesExternes(conf.copy(clesExternes = externes)))
    }

    /**
     * 0.17.1 : la clé publique de chaque membre externe configuré, née dans le Keystore (non exportable,
     * créée une fois, jamais écrasée). Elle servira au futur serveur qui signera AU NOM de ce membre.
     */
    fun clesExternes(conf: Conf): Map<String, String> =
        conf.clesExternes.mapValues { (_, alias) -> java.util.Base64.getEncoder().encodeToString(SigneurKeystore(alias, conf.signatureMax).publique()) }

    /** Après l'empreinte d'Erick (30 s) : signe les octets montrés avec SA clé, puis propose la série. */
    fun signerEtProposer(p: CoeurPorte.Preparation): PorteLocale.Resultat {
        val c = coeur() ?: throw Guichet.Echec("porte_locale_absente_$motifAbsence")
        val sig = java.util.Base64.getDecoder().decode(CleProprietaire.signerOctets(p.octetsASigner))
        return c.proposer(p, sig)
    }

    /** Horloge de l'appareil : boot_id + elapsedRealtime ; UTC indicatif. */
    private class HorlogeAndroid(private val fichierBoot: String) : Horloge {
        private val boot: String by lazy {
            try { File(fichierBoot).readText().trim().takeIf { Regex("^[0-9a-f-]{8,64}$").matches(it) } } catch (_: Exception) { null }
                ?: "boot_count:" + (ctxApp?.let { android.provider.Settings.Global.getInt(it.contentResolver, android.provider.Settings.Global.BOOT_COUNT, -1) } ?: -1)
        }
        override fun maintenant() = Instant(boot, SystemClock.elapsedRealtime(), System.currentTimeMillis() / 1000)
    }

    /** La clé de la porte dans le Keystore (non exportable). Créée une fois si absente ; jamais écrasée. */
    private class SigneurKeystore(private val alias: String, private val max: Int) : Signeur {
        override fun octetsMax(): Int = max
        private fun ks() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        private val pub: ByteArray by lazy {
            val k = ks()
            if (!k.containsAlias(alias)) creer()
            val spki = k.getCertificate(alias).publicKey.encoded
            require(spki.size == 44) { "clé de porte inattendue" }
            spki.copyOfRange(12, 44)
        }
        @RequiresApi(Build.VERSION_CODES.TIRAMISU)
        private fun creer() {
            val spec = KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_SIGN)
                .setAlgorithmParameterSpec(ECGenParameterSpec("ed25519"))
                .setDigests(KeyProperties.DIGEST_NONE)
                .build()
            KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, "AndroidKeyStore").apply { initialize(spec) }.generateKeyPair()
        }
        override fun publique(): ByteArray = pub.copyOf()
        override fun signer(octets: ByteArray): ByteArray {
            pub
            val k = ks().getKey(alias, null) as PrivateKey
            return Signature.getInstance("Ed25519").run { initSign(k); update(octets); sign() }
        }
        override fun toString() = "SigneurKeystore(clé non affichée)"
    }
}
