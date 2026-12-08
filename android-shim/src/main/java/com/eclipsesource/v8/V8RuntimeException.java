package com.eclipsesource.v8;

/** Windows stand-in for J2V8's exception hierarchy. */
public class V8RuntimeException extends RuntimeException {
    public V8RuntimeException() { super(); }
    public V8RuntimeException(String message) { super(message); }
    public V8RuntimeException(String message, Throwable cause) { super(message, cause); }
}
