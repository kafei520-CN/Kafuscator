package dev.mckafei.obf;

import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.objectweb.asm.Handle;
import org.objectweb.asm.commons.Remapper;

final class PlanRemapper extends Remapper {
    private final MappingPlan plan;
    private final Map<String, String> packageOverrides;

    PlanRemapper(MappingPlan plan) {
        this(plan, Map.of());
    }

    PlanRemapper(MappingPlan plan, Map<String, String> packageOverrides) {
        this.plan = plan;
        this.packageOverrides = Map.copyOf(packageOverrides);
    }

    @Override
    public String map(String internalName) {
        String mapped = plan.mapClass(internalName);
        if (!mapped.equals(internalName) || !internalName.endsWith("/package-info")) {
            return mapped;
        }

        String packageName = internalName.substring(0, internalName.length() - "/package-info".length());
        String mappedPackage = mapPackageName(packageName);
        return mappedPackage.equals(packageName) ? internalName : mappedPackage + "/package-info";
    }

    @Override
    public String mapPackageName(String name) {
        String override = packageOverrides.get(name);
        return override == null ? plan.mapPackage(name) : override;
    }

    @Override
    public String mapFieldName(String owner, String name, String descriptor) {
        return plan.mapFieldName(owner, name, descriptor);
    }

    @Override
    public String mapMethodName(String owner, String name, String descriptor) {
        return plan.mapMethodName(owner, name, descriptor);
    }

    @Override
    public String mapInvokeDynamicMethodName(String name, String descriptor) {
        return plan.mapInvokeDynamicMethodName(name, descriptor);
    }

    String mapInvokeDynamicMethodName(
            String name,
            String descriptor,
            Handle bootstrapMethodHandle,
            Object... bootstrapMethodArguments) {
        return plan.mapInvokeDynamicMethodName(
                name,
                descriptor,
                bootstrapMethodHandle,
                bootstrapMethodArguments);
    }

    String mapAnnotationString(String value) {
        String mapped = mapMemberReference(value);
        if (mapped != null) {
            return mapped;
        }

        mapped = mapBareMethodSelector(value);
        if (mapped != null) {
            return mapped;
        }

        mapped = mapDescriptorString(value);
        if (mapped != null) {
            return mapped;
        }

        mapped = mapExactClassName(value);
        return mapped == null ? value : mapped;
    }

    private String mapMemberReference(String value) {
        if (!value.startsWith("L")) {
            return null;
        }

        int ownerEnd = value.indexOf(';');
        if (ownerEnd <= 1 || ownerEnd + 1 >= value.length()) {
            return null;
        }

        String owner = value.substring(1, ownerEnd);
        String member = value.substring(ownerEnd + 1);
        int methodDescStart = member.indexOf('(');
        if (methodDescStart > 0) {
            String name = member.substring(0, methodDescStart);
            String desc = member.substring(methodDescStart);
            if (!isMethodDescriptor(desc)) {
                return null;
            }
            return "L" + mapType(owner) + ";" + mapMethodName(owner, name, desc) + mapMethodDesc(desc);
        }

        int fieldDescStart = member.indexOf(':');
        if (fieldDescStart > 0) {
            String name = member.substring(0, fieldDescStart);
            String desc = member.substring(fieldDescStart + 1);
            if (!isFieldDescriptor(desc)) {
                return null;
            }
            return "L" + mapType(owner) + ";" + mapFieldName(owner, name, desc) + ":" + mapDesc(desc);
        }

        return null;
    }

    private String mapBareMethodSelector(String value) {
        int descStart = value.indexOf('(');
        if (descStart <= 0) {
            return null;
        }

        String desc = value.substring(descStart);
        if (!isMethodDescriptor(desc)) {
            return null;
        }

        return value.substring(0, descStart) + mapMethodDesc(desc);
    }

    private String mapDescriptorString(String value) {
        if (!(value.startsWith("L") || value.startsWith("["))) {
            return null;
        }
        if (!isFieldDescriptor(value)) {
            return null;
        }
        String mapped = mapDesc(value);
        return mapped.equals(value) ? null : mapped;
    }

    private String mapExactClassName(String value) {
        String mapped = plan.mapClass(value);
        if (!mapped.equals(value)) {
            return mapped;
        }

        if (!value.contains(".") || value.contains("/")) {
            return null;
        }

        String internalName = value.replace('.', '/');
        mapped = plan.mapClass(internalName);
        if (mapped.equals(internalName)) {
            return null;
        }
        return mapped.replace('/', '.');
    }

