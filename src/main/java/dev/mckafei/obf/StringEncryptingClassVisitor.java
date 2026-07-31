package dev.mckafei.obf;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Random;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.Label;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

final class StringEncryptingClassVisitor extends ClassVisitor {
    private final Random random;
    private final String owner;
    private final MethodTransformPlan transformPlan;
    private final TransformAudit audit;
    private final List<String> runtimeClasses;
    private final List<String> runtimeStringMethods;
    private final String runtimeIntMethod;
    private final String runtimeBootstrapMethod;
    private final NameTextRemapper textRemapper;
    private final boolean preserveConstructors;
    private final boolean allowOpaqueBranches;
    private int encryptedStrings;
    private int obfuscatedIntegers;
    private int opaqueBranches;

    StringEncryptingClassVisitor(
            int api,
            ClassVisitor delegate,
            String owner,
            MethodTransformPlan transformPlan,
            TransformAudit audit,
            Random random,
            List<String> runtimeClasses,
            List<String> runtimeStringMethods,
            String runtimeIntMethod,
            String runtimeBootstrapMethod,
            NameTextRemapper textRemapper,
            boolean preserveConstructors,
            boolean allowOpaqueBranches) {
        super(api, delegate);
        this.owner = owner;
        this.transformPlan = transformPlan;
        this.audit = audit;
        this.random = random;
        this.runtimeClasses = List.copyOf(runtimeClasses);
        this.runtimeStringMethods = List.copyOf(runtimeStringMethods);
        this.runtimeIntMethod = runtimeIntMethod;
        this.runtimeBootstrapMethod = runtimeBootstrapMethod;
        this.textRemapper = textRemapper;
        this.preserveConstructors = preserveConstructors;
        this.allowOpaqueBranches = allowOpaqueBranches;
    }

    int encryptedStrings() {
        return encryptedStrings;
    }

    int obfuscatedIntegers() {
        return obfuscatedIntegers;
    }

    int opaqueBranches() {
        return opaqueBranches;
    }

    @Override
    public MethodVisitor visitMethod(
            int access,
            String name,
            String descriptor,
            String signature,
            String[] exceptions) {
        MethodVisitor mv = super.visitMethod(access, name, descriptor, signature, exceptions);
        if (mv == null) {
            return mv;
        }
        if (preserveConstructors && name.equals("<init>")) {
            return mv;
        }
        if ((access & Opcodes.ACC_BRIDGE) != 0) {
            return mv;
        }
        MethodTransformDecision decision = transformPlan.decision(owner, name, descriptor);
        if (decision == null
                || (!decision.encryptConstants()
                && !decision.injectOpaqueBranch()
                && decision.risk() == RiskLevel.RED)) {
            return mv;
        }
        return new EncryptingMethodVisitor(api, access, name, descriptor, mv, decision);
    }

    private final class EncryptingMethodVisitor extends MethodVisitor {
        private final String name;
        private final String descriptor;
        private final MethodTransformDecision decision;
        private final boolean canInjectOpaqueBranch;

        EncryptingMethodVisitor(
                int api,
                int access,
                String name,
                String descriptor,
                MethodVisitor delegate,
                MethodTransformDecision decision) {
            super(api, delegate);
            this.name = name;
            this.descriptor = descriptor;
            this.decision = decision;
            this.canInjectOpaqueBranch = decision.injectOpaqueBranch()
                    && allowOpaqueBranches
                    && (access & (Opcodes.ACC_ABSTRACT | Opcodes.ACC_NATIVE)) == 0
                    && !name.equals("<init>");
        }

        @Override
        public void visitCode() {
            super.visitCode();
            if (canInjectOpaqueBranch) {
                emitOpaqueBranch();
            }
        }

        @Override
        public void visitInsn(int opcode) {
            Integer value = switch (opcode) {
                case Opcodes.ICONST_M1 -> -1;
                case Opcodes.ICONST_0 -> 0;
                case Opcodes.ICONST_1 -> 1;
                case Opcodes.ICONST_2 -> 2;
                case Opcodes.ICONST_3 -> 3;
                case Opcodes.ICONST_4 -> 4;
                case Opcodes.ICONST_5 -> 5;
                default -> null;
            };
            if (value != null) {
                if (decision.encryptConstants()) {
                    emitObfuscatedInt(value);
                } else {
                    super.visitInsn(opcode);
                }
                return;
            }
            super.visitInsn(opcode);
        }

