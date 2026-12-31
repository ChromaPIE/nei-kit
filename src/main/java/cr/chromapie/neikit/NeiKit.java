package cr.chromapie.neikit;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import cpw.mods.fml.common.FMLCommonHandler;
import cpw.mods.fml.common.Loader;
import cpw.mods.fml.common.Mod;
import cpw.mods.fml.common.event.FMLPreInitializationEvent;
import cr.chromapie.neikit.preparation.Preparation;
import cr.chromapie.neikit.transfer.TransferNetwork;

@Mod(modid = NeiKit.MOD_ID, name = "NEI Kit", version = Tags.VERSION,
        acceptedMinecraftVersions = "[1.7.10]", acceptableRemoteVersions = "*",
        dependencies = "required-after:NotEnoughItems@[2.8.178,);required-after:unimixins@[0.3.1,);after:modularui2",
        guiFactory = "cr.chromapie.neikit.ConfigGuiFactory")
public final class NeiKit {
    public static final String MOD_ID = "neikit";
    static final Logger LOG = LogManager.getLogger(MOD_ID);
    public static final boolean DEBUG_AUTO_TRANSFER = Boolean.getBoolean(MOD_ID + ".debugAutoTransfer");
    public static boolean machineTransfer;

    @Mod.EventHandler
    public void preInit(FMLPreInitializationEvent event) {
        MachineProbeNetwork network = new MachineProbeNetwork(Loader.isModLoaded("gregtech"));
        FMLCommonHandler.instance().bus().register(network);
        if (Loader.isModLoaded("modularui2")) Preparation.initialize();
        if (Preparation.enabled && Loader.isModLoaded("gregtech") && RecipeTabsMixinLoader.needsMachineTransfer()) {
            TransferNetwork.initialize();
            machineTransfer = true;
        }
        if (event.getSide().isClient()) ClientTracker.initialize(event.getSuggestedConfigurationFile(), network);
    }
}
