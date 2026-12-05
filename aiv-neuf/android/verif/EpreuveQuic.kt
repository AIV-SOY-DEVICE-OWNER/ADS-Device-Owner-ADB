// EpreuveQuic.kt — nom du site dans le premier paquet QUIC (RFC 9001).
// Le vecteur principal est le paquet client de l'annexe A.2 de la RFC 9001, copié du texte
// officiel (rfc-editor.org), pas fabriqué par nous : il attend « example.com ».
package com.jaivu.aiv.verif

import com.jaivu.aiv.coeur.LecteurQuic
import com.jaivu.aiv.coeur.LecteurQuic.Resultat

object EpreuveQuic {
    private val RFC_A2 =
        "c000000001088394c8f03e5157080000449e7b9aec34d1b1c98dd7689fb8ec11d242b123dc9bd8bab936b47d92ec356c0bab7df5976d27cd449f6330" +
        "0099f3991c260ec4c60d17b31f8429157bb35a1282a643a8d2262cad67500cadb8e7378c8eb7539ec4d4905fed1bee1fc8aafba17c750e2c7ace01e6" +
        "005f80fcb7df621230c83711b39343fa028cea7f7fb5ff89eac2308249a02252155e2347b63d58c5457afd84d05dfffdb20392844ae812154682e9cf" +
        "012f9021a6f0be17ddd0c2084dce25ff9b06cde535d0f920a2db1bf362c23e596d11a4f5a6cf3948838a3aec4e15daf8500a6ef69ec4e3feb6b1d98e" +
        "610ac8b7ec3faf6ad760b7bad1db4ba3485e8a94dc250ae3fdb41ed15fb6a8e5eba0fc3dd60bc8e30c5c4287e53805db059ae0648db2f64264ed5e39" +
        "be2e20d82df566da8dd5998ccabdae053060ae6c7b4378e846d29f37ed7b4ea9ec5d82e7961b7f25a9323851f681d582363aa5f89937f5a67258bf63" +
        "ad6f1a0b1d96dbd4faddfcefc5266ba6611722395c906556be52afe3f565636ad1b17d508b73d8743eeb524be22b3dcbc2c7468d54119c7468449a13" +
        "d8e3b95811a198f3491de3e7fe942b330407abf82a4ed7c1b311663ac69890f4157015853d91e923037c227a33cdd5ec281ca3f79c44546b9d90ca00" +
        "f064c99e3dd97911d39fe9c5d0b23a229a234cb36186c4819e8b9c5927726632291d6a418211cc2962e20fe47feb3edf330f2c603a9d48c0fcb5699d" +
        "bfe5896425c5bac4aee82e57a85aaf4e2513e4f05796b07ba2ee47d80506f8d2c25e50fd14de71e6c418559302f939b0e1abd576f279c4b2e0feb85c" +
        "1f28ff18f58891ffef132eef2fa09346aee33c28eb130ff28f5b766953334113211996d20011a198e3fc433f9f2541010ae17c1bf202580f6047472f" +
        "b36857fe843b19f5984009ddc324044e847a4f4a0ab34f719595de37252d6235365e9b84392b061085349d73203a4a13e96f5432ec0fd4a1ee65accd" +
        "d5e3904df54c1da510b0ff20dcc0c77fcb2c0e0eb605cb0504db87632cf3d8b4dae6e705769d1de354270123cb11450efc60ac47683d7b8d0f811365" +
        "565fd98c4c8eb936bcab8d069fc33bd801b03adea2e1fbc5aa463d08ca19896d2bf59a071b851e6c239052172f296bfb5e72404790a2181014f3b94a" +
        "4e97d117b438130368cc39dbb2d198065ae3986547926cd2162f40a29f0c3c8745c0f50fba3852e566d44575c29d39a03f0cda721984b6f440591f35" +
        "5e12d439ff150aab7613499dbd49adabc8676eef023b15b65bfc5ca06948109f23f350db82123535eb8a7433bdabcb909271a6ecbcb58b936a88cd4e" +
        "8f2e6ff5800175f113253d8fa9ca8885c2f552e657dc603f252e1a8e308f76f0be79e2fb8f5d5fbbe2e30ecadd220723c8c0aea8078cdfcb3868263f" +
        "f8f0940054da48781893a7e49ad5aff4af300cd804a6b6279ab3ff3afb64491c85194aab760d58a606654f9f4400e8b38591356fbf6425aca26dc852" +
        "44259ff2b19c41b9f96f3ca9ec1dde434da7d2d392b905ddf3d1f9af93d1af5950bd493f5aa731b4056df31bd267b6b90a079831aaf579be0a390131" +
        "37aac6d404f518cfd46840647e78bfe706ca4cf5e9c5453e9f7cfd2b8b4c8d169a44e55c88d4a9a7f9474241e221af44860018ab0856972e194cd934"

