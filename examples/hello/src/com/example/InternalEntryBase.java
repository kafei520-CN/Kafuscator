package com.example;

import com.example.external.ExternalEntry;

abstract class InternalEntryBase extends ExternalEntry {
    final String label;

    InternalEntryBase(String label) {
        this.label = label;
    }
}
