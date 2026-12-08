package android.util;

import java.util.TreeMap;

/** Sorted int -> value map with Android's SparseArray API. */
public class SparseArray<E> implements Cloneable {
    private TreeMap<Integer, E> map = new TreeMap<>();

    public SparseArray() { }
    public SparseArray(int initialCapacity) { }

    public E get(int key) { return map.get(key); }
    public E get(int key, E valueIfKeyNotFound) { return map.getOrDefault(key, valueIfKeyNotFound); }
    public void put(int key, E value) { map.put(key, value); }
    public void append(int key, E value) { map.put(key, value); }
    public void delete(int key) { map.remove(key); }
    public void remove(int key) { map.remove(key); }
    public void removeAt(int index) { map.remove(keyAt(index)); }
    public void clear() { map.clear(); }
    public int size() { return map.size(); }
    public boolean contains(int key) { return map.containsKey(key); }
    public int keyAt(int index) { return (Integer) map.keySet().toArray()[index]; }
    @SuppressWarnings("unchecked")
    public E valueAt(int index) { return (E) map.values().toArray()[index]; }
    public void setValueAt(int index, E value) { map.put(keyAt(index), value); }
    public int indexOfKey(int key) { return map.containsKey(key) ? map.headMap(key).size() : -1; }
    public int indexOfValue(E value) {
        int i = 0;
        for (E v : map.values()) { if (v == value) return i; i++; }
        return -1;
    }

    @SuppressWarnings("unchecked")
    @Override public SparseArray<E> clone() {
        try {
            SparseArray<E> c = (SparseArray<E>) super.clone();
            c.map = new TreeMap<>(map);
            return c;
        } catch (CloneNotSupportedException e) { throw new AssertionError(e); }
    }
}
