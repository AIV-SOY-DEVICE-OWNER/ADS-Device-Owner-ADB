package com.jaivu.porte

class ErreurTable(message: String) : Exception(message)

/**
 * Portage de table.py : qui existe, et qui a le droit de donner un ordre à qui. Ne vaut rien sans
 * la signature du propriétaire, dont la clé publique est donnée à part (jamais prise dans la table).
 */
class Table private constructor(contenu: Map<String, Any?>, val sha256: String, private val r: Reglages) {
    companion object {
        val TYPES = listOf("proprietaire", "poste", "externe")

        @Suppress("UNCHECKED_CAST")
        fun validerContenu(d: Any?, r: Reglages) {
            if (d !is Map<*, *> || d.keys != setOf("v", "serie", "porte", "identites", "routes", "messages", "contournements"))
                throw ErreurTable("forme de la table invalide")
            if (d["v"] != r.versionTable) throw ErreurTable("version de table inconnue")
            val serie = d["serie"]
            if (!(serie is Long && serie >= 1) && !(serie is java.math.BigInteger && serie.signum() > 0))
                throw ErreurTable("« serie » doit être un entier à partir de 1")
            val identites = d["identites"] as? Map<String, Any?> ?: throw ErreurTable("aucune identité")
            if (identites.isEmpty()) throw ErreurTable("aucune identité")
            val clesVues = HashMap<String, String>()
            for ((nom, fiche) in identites) {
                if (!Identites.nomValide(nom)) throw ErreurTable("nom invalide")
                if (nom == r.nomPorte) throw ErreurTable("« ${r.nomPorte} » est un nom réservé")
                if (fiche !is Map<*, *> || fiche.keys != setOf("type", "cle")) throw ErreurTable("fiche invalide pour « $nom »")
                if (fiche["type"] !in TYPES) throw ErreurTable("type inconnu pour « $nom »")
                try { Identites.publiqueDepuisB64(fiche["cle"]) } catch (e: ErreurIdentite) { throw ErreurTable("« $nom » : ${e.message}") }
                val cle = fiche["cle"] as String
                clesVues[cle]?.let { throw ErreurTable("« $nom » et « $it » ont la même clé : une clé par identité") }
                clesVues[cle] = nom
            }
            try { Identites.publiqueDepuisB64(d["porte"]) } catch (e: ErreurIdentite) { throw ErreurTable("clé de la porte : ${e.message}") }
            clesVues[d["porte"] as String]?.let { throw ErreurTable("la porte et « $it » ont la même clé : une clé par identité") }
            fun type(n: String) = (identites[n] as Map<String, Any?>)["type"]
            fun listeNoms(c: Any?) = c is List<*> && c.all { it is String } && c.toSet().size == c.size

            val routes = d["routes"] as? Map<String, Any?> ?: throw ErreurTable("routes invalides")
            for ((de, cibles) in routes) {
                if (de !in identites) throw ErreurTable("route depuis un inconnu")
                if (type(de) == "externe") throw ErreurTable("un externe ne donne pas d'ordre : « $de »")
                if (!listeNoms(cibles)) throw ErreurTable("liste de routes invalide pour « $de »")
                for (a in cibles as List<String>) {
                    if (a !in identites) throw ErreurTable("route de « $de » vers un inconnu")
                    if (a == de) throw ErreurTable("« $de » ne se donne pas d'ordres à lui-même")
                    if (type(a) != "poste") throw ErreurTable("personne ne donne d'ordre à « $a »")
                }
            }
            val messages = d["messages"] as? Map<String, Any?> ?: throw ErreurTable("messages invalides")
            for ((de, cibles) in messages) {
                if (de !in identites || type(de) != "poste") throw ErreurTable("messages depuis autre chose qu'un poste")
                if (!listeNoms(cibles)) throw ErreurTable("liste de messages invalide pour « $de »")
                for (a in cibles as List<String>) {
                    if (a !in identites) throw ErreurTable("message de « $de » vers un inconnu")
                    if (a == de) throw ErreurTable("« $de » ne s'écrit pas à lui-même")
                    if (type(a) != "poste") throw ErreurTable("écrire au propriétaire est toujours permis : « $a » ne s'inscrit pas")
                }
            }
            val contournements = d["contournements"] as? Map<String, Any?> ?: throw ErreurTable("contournements invalides")
            for ((de, cibles) in contournements) {
                if (de !in identites || type(de) != "poste") throw ErreurTable("contournement depuis autre chose qu'un poste")
                if (!listeNoms(cibles)) throw ErreurTable("liste de contournements invalide pour « $de »")
                for (a in cibles as List<String>) {
                    if (a !in identites || type(a) != "poste" || a == de) throw ErreurTable("contournement de « $de » : invalide")
                    if (a in ((routes[de] as? List<*>) ?: emptyList<Any?>()))
                        throw ErreurTable("« $de » commande déjà « $a » directement : ce n'est pas un contournement")
                }
            }
        }

        /** table_depuis_octets : vérifie une table reçue (octets + signature) et la rend. */
        fun depuisOctets(brut: ByteArray, signatureB64: String, cleProprietaire: ByteArray, r: Reglages): Table =
            verifier(brut, signatureB64, cleProprietaire, r, signatureB64)

        private fun verifier(brut: ByteArray, signatureB64: String, cleProprietaire: ByteArray, r: Reglages, gardee: String?): Table {
            if (brut.size > r.tableTailleMax) throw ErreurTable("table reçue invalide")
            val sig = Py.b64decode(signatureB64)
            if (sig == null || !Ed25519.verifier(cleProprietaire, sig, Json.versUtf8(r.prefixeTable) + brut))
                throw ErreurTable("la table n'est pas signée par le propriétaire")
            val contenu = try { Json.lire(Json.utf8(brut), strict = true, profondeurMax = r.profondeurJsonMax) } catch (e: ErreurJson) {
                throw ErreurTable("table illisible")
            }
            validerContenu(contenu, r)
            @Suppress("UNCHECKED_CAST")
            val t = Table(contenu as Map<String, Any?>, Py.sha256hex(brut), r)
            t.brut = brut.copyOf()
            t.signature = gardee ?: Py.b64encode(sig)
            return t
        }

        /**
         * charger_table : la table et sa signature (texte du fichier .sig, espaces autour permis),
         * puis, si `etat` est donné, la règle « on ne recule jamais » (retenir_serie).
         */
        fun charger(brut: ByteArray, texteSignature: String, cleProprietaire: ByteArray, r: Reglages, etat: Stockage? = null): Table {
            if (brut.size > r.tableTailleMax) throw ErreurTable("table trop grosse")
            Py.b64decode(Py.strip(texteSignature)) ?: throw ErreurTable("signature de la table absente ou illisible")
            val t = verifier(brut, Py.strip(texteSignature), cleProprietaire, r, null)
            if (etat != null) retenirSerie(etat, t, r)
            return t
        }

        /**
         * On ne recule jamais : une table plus vieille que la dernière acceptée ici est refusée.
         * L'état est un fichier EN AJOUT SEUL : une ligne {"serie","sha256"} par table acceptée ; la
         * dernière ligne compte. Rien n'est réécrit.
         */
        fun retenirSerie(etat: Stockage, t: Table, r: Reglages) { if (controlerSerie(etat, t, r)) noterSerie(etat, t, r) }

        /** La règle « on ne recule jamais », SANS rien écrire. Rend vrai si la série est à noter. */
        fun controlerSerie(etat: Stockage, t: Table, r: Reglages): Boolean {
            val brut = etat.lire(r.nomEtatTable)
            if (brut != null && brut.isNotEmpty()) {
                val derniere = String(brut, Charsets.UTF_8).split('\n').lastOrNull { it.isNotEmpty() } ?: ""
                val e = try { Json.lire(derniere, strict = false, profondeurMax = r.profondeurJsonMax) } catch (x: ErreurJson) { null }
                val serie = (e as? Map<*, *>)?.get("serie")
                val sha = (e as? Map<*, *>)?.get("sha256")
                if (serie !is Long || sha !is String) throw ErreurTable("état de la table illisible : je refuse de continuer")
                if (t.serie < serie) throw ErreurTable("table plus vieille que la dernière acceptée (serie ${t.serie} < $serie)")
                if (t.serie == serie && t.sha256 != sha) throw ErreurTable("table différente avec la même « serie » : monte la serie de 1")
                if (t.serie == serie) return false
            }
            return true
        }

        /** Note la série (une ligne ajoutée) ; à n'appeler qu'une fois tout le reste réussi. */
        fun noterSerie(etat: Stockage, t: Table, r: Reglages) =
            etat.ajouter(r.nomEtatTable, Json.versUtf8(Json.canonique(linkedMapOf("serie" to t.serie, "sha256" to t.sha256)) + "\n"))
    }

