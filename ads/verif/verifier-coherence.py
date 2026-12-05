#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""Vérificateur de cohérence du projet ADS Device Owner (com.jaivu.ads).

Rejoue en une commande les passes qui ont coûté le plus cher au poste lors de la première
livraison (RAPPORT-COHERENCE.md §2), plus la preuve que chaque défaut cité est corrigé.

  A. manifeste <-> code    chaque composant déclaré a une classe, dans le bon paquet ;
                            chaque classe de composant trouvée est déclarée.
  B. ressources            @type/nom, R.type.nom et R.id.nom existent ; layout utilisé.
  C. core <-> app          chaque import com.jaivu.ads… résout vers une déclaration réelle
                            du bon paquet ; :core n'importe jamais android.* ; constantes
                            de Kinds/Sources présentes ; aucune source à points ;
                            vocabulaire « digest » tenu ; Kinds.ALL couvre tout.
  D. config <-> code       chaque clé de assets/config.json est lue, réciproquement ;
                            valeurs dans les bornes du code ; aucun contrat de sécurité
                            dans le fichier.
  E. vie privée            aucune valeur personnelle ; AdsLog sans texte libre ; champs
                            interdits refusés à l'écriture.
  F. secrets et URL        aucun motif de clé privée/jeton/mot de passe ; URL en dur
                            limitées à la liste blanche.
  G. doublons, cicatrices  aucune déclaration double ; passations vides ; un seul
                            IdCryptoCore, un seul IdDomain, un seul vocabulaire.
  H. documentation citée   chaque docs/*.md cité existe ; trois documents obligatoires.
  I. licences              aucune dépendance hors Apache-2.0/MIT/BSD (donc aucun JUnit) ;
                            notice présente et complète.
  J. régressions §2        les défauts prouvés par le rapport sont vérifiés corrigés.

Bibliothèque standard seulement. Ne compile rien, n'écrit rien.
Codes de sortie : 0 = cohérent, 1 = incohérence, 2 = mauvaise arborescence.

    python3 verif/verifier-coherence.py [--root CHEMIN] [--verbose]
"""

from __future__ import annotations

import argparse
import json
import os
import re
import sys
from dataclasses import dataclass, field
from pathlib import Path
from typing import Iterable

# ────────────────────────────────────────────────────────────────────────────
# Structure (des chemins, pas des valeurs métier)
# ────────────────────────────────────────────────────────────────────────────

APP_REL = Path("app")
CORE_REL = Path("core")
MANIFEST_REL = APP_REL / "src" / "main" / "AndroidManifest.xml"
RES_REL = APP_REL / "src" / "main" / "res"
APP_SOURCES = APP_REL / "src" / "main" / "java"
CORE_SOURCES = CORE_REL / "src" / "main" / "kotlin"
CONFIG_JSON = APP_REL / "src" / "main" / "assets" / "config.json"

REQUIRED_ROOT_DOCS = ("LISEZMOI.md", "THIRD_PARTY_NOTICES.md", "CHECKLIST-ADS.md")

CODE_SUFFIXES = (".kt", ".java")
TEXT_SUFFIXES = (".kt", ".java", ".kts", ".xml", ".json", ".pro", ".properties", ".md", ".txt")

# ────────────────────────────────────────────────────────────────────────────
# Motifs
# ────────────────────────────────────────────────────────────────────────────

PII_PATTERNS = (
    ("courriel", re.compile(r"[A-Za-z0-9._%+\-]+@[A-Za-z0-9.\-]+\.[A-Za-z]{2,}")),
    ("imei", re.compile(r"(?<!\d)\d{15}(?!\d)")),
    ("telephone", re.compile(
        r"(?<!\d)(\+?\d{1,3}[\s.\-]?)?(\(?\d{2,4}\)?[\s.\-])?\d{3}[\s.\-]\d{4}(?!\d)"
    )),
)

# Faux positifs à neutraliser AVANT le balayage : plages d'années (« 1950-2049 »), OID,
# versions et identifiants de build. Ce ne sont pas des numéros de téléphone.
FAUX_POSITIFS = (
    re.compile(r"\b(?:19|20)\d{2}\s*[-–]\s*(?:19|20)\d{2}\b"),      # plage d'années
    re.compile(r"\b\d+(?:\.\d+){2,}\b"),                             # OID / version pointée
    re.compile(r"\b0x[0-9A-Fa-f]+\b"),                               # littéral hexadécimal
    re.compile(r"\b[0-9a-f]{16,}\b"),                                # digest / empreinte
    re.compile(r"\b[A-Za-z0-9_.\-]+:[A-Za-z0-9_.\-]+:[A-Za-z0-9_.\-]+\b"),  # coordonnée Maven
)

FICTIONAL_MARKERS = (
    "example.com", "example.org", "tst-", "exemple.", "<nom>", "fictif",
    "jeu-de-test", "fixture",
)

SECRET_PATTERNS = (
    ("cle_privee_pem", re.compile(r"-----BEGIN (?:RSA |EC |OPENSSH )?PRIVATE KEY-----")),
    ("aws_key", re.compile(r"AKIA[0-9A-Z]{16}")),
    ("bearer", re.compile(r"Bearer\s+[A-Za-z0-9._\-]{20,}")),
    ("api_key_style", re.compile(
        r"(?i)(api[_-]?key|secret[_-]?key|access[_-]?token)\s*[:=]\s*[\"'][A-Za-z0-9._\-]{16,}[\"']"
    )),
    ("mot_de_passe_litteral", re.compile(r"(?i)password\s*=\s*[\"'][^\"']{4,}[\"']")),
)

ALLOWED_LICENSE_HINTS = ("apache", "mit", "bsd")
FORBIDDEN_DEPENDENCIES = ("junit", "gpl", "agpl", "lgpl", "epl")

# Ligne de séparation d'un tableau Markdown : uniquement des tirets, deux-points, espaces, |.
SEPARATEUR_TABLEAU = re.compile(r"^[\s:\-|]+$")

# ────────────────────────────────────────────────────────────────────────────
# Rapport
# ────────────────────────────────────────────────────────────────────────────


@dataclass
class Finding:
    severity: str
    rule: str
    message: str
    where: str = ""

    def render(self) -> str:
        loc = f" [{self.where}]" if self.where else ""
        return f"  {self.severity:13s} {self.rule:28s} {self.message}{loc}"


@dataclass
class Report:
    errors: list = field(default_factory=list)
    warnings: list = field(default_factory=list)
    passed: list = field(default_factory=list)

    def error(self, rule: str, message: str, where: str = "") -> None:
        self.errors.append(Finding("ERREUR", rule, message, where))

    def warn(self, rule: str, message: str, where: str = "") -> None:
        self.warnings.append(Finding("AVERTISSEMENT", rule, message, where))

    def ok(self, rule: str, message: str) -> None:
        self.passed.append(f"  {'ok':13s} {rule:28s} {message}")

    @property
    def coherent(self) -> bool:
        return not self.errors


# ────────────────────────────────────────────────────────────────────────────
# Lecture
# ────────────────────────────────────────────────────────────────────────────


def read_text(path: Path) -> str:
    try:
        return path.read_text(encoding="utf-8", errors="replace")
    except OSError:
        return ""


def iter_files(root: Path, suffixes: Iterable[str]) -> Iterable[Path]:
    if not root.is_dir():
        return
    ignored = {"build", ".gradle", ".git", ".idea", "node_modules", "__pycache__"}
    wanted = tuple(suffixes)
    for dirpath, dirnames, filenames in os.walk(root):
        dirnames[:] = sorted(d for d in dirnames if d not in ignored)
        for name in sorted(filenames):
            if name.endswith(wanted):
                yield Path(dirpath) / name


def strip_comments(source: str) -> str:
    """Retire les commentaires // et /* */ (les chaînes ne sont pas interprétées)."""
    out = []
    i, n = 0, len(source)
    while i < n:
        two = source[i:i + 2]
        if two == "//":
            j = source.find("\n", i)
            i = n if j < 0 else j
        elif two == "/*":
            j = source.find("*/", i + 2)
            i = n if j < 0 else j + 2
        else:
            out.append(source[i])
            i += 1
    return "".join(out)


DECLARATION_PATTERNS = (
    r"\bclass\s+([A-Za-z_][A-Za-z0-9_]*)",
    r"\bobject\s+([A-Za-z_][A-Za-z0-9_]*)",
    r"\binterface\s+([A-Za-z_][A-Za-z0-9_]*)",
    r"\btypealias\s+([A-Za-z_][A-Za-z0-9_]*)",
)


def declared_names(source: str) -> set:
    cleaned = strip_comments(source)
    names = set()
    for pattern in DECLARATION_PATTERNS:
        names.update(re.findall(pattern, cleaned))
    return names


def package_of(source: str) -> str:
    match = re.search(r"^\s*package\s+([A-Za-z0-9_.]+)", source, re.MULTILINE)
    return match.group(1) if match else ""


def function_of(source: str, name: str) -> str | None:
    """Corps approximatif d'une fonction (accolades équilibrées), ou la fin du fichier."""
    index = source.find(f"fun {name}(")
    if index < 0:
        return None
    depth = 0
    started = False
    for position, char in enumerate(source[index:], start=index):
        if char == "{":
            depth += 1
            started = True
        elif char == "}":
            depth -= 1
            if started and depth == 0:
                return source[index:position + 1]
    return source[index:]


