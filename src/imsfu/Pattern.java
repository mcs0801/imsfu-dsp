package imsfu;

import java.util.Arrays;

// An itemset with its exact support and utility. Items are stored as ranks.
public final class Pattern {
    public final int[] ranks;
    public int sup;
    public long util;

    public Pattern(int[] ranks, int sup, long util) {
        this.ranks = ranks;
        this.sup = sup;
        this.util = util;
    }

    public int partition() {
        return ranks[0];
    }

    public Key key() {
        return new Key(ranks);
    }

    public static final class Key {
        final int[] a;
        final int h;

        Key(int[] a) {
            this.a = a;
            this.h = Arrays.hashCode(a);
        }

        @Override
        public int hashCode() {
            return h;
        }

        @Override
        public boolean equals(Object o) {
            return o instanceof Key && Arrays.equals(a, ((Key) o).a);
        }
    }
}
