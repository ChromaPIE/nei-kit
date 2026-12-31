package cr.chromapie.neikit.transfer;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.network.PacketBuffer;
import net.minecraftforge.fluids.FluidContainerRegistry;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fluids.IFluidContainerItem;
import net.minecraftforge.oredict.OreDictionary;

import cr.chromapie.neikit.preparation.StockMoves;
import gregtech.api.metatileentity.MetaTileEntity;
import gregtech.api.metatileentity.implementations.MTEBasicMachineWithRecipe;
import gregtech.common.tileentities.machines.basic.MTEReplicator;

final class MachineRecipe {
    private static final int MAX_INPUTS = 64;
    private static final int MAX_CHOICES = 256;

    final List<Ingredient> inputs = new ArrayList<>();
    Ingredient special;
    final List<FluidInput> fluids = new ArrayList<>();
    boolean ordered;
    int circuit = -1;

    static final class FluidInput {
        final FluidStack fluid;
        final int lane;

        FluidInput(FluidStack fluid, int lane) {
            this.fluid = fluid;
            this.lane = lane;
        }

        int volume(FluidStack stack) {
            return stack != null && stack.isFluidEqual(fluid) ? Math.max(0, stack.amount) : 0;
        }
    }

    static final class Ingredient {
        final List<ItemStack> choices;
        final int amount;
        final int lane;

        Ingredient(List<ItemStack> choices, int amount, int lane) {
            this.lane = lane;
            this.choices = choices;
            this.amount = amount;
        }

        boolean reusable() {
            return amount == 0;
        }

        long required(int crafts) {
            return reusable() ? 1 : (long) amount * crafts;
        }

        boolean accepts(ItemStack stack) {
            if (stack == null || stack.stackSize < 0) return false;
            for (ItemStack choice : choices) {
                if (matches(choice, stack)) return true;
            }
            return false;
        }

        boolean sameChoices(Ingredient other) {
            if (choices.size() != other.choices.size()) return false;
            for (ItemStack choice : choices) {
                if (other.choices.stream().noneMatch(stack -> StockMoves.sameItem(stack, choice))) return false;
            }
            return true;
        }

        void write(PacketBuffer buffer) throws IOException {
            if (amount < 0 || choices.isEmpty() || choices.size() > MAX_CHOICES) throw new IOException("Invalid input");
            buffer.writeByte(lane);
            buffer.writeVarIntToBuffer(amount);
            buffer.writeVarIntToBuffer(choices.size());
            for (ItemStack stack : choices) buffer.writeItemStackToBuffer(stack);
        }

        static Ingredient read(PacketBuffer buffer) throws IOException {
            int lane = buffer.readByte();
            int amount = buffer.readVarIntFromBuffer();
            int count = buffer.readVarIntFromBuffer();
            if (amount < 0 || count < 1 || count > MAX_CHOICES) throw new IOException("Invalid input");
            List<ItemStack> choices = new ArrayList<>(count);
            for (int i = 0; i < count; i++) {
                ItemStack stack = buffer.readItemStackFromBuffer();
                if (stack == null || stack.getItem() == null) throw new IOException("Invalid alternative");
                choices.add(stack);
            }
            return new Ingredient(choices, amount, lane);
        }
    }

    static boolean reusableSpecial(MetaTileEntity machine) {
        // These machines pass the special slot to the recipe lookup and consume their ordinary inputs.
        Class<?> type = machine.getClass();
        return type == MTEBasicMachineWithRecipe.class || type == MTEReplicator.class;
    }

    static boolean matches(ItemStack choice, ItemStack stack) {
        if (choice == null || stack == null || choice.getItem() != stack.getItem()) return false;
        if (choice.getItemDamage() != OreDictionary.WILDCARD_VALUE && choice.getItemDamage() != stack.getItemDamage()) return false;
        if (ItemStack.areItemStackTagsEqual(choice, stack)) return true;
        return !choice.hasTagCompound() && content(stack) == null && content(choice) == null;
    }

    static FluidStack content(ItemStack stack) {
        if (stack == null) return null;
        if (stack.getItem() instanceof IFluidContainerItem) {
            FluidStack fluid = ((IFluidContainerItem) stack.getItem()).getFluid(stack);
            if (fluid != null) return fluid;
        }
        return FluidContainerRegistry.getFluidForFilledItem(stack);
    }

    void addFluid(FluidStack fluid, int lane) {
        for (int i = 0; i < fluids.size(); i++) {
            FluidInput input = fluids.get(i);
            if (input.lane == lane && input.fluid.isFluidEqual(fluid)) {
                int amount = Math.addExact(input.fluid.amount, fluid.amount);
                fluids.set(i, new FluidInput(new FluidStack(fluid, amount), lane));
                return;
            }
        }
        fluids.add(new FluidInput(fluid, lane));
    }

    int moldIndex(List<ItemStack> molds) {
        for (Ingredient input : inputs) {
            if (!input.reusable()) continue;
            for (int i = 0; i < molds.size(); i++) {
                if (input.accepts(molds.get(i))) return i;
            }
        }
        return -1;
    }

    void write(PacketBuffer buffer) throws IOException {
        if (inputs.size() > MAX_INPUTS || fluids.size() > MAX_INPUTS) throw new IOException("Too many inputs");
        buffer.writeByte(inputs.size());
        for (Ingredient input : inputs) input.write(buffer);
        buffer.writeBoolean(special != null);
        if (special != null) special.write(buffer);
        buffer.writeBoolean(ordered);
        buffer.writeByte(fluids.size());
        for (FluidInput input : fluids) {
            buffer.writeByte(input.lane);
            buffer.writeNBTTagCompoundToBuffer(input.fluid.writeToNBT(new NBTTagCompound()));
        }
        buffer.writeByte(circuit);
    }

    static MachineRecipe read(PacketBuffer buffer) throws IOException {
        MachineRecipe recipe = new MachineRecipe();
        int count = buffer.readUnsignedByte();
        if (count > MAX_INPUTS) throw new IOException("Too many inputs");
        for (int i = 0; i < count; i++) recipe.inputs.add(Ingredient.read(buffer));
        if (buffer.readBoolean()) recipe.special = Ingredient.read(buffer);
        recipe.ordered = buffer.readBoolean();
        int fluids = buffer.readUnsignedByte();
        if (fluids > MAX_INPUTS) throw new IOException("Too many fluid inputs");
        for (int i = 0; i < fluids; i++) {
            int lane = buffer.readByte();
            FluidStack fluid = FluidStack.loadFluidStackFromNBT(buffer.readNBTTagCompoundFromBuffer());
            if (fluid == null || fluid.amount <= 0) throw new IOException("Invalid fluid input");
            try {
                recipe.addFluid(fluid, lane);
            } catch (ArithmeticException e) {
                throw new IOException("Invalid fluid amount", e);
            }
        }
        recipe.circuit = buffer.readByte();
        return recipe;
    }
}
