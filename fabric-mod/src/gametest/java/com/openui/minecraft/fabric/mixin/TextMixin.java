package com.openui.minecraft.fabric.mixin;

import com.openui.minecraft.fabric.PaintedText;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.util.FormattedCharSequence;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(GuiGraphicsExtractor.class)
abstract class TextMixin {
    @Inject(method = "text(Lnet/minecraft/client/gui/Font;Lnet/minecraft/util/FormattedCharSequence;IIIZ)V", at = @At("HEAD"))
    private void line(Font font, FormattedCharSequence text, int x, int y, int color, boolean shadow, CallbackInfo ci) {
        if (PaintedText.listening && color == 0xfff5f2ee && x == 0) {
            var line = new StringBuilder();
            text.accept((index, style, code) -> {
                line.appendCodePoint(code);
                return true;
            });
            PaintedText.lines.add(line.toString());
        }
    }

    @Inject(method = "text(Lnet/minecraft/client/gui/Font;Ljava/lang/String;IIIZ)V", at = @At("HEAD"))
    private void tag(Font font, String text, int x, int y, int color, boolean shadow, CallbackInfo ci) {
        if (PaintedText.listening && color == 0xff94caff) PaintedText.lines.add(text);
    }
}
