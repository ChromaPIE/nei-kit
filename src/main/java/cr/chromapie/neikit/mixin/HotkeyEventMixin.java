package cr.chromapie.neikit.mixin;

import org.lwjgl.input.Keyboard;
import org.spongepowered.asm.mixin.Mixin;

import codechicken.nei.guihook.GuiContainerManager;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import cr.chromapie.neikit.preparation.HotkeyEvent;

@Mixin(value = GuiContainerManager.class, remap = false)
abstract class HotkeyEventMixin {
    @WrapMethod(method = "keyTyped")
    private void neikit$trackKey(char character, int key, Operation<Void> original) {
        HotkeyEvent.run(key, Keyboard.isCreated() && Keyboard.getEventKey() == key && Keyboard.isRepeatEvent(),
                () -> original.call(character, key));
    }
}