        @Override
        public void visitIntInsn(int opcode, int operand) {
            if (decision.encryptConstants() && (opcode == Opcodes.BIPUSH || opcode == Opcodes.SIPUSH)) {
                emitObfuscatedInt(operand);
                return;
            }
            super.visitIntInsn(opcode, operand);
        }

        @Override
        public void visitVarInsn(int opcode, int varIndex) {
            super.visitVarInsn(opcode, varIndex);
        }

        @Override
        public void visitTypeInsn(int opcode, String type) {
            super.visitTypeInsn(opcode, type);
        }

        @Override
        public void visitFieldInsn(int opcode, String owner, String name, String descriptor) {
            super.visitFieldInsn(opcode, owner, name, descriptor);
        }

        @Override
        public void visitLdcInsn(Object value) {
            if (value instanceof String text) {
                String remapped = remapText(text);
                if (decision.encryptConstants() && !text.isEmpty()) {
                    if (emitDecryptedString(remapped)) {
                        return;
                    }
                }
                if (!remapped.equals(text)) {
                    super.visitLdcInsn(remapped);
                    return;
                }
            }
            if (decision.encryptConstants() && value instanceof Integer number) {
                emitObfuscatedInt(number);
                return;
            }
            super.visitLdcInsn(value);
        }

        @Override
        public void visitMethodInsn(int opcode, String owner, String name, String descriptor, boolean isInterface) {
            super.visitMethodInsn(opcode, owner, name, descriptor, isInterface);
        }

        @Override
        public void visitJumpInsn(int opcode, Label label) {
            super.visitJumpInsn(opcode, label);
        }

        @Override
        public void visitLabel(Label label) {
            super.visitLabel(label);
        }

        @Override
        public void visitIincInsn(int varIndex, int increment) {
            super.visitIincInsn(varIndex, increment);
        }

        @Override
        public void visitMaxs(int maxStack, int maxLocals) {
            super.visitMaxs(maxStack, maxLocals);
        }

        private boolean emitDecryptedString(String text) {
            int key = random.nextInt();
            int salt = random.nextInt();
            int variant = random.nextInt(runtimeStringMethods.size());
            String encrypted = encrypt(text, key, salt, variant);
            if (!fitsModifiedUtf8Constant(encrypted)) {
                return false;
            }
            super.visitLdcInsn(encrypted);
            emitObfuscatedInt(key);
            emitObfuscatedInt(salt);
            super.visitInvokeDynamicInsn(
                    runtimeStringMethods.get(variant),
                    "(Ljava/lang/String;II)Ljava/lang/String;",
                    bootstrapHandle(runtimeClasses.get(variant)),
                    runtimeStringMethods.get(variant));
            encryptedStrings++;
            audit.markString(owner, name, descriptor);
            return true;
        }

        private String remapText(String text) {
            return textRemapper.remap(text);
        }

        private void emitObfuscatedInt(int value) {
            int key = random.nextInt();
            int encrypted = encryptInt(value, key);
            emitRawInt(encrypted);
            emitRawInt(key);
            String runtimeClass = runtimeClasses.get(random.nextInt(runtimeClasses.size()));
            super.visitInvokeDynamicInsn(
                    runtimeIntMethod,
                    "(II)I",
                    bootstrapHandle(runtimeClass),
                    runtimeIntMethod);
            obfuscatedIntegers++;
            audit.markInteger(owner, name, descriptor);
        }

        private void emitOpaqueBranch() {
            Label ok = new Label();
            emitObfuscatedInt(0);
            super.visitJumpInsn(Opcodes.IFEQ, ok);
            super.visitTypeInsn(Opcodes.NEW, "java/lang/IllegalStateException");
            super.visitInsn(Opcodes.DUP);
            super.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/IllegalStateException", "<init>", "()V", false);
            super.visitInsn(Opcodes.ATHROW);
            super.visitLabel(ok);
            opaqueBranches++;
            audit.markOpaque(owner, name, descriptor);
        }

