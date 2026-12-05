/*
 * aiv_relais.c — relais des paquets du tunnel AIV vers le réseau (étape 1, 22 nov. 2026).
 *
 * Code neuf, écrit pour AIV v2 (aucune ligne de l'ancienne AIV). Il s'appuie sur la
 * bibliothèque zdtun (Emanuele Faranda, LGPL-3.0), compilée À PART dans libzdtun.so.
 *
 * Rôle : lire chaque paquet que les applis envoient dans le tunnel, le confier à zdtun qui
 * ouvre la vraie connexion vers internet, et réécrire les réponses dans le tunnel. Sans ce
 * relais, le tunnel jette tout et coupe internet (incident du 22 nov., AIV 1.1.6).
 *
 * Sécurité :
 *  - chaque socket ouvert par zdtun passe par VpnService.protect() AVANT usage ; un seul refus
 *    arrête la boucle (le tunnel est alors fermé côté Kotlin : internet revient) ;
 *  - la boucle se réveille au moins une fois par seconde et s'arrête sur demande (tube) ;
 *  - aucun contenu de paquet n'est gardé ni journalisé à cette étape.
 */
#include <jni.h>
#include <errno.h>
#include <fcntl.h>
#include <string.h>
#include <unistd.h>
#include <sys/select.h>
#include <sys/time.h>
#include <stdlib.h>
#include <time.h>
#include <arpa/inet.h>
#include <android/log.h>
#include "zdtun.h"
#include "aiv_noms.h"

#define ETIQUETTE "AIV_RELAIS"
#define TAMPON_MAX 65535

typedef struct {
    JNIEnv *env;
    jobject relais;          /* l'objet Kotlin RelaisNatif */
    jmethodID proteger;      /* boolean proteger(int fd) */
    jmethodID ouverture;     /* void surOuverture(long id, int ipver, int proto, String src, int sport, String dst, int dport, long t) */
    jmethodID nom;           /* void surNom(long id, int sorte, String nom, boolean ech) */
    jmethodID fermeture;     /* void surFermeture(long id, long[] compteurs, int etat) */
    jmethodID quic;          /* void surQuic(long id, byte[] datagramme) */
    jmethodID cumul;         /* void surCumul(long id, long[] compteurs) */
    jmethodID premier;       /* void surPremier(long id, int sens, long[] compteurs) — lot 4 */
    int64_t cumul_periode_ms; /* 0 = pas de cumul périodique */
    int tun_fd;
    int echec_protection;
    uint64_t prochain_id;
} relais_t;

/*
 * État d'un flux, rattaché à la connexion zdtun (userdata). Compté ici, en C : AUCUN appel
 * Java par paquet. Java n'est appelé qu'à l'ouverture, à la fermeture, et une fois par nom
 * (DNS ou TLS) trouvé. Aucun contenu n'est gardé : seulement des compteurs et des instants.
 */
typedef struct {
    uint64_t id;
    int64_t premier_ms, premier_sortant_ms, premier_entrant_ms, dernier_ms;
    uint64_t tx_octets, rx_octets, tx_paquets, rx_paquets;
    /* Lot 4 (26 nov.) : ce que le tunnel FABRIQUE lui-même vers l'appli (RST TCP local), compté à
     * part, et la charge utile (octets au-dessus de TCP/UDP, sans en-têtes ni accusés). */
    uint64_t rx_vpn_octets, rx_vpn_paquets, tx_charge, rx_charge;
    int nom_tls_fait, nom_dns_fait;
    int quic_n;             /* datagrammes QUIC Initial transmis à Java (au plus QUIC_MAX) */
    int64_t cumul_ms;       /* instant du dernier cumul envoyé (-1 : aucun) */
    uint64_t cumul_octets;  /* tx+rx au dernier cumul : pas de cumul si rien n'a bougé */
    unsigned char *hello;   /* début du flux sortant TCP, le temps de lire le ClientHello */
    size_t hello_lg;
} flux_t;

