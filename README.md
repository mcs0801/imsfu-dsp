# IMSFU

IMSFU mines skyline frequent-utility itemsets (SFUIs) from a utility database that grows in batches. After each batch it returns the same result as a full re-mine, but it only reads the parts of the data that changed. The repository also contains PSI*, the static miner that IMSFU is built on and compared against.

## Layout

```
src/imsfu/     Java sources, no external libraries
scripts/       synthetic data generator and experiment scripts (Python 3)
data/          put the utility databases here (not included)
build.sh       compiles src/ into imsfu.jar
run_all.sh     runs the benchmark on each dataset with the batch schedule from the paper
```

## Requirements

* JDK 11 or newer
* Python 3. The synthetic generator needs numpy (`pip install numpy`). The other scripts use only the standard library.

## Build and check

```
./build.sh
java -jar imsfu.jar verify
```

`verify` runs the running example from the PSI* paper, then 300 random databases with up to five batches each. Every result is compared with a brute-force enumeration. A passing run ends with a line reporting 894 checks.

## Datasets

The datasets come from the SPMF utility database collection:
https://www.philippe-fournier-viger.com/spmf/index.php?link=datasets.php

Download them and save them in `data/` under these names:

* `mushroom.txt`
* `retail.txt`
* `fruithut.txt`
* `kosarak.txt`
* `chainstore.txt`
* `chicago-crimes.txt`
* `foodmart.txt`
* `ecommerce.txt`

The synthetic database is made with the generator:

```
python3 scripts/gen_synthetic.py data/synth10m.txt 10000000
```

The generator writes SPMF format (`items:TU:utilities`). It takes optional arguments in this order: number of items (10000), average length (8), Zipf exponent (1.1), and seed (7).

## Running

The `psi` command runs static PSI* on the first n transactions:

```
java -Xmx4g -jar imsfu.jar psi data/mushroom.txt 8124
```

The `imsfu` command runs IMSFU. The sizes are prefix lengths. The first size is the base database, and each later size adds the transactions between the previous size and that one:

```
java -Xmx4g -jar imsfu.jar imsfu data/mushroom.txt 1624,2924,4224
```

The `bench` command does the same as `imsfu`, and also re-runs PSI* from scratch on each prefix to check that the results match:

```
java -Xmx4g -jar imsfu.jar bench data/mushroom.txt 1624,2924,4224
```

Options for `imsfu` and `bench`:

* `--compact K`: merge the base and the deltas after every K batches (default 0, which means never)
* `--budget N`: memory budget for partitioning, in entries (default 16000000)
* `--work DIR`: directory for the segment files (default `imsfu_work`)
* `--out FILE`: results file (default `Exp_IMSFU_<dataset>.tsv`)
* `--dump DIR`: write the SFUIs of every step to `DIR/imsfu_<dataset>_<step>.pat`
* `--no-skip`, `--no-restrict`, `--no-warm`: switch off one IMSFU component, for the ablation

The `psi` command writes its SFUIs to `Patterns_PSI.txt` unless a file name is given as the fourth argument.

## Output

`imsfu` and `bench` write a tab-separated file with one row per step and algorithm. The columns are:

```
dataset step size algorithm runtime_s partition_s mining_s peak_MB candidates expansions patterns
part_total part_mined part_skip_untouched part_skip_ptwu items_pruned_header reevaluated
MB_read MB_written compacted disk_MB segments equal
```

`equal` is `yes` when the IMSFU result after a step is identical to the PSI* result on the same prefix. `bench` fills it in for IMSFU and PSI* rows. `imsfu` leaves it as `-`.

## Experiment scripts

Benchmark on the six SPMF datasets with the batch schedules from the paper:

```
./run_all.sh
```

Ablation of the three IMSFU components. The arguments are the data directory, the jar, the output directory, a comma-separated list of datasets, and the number of repetitions. Add `-small` after `kosarak` or `chainstore` for the small-batch schedule:

```
python3 scripts/ablation.py data imsfu.jar results/ablation mushroom,retail,fruithut,kosarak,chainstore,chicago-crimes 5
```

Runs under fixed heap sizes. The arguments are the data directory, the jar, the output directory, the heap sizes, the datasets, and the algorithms. Each run ends as `OK`, `OOM`, `TIMEOUT` or `ERR`:

```
python3 scripts/capped_heap.py data imsfu.jar results/capped 256m,512m,1g kosarak,chainstore,chicago-crimes,synth10m "IMSFU,PSI*"
```

## PSI* reimplementation

The authors' PSI* code was not available, so PSI* was written from the paper. Where the paper leaves a detail open, these are the choices made. IMSFU uses the same choices, so neither method gets an advantage from them.

* **Item order.** Ascending TWU, with ties broken by item id. IMSFU fixes the order at the first batch and appends new items at the end.
* **M-list.** A red-black tree (`TreeMap`) instead of a skip list. It answers the same query, the largest utility among itemsets whose support is at least a given value.
* **Initial M-list.** All 1-itemsets are added first. Their values come from the partition index, so this costs nothing.
* **Search.** Depth-first inside each partition. Counts are gathered in one pass over the projected sub-transactions.
* **Grid.** A 10 by 10 grid built from the data: equal-count stripes on support, then equal-count cells on utility. Cells are visited in anti-diagonal order, starting from the top right.
* **Grid pruning.** A cell is skipped when its largest ptwu is below the M-list value at its largest support.
* **Partition directory.** Each partition stores the support and ptwu of every item. Items are pruned from this directory before any column is read.
* **Storage.** Each item is a column of (tid gap, utility) pairs in LEB128 varints. Each file ends with a directory and an index.
* **Out-of-core partitioning.** Transactions are first spooled to a file, then grouped into buckets that fit `--budget`.
* **Final filter.** An exact dominance check over all candidates. Itemsets with identical support and utility are all kept.

## Reference

PSI* is described in *Efficient Skyline Frequent-Utility Itemset Mining Algorithm on Massive Data*, IEEE Transactions on Knowledge and Data Engineering, 36(7), 2024.

The datasets are not included here. Each one is licensed by SPMF, so get them from the SPMF page.

## Citation

If you use this code, please cite the IMSFU paper. The citation details are in `CITATION.cff`, and GitHub shows them under "Cite this repository".

## License

MIT. See `LICENSE`.
