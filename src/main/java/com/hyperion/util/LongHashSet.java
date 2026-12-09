package com.hyperion.util;

import java.util.Arrays;

/**
 * Conjunto de long sem boxing (enderecamento aberto, sondagem linear, remocao por deslocamento).
 * Iteracao: {@code for (int s = set.nextSlot(0); s >= 0; s = set.nextSlot(s + 1)) set.keyAt(s);}
 * Nao e thread-safe.
 */
public final class LongHashSet {

    private static final long EMPTY = Long.MIN_VALUE;

    private long[] keys;
    private int mask, size, resizeAt;
    private boolean hasEmptyKey;

    public LongHashSet(int expected) {
        int cap = 16;
        while (cap * 3 / 4 < expected) cap <<= 1;
        alloc(cap);
    }

    private void alloc(int cap) {
        keys = new long[cap];
        Arrays.fill(keys, EMPTY);
        mask = cap - 1;
        resizeAt = cap * 3 / 4;
    }

    private static int mix(long k) {
        k ^= k >>> 33;
        k *= 0xff51afd7ed558ccdL;
        k ^= k >>> 33;
        return (int) k;
    }

    public int size() { return size; }

    public boolean isEmpty() { return size == 0; }

    public boolean add(long k) {
        if (k == EMPTY) {
            if (hasEmptyKey) return false;
            hasEmptyKey = true;
            size++;
            return true;
        }
        int i = mix(k) & mask;
        long cur;
        while ((cur = keys[i]) != EMPTY) {
            if (cur == k) return false;
            i = (i + 1) & mask;
        }
        keys[i] = k;
        if (++size >= resizeAt) rehash();
        return true;
    }

    public boolean contains(long k) {
        if (k == EMPTY) return hasEmptyKey;
        int i = mix(k) & mask;
        long cur;
        while ((cur = keys[i]) != EMPTY) {
            if (cur == k) return true;
            i = (i + 1) & mask;
        }
        return false;
    }

    public boolean remove(long k) {
        if (k == EMPTY) {
            if (!hasEmptyKey) return false;
            hasEmptyKey = false;
            size--;
            return true;
        }
        int i = mix(k) & mask;
        long cur;
        while ((cur = keys[i]) != EMPTY) {
            if (cur == k) {
                shiftBack(i);
                size--;
                return true;
            }
            i = (i + 1) & mask;
        }
        return false;
    }

    /** Fecha o buraco deixado em gap movendo para tras as chaves cuja posicao ideal permite. */
    private void shiftBack(int gap) {
        int i = gap;
        while (true) {
            i = (i + 1) & mask;
            long cur = keys[i];
            if (cur == EMPTY) break;
            int ideal = mix(cur) & mask;
            if (((i - ideal) & mask) >= ((i - gap) & mask)) {
                keys[gap] = cur;
                gap = i;
            }
        }
        keys[gap] = EMPTY;
    }

    public void clear() {
        Arrays.fill(keys, EMPTY);
        size = 0;
        hasEmptyKey = false;
    }

    private void rehash() {
        long[] old = keys;
        alloc(old.length << 1);
        for (int j = 0; j < old.length; j++) {
            long k = old[j];
            if (k == EMPTY) continue;
            int i = mix(k) & mask;
            while (keys[i] != EMPTY) i = (i + 1) & mask;
            keys[i] = k;
        }
    }

    /** Proximo slot ocupado a partir de from (inclusive), ou -1. O slot keys.length representa a chave EMPTY. */
    public int nextSlot(int from) {
        for (int i = from; i < keys.length; i++) {
            if (keys[i] != EMPTY) return i;
        }
        if (from <= keys.length && hasEmptyKey) return keys.length;
        return -1;
    }

    public long keyAt(int slot) {
        return slot == keys.length ? EMPTY : keys[slot];
    }
}
