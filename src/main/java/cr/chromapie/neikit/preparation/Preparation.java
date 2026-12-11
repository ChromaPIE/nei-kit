package cr.chromapie.neikit.preparation;

import net.minecraftforge.common.MinecraftForge;

import cpw.mods.fml.common.FMLCommonHandler;

public final class Preparation {
    public static boolean enabled;

    private Preparation() {}

    public static void initialize() {
        PreparationStock.Events events = new PreparationStock.Events();
        MinecraftForge.EVENT_BUS.register(events);
        FMLCommonHandler.instance().bus().register(events);
        PreparationNetwork.initialize();
        PreparationUi.FACTORY.init();
        enabled = true;
    }
}
