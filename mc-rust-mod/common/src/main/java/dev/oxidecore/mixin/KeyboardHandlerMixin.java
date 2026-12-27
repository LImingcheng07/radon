package dev.oxidecore.mixin;

import dev.oxidecore.client.OxideCoreScreen;
import net.minecraft.client.KeyboardHandler;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Global zero-conflict hotkey {@code Alt + O} to open or toggle {@link OxideCoreScreen}
 * from in-game, pause menu, or title screen without requiring Fabric API or Mod Menu.
 */
@Mixin(KeyboardHandler.class)
public abstract class KeyboardHandlerMixin {
    private static final int GLFW_KEY_O = 79;
    private static final int GLFW_PRESS = 1;
    private static final int GLFW_MOD_ALT = 4;
    private static final int GLFW_MOD_CTRL_OR_SUPER = 2 | 8;

    @Shadow
    @Final
    private Minecraft minecraft;

    @Inject(method = "keyPress", at = @At("HEAD"), cancellable = true)
    private void oxidecore$handleDashboardHotkey(
            long windowPointer, int key, int scanCode, int action, int modifiers, CallbackInfo ci) {
        if (action != GLFW_PRESS
                || key != GLFW_KEY_O
                || (modifiers & GLFW_MOD_ALT) == 0
                || (modifiers & GLFW_MOD_CTRL_OR_SUPER) != 0
                || windowPointer != this.minecraft.getWindow().getWindow()) {
            return;
        }
        Screen current = this.minecraft.screen;
        if (current instanceof OxideCoreScreen) {
            current.onClose();
            ci.cancel();
            return;
        }
        if (current == null
                || current instanceof TitleScreen
                || current instanceof PauseScreen) {
            this.minecraft.setScreen(new OxideCoreScreen(current));
            ci.cancel();
            return;
        }
        if ("dev.rattlecore.client.RattleCoreScreen".equals(current.getClass().getName())) {
            Screen unwrapped = current;
            try {
                Object parentObj = current.getClass().getMethod("getParentScreen").invoke(current);
                if (parentObj == null || parentObj instanceof Screen) {
                    unwrapped = (Screen) parentObj;
                }
            } catch (Throwable ignored) {
            }
            this.minecraft.setScreen(new OxideCoreScreen(unwrapped));
            ci.cancel();
        }
    }
}
