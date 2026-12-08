package com.liskovsoft.sharedutils;

/** Windows replacement for the Android-generated BuildConfig of sharedutils. */
public final class BuildConfig {
    public static final boolean DEBUG = Boolean.getBoolean("smarttube.debug");
    public static final String LIBRARY_PACKAGE_NAME = "com.liskovsoft.sharedutils";
    public static final String BUILD_TYPE = DEBUG ? "debug" : "release";
}
