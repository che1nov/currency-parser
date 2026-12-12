"""Run from the repository root with the monitoring Compose stack up."""
import collections
import csv
import gzip
import json
import os
from pathlib import Path
import secrets
import subprocess as sp
import sys
import tempfile
import time
import urllib.error
import urllib.request

phase = sys.argv[1]
assert phase in ('before', 'after')
out = Path('results/final') / phase
out.mkdir(parents=True, exist_ok=True)
work = Path(tempfile.mkdtemp(prefix=phase+'-', dir='target'))
print(work, flush=True)
jmeter = Path(os.environ['JMETER_JAR']).resolve()
heap = Path(os.environ['VISUALVM_HEAP']).resolve()
agent = Path('.local-tools/opentelemetry-javaagent-2.15.0.jar')
jar = Path(sys.argv[2])
assert all(p.is_file() for p in (agent, jar, heap, jmeter))
base = 'http://127.0.0.1:18120'
cp = Path('target/jmh.cp').read_text().strip()
sp.run(['javac','-cp',cp+os.pathsep+str(heap),'-d',str(work),
        'performance/QuoteFeed.java','performance/HeapSummary.java'],check=True)


def save(name, value):
    (out / (name+'.json')).write_text(json.dumps(value,ensure_ascii=False,indent=2)+'\n')


def get(url):
    with urllib.request.urlopen(url if url.startswith('http') else base+url,timeout=10) as r:
        return json.load(r)


def collect(date, trace=None):
    req = urllib.request.Request(base+'/api/collect',json.dumps({'date':date}).encode(),
                                 {'Content-Type':'application/json'})
    if trace:
        req.add_header('traceparent','00-'+trace+'-0123456789abcdef-01')
    with urllib.request.urlopen(req,timeout=20) as r:
        assert json.load(r)['savedCount']==5


def start(name, opts):
    env = dict(os.environ, OTEL_SERVICE_NAME=name, OTEL_TRACES_EXPORTER='otlp',
               OTEL_EXPORTER_OTLP_ENDPOINT='http://127.0.0.1:14318',
               OTEL_EXPORTER_OTLP_PROTOCOL='http/protobuf', OTEL_LOGS_EXPORTER='none',
               OTEL_METRICS_EXPORTER='none', OTEL_TRACES_SAMPLER='parentbased_traceidratio',
               OTEL_TRACES_SAMPLER_ARG='0.03', OTEL_BSP_SCHEDULE_DELAY='500',
               OTEL_INSTRUMENTATION_METHODS_INCLUDE='ru.study.rates.domain.CollectRates[calculate]' if name=='rates' else '')
    with (work/(name+'.log')).open('w') as log:
        proc = sp.Popen(['java','-Xms128m','-Xmx256m','-XX:+UseG1GC','-XX:ActiveProcessorCount=4',
                         '-javaagent:'+str(agent),*opts],env=env,stdout=log,stderr=sp.STDOUT)
    processes.append(proc)
    return proc


def load(label, duration):
    with (work/(label+'.txt')).open('w') as log:
        return sp.Popen(['java','-Xms128m','-Xmx384m','-Djava.awt.headless=true','-jar',str(jmeter),
                         '-n','-t','performance/rates.jmx','-Jduration='+str(duration),
                         '-l',str(work/(label+'.jtl')),'-j',str(work/(label+'.log')),
                         '-Jjmeter.reportgenerator.overall_granularity=1000',
                         *(['-e','-o',str(work/'dashboard')] if label=='load' else [])],
                         stdout=log,stderr=sp.STDOUT)


def metrics():
    return {name:get('/actuator/metrics/'+name) for name in
            ['rates.collections','rates.collections.rejected','rates.rows.committed','rates.parse',
             'rates.collections?tag=outcome:success','rates.collections?tag=outcome:error',
             'http.server.requests?tag=uri:/answer','http.server.requests?tag=uri:/api/collect',
             'process.cpu.usage','jvm.gc.pause']}


