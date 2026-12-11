package imsfu;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Arrays;

// Builds a segment without holding the whole partitioned database in memory.
public final class SegmentBuilder {

    public interface RankedConsumer {
        void accept(int[] ranks, int[] utils) throws IOException;
    }

    public interface RankedSource {
        void forEach(RankedConsumer c) throws IOException;
    }

    private SegmentBuilder() {
    }

    public static void rank(TxnFile.Raw t, ItemOrder order, RankedConsumer c) throws IOException {
        int n = t.ids.length;
        long[] packed = new long[n];
        for (int k = 0; k < n; k++) {
            packed[k] = ((long) order.rankOf(t.ids[k]) << 32) | (t.utils[k] & 0xFFFFFFFFL);
        }
        Arrays.sort(packed);
        int[] r = new int[n];
        int[] u = new int[n];
        for (int k = 0; k < n; k++) {
            r[k] = (int) (packed[k] >>> 32);
            u[k] = (int) packed[k];
        }
        c.accept(r, u);
    }

    public static int build(RankedSource src, int numRanks, File out, File tmpDir, long budgetEntries,
                            long[] bytesWritten) throws IOException {
        long[][] pe = {new long[Math.max(16, numRanks)]};
        int[][] ps = {new int[Math.max(16, numRanks)]};
        File spool = File.createTempFile("spool", ".bin", tmpDir);
        spool.deleteOnExit();
        int[] nTx = {0};
        try (VarIO.Out so = new VarIO.Out(new BufferedOutputStream(new FileOutputStream(spool), 1 << 16))) {
            src.forEach((r, u) -> {
                int n = r.length;
                so.varInt(n);
                for (int k = 0; k < n; k++) {
                    so.varInt(r[k]);
                    so.varInt(u[k]);
                    if (r[k] >= pe[0].length) {
                        int len = Math.max(r[k] + 1, pe[0].length * 2);
                        pe[0] = Arrays.copyOf(pe[0], len);
                        ps[0] = Arrays.copyOf(ps[0], len);
                    }
                    pe[0][r[k]] += n - k;
                    ps[0][r[k]]++;
                }
                nTx[0]++;
            });
        }
        long[] partEntries = pe[0];
        int[] partSubs = ps[0];
        numRanks = partEntries.length;

        try (Segment.Writer w = new Segment.Writer(out, bytesWritten)) {
            int lo = 0;
            while (lo < numRanks) {
                long acc = 0;
                int hi = lo;
                while (hi < numRanks && (acc == 0 || acc + partEntries[hi] <= budgetEntries)) {
                    acc += partEntries[hi];
                    hi++;
                }
                fillBucket(spool, lo, hi, partEntries, partSubs, w);
                lo = hi;
            }
        }
        spool.delete();
        return nTx[0];
    }

    private static void fillBucket(File spool, int lo, int hi, long[] partEntries, int[] partSubs,
                                   Segment.Writer w) throws IOException {
        int nb = hi - lo;
        int[][] items = new int[nb][];
        int[][] utils = new int[nb][];
        int[][] start = new int[nb][];
        int[] fillE = new int[nb];
        int[] fillS = new int[nb];
        boolean any = false;
        for (int p = 0; p < nb; p++) {
            if (partSubs[lo + p] > 0) {
                items[p] = new int[(int) partEntries[lo + p]];
                utils[p] = new int[(int) partEntries[lo + p]];
                start[p] = new int[partSubs[lo + p] + 1];
                any = true;
            }
        }
        if (!any) {
            return;
        }
        try (InputStream in = new BufferedInputStream(new FileInputStream(spool), 1 << 16)) {
            int[] r = new int[64];
            int[] u = new int[64];
            while (true) {
                int n = readVar(in);
                if (n < 0) {
                    break;
                }
                if (n > r.length) {
                    r = new int[n * 2];
                    u = new int[n * 2];
                }
                for (int k = 0; k < n; k++) {
                    r[k] = readVar(in);
                    u[k] = readVar(in);
                }
                for (int k = 0; k < n; k++) {
                    int rk = r[k];
                    if (rk < lo || rk >= hi) {
                        continue;
                    }
                    int p = rk - lo;
                    int at = fillE[p];
                    System.arraycopy(r, k, items[p], at, n - k);
                    System.arraycopy(u, k, utils[p], at, n - k);
                    fillE[p] = at + n - k;
                    fillS[p]++;
                    start[p][fillS[p]] = fillE[p];
                }
            }
        }
        for (int p = 0; p < nb; p++) {
            if (start[p] != null) {
                w.writePartition(lo + p, partSubs[lo + p], start[p], items[p], utils[p]);
                items[p] = null;
                utils[p] = null;
                start[p] = null;
            }
        }
    }

    static int readVar(InputStream in) throws IOException {
        long v = 0;
        int shift = 0;
        while (true) {
            int x = in.read();
            if (x < 0) {
                if (shift == 0) {
                    return -1;
                }
                throw new IOException("truncated varint");
            }
            v |= (long) (x & 0x7F) << shift;
            if ((x & 0x80) == 0) {
                return (int) v;
            }
            shift += 7;
        }
    }
}
