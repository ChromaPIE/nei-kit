package cr.chromapie.neikit;

import java.awt.Dimension;
import java.awt.Rectangle;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import net.minecraft.block.Block;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.gui.inventory.GuiContainer;
import net.minecraft.client.gui.inventory.GuiInventory;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.client.resources.I18n;
import net.minecraft.client.settings.KeyBinding;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Blocks;
import net.minecraft.inventory.Container;
import net.minecraft.inventory.ContainerFurnace;
import net.minecraft.inventory.ContainerWorkbench;
import net.minecraft.inventory.Slot;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.ChunkPosition;
import net.minecraftforge.fluids.IFluidHandler;

import org.lwjgl.input.Keyboard;
import org.lwjgl.opengl.GL11;

import codechicken.lib.gui.GuiDraw;
import codechicken.nei.api.IGuiContainerOverlay;
import codechicken.nei.guihook.GuiContainerManager;
import codechicken.nei.guihook.IContainerDrawHandler;
import codechicken.nei.guihook.IContainerInputHandler;
import codechicken.nei.recipe.AutoCraftingManager;
import codechicken.nei.recipe.Recipe.RecipeId;
import codechicken.nei.recipe.RecipeHandlerRef;
import codechicken.nei.recipe.StackInfo;
import cpw.mods.fml.client.registry.ClientRegistry;
import cr.chromapie.neikit.InputAllocation.Hint;
import cr.chromapie.neikit.MachineSnapshot.Port;
import cr.chromapie.neikit.preparation.Preparation;
import cr.chromapie.neikit.preparation.PreparationClient;
import cr.chromapie.neikit.transfer.TransferNetwork;
import cr.chromapie.neikit.transfer.TransferOverlay;

public final class InputHints implements IContainerDrawHandler, IContainerInputHandler {
    static final InputHints INSTANCE = new InputHints();
    private static final int EDGE = 17;
    private static final int PERIMETER = 4 * EDGE;
    private static final int[] FRAME_X = new int[PERIMETER];
    private static final int[] FRAME_Y = new int[PERIMETER];

    static {
        for (int i = 0; i < EDGE; i++) {
            FRAME_X[i] = i;
            FRAME_X[EDGE + i] = EDGE;
            FRAME_Y[EDGE + i] = i;
            FRAME_X[2 * EDGE + i] = EDGE - i;
            FRAME_Y[2 * EDGE + i] = EDGE;
            FRAME_Y[3 * EDGE + i] = EDGE - i;
        }
    }

    private GuiContainer screen;
    private Window window;
    private boolean tracking;
    private GuiContainer inventoryScreen;
    private Plan inventoryPlan;
    private KeyBinding sortKey;

    void registerSortKey() {
        sortKey = new KeyBinding("neikit.preparation.sort", Keyboard.KEY_NONE, "key.categories.neikit");
        ClientRegistry.registerKeyBinding(sortKey);
        GuiContainerManager.addInputHandler(this);
    }

    boolean enabled() {
        return Settings.inputHints || Settings.recipePreview || sortKey != null && sortKey.getKeyCode() != Keyboard.KEY_NONE;
    }

    @Override
    public boolean keyTyped(GuiContainer gui, char key, int code) {
        return code > 0 && code == sortKey.getKeyCode() && !Keyboard.isRepeatEvent() && sort(gui);
    }

    @Override
    public boolean mouseClicked(GuiContainer gui, int x, int y, int button) {
        return button >= 0 && sortKey.getKeyCode() < 0 && button - 100 == sortKey.getKeyCode() && sort(gui);
    }

    private boolean sort(GuiContainer gui) {
        if (screen == null || gui != screen || gui.mc.currentScreen != gui || window == null
                || window.candidates.isEmpty() || AutoCraftingManager.processing() || !PreparationClient.supportsBatches()
                || gui.mc.thePlayer == null || gui.mc.thePlayer.openContainer != window.container
                || gui.mc.thePlayer.inventory.getItemStack() != null) return false;
        PreparationClient.sortInventory(screen, order(gui.mc.thePlayer.inventory.mainInventory, window.candidates));
        return true;
    }

