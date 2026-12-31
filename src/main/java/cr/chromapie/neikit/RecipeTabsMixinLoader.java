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

    static boolean needsMachineTransfer() {
        return RecipeTabsMixinLoader.class.getClassLoader().getResource("gregtech/nei/transfer/RecipeTransferContainer.class") == null;
    }

    @Override
    public List<String> getMixins(Set<String> loadedMods) {
        List<String> mixins = new ArrayList<>();
        boolean terminals = loadedMods.contains("modularui2") && loadedMods.contains("appliedenergistics2")
                && loadedMods.contains("ae2thing");
        if (FMLLaunchHandler.side().isClient()) {
            mixins.add("RecipeTabsMixin");
            mixins.add("UsageTabsMixin");
            mixins.add("BookmarkPullMixin");
            mixins.add("BookmarkPanelPullMixin");
            mixins.add("BookmarkPageLabelMixin");
            mixins.add("BookmarkFluidMixin");
            mixins.add("AutoCraftingMixin");
            mixins.add("RecipeFocusMixin");
            mixins.add("RecipeFocusClearMixin");
            mixins.add("BookmarkGridMixin");
            mixins.add("HotkeyEventMixin");
            mixins.add("InputTooltipMixin");
            if (loadedMods.contains("chromatictooltips") && loadedMods.contains("chromatictooltipscompat")) {
                mixins.add("ChromaticTooltipMixin");
            }
            if (loadedMods.contains("modularui2")) {
                mixins.add("ModularInputTooltipMixin");
                mixins.add("PreparationBookmarkMixin");
                mixins.add("PreparationChainTooltipMixin");
                mixins.add("PreparationRecipeTooltipMixin");
                mixins.add("PreparationTooltipCacheMixin");
                mixins.add("PreparationInventoryMixin");
                mixins.add("PreparationWorkbenchMixin");
                mixins.add("PreparationLayoutMixin");
                mixins.add("PreparationTreeMixin");
                mixins.add("PreparationSorterMixin");
                if (terminals) {
                    mixins.add("TerminalCacheMixin");
                    mixins.add("TerminalInventoryMixin");
                    mixins.add("TerminalOverlayMixin");
                }
                if (loadedMods.contains("MouseTweaks")) {
                    mixins.add("MouseTweaksSlotMixin");
                    mixins.add("MouseTweaksWheelMixin");
                }
            }
        }
        if (terminals) {
            mixins.add("TerminalExtractionMixin");
        }
        if (loadedMods.contains("gregtech")) {
            if (needsMachineTransfer()) {
                mixins.add("GregTechMoltenCellMixin");
                if (loadedMods.contains("modularui2") && FMLLaunchHandler.side().isClient()) {
                    mixins.add("GregTechTransferMixin");
                    mixins.add("AutoCraftingWorkerMixin");
                }
            }
            mixins.add("GregTechStructureCheckMixin");
            mixins.add("GregTechStructurePieceMixin");
            mixins.add("GregTechAssemblyLineMixin");
            mixins.add("GregTechBasicMachineAccess");
            mixins.add("GregTechHatchAccess");
            mixins.add("GregTechInventoryAccess");
            mixins.add("GregTechMultiblockAccess");
        }
        return mixins;
    }
}
