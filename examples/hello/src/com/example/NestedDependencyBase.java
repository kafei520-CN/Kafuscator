package com.example;

import java.util.HashMap;
import java.util.Map;

public class NestedDependencyBase {
    public final Map<String, Integer> impacts = new HashMap<>();

    public void registerAll() {
        impacts.put("base", 1);
    }
}
