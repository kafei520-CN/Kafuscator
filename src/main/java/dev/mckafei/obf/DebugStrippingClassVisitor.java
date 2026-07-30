package dev.mckafei.obf;

import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.Label;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

final class DebugStrippingClassVisitor extends ClassVisitor {
    private final boolean keepConstructorLineNumbers;
    private final boolean keepBridgeLineNumbers;

    DebugStrippingClassVisitor(
            int api,
            ClassVisitor delegate,
            boolean keepConstructorLineNumbers,
            boolean keepBridgeLineNumbers) {
        super(api, delegate);
        this.keepConstructorLineNumbers = keepConstructorLineNumbers;
        this.keepBridgeLineNumbers = keepBridgeLineNumbers;
    }

    @Override
    public void visitSource(String source, String debug) {
    }

    @Override
    public MethodVisitor visitMethod(
            int access,
            String name,
            String descriptor,
            String signature,
            String[] exceptions) {
        MethodVisitor delegate = super.visitMethod(access, name, descriptor, signature, exceptions);
        if (delegate == null) {
            return null;
        }

        boolean keepLineNumbers = (keepConstructorLineNumbers && name.equals("<init>"))
                || (keepBridgeLineNumbers && (access & Opcodes.ACC_BRIDGE) != 0);
        return new MethodVisitor(api, delegate) {
            @Override
            public void visitLineNumber(int line, Label start) {
                if (keepLineNumbers) {
                    super.visitLineNumber(line, start);
                }
            }

            @Override
            public void visitLocalVariable(
                    String name,
                    String descriptor,
                    String signature,
                    Label start,
                    Label end,
                    int index) {
            }

            @Override
            public org.objectweb.asm.AnnotationVisitor visitLocalVariableAnnotation(
                    int typeRef,
                    org.objectweb.asm.TypePath typePath,
                    Label[] start,
                    Label[] end,
                    int[] index,
                    String descriptor,
                    boolean visible) {
                return null;
            }
        };
    }
}
