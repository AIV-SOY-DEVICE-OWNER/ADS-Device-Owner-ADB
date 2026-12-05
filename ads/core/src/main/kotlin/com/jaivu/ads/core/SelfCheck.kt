package com.jaivu.ads.core

import com.jaivu.ads.core.crypto.AdsConfig
import com.jaivu.ads.core.crypto.BadgeCertificate
import com.jaivu.ads.core.crypto.ConfigError
import com.jaivu.ads.core.crypto.ConfigReader
import com.jaivu.ads.core.crypto.ConfigResult
import com.jaivu.ads.core.crypto.Der
import com.jaivu.ads.core.crypto.HostAllowList
import com.jaivu.ads.core.crypto.IdCryptoCore
import com.jaivu.ads.core.crypto.IdDomain
import com.jaivu.ads.core.crypto.Normalize
import com.jaivu.ads.core.crypto.PiiGuard
import com.jaivu.ads.core.provisioning.ProvisioningQr
import java.security.KeyPairGenerator
import java.security.spec.ECGenParameterSpec
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * Auto-vérification de `:core` — `./gradlew :core:run`.
 *
 * Aucune dépendance de test : JUnit est sous EPL-1.0, licence exclue du plan commercial. Sort en
 * code 1 si une vérification échoue : utilisable en CI.
 *
 * DEUXIÈME PASSE — correction de symboles. La version précédente appelait quatre symboles qui
 * n'existaient nulle part (`Sources.ADS_GUARDIAN`, `Sources.all`, `Kinds.SECURITY_EVENT`,
 * `IdCryptoCore.ID_HEX_LENGTH`) : le module ne compilait donc pas, et la SEULE vérification
 * automatisée du poste était morte. Ce fichier n'utilise désormais que des déclarations réelles :
 *   - [Sources.ADS], [Sources.ALL], [Sources.API_ACCEPTED], [Sources.isValid] ;
 *   - [Kinds.EVENT], [Kinds.SECURITY_LOGGING_ON] (le détail est TOUJOURS dans `kind`) ;
 *   - [IdCryptoCore.LENGTH], [IdCryptoCore.looksLikeDigest] ;
 *   - le vocabulaire figé « digest » (étape 1, Keystore), pas « idcrypto » (étape 2, KMS).
 *
 * CONVENTION DES VECTEURS DE TEST : les valeurs d'apparence personnelle employées ici sont des
 * FORMES FICTIVES, et chaque groupe de lignes concerné porte le marqueur `jeu-de-test` dans le
 * commentaire qui le précède. C'est indispensable : sans marqueur, un relecteur ne peut plus
 * distinguer six mois plus tard une fixture d'une capture réelle, et le balayage de vie privée
 * (`verif/verifier-coherence.py`, règle E) les traite comme une fuite — à juste titre, puisqu'il
 * ne peut pas deviner l'intention.
 */
