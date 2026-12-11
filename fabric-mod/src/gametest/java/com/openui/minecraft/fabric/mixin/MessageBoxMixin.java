package com.openui.minecraft.fabric.mixin;

import com.mojang.blaze3d.platform.MessageBox;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(MessageBox.class)
abstract class MessageBoxMixin {
    @Inject(method = "error", at = @At("HEAD"))
    private static void failWithoutDialog(String message, CallbackInfo callback) {
        // A native modal dialog has no one to dismiss it during an unattended game test.
        throw new IllegalStateException(message);
    }
}
