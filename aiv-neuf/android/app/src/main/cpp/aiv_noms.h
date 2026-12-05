/*
 * aiv_noms.h — lecture du nom annoncé dans un ClientHello TLS (SNI) et du nom d'une question
 * DNS. Code neuf AIV v2 (22 nov. 2026). Lecture seule, chaque accès vérifie les bornes.
 */
#ifndef AIV_NOMS_H
#define AIV_NOMS_H
#include <stddef.h>

#define AIV_NOM_MAX 253
#define AIV_NOM_TROUVE 0
#define AIV_NOM_ABSENT 1      /* message complet, pas de nom */
#define AIV_NOM_PAS_ENCORE 2  /* message tronqué : il faut plus d'octets */
#define AIV_NOM_INVALIDE 3    /* pas un ClientHello / pas une question DNS */

/* nom : AIV_NOM_MAX + 1 octets. ech : mis à 1 si l'extension ECH est présente. */
int aiv_nom_tls(const unsigned char *d, size_t n, char *nom, int *ech);
int aiv_nom_dns(const unsigned char *d, size_t n, char *nom);
#endif
