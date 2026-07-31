package dev.mckafei.obf;

import java.util.List;
import org.objectweb.asm.Handle;

record LambdaCallSite(
        String enclosingMethodName,
        String enclosingMethodDesc,
        String invokedName,
        String invokedDesc,
        Handle bootstrapMethod,
        List<Object> bootstrapArguments) {
}
