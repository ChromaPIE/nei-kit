package cr.chromapie.neikit.preparation;

import java.io.IOException;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.item.ItemStack;
import net.minecraft.network.PacketBuffer;
import net.minecraftforge.fluids.FluidContainerRegistry;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fluids.IFluidContainerItem;

public final class MeRefill {
    private static final int MAX_VARIANTS = 96;
    private final List<ItemStack> items;
    private final List<FluidStack> fluids;
    private final int target;
    private final int maxPull;
    private final boolean observe;

    public MeRefill(List<ItemStack> items, List<FluidStack> fluids, int target, int maxPull) {
        this(items, fluids, target, maxPull, false);
    }

    private MeRefill(List<ItemStack> items, List<FluidStack> fluids, int target, int maxPull, boolean observe) {
        this.items = items;
        this.fluids = fluids;
        this.target = target;
        this.maxPull = maxPull;
        this.observe = observe;
    }

    public static MeRefill observe(ItemStack item, FluidStack fluid, int amount) {
        return fluid == null ? new MeRefill(Collections.singletonList(item), Collections.emptyList(), amount, 0, true)
                : new MeRefill(Collections.emptyList(), Collections.singletonList(fluid), amount, 0, true);
    }

    boolean observing() {
        return observe;
    }

    List<ItemStack> itemVariants() {
        return items;
    }

    List<FluidStack> fluidVariants() {
        return fluids;
    }

    private boolean fluid() {
        return items.isEmpty();
    }

    int choices() {
        return fluid() ? fluids.size() : items.size();
    }

    void write(PacketBuffer buf) throws IOException {
        if (!validDemand(target, maxPull, choices(), observe)) throw new IOException("Invalid ME demand");
        buf.writeBoolean(fluid()).writeBoolean(observe).writeInt(target).writeInt(maxPull).writeByte(choices());
        if (fluid()) {
            for (FluidStack fluid : fluids) PreparationFluidNetwork.writeFluid(buf, new FluidStack(fluid, 1));
        } else {
            for (ItemStack item : items) buf.writeItemStackToBuffer(StockMoves.copyWithCount(item, 1));
        }
    }

