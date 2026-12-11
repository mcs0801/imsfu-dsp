package imsfu;

import java.util.Arrays;

// Open-addressing map from int keys to long values.
public final class IntMap {
    private int[] keys;
    private long[] vals;
    private boolean[] used;
    private int size;

    public IntMap() {
        keys = new int[1024];
        vals = new long[1024];
        used = new boolean[1024];
    }

    private int slot(int k) {
        int mask = keys.length - 1;
        int h = (k * 0x9E3779B9) >>> 7;
        int i = h & mask;
        while (used[i] && keys[i] != k) {
            i = (i + 1) & mask;
        }
        return i;
    }

    public long get(int k, long dflt) {
        int i = slot(k);
        return used[i] ? vals[i] : dflt;
    }

    public void put(int k, long v) {
        int i = slot(k);
        if (!used[i]) {
            used[i] = true;
            keys[i] = k;
            size++;
            if (size * 2 > keys.length) {
                vals[i] = v;
                grow();
                return;
            }
        }
        vals[i] = v;
    }

    public void add(int k, long d) {
        put(k, get(k, 0) + d);
    }

    public int size() {
        return size;
    }

    public int[] keys() {
        int[] out = new int[size];
        int n = 0;
        for (int i = 0; i < keys.length; i++) {
            if (used[i]) {
                out[n++] = keys[i];
            }
        }
        return out;
    }

    private void grow() {
        int[] ok = keys;
        long[] ov = vals;
        boolean[] ou = used;
        keys = new int[ok.length * 2];
        vals = new long[ok.length * 2];
        used = new boolean[ok.length * 2];
        size = 0;
        for (int i = 0; i < ok.length; i++) {
            if (ou[i]) {
                put(ok[i], ov[i]);
            }
        }
    }

    @Override
    public String toString() {
        return "IntMap(" + size + ")" + Arrays.toString(keys());
    }
}
