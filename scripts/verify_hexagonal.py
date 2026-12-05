#!/usr/bin/env python3
"""Check the packaged application through a browser and grpcurl, using explicit demo fixtures."""
import argparse
import json
from pathlib import Path
import shutil
import subprocess
import tempfile
import time
import urllib.request

ROOT=Path(__file__).resolve().parents[1]
OUT=ROOT/'results/hexagonal'

def main():
    parser=argparse.ArgumentParser()
    parser.add_argument('--browser',default='')
    args=parser.parse_args()
    grpcurl=shutil.which('grpcurl')
    if not grpcurl: raise RuntimeError('Install grpcurl to run this optional end-to-end check')
    OUT.mkdir(parents=True,exist_ok=True)
    with tempfile.TemporaryDirectory(prefix='rates-hex-') as temp, (OUT/'application.log').open('w') as log:
        app=subprocess.Popen(['java','-jar',str(ROOT/'target/currency-parser-1.4.0.jar'),
            '--spring.profiles.active=file-demo','--server.port=18088','--server.address=127.0.0.1',
            '--grpc.port=19090',f'--collector.files-directory={temp}'],cwd=ROOT,stdout=log,stderr=subprocess.STDOUT)
        try:
            for _ in range(120):
                if app.poll() is not None: raise RuntimeError('Server exited; see application.log')
                try:
                    with urllib.request.urlopen('http://127.0.0.1:18088/api/source',timeout=1) as response:
                        if response.status==200: break
                except OSError: time.sleep(.2)
            else: raise RuntimeError('Startup timeout')
            import os
            env={**os.environ,'BROWSER_EXECUTABLE':args.browser,'HEX_BASE_URL':'http://127.0.0.1:18088'}
            subprocess.run(['node','scripts/verify_hexagonal.mjs'],cwd=ROOT,env=env,check=True)
            command=[grpcurl,'-plaintext','-import-path',str(ROOT/'src/main/proto'),'-proto','rates.proto','-d']
            def call(date):
                return subprocess.run(command+[json.dumps({'date':date}),'127.0.0.1:19090','rates.v1.RateCollection/Collect'],
                                      capture_output=True,text=True,timeout=25)
            success=call('2024-03-05')
            assert success.returncode==0,success.stderr
            grpc=json.loads(success.stdout)
            browser=json.loads((OUT/'browser.json').read_text())
            from decimal import Decimal
            for a,b in zip(grpc['rates'],browser['rest']['body']['rates']):
                assert a['currency']==b['currency']
                for field in ['rate','previousRate','change','changePercent']:
                    assert Decimal(a[field])==Decimal(str(b[field])),(field,a,b)
            invalid=call('bad-date'); missing=call('2024-03-06')
            assert invalid.returncode and 'InvalidArgument' in invalid.stderr
            assert missing.returncode and 'Unavailable' in missing.stderr
            time.sleep(.1)
            result={'source':'Bundled educational JSON fixtures; no CBR requests in file-demo',
                    'grpcResponse':grpc,'restAndGrpcValuesMatch':True,
                    'invalidDate':invalid.stderr.strip(),'missingFile':missing.stderr.strip(),
                    'grpcLog':[line.strip() for line in (OUT/'application.log').read_text().splitlines() if 'grpc method=' in line]}
            assert len(result['grpcLog'])==3,result
            (OUT/'verification.json').write_text(json.dumps(result,ensure_ascii=False,indent=2)+'\n')
            print('PASS: browser REST, file source, H2, gRPC, error statuses and gRPC logs')
        finally:
            app.terminate()
            try: app.wait(timeout=25)
            except subprocess.TimeoutExpired: app.kill(); app.wait()

if __name__=='__main__': main()
