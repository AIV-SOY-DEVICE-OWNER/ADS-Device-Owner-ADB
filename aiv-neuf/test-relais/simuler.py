# Rejoue le contrat du relais (code réel téléchargé, lecture seule) avec un stockage en mémoire.
# Vérifie qu'un segment construit comme RelaisSegment.kt est accepté et reçoit VERIFIED.
import sys, json, hashlib, types, importlib.util
sys.path.insert(0, '/root/aiv-v2/relais-lecture/src')
import oss2
class Obj:  # objet OSS minimal
    def __init__(self, b): self._b = b
    def read(self): return self._b
class Bucket:
    def __init__(self): self.d = {}
    def get_object(self, k):
        if k not in self.d: 
            e = Exception('NoSuchKey'); e.status = 404; e.code = 'NoSuchKey'; raise e
        return Obj(self.d[k])
    def put_object(self, k, body, headers=None):
        if headers and headers.get('x-oss-forbid-overwrite') and k in self.d:
            e = Exception('exists'); e.status = 409; e.code = 'FileAlreadyExists'; raise e
        self.d[k] = body
class Cle: pass
class _It:
    def __init__(self, b, prefix, max_keys): self.b, self.p = b, prefix
    def __iter__(self):
        for k in list(self.b.d):
            if k.startswith(self.p):
                o = types.SimpleNamespace(key=k); yield o
oss2.ObjectIterator = lambda b, prefix, max_keys: _It(b, prefix, max_keys)
spec = importlib.util.spec_from_file_location('relay', '/root/aiv-v2/relais-lecture/src/main.py')
relay = importlib.util.module_from_spec(spec); sys.modules['relay'] = relay; spec.loader.exec_module(relay)

INSTALL = 'c6be244d-07ba-49d2-9a37-dea746527f12'
SECRET = 'S' * 40  # secret de test (le vrai n'est jamais écrit ici)
b = Bucket()
b.d['aiv/%s/device.json' % INSTALL] = json.dumps({'install_id': INSTALL, 'secret_sha256': hashlib.sha256(SECRET.encode()).hexdigest()}).encode()
store = relay.Store(b, 'aiv/%s/' % INSTALL)
R = relay.Relay(store, '1.2.3.4')
H = {'X-AIV-Install-Id': INSTALL, 'X-AIV-Install-Secret': SECRET}

# Segment construit comme RelaisSegment.kt : 3 événements, seq 10..12
evs = []
for seq in (10, 11, 12):
    corps = json.dumps({'event_id': 'd%031x' % seq, 'device': 'a'*32, 'seq': seq}, separators=(',', ':'), sort_keys=True)
    evs.append({'seq': seq, 'corps': corps, 'digest': hashlib.sha256(corps.encode()).hexdigest(), 'ts': 1794664931481 + seq})
manif = '\n'.join('%d:%s' % (e['seq'], e['digest']) for e in evs)
hseg = hashlib.sha256(manif.encode()).hexdigest()
def rep(data):
    try:
        r = R.handle(H, data); return ('OK', r)
    except relay.Error as ex: return ('ERREUR', str(ex), getattr(ex, 'status', None))
print('begin  :', rep({'schema':'aiv-journal/1','action':'begin','segment_no':10,'segment':{'first_event_id':10,'last_event_id':12,'expected_count':3,'client_segment_sha256':hseg}}))
print('batch  :', rep({'schema':'aiv-journal/1','action':'batch','segment_no':10,'events':[{'event_id':e['seq'],'event_json':e['corps'],'event_sha256':e['digest'],'timestamp_ms':e['ts']} for e in evs]}))
print('finaliz:', rep({'schema':'aiv-journal/1','action':'finalize','segment_no':10}))
print('relance: ', rep({'schema':'aiv-journal/1','action':'finalize','segment_no':10}))
