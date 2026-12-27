package cr.chromapie.neikit;

import java.awt.Rectangle;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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
import net.minecraft.inventory.SlotCrafting;
import net.minecraft.item.Item;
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
import cpw.mods.fml.client.registry.ClientRegistry;
import codechicken.nei.recipe.StackInfo;
import cr.chromapie.neikit.InputAllocation.Hint;
import cr.chromapie.neikit.MachineSnapshot.Port;
import cr.chromapie.neikit.preparation.Preparation;
import cr.chromapie.neikit.preparation.PreparationClient;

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
    private KeyBinding sortKey;

    void registerSortKey() {
        sortKey = new KeyBinding("neikit.preparation.sort", Keyboard.KEY_NONE, "key.categories.neikit");
        ClientRegistry.registerKeyBinding(sortKey);
        GuiContainerManager.addInputHandler(this);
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
                || window.matching.isEmpty() || !PreparationClient.available()
                || gui.mc.thePlayer == null || gui.mc.thePlayer.openContainer != window.container
                || gui.mc.thePlayer.inventory.getItemStack() != null) return false;
        Minecraft mc = gui.mc;
        List<Plan.Step> steps = window.matching.values().stream().flatMap(List::stream)
                .distinct().collect(Collectors.toList());
        PreparationClient.sortInventory(screen, order(mc.thePlayer.inventory.mainInventory, steps));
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
        indices.sort(java.util.Comparator.comparingInt(i -> ranks[i]));
        return indices;
    }
    private Window window;
    private final Backgrounds backgrounds = new Backgrounds();
    private GuiContainer backgroundScreen;
    private GuiContainer inventoryScreen;
    private Plan inventoryPlan;

    static final class Backgrounds {
        private final Map<Item, List<Tint>> byItem = new IdentityHashMap<>();

        private static final class Tint {
            final ItemStack item;
            final List<Integer> colors = new ArrayList<>();

            Tint(ItemStack stack) {
                item = stack.copy();
                item.stackSize = 1;
            }
        }

        List<Integer> colors(ItemStack stack, int color) {
            List<Tint> variants = byItem.get(stack.getItem());
            if (variants == null) {
                if (color == 0) return Collections.emptyList();
                variants = new ArrayList<>();
                byItem.put(stack.getItem(), variants);
            }
            for (Tint tint : variants) {
                if (!StackInfo.equalItemAndNBT(tint.item, stack, true)) continue;
                if (color != 0 && !tint.colors.contains(color)) tint.colors.add(color);
                return tint.colors;
            }
            if (color == 0) return Collections.emptyList();
            Tint tint = new Tint(stack);
            tint.colors.add(color);
            variants.add(tint);
            return tint.colors;
        }

        void clear() {
            byItem.clear();
        }
    }

    void closeScreen() {
        backgrounds.clear();
        backgroundScreen = null;
        inventoryScreen = null;
        inventoryPlan = null;
    }

    static Plan inventoryPlan(GuiContainer gui) {
        return gui != null && gui == INSTANCE.inventoryScreen && gui == Minecraft.getMinecraft().currentScreen
                ? INSTANCE.inventoryPlan : null;
    }

    static Plan matchingPlan(GuiContainer gui) {
        Window current = INSTANCE.window;
        if (gui != INSTANCE.screen || current == null || current.container != gui.inventorySlots) return null;
        return matchesPreview(current.plan, current.matching.values()) ? current.plan : null;
    }

    static boolean matchesPreview(Plan plan, Iterable<List<Plan.Step>> matches) {
        if (plan == null || plan.focusedStep() == null) return false;
        // PlanSolver places the selected recipe first, even for shared inputs.
        for (List<Plan.Step> steps : matches) {
            if (steps.contains(plan.focusedStep())) return true;
        }
        return false;
    }

    private InputHints() {}

    void update(Minecraft mc, Plan plan, RecipeMachines catalog, MachineProbeClient probe) {
        GuiContainer gui = (Settings.inputHints || Preparation.enabled) && plan.state == Plan.State.ACTIVE && mc.thePlayer != null
                && mc.currentScreen instanceof GuiContainer && !(mc.currentScreen instanceof IGuiContainerOverlay)
                ? (GuiContainer) mc.currentScreen : null;
        inventoryScreen = gui instanceof GuiInventory && Settings.hudEnabled
                && plan.focusedStep() != null ? gui : null;
        if (backgroundScreen != null && backgroundScreen != mc.currentScreen) {
            backgrounds.clear();
            backgroundScreen = null;
        }
        if (inventoryScreen != null && Settings.inputHints && (inventoryPlan != plan || backgroundScreen == null)) {
            backgroundScreen = inventoryScreen;
            Plan.Step step = plan.focusedStep();
            for (Object entry : gui.inventorySlots.inventorySlots) {
                Slot slot = (Slot) entry;
                ItemStack stack = slot.getStack();
                if (stack == null || slot instanceof SlotCrafting) continue;
                for (List<ItemStack> variants : step.sortInputs) {
                    if (variants.stream().anyMatch(item -> StackInfo.equalItemAndNBT(item, stack, true))) {
                        backgrounds.colors(stack, step.recipeColor);
                        break;
                    }
                }
            }
        }
        inventoryPlan = inventoryScreen == null ? null : plan;
        if (gui != null && (gui.inventorySlots != mc.thePlayer.openContainer
                || gui.inventorySlots == mc.thePlayer.inventoryContainer)) gui = null;
        if (screen != gui || gui != null && window != null && window.container != gui.inventorySlots) {
            screen = gui;
            window = null;
            if (gui != null) {
                TileEntity tile = MachineWindow.tile(gui.inventorySlots);
                if (tile != null || gui.inventorySlots instanceof ContainerWorkbench) {
                    window = new Window(gui.inventorySlots, tile);
                }
            }
        }
        if (window != null && window.tile != null && window.tile.isInvalid()) window = null;
        boolean changed = probe.watch(mc, window != null && window.watch ? window.container : null);
        if (window != null) window.update(mc.thePlayer, plan, catalog, probe.inputs, changed);
    }

    private static final class Window {
        final Container container;
        final TileEntity tile;
        final ChunkPosition opened;
        final boolean watch;
        final List<ItemStack> virtualMolds;
        private Map<ItemStack, List<Hint>> highlighted = Collections.emptyMap();
        private final Map<ChunkPosition, List<Plan.Step>> matching = new LinkedHashMap<>();
        private final BitSet seenPlayer = new BitSet();
        private final BitSet seenMachine = new BitSet();
        private Slot[] slots = new Slot[0];
        private ItemStack[] stacks = new ItemStack[0];
        private boolean[] playerSlot = new boolean[0];
        private ItemStack cursor;
        private Plan plan;
        private int revision;

        Window(Container container, TileEntity tile) {
            this.container = container;
            this.tile = tile;
            opened = tile == null ? new ChunkPosition(0, 0, 0) : new ChunkPosition(tile.xCoord, tile.yCoord, tile.zCoord);
            watch = MachineWindow.isGregTech(tile) || tile instanceof IFluidHandler;
            virtualMolds = MachineWindow.virtualMolds(container);
        }

        void update(EntityPlayer player, Plan current, RecipeMachines catalog, Map<ChunkPosition, MachineSnapshot> inputs,
                boolean changed) {
            int version = catalog.refresh();
            if (current != plan || version != revision || changed) {
                changed = true;
                plan = current;
                revision = version;
                matching.clear();
                if (inputs.isEmpty() && !MachineWindow.multiblock(tile)) {
                    match(player, catalog, opened);
                } else {
                    for (ChunkPosition pos : inputs.keySet()) match(player, catalog, pos);
                }
            }
            if (!matching.isEmpty() && !readSlots(player) && !changed) return;
            highlighted = Collections.emptyMap();
            if (matching.isEmpty()) return;
            List<ItemStack> inventory = new ArrayList<>();
            List<ItemStack> loaded = new ArrayList<>();
            for (int i = 0; i < slots.length; i++) {
                if (stacks[i] != null) (playerSlot[i] ? inventory : loaded).add(stacks[i]);
            }
            if (inventory.isEmpty()) return;
            InputAllocation allocation = new InputAllocation(inventory, cursor, virtualMolds);
            matching.forEach((pos, steps) -> {
                MachineSnapshot snapshot = inputs.get(pos);
                if (snapshot == null) {
                    Port local = new Port(opened, MachineSnapshot.ITEM, -1, false, loaded, Collections.emptyList());
                    snapshot = new MachineSnapshot(true, false, Collections.emptyList(), Collections.singletonList(local));
                } else {
                    snapshot = snapshot.withOpenItems(opened, loaded);
                }
                allocation.allocate(snapshot, pos.equals(opened) ? null : opened, steps);
            });
            highlighted = allocation.hints;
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
            List<Plan.Step> steps = Stream.concat(plan.steps.stream(), plan.blocked.stream()).filter(step -> {
                RecipeMachines.Category category = catalog.get(step.handlerId);
                return category != null && category.matches(block, catalyst);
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
            if (slot == null || highlighted.isEmpty()) return null;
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
        for (Hint hint : hints) {
            String line = I18n.format("neikit.machine.load", hint.amount) + "  "
                    + I18n.format("neikit.preparation.used_for") + " " + hint.name;
            lines.add(line);
            width = Math.max(width, font.getStringWidth(line));
        }
        int height = lines.size() * 10 - 2;
        area.x = Math.max(8, Math.min(area.x, GuiDraw.displaySize().width - width - 8));
        area.y = Math.max(area.y, height + 17);
        GuiDraw.drawMultilineTip(font, area.x, area.y - height - 9, lines);
    }

    @Override
    public void renderSlotOverlay(GuiContainer gui, Slot slot) {
        if (!Settings.inputHints || gui != backgroundScreen || gui != gui.mc.currentScreen
                || slot instanceof SlotCrafting || slot.getStack() == null) return;
        List<Integer> colors = backgrounds.colors(slot.getStack(), 0);
        if (!colors.isEmpty()) drawFrame(slot.xDisplayPosition - 1, slot.yDisplayPosition - 1, colors);
    }

    private static void drawFrame(int x, int y, List<Integer> colors) {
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
                int color = colors.get(i * colors.size() / PERIMETER);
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
    @Override
    public void renderSlotUnderlay(GuiContainer gui, Slot slot) {
        if (!Settings.inputHints || gui != gui.mc.currentScreen || slot instanceof SlotCrafting) return;
        ItemStack stack = slot.getStack();
        if (stack == null) return;
        // Remember only colors. Quantities and hover hints still use the live allocation.
        if (window != null && gui == screen) {
            List<Hint> hints = window.currentHints(slot);
            if (hints != null) {
                backgroundScreen = gui;
                for (Hint hint : hints) backgrounds.colors(stack, hint.color);
            }
        }
        if (gui != backgroundScreen) return;
        List<Integer> colors = backgrounds.colors(stack, 0);
        for (int i = 0; i < colors.size(); i++) {
            int start = 16 * i / colors.size();
            int end = 16 * (i + 1) / colors.size();
            GuiDraw.drawRect(slot.xDisplayPosition + start, slot.yDisplayPosition, end - start, 16,
                    0xAC000000 | (colors.get(i) & 0xFFFFFF));
        }
    }
}