def package_index(root: Path) -> dict:
    """{(paquet, nom): [fichiers]} pour :app et :core réunis."""
    index: dict = {}
    for base in (root / APP_SOURCES, root / CORE_SOURCES):
        for path in iter_files(base, CODE_SUFFIXES):
            source = read_text(path)
            package = package_of(source)
            for name in declared_names(source):
                index.setdefault((package, name), []).append(path)
    return index


# ────────────────────────────────────────────────────────────────────────────
# Règle A — manifeste <-> code
# ────────────────────────────────────────────────────────────────────────────

COMPONENT_TAGS = ("activity", "service", "receiver", "provider")
BASE_CLASSES = {
    "AppCompatActivity": "activity",
    "Activity": "activity",
    "Service": "service",
    "BroadcastReceiver": "receiver",
    "DeviceAdminReceiver": "receiver",
    "ContentProvider": "provider",
    "Application": "application",
}


def rule_manifest_vs_code(root: Path, report: Report) -> None:
    manifest_path = root / MANIFEST_REL
    if not manifest_path.is_file():
        report.error("manifeste-absent", "AndroidManifest.xml introuvable", str(MANIFEST_REL))
        return
    manifest = read_text(manifest_path)

    namespace_match = re.search(r'package\s*=\s*"([A-Za-z0-9_.]+)"', manifest)
    namespace = namespace_match.group(1) if namespace_match else "com.jaivu.ads"

    index = {}
    for path in iter_files(root / APP_SOURCES, CODE_SUFFIXES):
        for name in declared_names(read_text(path)):
            index.setdefault(name, []).append(path)

    declared = []
    app_tag = re.search(r"<application\b[^>]*", manifest)
    if app_tag:
        name_match = re.search(r'android:name\s*=\s*"([^"]+)"', app_tag.group(0))
        if name_match:
            declared.append(("application", name_match.group(1)))
    for tag in COMPONENT_TAGS:
        for match in re.finditer(rf"<{tag}\b[^>]*>", manifest):
            name_match = re.search(r'android:name\s*=\s*"([^"]+)"', match.group(0))
            if name_match:
                declared.append((tag, name_match.group(1)))

    if not declared:
        report.error("manifeste-vide", "aucun composant déclaré : manifeste incomplet ?")
        return

    for kind, raw_name in declared:
        if raw_name.startswith("androidx.") or raw_name.startswith("android."):
            continue  # composants de bibliothèques
        full = raw_name
        if full.startswith("."):
            full = namespace + full
        elif "." not in full:
            full = namespace + "." + full
        simple = full.split(".")[-1]
        expected_package = full.rsplit(".", 1)[0]
        candidates = index.get(simple, [])
        if not candidates:
            report.error(
                "composant-sans-code",
                f"{kind} « {raw_name} » déclaré au manifeste, aucune classe « {simple} »",
                str(MANIFEST_REL),
            )
            continue
        if not any(package_of(read_text(path)) == expected_package for path in candidates):
            report.error(
                "composant-mauvais-paquet",
                f"{kind} « {raw_name} » : {simple} existe mais pas dans {expected_package}",
                str(candidates[0].relative_to(root)),
            )
    report.ok("composant-code", f"{len(declared)} composant(s) déclaré(s) ont une classe")

    declared_simple = {raw.split(".")[-1] for _, raw in declared}
    for path in iter_files(root / APP_SOURCES, CODE_SUFFIXES):
        cleaned = strip_comments(read_text(path))
        for base, kind in BASE_CLASSES.items():
            pattern = rf"\bclass\s+([A-Za-z_][A-Za-z0-9_]*)\s*(?:\([^)]*\))?\s*:\s*{base}\b"
            for match in re.finditer(pattern, cleaned):
                cls = match.group(1)
                if cls in declared_simple:
                    continue
                report.warn(
                    "composant-non-declare",
                    f"classe {cls} ({kind}) trouvée dans le code mais absente du manifeste",
                    str(path.relative_to(root)),
                )


# ────────────────────────────────────────────────────────────────────────────
# Règle B — ressources
# ────────────────────────────────────────────────────────────────────────────


def collect_resources(root: Path) -> dict:
    index: dict = {}
    res_dir = root / RES_REL
    if not res_dir.is_dir():
        return index
    for path in sorted(res_dir.rglob("*")):
        if not path.is_file():
            continue
        kind = path.parent.name.split("-")[0]
        if kind == "values":
            for type_name, name in re.findall(r"<(\w+)\s+name=\"([^\"]+)\"", read_text(path)):
                index.setdefault(type_name, set()).add(name)
            continue
        index.setdefault(kind, set()).add(path.name.split(".")[0])
    return index


