// FermeurBlocs.kt — AIV ferme ses VRAIS événements en blocs chiffrés et signés (BD07, seconde moitié ; manifeste P3 v0.4b).
//
// Go d'Erick (29 nov. 2026) : « go pour blocs fermer dans aiv ». C'est un ESSAI de mesure :
//   * les blocs restent sur le téléphone (stockage privé, hors sauvegarde) ; AUCUN envoi réseau ;
//   * les clés (b) reprise et (c) secours sont des clés PUBLIQUES D'ESSAI, celles des vecteurs : un bloc d'essai ne se
//     déchiffre pas pour de vrai par la phrase de secours, et il n'est JAMAIS compté comme un vrai bloc ;
//   * chaque bloc est marqué « essai » dans l'index local (l'en-tête et l'entrée publique ont une liste fermée de champs) ;
//   * si la puce refuse un appel, on le note et on continue de surveiller : cette classe ne plante jamais AIV.
//
// Les octets du bloc viennent du code PARTAGÉ avec l'épreuve GitHub (`chaine/kotlin`, un seul exemplaire) :
// `Bloc`, `Fermeur`, `X25519` (le « XDH » d'Android 13+). Aucune dépendance tierce (règle d'AIV).
// Ce qui est propre à Android et reste ici : l'accès à la puce (Keystore), les fichiers, le minuteur, les mesures.
//
// Fichiers (dossier `chaine-essai`, dans noBackupFilesDir) :
//   en_cours.jsonl      lignes contenu/1 pas encore fermées (reprises au démarrage)
//   etat.json           prochain seq_bloc, empreinte du dernier bloc, dernier seq fermé
//   bloc-<n>.bin        le bloc chiffré          entree-<n>.txt   l'entrée publique signée (gardée sur place)
//   index.jsonl         une ligne par bloc (marquée essai) et le journal de ce qui a échoué
package com.jaivu.aiv.chaine

import aiv.chaine.Analyseur
import aiv.chaine.Bloc
import aiv.chaine.Envoi
import aiv.chaine.Envoyeur
import aiv.chaine.Fermeur
import android.content.Context
import android.os.BatteryManager
import android.os.Build
import android.os.SystemClock
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyInfo
import android.security.keystore.KeyProperties
import android.util.Log
import com.jaivu.aiv.coeur.HebergementGenere
import com.jaivu.aiv.coeur.Json
import java.io.File
import java.io.FileOutputStream
import java.net.URL
import java.util.Base64
import java.util.Properties
import javax.net.ssl.HttpsURLConnection
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec

class FermeurBlocs(private val contexte: Context, private val heureMuraleMs: () -> Long) {

