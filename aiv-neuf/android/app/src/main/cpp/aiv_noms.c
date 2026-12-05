/* aiv_noms.c — voir aiv_noms.h. Aucune allocation, aucune écriture hors de `nom`. */
#include "aiv_noms.h"
#include <string.h>

static unsigned lire16(const unsigned char *p) { return ((unsigned) p[0] << 8) | p[1]; }
static size_t lire24(const unsigned char *p) { return ((size_t) p[0] << 16) | ((size_t) p[1] << 8) | p[2]; }

/* Garde un nom d'hôte seulement s'il n'a que des caractères DNS ; le met en minuscules. */
static int copier_nom(const unsigned char *s, size_t lg, char *nom) {
    if (lg == 0 || lg > AIV_NOM_MAX) return 0;
    for (size_t i = 0; i < lg; i++) {
        unsigned char c = s[i];
        if (c >= 'A' && c <= 'Z') c = (unsigned char) (c - 'A' + 'a');
        if (!((c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '-' || c == '.' || c == '_')) return 0;
        nom[i] = (char) c;
    }
    nom[lg] = 0;
    if (nom[lg - 1] == '.') nom[lg - 1] = 0;   /* point final retiré */
    return nom[0] != 0;
}

int aiv_nom_tls(const unsigned char *d, size_t n, char *nom, int *ech) {
    *ech = 0;
    if (n < 5) return AIV_NOM_PAS_ENCORE;
    if (d[0] != 0x16 || d[1] != 0x03) return AIV_NOM_INVALIDE;          /* enregistrement Handshake */
    size_t lg_enr = lire16(d + 3);
    if (n < 5 + lg_enr) return AIV_NOM_PAS_ENCORE;
    const unsigned char *p = d + 5, *fin = d + 5 + lg_enr;
    if (fin - p < 4 || p[0] != 0x01) return AIV_NOM_INVALIDE;            /* ClientHello */
    size_t lg_hs = lire24(p + 1);
    p += 4;
    if ((size_t) (fin - p) < lg_hs) return AIV_NOM_PAS_ENCORE;           /* ClientHello sur plusieurs enregistrements : non suivi */
    fin = p + lg_hs;
    if (fin - p < 2 + 32 + 1) return AIV_NOM_INVALIDE;
    p += 2 + 32;                                                          /* version, aléa */
    size_t lg = p[0]; p += 1;                                             /* identifiant de session */
    if ((size_t) (fin - p) < lg + 2) return AIV_NOM_INVALIDE;
    p += lg;
    lg = lire16(p); p += 2;                                               /* suites de chiffrement */
    if ((size_t) (fin - p) < lg + 1) return AIV_NOM_INVALIDE;
    p += lg;
    lg = p[0]; p += 1;                                                    /* compression */
    if ((size_t) (fin - p) < lg) return AIV_NOM_INVALIDE;
    p += lg;
    if (fin - p < 2) return AIV_NOM_ABSENT;                               /* pas d'extensions */
    size_t lg_ext = lire16(p); p += 2;
    if ((size_t) (fin - p) < lg_ext) return AIV_NOM_INVALIDE;
    const unsigned char *fin_ext = p + lg_ext;
    int trouve = 0;
    while (fin_ext - p >= 4) {
        unsigned type = lire16(p);
        size_t lg_e = lire16(p + 2);
        p += 4;
        if ((size_t) (fin_ext - p) < lg_e) return AIV_NOM_INVALIDE;
        if (type == 0xfe0d) *ech = 1;                                     /* Encrypted Client Hello */
        if (type == 0x0000 && !trouve && lg_e >= 5) {                     /* server_name */
            const unsigned char *q = p, *fin_q = p + lg_e;
            size_t lg_liste = lire16(q); q += 2;
            if ((size_t) (fin_q - q) >= lg_liste) {
                fin_q = q + lg_liste;
                while (fin_q - q >= 3) {
                    unsigned sorte = q[0];
                    size_t lg_nom = lire16(q + 1);
                    q += 3;
                    if ((size_t) (fin_q - q) < lg_nom) break;
                    if (sorte == 0 && copier_nom(q, lg_nom, nom)) { trouve = 1; break; }
                    q += lg_nom;
                }
            }
        }
        p += lg_e;
    }
    return trouve ? AIV_NOM_TROUVE : AIV_NOM_ABSENT;
}

int aiv_nom_dns(const unsigned char *d, size_t n, char *nom) {
    if (n < 12) return AIV_NOM_INVALIDE;
    if (d[2] & 0x80) return AIV_NOM_INVALIDE;                             /* une réponse, pas une question */
    if (lire16(d + 4) < 1) return AIV_NOM_ABSENT;                         /* aucune question */
    size_t i = 12, o = 0;
    char tampon[AIV_NOM_MAX + 2];
    for (int etiquettes = 0; etiquettes < 128; etiquettes++) {
        if (i >= n) return AIV_NOM_INVALIDE;
        size_t lg = d[i++];
        if (lg == 0) break;
        if (lg > 63) return AIV_NOM_INVALIDE;                             /* compression : pas dans une question */
        if (i + lg > n || o + lg + 1 > AIV_NOM_MAX + 1) return AIV_NOM_INVALIDE;
        if (o > 0) tampon[o++] = '.';
        memcpy(tampon + o, d + i, lg);
        o += lg; i += lg;
    }
    if (o == 0) return AIV_NOM_ABSENT;
    return copier_nom((const unsigned char *) tampon, o, nom) ? AIV_NOM_TROUVE : AIV_NOM_INVALIDE;
}
