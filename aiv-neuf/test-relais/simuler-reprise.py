# Rejoue le contrat du relais (code réel téléchargé, lecture seule) avec un stockage en mémoire.
# Vérifie qu'un segment construit comme RelaisSegment.kt est accepté et reçoit VERIFIED.
import sys, json, hashlib, types, importlib.util
sys.path.insert(0, '/root/aiv-v2/relais-lecture/src')
import types as _t; oss2 = _t.ModuleType("oss2"); sys.modules["oss2"] = oss2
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
def rep(data):
    try:
        return ('OK', R.handle(H, data))
    except relay.Error as ex: return ('ERREUR', str(ex), getattr(ex, 'status', None))
def segment(seqs):
    # Comme RelaisSegment.kt après correction : numéro relais = seq + 1, corps avec format_version.
    evs=[]
    for seq in seqs:
        corps=json.dumps({'format_version':'aiv-oss-evenement/1','enveloppe':'aucune','event_id':'d%031x'%seq,'device':'a'*32},separators=(',',':'))
        evs.append({'n':seq+1,'corps':corps,'digest':hashlib.sha256(corps.encode()).hexdigest(),'ts':1794664931481+seq})
    h=hashlib.sha256('\n'.join('%d:%s'%(e['n'],e['digest']) for e in evs).encode()).hexdigest()
    return evs,h
def envoyer(seqs, couper_apres_begin=False):
    evs,h=segment(seqs); n=evs[0]['n']
    r=rep({'schema':'aiv-journal/1','action':'begin','segment_no':n,'segment':{'first_event_id':n,'last_event_id':evs[-1]['n'],'expected_count':len(evs),'client_segment_sha256':h}})
    if r[0]!='OK' or couper_apres_begin: return ('begin',r)
    r=rep({'schema':'aiv-journal/1','action':'batch','segment_no':n,'events':[{'event_id':e['n'],'event_json':e['corps'],'event_sha256':e['digest'],'timestamp_ms':e['ts']} for e in evs]})
    if r[0]!='OK': return ('batch',r)
    r=rep({'schema':'aiv-journal/1','action':'finalize','segment_no':n})
    ok=r[0]=='OK' and r[1].get('state')=='VERIFIED' and r[1].get('server_segment_sha256')==h and r[1].get('received_count')==len(evs)
    return ('VERIFIED' if ok else 'finalize',r)
print('ancien comportement, seq 0 sans décalage :', rep({'schema':'aiv-journal/1','action':'begin','segment_no':0,'segment':{'first_event_id':0,'last_event_id':2,'expected_count':3,'client_segment_sha256':'0'*64}}))
print('1. seq 0..2 (décalé +1)               :', envoyer([0,1,2])[0])
print('2. begin interrompu (seq 3..5)        :', envoyer([3,4,5], couper_apres_begin=True)[0])
print('3a. reprise avec un lot PLUS GRAND    :', envoyer([3,4,5,6,7])[1][1:])
print('3b. reprise du MÊME lot (segment en vol):', envoyer([3,4,5])[0])
print('4. renvoi d\'un segment déjà VERIFIED  :', envoyer([3,4,5])[0])
print('5. segment suivant 6..7               :', envoyer([6,7])[0])
