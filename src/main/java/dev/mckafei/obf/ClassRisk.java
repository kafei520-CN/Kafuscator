package dev.mckafei.obf;

import java.util.List;

record ClassRisk(RiskLevel level, List<String> reasons) {
    ClassRisk {
        reasons = List.copyOf(reasons);
    }
}
