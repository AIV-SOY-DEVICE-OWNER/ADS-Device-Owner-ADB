# Mécanique d'AIV 2.3.16 (référence, sans code)

Source : APK 2.3.16 installée sur le téléphone, copiée le 21 nov. 2026 dans `/root/aiv-v2/reference-aiv/`.
Règle : on retient la MÉCANIQUE (services, rôles, réglages, droits). AUCUNE ligne de code n'est reprise.

## Services (rôle, d'après les noms et le manifeste)
- `WatcherService` : surveillance continue.
- `RecorderService` : écriture du journal.
- `ScreenIntegrityService` : la pastille d'intégrité d'affichage (accessibilité).
- `NetworkCaptureService` : capture des flux réseau par un VPN local.
- `ResumeReceiver` : relance des services après redémarrage.

## Accessibilité (pastille d'intégrité)
- Lecture du contenu des fenêtres : oui.
- Capture d'écran : oui, seulement en cas d'anomalie.
- Types d'événements écoutés : masque 0x40383d (changements de fenêtre et de contenu, clics, défilements).
- Délai de notification : 250 ms. C'est ce délai qui rend la pastille réactive.

## Droits principaux
Internet, état réseau, démarrage, service de premier plan, notifications, statistiques d'usage, requête de liste des paquets, installation de paquets, Bluetooth (jusqu'à Android 11), intégration Shizuku.

## Ce que la nouvelle version doit garder de cette mécanique
- Un service de surveillance d'accessibilité avec une réactivité de l'ordre de 250 ms.
- Une capture d'écran limitée aux anomalies, stockée localement, détruite après 7 jours au plus.
- Un VPN local pour les flux réseau, avec le même principe de protection contre la boucle.

## À vérifier avant d'écrire le moteur
- Le comportement exact de la corrélation côté téléphone (pas encore décrit par Erick).
- Le 2.3.15 (`agent-inputs/aiv/AIV-2.3.15-ORIGINALE-REESSAI-signee.apk` sur OSS) : pas encore analysé.

## Moteur de corrélation (mécanique, source : dépôt My-Friend-Qjan, commit b744705 et documents du 12 oct. 2026)
Référence : documents `docs/AIV-CORRELATION-DIAGNOSTIC-20261012.md` et `reference-engine/README.md`. Aucune ligne de code reprise.

1. **Admission par lots** : les événements entrent par lots de 64. Un seul réveil atomique par lot.
2. **Validation d'un lot en une transaction** : le point de contrôle, les règles et la fenêtre de corrélation sont engagés ensemble. En cas d'erreur, retour arrière puis nouvelle tentative automatique. Les alertes attendent l'engagement.
3. **Le journal durable sert de file** : après redémarrage, la reprise repart du dernier point engagé. Journal en WAL, écriture synchrone complète : aucun allègement de durabilité.
4. **Calcul unique de l'identité** : le pedigree d'un événement est calculé une seule fois (le double calcul était la cause de la lenteur).
5. **Index couvrant** sur (acteur, flux) pour que les agrégats restent rapides.
6. **Flux inconnus conservés** (UNKNOWN) : ils restent dans la fenêtre à travers les interruptions. Aucune attribution par adresse IP ou par proximité d'heure. Pas de nouvelle recherche d'UID sur un ancien tuple fermé.
7. **Identification de l'UID** : interrogation bornée, avec tentatives monotones. Un résultat reçu après fermeture est rejeté. Un tuple réutilisé ne reçoit pas l'UID de l'ancien flux.
8. **Relais réseau natif** : une connexion TCP inconnue reçoit un RST fabriqué dans le VPN, sans ouvrir de socket distant. Ce cas est compté à part, jamais comme succès distant.
9. **Ordre de verrous** : le replay prend le verrou du moniteur AVANT la transaction (sinon interblocage possible).
10. **Mesures de référence (hôte)** : lecture de 64 lignes sur un million, médiane 0,024 ms. Quatre écrivains et quatre lecteurs : aucune perte sur 1 000 200 lignes.

## Essais à reproduire dans la version neuve
contention, charge, reprise après erreur injectée (retour arrière, nouvelle tentative, réouverture, fenêtre traversant les lots), volume, RST natif (1000 cas IPv4 et IPv6), sonde UID, journal SQLite.