    static List<Integer> order(ItemStack[] inventory, List<Plan.Step> steps) {
        List<Integer> indices = new ArrayList<>();
        for (int i = 0; i < 27; i++) indices.add(i);
        List<List<ItemStack>> inputs = new ArrayList<>();
        for (Plan.Step step : steps) inputs.addAll(step.sortInputs);
        int[] ranks = new int[27];
        for (int i = 0; i < ranks.length; i++) {
            ItemStack stack = inventory[i + 9];
            ranks[i] = stack == null ? inputs.size() + 1 : inputs.size();
            if (stack == null) continue;
            for (int j = 0; j < inputs.size(); j++) {
                if (inputs.get(j).stream().anyMatch(item -> StackInfo.equalItemAndNBT(item, stack, true))) {
                    ranks[i] = j;
                    break;
                }
            }
        }
        indices.sort(Comparator.comparingInt(i -> ranks[i]));
        return indices;
    }

    void closeScreen() {
        CraftingHighlight.select(null);
        inventoryScreen = null;
        inventoryPlan = null;
    }

    static Plan preview(GuiContainer gui) {
        if (!Settings.recipePreview || gui == null || gui != gui.mc.currentScreen) return null;
        if (gui == INSTANCE.inventoryScreen) return INSTANCE.inventoryPlan;
        Window current = INSTANCE.window;
        if (gui != INSTANCE.screen || current == null || current.container != gui.inventorySlots) return null;
        return matchesPreview(current.display, current.matching.values()) ? current.display : null;
    }

    static boolean matchesPreview(Plan plan, Iterable<List<Plan.Step>> matches) {
        if (plan == null || plan.preview == null) return false;
        for (List<Plan.Step> steps : matches) {
            if (steps.stream().anyMatch(step -> plan.preview.equals(step.recipe))) return true;
        }
        return false;
    }

    public static boolean manualFocusAvailable(GuiContainer gui) {
        if (gui instanceof IGuiContainerOverlay) gui = ((IGuiContainerOverlay) gui).getFirstScreen();
        Window current = INSTANCE.window;
        return (Settings.inputHints || Settings.recipePreview) && INSTANCE.tracking && current != null
                && gui != null && gui == INSTANCE.screen && current.container == gui.inventorySlots
                && !current.matching.isEmpty();
    }

    private InputHints() {}

    Plan update(Minecraft mc, Plan plan, RecipeMachines catalog, MachineProbeClient probe) {
        boolean hints = plan.state == Plan.State.ACTIVE;
        boolean transfer = NeiKit.machineTransfer && mc.thePlayer != null && mc.getNetHandler() != null
                && TransferNetwork.connected(mc.getNetHandler().getNetworkManager());
        GuiContainer gui = (hints || transfer) && mc.thePlayer != null && mc.currentScreen instanceof GuiContainer
                ? (GuiContainer) mc.currentScreen : null;
        inventoryScreen = gui instanceof GuiInventory && Settings.recipePreview ? gui : null;
        RecipeId selected = CraftingHighlight.recipeId(CraftingHighlight.preferred());
        Plan inventoryDisplay = inventoryScreen == null ? null : selected == null ? plan : plan.forMachine(plan.steps, selected);
        inventoryPlan = inventoryDisplay != null && inventoryDisplay.preview != null ? inventoryDisplay : null;
        if (gui instanceof IGuiContainerOverlay) gui = ((IGuiContainerOverlay) gui).getFirstScreen();
        if (gui != null && (gui.inventorySlots != mc.thePlayer.openContainer
                || gui.inventorySlots == mc.thePlayer.inventoryContainer)) gui = null;
        if (screen != gui || tracking != hints || gui != null && window != null && window.container != gui.inventorySlots) {
            tracking = hints;
            screen = gui;
            window = null;
            if (gui != null) {
                TileEntity tile = MachineWindow.tile(gui.inventorySlots);
                if (MachineWindow.isGregTech(tile) || hints && (tile != null || gui.inventorySlots instanceof ContainerWorkbench)) {
                    window = new Window(gui.inventorySlots, tile);
                }
            }
        }
        if (window != null && window.tile != null && window.tile.isInvalid()) window = null;
        boolean changed = probe.watch(mc, window != null && window.watch ? window.container : null);
        if (changed) MeContinuation.machineStockChanged();
        if (NeiKit.machineTransfer) TransferOverlay.watch(transfer && window != null ? gui : null,
                window == null ? null : window.tile, probe.inputs, catalog, changed);
        if (window == null || !hints) return plan;
        window.update(gui, mc.thePlayer, plan, catalog, probe.inputs, changed);
        return window.preferred == null ? plan : window.display;
    }

