package cr.chromapie.neikit;

import java.util.Collections;
import java.util.List;
import java.util.Set;

import com.gtnewhorizon.gtnhmixins.ILateMixinLoader;
import com.gtnewhorizon.gtnhmixins.LateMixin;
import cpw.mods.fml.relauncher.FMLLaunchHandler;

@LateMixin
public final class RecipeTabsMixinLoader implements ILateMixinLoader {
    @Override
    public String getMixinConfig() {
        return "mixins.neikit.json";
    }

    @Override
    public List<String> getMixins(Set<String> loadedMods) {
        return FMLLaunchHandler.side().isClient()
                ? Collections.singletonList("RecipeTabsMixin") : Collections.emptyList();
    }
}
