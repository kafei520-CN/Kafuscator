package com.example.mixin;

import com.example.BridgeStorage;
import com.example.BridgeTarget;
import org.spongepowered.asm.mixin.Mixin;

@Mixin(BridgeTarget.class)
public abstract class BridgeStorageMixin extends BridgeStorage<String> {
    @Override
    public void remove(String value) {
        super.remove(value);
    }
}