    // Fabriqués par un générateur indépendant (Python, bibliothèque cryptography) :
    private val DEUX_TRAMES_DESORDRE =
        "c8000000010802aa23cf9fd8c6f20000449e83445ae784f9208df0ed15223abe4d02938843c3f566f76c38b12f61268f22cccc4336de2d86bb756318" +
        "ee0da3b54b2c5071262d46daae02dd1abc90d5351370319c028e5f154487c1599df80336c492a2a428c6b23f5ac926decad81546917c6da01bf0a2a5" +
        "1ab7b620980ad0d1cf3ff1e9fce57df49e6d918d625b7a760ca9fa94bfa55235d55eed8f0a25df8f714239c9416ee2e868232202e076463586dfff9a" +
        "e5e9b47a77a8d764c361f9ae06c3f858947ff6a1368141c2577da719aae22ecde8b0cd6fa69fb8afafd7e999f943a95e402daf64ae3006dab85174fc" +
        "affb5a94d771257388fca1893cbaf186a230815e1d3dc586efffdabc5242682279f2cc4fc2f4ccf467a33fec78ef2629ab9648596513e87877055f2f" +
        "051484ba981a526c5c79523c5d5160f11fd7207f04d545346f91d4c13ed3f022fad6eab47a3f7c8904cfbb64352b0a2ce575bd3adc7c881a8e96a33b" +
        "5aefb642f1259262e84cfe4027e98f86a03520a49318213dbf7a16139890965c59392dbd6bec67273cb550d0d2b5d992e7c209f6c2d405ee5cf8333e" +
        "ab1ff599bf0e7c79cc75c3d5c64dfd0bdbd61321cb1563e619e6a1ac36c445f63eb0535240f2da87080f8616adaeca8756efb41bf14bfd0e19ae1a7e" +
        "6f707ab723c4229e49d91bbd07f14a2e22110a7344285a7a9552656e57f3dc5ba474e11fa105e836f8a935195a6df07e44f98ab08857756fbbad4130" +
        "bf8475c39ea68f3c3f55c7a62290678f9ae84ed36f47a5679cc17850612b677856786b2ca5d55a791a5f3a64ed112e46f3868430f2b04391e6962d43" +
        "d725ad96fadee18131dcefa027880df5ee8c612f67a6887c354cc939bb2d415f578fe4f56055a66ec99d9214bd486437c4a8da42bf2969481873032b" +
        "b2f64a25d2692c98a749709bd119b2c4463ff12479f47ef788adf3bb90ac149847c56116833f178181da26d6b522359854ff6ee038269025a461c8c0" +
        "a4a7bd0f8f43a3615da037373915fe2378f0fe976d78860a07d09c7193ac0abe40a4816363a895c2d84adabef5569647a81a42bc97b9e95106d0c96b" +
        "a202eddfa99b38959fd5b8bfb1548e2f72d0dbc5b7092444b03924871d6a71270a111c04f6908d7ce250778b847b8ed9fcf6ae9b3fb661513692706f" +
        "b4f8703722fe60479a3f7d354c7a29cadb643bc8ea8fc348631651d6796bc758906d720358539c6fb2ed036d8a1128277eb670f9f8edd9334a235737" +
        "788fafeb5cff75765d755a4e254664e9afa4ef929b82a4ef6e7d3f8cabe1b1ef66c9e782c84b890a1e886218c53510067296e8f05ae37d42b8ca1e27" +
        "7c5f2f225c923104673cec28918502da2710666c1287bb6bfeaee7c51aa3e0469837ce78b2599744b2765790fcb57d874d604bef6c420cf3b104eb63" +
        "2f780abd8d90a6292fa514ba56fd8237bfad6c1db16e2d5a285e7981be6ebe46dee5f96b167ca4c05b9a7d2f54c30a3a33c104c5b96d870e90785702" +
        "3944f62d753ebf5e86acbcd04485d236bd92e9a987a9f65ede60c38c9ac0ab1591a772af8c89c9436108a4b89759042eba66de06413424c0b5dd2e2d" +
        "ccb24b62f6e4f603461cabfaadeed75bc729301e8036cf3b3a9d9b5dd15ba31bb1ba722fb95100f8c7376f15b638b9730f54d9f931a23de95b62b198"
    private val GROS_1 =
        "cf0000000108a3277460e17cffb70000449eb6013b0a079a03790c74ff8809d0ec31e2a69e80ec9a115fed9df5376256a3c6956ddc20db8540e8b1a8" +
        "76f16a6c0d0613635b8276491ccd6f22e9291f06e9398a3f63fe32df5dcce8de6bc21ff976dea1a9493d22f2baf8929993cf655115b860ff6c5c092b" +
        "14c2d9af1c26f0343757c5fc4714caaaee753d25d31d64512bc33b13faa6c555893ec893f1544b65812c907b64e5509d740b0f1272c2831cf5c51613" +
        "a94aa479a2972a7ec3fad5ffee5052931d5890809fd0fe85335f0efc20590eb0d8b62e4754f61ec42ab35cd7e8968bd8211a724f94cef0321f20eae9" +
        "09e4dca9797c5a228c9d42cc2f21c2a80b4b33da8db2e1db8f72071ade6701e4903507f9219f4fb489c12931290f8cc11f129dfb5675e9104490a139" +
        "94e3a24fe952ae8317a924ff1264ce90fcf9a2e49ee2ba2450db3769e941373a3eb46b862db69a3bd2ba0ed79dc7cfd458badf3c48824c8eeadf8861" +
        "fe90e72e489fa19073c9d6ddb10a30282b92fce700d7068a2abead6da2bc1391ca1b957bba7a2c1be7d7700ca81bc70a6c373253c8a4b8813b1095c8" +
        "5026f9c6e0946b3ad1ecfc3b025dd35395d89a7debb9b86701060cb08e2e2c085f7ea262439a0175af9ffd856268ae2ae17b6bd43bf818cc89611119" +
        "4bd489487fddf5bd4ba36d43ec78d02d99de9d0fccd6197352d281d614a2e418a25005df80733913a54fbcb6e395798b7349ec5a5b7156f050ce63ca" +
        "59ebf1cabbf152e1cda017f58bcb87d8f29f153247c872b4e1b5c4e7b74adc6a693d8ff46762695e957f2daf9fbb502f67a7676f56e2400f64a5cb83" +
        "8e0eaf8fcc72d010db1113ee1dfb9f51af5a571cdcd00d63e0b92538ccb5d243fd95f311ba13fa7ea0a714e1cbd537b88ee87840a08ba1e3e633ca22" +
        "4c34b5e664031767dc42b45558ac48d89375be1927b2f1cddb46a04cc3b02fb9acc15d170b301f13bd7414cd6cc982d86664187d98ab231dd84514cc" +
        "e0c1ac2fa5fd6bf417f5465ac3865cc9c165a15cb20b0aa1aa0968821b446755bf9f77c072c987b5ff5f9a7dc1d33b6d00758e3fb01f82758262795a" +
        "d94565598a2c0a7769bc2dc3187f0eab86426721e9c47be0f8967dc3e9383ee6a6ac34c4487797bafb561e3c35d95bddeb10dde718d1959d6bd7f39b" +
        "ee8e6502ddd375ea70a37f203b09bbd2b4dfd54f6bf63d979c6cef8b473c2416200bbac0bf49072d2a564aa573b61290987761b2f2ad88a1d9b6145b" +
        "1d6ffcdd8af0b11b5fe249c75aee37002c5852abbc468d7f9db2fb9fafa6d8f2ec02f181bb821e9cfe2c28ff15b54cf3eadae34b9e739e3d4dd24f39" +
        "bb7e7edd0384d062e659eb2d18552f59deb892c52fa12e0cd6779ff4da39ed6318c33883000d01f14d0fe68abcd0a631434229aaefca2a74d7af7578" +
        "b9714adde82babd1af3d0964276d6c0dfffc789cffa37200fe244a7b40c090616ffcd5382fff7c42fba177c44912524964a0015ac383dec588d042c2" +
        "37b2c16712a4bef6fa025a5ad218c3dc0682722f2053d99e11e64ab4d6e68f7f260122f5b40fa598fa8f90a809e44c6867d3594621307237365086df" +
        "31e6996dbb6c9d6b1d8550dade56cebdc285e33107b8c15791015c0b9532874587417acba02451c94400592089af6c9e2acf641e27b279c0918149a1"
    private val GROS_2 =
        "c90000000108a3277460e17cffb70000449e45bee6df07bd7733ed17acf2fea0907b974f2364a091478490ad0864ab63d9395ac789aaa0f657aa22f7" +
        "05e70e19bfc4c6e25ce0f6f564403408a93c98d4bc076991ec3cf793ccc0c8694e9e57da9e6fd5cc6751a03d1ecf3ddfc92604fae82ae30be0ec5d50" +
        "5e40493bd0959691cc10ea74dce17a73f266c758dc5cff9691fe970d843b7ca0c3f305f935604f52a0bd5bc0132436749a562def544da4ad29399f6d" +
        "bb4ae33eb7cea3477b0d3ef9468e804ac07934fe88c02e3945b560e905682087246b11ef373cb63519e5e2d1629913ab796e49d5b3dd015a97d6f555" +
        "b43ce2ebf2c6396357e0b3eb6f0f95318fd5c293d5d423ae8a4098bd15575d7b93c971b34d84bf0680066e85d9f45d7714d771c55aa40ec2a5f12d51" +
        "2e9b8ed0407a682a6278c2ae230d41b7bc8a723b8eb8edb3de2c368b5b88ef4c44121dfa9a1ebed745ecc88dd1c65d1705c8a90b207b78a5c20fdd5b" +
        "a01277bccb856755b57867b06a795b04a9e9e187d3463132468fdd783c1b1793f8c59a716f2b37dfee296385edd7e025816fc89b314386600d00481f" +
        "64a149edf65a4ad3abf74dafba0ce43b5048c7c20863792082927b90d80e38866745ade07bec16608dd2cd75e632cbfe11e5934519f7be8ed99567aa" +
        "b1fa11b41ea7c21ee6fe94d7e457d418667afe055ad4aa1763a28e5c7331817a22f92fe65eb0ebe226c9e0ce64702b557b02707de310df5700aac5aa" +
        "864aa57afec5395ee8b82c25d05c3bbee50823f2b38b39960587808fd2bcaac86daf8531f295ac67ca32f32396ca9a9653f94b5b7625fa9fa2afdb34" +
        "d18c37a121b039201d5e98a4ec4f422193740dec32e3b32d651811cfeb3ad2b318dcf4af6928db17a16190e78addff2d7a5471d3a7064cc4224bffdf" +
        "0d9154d7127033c86d44da89c422c8a58d42ae9bf06154034ebda9bfc49dc366edf77409400f6fdb4544beea82152e5abc2e52f445a7a367f98fe57a" +
        "fe87b31ee5c0d401adb34c7b5c14bd78cba264e3dcae3267d442153782a0f4e83ff1f7d5b6b1e5d7cfe450f28ccf8f7f6449cc8e22a27a26839b4fd0" +
        "e8872fdca63b1e9a73c2b86e9bc1a6f4d295be2bdc9dc7b813191c896a66800f8010c50f564c3c8051c59efd902e823f0a584698888757cad1632e5e" +
        "36f053b693c68d655124929bd2855b5aa622d1b877ea73db4e5cb52a1087eb2e3bf692bb2fd7141b1cda05a5c00fc2481fcc5cbdf455cf7429cde832" +
        "aa229ce2c4256a5d0b27a66f30df2a5348388b203b8d1810b0fe05348d91501dcdc3f839346e060cce3fec9c438b6171df9f99ddc9d2947371cc8f0e" +
        "2855d2944815a4df2c0d1852a4055c5015d7c9de5d371b55fcc74af64ccc67e97b3bb5b7efc65ef63c2b32d5e2dfa4ab9038ee2369e3d6a5c001a4ec" +
        "fcec9d3680e9c8138271e2e8d2e675b60c7aaf121a9f1602f907e6aa137a0e9fe0945416f6a4a3412b452a29f9eee989ec1f895a5703e95310c9c083" +
        "c7447dbf9cedcfcf580d4176051d0db3c5e5f17c836f0772291b4960143c246752de8e0828d6c8943cb7463d0ae663df2997faeed5d4ea6c78dc7fc2" +
        "dcb1961a2e66263b23d2a8a16a1f6cb2544fd6febbc885a5cd30f21f02b273f0bc5e3ee5f4ef9ea93c95cf6c9000f9cfdb154d166e52bb182495e182"

