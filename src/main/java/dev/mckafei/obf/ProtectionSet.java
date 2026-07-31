package dev.mckafei.obf;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.Set;

final class ProtectionSet {
    private final Set<String> classes = new LinkedHashSet<>();
    private final Set<MemberKey> fields = new LinkedHashSet<>();
    private final Set<MemberKey> methods = new LinkedHashSet<>();
    private final Set<MemberKey> transformMethods = new LinkedHashSet<>();

    boolean protectsClass(String owner) {
        return classes.contains(owner);
    }

    boolean protectsField(MemberKey field) {
        return fields.contains(field) || classes.contains(field.owner());
    }

    boolean protectsMethod(MemberKey method) {
        return methods.contains(method) || classes.contains(method.owner());
    }

    boolean protectsTransform(MemberKey method) {
        return transformMethods.contains(method) || protectsMethod(method);
    }

    boolean addClass(String owner) {
        return classes.add(owner);
    }

    boolean addField(MemberKey field) {
        return fields.add(field);
    }

    boolean addMethod(MemberKey method) {
        return methods.add(method);
    }

    boolean addTransformMethod(MemberKey method) {
        return transformMethods.add(method);
    }

    boolean merge(ProtectionSet other) {
        boolean changed = false;
        changed |= classes.addAll(other.classes);
        changed |= fields.addAll(other.fields);
        changed |= methods.addAll(other.methods);
        changed |= transformMethods.addAll(other.transformMethods);
        return changed;
    }

    int size() {
        return classes.size() + fields.size() + methods.size() + transformMethods.size();
    }

    Collection<String> classes() {
        return Set.copyOf(classes);
    }
}
