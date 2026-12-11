package imsfu;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

// Exhaustive oracle used by the verify command. Only for small databases.
public final class BruteForce {
    private BruteForce() {
    }

    public static List<String> skyline(List<TxnFile.Raw> db) {
        Map<String, long[]> acc = new HashMap<>();
        for (TxnFile.Raw t : db) {
            int w = t.ids.length;
            if (w > 20) {
                throw new IllegalArgumentException("transaction too wide for brute force");
            }
            Integer[] idx = new Integer[w];
            for (int k = 0; k < w; k++) {
                idx[k] = k;
            }
            Arrays.sort(idx, (a, b) -> Integer.compare(t.ids[a], t.ids[b]));
            for (int mask = 1; mask < (1 << w); mask++) {
                StringBuilder sb = new StringBuilder();
                long u = 0;
                for (int k = 0; k < w; k++) {
                    if ((mask & (1 << k)) != 0) {
                        if (sb.length() > 0) {
                            sb.append(' ');
                        }
                        sb.append(t.ids[idx[k]]);
                        u += t.utils[idx[k]];
                    }
                }
                long[] v = acc.computeIfAbsent(sb.toString(), s -> new long[2]);
                v[0]++;
                v[1] += u;
            }
        }
        List<Pattern> ps = new ArrayList<>();
        List<String> keys = new ArrayList<>();
        for (Map.Entry<String, long[]> e : acc.entrySet()) {
            ps.add(new Pattern(new int[]{keys.size()}, (int) e.getValue()[0], e.getValue()[1]));
            keys.add(e.getKey());
        }
        List<String> out = new ArrayList<>();
        for (Pattern p : Skyline.filter(ps)) {
            out.add(keys.get(p.ranks[0]) + " #" + p.sup + " #" + p.util);
        }
        out.sort(null);
        return out;
    }

    public static List<String> canonical(List<Pattern> ps, ItemOrder order) {
        List<String> out = new ArrayList<>();
        for (Pattern p : ps) {
            int[] ids = order.toIds(p.ranks);
            Arrays.sort(ids);
            StringBuilder sb = new StringBuilder();
            for (int id : ids) {
                if (sb.length() > 0) {
                    sb.append(' ');
                }
                sb.append(id);
            }
            out.add(sb + " #" + p.sup + " #" + p.util);
        }
        out.sort(null);
        return out;
    }

    static void writeDb(String path, List<TxnFile.Raw> db) throws IOException {
        try (java.io.PrintWriter w = new java.io.PrintWriter(path)) {
            for (TxnFile.Raw t : db) {
                long tu = 0;
                StringBuilder a = new StringBuilder();
                StringBuilder b = new StringBuilder();
                for (int k = 0; k < t.ids.length; k++) {
                    if (k > 0) {
                        a.append(' ');
                        b.append(' ');
                    }
                    a.append(t.ids[k]);
                    b.append(t.utils[k]);
                    tu += t.utils[k];
                }
                w.println(a + ":" + tu + ":" + b);
            }
        }
    }
}
