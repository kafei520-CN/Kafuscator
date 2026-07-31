package dev.mckafei.obf;

import java.util.List;

record MethodTransformDecision(
        String owner,
        String name,
        String desc,
        RiskLevel risk,
        List<String> reasons,
        boolean encryptConstants,
        boolean injectOpaqueBranch,
        boolean flattenControlFlow) {
    MethodTransformDecision {
        reasons = List.copyOf(reasons);
    }
}
