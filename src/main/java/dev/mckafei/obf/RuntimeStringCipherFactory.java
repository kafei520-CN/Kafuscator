package dev.mckafei.obf;

import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Label;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

final class RuntimeStringCipherFactory implements Opcodes {
    private RuntimeStringCipherFactory() {
    }

    static byte[] create(
            String internalName,
            String decodeMethodName,
            String intMethodName,
            String bootstrapMethodName,
            int variant) {
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS);
        cw.visit(V1_8, ACC_PUBLIC | ACC_FINAL | ACC_SUPER | ACC_SYNTHETIC, internalName, null, "java/lang/Object", null);

        String parserMethodName = decodeMethodName + "$";
        emitConstructor(cw);
        emitCharIndexMethod(cw, intMethodName);
        emitStringParserMethod(cw, internalName, parserMethodName, intMethodName, variant);
        emitStringDecodeMethod(cw, internalName, decodeMethodName, parserMethodName, variant);
        emitIntDecodeMethod(cw, intMethodName);
        emitBootstrapMethod(cw, internalName, bootstrapMethodName);

        cw.visitEnd();
        return cw.toByteArray();
    }

    private static void emitConstructor(ClassWriter cw) {
        MethodVisitor init = cw.visitMethod(ACC_PRIVATE, "<init>", "()V", null, null);
        init.visitCode();
        init.visitVarInsn(ALOAD, 0);
        init.visitMethodInsn(INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
        init.visitInsn(RETURN);
        init.visitMaxs(0, 0);
        init.visitEnd();
    }

    private static void emitStringDecodeMethod(
            ClassWriter cw,
            String owner,
            String name,
            String parserMethodName,
            int variant) {
        MethodVisitor mv = cw.visitMethod(
                ACC_PRIVATE | ACC_STATIC | ACC_SYNTHETIC,
                name,
                "(Ljava/lang/String;II)Ljava/lang/String;",
                null,
                null);
        mv.visitCode();

        mv.visitVarInsn(ALOAD, 0);
        mv.visitVarInsn(ILOAD, 2);
        mv.visitMethodInsn(INVOKESTATIC, owner, parserMethodName, "(Ljava/lang/String;I)[B", false);
        mv.visitVarInsn(ASTORE, 3);
        mv.visitInsn(ICONST_0);
        mv.visitVarInsn(ISTORE, 4);

        Label xorLoop = new Label();
        Label xorDone = new Label();
        mv.visitLabel(xorLoop);
        mv.visitVarInsn(ILOAD, 4);
        mv.visitVarInsn(ALOAD, 3);
        mv.visitInsn(ARRAYLENGTH);
        mv.visitJumpInsn(IF_ICMPGE, xorDone);

        emitNextStringState(mv, variant);
        mv.visitVarInsn(ISTORE, 1);

        mv.visitVarInsn(ALOAD, 3);
        mv.visitVarInsn(ILOAD, 4);
        mv.visitVarInsn(ALOAD, 3);
        mv.visitVarInsn(ILOAD, 4);
        mv.visitInsn(BALOAD);
        emitStringKeyByte(mv, variant);
        mv.visitInsn(IXOR);
        mv.visitInsn(I2B);
        mv.visitInsn(BASTORE);

        mv.visitIincInsn(4, 1);
        mv.visitJumpInsn(GOTO, xorLoop);

        mv.visitLabel(xorDone);
        mv.visitTypeInsn(NEW, "java/lang/String");
        mv.visitInsn(DUP);
        mv.visitVarInsn(ALOAD, 3);
        mv.visitFieldInsn(GETSTATIC, "java/nio/charset/StandardCharsets", "UTF_8", "Ljava/nio/charset/Charset;");
        mv.visitMethodInsn(INVOKESPECIAL, "java/lang/String", "<init>", "([BLjava/nio/charset/Charset;)V", false);
        mv.visitInsn(ARETURN);
        mv.visitMaxs(0, 0);
        mv.visitEnd();
    }

    private static void emitStringParserMethod(
            ClassWriter cw,
            String owner,
            String name,
            String charIndexMethodName,
            int variant) {
        MethodVisitor mv = cw.visitMethod(ACC_PRIVATE | ACC_STATIC | ACC_SYNTHETIC, name, "(Ljava/lang/String;I)[B", null, null);
        mv.visitCode();

        int base = NameGenerator.MOJIBAKE_ALPHABET.length();
        int baseSquared = base * base;

        mv.visitVarInsn(ALOAD, 0);
        mv.visitMethodInsn(INVOKEVIRTUAL, "java/lang/String", "length", "()I", false);
        mv.visitInsn(ICONST_3);
        mv.visitInsn(IDIV);
        mv.visitIntInsn(NEWARRAY, T_BYTE);
        mv.visitVarInsn(ASTORE, 2);
        mv.visitInsn(ICONST_0);
        mv.visitVarInsn(ISTORE, 3);

        Label decodeLoop = new Label();
        Label decodeDone = new Label();
        mv.visitLabel(decodeLoop);
        mv.visitVarInsn(ILOAD, 3);
        mv.visitVarInsn(ALOAD, 2);
        mv.visitInsn(ARRAYLENGTH);
        mv.visitJumpInsn(IF_ICMPGE, decodeDone);

        mv.visitVarInsn(ILOAD, 3);
        mv.visitInsn(ICONST_3);
        mv.visitInsn(IMUL);
        mv.visitVarInsn(ISTORE, 4);

        emitEncodedCharIndex(mv, owner, charIndexMethodName, 0, 4, 0);
        mv.visitVarInsn(ISTORE, 5);

        mv.visitVarInsn(ILOAD, 5);
        emitEncodedCharIndex(mv, owner, charIndexMethodName, 0, 4, 1);
        pushInt(mv, base);
        mv.visitInsn(IMUL);
        mv.visitInsn(IADD);
        emitEncodedCharIndex(mv, owner, charIndexMethodName, 0, 4, 2);
        pushInt(mv, baseSquared);
        mv.visitInsn(IMUL);
        mv.visitInsn(IADD);
        mv.visitVarInsn(ISTORE, 5);

        mv.visitVarInsn(ALOAD, 2);
        mv.visitVarInsn(ILOAD, 3);
        mv.visitVarInsn(ILOAD, 5);
        emitTransportMask(mv, 1, 3, variant);
        mv.visitInsn(IXOR);
        mv.visitInsn(I2B);
        mv.visitInsn(BASTORE);
        mv.visitIincInsn(3, 1);
        mv.visitJumpInsn(GOTO, decodeLoop);

        mv.visitLabel(decodeDone);
        mv.visitVarInsn(ALOAD, 2);
        mv.visitInsn(ARETURN);
        mv.visitMaxs(0, 0);
        mv.visitEnd();
    }

    private static void emitEncodedCharIndex(
            MethodVisitor mv,
            String owner,
            String methodName,
            int textLocal,
            int offsetLocal,
            int offset) {
        mv.visitVarInsn(ALOAD, textLocal);
        mv.visitVarInsn(ILOAD, offsetLocal);
        if (offset == 1) {
            mv.visitInsn(ICONST_1);
            mv.visitInsn(IADD);
        } else if (offset == 2) {
            mv.visitInsn(ICONST_2);
            mv.visitInsn(IADD);
        }
        mv.visitMethodInsn(INVOKEVIRTUAL, "java/lang/String", "charAt", "(I)C", false);
        mv.visitMethodInsn(INVOKESTATIC, owner, methodName, "(I)I", false);
    }

    private static void emitCharIndexMethod(ClassWriter cw, String name) {
        MethodVisitor mv = cw.visitMethod(ACC_PRIVATE | ACC_STATIC | ACC_SYNTHETIC, name, "(I)I", null, null);
        mv.visitCode();

        String alphabet = NameGenerator.MOJIBAKE_ALPHABET;
        int[] keys = new int[alphabet.length()];
        int[] values = new int[alphabet.length()];
        Label[] labels = new Label[alphabet.length()];
        for (int i = 0; i < alphabet.length(); i++) {
            keys[i] = alphabet.charAt(i);
            values[i] = i;
            labels[i] = new Label();
        }
        for (int i = 1; i < keys.length; i++) {
            int key = keys[i];
            int value = values[i];
            Label label = labels[i];
            int j = i - 1;
            while (j >= 0 && keys[j] > key) {
                keys[j + 1] = keys[j];
                values[j + 1] = values[j];
                labels[j + 1] = labels[j];
                j--;
            }
            keys[j + 1] = key;
            values[j + 1] = value;
            labels[j + 1] = label;
        }

        Label fallback = new Label();
        mv.visitVarInsn(ILOAD, 0);
        mv.visitLookupSwitchInsn(fallback, keys, labels);
        for (int i = 0; i < labels.length; i++) {
            mv.visitLabel(labels[i]);
            pushInt(mv, values[i]);
            mv.visitInsn(IRETURN);
        }
        mv.visitLabel(fallback);
        mv.visitInsn(ICONST_M1);
        mv.visitInsn(IRETURN);
        mv.visitMaxs(0, 0);
        mv.visitEnd();
    }

    private static void emitIntDecodeMethod(ClassWriter cw, String name) {
        MethodVisitor mv = cw.visitMethod(ACC_PRIVATE | ACC_STATIC | ACC_SYNTHETIC, name, "(II)I", null, null);
        mv.visitCode();
        mv.visitVarInsn(ILOAD, 0);
        mv.visitVarInsn(ILOAD, 1);
        pushInt(mv, 0x45d9f3b);
        mv.visitInsn(IMUL);
        mv.visitVarInsn(ILOAD, 1);
        mv.visitIntInsn(BIPUSH, 16);
        mv.visitInsn(IUSHR);
        mv.visitInsn(IXOR);
        pushInt(mv, 0x7f4a7c15);
        mv.visitInsn(IXOR);
        mv.visitInsn(IXOR);
        mv.visitInsn(IRETURN);
        mv.visitMaxs(0, 0);
        mv.visitEnd();
    }

    private static void emitBootstrapMethod(ClassWriter cw, String owner, String name) {
        MethodVisitor mv = cw.visitMethod(
                ACC_PUBLIC | ACC_STATIC | ACC_SYNTHETIC,
                name,
                "(Ljava/lang/invoke/MethodHandles$Lookup;Ljava/lang/String;Ljava/lang/invoke/MethodType;Ljava/lang/String;)Ljava/lang/invoke/CallSite;",
                null,
                new String[] {"java/lang/Throwable"});
        mv.visitCode();
        mv.visitMethodInsn(INVOKESTATIC, "java/lang/invoke/MethodHandles", "lookup", "()Ljava/lang/invoke/MethodHandles$Lookup;", false);
        mv.visitLdcInsn(org.objectweb.asm.Type.getObjectType(owner));
        mv.visitVarInsn(ALOAD, 3);
        mv.visitVarInsn(ALOAD, 2);
        mv.visitMethodInsn(
                INVOKEVIRTUAL,
                "java/lang/invoke/MethodHandles$Lookup",
                "findStatic",
                "(Ljava/lang/Class;Ljava/lang/String;Ljava/lang/invoke/MethodType;)Ljava/lang/invoke/MethodHandle;",
                false);
        mv.visitVarInsn(ASTORE, 4);
        mv.visitTypeInsn(NEW, "java/lang/invoke/ConstantCallSite");
        mv.visitInsn(DUP);
        mv.visitVarInsn(ALOAD, 4);
        mv.visitMethodInsn(
                INVOKESPECIAL,
                "java/lang/invoke/ConstantCallSite",
                "<init>",
                "(Ljava/lang/invoke/MethodHandle;)V",
                false);
        mv.visitInsn(ARETURN);
        mv.visitMaxs(0, 0);
        mv.visitEnd();
    }

    private static void emitNextStringState(MethodVisitor mv, int variant) {
        switch (variant) {
            case 1 -> {
                mv.visitVarInsn(ILOAD, 1);
                pushInt(mv, 0x6d2b79f5);
                mv.visitInsn(IXOR);
                mv.visitIntInsn(BIPUSH, 7);
                mv.visitMethodInsn(INVOKESTATIC, "java/lang/Integer", "rotateLeft", "(II)I", false);
                pushInt(mv, 0x9e3779b9);
                mv.visitInsn(IADD);
            }
            case 2 -> {
                mv.visitVarInsn(ILOAD, 1);
                pushInt(mv, 1664525);
                mv.visitInsn(IMUL);
                pushInt(mv, 1013904223);
                mv.visitInsn(IADD);
            }
            case 3 -> {
                mv.visitVarInsn(ILOAD, 1);
                pushInt(mv, 0x7f4a7c15);
                mv.visitInsn(IADD);
                mv.visitIntInsn(BIPUSH, 11);
                mv.visitMethodInsn(INVOKESTATIC, "java/lang/Integer", "rotateLeft", "(II)I", false);
                pushInt(mv, 0x85ebca6b);
                mv.visitInsn(IXOR);
            }
            default -> {
                mv.visitVarInsn(ILOAD, 1);
                pushInt(mv, 1103515245);
                mv.visitInsn(IMUL);
                pushInt(mv, 12345);
                mv.visitInsn(IADD);
            }
        }
    }

    private static void emitStringKeyByte(MethodVisitor mv, int variant) {
        mv.visitVarInsn(ILOAD, 1);
        pushInt(mv, switch (variant) {
            case 1 -> 21;
            case 2 -> 24;
            case 3 -> 13;
            default -> 16;
        });
        mv.visitInsn(IUSHR);
    }

    private static void emitTransportMask(MethodVisitor mv, int saltLocal, int indexLocal, int variant) {
        mv.visitVarInsn(ILOAD, saltLocal);
        mv.visitVarInsn(ILOAD, indexLocal);
        pushInt(mv, transportMultiplier(variant));
        mv.visitInsn(IMUL);
        mv.visitInsn(IADD);
        pushInt(mv, transportConstant(variant));
        mv.visitInsn(IXOR);
        pushInt(mv, transportRotate(variant));
        mv.visitMethodInsn(INVOKESTATIC, "java/lang/Integer", "rotateLeft", "(II)I", false);
        mv.visitVarInsn(ILOAD, saltLocal);
        pushInt(mv, transportSaltShift(variant));
        mv.visitInsn(IUSHR);
        mv.visitInsn(IXOR);
        pushInt(mv, transportOutputShift(variant));
        mv.visitInsn(IUSHR);
    }

    private static int transportMultiplier(int variant) {
        return switch (variant) {
            case 1 -> 0x7feb352d;
            case 2 -> 0x846ca68b;
            case 3 -> 0x165667b1;
            default -> 0x9e3779b9;
        };
    }

    private static int transportConstant(int variant) {
        return switch (variant) {
            case 1 -> 0x85ebca6b;
            case 2 -> 0xc2b2ae35;
            case 3 -> 0x27d4eb2f;
            default -> 0x6d2b79f5;
        };
    }

    private static int transportRotate(int variant) {
        return switch (variant) {
            case 1 -> 9;
            case 2 -> 15;
            case 3 -> 21;
            default -> 5;
        };
    }

    private static int transportSaltShift(int variant) {
        return switch (variant) {
            case 1 -> 11;
            case 2 -> 17;
            case 3 -> 7;
            default -> 13;
        };
    }

    private static int transportOutputShift(int variant) {
        return switch (variant) {
            case 1 -> 19;
            case 2 -> 23;
            case 3 -> 15;
            default -> 21;
        };
    }

    private static void pushInt(MethodVisitor mv, int value) {
        switch (value) {
            case -1 -> mv.visitInsn(ICONST_M1);
            case 0 -> mv.visitInsn(ICONST_0);
            case 1 -> mv.visitInsn(ICONST_1);
            case 2 -> mv.visitInsn(ICONST_2);
            case 3 -> mv.visitInsn(ICONST_3);
            case 4 -> mv.visitInsn(ICONST_4);
            case 5 -> mv.visitInsn(ICONST_5);
            default -> {
                if (value >= Byte.MIN_VALUE && value <= Byte.MAX_VALUE) {
                    mv.visitIntInsn(BIPUSH, value);
                } else if (value >= Short.MIN_VALUE && value <= Short.MAX_VALUE) {
                    mv.visitIntInsn(SIPUSH, value);
                } else {
                    mv.visitLdcInsn(value);
                }
            }
        }
    }
}
