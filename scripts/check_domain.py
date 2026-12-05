#!/usr/bin/env python3
"""Compile the actual domain and models with only JDK 17 APIs, without Maven dependencies."""
import json
from pathlib import Path
import subprocess

root = Path(__file__).resolve().parents[1]
output = root / 'target/domain-only'
output.mkdir(parents=True, exist_ok=True)
sources = sorted(p for directory in ['domain', 'model'] for p in
                 (root / 'src/main/java/ru/study/rates' / directory).rglob('*.java'))
command = ['javac', '--release', '17', '-encoding', 'UTF-8', '-classpath', '', '-d', str(output)]
subprocess.run(command + [str(p) for p in sources], check=True)
dependencies = subprocess.check_output(['jdeps', '-s', str(output)], text=True).strip()
assert 'java.base' in dependencies and 'not found' not in dependencies, dependencies
result = {'compiledSources': [str(p.relative_to(root)) for p in sources],
          'classpath': '', 'javaRelease': 17, 'jdeps': dependencies}
folder = root / 'results/hexagonal'
folder.mkdir(parents=True, exist_ok=True)
(folder / 'domain-dependencies.json').write_text(json.dumps(result, ensure_ascii=False, indent=2)+'\n')
print(dependencies)
