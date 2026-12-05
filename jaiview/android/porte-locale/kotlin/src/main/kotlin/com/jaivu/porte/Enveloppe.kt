package com.jaivu.porte

/** Un refus de forme (enveloppe.Refus). */
class Refus(val raison: String) : Exception(raison)

/**
 * Portage de enveloppe.py : un ordre = une petite enveloppe JSON signée Ed25519 par celui qui l'envoie.
 * Les NOMS des champs (v, id, de, a, genre, ref, motif, ts, corps, sig) sont le format signé : ils
 * restent fixes ici (les changer = un autre protocole). Tout le reste vient des réglages.
 */
class Enveloppe(val r: Reglages) {
    companion object {
        val CHAMPS_SIGNES = listOf("a", "corps", "de", "genre", "id", "motif", "ref", "ts", "v")
        val CHAMPS = CHAMPS_SIGNES + "sig"
        val HEX32 = Regex("[0-9a-f]{32}")
        private val ACQUITTE = Regex("[0-9]{1,15}")
        const val BORNE_40: Long = 1L shl 40

        /** modele_valide : 1 à `max` caractères imprimables, sans espace au bord. */
        fun modeleValideBrut(m: Any?, max: Int): Boolean =
            m is String && Py.len(m) in 1..max && Py.isprintable(m) && m == Py.strip(m)

        fun texte(o: Map<String, Any?>, k: String): String = o[k] as String
        fun entier(o: Map<String, Any?>, k: String): Long = o[k] as Long
    }

    private val g = r.genres
    private val ac = r.actions
    val prefixeOrdre: ByteArray = Json.versUtf8(r.prefixeOrdre)
    val prefixeReponse: ByteArray = Json.versUtf8(r.prefixeReponse)

    /** Du texte reçu vers un objet. Rien n'est encore vérifié. */
    fun analyser(brut: ByteArray): Any? {
        if (brut.size > r.tailleMax) throw Refus(r.raisons.tropGros)
        return try { Json.lire(Json.utf8(brut), strict = true, profondeurMax = r.profondeurJsonMax) } catch (e: ErreurJson) {
            throw Refus(r.raisons.illisible)
        }
    }

    fun modeleValide(m: Any?) = modeleValideBrut(m, r.modeleMax)

    private fun lireCorps(corps: String): Any? =
        try { Json.lire(corps, strict = true, profondeurMax = r.profondeurJsonMax) } catch (e: ErreurJson) { ErreurJson("") }

    /** (clé publique base64, expire) si le corps d'une session a la forme exacte, sinon null. */
    fun corpsSession(corps: Any?): Pair<String, Long>? {
        if (corps !is String) return null
        val d = lireCorps(corps)
        if (d !is Map<*, *> || d.keys != setOf("cle", "expire")) return null
        val cle = d["cle"] as? String ?: return null
        val expire = Py.entierDans(d["expire"], 0, BORNE_40) ?: return null
        val brut = Py.b64decode(cle) ?: return null
        if (brut.size != 32 || Py.b64encode(brut) != cle) return null
        return cle to expire
    }

    /** Le corps EXACT d'une délégation : le connecteur le reconstruit à l'octet près. */
    fun corpsDelegation(nom: String, cleB64: String): String =
        Json.canonique(linkedMapOf("action" to ac.externe, "cle" to cleB64, "nom" to nom, "projet" to ""))

    private fun titreValide(t: Any?, max: Int) = t is String && Py.len(t) in 1..max && Py.isprintable(t) && t == Py.strip(t)

