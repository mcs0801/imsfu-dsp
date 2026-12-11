#!/usr/bin/env python3
"""Runs IMSFU and static PSI* under fixed JVM heap caps and records status and time.

Usage: capped_heap.py DATA_DIR JAR OUT_DIR HEAPS DATASETS ALGS
  HEAPS     e.g. 256m,512m,1g
  DATASETS  e.g. kosarak,chainstore,chicago-crimes,synth10m
  ALGS      e.g. IMSFU,PSI*
Status is OK, OOM, TIMEOUT or ERR. Time is the sum of the five batches (PSI* re-runs count too).
"""
import csv
import os
import subprocess
import sys
import time

data_dir, jar, out_dir = sys.argv[1], sys.argv[2], sys.argv[3]
heaps, datasets, algs = sys.argv[4].split(","), sys.argv[5].split(","), sys.argv[6].split(",")
TIMEOUT = 1800

PLAN = {"kosarak": (134981, 134981), "chainstore": (185492, 185491),
        "chicago-crimes": (443718, 443718), "synth10m": (1666667, 1666666)}


def sizes(ds):
    base, step = PLAN[ds]
    return [base + k * step for k in range(6)]


def run(cmd, cwd):
    t0 = time.time()
    p = subprocess.Popen(cmd, cwd=cwd, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True)
    peak = 0
    while p.poll() is None:
        try:
            with open("/proc/%d/status" % p.pid) as f:
                for line in f:
                    if line.startswith("VmHWM"):
                        peak = max(peak, int(line.split()[1]))
        except OSError:
            pass
        time.sleep(0.05)
        if time.time() - t0 > TIMEOUT:
            p.kill()
            p.wait()
            return "TIMEOUT", "", peak / 1024.0
    out = p.stdout.read()
    if "OutOfMemoryError" in out:
        return "OOM", out, peak / 1024.0
    if p.returncode != 0:
        return "ERR", out, peak / 1024.0
    return "OK", out, peak / 1024.0


os.makedirs(out_dir, exist_ok=True)
path = os.path.join(out_dir, "capped_heap.csv")
new = not os.path.exists(path)
fh = open(path, "a", newline="")
w = csv.writer(fh)
if new:
    w.writerow(["heap", "dataset", "algorithm", "status", "failed_at_step", "total_time_s", "peak_rss_MB"])

for heap in heaps:
    for ds in datasets:
        db = os.path.join(data_dir, ds + ".txt")
        work = os.path.join(out_dir, "%s_%s" % (heap, ds))
        os.makedirs(work, exist_ok=True)
        for alg in algs:
            status, failed, total, peak = "OK", "", 0.0, 0.0
            if alg == "IMSFU":
                status, out, peak = run(["java", "-Xmx" + heap, "-jar", jar, "imsfu", db,
                                         ",".join(map(str, sizes(ds))), "--out", "im.tsv",
                                         "--work", "imw"], work)
                if status == "OK":
                    with open(os.path.join(work, "im.tsv")) as f:
                        rows = list(csv.DictReader(f, delimiter="\t"))
                    total = sum(float(r["runtime_s"]) for r in rows[1:])
                subprocess.run(["rm", "-rf", os.path.join(work, "imw")])
            else:
                for k, n in enumerate(sizes(ds)):
                    s1, out, p1 = run(["java", "-Xmx" + heap, "-jar", jar, "psi", db, str(n),
                                       os.path.join(work, "psi.pat"), "--work",
                                       os.path.join(work, "psiw")], work)
                    peak = max(peak, p1)
                    if s1 != "OK":
                        status, failed = s1, k
                        break
                    if k == 0:
                        continue
                    total += float(out.strip().splitlines()[-1].split("\t")[0])
                subprocess.run(["rm", "-rf", os.path.join(work, "psiw")])
            w.writerow([heap, ds, alg, status, failed,
                        ("%.2f" % total) if status == "OK" else "", "%.0f" % peak])
            fh.flush()
            print(heap, ds, alg, status, failed, flush=True)
