package imsfu;

import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.util.Arrays;
import java.util.Map;

// One on-disk segment of vertical partitions with a per-partition directory.
public final class Segment implements AutoCloseable {
    static final long MAGIC = 0x494D534655534547L;

    public final File file;
    private final RandomAccessFile raf;
    private final FileChannel ch;
    private final long[] bytesRead;

    public final int numPartitions;
    public final int[] prefix;
    public final int[] nSub;
    public final long[] uPrefix;
    public final long[] ptwuPrefix;
    private final long[] dirOff;
    private final int[] dirLen;
    public final int[] nItems;
    private int[] posOfRank;

    // Per-partition summary: item ranks with their support and ptwu.
    public static final class Dir {
        public int[] ranks;
        public int[] sup;
        public long[] ptwu;
        long[] colOff;
        int[] colLen;

        public int find(int rank) {
            return Arrays.binarySearch(ranks, rank);
        }
    }

    public Segment(File f, long[] bytesReadCounter) throws IOException {
        this.file = f;
        this.raf = new RandomAccessFile(f, "r");
        this.ch = raf.getChannel();
        this.bytesRead = bytesReadCounter;
        long len = ch.size();
        byte[] tr = read(len - 16, 16);
        VarIO.In t = new VarIO.In(tr);
        long idxOff = t.fixLong();
        if (t.fixLong() != MAGIC) {
            throw new IOException("not an IMSFU segment: " + f);
        }
        VarIO.In in = new VarIO.In(read(idxOff, (int) (len - 16 - idxOff)));
        numPartitions = in.varInt();
        prefix = new int[numPartitions];
        nSub = new int[numPartitions];
        uPrefix = new long[numPartitions];
        ptwuPrefix = new long[numPartitions];
        dirOff = new long[numPartitions];
        dirLen = new int[numPartitions];
        nItems = new int[numPartitions];
        int maxRank = -1;
        for (int p = 0; p < numPartitions; p++) {
            prefix[p] = in.varInt();
            nSub[p] = in.varInt();
            uPrefix[p] = in.varLong();
            ptwuPrefix[p] = in.varLong();
            dirOff[p] = in.varLong();
            dirLen[p] = in.varInt();
            nItems[p] = in.varInt();
            maxRank = Math.max(maxRank, prefix[p]);
        }
        posOfRank = new int[maxRank + 1];
        Arrays.fill(posOfRank, -1);
        for (int p = 0; p < numPartitions; p++) {
            posOfRank[prefix[p]] = p;
        }
    }

    public int partitionOf(int rank) {
        return rank < posOfRank.length ? posOfRank[rank] : -1;
    }

    public Dir readDir(int p) throws IOException {
        VarIO.In in = new VarIO.In(read(dirOff[p], dirLen[p]));
        int n = nItems[p];
        Dir d = new Dir();
        d.ranks = new int[n];
        d.sup = new int[n];
        d.ptwu = new long[n];
        d.colOff = new long[n];
        d.colLen = new int[n];
        int prev = 0;
        for (int k = 0; k < n; k++) {
            prev += in.varInt();
            d.ranks[k] = prev;
            d.sup[k] = in.varInt();
            d.ptwu[k] = in.varLong();
            d.colOff[k] = in.varLong();
            d.colLen[k] = in.varInt();
        }
        return d;
    }

    public void readColumns(Dir d, int[] ks, int tidBase, int[][] tids, int[][] utils, int gap) throws IOException {
        int n = ks.length;
        Integer[] ord = new Integer[n];
        for (int q = 0; q < n; q++) {
            ord[q] = q;
        }
        Arrays.sort(ord, (a, b) -> Long.compare(d.colOff[ks[a]], d.colOff[ks[b]]));
        int i = 0;
        while (i < n) {
            int j = i;
            long lo = d.colOff[ks[ord[i]]];
            long hi = lo + d.colLen[ks[ord[i]]];
            while (j + 1 < n && d.colOff[ks[ord[j + 1]]] - hi <= gap) {
                j++;
                hi = Math.max(hi, d.colOff[ks[ord[j]]] + d.colLen[ks[ord[j]]]);
            }
            byte[] blk = read(lo, (int) (hi - lo));
            for (int q = i; q <= j; q++) {
                int c = ks[ord[q]];
                VarIO.In in = new VarIO.In(blk, (int) (d.colOff[c] - lo));
                int s = d.sup[c];
                int[] t = new int[s];
                int[] u = new int[s];
                int tid = 0;
                for (int e = 0; e < s; e++) {
                    tid += in.varInt();
                    t[e] = tid + tidBase;
                    u[e] = in.varInt();
                }
                tids[ord[q]] = t;
                utils[ord[q]] = u;
            }
            i = j + 1;
        }
    }

