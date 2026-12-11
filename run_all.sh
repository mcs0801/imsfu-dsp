#!/bin/bash
# Runs IMSFU and PSI* on each dataset with the batch schedule used in the paper.
# Expects the SPMF files in data/ and writes one TSV per dataset to results/.
cd "$(dirname "$0")"
mkdir -p results
J="java -Xmx4g -jar imsfu.jar bench"

$J data/ecommerce.txt 4975,6975,8975,10975,12974,14975          --out results/ecommerce.tsv
$J data/foodmart.txt  1641,2141,2641,3141,3641,4141             --out results/foodmart.tsv
$J data/fruithut.txt  31970,61970,91970,121970,151970,181970    --out results/fruithut.tsv
$J data/mushroom.txt  1624,2924,4224,5524,6824,8124             --out results/mushroom.tsv
$J data/retail.txt    14662,29362,44062,58762,73462,88162       --out results/retail.tsv
$J data/kosarak.txt   134981,269962,404943,539924,674905,809886 --out results/kosarak.tsv