    private fun nom(r: Resultat): String? = (r as? Resultat.Trouve)?.nom

    @JvmStatic
    fun main(args: Array<String>) {
        val h = Harnais("QUIC — nom annoncé dans le paquet Initial")
        val k = LecteurQuic.clesClient(LecteurQuic.hex("8394c8f03e515708"))
        fun hx(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
        h.egal("clé client (RFC 9001 A.1)", "1f369613dd76d5467730efcbe3b1a22d", hx(k.cle))
        h.egal("iv client (RFC 9001 A.1)", "fa044b2f42a3fd3b46fb255c", hx(k.iv))
        h.egal("hp client (RFC 9001 A.1)", "9f50449e04a0e810283a1e9933adedd2", hx(k.hp))

        h.egal("RFC 9001 A.2 → example.com", "example.com", nom(LecteurQuic.Assembleur().ajouter(LecteurQuic.hex(RFC_A2))))
        h.egal("deux trames CRYPTO dans le désordre", "www.youtube.com",
            nom(LecteurQuic.Assembleur().ajouter(LecteurQuic.hex(DEUX_TRAMES_DESORDRE))))

        val a = LecteurQuic.Assembleur()
        h.verifier("gros ClientHello : pas encore au 1er datagramme", a.ajouter(LecteurQuic.hex(GROS_1)) is Resultat.PasEncore)
        val r2 = a.ajouter(LecteurQuic.hex(GROS_2))
        h.egal("gros ClientHello : nom au 2e datagramme", "cdn.exemple-quic.net", nom(r2))
        h.verifier("gros ClientHello : extension ECH vue", (r2 as? Resultat.Trouve)?.ech == true)

        // Refus propres, jamais d'exception.
        val abime = LecteurQuic.hex(RFC_A2).also { it[600] = (it[600].toInt() xor 1).toByte() }
        h.verifier("paquet abîmé : pas de nom", LecteurQuic.Assembleur().ajouter(abime) !is Resultat.Trouve)
        val v2 = LecteurQuic.hex(RFC_A2).also { it[4] = 2 }
        h.verifier("autre version : pas de nom", LecteurQuic.Assembleur().ajouter(v2) !is Resultat.Trouve)
        h.verifier("datagramme vide : pas de nom", LecteurQuic.Assembleur().ajouter(ByteArray(0)) !is Resultat.Trouve)
        h.verifier("en-tête court : pas de nom", LecteurQuic.Assembleur().ajouter(byteArrayOf(0x40, 1, 2, 3)) !is Resultat.Trouve)
        val tronque = LecteurQuic.hex(RFC_A2).copyOf(300)
        h.verifier("paquet tronqué : pas de nom", LecteurQuic.Assembleur().ajouter(tronque) !is Resultat.Trouve)
        val hasard = java.util.Random(7)
        var exceptions = 0
        repeat(3000) {
            val b = LecteurQuic.hex(RFC_A2)
            repeat(1 + hasard.nextInt(8)) { b[hasard.nextInt(b.size)] = hasard.nextInt(256).toByte() }
            val c = if (hasard.nextBoolean()) b.copyOf(hasard.nextInt(b.size)) else b
            try { LecteurQuic.Assembleur().ajouter(c) } catch (_: Throwable) { exceptions += 1 }
        }
        h.egal("3000 paquets brouillés : aucune exception", 0, exceptions)
        val l = LecteurQuic.Assembleur()
        repeat(4) { l.ajouter(LecteurQuic.hex(GROS_1)) }
        h.verifier("au plus 4 datagrammes lus", l.ajouter(LecteurQuic.hex(GROS_2)) is Resultat.Absent)

        val code = h.bilan()
        if (code != 0) kotlin.system.exitProcess(code)
    }
}
