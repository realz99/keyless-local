import hashlib,gzip,pathlib,json
assets=pathlib.Path('app/assets')
packs=json.loads((assets/'packs.json').read_text())['packs']
codes=[l['code'] for p in packs for l in p['languages']]
assert len(codes)==len(set(codes))
bundled=[p for p in packs if p['bundled']]
assert len(bundled)==1 and [l['code'] for l in bundled[0]['languages']]==['en','es','it','pt']
for p in bundled:
 data=(assets/'models'/(p['id']+'.tzf.packed')).read_bytes()
 assert len(data)==p['bytes'] and hashlib.sha256(data).hexdigest()==p['sha256']
 assert gzip.decompress(data)[:4]==b'TZF3'
vad=gzip.decompress((assets/'models/silero_vad.onnx.packed').read_bytes())
assert hashlib.sha256(vad).hexdigest()=='f6f4407b41e05e277e7f5cfd9b9ae957b1dfe763c6076a934734c0b448e09b31'
print("Model, VAD and language catalogue checked.")
