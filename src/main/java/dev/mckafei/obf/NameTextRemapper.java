package dev.mckafei.obf;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

final class NameTextRemapper {
    private final List<Entry> entries;

    NameTextRemapper(Map<String, String> classMap) {
        List<Map.Entry<String, String>> sorted = new ArrayList<>(classMap.entrySet());
        sorted.sort(Comparator.comparingInt((Map.Entry<String, String> entry) -> entry.getKey().length()).reversed());

        List<Entry> built = new ArrayList<>();
        for (Map.Entry<String, String> entry : sorted) {
            built.add(new Entry(
                    entry.getKey(),
                    entry.getValue(),
                    entry.getKey().replace('/', '.'),
                    entry.getValue().replace('/', '.')));
        }
        this.entries = List.copyOf(built);
    }

    String remap(String text) {
        String mapped = text;
        for (Entry entry : entries) {
            mapped = mapped.replace(entry.internalName(), entry.mappedInternalName());
            mapped = mapped.replace(entry.binaryName(), entry.mappedBinaryName());
        }
        return mapped;
    }

    boolean containsOriginalName(byte[] bytes) {
        if (entries.isEmpty()) {
            return false;
        }

        String text = new String(bytes, StandardCharsets.ISO_8859_1);
        for (Entry entry : entries) {
            if (text.contains(entry.internalName()) || text.contains(entry.binaryName())) {
                return true;
            }
        }
        return false;
    }

    private record Entry(
            String internalName,
            String mappedInternalName,
            String binaryName,
            String mappedBinaryName) {
    }
}
