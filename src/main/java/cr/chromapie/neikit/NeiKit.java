package cr.chromapie.neikit;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import cr.chromapie.neikit.preparation.Preparation;
import cr.chromapie.neikit.preparation.PreparationClient;
import cpw.mods.fml.common.FMLCommonHandler;
import cpw.mods.fml.common.Loader;
import cpw.mods.fml.common.Mod;
import cpw.mods.fml.common.event.FMLPreInitializationEvent;

@Mod(modid = NeiKit.MOD_ID, name = "NEI Kit", version = Tags.VERSION,
        acceptedMinecraftVersions = "[1.7.10]", acceptableRemoteVersions = "*",
        dependencies = "required-after:NotEnoughItems@[2.8.176-GTNH];required-after:unimixins@[0.3.1,);after:modularui2",
        guiFactory = "cr.chromapie.neikit.ConfigGuiFactory")
public final class NeiKit {
    public static final String MOD_ID = "neikit";
    static final Logger LOG = LogManager.getLogger(MOD_ID);

    @Mod.EventHandler
    public void preInit(FMLPreInitializationEvent event) {
        MachineProbeNetwork network = new MachineProbeNetwork(Loader.isModLoaded("gregtech"));
        FMLCommonHandler.instance().bus().register(network);
        boolean preparation = Loader.isModLoaded("modularui2");
        if (preparation) Preparation.initialize();

        if (event.getSide().isClient()) {
            Settings.initialize(event.getSuggestedConfigurationFile());
            if (preparation) PreparationClient.initialize(() -> Settings.pullPriority, Settings::cyclePullPriority);
            new ClientTracker(network).register();
        }
    }
}
