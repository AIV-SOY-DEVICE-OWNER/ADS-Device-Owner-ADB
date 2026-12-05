#!/usr/bin/env python3
"""Aide (26 nov. 2026, ADS 1.7.0) : écrit app/src/main/assets/etats-ads.json, le catalogue des états d'ADS.
La SOURCE des valeurs est le fichier JSON produit (relu strictement par l'app) ; ce script sert à le régénérer.
Table des codes reçus : tirée des inventaires PASTILLE-INVENTAIRE-{AIV-v2,JARVIS-v1,NAVIGATEUR-v1}.csv
(colonne signal_vers_ads, sans les lignes « - » et « <code> »)."""
import csv, json, re, sys
from pathlib import Path

R = Path('/root/aiv-v2/rapports')
SORTIE = Path('/root/aiv-v2/build-local/ads/app/src/main/assets/etats-ads.json')

V, J, O, RG = 'vert', 'jaune', 'orange', 'rouge'

def m(nom, couleur, commande, fr, en):
    return nom, {"couleur": couleur, "commande": commande, "fr": fr, "en": en}

def e(code, sujet, page, nfr, nen, genre, perime, motifs, retour=0, evenement=False):
    # 1.7.1 (décision d'Erick) : tout revient au vert seul quand la cause disparaît. Un état
    # « événement » sans retour explicite revient au vert après 1 h sans nouvelle panne.
    if evenement and retour == 0:
        retour = 3600
    return {"code": code, "sujet": sujet, "page": page, "nom": {"fr": nfr, "en": nen}, "genre": genre,
            "perime_s": perime, "retour_vert_s": retour, "evenement": evenement, "motifs": dict(motifs)}

