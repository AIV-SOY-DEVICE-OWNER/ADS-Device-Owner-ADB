#!/usr/bin/env python3
"""Retire l'entrée RUNPATH (chemin de Termux) de la section .dynamic d'un .so ELF64 petit-boutiste.
Les entrées suivantes remontent d'un cran ; la dernière place devient DT_NULL."""
import struct, sys
for chemin in sys.argv[1:]:
    b = bytearray(open(chemin, 'rb').read())
    assert b[:4] == b'\x7fELF' and b[4] == 2 and b[5] == 1, chemin
    shoff, = struct.unpack_from('<Q', b, 0x28)
    shentsize, shnum = struct.unpack_from('<HH', b, 0x3A)
    fait = False
    for i in range(shnum):
        base = shoff + i * shentsize
        typ, = struct.unpack_from('<I', b, base + 4)
        if typ != 6:  # SHT_DYNAMIC
            continue
        off, taille = struct.unpack_from('<QQ', b, base + 0x18)
        entrees = [struct.unpack_from('<qQ', b, off + k) for k in range(0, taille, 16)]
        gardees = [e for e in entrees if e[0] not in (0x1d, 0x0f)]  # DT_RUNPATH, DT_RPATH
        if len(gardees) == len(entrees):
            break
        gardees += [(0, 0)] * (len(entrees) - len(gardees))
        for k, (t, v) in enumerate(gardees):
            struct.pack_into('<qQ', b, off + 16 * k, t, v)
        fait = True
    open(chemin, 'wb').write(b)
    print(chemin, 'RUNPATH retiré' if fait else 'pas de RUNPATH')
