package imsfu;

import java.io.File;
import java.io.IOException;
import java.io.PrintWriter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;

// Command line entry point.
public final class Main {
    public static void main(String[] args) throws Exception {
        if (args.length == 0) {
            System.out.println("usage: verify | psi <db> <n> | imsfu <db> <sizes> | bench <db> <sizes> [options]");
            return;
        }

        Throwable[] err = {null};
        Thread t = new Thread(null, () -> {
            try {
                dispatch(args);
            } catch (Throwable e) {
                err[0] = e;
            }
        }, "imsfu", 1L << 30);
        t.start();
        t.join();
        if (err[0] != null) {
            if (err[0] instanceof Exception) {
                throw (Exception) err[0];
            }
            throw new RuntimeException(err[0]);
        }
    }

    static void dispatch(String[] a) throws IOException {
        Opts o = new Opts(a);
        switch (a[0]) {
            case "verify":
                verify();
                break;
            case "psi": {
                Stats s = new Stats();
                ItemOrder[] ord = new ItemOrder[1];
                PSIStar psi = new PSIStar(o.work);
                psi.budgetEntries = o.budget;
                List<Pattern> r = psi.run(a[1], Integer.parseInt(a[2]), s, ord);
                System.out.println(s.header());
                System.out.println(s.row());
                writePatterns(a.length > 3 && !a[3].startsWith("--") ? a[3] : "Patterns_PSI.txt", r, ord[0]);
                break;
            }
            case "imsfu":
                run(a[1], parseSizes(a[2]), o, false);
                break;
            case "bench":
                run(a[1], parseSizes(a[2]), o, true);
                break;
            default:
                throw new IllegalArgumentException("unknown command " + a[0]);
        }
    }

    static final class Opts {
        int compact = 0;
        boolean skip = true;
        boolean restrict = true;
        boolean warm = true;
        long budget = 16_000_000L;
        File work = new File("imsfu_work");
        String out = null;
        String dump = null;

        Opts(String[] a) {
            for (int i = 1; i < a.length; i++) {
                switch (a[i]) {
                    case "--compact": compact = Integer.parseInt(a[++i]); break;
                    case "--no-skip": skip = false; break;
                    case "--no-restrict": restrict = false; break;
                    case "--no-warm": warm = false; break;
                    case "--budget": budget = Long.parseLong(a[++i]); break;
                    case "--work": work = new File(a[++i]); break;
                    case "--out": out = a[++i]; break;
                    case "--dump": dump = a[++i]; break;
                    default: break;
                }
            }
            work.mkdirs();
        }
    }

    static int[] parseSizes(String s) {
        return Arrays.stream(s.split(",")).mapToInt(Integer::parseInt).toArray();
    }

    static void run(String db, int[] sizes, Opts o, boolean compare) throws IOException {
        String name = new File(db).getName();
        String outFile = o.out != null ? o.out : "Exp_IMSFU_" + name.replace(".txt", "") + ".tsv";
        File imsfuDir = new File(o.work, "imsfu_" + name);
        File psiDir = new File(o.work, "psi_" + name);
        psiDir.mkdirs();
        Stats proto = new Stats();
        try (PrintWriter w = new PrintWriter(outFile); IMSFU im = new IMSFU(imsfuDir)) {
            im.compactAfter = o.compact;
            im.skipUntouched = o.skip;
            im.restrict = o.restrict;
            im.warmStart = o.warm;
            im.budgetEntries = o.budget;
            if (compare) {
                warmUp(db, sizes, o);
            }
            String hdr = "dataset\tstep\tsize\talgorithm\t" + proto.header() + "\tdisk_MB\tsegments\tequal";
            w.println(hdr);
            System.out.println(hdr);
            for (int k = 0; k < sizes.length; k++) {
                System.gc();
                Stats s = new Stats();
                List<Pattern> r = k == 0 ? im.init(db, sizes[0], s) : im.addBatch(db, sizes[k - 1], sizes[k], s);
                String eq = "";
                List<String> mine = BruteForce.canonical(r, im.order());
                String rowI = name + "\t" + k + "\t" + sizes[k] + "\tIMSFU\t" + s.row() + "\t"
                        + String.format(java.util.Locale.ROOT, "%.2f", im.diskBytes() / 1e6) + "\t" + im.numSegments();
                if (compare) {
                    System.gc();
                    Stats ps = new Stats();
                    ItemOrder[] ord = new ItemOrder[1];
                    PSIStar psi = new PSIStar(psiDir);
                    psi.budgetEntries = o.budget;
                    List<Pattern> pr = psi.run(db, sizes[k], ps, ord);
                    boolean same = mine.equals(BruteForce.canonical(pr, ord[0]));
                    eq = same ? "yes" : "NO";
                    String rowP = name + "\t" + k + "\t" + sizes[k] + "\tPSI*\t" + ps.row() + "\t-\t1\t" + eq;
                    w.println(rowI + "\t" + eq);
                    w.println(rowP);
                    System.out.println(rowI + "\t" + eq);
                    System.out.println(rowP);
                    if (!same) {
                        writeLines("MISMATCH_IMSFU_" + name + "_" + k + ".txt", mine);
                        writeLines("MISMATCH_PSI_" + name + "_" + k + ".txt", BruteForce.canonical(pr, ord[0]));
                    }
                } else {
                    w.println(rowI + "\t-");
                    System.out.println(rowI);
                }
                w.flush();
                if (k == sizes.length - 1) {
                    writeLines("Patterns_IMSFU_" + name, mine);
                }
                if (o.dump != null) {
                    new File(o.dump).mkdirs();
                    writeLines(o.dump + "/imsfu_" + name.replace(".txt", "") + "_" + k + ".pat", mine);
                }
            }
        }
    }

