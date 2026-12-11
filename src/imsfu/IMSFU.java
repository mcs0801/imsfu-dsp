package imsfu;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

// Incremental miner over a delta-segmented partition store.
public final class IMSFU implements AutoCloseable {

    public boolean skipUntouched = true;
    public boolean restrict = true;
    public boolean warmStart = true;
    public int compactAfter = 0;
    public int gridB = 10;
    public int gridC = 10;
    public long budgetEntries = 16_000_000L;

    private final File dir;
    private ItemOrder order;
    private final List<Segment> segs = new ArrayList<>();
    private int segCounter = 0;
    private int[] pSup = new int[0];
    private long[] pU = new long[0];
    private long[] pPtwu = new long[0];
    private List<Pattern> sfuis = new ArrayList<>();
    private final long[] bytesRead = {0};
    private final long[] bytesWritten = {0};

    public IMSFU(File dir) {
        this.dir = dir;
        dir.mkdirs();
    }

    public ItemOrder order() {
        return order;
    }

    public List<Pattern> sfuis() {
        return sfuis;
    }

    // Builds the base segment from the first n transactions and mines it.
    public List<Pattern> init(String path, int n, Stats stats) throws IOException {
        stats.start();
        long r0 = bytesRead[0];
        long w0 = bytesWritten[0];
        IntMap twu = new IntMap();
        TxnFile.scan(path, 0, n, t -> {
            long tu = 0;
            for (int u : t.utils) {
                tu += u;
            }
            for (int id : t.ids) {
                twu.add(id, tu);
            }
        });
        order = ItemOrder.fromTwu(twu);
        File f = newSegFile("base");
        SegmentBuilder.build(c -> TxnFile.scan(path, 0, n, t -> SegmentBuilder.rank(t, order, c)),
                order.size(), f, dir, budgetEntries, bytesWritten);
        Segment base = new Segment(f, bytesRead);
        segs.add(base);
        addSummary(base);
        stats.partitionSec = (System.nanoTime() - stats.tStart) / 1e9;

        Staircase st = new Staircase();
        seedSingletons(st);
        List<Pattern> cands = new ArrayList<>();
        PSIStar psi = new PSIStar(dir);
        psi.gridB = gridB;
        psi.gridC = gridC;
        int[] parts = new int[base.numPartitions];
        for (int p = 0; p < parts.length; p++) {
            parts[p] = p;
        }
        psi.mineStatic(base, parts, st, stats, cands);
        sfuis = Skyline.filter(cands);
        finishStats(stats, r0, w0);
        return sfuis;
    }

