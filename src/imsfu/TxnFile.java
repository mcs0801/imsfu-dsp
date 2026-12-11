package imsfu;

import java.io.BufferedReader;
import java.io.FileReader;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

// Reader for SPMF utility files ("items:TU:utilities").
public final class TxnFile {

    public static final class Raw {
        public final int[] ids;
        public final int[] utils;

        Raw(int[] ids, int[] utils) {
            this.ids = ids;
            this.utils = utils;
        }
    }

    public interface RawConsumer {
        void accept(Raw t) throws IOException;
    }

    private TxnFile() {
    }

    public static void scan(String path, int from, int to, RawConsumer c) throws IOException {
        try (BufferedReader br = new BufferedReader(new FileReader(path), 1 << 16)) {
            String line;
            int idx = 0;
            while ((line = br.readLine()) != null && idx < to) {
                if (line.isEmpty()) {
                    continue;
                }
                char ch = line.charAt(0);
                if (ch == '#' || ch == '%' || ch == '@') {
                    continue;
                }
                if (idx >= from) {
                    c.accept(parse(line));
                }
                idx++;
            }
        }
    }

    public static List<Raw> load(String path, int from, int to) throws IOException {
        List<Raw> l = new ArrayList<>();
        scan(path, from, to, l::add);
        return l;
    }

    public static int count(String path) throws IOException {
        int[] n = {0};
        scan(path, 0, Integer.MAX_VALUE, t -> n[0]++);
        return n[0];
    }

    static Raw parse(String line) {
        int c1 = line.indexOf(':');
        int c2 = line.indexOf(':', c1 + 1);
        int c3 = line.indexOf(':', c2 + 1);
        String it = line.substring(0, c1).trim();
        String ut = (c3 < 0 ? line.substring(c2 + 1) : line.substring(c2 + 1, c3)).trim();
        int[] ids = splitInts(it);
        int[] us = splitInts(ut);
        if (ids.length != us.length) {
            throw new IllegalArgumentException("items/utilities length mismatch: " + line);
        }
        return new Raw(ids, us);
    }

    private static int[] splitInts(String s) {
        int n = 1;
        for (int i = 0; i < s.length(); i++) {
            if (s.charAt(i) == ' ') {
                n++;
            }
        }
        int[] a = new int[n];
        int k = 0;
        int v = 0;
        boolean in = false;
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch >= '0' && ch <= '9') {
                v = v * 10 + (ch - '0');
                in = true;
            } else if (in) {
                a[k++] = v;
                v = 0;
                in = false;
            }
        }
        if (in) {
            a[k++] = v;
        }
        return k == n ? a : java.util.Arrays.copyOf(a, k);
    }
}
