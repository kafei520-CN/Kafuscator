package dev.mckafei.obf;

import java.util.LinkedHashMap;
import java.util.Map;

final class MethodTransformPlan {
    private final Map<MemberKey, MethodTransformDecision> decisions = new LinkedHashMap<>();

    void add(MethodTransformDecision decision) {
        decisions.put(new MemberKey(decision.owner(), decision.name(), decision.desc()), decision);
    }

    MethodTransformDecision decision(String owner, String name, String desc) {
        return decisions.get(new MemberKey(owner, name, desc));
    }

    boolean hasAnyConstantEncryption() {
        for (MethodTransformDecision decision : decisions.values()) {
            if (decision.encryptConstants()) {
                return true;
            }
        }
        return false;
    }

    boolean hasAnyOpaqueBranch() {
        for (MethodTransformDecision decision : decisions.values()) {
            if (decision.injectOpaqueBranch()) {
                return true;
            }
        }
        return false;
    }

    boolean hasAnyFlattening() {
        for (MethodTransformDecision decision : decisions.values()) {
            if (decision.flattenControlFlow()) {
                return true;
            }
        }
        return false;
    }

    Iterable<MethodTransformDecision> decisions() {
        return decisions.values();
    }
}
