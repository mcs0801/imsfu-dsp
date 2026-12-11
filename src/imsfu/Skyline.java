package imsfu;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

// Exact dominance filter over a candidate set.
public final class Skyline {
    private Skyline() {
    }

    public static List<Pattern> filter(Collection<Pattern> cands) {
        List<Pattern> c = new ArrayList<>(cands);
        c.sort((a, b) -> a.sup != b.sup ? Integer.compare(b.sup, a.sup) : Long.compare(b.util, a.util));
        List<Pattern> out = new ArrayList<>();
        long maxGreater = -1;
        int i = 0;
        while (i < c.size()) {
            int s = c.get(i).sup;
            long groupMax = c.get(i).util;
            int j = i;
            while (j < c.size() && c.get(j).sup == s) {
                Pattern p = c.get(j);
                if (p.util == groupMax && p.util > maxGreater) {
                    out.add(p);
                }
                j++;
            }
            maxGreater = Math.max(maxGreater, groupMax);
            i = j;
        }
        return out;
    }
}