#define HELLO_MAX 8192
/* QUIC : le client envoie son premier Initial dans un datagramme d'au moins 1200 octets
 * (RFC 9000, 14.1). On en transmet au plus QUIC_MAX à Java, qui calcule la clé publique et lit
 * le nom ; les paquets suivants (clés secrètes) ne sont jamais transmis. */
#define QUIC_MAX 4
#define QUIC_TAILLE_MIN 1200
#define QUIC_TAILLE_MAX 1500

/* Instant monotone (même axe qu'elapsedRealtime), jamais l'heure murale. */
static int64_t maintenant_ms(void) {
    struct timespec t;
    clock_gettime(CLOCK_BOOTTIME, &t);
    return (int64_t) t.tv_sec * 1000 + t.tv_nsec / 1000000;
}

static void effacer_exception(JNIEnv *env) {
    if ((*env)->ExceptionCheck(env)) (*env)->ExceptionClear(env);
}

static jstring texte_ip(JNIEnv *env, int ipver, const zdtun_ip_t *ip) {
    char tampon[INET6_ADDRSTRLEN];
    tampon[0] = 0;
    if (ipver == 4) inet_ntop(AF_INET, &ip->ip4, tampon, sizeof(tampon));
    else inet_ntop(AF_INET6, &ip->ip6, tampon, sizeof(tampon));
    return (*env)->NewStringUTF(env, tampon);
}

static int connexion_ouverte(zdtun_t *tun, zdtun_conn_t *conn) {
    relais_t *r = (relais_t *) zdtun_userdata(tun);
    flux_t *f = calloc(1, sizeof(flux_t));
    if (f == NULL) return 0;                     /* faute de mémoire : on relaie sans suivre */
    f->id = ++r->prochain_id;
    f->premier_ms = f->dernier_ms = maintenant_ms();
    f->premier_sortant_ms = f->premier_entrant_ms = -1;
    f->cumul_ms = -1;
    zdtun_conn_set_userdata(conn, f);
    const zdtun_5tuple_t *t = zdtun_conn_get_5tuple(conn);
    JNIEnv *env = r->env;
    zdtun_ip_t ip_src, ip_dst;                   /* copies alignées (le 5-uplet est « packed ») */
    memcpy(&ip_src, &t->src_ip, sizeof(ip_src));
    memcpy(&ip_dst, &t->dst_ip, sizeof(ip_dst));
    jstring src = texte_ip(env, t->ipver, &ip_src);
    jstring dst = texte_ip(env, t->ipver, &ip_dst);
    (*env)->CallVoidMethod(env, r->relais, r->ouverture, (jlong) f->id, (jint) t->ipver, (jint) t->ipproto,
                           src, (jint) ntohs(t->src_port), dst, (jint) ntohs(t->dst_port), (jlong) f->premier_ms);
    effacer_exception(env);
    (*env)->DeleteLocalRef(env, src);
    (*env)->DeleteLocalRef(env, dst);
    return 0;                                     /* 0 = laisser passer (aucun blocage ici) */
}

static void signaler_nom(relais_t *r, flux_t *f, int sorte, const char *nom, int ech) {
    JNIEnv *env = r->env;
    jstring j = (*env)->NewStringUTF(env, nom);
    if (j == NULL) { effacer_exception(env); return; }
    (*env)->CallVoidMethod(env, r->relais, r->nom, (jlong) f->id, (jint) sorte, j, (jboolean) (ech ? 1 : 0));
    effacer_exception(env);
    (*env)->DeleteLocalRef(env, j);
}

/* Les 12 compteurs d'un flux, dans l'ordre attendu par Kotlin (SuiviFlux.NB_COMPTEURS). */
/* En-tête TCP (RFC 9293, §3.1) : les drapeaux sont le 14e octet ; RST vaut 0x04. */
#define TCP_OCTET_DRAPEAUX 13
#define TCP_DRAPEAU_RST 0x04
#define NB_COMPTEURS 12
static jlongArray compteurs_de(JNIEnv *env, const flux_t *f) {
    jlong valeurs[NB_COMPTEURS] = {
        (jlong) f->premier_ms, (jlong) f->premier_sortant_ms, (jlong) f->premier_entrant_ms, (jlong) f->dernier_ms,
        (jlong) f->tx_octets, (jlong) f->rx_octets, (jlong) f->tx_paquets, (jlong) f->rx_paquets,
        (jlong) f->rx_vpn_octets, (jlong) f->rx_vpn_paquets, (jlong) f->tx_charge, (jlong) f->rx_charge
    };
    jlongArray tableau = (*env)->NewLongArray(env, NB_COMPTEURS);
    if (tableau != NULL) (*env)->SetLongArrayRegion(env, tableau, 0, NB_COMPTEURS, valeurs);
    return tableau;
}

