#!/usr/bin/env python3
"""Teste de carga HTTP do LedgerFlow (somente biblioteca padrao). Use apenas contra um ambiente local e isolado.
Uso: LEDGERFLOW_USER=admin@demo.test LEDGERFLOW_PASSWORD=... python3 scripts/loadtest.py http://localhost:8099 [segundos_por_cenario]
Cada thread tem a propria sessao. Mede latencia (p50/p95/p99), vazao e taxa de erro por rota e nivel de concorrencia."""
import http.cookiejar, json, os, re, statistics, sys, threading, time, urllib.parse, urllib.request

base = sys.argv[1].rstrip('/')
secs = float(sys.argv[2]) if len(sys.argv) > 2 else 8
user, pw = os.environ.get('LEDGERFLOW_USER', 'admin@demo.test'), os.environ['LEDGERFLOW_PASSWORD']

def session():
    cj = http.cookiejar.CookieJar()
    op = urllib.request.build_opener(urllib.request.HTTPCookieProcessor(cj))
    html = op.open(base + '/login').read().decode()
    tok = re.search(r'name="_csrf" value="([^"]+)"', html).group(1)
    data = urllib.parse.urlencode({'email': user, 'senha': pw, '_csrf': tok}).encode()
    r = op.open(base + '/login', data)
    return op, r.geturl()

op0, url0 = session()
org = re.search(r'/app/(\d+)/', url0).group(1)
routes = {'painel': f'/app/{org}/painel', 'razao': f'/app/{org}/razao?busca=a', 'extrato': f'/app/{org}/extrato', 'balancete': f'/app/{org}/relatorios'}

def worker(path, stop, lat, errs):
    op, _ = session()
    while time.time() < stop:
        t = time.perf_counter()
        try:
            with op.open(base + path, timeout=30) as r: r.read(); ok = r.status == 200
        except Exception: ok = False
        dt = (time.perf_counter() - t) * 1000
        (lat if ok else errs).append(dt)

def pct(v, p): s = sorted(v); return round(s[min(len(s) - 1, int(len(s) * p))], 1) if s else None

rows = []
for name, path in routes.items():
    for conc in (1, 8, 32):
        lat, errs, ths = [], [], []
        stop = time.time() + secs
        for _ in range(conc): ths.append(threading.Thread(target=worker, args=(path, stop, lat, errs)))
        t0 = time.time(); [t.start() for t in ths]; [t.join() for t in ths]; el = time.time() - t0
        rows.append({'rota': name, 'concorrencia': conc, 'requisicoes': len(lat) + len(errs), 'erros': len(errs), 'rps': round(len(lat) / el, 1), 'p50_ms': pct(lat, .5), 'p95_ms': pct(lat, .95), 'p99_ms': pct(lat, .99)})
        print(rows[-1], flush=True)
json.dump({'base': 'local isolado', 'segundos_por_cenario': secs, 'resultados': rows}, open(os.environ.get('LOAD_OUT', '/tmp/load-result.json'), 'w'), indent=1)