def rule_resources(root: Path, report: Report) -> None:
    index = collect_resources(root)
    if not index:
        report.error("ressources-absentes", "aucun res/ exploitable", str(RES_REL))
        return

    reference = re.compile(
        r"@(string|color|style|layout|drawable|xml|mipmap|dimen|array|plurals)/([A-Za-z0-9_.]+)"
    )
    missing = 0
    for path in iter_files(root / APP_REL, (".xml", ".kt", ".java")):
        for type_name, name in reference.findall(read_text(path)):
            available = index.get(type_name, set())
            if name in available:
                continue
            if type_name == "style":
                if name.split(".")[0] in available:
                    continue
                if name.startswith("Theme.AppCompat") or name.startswith("Widget."):
                    continue
            missing += 1
            report.error(
                "ressource-manquante",
                f"@{type_name}/{name} référencé mais absent de res/",
                str(path.relative_to(root)),
            )
    if not missing:
        report.ok("ressources-referencees", "toutes les références @type/nom existent")

    layout_ids = set()
    layout_dir = root / RES_REL / "layout"
    if layout_dir.is_dir():
        for path in layout_dir.glob("*.xml"):
            layout_ids.update(
                re.findall(r'android:id="@\+id/([A-Za-z0-9_]+)"', read_text(path))
            )

    used_ids = set()
    for path in iter_files(root / APP_SOURCES, CODE_SUFFIXES):
        used_ids.update(re.findall(r"\bR\.id\.([A-Za-z0-9_]+)", read_text(path)))
    for name in sorted(used_ids - layout_ids):
        report.error("layout-id-manquant", f"R.id.{name} utilisé mais absent des layouts")
    if not (used_ids - layout_ids):
        report.ok("layout-id", f"{len(used_ids)} identifiant(s) de vue résolu(s)")

    for kind in ("string", "color", "drawable", "layout", "mipmap", "xml"):
        pattern = re.compile(rf"\bR\.{kind}\.([A-Za-z0-9_]+)")
        used = set()
        for path in iter_files(root / APP_SOURCES, CODE_SUFFIXES):
            used.update(pattern.findall(read_text(path)))
        unknown = sorted(used - index.get(kind, set()))
        for name in unknown:
            report.error(
                "ressource-code-manquante",
                f"R.{kind}.{name} utilisé dans le code mais absent de res/",
            )
        if used and not unknown:
            report.ok(f"ressource-{kind}", f"{len(used)} référence(s) R.{kind}.* résolue(s)")

    referenced_layouts = set()
    for path in iter_files(root / APP_SOURCES, CODE_SUFFIXES):
        referenced_layouts.update(re.findall(r"R\.layout\.([A-Za-z0-9_]+)", read_text(path)))
    for layout in sorted(index.get("layout", set())):
        if layout not in referenced_layouts:
            report.warn(
                "layout-orphelin",
                f"layout « {layout} » déclaré mais jamais utilisé par le code",
            )


# ────────────────────────────────────────────────────────────────────────────
# Règle C — core <-> app
# ────────────────────────────────────────────────────────────────────────────


def kinds_block(taxonomy: str) -> str:
    start = taxonomy.find("object Kinds")
    if start < 0:
        return ""
    end = taxonomy.find("object ForbiddenFields", start)
    return taxonomy[start: end if end > 0 else len(taxonomy)]


def rule_core_vs_app(root: Path, report: Report) -> None:
    if not (root / CORE_SOURCES).is_dir():
        report.error("core-absent", "aucune source dans :core", str(CORE_SOURCES))
        return
    index = package_index(root)
    report.ok("declarations", f"{len(index)} déclaration(s) (paquet, nom) indexée(s)")

    # Classes GÉNÉRÉES par la compilation Android : aucun .kt ne les déclare, c'est normal.
    CLASSES_GENEREES = {"R", "BuildConfig"}

    def nom_declare(paquet: str, nom: str) -> bool:
        """Le couple (paquet, nom) correspond-il à une déclaration de type ou de fonction ?"""
        if (paquet, nom) in index:
            return True
        # Fonction de haut niveau (`fun json(...)`) : ce n'est pas une déclaration de type.
        motif = re.compile(rf"^\s*fun\s+{re.escape(nom)}\s*\(", re.MULTILINE)
        for base in (root / APP_SOURCES, root / CORE_SOURCES):
            for path in iter_files(base, CODE_SUFFIXES):
                source = read_text(path)
                if package_of(source) == paquet and motif.search(source):
                    return True
        return False

    import_pattern = re.compile(r"^\s*import\s+(com\.jaivu\.ads[A-Za-z0-9_.]*)", re.MULTILINE)
    unresolved = 0
    for base in (root / APP_SOURCES, root / CORE_SOURCES):
        for path in iter_files(base, CODE_SUFFIXES):
            for full in import_pattern.findall(read_text(path)):
                if full.endswith(".*"):
                    continue
                paquet, nom = full.rsplit(".", 1)
                if nom in CLASSES_GENEREES:
                    continue
                if nom_declare(paquet, nom):
                    continue
                # Import d'une classe imbriquée (X.Y) : on essaie le parent.
                if "." in nom:
                    parent_paquet, parent_nom = full.rsplit(".", 2)[0], nom.split(".")[0]
                    if nom_declare(parent_paquet, parent_nom):
                        continue
                unresolved += 1
                report.error(
                    "import-non-resolu",
                    f"import {full} : aucune déclaration correspondante",
                    str(path.relative_to(root)),
                )
    if not unresolved:
        report.ok("imports", "tous les imports com.jaivu.ads… résolvent")

    android_imports = 0
    for path in iter_files(root / CORE_SOURCES, CODE_SUFFIXES):
        for match in re.finditer(
            r"^\s*import\s+(android|androidx)\.[A-Za-z0-9_.]*",
            read_text(path),
            re.MULTILINE,
        ):
            android_imports += 1
            report.error(
                "core-depend-dandroid",
                f"import {match.group(0).strip()} : :core doit rester pur Kotlin",
                str(path.relative_to(root)),
            )
    if not android_imports:
        report.ok("core-pur", ":core n'importe ni android.* ni androidx.*")

    taxonomy = ""
    for path in iter_files(root / CORE_SOURCES, CODE_SUFFIXES):
        source = read_text(path)
        if "object Sources" in source and "object Kinds" in source:
            taxonomy = source
            break
    if not taxonomy:
        report.error("taxonomy-absente", "aucun fichier ne déclare Sources et Kinds")
        return

    kinds = kinds_block(taxonomy)
    kinds_consts = set(re.findall(r"\bconst\s+val\s+([A-Z][A-Z0-9_]*)", kinds))
    sources_consts = set(re.findall(r"\bconst\s+val\s+([A-Z][A-Z0-9_]*)", taxonomy)) - kinds_consts

    # On retire les COMMENTAIRES : SelfCheck CITE les anciens noms pour documenter qu'ils ont
    # disparu. Un nom cité dans un commentaire est une leçon ; dans du code, ce serait un bug.
    for base in (root / APP_SOURCES, root / CORE_SOURCES):
        for path in iter_files(base, CODE_SUFFIXES):
            source = strip_comments(read_text(path))
            for used in re.findall(r"\bKinds\.([A-Z][A-Z0-9_]*)", source):
                if used in ("ALL", "isValid"):
                    continue
                if used not in kinds_consts:
                    report.error(
                        "kind-inconnu",
                        f"Kinds.{used} utilisé mais absent du catalogue",
                        str(path.relative_to(root)),
                    )
            for used in re.findall(r"\bSources\.([A-Z][A-Z0-9_]*)", source):
                if used in ("ALL", "API_ACCEPTED", "isValid"):
                    continue
                if used not in sources_consts:
                    report.error(
                        "source-inconnue",
                        f"Sources.{used} utilisé mais absent du catalogue",
                        str(path.relative_to(root)),
                    )
    report.ok("kinds-catalogue", f"{len(kinds_consts)} kind(s), {len(sources_consts)} source(s)")

    all_match = re.search(r"val ALL:\s*Set<String>\s*=\s*setOf\((.*?)\)", kinds, re.DOTALL)
    if not all_match:
        report.error("kinds-all-absent", "Kinds.ALL introuvable")
    else:
        listed = all_match.group(1)
        for name in sorted(kinds_consts):
            if not re.search(rf"\b{name}\b", listed):
                report.error(
                    "kind-hors-catalogue", f"Kinds.{name} déclaré mais absent de Kinds.ALL"
                )
        report.ok("kinds-all", "Kinds.ALL couvre toutes les constantes")

    for base in (root / APP_SOURCES, root / CORE_SOURCES):
        for path in iter_files(base, CODE_SUFFIXES):
            for literal in re.findall(r'"(ads\.[a-z_.]+)"', strip_comments(read_text(path))):
                report.error(
                    "source-a-points",
                    f'source « {literal} » : l\'API n\'accepte que "ads", le détail va dans kind',
                    str(path.relative_to(root)),
                )

    cloud = ""
    for path in iter_files(root / CORE_SOURCES, CODE_SUFFIXES):
        source = read_text(path)
        if "object CloudContracts" in source:
            cloud = source
            break
    if not cloud:
        report.error("contrats-absents", "object CloudContracts introuvable dans :core")
    else:
        body = function_of(cloud, "eventBody") or ""
        if "deviceDigest" not in body:
            report.error("contrat-vocabulaire", "eventBody n'expose pas deviceDigest")
        if "deviceIdCrypto" in cloud:
            report.error(
                "vocabulaire-melange",
                "CloudContracts utilise encore « deviceIdCrypto » : le champ porte un digest",
            )
        for required in ("fun requireDigest", "fun parseAck", "object StoredEventAckRule"):
            if required not in cloud:
                report.error("contrat-incomplet", f"CloudContracts : {required} absent")
        report.ok("contrat-digest", "champ device = digest, accusé strict présent")