/* Premier paquet d'un sens (1 = de l'appli, 2 = vers l'appli) : UN appel Java par sens et par flux. */
static void signaler_premier(relais_t *r, const flux_t *f, int sens) {
    JNIEnv *env = r->env;
    jlongArray tableau = compteurs_de(env, f);
    if (tableau != NULL) {
        (*env)->CallVoidMethod(env, r->relais, r->premier, (jlong) f->id, (jint) sens, tableau);
        (*env)->DeleteLocalRef(env, tableau);
    }
    effacer_exception(env);
}

static void compter_paquet(zdtun_t *tun, const zdtun_pkt_t *pkt, uint8_t vers_zdtun, const zdtun_conn_t *conn) {
    relais_t *r = (relais_t *) zdtun_userdata(tun);
    flux_t *f = (flux_t *) zdtun_conn_get_userdata(conn);
    if (f == NULL) return;
    int64_t t = maintenant_ms();
    f->dernier_ms = t;
    if (vers_zdtun) {                             /* de l'appli vers internet */
        f->tx_octets += pkt->len; f->tx_paquets++;
        f->tx_charge += pkt->l7_len;
        if (f->premier_sortant_ms < 0) { f->premier_sortant_ms = t; signaler_premier(r, f, 1); }
        if (pkt->l7_len > 0 && pkt->l7 != NULL) {
            char nom[AIV_NOM_MAX + 1];
            if (pkt->tuple.ipproto == IPPROTO_TCP && !f->nom_tls_fait) {
                /* Le ClientHello peut tenir sur plusieurs segments : on accumule le début du flux
                 * sortant (au plus HELLO_MAX octets), puis on le libère dès qu'il est lu. */
                const unsigned char *d = (const unsigned char *) pkt->l7;
                size_t n = (size_t) pkt->l7_len;
                if (f->hello == NULL && n >= 5 && d[0] == 0x16) {
                    size_t attendu = 5 + (((size_t) d[3] << 8) | d[4]);
                    if (attendu > n && attendu <= HELLO_MAX) f->hello = malloc(HELLO_MAX);
                }
                if (f->hello != NULL && f->hello_lg + n <= HELLO_MAX) {
                    memcpy(f->hello + f->hello_lg, d, n);
                    f->hello_lg += n;
                    d = f->hello; n = f->hello_lg;
                }
                int ech = 0;
                int rc = aiv_nom_tls(d, n, nom, &ech);
                if (!(rc == AIV_NOM_PAS_ENCORE && f->hello != NULL && f->hello_lg < HELLO_MAX)) {
                    f->nom_tls_fait = 1;
                    free(f->hello); f->hello = NULL; f->hello_lg = 0;
                    if (rc == AIV_NOM_TROUVE) signaler_nom(r, f, 1, nom, ech);
                }
            } else if (pkt->tuple.ipproto == IPPROTO_UDP && ntohs(pkt->tuple.dst_port) == 443 &&
                       f->quic_n < QUIC_MAX && pkt->l7_len >= QUIC_TAILLE_MIN && pkt->l7_len <= QUIC_TAILLE_MAX &&
                       (((const unsigned char *) pkt->l7)[0] & 0x80) != 0) {
                f->quic_n++;
                JNIEnv *env = r->env;
                jbyteArray b = (*env)->NewByteArray(env, (jsize) pkt->l7_len);
                if (b != NULL) {
                    (*env)->SetByteArrayRegion(env, b, 0, (jsize) pkt->l7_len, (const jbyte *) pkt->l7);
                    (*env)->CallVoidMethod(env, r->relais, r->quic, (jlong) f->id, b);
                    (*env)->DeleteLocalRef(env, b);
                }
                effacer_exception(env);
            } else if (pkt->tuple.ipproto == IPPROTO_UDP && ntohs(pkt->tuple.dst_port) == 53 && !f->nom_dns_fait) {
                f->nom_dns_fait = 1;
                if (aiv_nom_dns((const unsigned char *) pkt->l7, (size_t) pkt->l7_len, nom) == AIV_NOM_TROUVE)
                    signaler_nom(r, f, 2, nom, 0);
            }
        }
    } else {                                      /* d'internet vers l'appli */
        f->rx_octets += pkt->len; f->rx_paquets++;
        f->rx_charge += pkt->l7_len;
        /* Un RST TCP vers l'appli est TOUJOURS écrit par le tunnel (zdtun_conn_close), jamais
         * recopié du serveur : il est compté à part. Les autres paquets suivent une vraie
         * connexion (SYN-ACK après connexion réussie, accusés, données, réponse ICMP reçue). */
        if (pkt->tuple.ipproto == IPPROTO_TCP && pkt->tcp != NULL && (((const uint8_t *) pkt->tcp)[TCP_OCTET_DRAPEAUX] & TCP_DRAPEAU_RST)) {
            f->rx_vpn_octets += pkt->len; f->rx_vpn_paquets++;
        }
        if (f->premier_entrant_ms < 0) { f->premier_entrant_ms = t; signaler_premier(r, f, 2); }
    }
}


