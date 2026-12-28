package cr.chromapie.neikit.preparation;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;

import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.inventory.Container;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraftforge.common.ForgeHooks;
import net.minecraftforge.common.util.Constants.NBT;

import org.apache.logging.log4j.LogManager;

import cpw.mods.fml.common.Loader;

final class EntangledAccess {
    private static final int CLUSTER_CAPACITY = 72;
    private final Api api;
    private final EntityPlayerMP owner;
    private final Object view;
    private final NBTTagCompound binding;
    private int slot = -1;
    private int entry = -1;
    private Object lease;

    private EntangledAccess(Api api, EntityPlayerMP owner, Object view, NBTTagCompound binding) {
        this.api = api;
        this.owner = owner;
        this.view = view;
        this.binding = (NBTTagCompound) binding.copy();
    }

    static EntangledAccess capture(EntityPlayerMP player, Container open) {
        Api api = Api.INSTANCE;
        if (api == null) return null;
        try {
            Object view = api.current.invoke(api.views, player);
            if (view == null || api.container.get(view) != open) return null;
            Object gui = api.gui.get(view);
            if (!api.isSubGui.getDeclaringClass().isInstance(gui) || !(boolean) api.isSubGui.invoke(gui, open)) return null;
            ItemStack viewer = (ItemStack) api.viewer.get(view);
            if (viewer == null || viewer.getItem() != api.viewerItem || !viewer.hasTagCompound()) return null;
            NBTTagCompound binding = viewer.getTagCompound().getCompoundTag("Link");
            if (!binding.hasKey("aePart", NBT.TAG_STRING)) return null;
            EntangledAccess access = new EntangledAccess(api, player, view, binding);
            return access.locate() && access.valid(player) && ForgeHooks.canInteractWith(player, open) ? access : null;
        } catch (ReflectiveOperationException | LinkageError error) {
            api.warn(error);
            return null;
        }
    }

    boolean valid(EntityPlayerMP player) {
        if (player != owner || slot < 0) return false;
        ItemStack stack = owner.inventory.mainInventory[slot];
        if (!(entry < 0 ? matches(stack) : matches(entries(stack), entry)) && !locate()) return false;
        try {
            return (boolean) api.valid.invoke(view);
        } catch (ReflectiveOperationException | LinkageError error) {
            api.warn(error);
            return false;
        }
    }

    private boolean locate() {
        ItemStack[] inventory = owner.inventory.mainInventory;
        int selected = owner.inventory.currentItem;
        if (find(owner.inventory.getCurrentItem(), selected)) return true;
        for (int i = 0; i < inventory.length; i++) {
            if (i != selected && find(inventory[i], i)) return true;
        }
        slot = -1;
        return false;
    }

    private boolean find(ItemStack stack, int inventorySlot) {
        if (matches(stack)) {
            slot = inventorySlot;
            entry = -1;
            return true;
        }
        NBTTagList entries = entries(stack);
        if (entries == null) return false;
        int count = Math.min(entries.tagCount(), CLUSTER_CAPACITY);
        for (int i = 0; i < count; i++) {
            if (matches(entries, i)) {
                slot = inventorySlot;
                entry = i;
                return true;
            }
        }
        return false;
    }

    private boolean matches(ItemStack stack) {
        return stack != null && stack.getItem() == api.viewerItem && stack.stackSize > 0 && stack.hasTagCompound()
                && binding.equals(stack.getTagCompound().getTag("Link"));
    }

    private NBTTagList entries(ItemStack stack) {
        return stack != null && stack.getItem() == api.clusterItem && stack.stackSize > 0 && stack.hasTagCompound()
                ? stack.getTagCompound().getTagList("Viewers", NBT.TAG_COMPOUND) : null;
    }

    private boolean matches(NBTTagList entries, int index) {
        if (entries == null || index >= entries.tagCount()) return false;
        NBTTagCompound stack = entries.getCompoundTagAt(index);
        return stack.getShort("id") == api.viewerId && stack.getByte("Count") > 0
                && binding.equals(stack.getCompoundTag("tag").getTag("Link"));
    }

    void retain() {
        if (lease != null) return;
        try {
            // Share the ticket of the open view and honor Entangled's chunk-loading setting.
            if (!((List<?>) api.leases.get(view)).isEmpty()) {
                lease = api.retain.invoke(api.chunks, api.position.get(view));
            }
        } catch (ReflectiveOperationException | LinkageError error) {
            api.warn(error);
        }
    }

    void release() {
        if (lease == null) return;
        Object shared = lease;
        lease = null;
        try {
            api.release.invoke(api.chunks, shared);
        } catch (ReflectiveOperationException | LinkageError error) {
            api.warn(error);
        }
    }

    boolean hasLease() {
        return lease != null;
    }

    private static final class Api {
        private static final String PACKAGE = "io.github.entangled1710.";
        static final Api INSTANCE = load();
        final Object views, chunks;
        final Field container, gui, viewer, leases, position;
        final Method current, valid, isSubGui, retain, release;
        final Item viewerItem, clusterItem;
        final int viewerId;
        private boolean warned;

        private Api() throws ReflectiveOperationException {
            Class<?> viewsType = Class.forName(PACKAGE + "RemoteViews");
            views = field(viewsType, "INSTANCE").get(null);
            current = method(viewsType, "current", EntityPlayer.class);
            Class<?> view = current.getReturnType();
            container = field(view, "container");
            gui = field(view, "gui");
            viewer = field(view, "viewer");
            leases = field(view, "leases");
            position = field(view, "position");
            valid = method(view, "valid");
            isSubGui = Class.forName(PACKAGE + "compat.AE2PartView").getMethod("isSubGui", Container.class);
            Class<?> mod = Class.forName(PACKAGE + "Entangled");
            viewerItem = (Item) mod.getField("viewer").get(null);
            viewerId = Item.getIdFromItem(viewerItem);
            clusterItem = (Item) mod.getField("cluster").get(null);
            Class<?> chunksType = Class.forName(PACKAGE + "TargetChunks");
            chunks = field(chunksType, "INSTANCE").get(null);
            retain = method(chunksType, "retainForView", position.getType());
            release = method(chunksType, "release", retain.getReturnType());
        }

        private static Api load() {
            if (!Loader.isModLoaded("entangled")) return null;
            try {
                return new Api();
            } catch (ReflectiveOperationException | LinkageError | SecurityException error) {
                LogManager.getLogger("neikit").warn("Unable to load Entangled ME access", error);
                return null;
            }
        }

        private static Field field(Class<?> type, String name) throws NoSuchFieldException {
            Field field = type.getDeclaredField(name);
            field.setAccessible(true);
            return field;
        }

        private static Method method(Class<?> type, String name, Class<?>... parameters) throws NoSuchMethodException {
            Method method = type.getDeclaredMethod(name, parameters);
            method.setAccessible(true);
            return method;
        }

        private void warn(Throwable error) {
            if (warned) return;
            warned = true;
            LogManager.getLogger("neikit").warn("Entangled ME access failed", error);
        }
    }
}
