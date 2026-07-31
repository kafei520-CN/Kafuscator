package dev.mckafei.obf;

import java.util.Random;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.JumpInsnNode;
import org.objectweb.asm.tree.LabelNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.LookupSwitchInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.VarInsnNode;

final class ControlFlowFlatteningClassVisitor extends ClassVisitor {
    private final String owner;
    private final MethodTransformPlan transformPlan;
    private final TransformAudit audit;
    private final Random random;
    private int flattenedMethods;

    ControlFlowFlatteningClassVisitor(
            int api,
            ClassVisitor delegate,
            String owner,
            MethodTransformPlan transformPlan,
            TransformAudit audit,
            Random random) {
        super(api, delegate);
        this.owner = owner;
        this.transformPlan = transformPlan;
        this.audit = audit;
        this.random = random;
    }

    int flattenedMethods() {
        return flattenedMethods;
    }

    @Override
    public MethodVisitor visitMethod(
            int access,
            String name,
            String descriptor,
            String signature,
            String[] exceptions) {
        MethodVisitor delegate = super.visitMethod(access, name, descriptor, signature, exceptions);
        MethodTransformDecision decision = transformPlan.decision(owner, name, descriptor);
        if (delegate == null
                || decision == null
                || !decision.flattenControlFlow()
                || !canConsider(access, name)) {
            return delegate;
        }

        return new MethodNode(api, access, name, descriptor, signature, exceptions) {
            @Override
            public void visitEnd() {
                if (canFlatten(this)) {
                    flatten(this, random);
                    flattenedMethods++;
                    audit.markFlattened(owner, name, descriptor);
                }
                accept(delegate);
            }
        };
    }

    private static boolean canConsider(int access, String name) {
        return (access & (Opcodes.ACC_ABSTRACT | Opcodes.ACC_NATIVE | Opcodes.ACC_BRIDGE)) == 0
                && !name.equals("<init>")
                && !name.equals("<clinit>");
    }

    private static boolean canFlatten(MethodNode method) {
        if (method.instructions == null || method.instructions.size() == 0) {
            return false;
        }
        if (method.tryCatchBlocks != null && !method.tryCatchBlocks.isEmpty()) {
            return false;
        }
        for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; insn = insn.getNext()) {
            int opcode = insn.getOpcode();
            if (opcode == Opcodes.RET || opcode == Opcodes.JSR) {
                return false;
            }
            if (opcode >= 0) {
                return true;
            }
        }
        return false;
    }

    private static void flatten(MethodNode method, Random random) {
        int baseKey = random.nextInt() & 0x7fffff00;
        int firstKey = baseKey + 1;
        int secondKey = baseKey + 2;
        int realKey = baseKey + 3;

        int stateLocal = method.maxLocals;
        method.maxLocals++;

        LabelNode dispatch = new LabelNode();
        LabelNode firstDummy = new LabelNode();
        LabelNode secondDummy = new LabelNode();
        LabelNode real = new LabelNode();
        LabelNode fallback = new LabelNode();

        InsnList original = method.instructions;
        InsnList flattened = new InsnList();
        flattened.add(pushInt(firstKey));
        flattened.add(new VarInsnNode(Opcodes.ISTORE, stateLocal));
        flattened.add(dispatch);
        flattened.add(new VarInsnNode(Opcodes.ILOAD, stateLocal));
        flattened.add(new LookupSwitchInsnNode(
                fallback,
                new int[] {firstKey, secondKey, realKey},
                new LabelNode[] {firstDummy, secondDummy, real}));

        flattened.add(firstDummy);
        flattened.add(pushInt(secondKey));
        flattened.add(new VarInsnNode(Opcodes.ISTORE, stateLocal));
        flattened.add(new JumpInsnNode(Opcodes.GOTO, dispatch));

        flattened.add(secondDummy);
        flattened.add(pushInt(realKey));
        flattened.add(new VarInsnNode(Opcodes.ISTORE, stateLocal));
        flattened.add(new JumpInsnNode(Opcodes.GOTO, dispatch));

        flattened.add(fallback);
        flattened.add(new JumpInsnNode(Opcodes.GOTO, real));
        flattened.add(real);
        flattened.add(original);

        method.instructions = flattened;
        method.maxStack = Math.max(method.maxStack, 1);
    }

    private static AbstractInsnNode pushInt(int value) {
        return new LdcInsnNode(value);
    }
}
