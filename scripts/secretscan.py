import re,subprocess,sys,collections
pats={'chave_privada':r'-----BEGIN [A-Z ]*PRIVATE KEY-----','aws_access_key':r'\bAKIA[0-9A-Z]{16}\b','github_token':r'\bgh[pousr]_[A-Za-z0-9]{30,}\b|\bgithub_pat_[A-Za-z0-9_]{40,}\b',
 'slack_token':r'\bxox[baprs]-[A-Za-z0-9-]{10,}','jdbc_com_senha':r'jdbc:[a-z]+://[^\s"\']*[?&]password=[^\s&"\']+','url_com_credencial':r'[a-z]+://[^/\s:@"\']+:[^/\s@"\']{3,}@[^/\s"\']+',
 'smtp_senha':r'(?i)spring\.mail\.password\s*=\s*(?!\$\{|\s*$)\S+','db_senha':r'(?i)spring\.datasource\.password\s*=\s*(?!\$\{|\s*$)\S+','host_aws_rds':r'[a-z0-9.-]*(rds|lightsail)[a-z0-9.-]*\.amazonaws\.com','brevo_chave':r'xkeysib-[A-Za-z0-9-]{20,}|xsmtpsib-[A-Za-z0-9-]{20,}','chave_yaml':r'(?i)^\+\s*(password|secret|api-key|apikey|token)\s*:\s*(?!\$\{)[^\s#$][^\s#]{7,}','senha_generica':r'(?i)\b(password|passwd|senha|secret|api[_-]?key|token)\b\s*[=:]\s*["\']?(?!\$\{|\s*$|\*|<|changeme|example)[A-Za-z0-9/+_\-]{12,}'}
c=re.compile
cp={k:c(v) for k,v in pats.items()}
out=subprocess.run(['git','log','--all','-p','--no-color','-U0','--format=@@@%H'],capture_output=True,text=True,errors='ignore').stdout
commit=None;file=None;hits=collections.defaultdict(set)
for line in out.splitlines():
    if line.startswith('@@@'): commit=line[3:10]; continue
    if line.startswith('+++ b/'): file=line[6:]; continue
    if not line.startswith('+') or line.startswith('+++'): continue
    for k,r in cp.items():
        m=r.search(line)
        if m:
            low=line.lower(); tag='parece_placeholder_de_teste' if any(w in low for w in ('test','dummy','example','exemplo','fake','local','changeme','sa"','password=sa','h2:','localhost','secret-')) else 'REVISAR'
            hits[(k,file,tag)].add(commit)
for (k,f,t),cs in sorted(hits.items()): print(k,t,f,'commits:',len(cs),'ex:',sorted(cs)[:2])
print('total achados:',len(hits))