# ────────────────────────────────────────────────────────────────────────────
# Règle D — config <-> code (VALEUR_ID)
# ────────────────────────────────────────────────────────────────────────────

CONFIG_KEYS = {
    "schema": None,
    "cloud_endpoint": "cloudEndpoint",
    "guardian_period_seconds": "guardianPeriodSeconds",
    "work_period_minutes": "workPeriodMinutes",
    "retention_cap_online": "retentionCapOnline",
    "retention_cap_offline": "retentionCapOffline",
    "send_max_per_run": "sendMaxPerRun",
    "alive_timeout_seconds": "aliveTimeoutSeconds",
    "wall_drift_sanity_seconds": "wallDriftSanitySeconds",
    "trio": "trio",
    "owner_tools": "ownerTools",
    "backoff_seconds": "backoffSeconds",
    "badge_validity_days": "badgeValidityDays",
    "badge_warning_days": "badgeWarningDays",
    "pedigree_min_interval_hours": "pedigreeMinIntervalHours",
}

OPTIONAL_CONFIG_KEYS = {
    "http_connect_timeout_seconds": "httpConnectTimeoutSeconds",
    "http_read_timeout_seconds": "httpReadTimeoutSeconds",
    "http_call_timeout_seconds": "httpCallTimeoutSeconds",
}

FORBIDDEN_IN_CONFIG = (
    "allowed_hosts", "hosts", "host_allow_list",
    "digest_length", "digest_regex", "idcrypto_format", "forbidden_fields",
)

BOUND_CHECKS = (
    ("guardian_period_seconds", "GUARDIAN_PERIOD_MIN_S", "GUARDIAN_PERIOD_MAX_S"),
    ("work_period_minutes", "WORK_PERIOD_MIN_MIN", "WORK_PERIOD_MAX_MIN"),
    ("retention_cap_online", "RETENTION_MIN_CAP", "RETENTION_MAX_CAP"),
    ("retention_cap_offline", "RETENTION_MIN_CAP", "RETENTION_MAX_CAP"),
    ("alive_timeout_seconds", "ALIVE_TIMEOUT_MIN_S", "ALIVE_TIMEOUT_MAX_S"),
    ("wall_drift_sanity_seconds", "WALL_DRIFT_SANITY_MIN_S", "WALL_DRIFT_SANITY_MAX_S"),
    ("send_max_per_run", "SEND_MAX_PER_RUN_MIN", "SEND_MAX_PER_RUN_MAX"),
)

ASHELL_PACKAGES = ("in.sunilpaulmathew.ashell", "in.ac.tanish2k09.ashell")


def rule_config_vs_code(root: Path, report: Report) -> None:
    config_path = root / CONFIG_JSON
    if not config_path.is_file():
        report.error("config-absente", "assets/config.json introuvable", str(CONFIG_JSON))
        return
    try:
        document = json.loads(read_text(config_path))
    except json.JSONDecodeError as exc:
        report.error("config-json", f"config.json invalide : {exc.msg}", f"ligne {exc.lineno}")
        return

    if document.get("schema") != "aiv-ads/config/1":
        report.error(
            "config-schema",
            f"schéma attendu « aiv-ads/config/1 », trouvé {document.get('schema')!r}",
        )

    for key in CONFIG_KEYS:
        if key not in document:
            report.error("config-cle-manquante", f"clé obligatoire absente : {key}")
    report.ok("config-cles", f"{len(CONFIG_KEYS)} clé(s) obligatoire(s)")

    known = set(CONFIG_KEYS) | set(OPTIONAL_CONFIG_KEYS) | {"_comment"}
    for key in document:
        if key not in known:
            report.error("config-cle-inconnue", f"clé non lue par le code : {key}")

    for key in FORBIDDEN_IN_CONFIG:
        if key in document:
            report.error(
                "config-securite-en-fichier",
                f"« {key} » est un contrat de sécurité : il doit rester dans le code",
            )

    ads_config = (root / CORE_SOURCES / "com" / "jaivu" / "ads" / "core" / "crypto"
                  / "AdsConfig.kt")
    if not ads_config.is_file():
        report.error("config-lecteur-absent", "AdsConfig.kt introuvable dans :core")
        return
    reader = read_text(ads_config)

    for key in CONFIG_KEYS:
        if key == "schema":
            continue
        if f'"{key}"' not in reader:
            report.error("config-cle-non-lue", f"« {key} » n'est lue par aucun lecteur")
    for key in OPTIONAL_CONFIG_KEYS:
        if key in document and f'"{key}"' not in reader:
            report.error("config-cle-non-lue", f"clé optionnelle « {key} » non lue")

    for required in ("object AdsConfigSchema", "object HostAllowList", "object ConfigReader"):
        if required not in reader:
            report.error("config-contrat", f"{required} absent de AdsConfig.kt")

    def bound(name: str):
        match = re.search(rf"const val {name}\s*=\s*([0-9_]+)L?", reader)
        return int(match.group(1).replace("_", "")) if match else None

    for key, low_name, high_name in BOUND_CHECKS:
        value = document.get(key)
        low, high = bound(low_name), bound(high_name)
        if not isinstance(value, int) or low is None or high is None:
            continue
        if not (low <= value <= high):
            report.error(
                "config-hors-bornes", f"{key}={value} hors des bornes du code [{low}, {high}]"
            )
    report.ok("config-bornes-valeurs", "les valeurs respectent les bornes du code")

    trio = document.get("trio") or []
    if "com.jaivu.ads" not in trio:
        report.error("config-trio", "le trio doit contenir com.jaivu.ads (c'est le gardien)")
    if document.get("retention_cap_offline", 0) <= document.get("retention_cap_online", 0):
        report.error(
            "config-retention", "retention_cap_offline doit dépasser retention_cap_online"
        )

    owner_tools = document.get("owner_tools") or []
    for pkg in ASHELL_PACKAGES:
        if pkg not in owner_tools:
            report.error("config-ashell", f"le paquet aShell « {pkg} » doit être protégé")

    contract = (root / CORE_SOURCES / "com" / "jaivu" / "ads" / "core" / "crypto"
                / "OwnerToolContract.kt")
    if not contract.is_file():
        report.error("contract-outils-absent", "OwnerToolContract.kt introuvable")
    else:
        source = read_text(contract)
        for pkg in owner_tools:
            if f'"{pkg}"' not in source:
                report.error(
                    "config-outil-non-contractuel",
                    f"« {pkg} » est dans config.json mais pas dans OwnerToolContract.MANDATORY",
                )
        if "fun missing" not in source:
            report.error(
                "contract-outils", "OwnerToolContract.missing absent : rien ne refuse une liste incomplète"
            )
        report.ok("config-outils", "le fichier et le contrat d'outils sont d'accord")