ETATS = [
 e("ads.device_owner", "ads", "mise_en_service", "Gestion du téléphone", "Phone management", "f", 900, [
   m("ok", V, "aucune", "ADS est propriétaire du téléphone (vérifié il y a {age}).", "ADS owns the phone (checked {age} ago)."),
   m("a_activer", J, "aucune", "ADS n'est pas encore activé sur ce téléphone : ouvre « Mise en service ».", "ADS is not activated on this phone yet: open “Setup”."),
   m("perdu", RG, "notifier_personne", "ADS n'est plus propriétaire du téléphone : plus de journaux de sécurité ni de réseau.", "ADS no longer owns the phone: no more security or network logs.")]),
 e("ads.gardien", "ads", "accueil", "Gardien", "Guardian", "m", 900, [
   m("ok", V, "aucune", "Le gardien est en place ; il se réveille aux événements du téléphone.", "The guardian is in place; it wakes on phone events."),
   m("arrete", O, "gardien_demarrer", "Le gardien est arrêté : la surveillance ne tourne plus.", "The guardian is stopped: nothing is watched.")]),
 e("ads.configuration", "ads", "", "Configuration", "Configuration", "f", 900, [
   m("ok", V, "aucune", "La configuration est lue et acceptée.", "The configuration is read and accepted."),
   m("refusee", O, "reveil_ia", "La configuration est refusée : le gardien ne démarre pas.", "The configuration is refused: the guardian does not start.")]),
 e("ads.envoi", "ads", "", "Envoi", "Sending", "m", 900, [
   m("ok", V, "aucune", "La destination d'envoi a renvoyé un reçu vérifié et la liaison répond.", "The sending destination returned a verified receipt and the link answers."),
   m("sans_destination", V, "aucune", "Pas de destination d'envoi pour l'instant : les événements restent sur ce téléphone ({n}), rien n'est perdu.", "No sending destination yet: events stay on this phone ({n}), nothing is lost."),
   m("sans_recu", J, "aucune", "Une destination est choisie, mais aucun reçu vérifié n'est arrivé.", "A destination is set, but no verified receipt has arrived.")]),
 e("ads.reseau", "ads", "", "Réseau", "Network", "m", 900, [
   m("ok", V, "aucune", "Le téléphone a un réseau.", "The phone has a network."),
   m("sans_objet", V, "aucune", "Pas de réseau ; ADS n'envoie rien pour l'instant (pas de destination), rien n'est perdu.", "No network; ADS sends nothing for now (no destination), nothing is lost."),
   m("aucun", J, "notifier_personne", "Aucun réseau alors qu'une destination d'envoi est choisie : tout attend sur le téléphone.", "No network while a sending destination is set: everything waits on the phone.")]),
 e("ads.badge", "ads", "", "Badge du téléphone", "Phone badge", "m", 900, [
   m("inutile", V, "aucune", "Pas de destination d'envoi : le badge ne sert pas pour l'instant.", "No sending destination: the badge is not needed for now."),
   m("ok", V, "aucune", "Badge présent, encore {n} jours.", "Badge present, {n} more days."),
   m("absent", J, "notifier_personne", "Une destination est choisie mais le téléphone n'a pas de badge.", "A destination is set but the phone has no badge."),
   m("expire_bientot", J, "notifier_personne", "Le badge expire dans {n} jours.", "The badge expires in {n} days.")]),
 e("ads.batterie", "ads", "batterie", "Exemption de batterie", "Battery exemption", "f", 900, [
   m("ok", V, "aucune", "ADS est exempté de l'économie de batterie.", "ADS is exempt from battery saving."),
   m("non_exemptee", J, "notifier_personne", "ADS n'est pas exempté : Android peut endormir le gardien.", "ADS is not exempt: Android may put the guardian to sleep.")]),
 e("ads.tour", "ads", "", "Tours du gardien", "Guardian rounds", "mp", 0, [
   m("ok", V, "aucune", "Le dernier tour s'est fini sans erreur.", "The last round ended without error."),
   m("erreur", J, "reveil_ia", "Le dernier tour a rencontré une erreur ; le suivant repart.", "The last round hit an error; the next one restarts.")], evenement=True),
 e("ads.journaux_natifs", "ads", "", "Journaux de sécurité et de réseau", "Security and network logs", "mp", 900, [
   m("ok", V, "aucune", "Les journaux de sécurité et de réseau d'Android sont allumés.", "Android security and network logs are on."),
   m("coupes", O, "journaux_natifs", "Un journal d'Android (sécurité ou réseau) reste coupé malgré la réactivation.", "An Android log (security or network) stays off despite re-enabling.")]),
 e("ads.lot_reseau", "ads", "", "Lots du journal réseau", "Network log batches", "mp", 0, [
   m("ok", V, "aucune", "Aucun lot du journal réseau perdu.", "No network log batch lost."),
   m("perdu", RG, "reveil_ia", "Un lot du journal réseau a été refusé par Android : ces connexions sont perdues (revient au vert au lot suivant reçu).", "A network log batch was refused by Android: those connections are lost (back to green at the next batch received).")], retour=3600, evenement=True),
 e("ads.empreintes", "ads", "", "Empreintes", "Fingerprints", "fp", 900, [
   m("ok", V, "aucune", "La clé des empreintes est dans la puce du téléphone.", "The fingerprint key is in the phone's chip."),
   m("reduit", O, "reveil_ia", "Clé des empreintes hors de la puce : les empreintes de ce démarrage sont faibles.", "Fingerprint key outside the chip: this boot's fingerprints are weak.")]),
 e("ads.horloge", "ads", "", "Horloge", "Clock", "f", 0, [
   m("ok", V, "aucune", "L'heure murale suit l'horloge du téléphone.", "Wall time follows the phone clock."),
   m("saut", J, "aucune", "L'heure murale a sauté de {duree} ; le repère du démarrage reste juste.", "Wall time jumped by {duree}; the boot reference stays right.")], retour=3600, evenement=True),
 e("ads.notifications", "ads", "", "Notifications d'ADS", "ADS notifications", "fp", 900, [
   m("ok", V, "aucune", "ADS peut prévenir par notification.", "ADS can warn by notification."),
   m("bloquees", O, "reveil_ia", "Les notifications d'ADS sont coupées : ADS ne peut plus prévenir.", "ADS notifications are off: ADS can no longer warn.")]),
 e("aiv.tunnel_permanent", "aiv", "", "Tunnel toujours actif d'AIV", "AIV always-on tunnel", "m", 900, [
   m("ok", V, "aucune", "AIV est le VPN toujours actif du téléphone.", "AIV is the phone's always-on VPN."),
   m("refuse", O, "tunnel_assurer", "AIV n'est pas le VPN toujours actif : le tunnel ne repartira pas seul.", "AIV is not the always-on VPN: the tunnel will not restart by itself.")]),
 e("aiv.tunnel", "aiv", "", "Tunnel d'AIV", "AIV tunnel", "m", 900, [
   m("ok", V, "aucune", "Le tunnel d'AIV est présent.", "The AIV tunnel is present."),
   m("tombe", O, "tunnel_assurer", "Le tunnel d'AIV est tombé : la capture réseau est arrêtée.", "The AIV tunnel is down: network capture is stopped.")]),
 e("aiv.trou", "aiv", "", "Capture de secours", "Backup capture", "f", 300, [
   m("ok", V, "aucune", "Pas de trou de capture : le tunnel d'AIV est là.", "No capture gap: the AIV tunnel is there."),
   m("ouvert", J, "aucune", "Le tunnel d'AIV manque depuis {duree} : ADS continue de collecter seul ce qu'il voit et relance le tunnel.", "The AIV tunnel has been missing for {duree}: ADS keeps collecting on its own what it sees and restarts the tunnel.")]),
 e("aiv.appops", "aiv", "", "Relevé AppOps pour AIV", "AppOps reading for AIV", "m", 900, [
   m("ok", V, "aucune", "Le relevé AppOps a réussi.", "The AppOps reading succeeded."),
   m("echec", O, "tour_suivant", "Le relevé AppOps a échoué : AIV ne reçoit plus ces informations.", "The AppOps reading failed: AIV no longer gets this information.")]),
 e("aiv.envoi_famille", "aiv", "", "Messages d'ADS vers AIV", "ADS messages to AIV", "mp", 0, [
   m("ok", V, "aucune", "Le dernier message d'ADS vers AIV est parti.", "The last ADS message to AIV left."),
   m("echec", J, "reveil_ia", "Un message d'ADS vers AIV n'a pas pu partir : AIV garde l'ancienne liste.", "An ADS message to AIV could not leave: AIV keeps the old list.")], evenement=True),
 e("ads.liste_protegee", "ads", "protegees", "Liste des apps protégées", "Protected apps list", "f", 900, [
   m("ok", V, "aucune", "La liste des apps protégées est lue.", "The protected apps list is read."),
   m("illisible", O, "reveil_ia", "La liste des apps protégées est illisible : la protection n'est pas transmise.", "The protected apps list is unreadable: protection is not passed on.")]),
 e("aiv.vie", "aiv", "", "AIV", "AIV", "f", 900, [
   m("ok", V, "aucune", "AIV a répondu il y a {duree}.", "AIV answered {duree} ago."),
   m("muette", O, "trio_reveil", "AIV ne répond plus depuis {duree}.", "AIV has not answered for {duree}."),
   m("jamais", O, "trio_reveil", "AIV n'a pas encore répondu depuis le démarrage.", "AIV has not answered since boot."),
   m("absente", O, "notifier_personne", "AIV n'est pas installée.", "AIV is not installed."),
   m("desactivee", O, "notifier_personne", "AIV est désactivée.", "AIV is disabled.")]),
 e("ads.relance", "ads", "", "Relance des apps", "App relaunch", "f", 0, [
   m("ok", V, "aucune", "Aucune relance en échec.", "No failed relaunch."),
   m("echec", O, "reveil_ia", "ADS n'a trouvé aucun moyen de relancer une app (tentative {tentative}).", "ADS found no way to relaunch an app (attempt {tentative})."),
   m("visible", J, "aucune", "Une relance a dû ouvrir l'app devant la personne.", "A relaunch had to open the app in front of the person.")], retour=3600, evenement=True),
 e("jarvis.app", "jarvis", "", "Jarvis", "Jarvis", "m", 900, [
   m("ok", V, "aucune", "Jarvis est installé et activé.", "Jarvis is installed and enabled."),
   m("absente", O, "notifier_personne", "Jarvis n'est pas installé.", "Jarvis is not installed."),
   m("desactivee", O, "notifier_personne", "Jarvis est désactivé.", "Jarvis is disabled.")]),
 e("nav.app", "nav", "", "JaiView", "JaiView", "m", 900, [
   m("ok", V, "aucune", "Le navigateur JaiView est installé et activé.", "The JaiView browser is installed and enabled."),
   m("absente", O, "notifier_personne", "Le navigateur JaiView n'est pas installé.", "The JaiView browser is not installed."),
   m("desactivee", O, "notifier_personne", "Le navigateur JaiView est désactivé.", "The JaiView browser is disabled.")]),
 e("termux.vie", "termux", "outils", "Termux", "Termux", "m", 300, [
   m("ok", V, "aucune", "Termux et Debian sont vus dans la liste des processus (il y a {age}).", "Termux and Debian are seen in the process list ({age} ago)."),
   m("termux_absent", O, "maintien_termux", "Le processus de Termux n'est pas vu.", "The Termux process is not seen."),
   m("debian_absent", O, "maintien_termux", "Debian ne tourne pas dans Termux.", "Debian is not running in Termux."),
   m("non_installe", O, "notifier_personne", "Termux n'est pas installé.", "Termux is not installed.")]),
 e("termux.claude_code", "termux", "outils", "Claude Code", "Claude Code", "m", 300, [
   m("ok", V, "aucune", "Le processus de Claude Code est vu dans Termux.", "The Claude Code process is seen in Termux."),
   m("absent", O, "maintien_termux", "Claude Code ne tourne pas : ADS demande à Termux son maintien (voie fixe « maintenir »).", "Claude Code is not running: ADS asks Termux to keep things up (fixed “maintenir” path).")]),
 # 2 déc. 2026 (go d'Erick, n° 3197) : « termux.connecteur » retiré : l'ancien connecteur.py (8443 réseau local) est remplacé par apigateway.
 e("jarvis.entree_locale", "jarvis", "", "Entrée locale de Jarvis", "Jarvis local entry", "f", 300, [
   m("ok", V, "aucune", "Jarvis écoute sur le port 47321 (vu il y a {age} ; écoute, pas une réponse).", "Jarvis listens on port 47321 (seen {age} ago; listening, not an answer)."),
   m("fermee", O, "ouvrir_jarvis", "Personne n'écoute sur le port 47321 : Jarvis ne reçoit plus d'ordres ; ADS ouvre Jarvis pour rouvrir son entrée.", "Nobody listens on port 47321: Jarvis no longer gets orders; ADS opens Jarvis to reopen its entry.")]),
 e("aiv.relais", "aiv", "", "Relais d'AIV", "AIV relay", "m", 300, [
   m("ok", V, "aucune", "Le relais écoute sur 127.0.0.1:8443, tenu par Termux (vu il y a {age} ; écoute, pas un reçu).", "The relay listens on 127.0.0.1:8443, held by Termux (seen {age} ago; listening, not a receipt)."),
   m("ferme", O, "reveil_ia", "Personne n'écoute sur 127.0.0.1:8443 : les envois d'AIV attendent.", "Nobody listens on 127.0.0.1:8443: AIV sending waits.")]),
 e("termux.relance", "termux", "outils", "Relance par Termux", "Restart through Termux", "f", 0, [
   m("ok", V, "aucune", "La dernière demande de relance à Termux est partie.", "The last restart request to Termux left."),
   m("refusee", O, "notifier_personne", "La demande de relance à Termux est refusée (autorisation ou Termux absents).", "The restart request to Termux is refused (permission or Termux missing).")], evenement=True),
 e("termux.observation", "termux", "outils", "Constat de Termux", "Termux check", "m", 300, [
   m("ok", V, "aucune", "ADS lit les processus et les ports par son lien shell.", "ADS reads processes and ports through its shell link."),
   m("non_observable", O, "lien_reconnexion", "ADS ne peut plus constater Termux : son lien shell est tombé.", "ADS can no longer check Termux: its shell link is down.")]),
 e("compagnon.shizuku", "outils", "outils", "Serveur Shizuku", "Shizuku server", "m", 300, [
   m("ok", V, "aucune", "Le serveur Shizuku tourne.", "The Shizuku server runs."),
   m("arrete", O, "shizuku_relance", "Le serveur Shizuku est arrêté ; ADS le relance.", "The Shizuku server is stopped; ADS restarts it.")]),
 e("compagnon.aiv", "aiv", "", "Processus d'AIV", "AIV process", "m", 300, [
   m("ok", V, "aucune", "Le processus d'AIV tourne.", "The AIV process runs."),
   m("arrete", O, "trio_reveil", "Le processus d'AIV n'est pas vu ; ADS la réveille (recul).", "The AIV process is not seen; ADS wakes it (with backoff).")]),
 e("compagnon.navigateur", "nav", "", "Processus de JaiView", "JaiView process", "m", 300, [
   m("ok", V, "aucune", "Le navigateur JaiView est ouvert.", "The JaiView browser is open."),
   m("arrete", V, "aucune", "Le navigateur JaiView est fermé : ce n'est pas une panne.", "The JaiView browser is closed: not a failure.")]),
 e("compagnon.jarvis", "jarvis", "", "Processus de Jarvis", "Jarvis process", "m", 300, [
   m("ok", V, "aucune", "Le processus de Jarvis tourne.", "The Jarvis process runs."),
   m("arrete", J, "ouvrir_jarvis", "Jarvis est fermé ; ADS l'ouvre pour que son entrée 47321 revienne.", "Jarvis is closed; ADS opens it so its 47321 entry comes back.")]),
 e("ads.lien_shell", "ads", "outils", "Lien shell d'ADS", "ADS shell link", "m", 300, [
   m("ok", V, "aucune", "Le lien shell est établi et le journal du téléphone est lu.", "The shell link is up and the phone log is read."),
   m("connexion", J, "lien_reconnexion", "Le lien shell est en cours de connexion.", "The shell link is connecting."),
   m("appairage", O, "notifier_personne", "Le lien shell demande un appairage : la collecte du journal est arrêtée.", "The shell link needs pairing: log collection is stopped."),
   m("tombe", O, "lien_reconnexion", "Le lien shell est tombé : la collecte du journal est arrêtée.", "The shell link is down: log collection is stopped."),
   m("arrete", O, "collecte_reessai", "Le service shell d'ADS ne tourne pas.", "The ADS shell service is not running."),
   m("erreur", O, "reveil_ia", "Le service shell d'ADS refuse sa configuration ou sa clé.", "The ADS shell service refuses its configuration or key.")]),
 e("ads.debogage", "ads", "outils", "Débogage sans fil", "Wireless debugging", "m", 0, [
   m("ok", V, "aucune", "Le débogage sans fil est disponible pour le lien.", "Wireless debugging is available for the link."),
   m("refuse", O, "notifier_personne", "ADS ne peut pas rallumer le débogage sans fil : le lien ne reviendra pas seul.", "ADS cannot turn wireless debugging back on: the link will not come back alone.")], evenement=True),
 e("ads.collecte", "ads", "outils", "Démarrage de la collecte", "Collection start", "m", 0, [
   m("ok", V, "aucune", "Android a accepté le démarrage de la collecte.", "Android accepted the collection start."),
   m("refusee", O, "collecte_reessai", "Android a refusé le démarrage de la collecte ; nouvel essai programmé.", "Android refused the collection start; a new try is scheduled.")], evenement=True),
 e("ads.auto_surveillance", "ads", "outils", "Auto-surveillance d'ADS", "ADS self-watch", "f", 0, [
   m("ok", V, "aucune", "La veille qui relance ADS est en place.", "The watch that restarts ADS is in place."),
   m("erreur", O, "veille_pose", "La veille qui relance ADS n'a pas pu être posée.", "The watch that restarts ADS could not be set."),
   m("empreinte", O, "reveil_ia", "Le script de veille ne correspond pas à son empreinte : refusé.", "The watch script does not match its fingerprint: refused.")], evenement=True),
 e("ads.releves", "ads", "outils", "Relevés du téléphone", "Phone snapshots", "mp", 7200, [
   m("ok", V, "aucune", "Les derniers relevés de l'état du téléphone ont réussi.", "The last phone state snapshots succeeded."),
   m("echec", J, "tour_suivant", "{n} relevés ont échoué au dernier tour ; le suivant est dans une heure.", "{n} snapshots failed in the last round; the next is in one hour.")]),
 e("ads.bip", "ads", "", "Réveil de claude-termux", "claude-termux wake-up", "m", 900, [
   m("ok", V, "aucune", "ADS lit les notifications de Jarvis et peut biper claude-termux.", "ADS reads Jarvis notifications and can beep claude-termux."),
   m("ecoute_coupee", O, "notifier_personne", "ADS n'a pas l'accès aux notifications : claude-termux n'est plus réveillé.", "ADS has no notification access: claude-termux is no longer woken."),
   m("refuse", O, "notifier_personne", "Le bip vers claude-termux est refusé (autorisation ou Termux absents).", "The beep to claude-termux is refused (permission or Termux missing).")]),
 e("ads.stockage", "ads", "", "Événements gardés", "Stored events", "mp", 900, [
   m("ok", V, "aucune", "{n} événements gardés, sous le seuil d'alerte.", "{n} events stored, below the alert threshold."),
   m("alerte", V, "aucune", "{n} événements gardés (plus de {seuil}) : rien n'est effacé, la place du téléphone est suivie à part.", "{n} events stored (over {seuil}): nothing is erased, phone space is watched separately."),
   m("critique", J, "aucune", "{n} événements gardés (plus de {seuil}) : à archiver un jour, rien n'est effacé.", "{n} events stored (over {seuil}): to archive some day, nothing is erased.")]),
 e("ads.evenements", "ads", "", "Événements refusés", "Refused events", "mp", 0, [
   m("ok", V, "aucune", "Aucun événement refusé.", "No refused event."),
   m("refuse", RG, "reveil_ia", "Des événements ont été refusés par le journal ({n} depuis le démarrage d'ADS) : ils sont perdus.", "Events were refused by the log ({n} since ADS started): they are lost.")], retour=3600, evenement=True),
 e("ads.tampon", "ads", "", "File d'attente des événements", "Event queue", "f", 0, [
   m("ok", V, "aucune", "Chaque événement est écrit tout de suite dans la base du téléphone.", "Every event is written at once to the phone database."),
   m("attente", J, "notifier_personne", "La base refuse d'écrire : {n} événements attendent en mémoire, dans l'ordre, rien n'est perdu.", "The database refuses writes: {n} events wait in memory, in order, nothing is lost."),
   m("perdu", RG, "reveil_ia", "Mémoire d'attente pleine : {n} événements perdus.", "Waiting memory full: {n} events lost.")], evenement=True),
 e("ads.espace_releves", "ads", "outils", "Place sur le téléphone", "Phone space", "f", 900, [
   m("ok", V, "aucune", "{n} Mo libres sur le téléphone : la place suffit.", "{n} MB free on the phone: space is enough."),
   m("proche", J, "notifier_personne", "Plus que {n} Mo libres : rien n'est effacé, il faudra archiver.", "Only {n} MB free: nothing is erased, archiving will be needed."),
   m("limite", RG, "notifier_personne", "Plus que {n} Mo libres : perte imminente si rien n'est fait.", "Only {n} MB free: loss is imminent if nothing is done.")]),
 e("aiv.refus", "aiv", "", "Refus d'AIV", "AIV refusals", "mp", 0, [
   m("ok", V, "aucune", "AIV n'a refusé aucun message d'ADS.", "AIV refused no ADS message."),
   m("recu", O, "reveil_ia", "AIV a refusé des messages d'ADS ({n} fois).", "AIV refused ADS messages ({n} times).")], retour=3600, evenement=True),
 e("ads.messages_recus", "ads", "", "Messages des autres apps", "Messages from other apps", "mp", 0, [
   m("ok", V, "aucune", "Aucun message des autres apps refusé.", "No message from other apps refused."),
   m("refuse", J, "reveil_ia", "ADS a refusé un message d'une autre app ({n} fois) : il est perdu.", "ADS refused a message from another app ({n} times): it is lost.")], retour=3600, evenement=True),
 e("ads.ouverture", "ads", "", "Ouverture des apps", "Opening apps", "f", 0, [
   m("ok", V, "aucune", "La dernière ouverture demandée par ADS a été acceptée par Android.", "The last opening asked by ADS was accepted by Android."),
   m("refusee", O, "notifier_personne", "Android a refusé qu'ADS ouvre une app (Jarvis ou JaiView) : il faut l'ouvrir à la main.", "Android refused that ADS opens an app (Jarvis or JaiView): it must be opened by hand.")], retour=3600, evenement=True),
 e("ads.canal_etat", "ads", "", "Récepteur des signaux", "Signal receiver", "m", 900, [
   m("ok", V, "aucune", "Le récepteur des signaux des autres apps est en place ({n} reçus).", "The receiver for other apps' signals is in place ({n} received)."),
   m("coupe", O, "reveil_ia", "Le récepteur des signaux des autres apps est désactivé.", "The receiver for other apps' signals is disabled.")]),
 e("aiv.accessibilite", "aiv", "", "Pastille d'AIV", "AIV badge", "f", 900, [
   m("ok", V, "aucune", "Le service d'accessibilité d'AIV (sa pastille) est allumé.", "AIV's accessibility service (its badge) is on."),
   m("coupee", O, "notifier_personne", "Le service d'accessibilité d'AIV est coupé : la pastille a disparu.", "AIV's accessibility service is off: the badge is gone.")]),
]

