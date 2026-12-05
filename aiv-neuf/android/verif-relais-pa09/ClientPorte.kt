// Faux ClientPorte d'épreuve : même signature que postRelais du vrai. Jamais livré.
package com.jaivu.aiv.reseau
import java.io.IOException
class EchecTransport(val code: String) : IOException(code)
class ClientPorte(val relais: (String) -> Pair<Int, String>) {
    fun postRelais(chemin: String, entetes: Map<String, String>, corps: String): Pair<Int, String> = relais(corps)
}