        private void emitRawInt(int value) {
            switch (value) {
                case -1 -> super.visitInsn(Opcodes.ICONST_M1);
                case 0 -> super.visitInsn(Opcodes.ICONST_0);
                case 1 -> super.visitInsn(Opcodes.ICONST_1);
                case 2 -> super.visitInsn(Opcodes.ICONST_2);
                case 3 -> super.visitInsn(Opcodes.ICONST_3);
                case 4 -> super.visitInsn(Opcodes.ICONST_4);
                case 5 -> super.visitInsn(Opcodes.ICONST_5);
                default -> {
                    if (value >= Byte.MIN_VALUE && value <= Byte.MAX_VALUE) {
                        super.visitIntInsn(Opcodes.BIPUSH, value);
                    } else if (value >= Short.MIN_VALUE && value <= Short.MAX_VALUE) {
                        super.visitIntInsn(Opcodes.SIPUSH, value);
                    } else {
                        super.visitLdcInsn(value);
                    }
                }
            }
        }

        private org.objectweb.asm.Handle bootstrapHandle(String runtimeClass) {
            return new org.objectweb.asm.Handle(
                    Opcodes.H_INVOKESTATIC,
                    runtimeClass,
                    runtimeBootstrapMethod,
                    "(Ljava/lang/invoke/MethodHandles$Lookup;Ljava/lang/String;Ljava/lang/invoke/MethodType;Ljava/lang/String;)Ljava/lang/invoke/CallSite;",
                    false);
        }

    }

    private static String encrypt(String text, int key, int salt, int variant) {
        byte[] data = text.getBytes(StandardCharsets.UTF_8);
        int state = key;
        for (int i = 0; i < data.length; i++) {
            state = nextStringState(state, variant);
            int encrypted = data[i] ^ stringKeyByte(state, variant);
            data[i] = (byte) (encrypted ^ transportMask(salt, i, variant));
        }
        return encodeBytes(data);
    }

    private static boolean fitsModifiedUtf8Constant(String text) {
        int bytes = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            bytes += c >= 1 && c <= 0x7f ? 1 : c <= 0x7ff ? 2 : 3;
            if (bytes > 65_535) {
                return false;
            }
        }
        return true;
    }

    private static int transportMask(int salt, int index, int variant) {
        int state = salt + index * transportMultiplier(variant);
        state = Integer.rotateLeft(state ^ transportConstant(variant), transportRotate(variant));
        state ^= salt >>> transportSaltShift(variant);
        return state >>> transportOutputShift(variant);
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

    private static int nextStringState(int state, int variant) {
        return switch (variant) {
            case 1 -> Integer.rotateLeft(state ^ 0x6d2b79f5, 7) + 0x9e3779b9;
            case 2 -> state * 1664525 + 1013904223;
            case 3 -> Integer.rotateLeft(state + 0x7f4a7c15, 11) ^ 0x85ebca6b;
            default -> state * 1103515245 + 12345;
        };
    }

    private static int stringKeyByte(int state, int variant) {
        return switch (variant) {
            case 1 -> state >>> 21;
            case 2 -> state >>> 24;
            case 3 -> state >>> 13;
            default -> state >>> 16;
        };
    }

    private static int encryptInt(int value, int key) {
        return value ^ intMask(key);
    }

    static int intMask(int key) {
        return (key * 0x45d9f3b) ^ (key >>> 16) ^ 0x7f4a7c15;
    }

    private static String encodeBytes(byte[] data) {
        String alphabet = NameGenerator.MOJIBAKE_ALPHABET;
        int base = alphabet.length();
        int baseSquared = base * base;
        StringBuilder out = new StringBuilder(data.length * 3);
        for (byte b : data) {
            int value = b & 0xff;
            out.append(alphabet.charAt(value % base));
            out.append(alphabet.charAt((value / base) % base));
            out.append(alphabet.charAt((value / baseSquared) % base));
        }
        return out.toString();
    }

}
