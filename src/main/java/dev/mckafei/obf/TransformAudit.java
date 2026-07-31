package dev.mckafei.obf;

import java.io.BufferedWriter;
import java.io.IOException;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

final class TransformAudit {
    private final Map<String, ClassRecord> classes = new TreeMap<>();
    private final Map<String, MethodRecord> methods = new TreeMap<>();

    void recordClass(String owner, ClassRisk risk) {
        classes.putIfAbsent(owner, new ClassRecord(owner, risk.level(), String.join(",", risk.reasons())));
    }

    void recordMethodPlan(MethodTransformDecision decision) {
        String key = methodKey(decision.owner(), decision.name(), decision.desc());
        methods.putIfAbsent(key, new MethodRecord(
                decision.owner(),
                decision.name(),
                decision.desc(),
                decision.risk(),
                String.join(",", decision.reasons()),
                decision.encryptConstants(),
                decision.injectOpaqueBranch(),
                decision.flattenControlFlow()));
    }

    void markString(String owner, String name, String desc) {
        mark(owner, name, desc, "string");
    }

    void markInteger(String owner, String name, String desc) {
        mark(owner, name, desc, "int");
    }

    void markOpaque(String owner, String name, String desc) {
        mark(owner, name, desc, "opaque");
    }

    void markFlattened(String owner, String name, String desc) {
        mark(owner, name, desc, "flatten");
    }

    private void mark(String owner, String name, String desc, String transform) {
        MethodRecord record = methods.get(methodKey(owner, name, desc));
        if (record != null) {
            record.actualTransforms.add(transform);
        }
    }

    int greenClasses() {
        return countClasses(RiskLevel.GREEN);
    }

    int yellowClasses() {
        return countClasses(RiskLevel.YELLOW);
    }

    int redClasses() {
        return countClasses(RiskLevel.RED);
    }

    int greenMethods() {
        return countMethods(RiskLevel.GREEN);
    }

    int yellowMethods() {
        return countMethods(RiskLevel.YELLOW);
    }

    int redMethods() {
        return countMethods(RiskLevel.RED);
    }

    void write(BufferedWriter out) throws IOException {
        out.write("[risk-classes]");
        out.newLine();
        for (ClassRecord record : classes.values()) {
            out.write(record.owner + " risk=" + record.risk + " reasons=" + valueOrNone(record.reasons));
            out.newLine();
        }
        out.newLine();

        out.write("[risk-methods]");
        out.newLine();
        for (MethodRecord record : methods.values()) {
            out.write(record.owner
                    + "."
                    + record.name
                    + record.desc
                    + " risk="
                    + record.risk
                    + " planned="
                    + plannedTransforms(record)
                    + " actual="
                    + actualTransforms(record)
                    + " reasons="
                    + valueOrNone(record.reasons));
            out.newLine();
        }
        out.newLine();
    }

    private int countClasses(RiskLevel level) {
        int count = 0;
        for (ClassRecord record : classes.values()) {
            if (record.risk == level) {
                count++;
            }
        }
        return count;
    }

    private int countMethods(RiskLevel level) {
        int count = 0;
        for (MethodRecord record : methods.values()) {
            if (record.risk == level) {
                count++;
            }
        }
        return count;
    }

    private static String plannedTransforms(MethodRecord record) {
        Set<String> planned = new TreeSet<>();
        if (record.plannedConstants) {
            planned.add("constants");
        }
        if (record.plannedOpaque) {
            planned.add("opaque");
        }
        if (record.plannedFlatten) {
            planned.add("flatten");
        }
        return planned.isEmpty() ? "none" : String.join(",", planned);
    }

    private static String actualTransforms(MethodRecord record) {
        return record.actualTransforms.isEmpty() ? "none" : String.join(",", record.actualTransforms);
    }

    private static String valueOrNone(String value) {
        return value == null || value.isEmpty() ? "none" : value;
    }

    private static String methodKey(String owner, String name, String desc) {
        return owner + "\u0000" + name + "\u0000" + desc;
    }

    private record ClassRecord(String owner, RiskLevel risk, String reasons) {
    }

    private static final class MethodRecord {
        final String owner;
        final String name;
        final String desc;
        final RiskLevel risk;
        final String reasons;
        final boolean plannedConstants;
        final boolean plannedOpaque;
        final boolean plannedFlatten;
        final Set<String> actualTransforms = new TreeSet<>();

        MethodRecord(
                String owner,
                String name,
                String desc,
                RiskLevel risk,
                String reasons,
                boolean plannedConstants,
                boolean plannedOpaque,
                boolean plannedFlatten) {
            this.owner = owner;
            this.name = name;
            this.desc = desc;
            this.risk = risk;
            this.reasons = reasons;
            this.plannedConstants = plannedConstants;
            this.plannedOpaque = plannedOpaque;
            this.plannedFlatten = plannedFlatten;
        }
    }
}