    public List<Pattern> addBatch(String path, int from, int to, Stats stats) throws IOException {
        stats.start();
        long r0 = bytesRead[0];
        long w0 = bytesWritten[0];

        // The new batch gets its own delta segment; older segments are not rewritten.
        File f = newSegFile("delta");
        SegmentBuilder.build(c -> TxnFile.scan(path, from, to, t -> SegmentBuilder.rank(t, order, c)),
                order.size(), f, dir, budgetEntries, bytesWritten);
        Segment delta = new Segment(f, bytesRead);
        segs.add(delta);
        addSummary(delta);
        stats.partitionSec = (System.nanoTime() - stats.tStart) / 1e9;
        stats.sampleMem();

        boolean[] touched = new boolean[order.size()];
        for (int p = 0; p < delta.numPartitions; p++) {
            touched[delta.prefix[p]] = true;
        }
        Map<Integer, Segment.Dir> deltaDirs = new HashMap<>();

        // Prior SFUIs in touched partitions are re-evaluated from the delta only.
        Map<Pattern.Key, Pattern> cands = new LinkedHashMap<>();
        for (Pattern x : sfuis) {
            int pi = x.partition();
            if (pi < touched.length && touched[pi]) {
                addDeltaValue(x, delta, deltaDirs);
                stats.reEvaluated++;
            }
            cands.put(x.key(), x);
        }

        Staircase st = new Staircase();
        seedSingletons(st);
        if (warmStart) {
            for (Pattern x : sfuis) {
                st.update(x.sup, x.util, x);
            }
        }

        int m = order.size();
        // Untouched partitions cannot produce new SFUIs, so they are skipped.
        List<Integer> todo = new ArrayList<>();
        for (int r = 0; r < m; r++) {
            if (pSup[r] == 0) {
                continue;
            }
            if (touched[r]) {
                todo.add(r);
            } else if (!skipUntouched) {
                todo.add(r);
            } else {
                stats.partitionsSkippedUntouched++;
            }
        }
        stats.partitionsTotal = m - countAbsent();
        int[] sup = new int[todo.size()];
        long[] ptwu = new long[todo.size()];
        for (int k = 0; k < sup.length; k++) {
            sup[k] = pSup[todo.get(k)];
            ptwu[k] = pPtwu[todo.get(k)];
        }
        PartitionMiner miner = new PartitionMiner();
        List<Pattern> mined = new ArrayList<>();
        // Cells are visited in anti-diagonal order so the staircase grows quickly.
        for (Grid.Cell cell : Grid.adOrder(sup, ptwu, gridB, gridC)) {
            if (cell.maxPtwu < st.mutil(cell.maxSup)) {
                stats.partitionsSkippedPtwu += cell.members.length;
                continue;
            }
            for (int k : cell.members) {
                int r = todo.get(k);
                if (pPtwu[r] < st.mutil(pSup[r])) {
                    stats.partitionsSkippedPtwu++;
                    continue;
                }
                boolean restr = restrict && touched[r];
                minePartition(r, restr, delta, deltaDirs, st, miner, stats, mined);
                stats.partitionsMined++;
            }
        }
        for (Pattern p : mined) {
            Pattern prev = cands.putIfAbsent(p.key(), p);
            if (prev != null && (prev.sup != p.sup || prev.util != p.util)) {
                throw new IllegalStateException("inconsistent values for a prior SFUI: delta re-evaluation bug");
            }
        }
        List<Pattern> result = Skyline.filter(cands.values());
        sfuis = new ArrayList<>();
        for (Pattern p : result) {
            sfuis.add(new Pattern(p.ranks, p.sup, p.util));
        }

        // Merge the base and all deltas once enough deltas have accumulated.
        if (compactAfter > 0 && segs.size() - 1 >= compactAfter) {
            long t0 = System.nanoTime();
            compact();
            stats.partitionSec += (System.nanoTime() - t0) / 1e9;
            stats.compacted = true;
        }
        finishStats(stats, r0, w0);
        return sfuis;
    }

    private void minePartition(int r, boolean restr, Segment delta, Map<Integer, Segment.Dir> deltaDirs,
                               Staircase st, PartitionMiner miner, Stats stats, List<Pattern> out) throws IOException {
        List<PartitionMiner.SegPart> parts = new ArrayList<>();
        for (int s = 0; s < segs.size(); s++) {
            Segment seg = segs.get(s);
            int p = seg.partitionOf(r);
            if (p < 0) {
                continue;
            }
            Segment.Dir d = seg == delta ? deltaDir(delta, r, deltaDirs) : seg.readDir(p);
            parts.add(new PartitionMiner.SegPart(seg, p, d, seg == delta));
        }

        Map<Integer, long[]> agg = new HashMap<>();
        for (PartitionMiner.SegPart sp : parts) {
            for (int j = 0; j < sp.dir.ranks.length; j++) {
                long[] a = agg.computeIfAbsent(sp.dir.ranks[j], x -> new long[2]);
                a[0] += sp.dir.sup[j];
                a[1] += sp.dir.ptwu[j];
            }
        }
        Segment.Dir active = restr ? deltaDir(delta, r, deltaDirs) : null;
        int[] keep = new int[agg.size()];
        int nk = 0;
        for (Map.Entry<Integer, long[]> e : agg.entrySet()) {
            int j = e.getKey();
            if (j == r) {
                keep[nk++] = j;
                continue;
            }
            if (active != null && active.find(j) < 0) {
                stats.itemsPrunedHeader++;
                continue;
            }
            if (e.getValue()[1] < st.mutil((int) e.getValue()[0])) {
                stats.itemsPrunedHeader++;
                continue;
            }
            keep[nk++] = j;
        }
        keep = Arrays.copyOf(keep, nk);
        Arrays.sort(keep);
        miner.load(parts, keep);
        stats.sampleMem();
        miner.mine(st, restr, stats, out::add);
    }