/* Cumul périodique d'un flux long (appelé une fois par seconde sur chaque connexion vivante). */
static int cumuler(zdtun_t *tun, const zdtun_conn_t *conn, void *donnee) {
    relais_t *r = (relais_t *) donnee;
    flux_t *f = (flux_t *) zdtun_conn_get_userdata(conn);
    if (f == NULL || r->cumul_periode_ms <= 0) return 0;
    int64_t t = maintenant_ms();
    int64_t depuis = f->cumul_ms >= 0 ? f->cumul_ms : f->premier_ms;
    if (t - depuis < r->cumul_periode_ms) return 0;
    uint64_t octets = f->tx_octets + f->rx_octets;
    f->cumul_ms = t;
    if (octets == f->cumul_octets) return 0;      /* rien n'a bougé : pas de bruit */
    f->cumul_octets = octets;
    JNIEnv *env = r->env;
    jlongArray tableau = compteurs_de(env, f);
    if (tableau != NULL) {
        (*env)->CallVoidMethod(env, r->relais, r->cumul, (jlong) f->id, tableau);
        (*env)->DeleteLocalRef(env, tableau);
    }
    effacer_exception(env);
    return 0;
}

static void connexion_fermee(zdtun_t *tun, const zdtun_conn_t *conn) {
    relais_t *r = (relais_t *) zdtun_userdata(tun);
    flux_t *f = (flux_t *) zdtun_conn_get_userdata(conn);
    if (f == NULL) return;
    JNIEnv *env = r->env;
    jlongArray tableau = compteurs_de(env, f);
    if (tableau != NULL) {
        (*env)->CallVoidMethod(env, r->relais, r->fermeture, (jlong) f->id, tableau, (jint) zdtun_conn_get_status(conn));
        effacer_exception(env);
        (*env)->DeleteLocalRef(env, tableau);
    } else {
        effacer_exception(env);
    }
    free(f->hello);
    free(f);
}

static int tube_arret[2] = {-1, -1};
/* Une seule boucle à la fois : l'état ci-dessus est partagé. Une 2e demande est refusée (-7). */
static volatile int en_cours = 0;
/* Battement : augmente à chaque tour de boucle (au moins 1 fois par seconde). Le Kotlin le
 * surveille ; s'il ne bouge plus, la boucle est figée et le tunnel est fermé. */
static volatile long battements = 0;

