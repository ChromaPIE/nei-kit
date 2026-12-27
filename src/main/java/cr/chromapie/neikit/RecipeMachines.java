package cr.chromapie.neikit;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import net.minecraft.block.Block;
import net.minecraft.client.resources.I18n;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Blocks;
import net.minecraft.item.ItemBlock;
import net.minecraft.item.ItemStack;
import net.minecraft.util.EnumChatFormatting;
import net.minecraft.util.MovingObjectPosition;
import net.minecraft.util.Vec3;
import net.minecraft.world.ChunkPosition;
import net.minecraft.world.World;

import codechicken.nei.PositionedStack;
import codechicken.nei.recipe.GuiCraftingRecipe;
import codechicken.nei.recipe.GuiRecipeTab;
import codechicken.nei.recipe.HandlerInfo;
import codechicken.nei.recipe.ICraftingHandler;
import codechicken.nei.recipe.RecipeCatalysts;

public final class RecipeMachines {
    private final Map<String, Category> categories = new HashMap<>();
    private final Map<String, Set<Category>> aliases = new HashMap<>();
    private int version = -1;
    private int handlerCount = -1;
    private int revision;

    int refresh() {
        int currentVersion = RecipeCatalysts.getVersion();
        int count = GuiCraftingRecipe.craftinghandlers.size() + GuiCraftingRecipe.serialCraftingHandlers.size();
        if (version == currentVersion && handlerCount == count) {
            return revision;
        }
        categories.clear();
        aliases.clear();
        addCategories(GuiCraftingRecipe.craftinghandlers);
        addCategories(GuiCraftingRecipe.serialCraftingHandlers);
        version = currentVersion;
        handlerCount = count;
        return ++revision;
    }

    private void addCategories(List<ICraftingHandler> handlers) {
        for (int i = 0; i < handlers.size(); i++) {
            ICraftingHandler handler = handlers.get(i);
            HandlerInfo info = GuiRecipeTab.getHandlerInfo(handler);
            if (info == GuiRecipeTab.DEFAULT_HANDLER_INFO) {
                continue;
            }
            List<PositionedStack> catalysts = RecipeCatalysts.getRecipeCatalysts(handler);
            Category category = new Category(info.getHandlerName(), catalysts, handler);
            if (!category.blocks.isEmpty() && categories.putIfAbsent(category.id, category) == null) {
                addAlias(handler.getHandlerId(), category);
                addAlias(handler.getOverlayIdentifier(), category);
                addAlias(RecipeCatalysts.getRecipeID(handler), category);
            }
        }
    }

    private void addAlias(String name, Category category) {
        if (name != null) {
            aliases.computeIfAbsent(name, id -> new LinkedHashSet<>()).add(category);
        }
    }

    Category get(String id) {
        return categories.get(id);
    }

    Set<Category> resolve(String name) {
        Category exact = get(name);
        return exact == null ? aliases.getOrDefault(name, Collections.emptySet()) : Collections.singleton(exact);
    }

    public Set<String> matchingIds(Block block, ItemStack stack) {
        refresh();
        Set<String> ids = new LinkedHashSet<>();
        for (Category category : categories.values()) {
            if (category.matches(block, stack)) ids.add(category.id);
        }
        return ids;
    }

    List<String> ids() {
        List<String> ids = new ArrayList<>(categories.keySet());
        Collections.sort(ids);
        return ids;
    }

    public static String title(String id) {
        // GregTech uses a translation key as the handler ID and caches its NEI title.
        String title = I18n.format(id);
        return EnumChatFormatting.getTextWithoutFormattingCodes(title.equals(id) ? GuiRecipeTab.getHandlerTitle(id) : title);
    }

    static ItemStack pick(Block block, World world, EntityPlayer player, MovingObjectPosition hit) {
        return block.getPickBlock(hit, world, hit.blockX, hit.blockY, hit.blockZ, player);
    }

    public static ItemStack pick(Block block, World world, EntityPlayer player, ChunkPosition pos) {
        MovingObjectPosition hit = new MovingObjectPosition(pos.chunkPosX, pos.chunkPosY, pos.chunkPosZ, 1,
                Vec3.createVectorHelper(pos.chunkPosX + 0.5, pos.chunkPosY + 1.0, pos.chunkPosZ + 0.5));
        return pick(block, world, player, hit);
    }

    static final class Category {
        final String id;
        final ICraftingHandler handler;
        final Set<Block> blocks = new LinkedHashSet<>();
        private final List<PositionedStack> catalysts;

        Category(String id, List<PositionedStack> catalysts, ICraftingHandler handler) {
            this.id = id;
            this.handler = handler;
            this.catalysts = catalysts;
            for (PositionedStack catalyst : catalysts) {
                for (ItemStack stack : catalyst.items) {
                    if (stack.getItem() instanceof ItemBlock) {
                        blocks.add(((ItemBlock) stack.getItem()).field_150939_a);
                    }
                }
            }
            if (blocks.contains(Blocks.furnace)) {
                blocks.add(Blocks.lit_furnace);
            }
        }

        boolean matches(Block block, ItemStack stack) {
            if (stack == null || !blocks.contains(block)) {
                return false;
            }
            for (PositionedStack catalyst : catalysts) {
                if (catalyst.contains(stack)) {
                    return true;
                }
            }
            return false;
        }
    }
}