# ────────────────────────────────────────────────────────────────────────────
# Règle E — vie privée
# ────────────────────────────────────────────────────────────────────────────


def neutraliser_faux_positifs(ligne: str) -> str:
    """Retire les formes qui ne sont pas des valeurs personnelles (années, OID, hex, Maven)."""
    out = ligne
    for motif in FAUX_POSITIFS:
        out = motif.sub(" ", out)
    return out


def rule_privacy(root: Path, report: Report) -> None:
    scanned = 0
    for path in iter_files(root, TEXT_SUFFIXES):
        relative = path.relative_to(root)
        if path.suffix == ".py":
            continue  # le vérificateur contient lui-même les motifs
        scanned += 1
        for line_number, line in enumerate(read_text(path).splitlines(), start=1):
            lowered = line.lower()
            if any(marker in lowered for marker in FICTIONAL_MARKERS):
                continue
            propre = neutraliser_faux_positifs(line)
            for label, pattern in PII_PATTERNS:
                for match in pattern.finditer(propre):
                    value = match.group(0)
                    report.error(
                        "pii-dans-le-code",
                        f"{label} détecté (masqué : {value[:2]}…{value[-2:]})",
                        f"{relative}:{line_number}",
                    )
    report.ok("pii-balayage", f"{scanned} fichier(s) sans valeur personnelle")

    ads_log = root / APP_SOURCES / "com" / "jaivu" / "ads" / "core" / "AdsLog.kt"
    if not ads_log.is_file():
        report.error("adslog-absent", "AdsLog.kt introuvable")
    else:
        source = read_text(ads_log)
        for signature in ("fun d(message", "fun i(message", "fun w(message", "fun e(message",
                          "fun d(text", "fun i(text"):
            if signature in source:
                report.error(
                    "adslog-texte-libre",
                    "AdsLog accepte un message texte : seule une Code et un Long",
                )
        if "enum class Code" not in source:
            report.error("adslog-catalogue", "AdsLog.Code (catalogue fermé) absent")
        else:
            report.ok("adslog-ferme", "AdsLog n'accepte qu'un code et un entier")

    repository = root / APP_SOURCES / "com" / "jaivu" / "ads" / "data" / "EventRepository.kt"
    if not repository.is_file():
        report.error("repository-absent", "EventRepository.kt introuvable")
    else:
        if "FORBIDDEN_KEYS" not in read_text(repository):
            report.error(
                "champs-interdits-absents",
                "EventRepository ne refuse pas les champs interdits par l'API",
            )
        else:
            report.ok(
                "champs-interdits", "les champs interdits par l'API sont refusés à l'écriture"
            )


# ────────────────────────────────────────────────────────────────────────────
# Règle F — secrets et URL
# ────────────────────────────────────────────────────────────────────────────


NOMS_DE_CONSTANTE = re.compile(r"^[A-Z][A-Z0-9_]*$")
PREFIXES_TECHNIQUES = ("android.", "androidx.", "com.google.", "com.jaivu.")


def valeur_est_un_secret(valeur: str) -> bool:
    """Vrai si cette chaîne entre guillemets ressemble à un SECRET, pas à un NOM.

    Un nom de constante (`KEY_WIFI_PASSWORD`), un nom d'extra Android
    (`android.app.extra.PROVISIONING_WIFI_PASSWORD`) ou un nom de champ ne sont pas des
    secrets : les accuser rendrait la règle inutilisable et ferait ignorer les vrais cas.
    """
    if not valeur or len(valeur) < 8:
        return False
    if NOMS_DE_CONSTANTE.match(valeur):
        return False  # nom_de_constante_pas_un_secret
    if valeur.startswith(PREFIXES_TECHNIQUES):
        return False
    if valeur.islower() and valeur.replace(".", "").replace("_", "").replace("-", "").isalnum():
        return False  # nom de champ ou de paquet
    # Un secret a de la « densité » : minuscules ET majuscules ET chiffres, sur 16+ caractères.
    classes = sum((
        any(c.islower() for c in valeur),
        any(c.isupper() for c in valeur),
        any(c.isdigit() for c in valeur),
    ))
    return classes >= 3 and len(valeur) >= 16


def rule_secrets(root: Path, report: Report) -> None:
    found = 0
    for path in iter_files(root, TEXT_SUFFIXES):
        content = read_text(path)
        for label, pattern in SECRET_PATTERNS:
            for match in pattern.finditer(content):
                # Pour les motifs « clé = "valeur" », on juge la VALEUR, pas la ligne.
                valeur = ""
                if match.lastindex:
                    valeur = match.group(match.lastindex) or ""
                elif '"' in match.group(0):
                    valeurs = re.findall(r'"([^"]*)"', match.group(0))
                    valeur = valeurs[-1] if valeurs else ""
                if valeur and not valeur_est_un_secret(valeur):
                    continue
                found += 1
                report.error(
                    "secret-en-dur",
                    f"motif « {label} » détecté (aucun secret ne doit être versionné)",
                    str(path.relative_to(root)),
                )
    if not found:
        report.ok("secrets", "aucun motif de clé privée, de jeton ou de mot de passe")

    allow_hosts = set()
    ads_config = (root / CORE_SOURCES / "com" / "jaivu" / "ads" / "core" / "crypto"
                  / "AdsConfig.kt")
    if ads_config.is_file():
        match = re.search(
            r"val ALLOWED:\s*Set<String>\s*=\s*setOf\((.*?)\)",
            read_text(ads_config),
            re.DOTALL,
        )
        if match:
            allow_hosts = set(re.findall(r'"([^"]+)"', match.group(1)))
        # 2026-11-25 : la liste vient de hebergement.properties, écrite au build dans HebergementGenere.kt.
        elif re.search(r"val ALLOWED:\s*Set<String>\s*=\s*HebergementGenere\.HOTES", read_text(ads_config)):
            genere = ads_config.parent / "HebergementGenere.kt"
            if genere.is_file():
                m2 = re.search(r"setOf\((.*?)\)", read_text(genere), re.DOTALL)
                allow_hosts = set(re.findall(r'"([^"]+)"', m2.group(1))) if m2 else set()
            props = root / "hebergement.properties"
            voulus = set()
            if props.is_file():
                for ligne in read_text(props).splitlines():
                    if ligne.startswith("hotes_autorises="):
                        voulus = {h.strip().lower() for h in ligne.split("=", 1)[1].split(",") if h.strip()}
            if allow_hosts != voulus:
                report.error("hebergement-desynchronise",
                             f"HebergementGenere.kt {sorted(allow_hosts)} ≠ hebergement.properties {sorted(voulus)}")
    if not allow_hosts:
        report.error("liste-blanche-absente", "HostAllowList.ALLOWED introuvable")

    url_pattern = re.compile(r"https?://([A-Za-z0-9.\-]+)")
    for path in iter_files(root / APP_SOURCES, CODE_SUFFIXES):
        for host in url_pattern.findall(read_text(path)):
            if host in allow_hosts:
                continue
            if host.endswith("android.com") or host.endswith("googlesource.com") \
                    or host.endswith("google.com") or host == "cdn.jaivu.com":
                continue  # documentation et URL de téléchargement de l'APK
            report.warn(
                "url-hors-liste-blanche",
                f"URL vers {host} : hors liste blanche (valeur de test ?)",
                str(path.relative_to(root)),
            )


