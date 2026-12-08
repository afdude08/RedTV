package com.eclipsesource.v8;

import java.util.concurrent.locks.ReentrantLock;

/** J2V8 binds a runtime to one thread; on Windows a plain re-entrant lock gives the same guarantee. */
public class V8Locker {
    private final ReentrantLock lock = new ReentrantLock();
    public void acquire() { lock.lock(); }
    public void release() { if (lock.isHeldByCurrentThread()) lock.unlock(); }
    public boolean hasLock() { return lock.isHeldByCurrentThread(); }
}
