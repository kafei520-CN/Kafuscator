package com.guardroot;

final class PackageGuardedAccess {
    private static final StackWalker WALKER = StackWalker.getInstance(StackWalker.Option.RETAIN_CLASS_REFERENCE);

    private PackageGuardedAccess() {
    }

    static String touch() {
        if (!WALKER.getCallerClass().getPackageName().startsWith("com.guardroot")) {
            throw new UnsupportedOperationException("package guard failed");
        }
        return "guarded";
    }
}
