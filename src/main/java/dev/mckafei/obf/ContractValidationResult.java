package dev.mckafei.obf;

import java.util.ArrayList;
import java.util.List;

final class ContractValidationResult {
    enum Status {
        VERIFIED,
        PROTECTED,
        UNPROVEN,
        FAILED
    }

    record Finding(Status status, String kind, String owner, String member, String detail) {
    }

    private final ProtectionSet suggestedProtections = new ProtectionSet();
    private final List<Finding> findings = new ArrayList<>();

    void verified(String kind, String owner, String member) {
        findings.add(new Finding(Status.VERIFIED, kind, owner, member, "ok"));
    }

    void protectedClass(String kind, String owner, String detail) {
        suggestedProtections.addClass(owner);
        findings.add(new Finding(Status.PROTECTED, kind, owner, "", detail));
    }

    void protectedMethod(String kind, MemberKey method, String detail) {
        suggestedProtections.addMethod(method);
        suggestedProtections.addTransformMethod(method);
        findings.add(new Finding(Status.PROTECTED, kind, method.owner(), method.name() + method.desc(), detail));
    }

    void unproven(String kind, String owner, String member, String detail) {
        findings.add(new Finding(Status.UNPROVEN, kind, owner, member, detail));
    }

    void failed(String kind, String owner, String member, String detail) {
        findings.add(new Finding(Status.FAILED, kind, owner, member, detail));
    }

    ProtectionSet suggestedProtections() {
        return suggestedProtections;
    }

    List<Finding> findings() {
        return List.copyOf(findings);
    }

    boolean requiresReplan() {
        return suggestedProtections.size() > 0;
    }

    boolean hasFailures() {
        return findings.stream().anyMatch(finding -> finding.status() == Status.FAILED);
    }
}
