package com.example;

final class ComplexConcatProbe {
    private ComplexConcatProbe() {
    }

    static String touch(boolean alternate) {
        String label;
        int count;
        if (alternate) {
            label = "beta";
            count = 2;
        } else {
            label = "alpha";
            count = 1;
        }
        return (alternate ? "then" : "else") + ':' + label + ':' + count;
    }
}
