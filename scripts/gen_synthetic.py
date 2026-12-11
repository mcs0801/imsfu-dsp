#!/usr/bin/env python3
"""Writes a synthetic utility database in SPMF format (items:TU:utilities).

Usage: gen_synthetic.py OUT N [items=10000] [avg_len=8] [zipf=1.1] [seed=7]
"""
import sys
import numpy as np

out, n = sys.argv[1], int(sys.argv[2])
m = int(sys.argv[3]) if len(sys.argv) > 3 else 10000
L = float(sys.argv[4]) if len(sys.argv) > 4 else 8
s = float(sys.argv[5]) if len(sys.argv) > 5 else 1.1
seed = int(sys.argv[6]) if len(sys.argv) > 6 else 7

rng = np.random.default_rng(seed)
p = 1.0 / np.arange(1, m + 1) ** s
p /= p.sum()
cdf = np.cumsum(p)
profit = np.clip(np.round(rng.lognormal(np.log(5), 1.0, m)), 1, 100).astype(int)

with open(out, "w") as f:
    done = 0
    while done < n:
        k = min(100000, n - done)
        lens = np.minimum(1 + rng.poisson(L - 1, k), 40)
        draws = np.searchsorted(cdf, rng.random(int(lens.sum() * 1.6) + 100))
        qs = rng.integers(1, 6, len(draws))
        pos = 0
        lines = []
        for ln in lens:
            seen = {}
            while len(seen) < ln:
                if pos >= len(draws):
                    draws = np.searchsorted(cdf, rng.random(10000))
                    qs = rng.integers(1, 6, 10000)
                    pos = 0
                item = int(draws[pos]) + 1
                if item not in seen:
                    seen[item] = int(qs[pos]) * int(profit[item - 1])
                pos += 1
            items = sorted(seen)
            utils = [seen[i] for i in items]
            lines.append(" ".join(map(str, items)) + ":" + str(sum(utils)) + ":" + " ".join(map(str, utils)))
        f.write("\n".join(lines) + "\n")
        done += k
