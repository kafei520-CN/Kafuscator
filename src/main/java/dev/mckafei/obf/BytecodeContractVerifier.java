package dev.mckafei.obf;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.analysis.Analyzer;
import org.objectweb.asm.tree.analysis.AnalyzerException;
import org.objectweb.asm.tree.analysis.BasicValue;
import org.objectweb.asm.tree.analysis.BasicVerifier;

final class BytecodeContractVerifier {
    private BytecodeContractVerifier() {
    }

    static void verify(String expectedOwner, byte[] bytes) {
        ClassNode node = new ClassNode();
        new ClassReader(bytes).accept(node, ClassReader.EXPAND_FRAMES);
        if (!node.name.equals(expectedOwner)) {
            throw new IllegalStateException("Transformed class owner mismatch: " + expectedOwner + " -> " + node.name);
        }

        for (MethodNode method : node.methods) {
            if ((method.access & (Opcodes.ACC_ABSTRACT | Opcodes.ACC_NATIVE)) != 0) {
                continue;
            }
            try {
                new Analyzer<BasicValue>(new BasicVerifier()).analyze(node.name, method);
            } catch (AnalyzerException | RuntimeException ex) {
                throw new IllegalStateException(
                        "Bytecode contract failed for " + node.name + "." + method.name + method.desc + ": "
                                + ex.getMessage(),
                        ex);
            }
        }
    }
}
