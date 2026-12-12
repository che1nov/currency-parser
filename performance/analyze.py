"""Check JTL against Micrometer, report successful latency and GC within exactly the JTL interval."""
from collections import Counter
import csv
from datetime import datetime
import gzip
import json
import math
from pathlib import Path
import re
import statistics
import subprocess
import sys

for phase, folder in zip(('before','after'), sys.argv[1:]):
    work = Path(folder)
    out = Path('results/final') / phase
    with gzip.open(out/'load.jtl.gz','rt') as f:
        rows = list(csv.DictReader(f))
    start = min(int(r['timeStamp']) for r in rows)
    end = max(int(r['timeStamp']) + int(r['elapsed']) for r in rows)
    seconds = (end - start)/1000
    data = {'seconds':seconds, 'startMs':start, 'endMs':end}
    metrics = json.loads((out/'metrics.json').read_text())
    def delta(name, stat='COUNT'):
        def value(t):
            return next(m['value'] for m in metrics[t][name]['measurements'] if m['statistic']==stat)
        return value('end')-value('start')
    for label, uri in [('GET answer','/answer'),('POST collect','/api/collect')]:
        group = [r for r in rows if r['label']==label]
        times = sorted(int(r['elapsed']) for r in group if r['success']=='true' and r['responseCode']=='200')
        assert len(group)==delta('http.server.requests?tag=uri:'+uri)
        data[label] = {'status':dict(Counter(r['responseCode'] for r in group)),
                       'ok':len(times), 'okPerSecond':len(times)/seconds, 'okMeanMs':statistics.mean(times),
                       'okP95Ms':times[math.ceil(.95*len(times))-1]}
    accepted = data['POST collect']['ok']
    assert accepted==delta('rates.collections?tag=outcome:success')==delta('rates.parse')
    assert delta('rates.collections.rejected')==data['POST collect']['status'].get('409',0)
    assert accepted*5==delta('rates.rows.committed')
    data['parseMeanMs']=delta('rates.parse','TOTAL_TIME')*1000/accepted
    data['committedRows']=accepted*5
    lines, pauses = [], []
    for line in (work/'gc.log').read_text().splitlines():
        if ' Pause ' not in line:
            continue
        t = datetime.strptime(line[1:line.index(']')],'%Y-%m-%dT%H:%M:%S.%f%z').timestamp()*1000
        if start<=t<=end:
            lines.append(line)
            pauses.append(float(re.search(r'([\d.]+)ms$',line)[1]))
    data['gc'] = {'pauses':len(pauses), 'perSecond':len(pauses)/seconds, 'totalMs':sum(pauses),
                  'maxMs':max(pauses,default=0),'full':sum('Pause Full' in line for line in lines)}
    (out/'gc.txt').write_text('\n'.join(lines)+'\n')
    (out/'summary.json').write_text(json.dumps(data,indent=2)+'\n')
    print(phase,data)
    with (out/'profile.txt').open('w') as f:
        subprocess.run(['java','performance/Profile.java',str(work/'load.jfr'),str(start),str(end)],stdout=f,check=True)
