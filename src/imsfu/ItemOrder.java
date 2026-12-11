package imsfu;

import java.util.Arrays;

// Fixed item order (ascending TWU). Items first seen later are appended, so ranks never change.
public final class ItemOrder {
    private final IntMap idToRank = new IntMap();
    private int[] rankToId = new int[1024];
    private int size = 0;

    public static ItemOrder fromTwu(IntMap twu) {
        ItemOrder o = new ItemOrder();
        int[] keys = twu.keys();
        Integer[] ids = new Integer[keys.length];
        for (int k = 0; k < keys.length; k++) {
            ids[k] = keys[k];
        }
        Arrays.sort(ids, (a, b) -> {
            long ta = twu.get(a, 0);
            long tb = twu.get(b, 0);
            return ta != tb ? Long.compare(ta, tb) : Integer.compare(a, b);
        });
        for (int id : ids) {
            o.rankOf(id);
        }
        return o;
    }

    public int rankOf(int id) {
        int r = (int) idToRank.get(id, -1);
        if (r < 0) {
            r = size++;
            if (r >= rankToId.length) {
                rankToId = Arrays.copyOf(rankToId, rankToId.length * 2);
            }
            rankToId[r] = id;
            idToRank.put(id, r);
        }
        return r;
    }

    public int idOf(int rank) {
        return rankToId[rank];
    }

    public int size() {
        return size;
    }

    public int[] toIds(int[] ranks) {
        int[] ids = new int[ranks.length];
        for (int i = 0; i < ranks.length; i++) {
            ids[i] = rankToId[ranks[i]];
        }
        return ids;
    }
}
