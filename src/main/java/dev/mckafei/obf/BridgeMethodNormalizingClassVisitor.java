package dev.mckafei.obf;

import java.util.List;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.LabelNode;
import org.objectweb.asm.tree.MethodNode;

final class BridgeMethodNormalizingClassVisitor extends ClassVisitor {
    BridgeMethodNormalizingClassVisitor(int api, ClassVisitor delegate) {
        super(api, delegate);
    }

    @Override
    public MethodVisitor visitMethod(
            int access,
            String name,
            String descriptor,
            String signature,
            String[] exceptions) {
        MethodVisitor delegate = super.visitMethod(access, name, descriptor, signature, exceptions);
        if (delegate == null || (access & Opcodes.ACC_BRIDGE) == 0) {
            return delegate;
        }
        if ((access & (Opcodes.ACC_ABSTRACT | Opcodes.ACC_NATIVE)) != 0) {
            return delegate;
        }

        return new MethodNode(api, access, name, descriptor, signature, exceptions) {
            @Override
            public void visitEnd() {
                normalizeBridgeMethod(this);
                accept(delegate);
            }
        };
    }

    private static void normalizeBridgeMethod(MethodNode method) {
        if (!isEmpty(method.tryCatchBlocks)
                || !isEmpty(method.visibleLocalVariableAnnotations)
                || !isEmpty(method.invisibleLocalVariableAnnotations)) {
            return;
        }

        method.localVariables = null;
        AbstractInsnNode last = method.instructions.getLast();
        while (last instanceof LabelNode) {
            AbstractInsnNode previous = last.getPrevious();
            method.instructions.remove(last);
            last = previous;
        }
    }

    private static boolean isEmpty(List<?> values) {
        return values == null || values.isEmpty();
    }
}
