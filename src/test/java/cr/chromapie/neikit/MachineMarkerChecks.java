package cr.chromapie.neikit;

import java.io.File;
import java.net.URLClassLoader;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;

import net.minecraft.init.Bootstrap;
import net.minecraft.launchwrapper.Launch;
import net.minecraft.launchwrapper.LaunchClassLoader;
import net.minecraft.world.ChunkPosition;
import net.minecraftforge.fluids.Fluid;
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraftforge.fluids.FluidStack;

import cpw.mods.fml.common.Loader;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;

public final class MachineMarkerChecks {
    private static final ChunkPosition LEFT = new ChunkPosition(4, 64, -7);
    private static final ChunkPosition RIGHT = new ChunkPosition(8, 64, -7);
    private static Fluid A;
    private static Fluid B;

    private MachineMarkerChecks() {}

    public static void main(String[] args) throws ReflectiveOperationException {
        if (MachineMarkerChecks.class.getClassLoader() != Launch.classLoader) {
            URLClassLoader app = (URLClassLoader) MachineMarkerChecks.class.getClassLoader();
            Launch.classLoader = new LaunchClassLoader(app.getURLs());
            Launch.blackboard = new HashMap<>();
            Thread.currentThread().setContextClassLoader(Launch.classLoader);
            Launch.classLoader.loadClass(MachineMarkerChecks.class.getName()).getMethod("main", String[].class)
                    .invoke(null, (Object) args);
            return;
        }
        Loader.injectData("7", "10", "99", "99", "1.7.10", "9.05", new File("."), Collections.emptyList());
        Bootstrap.func_151354_b();
        A = fluid("neikit_check_a");
        B = fluid("neikit_check_b");
        check(MachineReadiness.evaluate(step(demand(1000, 600, A)), machine(port(LEFT, -1, false, stock(A, 600))))
                .status == Plan.Status.READY, "Machine stock covers the shortage after player inventory");
        check(MachineReadiness.evaluate(step(demand(1000, 600, A)), machine(port(LEFT, -1, false, stock(A, 599))))
                .status == Plan.Status.WAITING, "Partially covered shortages remain waiting");
        check(MachineReadiness.evaluate(step(demand(400, 400, A, B), demand(400, 400, A)),
                machine(port(LEFT, -1, false, stock(A, 400)), port(RIGHT, -1, false, stock(B, 400))))
                .status == Plan.Status.READY, "The flexible ingredient can yield the only matching fluid to another ingredient");
        check(MachineReadiness.evaluate(step(demand(400, 400, A), demand(400, 400, A)),
                machine(port(LEFT, -1, false, stock(A, 400))))
                .status == Plan.Status.WAITING, "The same physical stock is counted once per craft");
        check(MachineReadiness.evaluate(step(demand(400, 400, A), demand(400, 400, B)),
                machine(port(LEFT, 1, false, stock(A, 400)), port(RIGHT, 2, false, stock(B, 400))))
                .status == Plan.Status.WAITING, "Separated hatch colors cannot pool stock");
        check(MachineReadiness.evaluate(step(demand(600, 600, A)),
                machine(port(LEFT, -1, true, stock(A, 400)), port(RIGHT, -1, true, stock(A, 400))))
                .status == Plan.Status.WAITING, "Two ME views of a resource cannot double the amount");
        check(MachineReadiness.evaluate(step(demand(400, 400, A), demand(400, 400, B)),
                machine(port(LEFT, -1, false), port(RIGHT, -1, false))).routes.size() == 2,
                "Two distinct fluids are sent to different single-tank hatches");
        check(MachineReadiness.evaluate(step(demand(400, 400, A)),
                machine(port(LEFT, -1, false, stock(B, 400)), port(RIGHT, -1, false))).routes.containsKey(RIGHT),
                "A hatch occupied by a different fluid is skipped");
        check(MachineReadiness.evaluate(step(demand(1000, 600, A)),
                new MachineSnapshot(false, false, Collections.emptyList(), Collections.emptyList()))
                .status == Plan.Status.WAITING, "An unformed structure remains waiting");

        MachineShape shape = new MachineShape(LEFT, Arrays.asList(LEFT, RIGHT));
        check(shape.x == 6.5, "Structure label is centered between the physical members");
        check(shape.inRange(8.9, 64.5, -6.5, 0.01), "A structure is in range from a far extremity");
        check(!shape.inRange(6.5, 64.5, -6.5, 0.01), "The interior gap does not count as a structure block");
        checkPacket();
        System.out.println("13 machine marker checks passed");
    }

    private static void checkPacket() {
        MachineSnapshot original = new MachineSnapshot(true, false, true, 42, Arrays.asList(LEFT, RIGHT),
                Collections.singletonList(port(RIGHT, 3, true, stock(A, 250000000))));
        ByteBuf bytes = Unpooled.buffer();
        try {
            new MachineProbeNetwork.Reply(-7, 113, LEFT, original).toBytes(bytes);
            MachineProbeNetwork.Reply read = new MachineProbeNetwork.Reply();
            read.fromBytes(bytes);
            check(read.dimension == -7 && read.sequence == 113 && LEFT.equals(read.pos)
                    && original.sameContents(read.snapshot) && original.structure.equals(read.snapshot.structure)
                    && !bytes.isReadable(), "Packet preserves inventory, structure and origin");
        } finally {
            bytes.release();
        }
    }

    private static Plan.Step step(MachineReadiness.Demand... inputs) {
        return new Plan.Step(Plan.Status.WAITING, 1, "", "", Collections.emptyList(), Collections.emptyList(),
                Arrays.asList(inputs), Collections.emptyList());
    }

    private static MachineReadiness.Demand demand(long requested, long shortage, Fluid... types) {
        List<FluidStack> choices = new ArrayList<>();
        for (Fluid fluid : types) {
            choices.add(stock(fluid, 1));
        }
        return new MachineReadiness.Demand(Collections.emptyList(), choices, requested, shortage);
    }

    private static MachineSnapshot machine(MachineSnapshot.Port... ports) {
        return new MachineSnapshot(true, false, Collections.emptyList(), Arrays.asList(ports));
    }

    private static MachineSnapshot.Port port(ChunkPosition pos, int color, boolean networked, FluidStack... fluids) {
        return new MachineSnapshot.Port(pos, MachineSnapshot.FLUID, color, false, networked, -1, 1,
                Collections.emptyList(), Arrays.asList(fluids));
    }

    private static Fluid fluid(String name) {
        Fluid fluid = new Fluid(name);
        FluidRegistry.registerFluid(fluid);
        return fluid;
    }

    private static FluidStack stock(Fluid fluid, int amount) {
        return new FluidStack(fluid, amount);
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }
}