    long[] loadedForRefill(Plan.Step step, Map<ChunkPosition, MachineSnapshot> snapshots, java.util.Set<ChunkPosition> used) {
        long[] best = new long[step.machineDemands.size()];
        Window current = window;
        if (current == null) return best;
        List<Port> bestGroup = Collections.emptyList();
        long score = 0;
        for (Map.Entry<ChunkPosition, List<Plan.Step>> entry : current.matching.entrySet()) {
            if (entry.getValue().stream().noneMatch(candidate -> step.recipe.equals(candidate.recipe))) continue;
            MachineSnapshot snapshot = snapshots.get(entry.getKey());
            if (snapshot == null) continue;
            for (List<Port> group : snapshot.inputGroups(current.opened.equals(entry.getKey()) ? null : current.opened)) {
                List<Port> available = group.stream().filter(port -> !port.networked && !used.contains(port.pos))
                        .collect(Collectors.toList());
                long[] supplied = MachineReadiness.loaded(step, available, snapshot.ordered);
                long total = 0;
                for (long amount : supplied) total += amount;
                if (total <= score) continue;
                score = total;
                best = supplied;
                bestGroup = available;
            }
        }
        for (Port port : bestGroup) used.add(port.pos);
        return best;
    }

    boolean batchLoaded(EntityPlayer player, CraftableMaterialPull.Batch batch, Map<ChunkPosition, MachineSnapshot> snapshots) {
        Window current = window;
        if (current == null || current.container != player.openContainer) return false;
        for (Map.Entry<ChunkPosition, List<Plan.Step>> entry : current.matching.entrySet()) {
            if (entry.getValue().stream().noneMatch(step -> batch.recipe.equals(step.recipe))) continue;
            MachineSnapshot snapshot = snapshots.get(entry.getKey());
            if (snapshot != null && snapshot.ports.stream().anyMatch(port -> batch.matches(port.items, port.fluids))) return true;
            if (snapshot != null && !snapshot.ports.stream().anyMatch(port -> port.pos.equals(current.opened))) continue;
            for (Object raw : current.container.inventorySlots) {
                Slot slot = (Slot) raw;
                ItemStack stack = slot.getStack();
                if (stack != null && MachineWindow.interactive(slot, player)
                        && MachineWindow.input(current.container, current.tile, slot, stack)
                        && batch.matches(Collections.singletonList(stack), Collections.emptyList())) return true;
            }
        }
        return false;
    }

    private static final class Window {
        final Container container;
        final TileEntity tile;
        final ChunkPosition opened;
        final boolean watch;
        final List<ItemStack> virtualMolds;
        private Map<ItemStack, List<Hint>> highlighted = Collections.emptyMap();
        private final Map<ChunkPosition, List<Plan.Step>> matching = new LinkedHashMap<>();
        private List<Plan.Step> candidates = Collections.emptyList();
        private final BitSet seenPlayer = new BitSet();
        private final BitSet seenMachine = new BitSet();
        private Slot[] slots = new Slot[0];
        private ItemStack[] stacks = new ItemStack[0];
        private boolean[] playerSlot = new boolean[0];
        private ItemStack cursor;
        private Plan plan;
        private Plan display;
        private RecipeHandlerRef preferred;
        private RecipeId manualRecipe;
        private int revision;

        Window(Container container, TileEntity tile) {
            this.container = container;
            this.tile = tile;
            opened = tile == null ? new ChunkPosition(0, 0, 0) : new ChunkPosition(tile.xCoord, tile.yCoord, tile.zCoord);
            watch = MachineWindow.isGregTech(tile) || tile instanceof IFluidHandler;
            virtualMolds = MachineWindow.virtualMolds(container);
        }