    @Suppress("UNCHECKED_CAST")
    private val ids = contenu["identites"] as Map<String, Map<String, Any?>>
    val serie: Long = (contenu["serie"] as? Long) ?: throw ErreurTable("serie trop grande")
    private val types = LinkedHashMap<String, String>().also { m -> ids.forEach { (n, f) -> m[n] = f["type"] as String } }
    private val pub = LinkedHashMap<String, String>().also { m -> ids.forEach { (n, f) -> m[n] = f["cle"] as String } }
    private val cles = LinkedHashMap<String, ByteArray>().also { m -> pub.forEach { (n, c) -> m[n] = Identites.publiqueDepuisB64(c) } }
    @Suppress("UNCHECKED_CAST")
    private val routes = (contenu["routes"] as Map<String, List<String>>).mapValues { it.value.toSet() }
    @Suppress("UNCHECKED_CAST")
    private val messages = (contenu["messages"] as Map<String, List<String>>).mapValues { it.value.toSet() }
    @Suppress("UNCHECKED_CAST")
    private val contournements = (contenu["contournements"] as Map<String, List<String>>).mapValues { it.value.toSet() }
    val pubPorte: String = contenu["porte"] as String
    val clePorte: ByteArray = Identites.publiqueDepuisB64(pubPorte)
    var brut: ByteArray = ByteArray(0); private set
    var signature: String = ""; private set
    private val delegues = HashSet<String>()

