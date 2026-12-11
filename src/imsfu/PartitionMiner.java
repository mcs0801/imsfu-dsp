package imsfu;

import java.io.IOException;
import java.util.Arrays;
import java.util.List;
import java.util.function.Consumer;

// Loads one prefix partition from one or more segments and mines it depth-first.
public final class PartitionMiner {

    public static final int READ_GAP = 4096;

    public static final class SegPart {
        public final Segment seg;
        public final int pidx;
        public final Segment.Dir dir;
        public final boolean isNewDelta;

        public SegPart(Segment seg, int pidx, Segment.Dir dir, boolean isNewDelta) {
            this.seg = seg;
            this.pidx = pidx;
            this.dir = dir;
            this.isNewDelta = isNewDelta;
        }
    }

    private int nSub;
    private int[] start;
    private int[] item;
    private int[] util;
    private long[] ruAfter;
    private boolean[] isDelta;
    private int[] localToRank;

    private Staircase st;
    private boolean restrict;
    private Stats stats;
    private Consumer<Pattern> out;

    private long[] accU;
    private long[] accRu;
    private int[] accSup;
    private int[] accD;
    private int[] path;

    public void load(List<SegPart> parts, int[] keepRanks) throws IOException {
        int L = keepRanks.length;
        localToRank = keepRanks;
        nSub = 0;
        for (SegPart sp : parts) {
            nSub += sp.seg.nSub[sp.pidx];
        }
        isDelta = new boolean[nSub];

        int[][] colT = new int[L][];
        int[][] colU = new int[L][];
        int[] cnt = new int[nSub];
        int base = 0;
        long total = 0;
        for (SegPart sp : parts) {
            int ns = sp.seg.nSub[sp.pidx];
            if (sp.isNewDelta) {
                Arrays.fill(isDelta, base, base + ns, true);
            }
            int[] ks = new int[L];
            int[] ls = new int[L];
            int nk = 0;
            for (int l = 0; l < L; l++) {
                int k = sp.dir.find(keepRanks[l]);
                if (k >= 0) {
                    ks[nk] = k;
                    ls[nk++] = l;
                }
            }
            ks = Arrays.copyOf(ks, nk);
            int[][] rt = new int[nk][];
            int[][] ru = new int[nk][];
            sp.seg.readColumns(sp.dir, ks, base, rt, ru, READ_GAP);
            for (int q = 0; q < nk; q++) {
                int l = ls[q];
                if (colT[l] == null) {
                    colT[l] = rt[q];
                    colU[l] = ru[q];
                } else {
                    int old = colT[l].length;
                    colT[l] = Arrays.copyOf(colT[l], old + rt[q].length);
                    colU[l] = Arrays.copyOf(colU[l], old + rt[q].length);
                    System.arraycopy(rt[q], 0, colT[l], old, rt[q].length);
                    System.arraycopy(ru[q], 0, colU[l], old, rt[q].length);
                }
                total += rt[q].length;
            }
            base += ns;
        }
        for (int l = 0; l < L; l++) {
            if (colT[l] != null) {
                for (int t : colT[l]) {
                    cnt[t]++;
                }
            }
        }
        start = new int[nSub + 1];
        for (int t = 0; t < nSub; t++) {
            start[t + 1] = start[t] + cnt[t];
        }
        item = new int[(int) total];
        util = new int[(int) total];
        int[] fill = Arrays.copyOf(start, nSub);
        for (int l = 0; l < L; l++) {
            if (colT[l] == null) {
                continue;
            }
            int[] ct = colT[l];
            int[] cu = colU[l];
            for (int e = 0; e < ct.length; e++) {
                int at = fill[ct[e]]++;
                item[at] = l;
                util[at] = cu[e];
            }
            colT[l] = null;
            colU[l] = null;
        }
        ruAfter = new long[(int) total];
        for (int t = 0; t < nSub; t++) {
            long s = 0;
            for (int q = start[t + 1] - 1; q >= start[t]; q--) {
                ruAfter[q] = s;
                s += util[q];
            }
        }
        accU = new long[L];
        accRu = new long[L];
        accSup = new int[L];
        accD = new int[L];
        path = new int[L + 1];
    }