    private Segment.Dir deltaDir(Segment delta, int r, Map<Integer, Segment.Dir> cache) throws IOException {
        Segment.Dir d = cache.get(r);
        if (d == null) {
            d = delta.readDir(delta.partitionOf(r));
            cache.put(r, d);
        }
        return d;
    }

    // Adds the support and utility that an itemset gets from the new batch.
    private void addDeltaValue(Pattern x, Segment delta, Map<Integer, Segment.Dir> cache) throws IOException {
        int r = x.partition();
        Segment.Dir d = deltaDir(delta, r, cache);
        int[] ks = new int[x.ranks.length];
        for (int k = 0; k < x.ranks.length; k++) {
            ks[k] = d.find(x.ranks[k]);
            if (ks[k] < 0) {
                return;
            }
        }
        int p = delta.partitionOf(r);
        int ns = delta.nSub[p];
        int[] cnt = new int[ns];
        long[] u = new long[ns];
        for (int k = 0; k < ks.length; k++) {
            int s = d.sup[ks[k]];
            int[] t = new int[s];
            int[] uu = new int[s];
            delta.readColumn(d, ks[k], 0, t, uu, 0);
            for (int e = 0; e < s; e++) {
                cnt[t[e]]++;
                u[t[e]] += uu[e];
            }
        }
        for (int t = 0; t < ns; t++) {
            if (cnt[t] == ks.length) {
                x.sup++;
                x.util += u[t];
            }
        }
    }

    private void seedSingletons(Staircase st) {
        for (int r = 0; r < pSup.length; r++) {
            if (pSup[r] > 0) {
                st.update(pSup[r], pU[r], null);
            }
        }
    }

    private void addSummary(Segment seg) {
        int m = order.size();
        if (pSup.length < m) {
            pSup = Arrays.copyOf(pSup, m);
            pU = Arrays.copyOf(pU, m);
            pPtwu = Arrays.copyOf(pPtwu, m);
        }
        for (int p = 0; p < seg.numPartitions; p++) {
            int r = seg.prefix[p];
            pSup[r] += seg.nSub[p];
            pU[r] += seg.uPrefix[p];
            pPtwu[r] += seg.ptwuPrefix[p];
        }
    }

    private int countAbsent() {
        int a = 0;
        for (int s : pSup) {
            if (s == 0) {
                a++;
            }
        }
        return a + Math.max(0, order.size() - pSup.length);
    }

    public void compact() throws IOException {
        File f = newSegFile("base");
        int m = order.size();
        try (Segment.Writer w = new Segment.Writer(f, bytesWritten)) {
            for (int r = 0; r < m; r++) {
                List<PartitionMiner.SegPart> parts = new ArrayList<>();
                for (Segment seg : segs) {
                    int p = seg.partitionOf(r);
                    if (p >= 0) {
                        parts.add(new PartitionMiner.SegPart(seg, p, seg.readDir(p), false));
                    }
                }
                if (!parts.isEmpty()) {
                    w.writeMerged(r, parts);
                }
            }
        }
        for (Segment s : segs) {
            s.close();
            s.file.delete();
        }
        segs.clear();
        segs.add(new Segment(f, bytesRead));
    }

    private File newSegFile(String kind) {
        return new File(dir, String.format("%s_%04d.seg", kind, segCounter++));
    }

    private void finishStats(Stats stats, long r0, long w0) {
        stats.bytesRead = bytesRead[0] - r0;
        stats.bytesWritten = bytesWritten[0] - w0;
        stats.patterns = sfuis.size();
        stats.finish();
    }

    public long diskBytes() {
        long b = 0;
        for (Segment s : segs) {
            b += s.file.length();
        }
        return b;
    }

    public int numSegments() {
        return segs.size();
    }

    @Override
    public void close() throws IOException {
        for (Segment s : segs) {
            s.close();
            s.file.delete();
        }
        segs.clear();
    }
}