    /** Le corps d'un envoi « projet », validé strictement ; null s'il n'a pas la forme exacte. */
    @Suppress("UNCHECKED_CAST")
    fun corpsProjet(corps: Any?): Map<String, Any?>? {
        if (corps !is String) return null
        val d = lireCorps(corps)
        if (d !is Map<*, *>) return null
        val a = d["action"] as? String ?: return null
        if (a !in ac.tous()) return null
        val attendus = when (a) {
            ac.creer -> setOf("action", "projet", "titre", "membres")
            ac.membres -> setOf("action", "projet", "membres")
            ac.ecrire -> setOf("action", "projet", "texte")
            ac.lire -> setOf("action", "projet", "apres")
            ac.externe -> setOf("action", "projet", "nom", "cle")
            ac.retirer -> setOf("action", "projet", "nom")
            ac.acces -> setOf("action", "projet", "nom", "expire")
            ac.etape -> setOf("action", "projet", "etape", "titre", "attitre")
            ac.cocher -> setOf("action", "projet", "etape", "fait")
            ac.fichier -> setOf("action", "projet", "fichier", "nom", "partie", "parties", "texte")
            ac.lireFichier -> setOf("action", "projet", "fichier")
            ac.fermer -> setOf("action", "projet")
            ac.archiver -> setOf("action", "projet", "archive")
            ac.supprimer -> setOf("action", "projet")
            ac.retirerFichier -> setOf("action", "projet", "fichier")
            ac.pause -> setOf("action", "projet", "pause")
            else -> return null
        }
        // 0.17.3 : « tranche » (octet de début, entier ≥ 0) est permis EN PLUS sur les deux lectures seulement.
        val lecture = a == ac.lire || a == ac.lireFichier
        if (d.keys != attendus && !(lecture && d.keys == attendus + Porte.CHAMP_TRANCHE)) return null
        val projet = d["projet"] as? String ?: return null
        val m = d as Map<String, Any?>
        if (Porte.CHAMP_TRANCHE in m) Py.entierDans(m[Porte.CHAMP_TRANCHE], 0, BORNE_40) ?: return null
        if (a == ac.archiver && m["archive"] !is Boolean) return null
        if (a == ac.pause && m["pause"] !is Boolean) return null
        if (a in listOf(ac.etape, ac.cocher, ac.fichier, ac.lireFichier, ac.retirerFichier)) {
            if (!HEX32.matches(projet)) return null
            if ((a == ac.etape || a == ac.cocher) && !(m["etape"] is String && HEX32.matches(m["etape"] as String))) return null
            if ((a == ac.fichier || a == ac.lireFichier || a == ac.retirerFichier) && !(m["fichier"] is String && HEX32.matches(m["fichier"] as String))) return null
            if (a == ac.etape) {
                if (!titreValide(m["titre"], r.projetEtapeMax)) return null
                val q = m["attitre"]
                if (q !is String || (q.isNotEmpty() && !Identites.nomValide(q))) return null
            }
            if (a == ac.cocher && m["fait"] !is Boolean) return null
            if (a == ac.fichier) {
                val nom = m["nom"]
                if (nom !is String || Py.len(nom) !in 1..r.projetFichierNomMax || !Py.isprintable(nom) || nom != Py.strip(nom)
                    || nom.contains('/') || nom.contains('\\')) return null
                val partie = m["partie"]; val parties = m["parties"]
                if (partie !is Long || parties !is Long || !(1 <= partie && partie <= parties && parties <= r.projetFichierPartiesMax)) return null
                val t = m["texte"]
                if (t !is String || Py.len(t) !in 1..r.projetFichierPartieMax) return null
            }
            return m
        }
        if (a == ac.acces) {
            if (projet != "" || !Identites.nomValide(m["nom"])) return null
            Py.entierDans(m["expire"], 0, BORNE_40) ?: return null
            return m
        }
        if (a == ac.externe || a == ac.retirer) {
            if (projet != "" || !Identites.nomValide(m["nom"])) return null
            if (a == ac.externe) {
                val c = m["cle"]
                val brut = if (c is String) (Py.b64decode(c) ?: return null) else ByteArray(0)
                if (brut.size != 32 || Py.b64encode(brut) != c) return null
                if (corps != corpsDelegation(m["nom"] as String, c as String)) return null
            }
            return m
        }
        if (a == ac.lire) {
            if (projet != "" && !HEX32.matches(projet)) return null
            Py.entierDans(m["apres"], 0, BORNE_40) ?: return null
            return m
        }
        if (!HEX32.matches(projet)) return null
        if ("titre" in m && !titreValide(m["titre"], r.projetTitreMax)) return null
        if ("membres" in m) {
            val l = m["membres"]
            if (l !is List<*> || l.size > r.projetMembresMax || l.toSet().size != l.size || !l.all { Identites.nomValide(it) }) return null
        }
        if ("texte" in m) {
            val t = m["texte"]
            if (t !is String || Py.len(t) !in 1..r.projetTexteMax || Py.strip(t) == "") return null
        }
        return m
    }

    /** La forme exacte, sans rien de plus ni de moins. Lève Refus sinon. */
    fun validerForme(o: Any?, avecSignature: Boolean = true) {
        val f = r.raisons.formeInvalide
        val attendus = if (avecSignature) CHAMPS else CHAMPS_SIGNES
        if (o !is Map<*, *> || o.keys != attendus.toSet()) throw Refus(f)
        if (o["v"] != r.versionEnveloppe) throw Refus(f)
        val id = o["id"]
        if (id !is String || !HEX32.matches(id)) throw Refus(f)
        if (!Identites.nomValide(o["de"]) || !Identites.nomValide(o["a"]) || o["de"] == o["a"]) throw Refus(f)
        val genre = o["genre"]
        if (genre !is String || genre !in g.tous()) throw Refus(f)
        val ref = o["ref"] as? String ?: throw Refus(f)
        if (genre !in g.avecRef && ref != "") throw Refus(f)
        if ((genre in g.pourLaPorte) != (o["a"] == r.nomPorte)) throw Refus(f)
        val motif = o["motif"]
        if (motif !is String || Py.len(motif) > r.motifMax) throw Refus(f)
        if (!Json.encodable(motif)) throw Refus(f)
        if ((genre in g.avecMotif) != (Py.strip(motif) != "")) throw Refus(f)
        if ((genre in g.deLaPorte) != (o["de"] == r.nomPorte)) throw Refus(f)
        if (genre in g.avecRef && !HEX32.matches(ref)) throw Refus(f)
        Py.entierDans(o["ts"], 1, BORNE_40) ?: throw Refus(f)
        val corps = o["corps"] as? String ?: throw Refus(f)
        if (!Json.encodable(corps)) throw Refus(f)
        if (genre == g.releve && !ACQUITTE.matches(corps)) throw Refus(f)
        if ((genre == g.carte || genre == g.etat) && corps != "") throw Refus(f)
        if (genre == g.reglage && !modeleValide(corps)) throw Refus(f)
        if (genre == g.session && corpsSession(corps) == null) throw Refus(f)
        if (genre == g.projet && corpsProjet(corps) == null) throw Refus(f)
        if (avecSignature) {
            val sig = o["sig"] as? String ?: throw Refus(f)
            val b = Py.b64decode(sig) ?: throw Refus(f)
            if (b.size != 64 || Py.b64encode(b) != sig) throw Refus(f)
        }
    }

