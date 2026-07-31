package dev.mckafei.obf;

import java.io.BufferedWriter;
import java.io.IOException;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

final class ContractValidationReport {
    private final ContractVerificationMode mode;
    private final List<Attempt> attempts = new ArrayList<>();
    private OutputContractVerifier.OutputValidationSummary outputValidation;

    ContractValidationReport(ContractVerificationMode mode) {
        this.mode = mode;
    }

    void record(int round, ContractValidationResult result) {
        attempts.add(new Attempt(round, result.findings()));
    }

    void recordOutputValidation(OutputContractVerifier.OutputValidationSummary value) {
        outputValidation = value;
    }

    void write(BufferedWriter out) throws IOException {
        out.write("[contract-validation]");
        out.newLine();
        out.write("mode=" + mode.cliName() + " rounds=" + attempts.size());
        out.newLine();
        for (Attempt attempt : attempts) {
            Map<ContractValidationResult.Status, Integer> counts = new EnumMap<>(ContractValidationResult.Status.class);
            for (ContractValidationResult.Status status : ContractValidationResult.Status.values()) {
                counts.put(status, 0);
            }
            for (ContractValidationResult.Finding finding : attempt.findings()) {
                counts.computeIfPresent(finding.status(), (ignored, count) -> count + 1);
            }
            out.write("round=" + attempt.round()
                    + " verified=" + counts.get(ContractValidationResult.Status.VERIFIED)
                    + " " + protectionLabel() + "=" + counts.get(ContractValidationResult.Status.PROTECTED)
                    + " unproven=" + counts.get(ContractValidationResult.Status.UNPROVEN)
                    + " failed=" + counts.get(ContractValidationResult.Status.FAILED));
            out.newLine();
            writeKindCounts(out, attempt.round(), "verified", attempt.findings(), ContractValidationResult.Status.VERIFIED);
            writeKindCounts(out, attempt.round(), "unproven", attempt.findings(), ContractValidationResult.Status.UNPROVEN);
            for (ContractValidationResult.Finding finding : attempt.findings()) {
                if (finding.status() == ContractValidationResult.Status.VERIFIED
                        || (finding.status() == ContractValidationResult.Status.UNPROVEN
                        && finding.kind().equals("lambda"))) {
                    continue;
                }
                out.write("round=" + attempt.round()
                        + " status=" + statusLabel(finding.status())
                        + " kind=" + finding.kind()
                        + " owner=" + finding.owner()
                        + " member=" + valueOrNone(finding.member())
                        + " detail=" + finding.detail());
                out.newLine();
            }
        }
        if (outputValidation != null && outputValidation.serviceContracts() > 0) {
            out.write("output service-loader=verified contracts=" + outputValidation.serviceContracts());
            out.newLine();
        }
        if (outputValidation != null && outputValidation.lambdaContracts() > 0) {
            out.write("output lambda=verified contracts=" + outputValidation.lambdaContracts());
            out.newLine();
        }
        if (outputValidation != null && outputValidation.virtualDispatchContracts() > 0) {
            out.write("output interface-dispatch=verified contracts=" + outputValidation.virtualDispatchContracts());
            out.newLine();
        }
        out.newLine();
    }

    private static void writeKindCounts(
            BufferedWriter out,
            int round,
            String label,
            List<ContractValidationResult.Finding> findings,
            ContractValidationResult.Status status) throws IOException {
        Map<String, Integer> counts = new TreeMap<>();
        for (ContractValidationResult.Finding finding : findings) {
            if (finding.status() == status) {
                counts.merge(finding.kind(), 1, Integer::sum);
            }
        }
        if (counts.isEmpty()) {
            return;
        }
        StringBuilder value = new StringBuilder();
        for (Map.Entry<String, Integer> entry : counts.entrySet()) {
            if (!value.isEmpty()) {
                value.append(',');
            }
            value.append(entry.getKey()).append('=').append(entry.getValue());
        }
        out.write("round=" + round + " " + label + "-kinds=" + value);
        out.newLine();
    }

    private static String valueOrNone(String value) {
        return value == null || value.isEmpty() ? "none" : value;
    }

    private String protectionLabel() {
        return mode == ContractVerificationMode.ENFORCE ? "protected" : "suggested";
    }

    private String statusLabel(ContractValidationResult.Status status) {
        if (status == ContractValidationResult.Status.PROTECTED && mode != ContractVerificationMode.ENFORCE) {
            return "suggested";
        }
        return status.name().toLowerCase();
    }

    private record Attempt(int round, List<ContractValidationResult.Finding> findings) {
    }
}