/* Lot 4 : paquets que le relais ne fait PAS suivre, comptés (jamais leur contenu).
 *  [0..255] par numéro de protocole IP, pour les protocoles que le relais ne connaît pas ;
 *  [256] paquets TCP/UDP/ICMP écartés par zdtun (connexion inconnue ou déjà fermée, erreur) ;
 *  [257] paquets illisibles (ni IPv4 ni IPv6, ou trop courts). */
#define NB_NON_RELAYES 258
static volatile uint64_t non_relayes[NB_NON_RELAYES];

static void compter_non_relaye(const char *tampon, ssize_t n, int ecarte) {
    if (n < 20) { non_relayes[257]++; return; }
    int version = ((unsigned char) tampon[0]) >> 4;
    int proto;
    if (version == 4) proto = (unsigned char) tampon[9];
    else if (version == 6 && n >= 40) proto = (unsigned char) tampon[6];
    else { non_relayes[257]++; return; }
    if (proto == IPPROTO_TCP || proto == IPPROTO_UDP || proto == IPPROTO_ICMP) {
        if (ecarte) non_relayes[256]++;
    } else {
        non_relayes[proto & 0xff]++;
    }
}

static int envoyer_client(zdtun_t *tun, zdtun_pkt_t *pkt, const zdtun_conn_t *conn) {
    (void) conn;
    relais_t *r = (relais_t *) zdtun_userdata(tun);
    ssize_t n = write(r->tun_fd, pkt->buf, pkt->len);
    return (n == (ssize_t) pkt->len) ? 0 : -1;
}

static void socket_ouvert(zdtun_t *tun, socket_t s) {
    relais_t *r = (relais_t *) zdtun_userdata(tun);
    jboolean ok = (*r->env)->CallBooleanMethod(r->env, r->relais, r->proteger, (jint) s);
    if ((*r->env)->ExceptionCheck(r->env)) {
        (*r->env)->ExceptionClear(r->env);
        ok = JNI_FALSE;
    }
    if (!ok) {
        /* Un socket non protégé reboucherait dans le tunnel : on arrête tout. */
        r->echec_protection = 1;
        __android_log_print(ANDROID_LOG_ERROR, ETIQUETTE, "protection refusee");
    }
}

