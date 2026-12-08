"""Checks the PC app's subtitle translation for real, the way the Windows app does it.

1. Downloads exactly the files of the translation pack listed in windows/Translate.cs.
2. Serves them like the app does (separate address, CORS, .mjs as JavaScript, .wasm as WebAssembly).
3. Opens a page in Chrome that loads the engine with the same settings as trEngine() in windows/app.html
   and translates real sentences (English → Filipino, Japanese → English, Spanish → Japanese).
Run by .github/workflows/check-translation.yml.
"""
import http.server, os, re, socketserver, sys, threading, urllib.request

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
PACK = os.path.join(ROOT, 'trpack')

cs = open(os.path.join(ROOT, 'windows', 'Translate.cs'), encoding='utf-8').read()
consts = dict(re.findall(r'private const string (\w+) = "([^"]+)";', cs))
files = re.findall(r'\{ (\w+) \+ "([^"]+)", "([^"]+)", "(\d+)" \}', cs)
assert files, 'no pack files found in Translate.cs'
for base, rel_url, dst, minimum in files:
    url, out = consts[base] + rel_url, os.path.join(PACK, dst)
    os.makedirs(os.path.dirname(out), exist_ok=True)
    if not os.path.exists(out):
        print('downloading', url, flush=True)
        urllib.request.urlretrieve(url, out)
    size = os.path.getsize(out)
    print(f'  {dst}: {size} bytes')
    assert size >= int(minimum), f'{dst} is smaller than {minimum} bytes'

TYPES = {'.js': 'text/javascript', '.mjs': 'text/javascript', '.wasm': 'application/wasm', '.json': 'application/json'}
html = open(os.path.join(ROOT, 'windows', 'app.html'), encoding='utf-8').read()
engine = re.search(r'async function trEngine\(\)\{.*?\n\}', html, re.S).group(0)   # the app's own loader

class Pack(http.server.SimpleHTTPRequestHandler):
    def __init__(self, *a, **k): super().__init__(*a, directory=PACK, **k)
    def guess_type(self, path): return TYPES.get(os.path.splitext(path)[1], 'application/octet-stream')
    def end_headers(self):
        self.send_header('Access-Control-Allow-Origin', '*'); super().end_headers()
    def log_message(self, *a): pass

PAGE = """<!doctype html><meta charset="utf-8"><script>
const PACKS='http://127.0.0.1:8801/';let trPipe=null;
%s
window.run=async(pairs)=>{const tr=await trEngine();const out=[];
  for(const [t,src,tgt] of pairs){const r=await tr([t],{src_lang:src,tgt_lang:tgt,max_new_tokens:200});out.push([src+'→'+tgt,t,r[0].translation_text])}
  return out};
</script>""" % engine

class Page(http.server.BaseHTTPRequestHandler):
    def do_GET(self):
        b = PAGE.encode(); self.send_response(200); self.send_header('Content-Type', 'text/html'); self.send_header('Content-Length', str(len(b))); self.end_headers(); self.wfile.write(b)
    def log_message(self, *a): pass

for port, h in ((8801, Pack), (8800, Page)):
    s = socketserver.ThreadingTCPServer(('127.0.0.1', port), h); s.daemon_threads = True
    threading.Thread(target=s.serve_forever, daemon=True).start()

from playwright.sync_api import sync_playwright
with sync_playwright() as p:
    b = p.chromium.launch(); pg = b.new_page(); errors = []
    pg.on('pageerror', lambda e: errors.append(str(e))); pg.on('console', lambda m: print('  console:', m.text[:200]))
    pg.goto('http://127.0.0.1:8800/')
    res = pg.evaluate("""run([["Good morning, class. Today we will discuss the dosage of paracetamol.","en","tl"],
                             ["今日は麻酔について説明します。","ja","en"],
                             ["La presión arterial debe medirse dos veces.","es","ja"]])""")
    for r in res: print(' | '.join(r))
    b.close()
ok = len(res) == 3 and all(r[2].strip() and r[2].strip() != r[1] for r in res)
print('errors:', errors)
print('TRANSLATION CHECK', 'PASSED' if ok and not errors else 'FAILED')
sys.exit(0 if ok and not errors else 1)