    static void warmUp(String db, int[] sizes, Opts o) throws IOException {
        File wd = new File(o.work, "warmup");
        for (int rep = 0; rep < 2; rep++) {
            try (IMSFU im = new IMSFU(new File(wd, "im"))) {
                im.init(db, sizes[0], new Stats());
                if (sizes.length > 1) {
                    im.addBatch(db, sizes[0], sizes[1], new Stats());
                }
            }
            new PSIStar(wd).run(db, sizes[0], new Stats(), new ItemOrder[1]);
        }
    }

    static void writePatterns(String file, List<Pattern> ps, ItemOrder order) throws IOException {
        writeLines(file, BruteForce.canonical(ps, order));
    }

    static void writeLines(String file, List<String> lines) throws IOException {
        try (PrintWriter w = new PrintWriter(file)) {
            for (String l : lines) {
                w.println(l);
            }
        }
    }

    // Running example plus randomized checks against brute force.
    static void verify() throws IOException {
        File work = new File("imsfu_verify");
        work.mkdirs();

        String ex = new File(work, "running_example.txt").getPath();
        try (PrintWriter w = new PrintWriter(ex)) {
            w.println("2 5 7:22:9 5 8");
            w.println("5 7:26:10 16");
            w.println("1 4:16:10 6");
            w.println("1 2 3 5 6 7:61:10 3 33 5 2 8");
            w.println("4:2:2");
            w.println("1 2 5 6:29:10 12 5 2");
            w.println("5:10:10");
            w.println("2 5 6:23:12 10 1");
            w.println("1 7:29:5 24");
            w.println("1:20:20");
        }
        Stats s = new Stats();
        ItemOrder[] ord = new ItemOrder[1];
        List<String> got = BruteForce.canonical(new PSIStar(work).run(ex, 10, s, ord), ord[0]);
        List<String> bf = BruteForce.skyline(TxnFile.load(ex, 0, 10));
        System.out.println("running example, PSI*  : " + got);
        System.out.println("running example, brute : " + bf);
        check(got.equals(bf) && got.equals(Arrays.asList("1 #5 #55", "2 5 #4 #61", "5 #6 #45")), "running example");

        Random rnd = new Random(42);
        int tests = 0;
        for (int it = 0; it < 300; it++) {
            int items = 3 + rnd.nextInt(10);
            int n = 5 + rnd.nextInt(60);
            int maxW = 1 + rnd.nextInt(Math.min(items, 8));
            boolean skewed = rnd.nextBoolean();
            List<TxnFile.Raw> db = new ArrayList<>();
            for (int t = 0; t < n; t++) {
                int wdt = 1 + rnd.nextInt(maxW);
                java.util.TreeSet<Integer> set = new java.util.TreeSet<>();
                while (set.size() < wdt) {
                    int id = skewed ? (int) Math.min(items, 1 + Math.abs(rnd.nextGaussian()) * items / 2.5) : 1 + rnd.nextInt(items);
                    set.add(Math.max(1, Math.min(items, id)));
                    if (set.size() >= items) {
                        break;
                    }
                }
                int[] ids = set.stream().mapToInt(Integer::intValue).toArray();
                int[] us = new int[ids.length];
                for (int k = 0; k < ids.length; k++) {
                    us[k] = 1 + rnd.nextInt(rnd.nextBoolean() ? 5 : 40);
                }
                db.add(new TxnFile.Raw(ids, us));
            }
            String f = new File(work, "rnd.txt").getPath();
            BruteForce.writeDb(f, db);

            int steps = 1 + rnd.nextInt(5);
            int[] sizes = new int[steps];
            for (int k = 0; k < steps; k++) {
                sizes[k] = Math.max(1, (int) ((long) n * (k + 1) / steps));
            }
            for (int k = 1; k < steps; k++) {
                if (sizes[k] <= sizes[k - 1]) {
                    sizes[k] = sizes[k - 1] + 1;
                }
            }
            if (sizes[steps - 1] > n) {
                continue;
            }
            int variant = it % 5;
            try (IMSFU im = new IMSFU(new File(work, "im"))) {
                im.compactAfter = 1 + rnd.nextInt(3);
                im.skipUntouched = variant != 1;
                im.restrict = variant != 2;
                im.warmStart = variant != 3;
                im.budgetEntries = variant == 4 ? 7 : 16_000_000L;
                for (int k = 0; k < steps; k++) {
                    Stats st = new Stats();
                    List<Pattern> r = k == 0 ? im.init(f, sizes[0], st) : im.addBatch(f, sizes[k - 1], sizes[k], st);
                    List<String> exp = BruteForce.skyline(db.subList(0, sizes[k]));
                    check(BruteForce.canonical(r, im.order()).equals(exp),
                            "IMSFU test " + it + " step " + k + " variant " + variant);
                    PSIStar psi = new PSIStar(work);
                    psi.budgetEntries = im.budgetEntries;
                    List<String> p = BruteForce.canonical(psi.run(f, sizes[k], new Stats(), ord), ord[0]);
                    check(p.equals(exp), "PSI* test " + it + " step " + k);
                    tests++;
                }
            }
        }
        System.out.println("randomized checks passed: " + tests + " (PSI* and IMSFU, each equal to brute force)");
    }

    static void check(boolean ok, String what) {
        if (!ok) {
            throw new IllegalStateException("VERIFICATION FAILED: " + what);
        }
    }
}