    fun noms(): List<String> = types.keys.sortedWith(ParPointDeCode)

    // Délégations : participants externes autorisés par une délégation signée par le propriétaire,
    // gardée au journal (rejouée au démarrage). Jamais de route : un délégué ne fait que des projets.
    fun deleguer(nom: String, cleB64: String) {
        if (nom in types && nom !in delegues) throw ErreurTable("nom déjà connu")
        types[nom] = "externe"
        pub[nom] = cleB64
        cles[nom] = Identites.publiqueDepuisB64(cleB64)
        delegues.add(nom)
    }

    fun retirerDelegue(nom: String) {
        if (nom !in delegues) throw ErreurTable("pas un délégué")
        delegues.remove(nom)
        types.remove(nom); pub.remove(nom); cles.remove(nom)
    }

    /**
     * `clesExternes` d'une série signée par Erick : la clé d'un membre EXTERNE déjà inscrit est remplacée
     * (ex. clé perdue). Jamais un nouveau nom, jamais erick ni un poste ; une clé par identité.
     */
    private val clesRemplacees = LinkedHashMap<String, String>()
    fun remplacerClesExternes(m: Map<String, String>) {
        check(clesRemplacees.isEmpty() && delegues.isEmpty())
        for ((nom, c) in m) {
            if (types[nom] != "externe") throw ErreurTable("clesExternes : « $nom » n'est pas un membre externe de la table")
            if (c == pubPorte || pub.any { (n, k) -> n != nom && k == c }) throw ErreurTable("clesExternes : clé déjà prise par une autre identité")
        }
        for ((nom, c) in m) { pub[nom] = c; cles[nom] = Identites.publiqueDepuisB64(c); clesRemplacees[nom] = c }
    }
    fun clesRemplacees(): Map<String, String> = LinkedHashMap(clesRemplacees)

