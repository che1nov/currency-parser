#!/usr/bin/env python3
"""Build and run the standalone Java file experiment. Only the standard library is needed."""
import hashlib
import itertools
import json
import os
from pathlib import Path
import platform
from statistics import median
import subprocess
import sys
import tempfile
import zipfile
import zlib

ROOT = Path(__file__).resolve().parents[1]
OUT = ROOT / "results/files"
METHODS = ("RAF", "CHANNEL", "MAPPED")
SIZES = (10_000, 50_000, 100_000)
FLAGS = ["-Xms32m", "-Xmx128m", "-XX:+UseSerialGC"]


def measure(classes, method, count, folder):
    cmd = ["java", *FLAGS, "-cp", str(classes), "RateFileBenchmark", method, str(count), str(folder)]
    with subprocess.Popen(cmd, stdout=subprocess.PIPE, text=True) as process:
        # The child emits one short line. Collect the OS high-water mark for this JVM only.
        if sys.platform in ("darwin", "linux"):
            _, status, usage = os.wait4(process.pid, 0)
            process.returncode = os.waitstatus_to_exitcode(status)
            rss = usage.ru_maxrss * (1 if sys.platform == "darwin" else 1024)
        else:
            process.wait()
            rss = None
        if process.returncode:
            raise subprocess.CalledProcessError(process.returncode, cmd)
        write, flush, seq, random, heap, crc, shuffled = map(int, process.stdout.read().split())
    binary = (folder / "rates.bin").read_bytes()
    if len(binary) != count * 64 or zlib.crc32(binary) != crc:
        raise ValueError(f"{method}: persisted file differs from source after close")
    return ({"writeNs": write, "flushNs": flush, "sequentialNs": seq, "randomNs": random,
             "heapBytes": heap, "rssBytes": rss},
            {"bytes": len(binary), "sha256": hashlib.sha256(binary).hexdigest(),
             "crc32": crc, "shuffledCrc32": shuffled}, binary)


def summarize(runs):
    result = {}
    for key in ("writeNs", "flushNs", "sequentialNs", "randomNs", "heapBytes", "rssBytes"):
        values = [run[key] for run in runs if run[key] is not None]
        if values:
            result[key] = median(values)
    return result


def main():
    OUT.mkdir(parents=True, exist_ok=True)
    (ROOT / "target").mkdir(exist_ok=True)
    version = subprocess.run(["java", "-version"], capture_output=True, text=True, check=True)
    report = {"java": (version.stderr or version.stdout).splitlines()[0],
              "system": platform.system(), "arch": platform.machine(), "flags": FLAGS,
              "recordBytes": 64, "blockBytes": 65536, "seed": 42, "warmupRows": [4096, 4096],
              "order": list(itertools.permutations(METHODS)), "sizes": {}}
    with tempfile.TemporaryDirectory(dir=ROOT / "target", prefix="io-") as tmp:
        classes = Path(tmp) / "classes"
        subprocess.run(["javac", "--release", "17", "-encoding", "UTF-8", "-d", str(classes),
                        str(ROOT / "file-lab/RateFileBenchmark.java")], check=True)
        for count in SIZES:
            runs = {method: [] for method in METHODS}
            identity = None
            for number, order in enumerate(report["order"]):
                for method in order:
                    with tempfile.TemporaryDirectory(dir=tmp) as work:
                        sample, fingerprint, binary = measure(classes, method, count, Path(work) / "run")
                    if identity is None:
                        identity = fingerprint
                    elif fingerprint != identity:
                        raise ValueError(f"Mismatched contents or read order: {method}, {number}, {count}")
                    runs[method].append(sample)
            report["sizes"][count] = {"data": identity, "runs": runs,
                                      "medians": {m: summarize(runs[m]) for m in METHODS}}
            print(f"{count:,} records: all 18 files and both read checksums match", flush=True)
        archive = Path(tmp) / "rates.zip"
        with zipfile.ZipFile(archive, "w") as z:
            z.writestr(zipfile.ZipInfo("rates-100000.bin"), binary, compress_type=zipfile.ZIP_DEFLATED)
        archive.replace(OUT / "rates.zip")
        (OUT / "measurements.json").write_text(json.dumps(report, indent=2) + "\n", encoding="utf-8")


if __name__ == "__main__":
    main()