    /** La forme canonique : toujours les mêmes octets pour le même ordre. */
    fun octetsASigner(o: Map<String, Any?>): ByteArray {
        val noyau = LinkedHashMap<String, Any?>()
        for (k in CHAMPS_SIGNES) noyau[k] = o[k]
        return prefixeOrdre + Json.canoniqueOctets(noyau)
    }

    fun signatureValide(o: Map<String, Any?>, pubBrute: ByteArray): Boolean {
        val sig = (o["sig"] as? String)?.let { Py.b64decode(it) } ?: return false
        val msg = try { octetsASigner(o) } catch (e: ErreurJson) { return false }
        return Ed25519.verifier(pubBrute, sig, msg)
    }

    fun signer(o: Map<String, Any?>, s: Signeur): LinkedHashMap<String, Any?> {
        validerForme(o, avecSignature = false)
        val signe = LinkedHashMap(o)
        signe["sig"] = Py.b64encode(s.signer(octetsASigner(o)))
        return signe
    }

    /** Ce que la porte signe dans sa réponse : tout sauf « sig_porte », forme canonique. */
    fun octetsReponse(rep: Map<String, Any?>): ByteArray =
        prefixeReponse + Json.canoniqueOctets(rep.filterKeys { it != "sig_porte" })

    /** L'enveloppe prête à être envoyée. */
    fun encoder(o: Map<String, Any?>): ByteArray = Json.canoniqueOctets(o)

    /** Une autorisation de session signée par la clé du PROPRIÉTAIRE ; (clé, expire) ou null. */
    fun sessionAutorisee(s: Any?, cleProprietaire: ByteArray, nomProprietaire: String): Pair<String, Long>? {
        try { validerForme(s, true) } catch (e: Refus) { return null }
        @Suppress("UNCHECKED_CAST") val m = s as Map<String, Any?>
        if (m["genre"] != g.session || m["de"] != nomProprietaire) return null
        if (!signatureValide(m, cleProprietaire)) return null
        val c = corpsSession(m["corps"]) ?: return null
        return if (c.second == 0L) null else c
    }

    // -------------------------------------------------------------- fabriques
    fun nouveau(de: String, a: String, genre: String, corps: String, ts: Long, id: String, ref: String = "", motif: String = ""): LinkedHashMap<String, Any?> =
        linkedMapOf("v" to r.versionEnveloppe, "id" to id, "de" to de, "a" to a, "genre" to genre,
            "ref" to ref, "motif" to motif, "ts" to ts, "corps" to corps)

    fun nouvelOrdre(de: String, a: String, corps: String, ts: Long, id: String) = nouveau(de, a, g.ordre, corps, ts, id)
    fun nouvelleReponse(de: String, a: String, ref: String, corps: String, ts: Long, id: String) = nouveau(de, a, g.reponse, corps, ts, id, ref = ref)
    fun nouveauMessage(de: String, a: String, corps: String, ts: Long, id: String) = nouveau(de, a, g.message, corps, ts, id)
    fun nouveauContournement(de: String, a: String, corps: String, motif: String, ts: Long, id: String) = nouveau(de, a, g.contournement, corps, ts, id, motif = motif)
    fun nouvelAvis(a: String, ref: String, motif: String, corps: String, ts: Long, id: String) = nouveau(r.nomPorte, a, g.avis, corps, ts, id, ref, motif)
    fun nouvelleDemandeCarte(de: String, ts: Long, id: String) = nouveau(de, r.nomPorte, g.carte, "", ts, id)
    fun nouvelleReleve(de: String, acquitte: Long, ts: Long, id: String) = nouveau(de, r.nomPorte, g.releve, acquitte.toString(), ts, id)
    fun nouveauReglage(de: String, poste: String, modele: String, ts: Long, id: String) = nouveau(de, poste, g.reglage, modele, ts, id)
    fun nouvelleSession(de: String, cleB64: String, expire: Long, ts: Long, id: String) =
        nouveau(de, r.nomPorte, g.session, Json.canonique(linkedMapOf("cle" to cleB64, "expire" to expire)), ts, id)
    fun nouvelleDemandeEtat(de: String, ts: Long, id: String) = nouveau(de, r.nomPorte, g.etat, "", ts, id)
    fun nouveauProjet(de: String, corps: Map<String, Any?>, ts: Long, id: String) = nouveau(de, r.nomPorte, g.projet, Json.canonique(corps), ts, id)
}