    public void writeTo(Segment.Writer w, int prefixRank) throws IOException {
        int[] ranks = new int[item.length];
        for (int q = 0; q < item.length; q++) {
            ranks[q] = localToRank[item[q]];
        }
        w.writePartition(prefixRank, nSub, start, ranks, util);
    }

    public long loadedEntries() {
        return item == null ? 0 : item.length;
    }

    // Support and utility of every one-item extension come from one scan, so no joins are needed.
    public void mine(Staircase st, boolean restrict, Stats stats, Consumer<Pattern> out) {
        this.st = st;
        this.restrict = restrict;
        this.stats = stats;
        this.out = out;
        int sup = nSub;
        long u = 0;
        long ru = 0;
        int dcnt = 0;
        int[] oT = new int[nSub];
        int[] oP = new int[nSub];
        long[] oU = new long[nSub];
        for (int t = 0; t < nSub; t++) {
            int q = start[t];
            u += util[q];
            ru += ruAfter[q];
            if (isDelta[t]) {
                dcnt++;
            }
            oT[t] = t;
            oP[t] = q;
            oU[t] = util[q];
        }
        if (sup == 0 || (restrict && dcnt == 0)) {
            return;
        }
        path[0] = 0;
        stats.candidates++;
        if (u >= st.mutil(sup)) {
            emit(1, sup, u);
        }
        if (ru > 0 && u + ru >= st.mutil(sup)) {
            stats.expansions++;
            extend(1, nSub, oT, oP, oU);
        }
        stats.sampleMem();
    }

    private void emit(int len, int sup, long u) {
        int[] r = new int[len];
        for (int k = 0; k < len; k++) {
            r[k] = localToRank[path[k]];
        }
        Pattern p = new Pattern(r, sup, u);
        st.update(sup, u, p);
        out.accept(p);
    }

    private void extend(int depth, int n, int[] oT, int[] oP, long[] oU) {
        int[] touched = new int[16];
        int nt = 0;
        for (int i = 0; i < n; i++) {
            int t = oT[i];
            int end = start[t + 1];
            long base = oU[i];
            boolean d = isDelta[t];
            for (int q = oP[i] + 1; q < end; q++) {
                int a = item[q];
                if (accSup[a] == 0) {
                    if (nt == touched.length) {
                        touched = Arrays.copyOf(touched, nt * 2);
                    }
                    touched[nt++] = a;
                }
                accSup[a]++;
                accU[a] += base + util[q];
                accRu[a] += ruAfter[q];
                if (d) {
                    accD[a]++;
                }
            }
        }
        Arrays.sort(touched, 0, nt);
        int[] cS = new int[nt];
        long[] cU = new long[nt];
        long[] cR = new long[nt];
        int[] cD = new int[nt];
        for (int k = 0; k < nt; k++) {
            int a = touched[k];
            cS[k] = accSup[a];
            cU[k] = accU[a];
            cR[k] = accRu[a];
            cD[k] = accD[a];
            accSup[a] = 0;
            accU[a] = 0;
            accRu[a] = 0;
            accD[a] = 0;
        }
        for (int k = 0; k < nt; k++) {
            if (restrict && cD[k] == 0) {
                continue;
            }
            int a = touched[k];
            path[depth] = a;
            stats.candidates++;
            if (cU[k] >= st.mutil(cS[k])) {
                emit(depth + 1, cS[k], cU[k]);
            }
            if (cR[k] > 0 && cU[k] + cR[k] >= st.mutil(cS[k])) {
                int m = cS[k];
                int[] nT = new int[m];
                int[] nP = new int[m];
                long[] nU = new long[m];
                int j = 0;
                for (int i = 0; i < n; i++) {
                    int t = oT[i];
                    int end = start[t + 1];
                    for (int q = oP[i] + 1; q < end; q++) {
                        int b = item[q];
                        if (b == a) {
                            nT[j] = t;
                            nP[j] = q;
                            nU[j] = oU[i] + util[q];
                            j++;
                            break;
                        }
                        if (b > a) {
                            break;
                        }
                    }
                }
                stats.expansions++;
                extend(depth + 1, j, nT, nP, nU);
            }
        }
    }
}