        void update(GuiContainer gui, EntityPlayer player, Plan current, RecipeMachines catalog, Map<ChunkPosition, MachineSnapshot> inputs,
                boolean changed) {
            int version = catalog.refresh();
            RecipeHandlerRef selected = CraftingHighlight.preferred();
            if (current != plan || version != revision || changed || preferred != selected) {
                changed = true;
                plan = current;
                preferred = selected;
                revision = version;
                matching.clear();
                if (inputs.isEmpty() && !MachineWindow.multiblock(tile)) {
                    match(player, catalog, opened);
                } else {
                    inputs.forEach((pos, snapshot) -> {
                        if (snapshot.formed) match(player, catalog, pos);
                    });
                }
                prioritize();
            }
            Plan.Step target = candidates.isEmpty() ? null : candidates.get(0);
            boolean manual = Settings.inputHints && gui.mc.currentScreen == gui && !AutoCraftingManager.processing() && target != null
                    && (target.batchCrafts > 0 || selected != null && selected.getOverlayHandler(gui) == null);
            RecipeId next = manual ? target.recipe : null;
            changed |= !Objects.equals(manualRecipe, next);
            manualRecipe = next;
            if (!manual) {
                highlighted = Collections.emptyMap();
                return;
            }
            if (!readSlots(player) && !changed) return;
            highlighted = Collections.emptyMap();
            List<ItemStack> inventory = new ArrayList<>();
            List<ItemStack> loaded = new ArrayList<>();
            for (int i = 0; i < slots.length; i++) {
                if (stacks[i] != null) (playerSlot[i] ? inventory : loaded).add(stacks[i]);
            }
            if (inventory.isEmpty()) return;
            InputAllocation allocation = new InputAllocation(inventory, cursor, virtualMolds);
            matching.forEach((pos, steps) -> {
                if (!steps.contains(target)) return;
                MachineSnapshot snapshot = inputs.get(pos);
                if (snapshot == null) {
                    Port local = new Port(opened, MachineSnapshot.ITEM, -1, false, loaded, Collections.emptyList());
                    snapshot = new MachineSnapshot(true, false, Collections.emptyList(), Collections.singletonList(local));
                } else {
                    snapshot = snapshot.withOpenItems(opened, loaded);
                }
                allocation.allocate(snapshot, pos.equals(opened) ? null : opened, Collections.singletonList(target));
            });
            highlighted = allocation.hints;
        }

        private void prioritize() {
            candidates = matching.values().stream().flatMap(List::stream).distinct().collect(Collectors.toList());
            RecipeId selected = CraftingHighlight.recipeId(preferred);
            if (selected != null) candidates.removeIf(step -> !selected.equals(step.recipe));
            else candidates.sort(Comparator.comparing(step -> step.batchCrafts <= 0));
            display = selected != null || Settings.recipePreview || candidates.stream().anyMatch(step -> step.batchCrafts > 0)
                    ? plan.forMachine(candidates, selected) : plan;
        }

        private void match(EntityPlayer player, RecipeMachines catalog, ChunkPosition pos) {
            Block block;
            ItemStack catalyst;
            if (container instanceof ContainerFurnace || container instanceof ContainerWorkbench) {
                block = container instanceof ContainerFurnace ? Blocks.furnace : Blocks.crafting_table;
                catalyst = new ItemStack(block);
            } else {
                block = player.worldObj.getBlock(pos.chunkPosX, pos.chunkPosY, pos.chunkPosZ);
                catalyst = RecipeMachines.pick(block, player.worldObj, player, pos);
            }
            List<Plan.Step> steps = Stream.concat(plan.displaySteps.stream(), plan.blocked.stream()).filter(step -> {
                RecipeMachines.Category category = catalog.get(step.handlerId);
                if (category == null || step.crafts == 0) return false;
                if (NeiKit.machineTransfer && TransferOverlay.matchesFurnace(pos, category.handler)) return true;
                if (!category.matches(block, catalyst)) return false;
                return !NeiKit.machineTransfer || TransferOverlay.matches(pos, category.handler);
            }).collect(Collectors.toList());
            if (!steps.isEmpty()) matching.put(pos, steps);
        }

