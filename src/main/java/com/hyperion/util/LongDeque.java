package com.hyperion.util;

/** Fila dupla de long sem boxing (buffer circular que cresce). Nao e thread-safe. */
public final class LongDeque {

    private long[] buf;
    private int head, size;

    public LongDeque(int initialCapacity) {
        int cap = 16;
        while (cap < initialCapacity) cap <<= 1;
        buf = new long[cap];
    }

    public int size() { return size; }

    public boolean isEmpty() { return size == 0; }

    public void addLast(long v) {
        if (size == buf.length) grow();
        buf[(head + size) & (buf.length - 1)] = v;
        size++;
    }

    public void addFirst(long v) {
        if (size == buf.length) grow();
        head = (head - 1) & (buf.length - 1);
        buf[head] = v;
        size++;
    }

    /** Remove e retorna o primeiro elemento; chamar so com !isEmpty(). */
    public long pollFirst() {
        long v = buf[head];
        head = (head + 1) & (buf.length - 1);
        size--;
        return v;
    }

    public void clear() {
        head = 0;
        size = 0;
    }

    private void grow() {
        long[] nb = new long[buf.length << 1];
        for (int i = 0; i < size; i++) nb[i] = buf[(head + i) & (buf.length - 1)];
        buf = nb;
        head = 0;
    }
}