    fun estDelegue(nom: String) = nom in delegues
    fun cleB64(nom: String): String = pub.getValue(nom)
    fun connait(nom: Any?) = nom is String && nom in types
    fun typeDe(nom: String): String = types[nom] ?: throw ErreurTable("inconnu")
    fun typeOuNull(nom: String): String? = types[nom]
    fun cle(nom: String): ByteArray = cles.getValue(nom)
    fun peutOrdonner(de: String, a: String) = a in (routes[de] ?: emptySet())
    fun peutContourner(de: String, a: String) = a in (contournements[de] ?: emptySet())

    /** La même règle pour la porte qui dépose et pour le poste qui reçoit. */
    fun routePermise(genre: String, de: String, a: String): Boolean = when (genre) {
        r.genres.ordre -> peutOrdonner(de, a)
        r.genres.message -> peutEcrire(de, a)
        r.genres.contournement -> peutContourner(de, a)
        r.genres.reponse -> peutOrdonner(a, de) || peutContourner(a, de)
        else -> false
    }

    fun proprietaires(): List<String> = types.filterValues { it == "proprietaire" }.keys.sortedWith(ParPointDeCode)

    fun chefsDe(nom: String): List<String> =
        routes.filter { (x, c) -> nom in c && types[x] == "poste" }.keys.sortedWith(ParPointDeCode)

    private fun auDessus(nom: String): List<String> {
        val vus = ArrayList<String>(); val file = ArrayDeque(chefsDe(nom))
        while (file.isNotEmpty()) {
            val x = file.removeFirst()
            if (x !in vus) { vus.add(x); file.addAll(chefsDe(x)) }
        }
        return vus
    }

    fun peutEcrire(de: String, a: String): Boolean {
        if (types[de] != "poste" || a !in types) return false
        if (types[a] == "proprietaire") return true
        return a in (messages[de] ?: emptySet())
    }

    /** La carte d'une identité : qui elle est et à qui elle parle (carte_de). */
    fun carteDe(nom: String, modele: String = ""): Map<String, Any?> {
        if (nom !in types) throw ErreurTable("« $nom » n'est pas dans la table")
        fun fiche(n: String) = linkedMapOf<String, Any?>("nom" to n, "cle" to pub[n], "empreinte" to Identites.empreinte(pub[n]!!))
        val chefs = chefsDe(nom)
        val dessus = auDessus(nom)
        val jEcris = (messages[nom] ?: emptySet()).sortedWith(ParPointDeCode)
        val coequipiers = jEcris.filter { it !in dessus }
        val recours = dessus.filter { it !in chefs } + proprietaires()
        val subordonnes = (routes[nom] ?: emptySet()).sortedWith(ParPointDeCode)
        val contourne = (contournements[nom] ?: emptySet()).sortedWith(ParPointDeCode)
        val attendus = HashSet<String>()
        routes.forEach { (x, c) -> if (nom in c) attendus.add(x) }
        contournements.forEach { (x, c) -> if (nom in c) attendus.add(x) }
        messages.forEach { (x, c) -> if (nom in c) attendus.add(x) }
        attendus.addAll(subordonnes); attendus.addAll(contourne)
        if (types[nom] == "proprietaire") attendus.addAll(types.filterValues { it == "poste" }.keys)
        attendus.remove(nom)
        return linkedMapOf(
            "moi" to fiche(nom), "type" to types[nom], "modele" to modele, "serie" to serie,
            "porte" to linkedMapOf("nom" to r.nomPorte, "cle" to pubPorte, "empreinte" to Identites.empreinte(pubPorte)),
            "chef" to chefs.map { fiche(it) }, "coequipiers" to coequipiers.map { fiche(it) },
            "recours" to recours.filter { it != nom }.map { fiche(it) }, "subordonnes" to subordonnes.map { fiche(it) },
            "contournement_permis_vers" to contourne.map { fiche(it) },
            "attendus" to attendus.sortedWith(ParPointDeCode).map { fiche(it) },
        )
    }
}