    public void readColumn(Dir d, int k, int tidBase, int[] tids, int[] utils, int at) throws IOException {
        VarIO.In in = new VarIO.In(read(d.colOff[k], d.colLen[k]));
        int tid = 0;
        for (int e = 0; e < d.sup[k]; e++) {
            tid += in.varInt();
            tids[at + e] = tid + tidBase;
            utils[at + e] = in.varInt();
        }
    }

    private byte[] read(long off, int len) throws IOException {
        byte[] b = new byte[len];
        ByteBuffer bb = ByteBuffer.wrap(b);
        long p = off;
        while (bb.hasRemaining()) {
            int r = ch.read(bb, p);
            if (r < 0) {
                throw new IOException("unexpected EOF in " + file);
            }
            p += r;
        }
        bytesRead[0] += len;
        return b;
    }

    @Override
    public void close() throws IOException {
        raf.close();
    }

    public static final class Writer implements AutoCloseable {
        private final VarIO.Out out;
        private final VarIO.Out idx;
        private final java.io.ByteArrayOutputStream idxBuf = new java.io.ByteArrayOutputStream();
        private int count = 0;
        private int[] local = new int[0];
        private final long[] bytesWritten;

        public Writer(File f, long[] bytesWrittenCounter) throws IOException {
            out = new VarIO.Out(new BufferedOutputStream(new FileOutputStream(f), 1 << 16));
            idx = new VarIO.Out(idxBuf);
            bytesWritten = bytesWrittenCounter;
        }

        private void ensure(int rank) {
            if (rank >= local.length) {
                int old = local.length;
                local = Arrays.copyOf(local, Math.max(rank + 1, old * 2 + 16));
                Arrays.fill(local, old, local.length, -1);
            }
        }

        public void writePartition(int prefixRank, int nSub, int[] start, int[] items, int[] utils) throws IOException {

            int[] distinct = new int[16];
            int nd = 0;
            long uPre = 0;
            long ptwuPre = 0;
            int maxRank = prefixRank;
            for (int s = 0; s < nSub; s++) {
                int e = start[s + 1];
                for (int q = start[s]; q < e; q++) {
                    maxRank = Math.max(maxRank, items[q]);
                }
            }
            ensure(maxRank);
            int[] supL = new int[16];
            long[] ptwuL = new long[16];
            for (int s = 0; s < nSub; s++) {
                int b = start[s];
                int e = start[s + 1];
                long ptu = 0;
                for (int q = b; q < e; q++) {
                    ptu += utils[q];
                }
                uPre += utils[b];
                ptwuPre += ptu;
                for (int q = b; q < e; q++) {
                    int r = items[q];
                    int l = local[r];
                    if (l < 0) {
                        l = nd++;
                        local[r] = l;
                        if (l >= distinct.length) {
                            distinct = Arrays.copyOf(distinct, distinct.length * 2);
                            supL = Arrays.copyOf(supL, supL.length * 2);
                            ptwuL = Arrays.copyOf(ptwuL, ptwuL.length * 2);
                        }
                        distinct[l] = r;
                    }
                    supL[l]++;
                    ptwuL[l] += ptu;
                }
            }

            int[] order = new int[nd];
            for (int l = 0; l < nd; l++) {
                order[l] = l;
            }
            long[] packed = new long[nd];
            for (int l = 0; l < nd; l++) {
                packed[l] = ((long) distinct[l] << 32) | l;
            }
            Arrays.sort(packed);
            for (int k = 0; k < nd; k++) {
                order[k] = (int) packed[k];
            }

            int[] colStart = new int[nd + 1];
            for (int k = 0; k < nd; k++) {
                colStart[k + 1] = colStart[k] + supL[order[k]];
            }
            int[] slotOfLocal = new int[nd];
            for (int k = 0; k < nd; k++) {
                slotOfLocal[order[k]] = k;
            }
            int[] fill = Arrays.copyOf(colStart, nd);
            int total = colStart[nd];
            int[] cTid = new int[total];
            int[] cUtil = new int[total];
            for (int s = 0; s < nSub; s++) {
                for (int q = start[s]; q < start[s + 1]; q++) {
                    int k = slotOfLocal[local[items[q]]];
                    int at = fill[k]++;
                    cTid[at] = s;
                    cUtil[at] = utils[q];
                }
            }

            long[] off = new long[nd];
            int[] len = new int[nd];
            for (int k = 0; k < nd; k++) {
                off[k] = out.pos();
                int prev = 0;
                for (int at = colStart[k]; at < colStart[k + 1]; at++) {
                    out.varInt(cTid[at] - prev);
                    prev = cTid[at];
                    out.varInt(cUtil[at]);
                }
                len[k] = (int) (out.pos() - off[k]);
            }

            long dOff = out.pos();
            int prevRank = 0;
            for (int k = 0; k < nd; k++) {
                int l = order[k];
                out.varInt(distinct[l] - prevRank);
                prevRank = distinct[l];
                out.varInt(supL[l]);
                out.varLong(ptwuL[l]);
                out.varLong(off[k]);
                out.varInt(len[k]);
            }
            int dLen = (int) (out.pos() - dOff);

            for (int l = 0; l < nd; l++) {
                local[distinct[l]] = -1;
            }
            idx.varInt(prefixRank);
            idx.varInt(nSub);
            idx.varLong(uPre);
            idx.varLong(ptwuPre);
            idx.varLong(dOff);
            idx.varInt(dLen);
            idx.varInt(nd);
            count++;
        }