def g(fr_m, fr_f, en):
    return {"m": {"fr": fr_m, "en": en}, "f": {"fr": fr_f, "en": en},
            "mp": {"fr": fr_m + "s", "en": en}, "fp": {"fr": fr_f + "s", "en": en}}

# Noms fr/en des codes reçus (mots simples, à partir de la colonne « etat » des inventaires).
NOMS = {l.split('\t')[0]: l.split('\t')[1:] for l in Path(__file__).with_name('codes-recus-noms.tsv').read_text(encoding='utf-8').splitlines() if l}

def recus():
    out = {"aiv": {}, "jarvis": {}, "nav": {}}
    for f in ('PASTILLE-INVENTAIRE-AIV-v2.csv', 'PASTILLE-INVENTAIRE-JARVIS-v1.csv', 'PASTILLE-INVENTAIRE-NAVIGATEUR-v1.csv'):
        for x in csv.DictReader(open(R / f, encoding='utf-8')):
            code = x['signal_vers_ads'].split(' ')[0].split(',')[0].strip()
            if not re.match(r'^(aiv|jarvis|nav)\.[a-z][a-z0-9_]{1,40}$', code): continue
            role = code.split('.')[0]
            if code in out[role]: continue
            couleur = x['couleur'].split(':')[0].strip()
            assert couleur in ('jaune', 'orange', 'rouge'), (code, couleur)
            out[role][code] = {"couleur": couleur, "fr": NOMS[code][0], "en": NOMS[code][1]}
    return out

