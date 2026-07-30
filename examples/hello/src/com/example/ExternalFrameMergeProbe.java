package com.example;

import com.example.external.ExternalBaseThing;
import com.example.external.ExternalThingA;
import com.example.external.ExternalThingB;

final class ExternalFrameMergeProbe {
    private ExternalFrameMergeProbe() {
    }

    static String touch(boolean flag) {
        ExternalBaseThing thing = flag ? new ExternalThingA() : new ExternalThingB();
        return thing.ping();
    }
}
