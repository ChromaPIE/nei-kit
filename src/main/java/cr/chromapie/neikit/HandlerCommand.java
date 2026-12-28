package cr.chromapie.neikit;

import java.io.IOException;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import net.minecraft.client.Minecraft;
import net.minecraft.command.CommandBase;
import net.minecraft.command.ICommandSender;
import net.minecraft.command.WrongUsageException;
import net.minecraft.util.ChatComponentTranslation;
import net.minecraft.util.EnumChatFormatting;
import net.minecraft.util.MovingObjectPosition;
import net.minecraft.world.ChunkPosition;

import codechicken.nei.NEIClientConfig;
import cpw.mods.fml.common.Loader;
import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;
import cr.chromapie.neikit.MachineFavorites.Edit;
import cr.chromapie.neikit.preparation.Preparation;
import cr.chromapie.neikit.preparation.PreparationClient;

@SideOnly(Side.CLIENT)
final class HandlerCommand extends CommandBase {
    private final MachineTracker tracker;
    private final RecipeTabCatalog recipeTabs;
    private final Runnable openConfig;
    private final Runnable openTabManager;
    private final Runnable applyConfig;

    HandlerCommand(MachineTracker tracker, RecipeTabCatalog recipeTabs, Runnable openConfig, Runnable openTabManager,
            Runnable applyConfig) {
        this.tracker = tracker;
        this.recipeTabs = recipeTabs;
        this.openConfig = openConfig;
        this.openTabManager = openTabManager;
        this.applyConfig = applyConfig;
    }

    @Override
    public String getCommandName() {
        return "neikit";
    }

    @Override
    public String getCommandUsage(ICommandSender sender) {
        return "neikit.command.usage";
    }

    @Override
    public int getRequiredPermissionLevel() {
        return 0;
    }

    @Override
    public void processCommand(ICommandSender sender, String[] args) {
        if (args.length == 0) {
            openConfig.run();
        } else if (args.length == 1 && "help".equals(args[0])) {
            showHelp(sender);
        } else if (args.length == 1 && "tabmanager".equals(args[0])) {
            if (Loader.isModLoaded("modularui2")) openTabManager.run();
            else message(sender, EnumChatFormatting.RED, "tabmanager.requiresMui");
        } else if (args.length == 2 && "recipetabs".equals(args[0])) {
            recipeTabsCommand(sender, args[1]);
        } else if ("me".equals(args[0])) {
            if (args.length != 2 || !Arrays.asList("bind", "status", "unbind").contains(args[1])) {
                throw new WrongUsageException("neikit.command.me.usage");
            }
            if (!Preparation.enabled || !PreparationClient.meCommand(args[1])) {
                message(sender, EnumChatFormatting.RED, "me.unavailable");
            }
        } else if (args.length == 1 && "fav".equals(args[0])) {
            editFavorites(sender, Edit.ADD);
        } else if ("unfav".equals(args[0])) {
            if (args.length == 1) editFavorites(sender, Edit.REMOVE);
            else if (args.length == 2 && "all".equals(args[1])) editFavorites(sender, Edit.ALL);
            else if (args.length == 2 && "allother".equals(args[1])) editFavorites(sender, Edit.ALL_OTHER);
            else throw new WrongUsageException("neikit.command.unfav.usage");
        } else if (args.length >= 4 && "handler".equals(args[0]) && "display".equals(args[1])) {
            String id = String.join(" ", Arrays.copyOfRange(args, 2, args.length - 1));
            setDisplay(sender, id, parseBoolean(sender, args[args.length - 1]));
        } else {
            throw new WrongUsageException(getCommandUsage(sender));
        }
    }

    private static void showHelp(ICommandSender sender) {
        for (String topic : Arrays.asList("config", "fav", "unfav", "all", "allother", "display", "tabmanager", "recipetabs", "me")) {
            sender.addChatMessage(new ChatComponentTranslation("neikit.command.help." + topic));
        }
    }

    private void recipeTabsCommand(ICommandSender sender, String action) {
        String language = Minecraft.getMinecraft().getLanguageManager().getCurrentLanguage().getLanguageCode();
        switch (action) {
            case "reload":
                try {
                    Settings.reload();
                } catch (IOException | RuntimeException e) {
                    NeiKit.LOG.warn("Could not reload NEI Kit config", e);
                    message(sender, EnumChatFormatting.RED, "recipetabs.reloadFailed");
                    return;
                }
                applyConfig.run();
                recipeTabs.refresh(language);
                message(sender, EnumChatFormatting.GREEN, "recipetabs.reloaded");
                break;
            case "diagnose":
                diagnoseTabs(sender, recipeTabs.refresh(language));
                break;
            default:
                throw new WrongUsageException("neikit.command.recipetabs.usage");
        }
    }