cat = {
  "_comment": "ADS 1.7.0 puis 1.7.1 (26 nov. 2026) — catalogue des états d'ADS (pastille d'état). Règle d'Erick : VERT = prouvé bon par une mesure récente ; JAUNE = à regarder ; ORANGE = urgent, quelque chose est arrêté ; ROUGE = perte de données en cours ou imminente. Couleur de l'app = la pire de ses états ; un état non mesuré ou périmé (perime_s) n'est jamais vert, SAUF pendant la grâce de démarrage (grace_demarrage_secondes, 1.7.1 : 3 min, décision d'Erick) où tout est vert « lancement » et seule une vraie perte (rouge) sort du vert. Quand tout tourne, tout est vert ; « pas de destination d'envoi » est vert ; espace_releves = place LIBRE réelle du téléphone (Mo). Chaque motif porte sa couleur, sa commande (liste fermée du code) et son message fr/en ; un message ne reçoit que des nombres ({age}, {duree}, {n}, {seuil}, {pct}, {tentative}). evenement=true : l'absence d'occurrence est la mesure. retour_vert_s : retour au vert sans nouvelle occurrence. `recus` = table FERMÉE des codes que AIV, Jarvis et le navigateur pourront envoyer (inventaires du 26 nov.) ; un code hors table est refusé. Lu strictement par core/etat/Etats.kt (CatalogueLecteur) : un seul écart = catalogue refusé, la pastille reste jaune « pas encore mesuré ».",
  "schema": "ads-etats/1",
  "app": "ads",
  "evaluation_secondes": 60,
  "grace_demarrage_secondes": 180,
  "tampon_memoire_evenements": 5000,
  "reveil_ia": {"argument": "bip_projet", "intervalle_min_secondes": 600},
  "notifier_a_partir_de": "orange",
  "espace_releves": {"jaune_libre_mo": 3072, "rouge_libre_mo": 768},
  "mots": {
    "actif": g("Actif", "Active", "Active"),
    "inactif": g("Inactif", "Inactive", "Inactive"),
    "non_mesure": {"fr": "Pas encore mesuré depuis le démarrage d'ADS.", "en": "Not measured yet since ADS started."},
    "perime": {"fr": "Pas mesuré depuis {age} : ADS ne peut pas dire que tout va bien.", "en": "Not measured for {age}: ADS cannot say all is well."},
    "lancement": {"fr": "Lancement en cours : ADS démarre le reste (AIV comprise), rien n'est en retard.", "en": "Starting up: ADS is launching the rest (AIV included), nothing is late."}
  },
  "apps": {"ads": {"fr": "ADS", "en": "ADS"}, "aiv": {"fr": "AIV", "en": "AIV"}, "jarvis": {"fr": "Jarvis", "en": "Jarvis"},
           "nav": {"fr": "JaiView", "en": "JaiView"}, "termux": {"fr": "Termux", "en": "Termux"}, "outils": {"fr": "Outils", "en": "Tools"}, "terminal": {"fr": "Terminal", "en": "Terminal"}},
  "etats": ETATS,
  "vers_aiv": {"_comment": "Lot 1 (AD8) : ADS envoie à AIV l'état de chaque app (couleur + phrase) à chaque changement, et de nouveau quand AIV signale sa vie (au plus une fois par renvoi_min_secondes). AIV tient un relevé pour valide_secondes ; au-delà il dit « pas mesuré » (jamais un vert supposé).", "valide_secondes": 1800, "renvoi_min_secondes": 30},
  # Lot 1 (TM1, oui d'Erick le 2 déc.) : le Terminal, jamais rouge.
  "recus": dict(recus(), terminal={"terminal.debian_echec": {"couleur": "orange", "fr": "Debian n'a pas pu démarrer dans le Terminal.", "en": "Debian could not start in the Terminal."}, "terminal.claude_arrete": {"couleur": "orange", "fr": "Claude Code ne tourne pas dans le Terminal.", "en": "Claude Code is not running in the Terminal."}, "terminal.reveil_coupe": {"couleur": "jaune", "fr": "Le réveil des projets n'est pas branché dans le Terminal.", "en": "Project wake-up is not connected in the Terminal."}}),
}
SORTIE.write_text(json.dumps(cat, ensure_ascii=False, indent=1) + "\n", encoding='utf-8')
print(SORTIE, len(ETATS), 'états ;', {k: len(v) for k, v in cat['recus'].items()}, 'codes reçus')
