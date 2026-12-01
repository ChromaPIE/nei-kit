package cr.chromapie.neikit;

import java.util.LinkedHashMap;
import java.util.Map;

import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.world.ChunkPosition;
import net.minecraftforge.common.util.Constants.NBT;

import codechicken.nei.config.ConfigSet;

final class MachineAssignments {
    private static final String KEY = "neikit.machineAssignments";

    private final Map<ChunkPosition, String> entries = new LinkedHashMap<>();
    private ConfigSet config;
    private int dimension;

    Map<ChunkPosition, String> read(ConfigSet world, int dimension) {
        if (world != config || dimension != this.dimension) {
            config = world;
            this.dimension = dimension;
            entries.clear();
            NBTTagList saved = world.nbt.getCompoundTag(KEY).getTagList(Integer.toString(dimension), NBT.TAG_COMPOUND);
            for (int i = 0; i < saved.tagCount(); i++) {
                NBTTagCompound entry = saved.getCompoundTagAt(i);
                ChunkPosition pos = new ChunkPosition(entry.getInteger("x"), entry.getInteger("y"), entry.getInteger("z"));
                entries.put(pos, entry.getString("category"));
            }
        }
        return entries;
    }

    void assign(ChunkPosition pos, String category) {
        if (!category.equals(entries.put(pos, category))) {
            save();
        }
    }

    boolean revoke(ChunkPosition pos) {
        if (entries.remove(pos) == null) {
            return false;
        }
        save();
        return true;
    }

    private void save() {
        NBTTagList saved = new NBTTagList();
        entries.forEach((pos, category) -> {
            NBTTagCompound entry = new NBTTagCompound();
            entry.setInteger("x", pos.chunkPosX);
            entry.setInteger("y", pos.chunkPosY);
            entry.setInteger("z", pos.chunkPosZ);
            entry.setString("category", category);
            saved.appendTag(entry);
        });
        NBTTagCompound assignments = config.nbt.getCompoundTag(KEY);
        assignments.setTag(Integer.toString(dimension), saved);
        config.nbt.setTag(KEY, assignments);
        config.saveNBT();
    }
}
