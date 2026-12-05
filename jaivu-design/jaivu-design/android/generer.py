#!/usr/bin/env python3
# generer.py — produit le module Android « jaivu-design » depuis design-system/tokens.json.
# Sources : tokens.json (jetons), complements-android.json (hors jetons), composants/res/ (styles,
# thème de base, dessins, copiés d'ADS = la référence). Ne rien écrire à la main dans le module généré.
# Usage : python3 generer.py <dossier-du-module-de-sortie>
import json, pathlib, re, sys

SOURCE = pathlib.Path(__file__).resolve().parent.parent / "design-system" / "tokens.json"
sortie = pathlib.Path(sys.argv[1]).resolve()
d = json.loads(SOURCE.read_text(encoding="utf-8"))

def nom_android(nom):
    return "jv_" + re.sub(r"[^a-z0-9]+", "_", nom.lower()).strip("_")

def couleur(valeur, theme, tous):
    # Référence « {nom} » -> valeur du même thème.
    m = re.fullmatch(r"\{([a-z0-9\-]+)\}", valeur)
    if m:
        cible = next(t for t in tous if t["name"] == m.group(1))
        return couleur(cible["value"][theme], theme, tous)
    h = valeur.lstrip("#")
    if len(h) == 8:  # #RRGGBBAA -> #AARRGGBB (format Android)
        h = h[6:8] + h[0:6]
    return "#" + h.upper()

def xml(entrees):
    lignes = ['<?xml version="1.0" encoding="utf-8"?>', "<!-- GÉNÉRÉ depuis tokens.json : ne pas éditer. -->", "<resources>"]
    lignes += [f'    <{balise} name="{n}">{v}</{balise}>' for balise, n, v in entrees]
    lignes.append("</resources>")
    return "\n".join(lignes) + "\n"

tous = d["color"]["tokens"]
# Mêmes noms dans les deux thèmes : values/ = clair, values-night/ = sombre.
# Le thème DayNight de l'app choisit ; le sombre par défaut est forcé dans le code de l'app.
sombre = [("color", nom_android(t["name"]), couleur(t["value"]["sombre"], "sombre", tous)) for t in tous]
clair = [("color", nom_android(t["name"]), couleur(t["value"]["clair"], "clair", tous)) for t in tous]
espaces = [("dimen", nom_android(t["name"]), t["value"].replace("px", "dp")) for t in d["spacing"]["tokens"]]
rayons = [("dimen", nom_android(t["name"]), t["value"].replace("px", "dp")) for t in d["radius"]["tokens"]]
typo = []
for g in d["type"]["groups"]:
    for s in g["styles"]:
        base = nom_android(g["name"] + "_" + s["name"])
        typo.append(("dimen", base + "_taille", s["fontSize"].replace("px", "sp")))
        typo.append(("integer", base + "_graisse", str(s.get("fontWeight", 400))))

res = sortie / "src" / "main" / "res" / "values"
res.mkdir(parents=True, exist_ok=True)
COMPLEMENTS = pathlib.Path(__file__).resolve().parent / "complements-android.json"
if COMPLEMENTS.exists():
    c = json.loads(COMPLEMENTS.read_text(encoding="utf-8"))
    officiels = {nom_android(t["name"]) for t in d["spacing"]["tokens"] + d["radius"]["tokens"]}
    comp = [("dimen", nom_android(k), v) for k, v in sorted(c["dimensions"].items())
            if nom_android(k) not in officiels]  # un jeton officiel gagne toujours
    comp_nuit = []
    noms_couleurs = {nom_android(t["name"]) for t in tous}
    for k, v in sorted(c.get("couleurs", {}).items()):
        if nom_android(k) in noms_couleurs:
            continue  # un jeton officiel gagne toujours
        comp.append(("color", nom_android(k), couleur(v["clair"], "clair", tous)))
        comp_nuit.append(("color", nom_android(k), couleur(v["sombre"], "sombre", tous)))
    (res / "jv_complements.xml").write_text(xml(comp).replace(
        "GÉNÉRÉ depuis tokens.json", "GÉNÉRÉ depuis complements-android.json (pas encore jetons officiels)"),
        encoding="utf-8")
    if comp_nuit:
        (nuit_c := sortie / "src" / "main" / "res" / "values-night").mkdir(parents=True, exist_ok=True)
        (nuit_c / "jv_complements.xml").write_text(xml(comp_nuit).replace(
            "GÉNÉRÉ depuis tokens.json", "GÉNÉRÉ depuis complements-android.json (pas encore jetons officiels)"),
            encoding="utf-8")