    private val dossier = File(contexte.noBackupFilesDir, "chaine-essai")
    private val exec = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "aiv-blocs").also { it.isDaemon = true; it.priority = Thread.MIN_PRIORITY } }
    // BF19 : l'envoi a son PROPRE fil, pour qu'un réseau lent ne retarde jamais la fermeture d'un bloc.
    private val execEnvoi = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "aiv-envoi").also { it.isDaemon = true; it.priority = Thread.MIN_PRIORITY } }
    @Volatile private var envoyeur: Envoyeur? = null
    private val hasard = SecureRandom()

    // État (touché seulement par le fil `exec`)
    private val enCours = ArrayList<String>()
    private var premierMs = 0L
    private var seqBloc = 0L
    private var prec = "0".repeat(64)
    private var dernSeqFerme = -1L
    private var fermetures = 0L
    private var pret = false
    private var desactive = false
    private var niveauSignature = "?"
    private var niveauAes = "?"
    private var pubSignature = ByteArray(0)
    private var tel = ""

    // Clés PUBLIQUES D'ESSAI (celles des vecteurs de BD07) : ne protègent rien.
    private val pubReprise = Bloc.pubX25519(Bloc.unhex("41b83d061bbfa6c54ae46313801fb6dee58e65821dda1225998fe321cb2ca445"))
    private val pubSecours = Bloc.pubX25519(Bloc.unhex("b4c88db577b2bb29c144be576171bb8920858764733d477dc91c9de372c7b3e4"))

    /** Ce que le validateur d'AIV garantit d'une ligne `contenu/1` : lu avec le lecteur JSON d'AIV (pas org.json). */
    private val analyseur: Analyseur = { ligne ->
        try {
            val o = Json.analyserObjet(ligne)
            val h = o?.objet("horloge")
            val boot = h?.texte("boot_id")?.replace("-", "")
            val seq = o?.entier("seq"); val ms = h?.entier("elapsed_ms")
            if (o == null || boot == null || seq == null || ms == null || !Regex("[0-9a-f]{32}").matches(boot)) null
            else Fermeur.Info(seq, boot, ms, o.entier("utc_ms"))
        } catch (_: Throwable) { null }
    }

    // ------------------------------------------------------------------ entrées publiques
    /** Appelé après chaque ligne `contenu/1` écrite. Ne bloque pas, ne lève pas. */
    fun ajouter(ligne: String) {
        try { exec.execute { garde { recevoir(ligne) } } } catch (_: Throwable) { }
    }

    /** Au démarrage d'AIV : relit l'état, ferme ce qui restait (« au démarrage »), arme le minuteur. */
    fun demarrer() {
        try {
            exec.execute { garde {
                dossier.mkdirs()
                File(dossier, "LISEZMOI-ESSAI.txt").writeText("Blocs d'ESSAI de la chaîne AIV (BD07). Clés (b) et (c) = clés publiques d'essai. Envoyés au journal ESSAI de la passerelle (BF19), jamais comptés comme de vrais blocs.\n")
                lireEtat()
                lireEnCours()
                note("pret", "version" to "essai-4", "sdk" to Build.VERSION.SDK_INT, "modele" to Build.MODEL, "en_cours" to enCours.size, "seq_bloc" to seqBloc)
                if (preparerCles()) { preuvePuce(); preparerEnvoi() }
                mesureArgon2()
                if (enCours.isNotEmpty()) fermerTout("demarrage")
                exec.scheduleWithFixedDelay({ garde { minuteur() } }, 60, 60, TimeUnit.SECONDS)
                // Les blocs déjà fermés (versions d'avant) partent aussi ; puis un nouvel essai toutes les 10 minutes.
                try { execEnvoi.scheduleWithFixedDelay({ envoyerMaintenant() }, 30, 600, TimeUnit.SECONDS) } catch (_: Throwable) { }
            } }
        } catch (_: Throwable) { }
    }

    // ------------------------------------------------------------------ cœur
    private inline fun garde(f: () -> Unit) {
        try { f() } catch (t: Throwable) { try { note("erreur", "type" to t.javaClass.simpleName, "message" to (t.message ?: "").take(160)) } catch (_: Throwable) { } }
    }

    private fun recevoir(ligne: String) {
        if (desactive) return
        if (enCours.isEmpty()) premierMs = SystemClock.elapsedRealtime()
        enCours.add(ligne)
        FileOutputStream(File(dossier.also { it.mkdirs() }, "en_cours.jsonl"), true).use { it.write((ligne + "\n").toByteArray()) }
        if (enCours.size >= Fermeur.EVENEMENTS_MAX) fermerTout("taille")
    }

    private fun minuteur() {
        if (enCours.isNotEmpty() && SystemClock.elapsedRealtime() - premierMs >= Fermeur.DELAI_MAX_S * 1000L) fermerTout("delai")
    }

    /** Ferme les groupes de `enCours`. Raison « taille » : seulement les groupes pleins ; sinon tout. */
    private fun fermerTout(raison: String) {
        if (desactive || !preparerCles()) return
        val d = Fermeur.decouper(ArrayList(enCours), analyseur)
        if (d.refusees > 0) note("lignes_refusees", "nb" to d.refusees)
        var dernier: Long? = null
        for (g in d.groupes) {
            if (raison == "taille" && g.size < Fermeur.EVENEMENTS_MAX) break
            if (!fermerGroupe(g, raison)) break
            dernier = g.last().second.seq
        }
        if (dernier != null) {
            val reste = enCours.filter { (analyseur(it)?.seq ?: Long.MIN_VALUE) > dernSeqFerme }
            enCours.clear(); enCours.addAll(reste)
            ecrireEnCours()
            premierMs = SystemClock.elapsedRealtime()
        }
    }

    private fun fermerGroupe(g: List<Pair<String, Fermeur.Info>>, raison: String): Boolean {
        val t0 = SystemClock.elapsedRealtime()
        var msSig = 0L; var msEnv = 0L
        return try {
            val cleSig = cle("aiv.chaine.sig") as PrivateKey
            val cleAes = cle("aiv.chaine.aes") as SecretKey
            val f = Fermeur.fermer(g, tel, seqBloc, prec, heureMuraleMs() / 1000,
                { cleBloc, da -> val a = SystemClock.elapsedRealtime(); val r = envPuce(cleAes, cleBloc, da); msEnv += SystemClock.elapsedRealtime() - a; r },
                pubReprise, pubSecours, { k -> ByteArray(k).also { hasard.nextBytes(it) } },
                { m -> val a = SystemClock.elapsedRealtime(); val s = Signature.getInstance("Ed25519").also { it.initSign(cleSig); it.update(m) }.sign(); msSig += SystemClock.elapsedRealtime() - a; s })
            // Contrôle de relecture : l'enveloppe (a) doit rouvrir le bloc que l'on vient de fermer.
            val charge = Bloc.ouvrirAvec(f.bloc, Bloc.PUCE) { env, da -> ouvrirEnvPuce(cleAes, env, da) }
            check(charge.size > g.size) { "relecture_vide" }
            ecrireAtomique(File(dossier, "bloc-$seqBloc.bin"), f.bloc)
            ecrireAtomique(File(dossier, "entree-$seqBloc.txt"), f.entree)
            val duree = SystemClock.elapsedRealtime() - t0
            index("bloc", "essai" to true, "seq_bloc" to seqBloc, "h" to f.h, "nb" to f.nb, "prem_seq" to f.premSeq, "dern_seq" to f.dernSeq,
                "taille" to f.bloc.size, "raison" to raison)
            // Point de non-retour : l'état dit que ce bloc est fermé.
            seqBloc += 1; prec = f.h; dernSeqFerme = f.dernSeq; fermetures += 1
            ecrireEtat()
            note("fermeture", "seq_bloc" to (seqBloc - 1), "raison" to raison, "nb" to f.nb, "taille" to f.bloc.size, "duree_ms" to duree,
                "signature_ms" to msSig, "enveloppe_a_ms" to msEnv, "puce_signature" to niveauSignature, "puce_aes" to niveauAes)
            if (fermetures % 100L == 0L) batterie()
            preparerEnvoi(); envoyerBientot()
            true
        } catch (t: Throwable) {
            note("fermeture_echec", "raison" to raison, "type" to t.javaClass.simpleName, "message" to (t.message ?: "").take(160))
            false
        }
    }

    /**
     * Question de claude-termux (n° 1662) : la clé de signature est-elle VRAIMENT dans la puce ? Deux preuves indépendantes :
     * (1) KeyInfo.getSecurityLevel() de aiv.chaine.sig, en essayant les noms d'algorithme possibles du Keystore ;
     * (2) l'ATTESTATION : une clé témoin aiv.chaine.attest, créée avec la MÊME spécification plus un défi, dont le certificat
     *     porte l'extension 1.3.6.1.4.1.11129.2.1.17 (niveau d'attestation, niveau du KeyMint) signée par la puce elle-même.
     *     La clé déjà en service ne peut pas être attestée après coup (le défi se donne à la création).
     * Mesure seulement : rien n'en dépend. Si la clé est en LOGICIEL, ce n'est pas acceptable pour un vrai bloc.
     */
    private fun preuvePuce() {
        val ks = magasin()
        val k = ks.getKey("aiv.chaine.sig", null) as PrivateKey
        var niveau = "?"; var parAlgo = "aucun"; val essais = ArrayList<String>()
        for (algo in linkedSetOf(k.algorithm, "EC", "Ed25519", "EdDSA", "XDH")) {
            try {
                val i = KeyFactory.getInstance(algo, "AndroidKeyStore").getKeySpec(k, KeyInfo::class.java) as KeyInfo
                niveau = libelleNiveau(i.securityLevel); parAlgo = algo; break
            } catch (t: Throwable) { essais.add(algo + ":" + t.javaClass.simpleName) }
        }
        note("preuve_puce_keyinfo", "alias" to "aiv.chaine.sig", "niveau" to niveau, "par_algo" to parAlgo,
            "algo_cle" to k.algorithm, "classe" to k.javaClass.name.takeLast(60), "echecs" to essais.joinToString(" "))
        if (niveau != "?") niveauSignature = niveau
        try {
            if (!ks.containsAlias("aiv.chaine.attest")) {
                KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, "AndroidKeyStore").apply {
                    initialize(KeyGenParameterSpec.Builder("aiv.chaine.attest", KeyProperties.PURPOSE_SIGN)
                        .setAlgorithmParameterSpec(ECGenParameterSpec("ed25519")).setDigests(KeyProperties.DIGEST_NONE)
                        .setAttestationChallenge("aiv-attestation-essai-v1".toByteArray()).build())
                    generateKeyPair()
                }
            }
            val chaine = ks.getCertificateChain("aiv.chaine.attest")
            val feuille = chaine[0] as java.security.cert.X509Certificate
            val ext = feuille.getExtensionValue("1.3.6.1.4.1.11129.2.1.17")
            val (attest, keymint) = if (ext != null) niveauxAttestation(ext) else (-1L to -1L)
            fun nom(n: Long) = when (n) { 0L -> "LOGICIEL"; 1L -> "TEE"; 2L -> "STRONGBOX"; -1L -> "absente"; else -> "inconnu_$n" }
            note("preuve_puce_attestation", "longueur_chaine" to chaine.size, "attestation" to nom(attest), "keymint" to nom(keymint),
                "racine" to (chaine.last() as java.security.cert.X509Certificate).subjectX500Principal.name.take(120))
        } catch (t: Throwable) {
            note("preuve_puce_attestation", "erreur" to t.javaClass.simpleName, "message" to (t.message ?: "").take(120))
        }
    }

    /**
     * Argon2id de la phrase d'ESSAI (annexe v0.4, 3.10 : 64 Mio, t = 3, p = 1, v 0x13, sel « aiv-reprise-v1 », NFKD).
     * Une fois par version installée (64 Mio de mémoire à chaque fois). La graine doit être celle calculée sur GitHub.
     * Bouncy Castle : seule exception à la règle « aucune bibliothèque », décision d'Erick du 29 nov. 2026.
     */
    private fun mesureArgon2() {
        val drapeau = File(dossier, "argon2-mesure-" + versionInstallee() + ".fait")
        if (drapeau.exists()) return
        val phrase = "corpus munition énergie concert différer manuel vaccin superbe enchère hommage persil entendre"
        val attendu = "0a723884e2c3200704cf5929fa56bb3cf2aa8be294bceeca4bed447c3dad653c"
        try {
            val durees = ArrayList<Long>(); var graine = ByteArray(0)
            repeat(3) {
                val p = org.bouncycastle.crypto.params.Argon2Parameters.Builder(org.bouncycastle.crypto.params.Argon2Parameters.ARGON2_id)
                    .withVersion(org.bouncycastle.crypto.params.Argon2Parameters.ARGON2_VERSION_13)
                    .withIterations(3).withMemoryAsKB(65536).withParallelism(1).withSalt("aiv-reprise-v1".toByteArray()).build()
                val sortie = ByteArray(32)
                val t0 = SystemClock.elapsedRealtime()
                org.bouncycastle.crypto.generators.Argon2BytesGenerator().also { it.init(p) }
                    .generateBytes(java.text.Normalizer.normalize(phrase, java.text.Normalizer.Form.NFKD).toByteArray(Charsets.UTF_8), sortie)
                durees.add(SystemClock.elapsedRealtime() - t0); graine = sortie
            }
            durees.sort()
            note("argon2id", "essais" to 3, "mediane_ms" to durees[1], "max_ms" to durees[2], "cible_ms" to 3000,
                "graine_identique_github" to (Bloc.hex(graine) == attendu))
        } catch (t: Throwable) {
            note("argon2id", "erreur" to t.javaClass.simpleName, "message" to (t.message ?: "").take(120))
        }
        try { drapeau.writeText("1") } catch (_: Throwable) { }
    }

    private fun versionInstallee(): Long = try {
        val i = contexte.packageManager.getPackageInfo(contexte.packageName, 0)
        if (Build.VERSION.SDK_INT >= 28) i.longVersionCode else @Suppress("DEPRECATION") i.versionCode.toLong()
    } catch (_: Throwable) { 0L }

    /** Lit attestationSecurityLevel et keyMintSecurityLevel au début de KeyDescription (DER, Android Key Attestation). */
    private fun niveauxAttestation(ext: ByteArray): Pair<Long, Long> {
        var i = 0
        fun longueur(): Int { val b = ext[i++].toInt() and 255; if (b < 128) return b; var n = 0; repeat(b and 127) { n = (n shl 8) or (ext[i++].toInt() and 255) }; return n }
        fun entier(tag: Int): Long { check((ext[i++].toInt() and 255) == tag) { "der_$tag" }; val n = longueur(); var v = 0L; repeat(n) { v = (v shl 8) or (ext[i++].toLong() and 255) }; return v }
        check((ext[i++].toInt() and 255) == 0x04); longueur()          // OCTET STRING (getExtensionValue)
        check((ext[i++].toInt() and 255) == 0x30); longueur()          // KeyDescription ::= SEQUENCE
        entier(0x02)                                                   // attestationVersion
        val attest = entier(0x0A)                                      // attestationSecurityLevel
        entier(0x02)                                                   // keyMintVersion
        return attest to entier(0x0A)                                  // keyMintSecurityLevel
    }

    // ------------------------------------------------------------------ la puce
    private fun magasin(): KeyStore = KeyStore.getInstance("AndroidKeyStore").also { it.load(null) }
    private fun cle(alias: String) = magasin().getKey(alias, null)

    /** Crée (une fois) la clé de signature Ed25519 (TEE) et la clé AES de l'enveloppe (a) (StrongBox si possible). */
    private fun preparerCles(): Boolean {
        if (pret) return true
        if (Build.VERSION.SDK_INT < 33) { desactiver("android_avant_13_sans_ed25519_en_puce"); return false }
        return try {
            val ks = magasin()
            if (!ks.containsAlias("aiv.chaine.sig")) {
                KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, "AndroidKeyStore").apply {
                    initialize(KeyGenParameterSpec.Builder("aiv.chaine.sig", KeyProperties.PURPOSE_SIGN)
                        .setAlgorithmParameterSpec(ECGenParameterSpec("ed25519")).setDigests(KeyProperties.DIGEST_NONE).build())
                    generateKeyPair()
                }
            }
            if (!ks.containsAlias("aiv.chaine.aes")) {
                var fait = false
                for (strong in listOf(true, false)) {
                    try {
                        KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
                            init(KeyGenParameterSpec.Builder("aiv.chaine.aes", KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                                .setKeySize(256).setIsStrongBoxBacked(strong).build())
                            generateKey()
                        }
                        fait = true; break
                    } catch (t: Throwable) { note("cle_aes_essai", "strongbox" to strong, "type" to t.javaClass.simpleName) }
                }
                check(fait) { "cle_aes_impossible" }
            }
            pubSignature = ks.getCertificate("aiv.chaine.sig").publicKey.encoded.takeLast(32).toByteArray()
            tel = Fermeur.tel(pubSignature)
            niveauSignature = niveau(cle("aiv.chaine.sig") as PrivateKey, "EC")
            niveauAes = niveauAes(cle("aiv.chaine.aes") as SecretKey)
            pret = true
            note("cles", "puce_signature" to niveauSignature, "puce_aes" to niveauAes, "tel" to tel)
            true
        } catch (t: Throwable) { desactiver(t.javaClass.simpleName + ":" + (t.message ?: "").take(100)); false }
    }

    private fun desactiver(motif: String) { desactive = true; note("desactive", "motif" to motif) }

    private fun niveau(k: PrivateKey, algo: String): String = try {
        val i = KeyFactory.getInstance(k.algorithm, "AndroidKeyStore").getKeySpec(k, KeyInfo::class.java) as KeyInfo
        libelleNiveau(i.securityLevel)
    } catch (_: Throwable) { "?" }

    private fun niveauAes(k: SecretKey): String = try {
        val i = SecretKeyFactory.getInstance(k.algorithm, "AndroidKeyStore").getKeySpec(k, KeyInfo::class.java) as KeyInfo
        libelleNiveau(i.securityLevel)
    } catch (_: Throwable) { "?" }

    private fun libelleNiveau(n: Int) = when (n) {
        KeyProperties.SECURITY_LEVEL_STRONGBOX -> "STRONGBOX"
        KeyProperties.SECURITY_LEVEL_TRUSTED_ENVIRONMENT -> "TEE"
        KeyProperties.SECURITY_LEVEL_SOFTWARE -> "LOGICIEL"
        else -> "INCONNU"
    }

    /** Enveloppe (a) : iv (12, choisi par la puce) ‖ AES-GCM(clé de la puce, clé de bloc, DA ‖ 0x01). Même disposition que le bloc de référence. */
    private fun envPuce(cle: SecretKey, cleBloc: ByteArray, da: ByteArray): ByteArray {
        val c = Cipher.getInstance("AES/GCM/NoPadding"); c.init(Cipher.ENCRYPT_MODE, cle); c.updateAAD(da + byteArrayOf(Bloc.PUCE.toByte()))
        val ct = c.doFinal(cleBloc)
        check(c.iv.size == 12) { "iv_pas_12" }
        return c.iv + ct
    }

    private fun ouvrirEnvPuce(cle: SecretKey, env: ByteArray, da: ByteArray): ByteArray {
        val c = Cipher.getInstance("AES/GCM/NoPadding"); c.init(Cipher.DECRYPT_MODE, cle, GCMParameterSpec(128, env.copyOfRange(0, 12)))
        c.updateAAD(da + byteArrayOf(Bloc.PUCE.toByte()))
        return c.doFinal(env.copyOfRange(12, env.size))
    }

    // ------------------------------------------------------------------ BF19 : envoi à la passerelle (en direct, décision d'Erick)
    /** Fil `exec`, après preparerCles() : monte l'envoyeur avec la clé ÉPINGLÉE de la passerelle. Vide = pas d'envoi. */
    private fun preparerEnvoi() {
        if (envoyeur != null || HebergementGenere.PASSERELLE_HOTE.isEmpty()) return
        val clePasserelle = Envoi.Cle(HebergementGenere.PASSERELLE_ORIGINE, HebergementGenere.PASSERELLE_NOM_CLE, Base64.getDecoder().decode(HebergementGenere.PASSERELLE_CLE_B64))
        envoyeur = Envoyeur(HttpPasserelle(HebergementGenere.PASSERELLE_HOTE), HebergementGenere.PASSERELLE_JOURNAL, clePasserelle, pubSignature.copyOf(), pubReprise,
            { m -> Signature.getInstance("Ed25519").apply { initSign(cle("aiv.chaine.sig") as PrivateKey); update(m) }.sign() },
            lireEtatEnvoi(), { s -> lireBlocFerme(s) }, { heureMuraleMs() / 1000 }, { e -> ecrireEtatEnvoi(e) })
        note("envoi_pret", "hote" to HebergementGenere.PASSERELLE_HOTE, "journal" to HebergementGenere.PASSERELLE_JOURNAL, "tel" to tel)
    }

    private fun envoyerBientot() { try { execEnvoi.schedule({ envoyerMaintenant() }, 5, TimeUnit.SECONDS) } catch (_: Throwable) { } }

    /** Fil `execEnvoi` seulement. Le compte rendu passe par le fil `exec` (un seul écrivain de l'index). */
    private fun envoyerMaintenant() {
        val e = envoyeur ?: return
        val t0 = SystemClock.elapsedRealtime()
        val b = try { e.envoyer() } catch (t: Throwable) { Envoyeur.Bilan(0, false, "exception_" + t.javaClass.simpleName) }
        val ms = SystemClock.elapsedRealtime() - t0
        if (b.envoyes > 0 || b.refus != null)
            try { exec.execute { garde { note("envoi", "envoyes" to b.envoyes, "confirme" to b.confirme, "refus" to b.refus, "duree_ms" to ms) } } } catch (_: Throwable) { }
    }

    /** Un bloc fermé est prêt à partir quand son entrée ET ses octets sont écrits (l'état n'avance qu'après les deux). */
    private fun lireBlocFerme(seq: Long): Pair<ByteArray, ByteArray>? {
        val e = File(dossier, "entree-$seq.txt"); val b = File(dossier, "bloc-$seq.bin")
        return if (e.isFile && b.isFile) e.readBytes() to b.readBytes() else null
    }

    private fun lireEtatEnvoi(): Envoi.Etat {
        val f = File(dossier, "envoi.properties")
        val p = Properties().apply { if (f.isFile) f.inputStream().use { load(it) } }
        fun n(k: String, d: Long) = p.getProperty(k)?.toLongOrNull() ?: d
        return Envoi.Etat(p.getProperty("inscrit") == "1", n("prochain_seq", 0), n("derniere_index", -1), n("confirme_jusqua", -1))
    }

    private fun ecrireEtatEnvoi(e: Envoi.Etat) = ecrireAtomique(File(dossier, "envoi.properties"),
        ("inscrit=${if (e.inscrit) 1 else 0}\nprochain_seq=${e.prochainSeq}\nderniere_index=${e.derniereIndex}\nconfirme_jusqua=${e.confirmeJusqua}\n" +
            "hote=${HebergementGenere.PASSERELLE_HOTE}\njournal=${HebergementGenere.PASSERELLE_JOURNAL}\n").toByteArray())

    /** HTTPS vers la SEULE passerelle prévue au build : hôte exact, port 443, pas de redirection, réponses plafonnées. */
    private class HttpPasserelle(private val hote: String) : Envoi.Http {
        private fun ouvrir(chemin: String): HttpsURLConnection {
            require(Regex("^/v1/[a-z][a-z-]{0,30}/[a-z0-9/-]{1,120}$").matches(chemin)) { "chemin" }
            val u = URL("https", hote, 443, chemin)
            check(u.host == hote && u.protocol == "https") { "hote" }
            return (u.openConnection() as HttpsURLConnection).apply {
                connectTimeout = 15_000; readTimeout = 60_000; instanceFollowRedirects = false; useCaches = false
            }
        }
        private fun lire(c: HttpsURLConnection): Envoi.Reponse = try {
            val code = c.responseCode
            val flux = if (code < 400) c.inputStream else c.errorStream
            val octets = flux?.use { f -> val tampon = java.io.ByteArrayOutputStream(); val t = ByteArray(8192); var total = 0
                while (true) { val n = f.read(t); if (n < 0) break; total += n; check(total <= 65_536) { "reponse_trop_grande" }; tampon.write(t, 0, n) }
                tampon.toByteArray() } ?: ByteArray(0)
            Envoi.Reponse(code, octets)
        } finally { c.disconnect() }
        override fun get(chemin: String) = lire(ouvrir(chemin).apply { requestMethod = "GET" })
        override fun post(chemin: String, corps: ByteArray, type: String) = lire(ouvrir(chemin).apply {
            requestMethod = "POST"; doOutput = true; setRequestProperty("content-type", type); setFixedLengthStreamingMode(corps.size)
            outputStream.use { it.write(corps) }
        })
    }

    // ------------------------------------------------------------------ fichiers
    private fun ecrireAtomique(f: File, octets: ByteArray) {
        val tmp = File(f.parentFile, f.name + ".tmp")
        FileOutputStream(tmp).use { it.write(octets); it.fd.sync() }
        check(tmp.renameTo(f)) { "renommage_impossible" }
    }

    private fun lireEtat() {
        val f = File(dossier, "etat.json"); if (!f.exists()) return
        val o = Json.analyserObjet(f.readText()) ?: return
        seqBloc = o.entier("seq_bloc") ?: 0L; prec = o.texte("prec") ?: prec; dernSeqFerme = o.entier("dern_seq") ?: -1L
        fermetures = o.entier("fermetures") ?: 0L
    }

    private fun ecrireEtat() = ecrireAtomique(File(dossier, "etat.json"),
        "{\"dern_seq\":$dernSeqFerme,\"fermetures\":$fermetures,\"prec\":\"$prec\",\"seq_bloc\":$seqBloc}".toByteArray())

    private fun lireEnCours() {
        val f = File(dossier, "en_cours.jsonl"); if (!f.exists()) return
        f.readLines().filter { it.isNotBlank() && (analyseur(it)?.seq ?: Long.MIN_VALUE) > dernSeqFerme }.forEach { enCours.add(it) }
        premierMs = SystemClock.elapsedRealtime()
    }

    private fun ecrireEnCours() = ecrireAtomique(File(dossier, "en_cours.jsonl"), enCours.joinToString("") { it + "\n" }.toByteArray())

    // ------------------------------------------------------------------ mesures (logcat AIV_PUCE + index)
    private fun json(type: String, kv: Array<out Pair<String, Any?>>): String =
        "{\"mesure\":\"$type\"" + kv.joinToString("") { (k, v) -> ",\"$k\":" + (if (v is String) Json.chaine(v) else v.toString()) } + "}"

    private fun note(type: String, vararg kv: Pair<String, Any?>) {
        val s = json(type, kv); Log.i("AIV_PUCE", s)
        try { FileOutputStream(File(dossier.also { it.mkdirs() }, "index.jsonl"), true).use { it.write((s + "\n").toByteArray()) } } catch (_: Throwable) { }
    }

    private fun index(type: String, vararg kv: Pair<String, Any?>) {
        FileOutputStream(File(dossier, "index.jsonl"), true).use { it.write((json(type, kv) + "\n").toByteArray()) }
    }

    private fun batterie() {
        val bm = contexte.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager ?: return
        note("batterie", "fermetures" to fermetures, "niveau_pct" to bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY),
            "courant_ua" to bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW),
            "charge_uah" to bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER))
    }
}
