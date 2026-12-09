package com.hyperion.opt.cpu;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public final class ListOps {

    private static final int SMALL = 8;

    private ListOps() {
    }

    /** Equivale a list.removeAll(c) (mesma semantica de equals e ordem preservada), em O(n + m). */
    @SuppressWarnings({ "rawtypes", "unchecked" })
    public static boolean removeAll(List list, Collection c) {
        if (list == null || c == null) return list != null && list.removeAll(c);
        if (c.isEmpty() || list.isEmpty()) return false;
        if (c.size() < SMALL) return list.removeAll(c);
        Set set = (c instanceof Set) ? (Set) c : new HashSet(c);
        if (!(list instanceof ArrayList)) return list.removeAll(set);

        ArrayList arr = (ArrayList) list;
        int n = arr.size(), w = 0;
        for (int r = 0; r < n; r++) {
            Object o = arr.get(r);
            if (set.contains(o)) continue;
            if (w != r) arr.set(w, o);
            w++;
        }
        if (w == n) return false;
        arr.subList(w, n).clear();
        return true;
    }
}