    String mapMixinMethodSelector(List<String> owners, String value) {
        String mapped = mapMemberReference(value);
        if (mapped != null) {
            return mapped;
        }

        int descStart = value.indexOf('(');
        if (descStart > 0) {
            String name = value.substring(0, descStart);
            String desc = value.substring(descStart);
            if (isMethodDescriptor(desc)) {
                String mappedName = plan.mapMixinMethodName(owners, name, desc);
                String mappedDesc = mapMethodDesc(desc);
                if (mappedName != null) {
                    return mappedName + mappedDesc;
                }
                return mappedDesc.equals(desc) ? value : name + mappedDesc;
            }
        }

        if (isBareMethodName(value)) {
            mapped = plan.mapBareMixinMethodName(owners, value);
            if (mapped != null) {
                return mapped;
            }
        }

        mapped = mapDescriptorString(value);
        if (mapped != null) {
            return mapped;
        }

        mapped = mapExactClassName(value);
        return mapped == null ? value : mapped;
    }

    String mapMixinMemberReference(String value) {
        String mapped = mapMemberReference(value);
        return mapped == null ? value : mapped;
    }

    String mapMixinJsonString(String value) {
        String mapped = mapMemberReference(value);
        if (mapped != null) {
            return mapped;
        }

        mapped = mapDescriptorString(value);
        if (mapped != null) {
            return mapped;
        }

        mapped = mapOwnersInDescriptors(value);
        if (!mapped.equals(value)) {
            return mapped;
        }

        mapped = mapExactClassName(value);
        return mapped == null ? value : mapped;
    }

    String mapMixinClassString(String value) {
        String mapped = mapDescriptorString(value);
        if (mapped != null) {
            return mapped;
        }

        mapped = mapExactClassName(value);
        return mapped == null ? value : mapped;
    }

    String mapMixinAccessorSelector(List<String> owners, String value) {
        String mapped = mapMemberReference(value);
        if (mapped != null) {
            return mapped;
        }

        if (isBareMethodName(value)) {
            mapped = plan.mapBareMixinFieldName(owners, value);
            if (mapped != null) {
                return mapped;
            }
        }

        return value;
    }

    private static boolean isBareMethodName(String value) {
        if (value.isEmpty()) {
            return false;
        }
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == '/' || c == '.' || c == ';' || c == '[' || c == ':' || c == '(' || c == ')') {
                return false;
            }
        }
        return true;
    }

    private String mapOwnersInDescriptors(String value) {
        Matcher matcher = Pattern.compile("L([^;\\s\"']+);").matcher(value);
        StringBuffer out = new StringBuffer(value.length());
        boolean changed = false;
        while (matcher.find()) {
            String owner = matcher.group(1);
            String mappedOwner = mapType(owner);
            if (!mappedOwner.equals(owner)) {
                changed = true;
            }
            matcher.appendReplacement(out, Matcher.quoteReplacement("L" + mappedOwner + ";"));
        }
        matcher.appendTail(out);
        return changed ? out.toString() : value;
    }

    private static boolean isMethodDescriptor(String value) {
        if (value == null || !value.startsWith("(")) {
            return false;
        }
        int index = 1;
        while (index < value.length() && value.charAt(index) != ')') {
            int next = descriptorEnd(value, index, false);
            if (next < 0) {
                return false;
            }
            index = next;
        }
        if (index >= value.length() || value.charAt(index) != ')') {
            return false;
        }
        return descriptorEnd(value, index + 1, true) == value.length();
    }

    private static boolean isFieldDescriptor(String value) {
        return descriptorEnd(value, 0, false) == (value == null ? -1 : value.length());
    }

    private static int descriptorEnd(String value, int start, boolean allowVoid) {
        if (value == null || start >= value.length()) {
            return -1;
        }

        char c = value.charAt(start);
        if ("ZCBSIFJD".indexOf(c) >= 0) {
            return start + 1;
        }
        if (c == 'V') {
            return allowVoid ? start + 1 : -1;
        }
        if (c == 'L') {
            int end = value.indexOf(';', start + 1);
            if (end <= start + 1 || !isValidInternalName(value.substring(start + 1, end))) {
                return -1;
            }
            return end + 1;
        }
        if (c == '[') {
            int elementStart = start + 1;
            while (elementStart < value.length() && value.charAt(elementStart) == '[') {
                elementStart++;
            }
            return descriptorEnd(value, elementStart, false);
        }
        return -1;
    }

    private static boolean isValidInternalName(String value) {
        if (value.isEmpty()
                || value.startsWith("/")
                || value.endsWith("/")
                || value.contains("//")) {
            return false;
        }
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == '.' || c == ';' || c == '[' || Character.isWhitespace(c)) {
                return false;
            }
        }
        return true;
    }
}
