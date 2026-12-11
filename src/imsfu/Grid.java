package imsfu;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

// Data-driven grid over (support, ptwu) points, returned in anti-diagonal order.
public final class Grid {
    public static final class Cell {
        public final int x;
        public final int y;
        public int[] members;
        public int maxSup;
        public long maxPtwu;

        Cell(int x, int y) {
            this.x = x;
            this.y = y;
        }
    }

    private Grid() {
    }

    public static List<Cell> adOrder(int[] sup, long[] ptwu, int b, int c) {
        int n = sup.length;
        List<Cell> cells = new ArrayList<>();
        if (n == 0) {
            return cells;
        }
        Integer[] bySup = new Integer[n];
        for (int k = 0; k < n; k++) {
            bySup[k] = k;
        }
        Arrays.sort(bySup, (p, q) -> Integer.compare(sup[p], sup[q]));
        int stripes = Math.min(b, n);
        for (int x = 0; x < stripes; x++) {
            int lo = (int) ((long) n * x / stripes);
            int hi = (int) ((long) n * (x + 1) / stripes);
            Integer[] s = Arrays.copyOfRange(bySup, lo, hi);
            Arrays.sort(s, (p, q) -> Long.compare(ptwu[p], ptwu[q]));
            int cc = Math.min(c, s.length);
            for (int y = 0; y < cc; y++) {
                int a = (int) ((long) s.length * y / cc);
                int e = (int) ((long) s.length * (y + 1) / cc);
                Cell cell = new Cell(x, y);
                cell.members = new int[e - a];
                for (int k = a; k < e; k++) {
                    int idx = s[k];
                    cell.members[k - a] = idx;
                    cell.maxSup = Math.max(cell.maxSup, sup[idx]);
                    cell.maxPtwu = Math.max(cell.maxPtwu, ptwu[idx]);
                }
                cells.add(cell);
            }
        }

        cells.sort((p, q) -> p.x + p.y != q.x + q.y ? Integer.compare(q.x + q.y, p.x + p.y) : Integer.compare(q.x, p.x));
        return cells;
    }
}
