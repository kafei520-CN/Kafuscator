package com.guardroot;

public final class PackageGuardCaller {
    private PackageGuardCaller() {
    }

    public static String touch() {
        return PackageGuardedAccess.touch();
    }
}
