package cr.chromapie.neikit.preparation;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.inventory.Container;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraftforge.common.util.Constants.NBT;

import org.apache.logging.log4j.LogManager;

import cpw.mods.fml.common.Loader;

final class EntangledAccess {
    private static final int CLUSTER_CAPACITY = 72;

    private EntangledAccess() {}

    static boolean canUse(EntityPlayerMP player, Container open, boolean reachable) {
        Api api = Api.INSTANCE;
        if (api == null) return reachable;
        try {
            Object view = api.current.invoke(api.views, player);
            if (view == null || api.container.get(view) != open) return reachable;
            Object gui = api.gui.get(view);
            if (!api.isSubGui.getDeclaringClass().isInstance(gui) || !(boolean) api.isSubGui.invoke(gui, open)) return false;
            ItemStack viewer = (ItemStack) api.viewer.get(view);
            if (viewer == null || viewer.getItem() != api.viewerItem || !viewer.hasTagCompound()
                    || !viewer.getTagCompound().hasKey("Link", NBT.TAG_COMPOUND)) return false;
            NBTTagCompound binding = viewer.getTagCompound().getCompoundTag("Link");
            return hasViewer(api, player, binding) && (boolean) api.valid.invoke(view);
        } catch (ReflectiveOperationException | LinkageError error) {
            api.warn(error);
            return false;
        }
    }

    private static boolean hasViewer(Api api, EntityPlayerMP player, NBTTagCompound binding) {
        for (ItemStack stack : player.inventory.mainInventory) {
            if (stack == null || stack.stackSize <= 0 || !stack.hasTagCompound()) continue;
            NBTTagCompound tag = stack.getTagCompound();
            if (stack.getItem() == api.viewerItem && binding.equals(tag.getTag("Link"))) return true;
            if (stack.getItem() != api.clusterItem) continue;
            NBTTagList viewers = tag.getTagList("Viewers", NBT.TAG_COMPOUND);
            for (int i = 0; i < Math.min(viewers.tagCount(), CLUSTER_CAPACITY); i++) {
                NBTTagCompound entry = viewers.getCompoundTagAt(i);
                if (entry.getShort("id") == api.viewerId && entry.getByte("Count") > 0
                        && binding.equals(entry.getCompoundTag("tag").getTag("Link"))) return true;
            }
        }
        return false;
    }

    private static final class Api {
        private static final String PACKAGE = "io.github.entangled1710.";
        static final Api INSTANCE = load();
        final Object views;
        final Field container, gui, viewer;
        final Method current, valid, isSubGui;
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
            valid = method(view, "valid");
            isSubGui = Class.forName(PACKAGE + "compat.AE2PartView").getMethod("isSubGui", Container.class);
            Class<?> mod = Class.forName(PACKAGE + "Entangled");
            viewerItem = (Item) mod.getField("viewer").get(null);
            viewerId = Item.getIdFromItem(viewerItem);
            clusterItem = (Item) mod.getField("cluster").get(null);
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
