package cr.chromapie.neikit.mixin;

import java.awt.Rectangle;
import java.util.List;

import net.minecraft.item.ItemStack;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import com.cleanroommc.modularui.screen.RichTooltip;
import com.cleanroommc.modularui.screen.viewport.GuiContext;
import com.cleanroommc.modularui.screen.viewport.ModularGuiContext;
import com.cleanroommc.modularui.widgets.slot.ItemSlot;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;

import cr.chromapie.neikit.InputAllocation.Hint;
import cr.chromapie.neikit.InputHints;
import cr.chromapie.neikit.preparation.PreparationMaterialTooltip;

@Mixin(value = RichTooltip.class, remap = false)
abstract class ModularInputTooltipMixin {
    @ModifyExpressionValue(method = "draw(Lcom/cleanroommc/modularui/screen/viewport/GuiContext;Lnet/minecraft/item/ItemStack;)V",
            at = @At(value = "INVOKE", target = "Lcom/cleanroommc/modularui/screen/RichTooltip;determineTooltipArea("
                    + "Lcom/cleanroommc/modularui/drawable/text/RichText;Lcom/cleanroommc/modularui/screen/viewport/GuiContext;"
                    + "Lcom/cleanroommc/modularui/drawable/text/TextRenderer;IIII)Ljava/awt/Rectangle;"))
    private Rectangle neikit$inputHeading(Rectangle area, GuiContext context, ItemStack stack) {
        if (stack == null || !(context instanceof ModularGuiContext)) return area;
        List<Hint> hints = InputHints.hovered();
        if (hints == null) return area;
        ModularGuiContext gui = (ModularGuiContext) context;
        Object hovered = gui.getTopHovered();
        if (!gui.hasDraggable() && hovered instanceof ItemSlot && ((ItemSlot) hovered).getItemTooltip() == (Object) this) {
            PreparationMaterialTooltip.drawInputs(context, area, hints);
        }
        return area;
    }
}
