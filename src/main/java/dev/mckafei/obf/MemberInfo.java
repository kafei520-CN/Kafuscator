package dev.mckafei.obf;

import org.objectweb.asm.Opcodes;

record MemberInfo(String name, String desc, int access) {
    boolean isPrivate() {
        return (access & Opcodes.ACC_PRIVATE) != 0;
    }

    boolean isPublic() {
        return (access & Opcodes.ACC_PUBLIC) != 0;
    }

    boolean isProtected() {
        return (access & Opcodes.ACC_PROTECTED) != 0;
    }

    boolean isStatic() {
        return (access & Opcodes.ACC_STATIC) != 0;
    }

    boolean isNative() {
        return (access & Opcodes.ACC_NATIVE) != 0;
    }

    boolean isBridge() {
        return (access & Opcodes.ACC_BRIDGE) != 0;
    }

    boolean isAbstract() {
        return (access & Opcodes.ACC_ABSTRACT) != 0;
    }

    boolean isEnumConstant() {
        return (access & Opcodes.ACC_ENUM) != 0;
    }
}
