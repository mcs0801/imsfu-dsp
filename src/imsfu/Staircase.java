package imsfu;

import java.util.Iterator;
import java.util.Map;
import java.util.TreeMap;

// Non-dominated (support, utility) pairs.
// mutil(f) is the largest utility among stored itemsets with support >= f.
public final class Staircase {
    private final TreeMap<Integer, Node> map = new TreeMap<>();

    public static final class Node {
        public final int sup;
        public final long util;
        public final Pattern payload;

        Node(int sup, long util, Pattern payload) {
            this.sup = sup;
            this.util = util;
            this.payload = payload;
        }
    }

    public long mutil(int f) {
        Map.Entry<Integer, Node> e = map.ceilingEntry(f);
        return e == null ? 0L : e.getValue().util;
    }

    public boolean update(int sup, long util, Pattern payload) {
        if (mutil(sup) >= util) {
            return false;
        }

        Iterator<Map.Entry<Integer, Node>> it = map.headMap(sup, true).descendingMap().entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<Integer, Node> e = it.next();
            if (e.getValue().util <= util) {
                it.remove();
            } else {
                break;
            }
        }
        map.put(sup, new Node(sup, util, payload));
        return true;
    }

    public int size() {
        return map.size();
    }

    public Iterable<Node> nodes() {
        return map.values();
    }

    public void clear() {
        map.clear();
    }
}
