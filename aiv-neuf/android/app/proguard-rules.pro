# Règles ProGuard/R8 d'AIV.
#
# PRINCIPE : on ne garde QUE ce dont le système a besoin par réflexion. Tout le reste est
# obfusqué et réduit. Ajouter une règle `-keep` est une décision : chaque classe gardée
# avec son nom est une information offerte à qui lit l'APK.

# Composants déclarés au manifeste : le système les instancie par leur NOM, donc ils
# doivent survivre à l'obfuscation. La liste est celle du manifeste, et elle est vérifiée
# par verif/verifier-coherence.py (manifeste ↔ code).
-keep class com.jaivu.aiv.AivApplication { *; }
-keep class com.jaivu.aiv.ui.EcranPrincipal { *; }
-keep class com.jaivu.aiv.service.ServiceCollecte { *; }
-keep class com.jaivu.aiv.service.RecepteurDemarrage { *; }
-keep class com.jaivu.aiv.service.RecepteurRedemarrage { *; }
-keep class com.jaivu.aiv.service.RecepteurEcran { *; }
-keep class com.jaivu.aiv.service.RecepteurPaquets { *; }
-keep class com.jaivu.aiv.trio.RecepteurTrio { *; }
-keep class com.jaivu.aiv.vpn.ServiceVpn { *; }

# Les noms d'énumération sont utilisés dans les journaux et les événements (`name`). R8
# peut les réduire à des entiers, ce qui rendrait `RefusEvenement.name` illisible — et
# c'est exactement le nom qu'on écrit dans un diagnostic.
-keepclassmembers enum * {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}

# `javax.crypto` et `java.security` sont dans le framework : on ne les touche pas.
-dontwarn javax.crypto.**

# Aucune règle de journalisation, aucune règle de débogage : il n'y a pas de bibliothèque
# tierce à préserver, et aucun journal d'API à laisser lisible.