import os
import json
from pathlib import Path
import subprocess
import sys

phase = sys.argv[1]
if phase not in ('before', 'after'):
    raise ValueError(phase)
out = Path('results/final') / phase
out.mkdir(parents=True, exist_ok=True)
subprocess.run(['mvn','-Pjmh','-B','-ntp','test-compile','dependency:build-classpath',
                '-Dmdep.outputFile=target/jmh.cp','-l','target/jmh-build.log'], check=True)
cp = os.pathsep.join(['target/classes','target/test-classes',Path('target/jmh.cp').read_text().strip()])
with open(f'target/jmh-{phase}.log','w') as log:
    subprocess.run(['java','-cp',cp,'org.openjdk.jmh.Main','ParseBenchmark','-prof','gc',
                    '-rf','json','-rff',str(out/'jmh.json'),'-foe','true'],
                   stdout=log, stderr=subprocess.STDOUT,check=True)

results = json.loads((out/'jmh.json').read_text())
for row in results:
    row['jvm'] = 'java'
(out/'jmh.json').write_text(json.dumps(results,indent=2)+'\n')
