#!/usr/bin/env python3
"""IMSFU ablation: full version against --no-skip, --no-restrict and --no-warm.

Usage: ablation.py DATA_DIR JAR OUT_DIR SCHEDULES [REPS=5]
SCHEDULES is a comma list of dataset names; add "-small" to a name for the small-batch schedule.
Every variant's skyline is compared with the full version at every step.
"""
import csv
import os
import subprocess
import sys

data_dir, jar, out_dir = sys.argv[1], sys.argv[2], sys.argv[3]
reps = int(sys.argv[5]) if len(sys.argv) > 5 else 5

PLAN = {"mushroom": (1624, 1300), "retail": (14662, 14700), "fruithut": (31970, 30000),
        "kosarak": (134981, 134981), "chainstore": (185492, 185491), "chicago-crimes": (443718, 443718)}
SMALL = {"kosarak": 404943, "chainstore": 556474}
VARIANTS = {"full": [], "no-skip": ["--no-skip"], "no-restrict": ["--no-restrict"], "no-warm": ["--no-warm"]}

jobs = []
for name in sys.argv[4].split(","):
    if name.endswith("-small"):
        base = name[:-6]
        b0 = SMALL[base]
        step = b0 // 100
        jobs.append((name, base, [b0 + k * step for k in range(6)]))
    else:
        b, step = PLAN[name]
        jobs.append((name, name, [b + k * step for k in range(6)]))

os.makedirs(out_dir, exist_ok=True)
path = os.path.join(out_dir, "ablation.csv")
new = not os.path.exists(path)
fh = open(path, "a", newline="")
w = csv.writer(fh)
if new:
    w.writerow(["schedule", "variant", "rep", "time_s", "candidates", "MB_read",
                "part_mined", "part_skip_untouched", "part_total", "equal_to_full"])

for name, base, sizes in jobs:
    db = os.path.join(data_dir, base + ".txt")
    for rep in range(1, reps + 1):
        ref = None
        for variant, opts in VARIANTS.items():
            d = os.path.join(out_dir, name, "r%d" % rep, variant)
            os.makedirs(d, exist_ok=True)
            cmd = ["java", "-Xmx4g", "-jar", jar, "imsfu", db, ",".join(map(str, sizes)),
                   "--out", "im.tsv", "--dump", "pat", "--work", "imw"] + opts
            r = subprocess.run(cmd, cwd=d, capture_output=True, text=True)
            if r.returncode != 0:
                print("FAILED", name, variant, rep, r.stdout[-500:], flush=True)
                continue
            rows = list(csv.DictReader(open(os.path.join(d, "im.tsv")), delimiter="\t"))[1:]
            pats = [sorted(open(os.path.join(d, "pat", "imsfu_%s_%d.pat" % (base, k))).read().split("\n"))
                    for k in range(6)]
            if variant == "full":
                ref = pats
            eq = "ref" if variant == "full" else ("yes" if pats == ref else "NO")

            def total(col):
                return sum(float(x[col]) for x in rows)

            w.writerow([name, variant, rep, "%.3f" % total("runtime_s"), int(total("candidates")),
                        "%.2f" % total("MB_read"), int(total("part_mined")),
                        int(total("part_skip_untouched")), rows[0]["part_total"], eq])
            fh.flush()
            subprocess.run(["rm", "-rf", os.path.join(d, "imw")])
        print(name, "rep", rep, "done", flush=True)
