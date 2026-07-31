package dev.mckafei.obf;

import org.objectweb.asm.AnnotationVisitor;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.FieldVisitor;
import org.objectweb.asm.Handle;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.RecordComponentVisitor;
import org.objectweb.asm.TypePath;
import org.objectweb.asm.commons.ClassRemapper;
import org.objectweb.asm.commons.MethodRemapper;

final class AnnotationKeepingClassRemapper extends ClassRemapper {
    private final PlanRemapper planRemapper;

    AnnotationKeepingClassRemapper(ClassVisitor visitor, PlanRemapper planRemapper) {
        super(Opcodes.ASM9, visitor, planRemapper);
        this.planRemapper = planRemapper;
    }

    @Override
    public AnnotationVisitor visitAnnotation(String descriptor, boolean visible) {
        return cv.visitAnnotation(descriptor, visible);
    }

    @Override
    public AnnotationVisitor visitTypeAnnotation(int typeRef, TypePath typePath, String descriptor, boolean visible) {
        return cv.visitTypeAnnotation(typeRef, typePath, descriptor, visible);
    }

    @Override
    protected FieldVisitor createFieldRemapper(FieldVisitor fieldVisitor) {
        return new FieldVisitor(api, fieldVisitor) {
            @Override
            public AnnotationVisitor visitAnnotation(String descriptor, boolean visible) {
                return super.visitAnnotation(descriptor, visible);
            }

            @Override
            public AnnotationVisitor visitTypeAnnotation(int typeRef, TypePath typePath, String descriptor, boolean visible) {
                return super.visitTypeAnnotation(typeRef, typePath, descriptor, visible);
            }
        };
    }

    @Override
    protected MethodVisitor createMethodRemapper(MethodVisitor methodVisitor) {
        return new MethodRemapper(api, methodVisitor, remapper) {
            @Override
            public void visitInvokeDynamicInsn(
                    String name,
                    String descriptor,
                    Handle bootstrapMethodHandle,
                    Object... bootstrapMethodArguments) {
                Object[] mappedArguments = new Object[bootstrapMethodArguments.length];
                for (int i = 0; i < bootstrapMethodArguments.length; i++) {
                    mappedArguments[i] = remapper.mapValue(bootstrapMethodArguments[i]);
                }
                methodVisitor.visitInvokeDynamicInsn(
                        planRemapper.mapInvokeDynamicMethodName(
                                name,
                                descriptor,
                                bootstrapMethodHandle,
                                bootstrapMethodArguments),
                        remapper.mapMethodDesc(descriptor),
                        (Handle) remapper.mapValue(bootstrapMethodHandle),
                        mappedArguments);
            }

            @Override
            public AnnotationVisitor visitAnnotationDefault() {
                return methodVisitor.visitAnnotationDefault();
            }

            @Override
            public AnnotationVisitor visitAnnotation(String descriptor, boolean visible) {
                return methodVisitor.visitAnnotation(descriptor, visible);
            }

            @Override
            public AnnotationVisitor visitTypeAnnotation(int typeRef, TypePath typePath, String descriptor, boolean visible) {
                return methodVisitor.visitTypeAnnotation(typeRef, typePath, descriptor, visible);
            }

            @Override
            public AnnotationVisitor visitParameterAnnotation(int parameter, String descriptor, boolean visible) {
                return methodVisitor.visitParameterAnnotation(parameter, descriptor, visible);
            }

            @Override
            public AnnotationVisitor visitInsnAnnotation(int typeRef, TypePath typePath, String descriptor, boolean visible) {
                return methodVisitor.visitInsnAnnotation(typeRef, typePath, descriptor, visible);
            }

            @Override
            public AnnotationVisitor visitTryCatchAnnotation(
                    int typeRef,
                    TypePath typePath,
                    String descriptor,
                    boolean visible) {
                return methodVisitor.visitTryCatchAnnotation(typeRef, typePath, descriptor, visible);
            }

            @Override
            public AnnotationVisitor visitLocalVariableAnnotation(
                    int typeRef,
                    TypePath typePath,
                    org.objectweb.asm.Label[] start,
                    org.objectweb.asm.Label[] end,
                    int[] index,
                    String descriptor,
                    boolean visible) {
                return methodVisitor.visitLocalVariableAnnotation(typeRef, typePath, start, end, index, descriptor, visible);
            }
        };
    }

    @Override
    protected RecordComponentVisitor createRecordComponentRemapper(RecordComponentVisitor recordComponentVisitor) {
        return new RecordComponentVisitor(api, recordComponentVisitor) {
            @Override
            public AnnotationVisitor visitAnnotation(String descriptor, boolean visible) {
                return super.visitAnnotation(descriptor, visible);
            }

            @Override
            public AnnotationVisitor visitTypeAnnotation(int typeRef, TypePath typePath, String descriptor, boolean visible) {
                return super.visitTypeAnnotation(typeRef, typePath, descriptor, visible);
            }
        };
    }
}