# ────────────────────────────────────────────────────────────────────────────
# Règle G — doublons et cicatrices
# ────────────────────────────────────────────────────────────────────────────


def rule_duplicates(root: Path, report: Report) -> None:
    index = package_index(root)
    for (package, name), paths in sorted(index.items()):
        if len(paths) > 1:
            report.error(
                "declaration-double",
                f"{package}.{name} déclaré {len(paths)} fois : "
                + ", ".join(str(p.relative_to(root)) for p in paths),
            )
    report.ok("doublons", f"{len(index)} déclaration(s) unique(s)")

    # Fichiers de passerelle : ils ne doivent RIEN déclarer (défaut §2.7 du rapport).
    scars = (
        CORE_SOURCES / "com" / "jaivu" / "ads" / "core" / "IdCryptoCore.kt",
        APP_SOURCES / "com" / "jaivu" / "ads" / "crypto" / "IdDomain.kt",
        APP_SOURCES / "com" / "jaivu" / "ads" / "data" / "Sources.kt",
    )
    for scar in scars:
        path = root / scar
        if not path.is_file():
            report.warn("cicatrice-supprimee", f"{scar} absent (à documenter)")
            continue
        names = declared_names(read_text(path))
        if names:
            report.error(
                "cicatrice-declare",
                f"{scar} prétend ne rien déclarer mais déclare : {', '.join(sorted(names))}",
            )
    report.ok("cicatrices", "les fichiers de passerelle ne déclarent aucun type")

    # Un seul vocabulaire, un seul IdCryptoCore, un seul IdDomain.
    taxonomies = [
        path for path in iter_files(root, CODE_SUFFIXES)
        if "object Sources" in strip_comments(read_text(path))
    ]
    if len(taxonomies) != 1:
        report.error(
            "taxonomy-multiple",
            "le vocabulaire doit être déclaré dans un seul fichier : "
            + (", ".join(str(p.relative_to(root)) for p in taxonomies) or "aucun"),
        )
    else:
        report.ok("taxonomy-unique", str(taxonomies[0].relative_to(root)))

    cores = [
        path for path in iter_files(root, CODE_SUFFIXES)
        if re.search(r"\bclass\s+IdCryptoCore\b", strip_comments(read_text(path)))
    ]
    if len(cores) != 1:
        report.error(
            "idcryptocore-multiple",
            "IdCryptoCore doit être déclaré une seule fois : "
            + (", ".join(str(p.relative_to(root)) for p in cores) or "aucun"),
        )
    else:
        report.ok("idcryptocore-unique", str(cores[0].relative_to(root)))

    domains = [
        path for path in iter_files(root, CODE_SUFFIXES)
        if re.search(r"\benum\s+class\s+IdDomain\b", strip_comments(read_text(path)))
    ]
    if len(domains) != 1:
        report.error(
            "iddomain-multiple",
            "IdDomain doit être déclaré une seule fois : "
            + (", ".join(str(p.relative_to(root)) for p in domains) or "aucun"),
        )
    else:
        report.ok("iddomain-unique", str(domains[0].relative_to(root)))

    # Traces d'outillage (constat T2 du rapport) : une trace n'est acceptable que VIDÉE et
    # remplacée par une note. Au-delà de [TRACE_MAX_BYTES], c'est une sortie brute qui peut
    # contenir un extrait périmé, et un relecteur la prendrait pour la version en vigueur.
    TRACE_MAX_BYTES = 2_000
    lourdes = 0
    for trace in sorted(root.rglob("_*")):
        if not trace.is_file() or "build" in trace.parts:
            continue
        if trace.suffix not in (".txt", ".log", ".jsonl"):
            continue
        taille = trace.stat().st_size
        if taille > TRACE_MAX_BYTES:
            lourdes += 1
            report.error(
                "trace-outillage",
                f"trace d'outil volumineuse ({taille} octets) : à vider ou supprimer (constat T2)",
                str(trace.relative_to(root)),
            )
    if lourdes == 0:
        report.ok("traces", "aucune trace d'outil volumineuse dans le poste")

    # Un fichier de code VIDE est un mensonge de documentation : il prétend porter du code.
    vides = 0
    for source in iter_files(root, CODE_SUFFIXES):
        if not strip_comments(read_text(source)).strip():
            vides += 1
            report.error(
                "fichier-code-vide",
                "fichier de code sans aucune instruction : à supprimer ou à remplir",
                str(source.relative_to(root)),
            )
    if vides == 0:
        report.ok("code-non-vide", "aucun fichier de code vide")


def rule_docs(root: Path, report: Report) -> None:
    cited = set()
    pattern = re.compile(r"docs/([A-Za-z0-9_\-]+\.md)")
    for path in iter_files(root, TEXT_SUFFIXES):
        cited.update(pattern.findall(read_text(path)))

    for name in sorted(cited):
        if not (root / "docs" / name).is_file():
            report.error("doc-citee-absente", f"docs/{name} cité par le code mais absent")
    if cited:
        report.ok("docs-citees", f"{len(cited)} document(s) cité(s) existent")

    for name in REQUIRED_ROOT_DOCS:
        if not (root / name).is_file():
            report.error("doc-obligatoire-absente", f"{name} manquant à la racine du poste")
    report.ok("docs-obligatoires", f"{len(REQUIRED_ROOT_DOCS)} document(s) obligatoire(s)")


# ────────────────────────────────────────────────────────────────────────────
# Règle I — licences
# ────────────────────────────────────────────────────────────────────────────


