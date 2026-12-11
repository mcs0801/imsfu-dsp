package imsfu;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

// Static PSI* (IEEE TKDE 2024), reimplemented from the paper.
// Choices where the paper is open are listed in the README.
public final class PSIStar {
    public int gridB = 10;
    public int gridC = 10;
    public long budgetEntries = 16_000_000L;
    public File workDir;

    public PSIStar(File workDir) {
        this.workDir = workDir;
    }

    public List<Pattern> run(String path, int n, Stats stats, ItemOrder[] orderOut) throws IOException {
        stats.start();
        long[] bytesRead = {0};
        long[] bytesWritten = {0};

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
        ItemOrder order = ItemOrder.fromTwu(twu);
        if (orderOut != null) {
            orderOut[0] = order;
        }
        File segFile = new File(workDir, "psi_base.seg");
        SegmentBuilder.build(c -> TxnFile.scan(path, 0, n, t -> SegmentBuilder.rank(t, order, c)),
                order.size(), segFile, workDir, budgetEntries, bytesWritten);
        stats.partitionSec = (System.nanoTime() - stats.tStart) / 1e9;
        stats.sampleMem();

        List<Pattern> cands = new ArrayList<>();
        try (Segment seg = new Segment(segFile, bytesRead)) {
            Staircase st = new Staircase();
            for (int p = 0; p < seg.numPartitions; p++) {
                st.update(seg.nSub[p], seg.uPrefix[p], new Pattern(new int[]{seg.prefix[p]}, seg.nSub[p], seg.uPrefix[p]));
            }
            int[] parts = new int[seg.numPartitions];
            for (int p = 0; p < parts.length; p++) {
                parts[p] = p;
            }
            mineStatic(seg, parts, st, stats, cands);
        }
        List<Pattern> result = Skyline.filter(cands);
        segFile.delete();
        stats.bytesRead = bytesRead[0];
        stats.bytesWritten = bytesWritten[0];
        stats.patterns = result.size();
        stats.finish();
        return result;
    }

    void mineStatic(Segment seg, int[] parts, Staircase st, Stats stats, List<Pattern> cands) throws IOException {
        stats.partitionsTotal += parts.length;
        int[] sup = new int[parts.length];
        long[] ptwu = new long[parts.length];
        for (int k = 0; k < parts.length; k++) {
            sup[k] = seg.nSub[parts[k]];
            ptwu[k] = seg.ptwuPrefix[parts[k]];
        }
        PartitionMiner miner = new PartitionMiner();
        for (Grid.Cell cell : Grid.adOrder(sup, ptwu, gridB, gridC)) {
            if (cell.maxPtwu < st.mutil(cell.maxSup)) {
                stats.partitionsSkippedPtwu += cell.members.length;
                continue;
            }
            for (int k : cell.members) {
                int p = parts[k];
                if (seg.ptwuPrefix[p] < st.mutil(seg.nSub[p])) {
                    stats.partitionsSkippedPtwu++;
                    continue;
                }
                Segment.Dir d = seg.readDir(p);
                int[] keep = new int[d.ranks.length];
                int nk = 0;
                for (int j = 0; j < d.ranks.length; j++) {
                    if (j == 0 || d.ptwu[j] >= st.mutil(d.sup[j])) {
                        keep[nk++] = d.ranks[j];
                    } else {
                        stats.itemsPrunedHeader++;
                    }
                }
                List<PartitionMiner.SegPart> sp = new ArrayList<>(1);
                sp.add(new PartitionMiner.SegPart(seg, p, d, false));
                miner.load(sp, Arrays.copyOf(keep, nk));
                stats.sampleMem();
                miner.mine(st, false, stats, cands::add);
                stats.partitionsMined++;
            }
        }
    }
}