processes = []
try:
    start('quote-feed',['-cp',str(work)+os.pathsep+cp,'QuoteFeed'])
    app = start('rates',[f'-Xlog:gc:file={work}/gc.log:time,uptime,level,tags','-jar',str(jar),
                         '--spring.profiles.active=performance','--collector.files-directory='+str(work/'data'),
                         '--management.metrics.tags.phase='+phase])
    for _ in range(160):
        if any(p.poll() is not None for p in processes):
            raise RuntimeError('JVM stopped, inspect '+str(work))
        try:
            if get('/actuator/health')['status']=='UP':
                break
        except OSError:
            time.sleep(.5)
    else:
        raise TimeoutError('Spring startup')
    print('Ready',app.pid,flush=True)
    save('actuator', {k:get('/actuator/'+k) for k in ('health','info','metrics')})
    for date in ['2024-03-01','2024-03-02']:
        collect(date)
    try:
        collect('2024-02-01')
        raise AssertionError('Expected source error')
    except urllib.error.HTTPError as ex:
        assert ex.code==502
    assert len(get('/answer?date=2024-03-02&currency=USD'))==1
    assert load('warm',10).wait(timeout=60)==0
    before = metrics()
    def jcmd(*args):
        return sp.check_output(['jcmd',str(app.pid),*args],text=True)
    jcmd('JFR.start','name=load','settings=profile')
    test = load('load',35)
    time.sleep(14)
    threads = get('/actuator/threaddump')['threads']
    save('threads',{'states':dict(collections.Counter(t['threadState'] for t in threads)),
                    'threads':[{'name':t['threadName'],'state':t['threadState'],
                                'frames':[f["className"]+'.'+f["methodName"] for f in t['stackTrace'][:25]]}
                               for t in threads if t['threadName'].startswith(('cbr-worker','collection-journal'))
                               or any('ru.study.rates.' in f['className'] for f in t['stackTrace'])][:20]})
    assert test.wait(timeout=80)==0
    jcmd('JFR.stop','name=load','filename='+str(work/'load.jfr'))
    after = metrics()
    save('metrics',{'start':before,'end':after})
    jtl = work/'load.jtl'
    with jtl.open() as f:
        samples = list(csv.DictReader(f))
    print(collections.Counter((r['label'],r['responseCode'],r['success']) for r in samples),flush=True)
    with gzip.open(out/'load.jtl.gz','wb') as f:
        f.write(jtl.read_bytes())
    save('jmeter',json.loads((work/'dashboard/statistics.json').read_text()))
    trace = secrets.token_hex(16)
    collect('2024-03-05',trace)
    print('trace',trace,flush=True)
    (work/'trace-id').write_text(trace)
    time.sleep(2)
    trace_data = get('http://127.0.0.1:16687/api/traces/'+trace)
    for service in trace_data['data'][0]['processes'].values():
        service['tags'] = []
    save('trace',trace_data)
    (out/'stages.log.txt').write_text('\n'.join(line.split('stage=',1)[1] for line in
        (work/'rates.log').read_text().splitlines() if 'stage=' in line and trace in line)+'\n')
    with urllib.request.urlopen(base+'/actuator/prometheus') as response:
        (out/'prometheus.txt').write_text('\n'.join(s for s in response.read().decode().splitlines()
            if s.startswith('rates_'))+'\n')
    jcmd('GC.heap_dump',str(work/'rates.hprof'))
    with (out/'heap.txt').open('w') as f:
        sp.run(['java','-Xmx768m','-cp',str(work)+os.pathsep+str(heap),'HeapSummary',
                str(work/'rates.hprof')],stdout=f,check=True)
finally:
    for proc in reversed(processes):
        proc.terminate()
        try:
            proc.wait(timeout=15)
        except sp.TimeoutExpired:
            proc.kill()
            proc.wait()
    print('JVMs stopped',work,flush=True)
