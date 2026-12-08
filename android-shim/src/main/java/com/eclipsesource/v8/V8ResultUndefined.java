package com.eclipsesource.v8;

public class V8ResultUndefined extends V8RuntimeException {
    public V8ResultUndefined() { super("Result is undefined or not of the expected type"); }
}
