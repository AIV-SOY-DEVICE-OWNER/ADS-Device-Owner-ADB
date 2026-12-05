#!/usr/bin/env python3
"""Reprise sans telephone (partie 5 §5), dans un processus NEUF.

  nice -n 19 python3 -I -B reprise.py LANGUE TABLE CONTENU APPAREIL mot1 ... mot24

Entrees : les 24 mots (ESSAI seulement), la table ident/1, une ligne contenu/1 sortie du telephone.
Rien d'autre : ni graine, ni cle. Sortie : un JSON de constats (aucune phrase, aucune cle).

Ce que la reprise fait : mots -> graine -> K_ident ; l'id lu dans le contenu est cherche dans la
table (retraduction) ; il est RECALCULE a partir des composants (preuve que la cle est la bonne).
Ce qu'elle ne fait pas : inverser un id. Sans table ni composants, les mots seuls ne retraduisent rien.
"""
import json, os, sys

sys.dont_write_bytecode = True
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import ident_v1 as I

ASSETS = os.path.normpath(os.path.join(I.ICI, '..', '..', 'android', 'app', 'src', 'main', 'assets'))


def main(argv):
    langue, chemin_table, chemin_contenu, appareil = argv[:4]
    mots = argv[4:]
    r = {'mots_recus': len(mots)}
    b = I.lire_bornes()
    with open(os.path.join(ASSETS, b['liste_' + langue]), 'rb') as f:
        liste = I.Liste(langue, f.read())
    try:
        indices = I.indices_depuis_mots(mots, liste)
    except I.Refus as e:
        r['refus'] = e.resume()
        print(json.dumps(r, sort_keys=True))
        return 2
    k = I.cles(I.graine(indices, liste))
    table = I.Table(b)
    with open(chemin_table, 'rb') as f:
        for ligne in f.read().split(b'\n')[:-1]:
            table.charger(ligne)
    r['table_entrees'] = table.taille()
    r['table_sha256'] = table.table_sha256()
    r['copies_non_recalculees'] = table.verifier_cle(k['ident'])
    with open(chemin_contenu, 'rb') as f:
        contenu = json.loads(f.read().split(b'\n')[0])
    cid = contenu['copie_id']
    e = table.trouver(cid)
    r['id_trouve_dans_table'] = e is not None
    if e is not None:
        r['retraduit'] = {'paquet': e.valeur['paquet'], 'version_code': e.valeur['version_code'],
                          'uid': e.valeur['uid'], 'vu_seq': e.vu_seq, 'suit_present': e.suit is not None}
        r['recalcul_depuis_table_egal'] = I.copie_id(k['ident'], e.valeur, b) == cid
    # sans la table : les composants en clair du contenu + l'identite de l'appareil
    c = {'appareil_id': appareil, 'paquet': contenu['package_name'], 'signataire_sha256': contenu['signataire_sha256'],
         'version_code': contenu['version_code'], 'uid': contenu['uid'],
         'premiere_install_ms': contenu['premiere_install_ms']}
    r['recalcul_depuis_contenu_egal'] = I.copie_id(k['ident'], c, b) == cid
    lid = contenu.get('libelle_id')
    r['libelle_id_present'] = lid is not None
    if lid is not None:
        el = table.trouver(lid)
        r['libelle_dans_table'] = el is not None
        r['libelle_valeur_gardee'] = bool(el is not None and el.valeur is not None)   # Q5 : doit rester faux
    print(json.dumps(r, sort_keys=True, ensure_ascii=False))
    return 0


if __name__ == '__main__':
    sys.exit(main(sys.argv[1:]))
