package com.example;

public final class HiddenCallMain {
    private HiddenCallMain() {
    }

    public static void main(String[] args) {
        System.out.println(HiddenCallProbe.touch());
    }
}