        private boolean readSlots(EntityPlayer player) {
            boolean changed = slots.length != container.inventorySlots.size();
            if (changed) {
                slots = new Slot[container.inventorySlots.size()];
                stacks = new ItemStack[slots.length];
                playerSlot = new boolean[slots.length];
            }
            seenPlayer.clear();
            seenMachine.clear();
            for (int i = 0; i < slots.length; i++) {
                Slot slot = (Slot) container.inventorySlots.get(i);
                int index = slot.getSlotIndex();
                boolean carried = index >= 0 && index < player.inventory.mainInventory.length
                        && slot.isSlotInInventory(player.inventory, index);
                BitSet seen = carried ? seenPlayer : seenMachine;
                ItemStack stack = index < 0 || seen.get(index) ? null : slot.getStack();
                if (stack != null) {
                    boolean real = stack.stackSize > 0 && MachineWindow.interactive(slot, player)
                            && (carried ? ItemStack.areItemStacksEqual(stack, player.inventory.mainInventory[index])
                                    : MachineWindow.input(container, tile, slot, stack) && !StackInfo.isFluidDisplayItem(stack));
                    if (real) seen.set(index);
                    else stack = null;
                }
                if (slots[i] != slot || playerSlot[i] != carried || !ItemStack.areItemStacksEqual(stacks[i], stack)) {
                    slots[i] = slot;
                    playerSlot[i] = carried;
                    stacks[i] = ItemStack.copyItemStack(stack);
                    changed = true;
                }
            }
            ItemStack held = player.inventory.getItemStack();
            if (!ItemStack.areItemStacksEqual(cursor, held)) {
                cursor = ItemStack.copyItemStack(held);
                changed = true;
            }
            return changed;
        }

        List<Hint> currentHints(Slot slot) {
            if (slot == null || highlighted.isEmpty() || AutoCraftingManager.processing()) return null;
            int i = slot.slotNumber;
            if (i < 0 || i >= slots.length || slots[i] != slot || !playerSlot[i]) return null;
            List<Hint> hints = highlighted.get(stacks[i]);
            return hints != null && ItemStack.areItemStacksEqual(stacks[i], slot.getStack()) ? hints : null;
        }
    }

    public static List<Hint> hovered() {
        Window window = INSTANCE.window;
        GuiContainer screen = INSTANCE.screen;
        if (window == null || window.highlighted.isEmpty() || !Settings.inputHints
                || screen != Minecraft.getMinecraft().currentScreen || screen.mc.thePlayer.inventory.getItemStack() != null) return null;
        Slot slot = Preparation.enabled && PreparationClient.isModularScreen(screen)
                ? PreparationClient.hoveredSlot(screen) : GuiContainerManager.getSlotMouseOver(screen);
        return window.currentHints(slot);
    }

    public static void drawHeading(FontRenderer font, Rectangle area, List<Hint> hints) {
        if (Preparation.enabled) {
            PreparationClient.drawInputs(area, hints);
            return;
        }
        List<String> lines = new ArrayList<>();
        int width = 0;
        int height = -2;
        for (Hint hint : hints) {
            String load = I18n.format("neikit.machine.load", hint.quantity());
            String product = I18n.format("neikit.preparation.used_for") + " " + hint.name;
            String line = hint.circuits.isEmpty() ? load + "  " + product : load;
            if (hint.fluidIcon == null && hint.circuits.isEmpty()) {
                lines.add(line);
                width = Math.max(width, font.getStringWidth(line));
                height += 10;
            } else {
                String circuit = I18n.format("neikit.machine.circuit");
                int pitch = OverlayItems.PITCH;
                int lineWidth = font.getStringWidth(line) + (hint.fluidIcon == null ? 0 : pitch);
                if (!hint.circuits.isEmpty()) {
                    lineWidth = Math.max(lineWidth, font.getStringWidth(product));
                    lineWidth = Math.max(lineWidth, font.getStringWidth(circuit) + 2 + pitch * hint.circuits.size());
                }
                Dimension size = new Dimension(lineWidth, hint.circuits.isEmpty() ? pitch : pitch * 2 + 10);
                lines.add("§x" + GuiDraw.getTipLineId(new GuiDraw.ITooltipLineHandler() {
                    @Override public Dimension getSize() { return size; }

                    @Override
                    public void draw(int x, int y) {
                        int end = font.drawStringWithShadow(line, x, y + 4, hint.color);
                        if (hint.fluidIcon != null) OverlayItems.draw(end + 2, y, hint.fluidIcon, true, "");
                        if (hint.circuits.isEmpty()) return;
                        font.drawStringWithShadow(product, x, y + pitch, 0xFFFFFF);
                        int iconX = font.drawStringWithShadow(circuit, x, y + pitch + 14, 0xFFFFFF) + 2;
                        for (ItemStack stack : hint.circuits) {
                            OverlayItems.draw(iconX, y + pitch + 10, stack, true, "");
                            iconX += pitch;
                        }
                    }
                }));
                width = Math.max(width, size.width);
                height += size.height;
            }
        }
        area.x = Math.max(8, Math.min(area.x, GuiDraw.displaySize().width - width - 8));
        area.y = Math.max(area.y, height + 17);
        GuiDraw.drawMultilineTip(font, area.x, area.y - height - 9, lines);
    }

