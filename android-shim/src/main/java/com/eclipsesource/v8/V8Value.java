package com.eclipsesource.v8;

/** Type constants matching J2V8. */
public abstract class V8Value {
    public static final int NULL = 0;
    public static final int UNKNOWN = 0;
    public static final int INTEGER = 1;
    public static final int DOUBLE = 2;
    public static final int BOOLEAN = 3;
    public static final int STRING = 4;
    public static final int V8_ARRAY = 5;
    public static final int V8_OBJECT = 6;
    public static final int V8_FUNCTION = 7;
    public static final int UNDEFINED = 99;
}
