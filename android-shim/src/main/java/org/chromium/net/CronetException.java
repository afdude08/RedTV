package org.chromium.net;

import java.io.IOException;

/** Shim: Cronet's base exception. Cronet isn't used on Windows, but the engine's error code checks for its exceptions. */
public abstract class CronetException extends IOException {
    protected CronetException(String message, Throwable cause) {
        super(message, cause);
    }
}
