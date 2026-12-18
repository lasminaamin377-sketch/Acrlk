#!/usr/bin/env bash
# Uji logika acor_sink / acor_src di PC memakai tinyalsa tiruan (menulis/membaca berkas, bukan kartu suara).
set -euo pipefail
D="$(cd "$(dirname "$0")" && pwd)"; N="$D/../../native"; T="$(mktemp -d)"; cd "$T"
for p in acor_sink acor_src; do gcc -O2 -Wall -I"$N" "$N/$p.c" "$D/stub_tinyalsa.c" -o $p; done
python3 - <<'PY'
import struct
open('in.raw','wb').write(b''.join(struct.pack('<hh',i,-i) for i in range(512)))
open('in8.raw','wb').write(b''.join(struct.pack('<8h',i,-i,9,9,9,9,9,9) for i in range(512)))
PY
STUB_OUT=out8.raw ./acor_sink 2 0 8 < in.raw 2>/dev/null
STUB_IN=in8.raw ./acor_src 2 1 8 > src.raw 2>/dev/null || true
python3 - <<'PY'
import struct
v=struct.unpack('<%dh'%(len(open('out8.raw','rb').read())//2),open('out8.raw','rb').read())
assert v[8]==1 and v[9]==-1 and all(x==0 for x in v[10:16]); print("acor_sink 8 kanal: OK")
w=struct.unpack('<%dh'%(len(open('src.raw','rb').read())//2),open('src.raw','rb').read())
assert w[4]==2 and w[5]==-2 and len(w)==1024; print("acor_src 8 kanal -> stereo: OK")
PY