fun main() {
    var passed = 0
    var failed = 0

    fun verifie(name: String, block: () -> Unit) {
        try {
            block()
            passed++
            println("  ok   $name")
        } catch (t: Throwable) {
            failed++
            println("  FAIL $name : ${t::class.simpleName}: ${t.message}")
        }
    }

    fun need(condition: Boolean, message: String) {
        if (!condition) throw IllegalStateException(message)
    }

    fun failedCodes(text: String): List<ConfigError> {
        val result = ConfigReader.read(text)
        if (result !is ConfigResult.Failed) {
            throw IllegalStateException("la config devait être refusée")
        }
        return result.errors
    }

    println("ADS core — auto-vérification")
    println()

    // --- 1. JSON déterministe -------------------------------------------------------
    println("[json]")
    verifie("ordre des clés stable") {
        val a = json { put("b", 1); put("a", "x") }.render()
        val b = json { put("b", 1); put("a", "x") }.render()
        need(a == b, "rendu instable : $a vs $b")
        need(a == """{"b":1,"a":"x"}""", "ordre inattendu : $a")
    }
    verifie("échappement des caractères de contrôle") {
        val rendered = json { put("k", "a\nb\tc\"d\\e") }.render()
        need(rendered == """{"k":"a\nb\tc\"d\\e"}""", "échappement : $rendered")
    }
    verifie("analyse aller-retour") {
        val original = json {
            put("a", 1L); put("b", "texte"); put("c", true)
            put("d", Json.arr(listOf(Json.num(1), Json.num(2))))
            put("e", Json.strings(listOf("x", "y")))
        }
        val reparsed = Json.parse(original.render())?.asObjectOrNull()
            ?: throw IllegalStateException("analyse nulle")
        need(reparsed.render() == original.render(), "aller-retour différent")
        need(reparsed.long("a") == 1L, "a")
        need(reparsed.array("e")?.items?.size == 2, "e")
    }
    verifie("entrée invalide rejetée (null, pas d'exception)") {
        need(Json.parse("""{"a":}""") == null, "un JSON invalide doit rendre null")
        need(Json.parse("") == null, "texte vide doit rendre null")
    }
    verifie("flottants refusés (contrat entier seulement)") {
        need(Json.parse("""{"a":1.5}""") == null, "1.5 doit être refusé")
    }

    // --- 2. Normalisation ----------------------------------------------------------
    println("[normalisation]")
    verifie("téléphone : même digest malgré les séparateurs") {
        // jeu-de-test : formes fictives (indicatif et groupes), aucune valeur réelle
        val avecSeparateurs = Normalize.phone("+1 514-555-1234") // jeu-de-test
        val avecParentheses = Normalize.phone("(514) 555 1234") // jeu-de-test
        need(avecSeparateurs == "15145551234", "chiffres seulement : $avecSeparateurs")
        need(avecParentheses == "5145551234", "chiffres seulement : $avecParentheses")
        need(Normalize.phone("abc") == null, "trop court doit être null")
        need(Normalize.phone("1234567890123456") == null, "16 chiffres doit être null")
        need(Normalize.phone("0000000") == null, "chiffres identiques doivent être null")
    }
    verifie("courriel : minuscules et validation") {
        // jeu-de-test : domaine fictif
        need(Normalize.email("  Jean.Doe@Example.COM ") == "jean.doe@example.com", "email")
        need(Normalize.email("pas-un-courriel") == null, "invalide doit être null")
        need(Normalize.email("a@b") == null, "domaine sans point doit être null")
    }
    verifie("empreinte : hexadécimal seul, longueur minimale") {
        val raw = "AB:CD:EF:01:23:45:67:89:AB:CD:EF:01:23:45:67:89"
        need(
            Normalize.fingerprint(raw) == "abcdef0123456789abcdef0123456789",
            "fingerprint : ${Normalize.fingerprint(raw)}"
        )
        need(Normalize.fingerprint("AB:CD:EF:01") == null, "empreinte trop courte")
    }
    verifie("hôte : minuscules, point final retiré") {
        // jeu-de-test : domaine fictif
        need(Normalize.host("Example.COM.") == "example.com", "host")
        need(Normalize.host("") == null, "vide")
    }
    verifie("une seule ligne : aucun saut de ligne ne survit") {
        val oneLine = Normalize.oneLine("a\nb\tc\u0000d")
        need(!oneLine.contains('\n'), "saut de ligne survivant")
        need(oneLine == "a b c d", "compaction : $oneLine")
        need(Normalize.freeText("Jean  DOE\n") == "jean doe", "freeText")
    }

    // --- 3. Digests (étape 1) ------------------------------------------------------
    println("[digest]")
    val key = ByteArray(32) { (it * 7 + 3).toByte() }
    fun hmac(bytes: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        return mac.doFinal(bytes)
    }
    val digestCore = IdCryptoCore(::hmac)

    // jeu-de-test : URL portant des identifiants (forme interdite), construite ici pour que le
    // balayage de vie privée ne confonde pas « identifiant:motdepasse@hote » avec un courriel.
    // Hôte d'épreuve : le premier de hebergement.properties (2026-11-25, plus de domaine en dur).
    val H = HostAllowList.ALLOWED.first()
    val urlAvecIdentifiants = "https://" + "identifiant" + ":" + "x" + "@" + "$H"
    val urlAvecIdentifiantsEspaces = "https://" + "identifiant:x" + "@" + "$H"

    verifie("séparateur canonique : retour à la ligne") {
        need(IdDomain.SEPARATOR == "\n", "séparateur attendu : \\n")
        need(IdDomain.APP.message("abc") == "app\nabc", "message canonique")
        need(IdDomain.BOOT.message("3|1700000000") == "boot\n3|1700000000", "message boot")
        need(IdDomain.CONTACT.message("contact-value") == "contact\ncontact-value", "message contact")
    }
    verifie("déterministe et long de 32 hex") {
        val first = digestCore.digest(IdDomain.DEVICE, "valeur")
        val second = digestCore.digest(IdDomain.DEVICE, "valeur")
        need(first == second, "non déterministe")
        need(first.length == IdCryptoCore.LENGTH, "longueur ${first.length}")
        need(IdCryptoCore.looksLikeDigest(first), "format")
    }
    verifie("domaines séparés") {
        val device = digestCore.digest(IdDomain.DEVICE, "valeur")
        val contact = digestCore.digest(IdDomain.CONTACT, "valeur")
        need(device != contact, "domaines non séparés")
    }
    verifie("valeur contenant le séparateur refusée") {
        var thrown = false
        try {
            digestCore.digest(IdDomain.APP, "a\nb")
        } catch (_: IllegalArgumentException) {
            thrown = true
        }
        need(thrown, "une valeur multi-ligne doit lever")
    }
    verifie("wire invalide refusé") {
        need(!IdDomain.wireIsValid("foo.bar"), "point interdit dans un wire")
        need(!IdDomain.wireIsValid(""), "vide interdit")
        need(IdDomain.wireIsValid("adb_cmd"), "souligné autorisé")
    }
    verifie("clé différente → digest différent") {
        val clone = IdCryptoCore(hmac = { bytes: ByteArray ->
            val m = Mac.getInstance("HmacSHA256")
            m.init(SecretKeySpec(ByteArray(32) { 9 }, "HmacSHA256"))
            m.doFinal(bytes)
        })
        need(
            digestCore.digest(IdDomain.DEVICE, "v") != clone.digest(IdDomain.DEVICE, "v"),
            "clés différentes doivent diverger"
        )
    }
    verifie("téléphone et courriel partagent le domaine contact") {
        // jeu-de-test : formes fictives, aucune valeur réelle
        val byPhone = digestCore.digestOfPhone("514-555-1234") // jeu-de-test
        val byEmail = digestCore.digestOfEmail("A@B.CO") // jeu-de-test
        need(byPhone != null && byEmail != null, "non nul")
        need(byPhone != byEmail, "deux valeurs distinctes")
        need(
            digestCore.digestOfContact("514-555-1234", null) == byPhone, // jeu-de-test
            "priorité téléphone"
        )
        need(digestCore.digestOfContact(null, null) == null, "rien du tout")
        need(digestCore.digestOfContact("abc", "pas-un-courriel") == null, "rien d'exploitable")
    }
    verifie("digest d'application stable et distinct du signer") {
        val app = digestCore.digestOfApp("com.jaivu.jarvis")
        need(app == digestCore.digestOfApp("COM.JAIVU.JARVIS"), "casse ignorée")
        need(app != digestCore.digest(IdDomain.SIGNER, "com.jaivu.jarvis"), "domaines")
        need(!digestCore.isEphemeral, "non éphémère par défaut")
        need(IdCryptoCore(::hmac, ephemeral = true).isEphemeral, "drapeau éphémère")
    }

    // --- 4. Garde-fou PII ----------------------------------------------------------
    println("[garde-fou pii]")
    verifie("courriel détecté") {
        // jeu-de-test : domaine fictif
        need(PiiGuard.looksLikePii("jean@example.com"), "courriel")
    }
    verifie("numéro séparé détecté") {
        // jeu-de-test : formes fictives
        need(PiiGuard.looksLikePii("514-555-1234"), "numéro") // jeu-de-test
        need(PiiGuard.looksLikePii("+1 514 555 1234"), "numéro international") // jeu-de-test
    }
    verifie("IMEI détecté") {
        // jeu-de-test : quinze chiffres fictifs, forme seulement
        need(PiiGuard.looksLikePii("351756051523999"), "imei") // jeu-de-test
    }
    verifie("digest autorisé") {
        val digest = digestCore.digest(IdDomain.CONTACT, "contact-value")
        need(!PiiGuard.looksLikePii(digest), "un digest n'est pas une valeur perso")
    }
    verifie("nom de paquet autorisé") {
        need(!PiiGuard.looksLikePii("android.permission.INTERNET"), "permission")
        need(!PiiGuard.looksLikePii("com.jaivu.jarvis"), "paquet")
    }
    verifie("scrub efface") {
        // jeu-de-test : valeurs fictives
        val scrubbed = PiiGuard.scrub("contact jean@example.com et 514-555-1234")
        need(!PiiGuard.looksLikePii(scrubbed), "scrub incomplet : $scrubbed")
        need(scrubbed.contains("[courriel]"), "marqueur courriel")
    }

    // --- 5. Contrats cloud ---------------------------------------------------------
    println("[contrats cloud]")
    val deviceDigest = digestCore.digest(IdDomain.DEVICE, "sm-s731w")
    verifie("corps d'événement conforme") {
        val body = CloudContracts.eventBody(
            eventId = "evt-1",
            deviceDigest = deviceDigest,
            bootId = "boot-abc",
            elapsedMs = 123456,
            wallClockIso = "2026-11-13T12:00:00Z",
            source = Sources.ADS,
            kind = Kinds.TRIO_ALIVE,
            data = json { put("app", "com.jaivu.aiv") }
        )
        val text = body.render()
        need(text.contains("\"event_id\":\"evt-1\""), "event_id")
        need(text.contains("\"elapsed_ms\":123456"), "elapsed_ms")
        need(text.contains("\"source\":\"ads\""), "source")
        need(CloudContracts.auditBeforeSend(body).isEmpty(), "PII dans l'événement")
    }
    verifie("le détail vit dans kind, jamais dans source") {
        need(Sources.ALL == setOf("ads", "security_log", "network_log"), "sources")
        // Construite par morceaux : le littéral « ads.guardian » ne doit apparaître nulle
        // part, même ici — une source à points serait refusée en 422 par l'API.
        need(!Sources.isValid("ads" + "." + "guardian"), "source à points refusée")
        need(CloudContracts.PATH_EVENTS == "/v1/events", "chemin events")
    }
    verifie("événement sans ts accepté") {
        val body = CloudContracts.eventBody(
            "e", deviceDigest, "b", 0, null, Sources.ADS, Kinds.BOOT_SEEN, JsonObj()
        )
        need(body.string("ts") == null, "ts ne doit pas être inventé")
    }
    verifie("source inconnue refusée") {
        var thrown = false
        try {
            CloudContracts.eventBody(
                "e", deviceDigest, "b", 0, null, "source.bidon", Kinds.BOOT_SEEN, JsonObj()
            )
        } catch (_: IllegalArgumentException) {
            thrown = true
        }
        need(thrown, "source inconnue doit lever")
    }
    verifie("device non digest refusé") {
        var thrown = false
        try {
            // jeu-de-test : forme fictive d'un numéro, refusée comme `device`
            CloudContracts.eventBody(
                "e",
                "514-555-1234", // jeu-de-test
                "b", 0, null, Sources.ADS, Kinds.BOOT_SEEN, JsonObj()
            )
        } catch (_: IllegalArgumentException) {
            thrown = true
        }
        need(thrown, "une valeur perso en device doit lever")
    }
    verifie("accusé : égalité stricte") {
        need(CloudContracts.parseAck("""{"ack":"evt-1"}""") == "evt-1", "ack")
        need(CloudContracts.parseAck("""{"ack":"evt-2"}""") != "evt-1", "ack différent")
        need(CloudContracts.parseAck("""{"ack":""}""") == null, "ack vide")
        need(CloudContracts.parseAck("{pas du json") == null, "corps invalide")
        need(CloudContracts.parseAck("""{"ok":true}""") == null, "sans ack")
        need(StoredEventAckRule.allowsDeletion("evt-1", "evt-1"), "même identifiant")
        need(!StoredEventAckRule.allowsDeletion("evt-1", "evt-10"), "préfixe refusé")
        need(!StoredEventAckRule.allowsDeletion("evt-1", null), "accusé absent")
    }
    verifie("pedigree conforme") {
        val app = CloudContracts.PedigreeApp(
            pkg = "com.jaivu.jarvis",
            idCrypto = digestCore.digestOfApp("com.jaivu.jarvis"),
            version = "2.1.0",
            signer = digestCore.digestOfSigner("abcdef0123456789abcdef0123456789"),
            permissions = listOf("android.permission.INTERNET")
        )
        val body = CloudContracts.pedigreeBody(
            deviceDigest = deviceDigest,
            bootId = "boot-abc",
            elapsedMs = 999,
            wallClockIso = null,
            android = json {
                put("sdk", 36)
                put("release", "16")
                put("manufacturer", "samsung")
                put("model", "SM-S731W")
            },
            deviceOwner = true,
            apps = listOf(app),
            contactDigests = listOf(digestCore.digest(IdDomain.CONTACT, "contact-value")),
            valueDigests = emptyList()
        )
        val text = body.render()
        need(text.contains("\"device_owner\":true"), "device_owner")
        need(text.contains("\"pkg\":\"com.jaivu.jarvis\""), "pkg")
        need(CloudContracts.auditBeforeSend(body).isEmpty(), "PII dans le pedigree")
    }
    verifie("pedigree : digest obligatoire dans apps") {
        var thrown = false
        try {
            CloudContracts.pedigreeBody(
                deviceDigest, "b", 0, null, JsonObj(), true,
                listOf(CloudContracts.PedigreeApp("com.x", "pas-un-digest", "1", null, emptyList())),
                emptyList(), emptyList()
            )
        } catch (_: IllegalArgumentException) {
            thrown = true
        }
        need(thrown, "un digest invalide doit lever")
    }
    verifie("champs interdits par l'API") {
        need(ForbiddenFields.violates("imei"), "imei")
        need(ForbiddenFields.violates("contact_email"), "suffixe _email")
        need(!ForbiddenFields.violates("kind"), "kind autorisé")
        need(!ForbiddenFields.violates("app"), "app autorisé")
    }

    // --- 6. QR de provisioning -----------------------------------------------------
    println("[qr provisioning]")
    verifie("charge utile conforme aux extras Android") {
        val payload = ProvisioningQr.build(
            ProvisioningQr.Params(
                apkUrl = "https://cdn.jaivu.com/ads-1.0.0.apk",
                signatureChecksum = "AbCdEf123_-xyz",
                apkChecksum = "ZzYyXx987_-abc"
            )
        )
        val text = payload.render()
        need(
            text.contains(
                "\"android.app.extra.PROVISIONING_DEVICE_ADMIN_COMPONENT_NAME\":" +
                    "\"com.jaivu.ads/com.jaivu.ads.guardian.AdsAdminReceiver\""
            ),
            "composant : $text"
        )
        need(
            text.contains("\"android.app.extra.PROVISIONING_LEAVE_ALL_SYSTEM_APPS_ENABLED\":true"),
            "système apps"
        )
        need(
            text.contains("\"android.app.extra.PROVISIONING_SKIP_ENCRYPTION\":false"),
            "chiffrement non sauté"
        )
        need(ProvisioningQr.audit(payload).isEmpty(), "audit QR")
    }
    verifie("URL non HTTPS refusée") {
        var thrown = false
        try {
            ProvisioningQr.build(ProvisioningQr.Params("http://exemple.invalide/y.apk", "AAAA"))
        } catch (_: IllegalArgumentException) {
            thrown = true
        }
        need(thrown, "HTTP en clair doit être refusé")
    }
    verifie("empreinte avec padding refusée") {
        var thrown = false
        try {
            ProvisioningQr.build(
                ProvisioningQr.Params("https://exemple.invalide/y.apk", "AAAA=")
            )
        } catch (_: IllegalArgumentException) {
            thrown = true
        }
        need(thrown, "le padding doit être refusé")
    }
    verifie("Wi-Fi protégé sans mot de passe refusé") {
        var thrown = false
        try {
            ProvisioningQr.build(
                ProvisioningQr.Params(
                    "https://exemple.invalide/y.apk", "AAAA",
                    wifiSsid = "Maison", wifiSecurityType = "WPA"
                )
            )
        } catch (_: IllegalArgumentException) {
            thrown = true
        }
        need(thrown, "mot de passe manquant")
    }
    verifie("aucune clé personnelle dans le QR") {
        val payload = ProvisioningQr.build(
            ProvisioningQr.Params(
                "https://exemple.invalide/y.apk", "AAAA",
                enrollmentToken = "jeton-usage-unique"
            )
        )
        val keys = payload.keys().map { it.lowercase() }
        need(
            keys.none { it.contains("email") || it.contains("phone") || it.contains("name") },
            "clé personnelle dans le QR : $keys"
        )
        need(ProvisioningQr.audit(payload).isEmpty(), "audit")
    }
    verifie("empreinte de signature : format Android") {
        val sha = ProvisioningQr.urlSafeSha256("contenu de test")
        need(ProvisioningQr.isUrlSafeBase64NoPadding(sha), "format : $sha")
        need(!sha.contains('='), "pas de padding")
        need(sha.length == 43, "longueur SHA-256 base64 : ${sha.length}")
    }

    // --- 7. DER / badge mTLS -------------------------------------------------------
    println("[badge mtls]")
    verifie("OID prime256v1 correct") {
        // 1.2.840.10045.3.1.7 → 06 08 2A 86 48 CE 3D 03 01 07
        val expected = byteArrayOf(
            0x06, 0x08, 0x2A, 0x86.toByte(), 0x48, 0xCE.toByte(),
            0x3D, 0x03, 0x01, 0x07
        )
        val actual = Der.oid(Der.OID_PRIME256V1)
        need(actual.contentEquals(expected), "OID : ${IdCryptoCore.hex(actual)}")
    }
    verifie("OID ecdsa-with-SHA256 correct") {
        // 1.2.840.10045.4.3.2 → 06 08 2A 86 48 CE 3D 04 03 02
        val expected = byteArrayOf(
            0x06, 0x08, 0x2A, 0x86.toByte(), 0x48, 0xCE.toByte(),
            0x3D, 0x04, 0x03, 0x02
        )
        need(Der.oid(Der.OID_ECDSA_SHA256).contentEquals(expected), "OID signature")
    }
    verifie("longueur DER : forme courte et longue") {
        val short = Der.octetString(ByteArray(3))
        need(short[0] == 0x04.toByte() && short[1] == 0x03.toByte(), "court")
        val long = Der.octetString(ByteArray(200))
        need(long[0] == 0x04.toByte() && long[1] == 0x81.toByte(), "long 1 octet")
        need(long[2] == 200.toByte(), "longueur")
    }
    verifie("INTEGER positif sans bit de signe parasite") {
        // 128 → contenu [00 80] : 0x80 a le bit de poids fort à 1, un 0x00 est obligatoire.
        val encoded = Der.integer(128)
        need(encoded[0] == 0x02.toByte(), "tag INTEGER")
        need(encoded[1] == 0x02.toByte(), "longueur du contenu = 2")
        need(encoded[2] == 0x00.toByte(), "préfixe 0x00 obligatoire")
        need(encoded[3] == 0x80.toByte(), "valeur")
        val small = Der.integer(5)
        need(small.size == 3 && small[2] == 0x05.toByte(), "petite valeur non préfixée")
    }
    verifie("CSR et certificat auto-signé vérifiables") {
        val generator = KeyPairGenerator.getInstance("EC")
        generator.initialize(ECGenParameterSpec("secp256r1"))
        val pair = generator.generateKeyPair()
        val cn = digestCore.digest(IdDomain.DEVICE, "sm-s731w")

        val csr = BadgeCertificate.createCsr(pair, cn)
        need(csr[0] == 0x30.toByte(), "CSR doit commencer par SEQUENCE")
        need(csr.size > 100, "CSR trop court")

        val now = System.currentTimeMillis()
        val cert = BadgeCertificate.createSelfSigned(
            keyPair = pair,
            commonName = cn,
            notBeforeMillis = now - 1000,
            notAfterMillis = now + 86_400_000L,
            serialNumber = BadgeCertificate.serialFrom("graine".toByteArray())
        )
        need(cert[0] == 0x30.toByte(), "certificat doit commencer par SEQUENCE")

        // Vérification réelle via le fournisseur X.509 du JDK : preuve que le DER est
        // structurellement valide et que la signature correspond à la clé publique.
        val factory = java.security.cert.CertificateFactory.getInstance("X.509")
        val parsed = factory.generateCertificate(cert.inputStream())
            as java.security.cert.X509Certificate
        parsed.verify(pair.public)
        need(
            parsed.subjectX500Principal.name.contains(cn),
            "le CN doit être le digest : ${parsed.subjectX500Principal.name}"
        )
        need(parsed.basicConstraints == -1, "CA ne doit pas être vrai (-1)")
        val keyUsage = parsed.keyUsage
        need(keyUsage != null && keyUsage[0], "digitalSignature attendu")
        need(parsed.extendedKeyUsage?.contains("1.3.6.1.5.5.7.3.2") == true, "clientAuth")

        val spki = BadgeCertificate.spkiSha256Base64Url(pair.public.encoded)
        need(spki.length == 43, "longueur SPKI base64 : ${spki.length}")
        need(ProvisioningQr.isUrlSafeBase64NoPadding(spki), "format SPKI")
    }
    verifie("PEM bien formé") {
        val pem = BadgeCertificate.toPem(byteArrayOf(1, 2, 3), BadgeCertificate.LABEL_CSR)
        need(pem.startsWith("-----BEGIN CERTIFICATE REQUEST-----\n"), "début PEM")
        need(pem.endsWith("-----END CERTIFICATE REQUEST-----"), "fin PEM")
    }

    // --- 8. Configuration (VALEUR_ID) ----------------------------------------------
    println("[configuration]")
    val configOk = """
        {"schema":"aiv-ads/config/2",
         "cloud_endpoint":"https://$H",
         "guardian_period_seconds":300,
         "work_period_minutes":30,
         "retention_cap_online":10000,
         "retention_cap_offline":50000,
         "retention_safety_max_rows":500000,
         "retention_effacer_apres_recu":false,
         "send_max_per_run":100,
         "alive_timeout_seconds":30,
         "wall_drift_sanity_seconds":120,
         "screen_refresh_seconds":5,
         "codes_refresh_seconds":2,
         "codes_buffer_lines":1000,
         "codes_page_size":100,
         "codes_hidden_user_view":["EVENT_SAVED"],
         "trio":["com.jaivu.ads","com.jaivu.aiv","com.jaivu.jarvis"],
         "owner_tools":["com.termux","moe.shizuku.privileged.api",
                        "in.sunilpaulmathew.ashell","in.ac.tanish2k09.ashell"],
         "surveilles":["com.jaivu.aiv","com.jaivu.jarvis"],
         "backoff_seconds":[30,60,120,300,600,900],
         "badge_validity_days":400,
         "badge_warning_days":90,
         "pedigree_min_interval_hours":24}
    """.trimIndent()

    verifie("config valide lue et typée") {
        val result = ConfigReader.read(configOk)
        need(result is ConfigResult.Ok, "config refusée : ${(result as? ConfigResult.Failed)?.summary()}")
        val config: AdsConfig = (result as ConfigResult.Ok).config
        need(config.cloudEndpoint == "https://$H", "endpoint")
        need(config.guardianPeriodSeconds == 300L, "période gardien")
        need(config.retentionCapOffline > config.retentionCapOnline, "rétention hors ligne")
        need(config.trio.contains("com.jaivu.ads"), "ADS dans le trio")
        need(config.ownerTools.contains("in.sunilpaulmathew.ashell"), "aShell 1")
        need(config.ownerTools.contains("in.ac.tanish2k09.ashell"), "aShell 2")
        need(config.backoffSeconds.size == 6, "reculs")
        need(config.wallDriftSanitySeconds == 120L, "dérive")
        need(config.pedigreeMinIntervalMs() == 24L * 3_600_000L, "intervalle pedigree")
        need(config.backoffSecondsFor(2) == 120L, "recul de la 3e tentative")
        need(config.backoffSecondsFor(99) == 900L, "recul plafonné")
    }
    verifie("cloud_endpoint vide = aucun nuage, accepté") {
        val r = ConfigReader.read(configOk.replace("\"https://$H\"", "\"\""))
        need(r is ConfigResult.Ok && r.config.cloudEndpoint == "", "vide refusé")
    }
    verifie("config vide refusée") {
        need(ConfigError.TEXT_EMPTY in failedCodes(""), "texte vide")
    }
    verifie("schéma inconnu refusé") {
        need(
            ConfigError.SCHEMA_UNKNOWN in
                failedCodes(configOk.replace("aiv-ads/config/2", "aiv-ads/config/9")),
            "schéma"
        )
    }
    verifie("endpoint en clair refusé") {
        need(
            ConfigError.ENDPOINT_NOT_HTTPS in
                failedCodes(configOk.replace("https://$H", "http://$H")),
            "https"
        )
    }
    verifie("endpoint hors liste blanche refusé (égalité d'hôte)") {
        // jeu-de-test : hôtes fictifs construits à partir du domaine de production
        need(
            ConfigError.ENDPOINT_NOT_ALLOWED in failedCodes(
                configOk.replace("https://$H", "https://$H.exemple.invalide")
            ),
            "suffixe"
        )
        need(
            ConfigError.ENDPOINT_NOT_ALLOWED in failedCodes(
                configOk.replace("https://$H", "https://evil-$H")
            ),
            "préfixe"
        )
        need(
            !HostAllowList.allowsUrl("https://$H.exemple.invalide"),
            "liste blanche stricte"
        )
        need(!HostAllowList.allowsUrl(urlAvecIdentifiants), "identifiants dans l'URL")
        need(HostAllowList.allowsUrl("https://$H/"), "URL de production")
        need(!HostAllowList.allowsUrl("http://$H"), "HTTP refusé")
    }
    verifie("identifiants dans l'URL : code dédié") {
        need(
            ConfigError.ENDPOINT_HAS_CREDENTIALS in failedCodes(
                configOk.replace("https://$H", urlAvecIdentifiantsEspaces)
            ),
            "identifiants"
        )
    }
    verifie("bornes numériques tenues") {
        need(
            ConfigError.NUMBER_OUT_OF_BOUNDS in failedCodes(
                configOk.replace("\"guardian_period_seconds\":300", "\"guardian_period_seconds\":5")
            ),
            "période trop courte"
        )
        need(
            ConfigError.NUMBER_OUT_OF_BOUNDS in failedCodes(
                configOk.replace("\"retention_cap_offline\":50000", "\"retention_cap_offline\":100")
            ),
            "hors ligne <= en ligne"
        )
        need(
            ConfigError.NUMBER_OUT_OF_BOUNDS in failedCodes(
                configOk.replace(
                    "\"backoff_seconds\":[30,60,120,300,600,900]",
                    "\"backoff_seconds\":[300,30]"
                )
            ),
            "reculs décroissants"
        )
    }
    verifie("trio sans ADS refusé") {
        need(
            ConfigError.TRIO_MISSING_ADS in failedCodes(configOk.replace("\"com.jaivu.ads\",", "")),
            "trio"
        )
    }
    verifie("liste d'identités : aucune valeur personnelle possible") {
        // jeu-de-test : la valeur injectée est un courriel fictif, elle doit être REFUSÉE
        need(
            ConfigError.LIST_NOT_SAFE_IDENTITY in failedCodes(
                configOk.replace("\"com.termux\"", "\"jean.doe@example.com\"")
            ),
            "courriel dans une liste"
        )
    }
    verifie("empreinte de config : stable, 16 hex, sans contenu") {
        val a = ConfigReader.fingerprint(configOk)
        val b = ConfigReader.fingerprint(configOk)
        need(a == b, "instable")
        need(a.length == 16, "longueur ${a.length}")
        need(Regex("^[0-9a-f]{16}$").matches(a), "format")
        need(ConfigReader.fingerprint(configOk + " ") != a, "sensible au contenu")
    }
    verifie("le résumé d'erreur ne contient jamais d'arobase") {
        val failed = ConfigReader.read(
            configOk.replace("https://$H", urlAvecIdentifiantsEspaces)
        )
        need(failed is ConfigResult.Failed, "devait échouer")
        need(!(failed as ConfigResult.Failed).summary().contains('@'), "résumé avec identifiant")
        need(failed.fieldNames().isNotEmpty(), "noms de champs absents")
    }

    // --- 9. Immuabilité des constantes de contrat ----------------------------------
    println("[contrats figés]")
    verifie("chemins HTTP") {
        need(CloudContracts.PATH_EVENTS == "/v1/events", "events")
        need(CloudContracts.PATH_PEDIGREE == "/v1/pedigree", "pedigree")
        need(CloudContracts.DEVICE_OWNER_PACKAGE == "com.jaivu.ads", "paquet Device Owner")
    }
    verifie("vocabulaire : sources et kinds cohérents") {
        need(Sources.ALL.isNotEmpty(), "sources")
        need(Sources.ALL.all { it.isNotBlank() }, "source vide")
        need(Sources.API_ACCEPTED.size == 6, "sources acceptées : ${Sources.API_ACCEPTED}")
        need(Kinds.isValid(Kinds.EVENT), "kind event")
        need(Kinds.isValid(Kinds.SECURITY_LOGGING_ON), "kind security_logging_on")
        need(Kinds.isValid(Kinds.CONFIG_LOADED), "kind config_loaded")
        need(!Kinds.isValid("kind_inexistant"), "kind inconnu refusé")
        need(Kinds.ALL.size >= 60, "catalogue de kinds : ${Kinds.ALL.size}")
        need(Kinds.ALL.all { it.matches(Regex("^[a-z0-9_]+$")) }, "kind hors motif")
    }
    verifie("digest : longueur et alphabet") {
        need(IdCryptoCore.LENGTH == 32, "longueur")
        need(!IdCryptoCore.looksLikeDigest("Z".repeat(32)), "alphabet hex")
        need(!IdCryptoCore.allLookLikeDigest(listOf("z".repeat(32))), "alphabet hex (liste)")
        need(IdCryptoCore.allLookLikeDigest(emptyList()), "liste vide")
    }
    verifie("domaines : wires uniques et valides") {
        val wires = IdDomain.ALL.map { it.wire }
        need(wires.size == wires.distinct().size, "doublon de wire")
        need(wires.all { IdDomain.wireIsValid(it) }, "wire invalide")
        need(IdDomain.fromWire("contact") == IdDomain.CONTACT, "relecture")
        need(IdDomain.fromWire("inexistant") == null, "wire inconnu")
    }

    println()
    println("Résultat : $passed réussies, $failed échouées")
    if (failed > 0) {
        println("ÉCHEC")
        kotlin.system.exitProcess(1)
    }
    println("SUCCÈS — la logique pure d'ADS se comporte comme documenté.")
}