def rule_licenses(root: Path, report: Report) -> None:
    notices = root / "THIRD_PARTY_NOTICES.md"
    if not notices.is_file():
        report.error("notice-absente", "THIRD_PARTY_NOTICES.md manquant")
        return
    notice_text = read_text(notices)
    lowered = notice_text.lower()

    build_files = [root / APP_REL / "build.gradle.kts", root / CORE_REL / "build.gradle.kts"]
    dependencies = "\n".join(read_text(path) for path in build_files)

    # 1. Aucune coordonnée interdite dans un bloc de dépendance RÉEL. Les commentaires sont
    #    ignorés : les fichiers Gradle citent GPL et JUnit précisément pour dire qu'ils sont
    #    exclus.
    for forbidden in FORBIDDEN_DEPENDENCIES:
        for line in dependencies.splitlines():
            stripped = line.strip()
            if stripped.startswith("//") or stripped.startswith("*"):
                continue
            if forbidden not in stripped.lower():
                continue
            if any(token in stripped for token in
                   ("implementation(", "api(", "compileOnly(", "runtimeOnly(")):
                report.error(
                    "licence-interdite",
                    f"dépendance interdite par la règle de licence : {stripped[:80]}",
                    str(APP_REL / "build.gradle.kts"),
                )

    # 2. Chaque dépendance déclarée doit figurer dans la notice.
    declared = set(re.findall(r'implementation\("([^":]+:[^":]+)', dependencies))
    for artifact in sorted(declared):
        group, name = artifact.split(":")[0], artifact.split(":")[1]
        if group not in lowered and name not in lowered:
            report.warn(
                "notice-incomplete",
                f"dépendance {artifact} non mentionnée dans THIRD_PARTY_NOTICES.md",
            )
    report.ok("licences", f"{len(declared)} dépendance(s) déclarée(s), notice présente")

    # 3. Chaque ligne du tableau « dépendances utilisées » annonce une licence autorisée.
    #    On ne juge QUE cette partie : la suite du document liste ce qui n'est PAS utilisé
    #    (GPL, JUnit…), où citer une licence refusée est précisément le but.
    corps = notice_text
    for heading in ("Ce qui n'est PAS utilisé", "## 3."):
        cut = corps.find(heading)
        if cut > 0:
            corps = corps[:cut]

    for line in corps.splitlines():
        if "|" not in line:
            continue
        interieur = line.strip().strip("|")
        if SEPARATEUR_TABLEAU.match(interieur):
            continue  # ligne de séparation Markdown (|---|---|---|)
        cells = [cell.strip() for cell in interieur.split("|")]
        if len(cells) < 3:
            continue
        dependency = cells[0].strip("`* ").strip()
        if not re.match(r"^[A-Za-z0-9_.:\-]+$", dependency):
            continue  # en-tête de tableau, « aucune », « *(aucune)* »
        if any(hint in " ".join(cells).lower() for hint in ALLOWED_LICENSE_HINTS):
            continue
        report.error(
            "licence-hors-liste",
            f"dépendance sans licence autorisée dans la notice : {dependency[:60]}",
        )

    if "junit" in lowered and "exclu" not in lowered:
        report.warn(
            "notice-junit", "la notice mentionne JUnit sans dire qu'il est exclu (EPL-1.0)"
        )


# ────────────────────────────────────────────────────────────────────────────
# Règle J — régressions du rapport de cohérence (§2)
# ────────────────────────────────────────────────────────────────────────────


