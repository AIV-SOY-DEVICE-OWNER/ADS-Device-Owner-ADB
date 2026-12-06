// Fichiers de construction Gradle — AIV (com.jaivu.aiv).
//
// PRÉREQUIS (à installer sur une machine de build) :
//   JDK 17, Android SDK 35, Gradle 8.10.2 (wrapper fourni).
//
// LICENCES DES DÉPENDANCES — détail dans THIRD_PARTY_NOTICES.md :
//   kotlin-stdlib      Apache-2.0
// Aucune autre dépendance. Pas d'AndroidX, pas d'OkHttp, pas de JUnit.
//
// POURQUOI SI PEU DE DÉPENDANCES
// Chaque dépendance est une surface d'attaque et une licence à justifier. AIV n'a besoin
// que de : un service de premier plan, un service VPN, des broadcasts, un Keystore et un
// POST HTTPS par minute. Tout cela est dans le framework. Le JSON, l'horloge, le HTTP,
// les tests : écrits ici, en code neuf, sous la licence du produit.
//
// Il n'y a PAS de `gradle-wrapper.jar` versionné : c'est un binaire. Le générer une fois
// sur une machine qui a Gradle : `gradle wrapper --gradle-version 8.10.2`.
// Un jar absent n'est pas un projet cassé : c'est un binaire volontairement exclu.
//
// AUCUNE CLÉ DE SIGNATURE n'est dans ce dépôt. Le build `release` exige une signature
// fournie au moment du build, sur décision du propriétaire.

plugins {
    id("com.android.application") version "9.5.3" apply false
    id("org.jetbrains.kotlin.android") version "2.0.21" apply false
}