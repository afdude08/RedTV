package com.eclipsesource.v8;

import com.caoccao.javet.exceptions.JavetException;
import com.caoccao.javet.interop.V8Host;
import com.caoccao.javet.interop.V8Runtime;
import com.caoccao.javet.interop.callback.IJavetDirectCallable;
import com.caoccao.javet.interop.callback.JavetCallbackContext;
import com.caoccao.javet.interop.callback.JavetCallbackType;
import com.caoccao.javet.values.primitive.V8ValueBoolean;
import com.caoccao.javet.values.primitive.V8ValueDouble;
import com.caoccao.javet.values.primitive.V8ValueInteger;
import com.caoccao.javet.values.primitive.V8ValueLong;
import com.caoccao.javet.values.primitive.V8ValueNull;
import com.caoccao.javet.values.primitive.V8ValueString;
import com.caoccao.javet.values.primitive.V8ValueUndefined;
import com.caoccao.javet.values.reference.V8ValueArray;
import com.caoccao.javet.values.reference.V8ValueFunction;
import com.caoccao.javet.values.reference.V8ValueObject;

import java.util.ArrayList;
import java.util.List;

/**
 * Windows implementation of the subset of J2V8's {@code V8} API used by MediaServiceCore,
 * backed by Javet (a maintained V8 embedding with Windows x64 binaries).
 */
public class V8 extends V8Object {
    private final V8Runtime runtime;
    private final V8Locker locker = new V8Locker();
    private boolean released;

    private V8(V8Runtime runtime) { this.runtime = runtime; }

    public static V8 createV8Runtime() {
        try {
            return new V8(V8Host.getV8Instance().createV8Runtime());
        } catch (JavetException e) {
            throw new V8RuntimeException("Can't create V8 runtime: " + e.getMessage(), e);
        }
    }

    public V8Locker getLocker() { return locker; }

    public boolean isReleased() { return released; }

    public String executeStringScript(String script) {
        try (com.caoccao.javet.values.V8Value result = runtime.getExecutor(script).execute()) {
            if (result instanceof V8ValueString) return ((V8ValueString) result).getValue();
            throw new V8ResultUndefined();
        } catch (JavetException e) {
            throw new V8ScriptExecutionException(e.getMessage(), e);
        }
    }

    public void executeVoidScript(String script) {
        try {
            runtime.getExecutor(script).executeVoid();
        } catch (JavetException e) {
            throw new V8ScriptExecutionException(e.getMessage(), e);
        }
    }

    public Object executeScript(String script) {
        try (com.caoccao.javet.values.V8Value result = runtime.getExecutor(script).execute()) {
            return toJava(result);
        } catch (JavetException e) {
            throw new V8ScriptExecutionException(e.getMessage(), e);
        }
    }

    public V8 add(String key, String value) {
        try {
            runtime.getGlobalObject().set(key, value);
        } catch (JavetException e) {
            throw new V8RuntimeException(e.getMessage(), e);
        }
        return this;
    }

    public V8 addUndefined(String key) {
        try {
            runtime.getGlobalObject().set(key, runtime.createV8ValueUndefined());
        } catch (JavetException e) {
            throw new V8RuntimeException(e.getMessage(), e);
        }
        return this;
    }

    public int getType(String key) {
        try (com.caoccao.javet.values.V8Value v = runtime.getGlobalObject().get(key)) {
            if (v == null || v instanceof V8ValueUndefined) return V8Value.UNDEFINED;
            if (v instanceof V8ValueNull) return V8Value.NULL;
            if (v instanceof V8ValueString) return V8Value.STRING;
            if (v instanceof V8ValueInteger) return V8Value.INTEGER;
            if (v instanceof V8ValueDouble || v instanceof V8ValueLong) return V8Value.DOUBLE;
            if (v instanceof V8ValueBoolean) return V8Value.BOOLEAN;
            if (v instanceof V8ValueFunction) return V8Value.V8_FUNCTION;
            if (v instanceof V8ValueArray) return V8Value.V8_ARRAY;
            if (v instanceof V8ValueObject) return V8Value.V8_OBJECT;
            return V8Value.UNKNOWN;
        } catch (JavetException e) {
            throw new V8RuntimeException(e.getMessage(), e);
        }
    }

    public String getString(String key) {
        try (com.caoccao.javet.values.V8Value v = runtime.getGlobalObject().get(key)) {
            if (v instanceof V8ValueString) return ((V8ValueString) v).getValue();
            throw new V8ResultUndefined();
        } catch (JavetException e) {
            throw new V8RuntimeException(e.getMessage(), e);
        }
    }

    public V8 registerJavaMethod(JavaVoidCallback callback, String jsFunctionName) {
        IJavetDirectCallable.NoThisAndNoResult<Exception> fn = args -> {
            List<Object> converted = new ArrayList<>();
            for (com.caoccao.javet.values.V8Value a : args) converted.add(toJava(a));
            callback.invoke(this, new V8Array(converted));
        };
        try {
            runtime.getGlobalObject().bindFunction(
                    new JavetCallbackContext(jsFunctionName, JavetCallbackType.DirectCallNoThisAndNoResult, fn));
        } catch (JavetException e) {
            throw new V8RuntimeException(e.getMessage(), e);
        }
        return this;
    }

    public Object executeJSFunction(String name, Object... parameters) {
        try (com.caoccao.javet.values.V8Value result = runtime.getGlobalObject().invoke(name, parameters)) {
            return toJava(result);
        } catch (JavetException e) {
            throw new V8ScriptExecutionException(e.getMessage(), e);
        }
    }

    public void release() { release(true); }

    public void release(boolean reportMemoryLeaks) {
        if (released) return;
        released = true;
        try {
            runtime.close();
        } catch (JavetException e) {
            throw new V8RuntimeException(e.getMessage(), e);
        }
    }

    private static Object toJava(com.caoccao.javet.values.V8Value v) {
        if (v == null || v instanceof V8ValueUndefined || v instanceof V8ValueNull) return null;
        if (v instanceof V8ValueString) return ((V8ValueString) v).getValue();
        if (v instanceof V8ValueInteger) return ((V8ValueInteger) v).getValue();
        if (v instanceof V8ValueLong) return ((V8ValueLong) v).getValue();
        if (v instanceof V8ValueDouble) return ((V8ValueDouble) v).getValue();
        if (v instanceof V8ValueBoolean) return ((V8ValueBoolean) v).getValue();
        return v.toString();
    }
}