    @Override
    public void renderSlotOverlay(GuiContainer gui, Slot slot) {
        if (window == null || gui != screen || gui != gui.mc.currentScreen || !Settings.inputHints) return;
        List<Hint> hints = window.currentHints(slot);
        if (hints == null) return;
        drawFrame(slot.xDisplayPosition - 1, slot.yDisplayPosition - 1, hints);
    }

    private static void drawFrame(int x, int y, List<Hint> hints) {
        double phase = Minecraft.getSystemTime() % 2200L / 2200.0;
        double head = PERIMETER * (phase - 0.065 * Math.sin(phase * 2 * Math.PI));
        GL11.glPushAttrib(GL11.GL_ENABLE_BIT | GL11.GL_CURRENT_BIT | GL11.GL_COLOR_BUFFER_BIT);
        try {
            GL11.glDisable(GL11.GL_LIGHTING);
            GL11.glDisable(GL11.GL_TEXTURE_2D);
            GL11.glDisable(GL11.GL_DEPTH_TEST);
            GL11.glEnable(GL11.GL_BLEND);
            GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
            Tessellator tess = Tessellator.instance;
            tess.startDrawingQuads();
            for (int i = 0; i < PERIMETER; i++) {
                int color = hints.get(i * hints.size() / PERIMETER).color;
                double behind = (head - i + PERIMETER) % PERIMETER;
                double glow = Math.max(0, 1 - Math.min(behind / 15, (PERIMETER - behind) / 1.6));
                glow *= glow;
                tess.setColorRGBA(tint(color >> 16, glow), tint(color >> 8, glow), tint(color, glow), (int) (195 + 60 * glow));
                int px = x + FRAME_X[i];
                int py = y + FRAME_Y[i];
                tess.addVertex(px, py + 1, 0);
                tess.addVertex(px + 1, py + 1, 0);
                tess.addVertex(px + 1, py, 0);
                tess.addVertex(px, py, 0);
            }
            tess.draw();
        } finally {
            GL11.glPopAttrib();
        }
    }

    private static int tint(int channel, double glow) {
        return (int) ((channel & 255) * (1 - glow) + 255 * glow);
    }

    @Override public void onPreDraw(GuiContainer gui) {}
    @Override public void renderObjects(GuiContainer gui, int x, int y) {}
    @Override public void postRenderObjects(GuiContainer gui, int x, int y) {
        if (Preparation.enabled && gui == Minecraft.getMinecraft().currentScreen) PreparationClient.drawNotice(gui);
    }
    @Override public void onKeyTyped(GuiContainer gui, char key, int code) {}
    @Override public boolean lastKeyTyped(GuiContainer gui, char key, int code) { return false; }
    @Override public void onMouseClicked(GuiContainer gui, int x, int y, int button) {}
    @Override public void onMouseUp(GuiContainer gui, int x, int y, int button) {}
    @Override public boolean mouseScrolled(GuiContainer gui, int x, int y, int delta) { return false; }
    @Override public void onMouseScrolled(GuiContainer gui, int x, int y, int delta) {}
    @Override public void onMouseDragged(GuiContainer gui, int x, int y, int button, long time) {}
    @Override public void renderSlotUnderlay(GuiContainer gui, Slot slot) {}
}