JNIEXPORT jint JNICALL
Java_com_jaivu_aiv_vpn_RelaisNatif_nDemarrer(JNIEnv *env, jobject self, jint tun_fd, jint mtu, jlong cumul_ms) {
    relais_t r;
    memset(&r, 0, sizeof(r));
    r.env = env;
    r.relais = self;
    r.tun_fd = tun_fd;
    jclass classe = (*env)->GetObjectClass(env, self);
    r.proteger = (*env)->GetMethodID(env, classe, "proteger", "(I)Z");
    r.ouverture = (*env)->GetMethodID(env, classe, "surOuverture", "(JIILjava/lang/String;ILjava/lang/String;IJ)V");
    r.nom = (*env)->GetMethodID(env, classe, "surNom", "(JILjava/lang/String;Z)V");
    r.fermeture = (*env)->GetMethodID(env, classe, "surFermeture", "(J[JI)V");
    r.quic = (*env)->GetMethodID(env, classe, "surQuic", "(J[B)V");
    r.cumul = (*env)->GetMethodID(env, classe, "surCumul", "(J[J)V");
    r.premier = (*env)->GetMethodID(env, classe, "surPremier", "(JI[J)V");
    r.cumul_periode_ms = cumul_ms > 0 ? (int64_t) cumul_ms : 0;
    if (r.proteger == NULL || r.ouverture == NULL || r.nom == NULL || r.fermeture == NULL ||
        r.quic == NULL || r.cumul == NULL || r.premier == NULL) {
        effacer_exception(env);
        return -1;
    }
    if (__sync_lock_test_and_set(&en_cours, 1)) return -7;

    /* Le descripteur du tunnel en mode bloquant pour l'écriture ; la lecture passe par select. */
    int drapeaux = fcntl(tun_fd, F_GETFL, 0);
    if (drapeaux >= 0) fcntl(tun_fd, F_SETFL, drapeaux & ~O_NONBLOCK);

    if (pipe(tube_arret) != 0) { __sync_lock_release(&en_cours); return -2; }

    zdtun_callbacks_t rappels;
    memset(&rappels, 0, sizeof(rappels));
    rappels.send_client = envoyer_client;
    rappels.on_socket_open = socket_ouvert;
    rappels.on_connection_open = connexion_ouverte;
    rappels.on_connection_close = connexion_fermee;
    rappels.account_packet = compter_paquet;

    zdtun_t *tun = zdtun_init(&rappels, &r);
    if (tun == NULL) { close(tube_arret[0]); close(tube_arret[1]); tube_arret[0] = tube_arret[1] = -1; __sync_lock_release(&en_cours); return -3; }
    zdtun_set_mtu(tun, mtu);

    static char tampon[TAMPON_MAX];
    int code = 0;
    struct timeval dernier_menage;
    gettimeofday(&dernier_menage, NULL);

    for (;;) {
        battements++;
        fd_set lecture, ecriture;
        int max_fd = 0;
        FD_ZERO(&lecture);
        FD_ZERO(&ecriture);
        zdtun_fds(tun, &max_fd, &lecture, &ecriture);
        FD_SET(tun_fd, &lecture);
        FD_SET(tube_arret[0], &lecture);
        if (tun_fd > max_fd) max_fd = tun_fd;
        if (tube_arret[0] > max_fd) max_fd = tube_arret[0];

        struct timeval attente = {1, 0};
        int pret = select(max_fd + 1, &lecture, &ecriture, NULL, &attente);
        if (pret < 0) {
            if (errno == EINTR) continue;
            code = -4;
            break;
        }
        if (FD_ISSET(tube_arret[0], &lecture)) break;           /* arrêt demandé */

        if (pret > 0) {
            if (FD_ISSET(tun_fd, &lecture)) {
                ssize_t n = read(tun_fd, tampon, sizeof(tampon));
                if (n > 0) {
                    if (zdtun_easy_forward(tun, tampon, (int) n) == NULL) compter_non_relaye(tampon, n, 1);
                } else if (n == 0 || (errno != EAGAIN && errno != EINTR)) {
                    code = -5;                                     /* tunnel fermé */
                    break;
                }
            }
            zdtun_handle_fd(tun, &lecture, &ecriture);
        }
        if (r.echec_protection) { code = -6; break; }

        struct timeval maintenant;
        gettimeofday(&maintenant, NULL);
        if (maintenant.tv_sec != dernier_menage.tv_sec) {
            zdtun_purge_expired(tun);
            zdtun_iter_connections(tun, cumuler, &r);
            dernier_menage = maintenant;
        }
    }

    zdtun_finalize(tun);
    close(tube_arret[0]);
    close(tube_arret[1]);
    tube_arret[0] = tube_arret[1] = -1;
    __sync_lock_release(&en_cours);
    return code;
}

JNIEXPORT void JNICALL
Java_com_jaivu_aiv_vpn_RelaisNatif_nArreter(JNIEnv *env, jobject self) {
    (void) env; (void) self;
    if (tube_arret[1] >= 0) {
        char c = 1;
        ssize_t ignore = write(tube_arret[1], &c, 1);
        (void) ignore;
    }
}

JNIEXPORT jlong JNICALL
Java_com_jaivu_aiv_vpn_RelaisNatif_nBattement(JNIEnv *env, jobject self) {
    (void) env; (void) self;
    return (jlong) battements;
}

/* Lot 4 : copie des compteurs « non relayés » (voir NB_NON_RELAYES). Lecture seule. */
JNIEXPORT jlongArray JNICALL
Java_com_jaivu_aiv_vpn_RelaisNatif_nNonRelayes(JNIEnv *env, jobject self) {
    (void) self;
    jlong valeurs[NB_NON_RELAYES];
    for (int i = 0; i < NB_NON_RELAYES; i++) valeurs[i] = (jlong) non_relayes[i];
    jlongArray tableau = (*env)->NewLongArray(env, NB_NON_RELAYES);
    if (tableau != NULL) (*env)->SetLongArrayRegion(env, tableau, 0, NB_NON_RELAYES, valeurs);
    return tableau;
}
