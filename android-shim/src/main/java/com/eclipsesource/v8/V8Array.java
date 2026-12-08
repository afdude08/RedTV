package com.eclipsesource.v8;

import java.util.List;

/** Callback arguments, already converted to Java values. */
public class V8Array extends V8Object {
    private final List<Object> values;

    V8Array(List<Object> values) { this.values = values; }

    public int length() { return values.size(); }

    public String getString(int index) {
        Object v = index < values.size() ? values.get(index) : null;
        if (v == null) throw new V8ResultUndefined();
        return v.toString();
    }

    public int getInteger(int index) {
        Object v = index < values.size() ? values.get(index) : null;
        if (v instanceof Number) return ((Number) v).intValue();
        if (v == null) throw new V8ResultUndefined();
        return Integer.parseInt(v.toString());
    }

    public Object get(int index) { return index < values.size() ? values.get(index) : null; }
}
