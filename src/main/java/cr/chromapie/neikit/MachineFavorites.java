package cr.chromapie.neikit;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.world.ChunkPosition;
import net.minecraftforge.common.util.Constants.NBT;

import codechicken.nei.config.ConfigSet;

final class MachineFavorites {
    enum Edit { ADD, REMOVE, ALL, ALL_OTHER }

    private static final String KEY = "neikit.machineFavorites";
    private final Map<String, Set<ChunkPosition>> entries = new LinkedHashMap<>();
    private ConfigSet config;
    private int dimension;

    boolean load(ConfigSet world, int dimension) {
        if (world == config && dimension == this.dimension) return false;
        config = world;
        this.dimension = dimension;
        entries.clear();
        if (world != null) {
            NBTTagList saved = world.nbt.getCompoundTag(KEY).getTagList(Integer.toString(dimension), NBT.TAG_COMPOUND);
            for (int i = 0; i < saved.tagCount(); i++) {
                NBTTagCompound entry = saved.getCompoundTagAt(i);
                ChunkPosition pos = new ChunkPosition(entry.getInteger("x"), entry.getInteger("y"), entry.getInteger("z"));
                entries.computeIfAbsent(entry.getString("category"), id -> new LinkedHashSet<>()).add(pos);
            }
        }
        return true;
    }

    boolean allows(String category, ChunkPosition pos) {
        Set<ChunkPosition> favorites = entries.get(category);
        return favorites == null || favorites.contains(pos);
    }

    boolean edit(Set<String> categories, ChunkPosition pos, Edit edit) {
        boolean changed = false;
        for (String id : categories) {
            if (edit == Edit.ADD) {
                changed |= entries.computeIfAbsent(id, key -> new LinkedHashSet<>()).add(pos);
                continue;
            }
            Set<ChunkPosition> favorites = entries.get(id);
            if (favorites == null) continue;
            if (edit == Edit.REMOVE) {
                changed |= favorites.remove(pos);
            } else {
                changed |= favorites.removeIf(other -> edit == Edit.ALL || !other.equals(pos));
            }
            if (favorites.isEmpty()) entries.remove(id);
        }
        if (changed) save();
        return changed;
    }

    private void save() {
        NBTTagList saved = new NBTTagList();
        entries.forEach((category, positions) -> positions.forEach(pos -> {
            NBTTagCompound entry = new NBTTagCompound();
            entry.setInteger("x", pos.chunkPosX);
            entry.setInteger("y", pos.chunkPosY);
            entry.setInteger("z", pos.chunkPosZ);
            entry.setString("category", category);
            saved.appendTag(entry);
        }));
        NBTTagCompound favorites = config.nbt.getCompoundTag(KEY);
        favorites.setTag(Integer.toString(dimension), saved);
        config.nbt.setTag(KEY, favorites);
        config.saveNBT();
    }
}