nuit = sortie / "src" / "main" / "res" / "values-night"
nuit.mkdir(parents=True, exist_ok=True)
(res / "jv_couleurs.xml").write_text(xml(clair), encoding="utf-8")
(nuit / "jv_couleurs.xml").write_text(xml(sombre), encoding="utf-8")
ancien = res / "jv_couleurs_clair.xml"
if ancien.exists():
    ancien.unlink()  # ancienne forme (suffixe _clair), remplacée par values-night
(res / "jv_dimens.xml").write_text(xml(espaces + rayons + typo), encoding="utf-8")
# Composants écrits à la main (copie d'ADS) : recopiés tels quels. Le dossier drawable du module
# est vidé d'abord, pour qu'un dessin retiré des sources disparaisse aussi du module.
import shutil
COMPOSANTS = pathlib.Path(__file__).resolve().parent / "composants" / "res"
dest_res = sortie / "src" / "main" / "res"
if (dest_res / "drawable").exists():
    shutil.rmtree(dest_res / "drawable")
nb_composants = 0
for f in COMPOSANTS.rglob("*.xml"):
    cible = dest_res / f.relative_to(COMPOSANTS)
    cible.parent.mkdir(parents=True, exist_ok=True)
    shutil.copyfile(f, cible)
    nb_composants += 1
print(f"composants recopiés : {nb_composants}")
# Code commun (Java : aucun greffon Kotlin à imposer aux apps) : cadre design/multilingue du 2026-11-23.
JAVA = pathlib.Path(__file__).resolve().parent / "composants" / "java"
dest_java = sortie / "src" / "main" / "java"
if dest_java.exists():
    shutil.rmtree(dest_java)
nb_java = 0
for f in JAVA.rglob("*.java"):
    cible = dest_java / f.relative_to(JAVA)
    cible.parent.mkdir(parents=True, exist_ok=True)
    shutil.copyfile(f, cible)
    nb_java += 1
print(f"code commun recopié : {nb_java} fichiers java")
(sortie / "src" / "main" / "AndroidManifest.xml").write_text(
    '<?xml version="1.0" encoding="utf-8"?>\n'
    '<!-- Apparence commune : chaque app fournit le placeholder permissionFamille (permission de signature\n'
    '     de sa série). Seules les apps de même signature peuvent envoyer ou recevoir. -->\n'
    '<manifest xmlns:android="http://schemas.android.com/apk/res/android">\n'
    '    <queries>\n'
    '        <intent><action android:name="com.jaivu.design.APPARENCE" /></intent>\n'
    '        <intent><action android:name="com.jaivu.design.LIEN_FAMILLE" /></intent>\n'
    '    </queries>\n'
    '    <application>\n'
    '        <receiver android:name="com.jaivu.design.commun.RecepteurApparence" android:exported="true"\n'
    '            android:permission="${permissionFamille}">\n'
    '            <intent-filter><action android:name="com.jaivu.design.APPARENCE" /></intent-filter>\n'
    '            <intent-filter><action android:name="com.jaivu.design.RETOUR" /></intent-filter>\n'
    '        </receiver>\n'
    '        <!-- FT51 : point d\'attache de la famille (linkToDeath au lieu des « es-tu en vie ? »). -->\n'
    '        <service android:name="com.jaivu.design.commun.LienFamille" android:exported="true"\n'
    '            android:permission="${permissionFamille}">\n'
    '            <intent-filter><action android:name="com.jaivu.design.LIEN_FAMILLE" /></intent-filter>\n'
    '            <intent-filter><action android:name="${applicationId}.LIEN_FAMILLE" /></intent-filter>\n'
    '        </service>\n'
    '    </application>\n'
    '</manifest>\n',
    encoding="utf-8")
(sortie / "build.gradle.kts").write_text(
    "plugins { id(\"com.android.library\") }\n"
    "android { namespace = \"com.jaivu.design\"; compileSdk = 35\n"
    "  defaultConfig { minSdk = 26 } }\n"
    "// Thème de base : parent Theme.AppCompat (Apache-2.0).\n"
    "dependencies { implementation(\"androidx.appcompat:appcompat:1.7.1\") }\n", encoding="utf-8")
print(f"module écrit : {len(clair)} couleurs (values = clair, values-night = sombre), {len(espaces)+len(rayons)} espacements/rayons, {len(typo)//2} styles")