    private static void diagnoseTabs(ICommandSender sender, Set<String> known) {
        RecipeTabRules rules = Settings.recipeTabs;
        boolean warnings = false;
        Set<String> ordered = new LinkedHashSet<>(rules.order);
        ordered.addAll(rules.tail);
        for (String id : ordered) {
            if (!known.contains(id)) {
                message(sender, EnumChatFormatting.YELLOW, "recipetabs.unknownOrder", id);
                warnings = true;
            }
        }
        for (String id : rules.hidden) {
            if (!known.contains(id)) {
                message(sender, EnumChatFormatting.YELLOW, "recipetabs.unknownHidden", id);
                warnings = true;
            }
        }
        if (!warnings) {
            message(sender, EnumChatFormatting.GREEN, "recipetabs.valid");
        }
    }

    private void setDisplay(ICommandSender sender, String id, boolean display) {
        tracker.catalog.refresh();
        Set<RecipeMachines.Category> candidates = tracker.catalog.resolve(id);
        if (candidates.isEmpty()) {
            message(sender, EnumChatFormatting.YELLOW, "unknown", id);
        } else if (candidates.size() > 1) {
            message(sender, EnumChatFormatting.YELLOW, "ambiguous", id);
        } else {
            RecipeMachines.Category category = candidates.iterator().next();
            Settings.setCategoryDisplay(category.id, display);
            message(sender, EnumChatFormatting.GREEN, display ? "displayOn" : "displayOff", RecipeMachines.title(category.id));
        }
    }

    private void editFavorites(ICommandSender sender, Edit edit) {
        Minecraft mc = Minecraft.getMinecraft();
        if (mc.theWorld == null || mc.thePlayer == null || NEIClientConfig.world == null || !NEIClientConfig.isEnabled()) {
            message(sender, EnumChatFormatting.RED, "noWorld");
            return;
        }
        MovingObjectPosition hit = mc.thePlayer.rayTrace(mc.playerController.getBlockReachDistance(), 1.0F);
        if (hit == null || hit.typeOfHit != MovingObjectPosition.MovingObjectType.BLOCK
                || mc.theWorld.isAirBlock(hit.blockX, hit.blockY, hit.blockZ)) {
            message(sender, EnumChatFormatting.RED, "aim");
            return;
        }
        Set<String> ids = tracker.targetedCategories(mc, hit);
        if (ids.isEmpty()) {
            message(sender, EnumChatFormatting.RED, "aim");
            return;
        }
        ChunkPosition pos = new ChunkPosition(hit.blockX, hit.blockY, hit.blockZ);
        if (tracker.editFavorites(mc.theWorld, pos, ids, edit)) {
            message(sender, EnumChatFormatting.GREEN, edit == Edit.ADD ? "fav" : "unfav");
        } else {
            message(sender, EnumChatFormatting.YELLOW, edit == Edit.ADD ? "alreadyFav" : "noFav");
        }
    }

    @Override
    @SuppressWarnings("unchecked")
    public List<String> addTabCompletionOptions(ICommandSender sender, String[] args) {
        if (args.length == 1) {
            return getListOfStringsMatchingLastWord(args, "fav", "unfav", "handler", "help", "tabmanager", "recipetabs", "me");
        }
        if (args.length == 2 && "me".equals(args[0])) {
            return getListOfStringsMatchingLastWord(args, "bind", "status", "unbind");
        }
        if (args.length == 2 && "unfav".equals(args[0])) {
            return getListOfStringsMatchingLastWord(args, "all", "allother");
        }
        if (args.length == 2 && "recipetabs".equals(args[0])) {
            return getListOfStringsMatchingLastWord(args, "diagnose", "reload");
        }
        if (args.length >= 2 && "handler".equals(args[0])) {
            if (args.length == 2) {
                return getListOfStringsMatchingLastWord(args, "display");
            }
            if (args.length == 4 && "display".equals(args[1])) {
                return getListOfStringsMatchingLastWord(args, "true", "false");
            }
            if (args.length == 3 && "display".equals(args[1])) {
                tracker.catalog.refresh();
                return getListOfStringsMatchingLastWord(args, tracker.catalog.ids().toArray(new String[0]));
            }
        }
        return null;
    }

    private static void message(ICommandSender sender, EnumChatFormatting color, String key, Object... args) {
        ChatComponentTranslation message = new ChatComponentTranslation("neikit.command." + key, args);
        message.getChatStyle().setColor(color);
        sender.addChatMessage(message);
    }
}