        public void writeMerged(int prefixRank, java.util.List<PartitionMiner.SegPart> parts) throws IOException {
            int np = parts.size();
            int nSubAll = 0;
            long uPre = 0;
            long ptwuPre = 0;
            int[][][] pt = new int[np][][];
            int[][][] pu = new int[np][][];
            int[] tidBase = new int[np];
            int cap = 0;
            for (int s = 0; s < np; s++) {
                PartitionMiner.SegPart sp = parts.get(s);
                tidBase[s] = nSubAll;
                nSubAll += sp.seg.nSub[sp.pidx];
                uPre += sp.seg.uPrefix[sp.pidx];
                ptwuPre += sp.seg.ptwuPrefix[sp.pidx];
                int nc = sp.dir.ranks.length;
                cap += nc;
                int[] ks = new int[nc];
                for (int c = 0; c < nc; c++) {
                    ks[c] = c;
                }
                pt[s] = new int[nc][];
                pu[s] = new int[nc][];
                sp.seg.readColumns(sp.dir, ks, tidBase[s], pt[s], pu[s], 1 << 16);
            }

            int[] rk = new int[cap];
            int[] sup = new int[cap];
            long[] ptw = new long[cap];
            long[] off = new long[cap];
            int[] len = new int[cap];
            int[] ptr = new int[np];
            int nd = 0;
            while (true) {
                int r = Integer.MAX_VALUE;
                for (int s = 0; s < np; s++) {
                    Dir d = parts.get(s).dir;
                    if (ptr[s] < d.ranks.length && d.ranks[ptr[s]] < r) {
                        r = d.ranks[ptr[s]];
                    }
                }
                if (r == Integer.MAX_VALUE) {
                    break;
                }
                rk[nd] = r;
                off[nd] = out.pos();
                int prev = 0;
                for (int s = 0; s < np; s++) {
                    Dir d = parts.get(s).dir;
                    int c = ptr[s];
                    if (c < d.ranks.length && d.ranks[c] == r) {
                        sup[nd] += d.sup[c];
                        ptw[nd] += d.ptwu[c];
                        int[] t = pt[s][c];
                        int[] u = pu[s][c];
                        for (int q = 0; q < t.length; q++) {
                            out.varInt(t[q] - prev);
                            prev = t[q];
                            out.varInt(u[q]);
                        }
                        ptr[s]++;
                    }
                }
                len[nd] = (int) (out.pos() - off[nd]);
                nd++;
            }
            long dOff = out.pos();
            int prevRank = 0;
            for (int k = 0; k < nd; k++) {
                out.varInt(rk[k] - prevRank);
                prevRank = rk[k];
                out.varInt(sup[k]);
                out.varLong(ptw[k]);
                out.varLong(off[k]);
                out.varInt(len[k]);
            }
            int dLen = (int) (out.pos() - dOff);
            idx.varInt(prefixRank);
            idx.varInt(nSubAll);
            idx.varLong(uPre);
            idx.varLong(ptwuPre);
            idx.varLong(dOff);
            idx.varInt(dLen);
            idx.varInt(nd);
            count++;
        }

        @Override
        public void close() throws IOException {
            long idxOff = out.pos();
            out.varInt(count);
            idx.flush();
            byte[] ib = idxBuf.toByteArray();
            out.write(ib, 0, ib.length);
            out.fixLong(idxOff);
            out.fixLong(MAGIC);
            out.flush();
            bytesWritten[0] += out.pos();
            out.close();
        }
    }
}