    static MeRefill read(PacketBuffer buf) throws IOException {
        boolean fluid = buf.readBoolean();
        boolean observe = buf.readBoolean();
        int target = buf.readInt();
        int maxPull = buf.readInt();
        int count = buf.readUnsignedByte();
        if (!validDemand(target, maxPull, count, observe)) throw new IOException("Invalid ME demand");
        List<ItemStack> items = new ArrayList<>();
        List<FluidStack> fluids = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            if (fluid) fluids.add(PreparationFluidNetwork.readFluid(buf));
            else {
                ItemStack item = buf.readItemStackFromBuffer();
                if (item == null) throw new IOException("Invalid ME item");
                items.add(item);
            }
        }
        return new MeRefill(items, fluids, target, maxPull, observe);
    }

    private static boolean validDemand(int target, int maxPull, int count, boolean observe) {
        return target > 0 && maxPull >= 0 && maxPull <= target && count > 0 && count <= MAX_VARIANTS
                && (!observe || count == 1 && maxPull == 0);
    }

    static Result refill(EntityPlayerMP player, PreparationStock stock, AeAccess access, List<MeRefill> needs) {
        if (!needs.isEmpty() && !needs.get(0).observe) {
            Result result = new Result(needs.size());
            move(player, stock, access, needs, result);
            return result;
        }
        Result result = new Result(0);
        for (int i = 0; i < needs.size(); i++) {
            MeRefill need = needs.get(i);
            long required = need.target;
            for (int j = 0; j < i; j++) {
                MeRefill prior = needs.get(j);
                if (need.sameOutput(prior)) required += prior.target;
            }
            long found = need.fluid() ? access.available(need.fluids.get(0), required)
                    : access.available(need.items.get(0), required);
            if (found >= required) result.confirmed.set(i);
            else result.pending.add(need);
        }
        return result;
    }

    private static void move(EntityPlayerMP player, PreparationStock stock, AeAccess access, List<MeRefill> needs,
            Result result) {
        List<Supply> supplies = new ArrayList<>();
        for (ItemStack item : player.inventory.mainInventory) addSupply(supplies, item);
        addSupply(supplies, player.inventory.getItemStack());
        for (ItemStack item : stock.slots()) addSupply(supplies, item);
        for (FluidStack fluid : stock.fluids()) supplies.add(new Supply(null, fluid));

        List<Integer> ordered = new ArrayList<>(needs.size());
        for (int i = 0; i < needs.size(); i++) ordered.add(i);
        ordered.sort(Comparator.comparingInt(i -> needs.get(i).choices()));
        for (int index : ordered) {
            MeRefill need = needs.get(index);
            // Reserve held materials for the rows that depend on them before allocating surplus.
            unfilled(supplies, need, need.target - need.maxPull);
        }
        for (int index : ordered) {
            MeRefill need = needs.get(index);
            int missing = unfilled(supplies, need, need.maxPull);
            int left = missing;
            if (left == 0) continue;
            if (need.fluid()) {
                if (stock.fluidSubscribed()) {
                    for (FluidStack fluid : need.fluids) {
                        left -= PreparationFluidNetwork.pull(stock, access, new FluidStack(fluid, left));
                        if (left == 0) break;
                    }
                    if (left > 0 && need.fluids.stream().noneMatch(fluid -> stock.fluidRoom(fluid) > 0)) result.full = true;
                }
            } else {
                for (ItemStack item : need.items) {
                    int amount = Math.min(stock.room(item), left);
                    if (amount == 0) continue;
                    ItemStack delivered = access.take(item, amount);
                    if (delivered == null) continue;
                    int received = delivered.stackSize;
                    stock.store(delivered);
                    left -= received - delivered.stackSize;
                    if (delivered.stackSize > 0) StockMoves.giveOrDrop(player, delivered);
                    if (left == 0) break;
                }
                if (left > 0 && need.items.stream().noneMatch(item -> stock.room(item) > 0)) result.full = true;
            }
            result.moved[index] = missing - left;
            if (left > 0) result.pending.add(need);
        }
    }

    private static int unfilled(List<Supply> supplies, MeRefill need, int left) {
        for (Supply supply : supplies) {
            if (left == 0) break;
            left -= supply.claim(need, left);
        }
        return left;
    }

    private static void addSupply(List<Supply> supplies, ItemStack item) {
        if (item != null && item.stackSize > 0) supplies.add(new Supply(item, null));
    }

    public boolean sameOutput(MeRefill other) {
        return fluid() == other.fluid() && (fluid() ? fluids.get(0).isFluidEqual(other.fluids.get(0))
                : StockMoves.sameItem(items.get(0), other.items.get(0)));
    }

    static final class Result {
        final BitSet confirmed = new BitSet();
        final List<MeRefill> pending = new ArrayList<>();
        final int[] moved;
        boolean full;

        Result(int size) {
            moved = new int[size];
        }
    }

    private static final class Supply {
        final ItemStack item;
        final FluidStack fluid;
        int count;
        int volume;

        Supply(ItemStack item, FluidStack fluid) {
            this.item = item;
            this.fluid = item == null ? fluid : item.getItem() instanceof IFluidContainerItem
                    ? ((IFluidContainerItem) item.getItem()).getFluid(item) : FluidContainerRegistry.getFluidForFilledItem(item);
            count = item == null ? 0 : item.stackSize;
            volume = this.fluid == null ? 0 : this.fluid.amount;
        }

        int claim(MeRefill need, int left) {
            if (need.fluid()) {
                if (volume == 0 || need.fluids.stream().noneMatch(fluid::isFluidEqual)) return 0;
                if (item == null) {
                    int amount = Math.min(volume, left);
                    volume -= amount;
                    return amount;
                }
                int containers = Math.min(count, 1 + (left - 1) / volume);
                count -= containers;
                return (int) Math.min(left, (long) containers * volume);
            }
            if (count == 0 || need.items.stream().noneMatch(choice -> StockMoves.sameItem(choice, item))) return 0;
            int amount = Math.min(count, left);
            count -= amount;
            return amount;
        }
    }
}