def rule_report_regressions(root: Path, report: Report) -> None:
    # §2.1 — cinq composants déclarés sans code.
    attendus = {
        "app/src/main/java/com/jaivu/ads/ui/MainActivity.kt": "class MainActivity",
        "app/src/main/java/com/jaivu/ads/provision/ProvisioningActivity.kt":
            "class ProvisioningActivity",
        "app/src/main/java/com/jaivu/ads/guardian/GuardianService.kt": "class GuardianService",
        "app/src/main/java/com/jaivu/ads/guardian/BootReceiver.kt": "class BootReceiver",
        "app/src/main/java/com/jaivu/ads/guardian/PackageChangeReceiver.kt":
            "class PackageChangeReceiver",
    }
    for relative, marker in attendus.items():
        path = root / relative
        if not path.is_file():
            report.error("r2.1-composant-absent", f"{relative} manquant")
            continue
        if marker not in read_text(path):
            report.error("r2.1-composant-incomplet", f"{relative} ne déclare pas « {marker} »")
    report.ok("r2.1-composants", "les cinq composants déclarés ont leur classe")

    # §2.2 — GuardWorker importé deux fois, jamais écrit.
    worker = root / "app/src/main/java/com/jaivu/ads/work/GuardWorker.kt"
    if not worker.is_file():
        report.error("r2.2-worker-absent", "work/GuardWorker.kt manquant")
    else:
        source = read_text(worker)
        for function in ("scheduleImmediate", "schedulePeriodic", "scheduleFlush"):
            if f"fun {function}(" not in source:
                report.error("r2.2-worker-api", f"GuardWorker.{function} absent")
        if "enum class Reason" not in source:
            report.error("r2.2-worker-reason", "GuardWorker.Reason absent")
        else:
            reasons = set(re.findall(r"^\s{8}([A-Z][A-Z0-9_]*)\(", source, re.MULTILINE))
            used = set()
            for path in iter_files(root / APP_SOURCES, CODE_SUFFIXES):
                used.update(
                    re.findall(r"GuardWorker\.Reason\.([A-Z][A-Z0-9_]*)", read_text(path))
                )
            for reason in sorted(used - reasons):
                report.error(
                    "r2.2-reason-inconnu",
                    f"GuardWorker.Reason.{reason} utilisé mais non déclaré",
                )
            report.ok("r2.2-worker", f"GuardWorker complet, {len(used)} raison(s) utilisée(s)")

    # §2.3 — `identity.crypto` n'existe pas.
    for path in iter_files(root / APP_SOURCES, CODE_SUFFIXES):
        if "identity.crypto" in strip_comments(read_text(path)):
            report.error(
                "r2.3-identity-crypto",
                "« identity.crypto » utilisé : DeviceIdentity expose deviceDigest/idCrypto",
                str(path.relative_to(root)),
            )
    identity = root / "app/src/main/java/com/jaivu/ads/core/DeviceIdentity.kt"
    if not identity.is_file():
        report.error("r2.3-identite-absente", "DeviceIdentity.kt introuvable")
    else:
        source = read_text(identity)
        if "val deviceDigest" not in source:
            report.error("r2.3-digest", "DeviceIdentity.deviceDigest absent")
        if "val digestKeyEphemeral" not in source:
            report.error(
                "r2.3-ephemere", "DeviceIdentity.digestKeyEphemeral absent (le dépôt en a besoin)"
            )
        if "deviceIdcrypto" in strip_comments(source):
            report.error(
                "r2.3-ancien-nom",
                "DeviceIdentity expose encore deviceIdcrypto : deux noms pour la même chose",
            )
        report.ok("r2.3-identite", "identité exposée sous son vrai nom (digest)")

    # §2.4 — quatre symboles fantômes dans SelfCheck (les commentaires sont ignorés : le
    # fichier CITE les anciens noms pour documenter qu'ils ont disparu).
    self_check = root / CORE_SOURCES / "com" / "jaivu" / "ads" / "core" / "SelfCheck.kt"
    if not self_check.is_file():
        report.error("r2.4-selfcheck-absent", "SelfCheck.kt introuvable")
    else:
        source = strip_comments(read_text(self_check))
        phantoms = (
            "Sources.ADS_GUARDIAN", "Sources.all", "Kinds.SECURITY_EVENT",
            "IdCryptoCore.ID_HEX_LENGTH", "idcrypto.id(", ".idOfPhone(",
            "looksLikeIdCrypto(",
        )
        for phantom in phantoms:
            if phantom in source:
                report.error(
                    "r2.4-symbole-fantome", f"SelfCheck utilise {phantom}, qui n'existe pas"
                )
        for required in ("IdCryptoCore.LENGTH", "Kinds.isValid", "looksLikeDigest"):
            if required not in source:
                report.error(
                    "r2.4-selfcheck-incomplet",
                    f"SelfCheck n'utilise pas {required} : vérifie-t-il encore quelque chose ?",
                )
        report.ok("r2.4-selfcheck", "SelfCheck n'appelle que des symboles réels")

    # §2.5 — vocabulaire « digest » tenu, enveloppe alignée sur le core.
    core_crypto = (root / CORE_SOURCES / "com" / "jaivu" / "ads" / "core" / "crypto"
                   / "IdCryptoCore.kt")
    envelope = root / APP_SOURCES / "com" / "jaivu" / "ads" / "crypto" / "IdCrypto.kt"
    if not core_crypto.is_file():
        report.error("r2.5-core-crypto", "core/…/crypto/IdCryptoCore.kt introuvable")
    elif "fun digest(" not in read_text(core_crypto):
        report.error(
            "r2.5-methode-digest",
            "IdCryptoCore n'expose pas digest(domain, valeur) : vocabulaire non aligné",
        )
    if not envelope.is_file():
        report.error("r2.5-enveloppe", "app/…/crypto/IdCrypto.kt introuvable")
    else:
        body = strip_comments(read_text(envelope))
        if "core.digest(" not in body:
            report.error(
                "r2.5-appel-core",
                "IdCrypto n'appelle pas core.digest(...) : l'enveloppe ne délègue rien",
            )
    report.ok("r2.5-vocabulaire", "enveloppe Android alignée sur le core (digest)")

    # §2.6 — notices et documentation.
    for name in REQUIRED_ROOT_DOCS:
        if not (root / name).is_file():
            report.error("r2.6-doc", f"{name} manquant")
    report.ok("r2.6-docs", "documents obligatoires présents")

    # §2.7 — séparateur canonique "\n".
    domain = root / CORE_SOURCES / "com" / "jaivu" / "ads" / "core" / "crypto" / "IdDomain.kt"
    if domain.is_file():
        source = read_text(domain)
        if 'SEPARATOR: String = "\\n"' not in source:
            report.error("r2.7-separateur", 'IdDomain.SEPARATOR doit valoir "\\n" (décision 3)')
        report.ok("r2.7-separateur", 'séparateur canonique "\\n"')

    # VALEUR_ID : le fichier existe et il est lu au démarrage.
    if not (root / CONFIG_JSON).is_file():
        report.error("valeur-id", "assets/config.json manquant")
    app_source = root / "app/src/main/java/com/jaivu/ads/AdsApplication.kt"
    if app_source.is_file() and "AdsConfigProvider.load(" not in read_text(app_source):
        report.error(
            "valeur-id-demarrage", "AdsApplication ne lit pas la configuration au démarrage"
        )
    provider = root / "app/src/main/java/com/jaivu/ads/config/AdsConfigProvider.kt"
    if not provider.is_file():
        report.error("valeur-id-provider", "AdsConfigProvider.kt manquant")
    else:
        report.ok("valeur-id", "config.json lu au démarrage par AdsConfigProvider")

    # Trio : les DEUX paquets aShell sont protégés.
    contract = (root / CORE_SOURCES / "com" / "jaivu" / "ads" / "core" / "crypto"
                / "OwnerToolContract.kt")
    if contract.is_file():
        source = read_text(contract)
        for pkg in ASHELL_PACKAGES:
            if pkg not in source:
                report.error("r2.9-ashell", f"paquet aShell non protégé : {pkg}")
        report.ok("r2.9-ashell", "les deux paquets aShell sont protégés")

    # Envoi avec accusé : égalité stricte appliquée par le magasin.
    store = root / "app/src/main/java/com/jaivu/ads/data/EventStore.kt"
    if store.is_file():
        if "StoredEventAckRule.allowsDeletion" not in read_text(store):
            report.error(
                "ack-effacement",
                "EventStore n'utilise pas StoredEventAckRule : égalité stricte non garantie",
            )
        report.ok("ack-effacement", "l'effacement passe par la règle d'égalité stricte")


# ────────────────────────────────────────────────────────────────────────────
# Point d'entrée
# ────────────────────────────────────────────────────────────────────────────


def locate_root(explicit: str | None) -> Path | None:
    if explicit:
        candidate = Path(explicit).resolve()
        return candidate if (candidate / MANIFEST_REL).is_file() else None
    here = Path(__file__).resolve()
    for candidate in (here.parent.parent, *here.parent.parents):
        if (candidate / MANIFEST_REL).is_file():
            return candidate
    return None


RULES = (
    ("A. manifeste <-> code", rule_manifest_vs_code),
    ("B. ressources", rule_resources),
    ("C. core <-> app", rule_core_vs_app),
    ("D. config <-> code", rule_config_vs_code),
    ("E. vie privée", rule_privacy),
    ("F. secrets et URL", rule_secrets),
    ("G. doublons et cicatrices", rule_duplicates),
    ("H. documentation citée", rule_docs),
    ("I. licences", rule_licenses),
    ("J. régressions du rapport §2", rule_report_regressions),
)


def main(argv: list) -> int:
    parser = argparse.ArgumentParser(
        description="Vérifie la cohérence du projet ADS (manifeste, ressources, core, "
                    "config, vie privée, licences, régressions du rapport)."
    )
    parser.add_argument("--root", help="racine du projet ADS (détectée sinon)")
    parser.add_argument("--verbose", action="store_true", help="affiche les contrôles réussis")
    args = parser.parse_args(argv)

    root = locate_root(args.root)
    if root is None:
        print("ADS — vérificateur de cohérence", file=sys.stderr)
        print(f"  ERREUR : racine introuvable (attendu : {MANIFEST_REL})", file=sys.stderr)
        return 2

    report = Report()
    print("ADS — vérificateur de cohérence")
    print(f"racine : {root}")
    print()

    for label, rule in RULES:
        print(f"[{label}]")
        before_errors = len(report.errors)
        before_passed = len(report.passed)
        try:
            rule(root, report)
        except Exception as exc:  # une règle qui plante est une incohérence, pas un silence
            report.error("regle-en-echec", f"{type(exc).__name__}: {exc}")
        if args.verbose:
            for line in report.passed[before_passed:]:
                print(line)
        if len(report.errors) == before_errors:
            print("  ok")
        else:
            print(f"  {len(report.errors) - before_errors} problème(s)")
        print()

    if report.warnings:
        print("[avertissements]")
        for finding in report.warnings:
            print(finding.render())
        print()

    if report.errors:
        print("[erreurs]")
        for finding in report.errors:
            print(finding.render())
        print()
        print(f"INCOHÉRENT — {len(report.errors)} erreur(s), "
              f"{len(report.warnings)} avertissement(s).")
        return 1

    print(f"COHÉRENT — 0 erreur, {len(report.warnings)} avertissement(s), "
          f"{len(report.passed)} contrôle(s) réussi(s).")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))