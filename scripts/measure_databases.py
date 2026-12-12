#!/usr/bin/env python3
"""Run the two real databases in a disposable, uniquely named Compose project."""
import os
from pathlib import Path
import secrets
import subprocess

ROOT = Path(__file__).resolve().parents[1]
env = dict(os.environ, LAB_PASSWORD=secrets.token_hex(18))
compose = ["docker", "compose", "-p", "rates-lab-" + secrets.token_hex(5),
           "-f", "db-lab/compose.yml"]


def port(service, internal):
    address = subprocess.check_output(compose + ["port", service, str(internal)],
                                      cwd=ROOT, env=env, text=True).strip()
    host, number = address.rsplit(":", 1)
    if host != "127.0.0.1" or not number.isdigit():
        raise ValueError(f"Unexpected binding for {service}")
    return number


def main():
    try:
        subprocess.run(compose + ["up", "-d", "--wait", "--wait-timeout", "120"],
                       check=True, cwd=ROOT, env=env)
        env.update(LAB_PG_PORT=port("postgres", 5432), LAB_MONGO_PORT=port("mongo", 27017))
        subprocess.run(["mvn", "-B", "-ntp", "-Pdb-lab", "-Dtest=DatabaseComparisonIT", "test"],
                       check=True, cwd=ROOT, env=env)
    finally:
        subprocess.run(compose + ["down", "--volumes"], check=True, cwd=ROOT, env=env)


if __name__ == "__main__":
    main()
