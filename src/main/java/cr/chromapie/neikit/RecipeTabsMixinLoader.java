package cr.chromapie.neikit;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import com.gtnewhorizon.gtnhmixins.ILateMixinLoader;
import com.gtnewhorizon.gtnhmixins.LateMixin;
import cpw.mods.fml.relauncher.FMLLaunchHandler;

@LateMixin
public final class RecipeTabsMixinLoader implements ILateMixinLoader {
    @Override
    public String getMixinConfig() {
        return "mixins.neikit.json";
    }

    @Override
    public List<String> getMixins(Set<String> loadedMods) {
        List<String> mixins = new ArrayList<>();
        if (FMLLaunchHandler.side().isClient()) {
            mixins.add("RecipeTabsMixin");
            mixins.add("BookmarkPullMixin");
            mixins.add("HotkeyEventMixin");
            if (loadedMods.contains("modularui2")) {
                mixins.add("PreparationBookmarkMixin");
                mixins.add("PreparationCraftingMixin");
                mixins.add("PreparationInventoryMixin");
                mixins.add("PreparationLayoutMixin");
                mixins.add("PreparationTreeMixin");
                mixins.add("PreparationGridMixin");
                if (loadedMods.contains("chromatictooltips") && loadedMods.contains("chromatictooltipscompat")) {
                    mixins.add("ChromaticTooltipMixin");
                }
                if (loadedMods.contains("MouseTweaks")) {
                    mixins.add("MouseTweaksSlotMixin");
                    mixins.add("MouseTweaksWheelMixin");
                }
            }
        }
        if (loadedMods.contains("gregtech")) {
            mixins.add("GregTechStructureCheckMixin");
            mixins.add("GregTechStructurePieceMixin");
            mixins.add("GregTechAssemblyLineMixin");
            mixins.add("GregTechBasicMachineAccess");
            mixins.add("GregTechMultiblockAccess");
        }
        return mixins;
    }
}
