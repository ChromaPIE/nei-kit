package cr.chromapie.neikit;

import java.io.IOException;
import java.util.Arrays;
import java.util.List;
import java.util.Set;

import net.minecraft.block.Block;
import net.minecraft.client.Minecraft;
import net.minecraft.command.CommandBase;
import net.minecraft.command.ICommandSender;
import net.minecraft.command.WrongUsageException;
import net.minecraft.item.ItemStack;
import net.minecraft.util.ChatComponentTranslation;
import net.minecraft.util.EnumChatFormatting;
import net.minecraft.util.MovingObjectPosition;
import net.minecraft.world.ChunkPosition;

import codechicken.nei.NEIClientConfig;

final class HandlerCommand extends CommandBase {
    private final MachineTracker tracker;
    private final RecipeTabCatalog recipeTabs;
    private final Runnable openConfig;
    private final Runnable applyConfig;

    HandlerCommand(MachineTracker tracker, RecipeTabCatalog recipeTabs, Runnable openConfig, Runnable applyConfig) {
        this.tracker = tracker;
        this.recipeTabs = recipeTabs;
        this.openConfig = openConfig;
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
        } else if (args.length == 2 && "recipetabs".equals(args[0])) {
            recipeTabsCommand(sender, args[1]);
        } else if (args.length == 3 && "handler".equals(args[0]) && "manual_assign".equals(args[1])) {
            boolean manual = parseBoolean(sender, args[2]);
            Settings.setManualAssign(manual);
            message(sender, EnumChatFormatting.GREEN, manual ? "manual" : "automatic");
        } else if (args.length >= 3 && "handler".equals(args[0]) && "assign".equals(args[1])) {
            editAssignment(sender, String.join(" ", Arrays.copyOfRange(args, 2, args.length)));
        } else if (args.length >= 4 && "handler".equals(args[0]) && "display".equals(args[1])) {
            String id = String.join(" ", Arrays.copyOfRange(args, 2, args.length - 1));
            setDisplay(sender, id, parseBoolean(sender, args[args.length - 1]));
        } else if (args.length == 2 && "handler".equals(args[0]) && "revoke".equals(args[1])) {
            editAssignment(sender, null);
        } else {
            throw new WrongUsageException(getCommandUsage(sender));
        }
    }

    private static void showHelp(ICommandSender sender) {
        for (String topic : Arrays.asList("config", "manual", "assign", "revoke", "display", "categoryId", "recipetabs")) {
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
        for (String id : rules.order.keySet()) {
            if (!known.contains(id)) {
                message(sender, EnumChatFormatting.YELLOW, "recipetabs.unknownOrder", id);
                warnings = true;
            }
            if (rules.hidden.contains(id)) {
                message(sender, EnumChatFormatting.YELLOW, "recipetabs.overlap", id);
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

    private void editAssignment(ICommandSender sender, String id) {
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
        ChunkPosition pos = new ChunkPosition(hit.blockX, hit.blockY, hit.blockZ);
        tracker.assignments.read(NEIClientConfig.world, mc.theWorld.provider.dimensionId);
        if (id == null) {
            if (tracker.assignments.revoke(pos)) {
                tracker.invalidate();
                message(sender, EnumChatFormatting.GREEN, "revoked", hit.blockX, hit.blockY, hit.blockZ);
            } else {
                message(sender, EnumChatFormatting.YELLOW, "unassigned");
            }
            return;
        }

        tracker.catalog.refresh();
        Set<RecipeMachines.Category> candidates = tracker.catalog.resolve(id);
        if (candidates.isEmpty()) {
            message(sender, EnumChatFormatting.YELLOW, "unknown", id);
            return;
        }
        Block block = mc.theWorld.getBlock(hit.blockX, hit.blockY, hit.blockZ);
        ItemStack stack = RecipeMachines.pick(block, mc.theWorld, mc.thePlayer, hit);
        RecipeMachines.Category match = null;
        for (RecipeMachines.Category category : candidates) {
            if (category.matches(block, stack)) {
                if (match != null) {
                    message(sender, EnumChatFormatting.YELLOW, "ambiguous", id);
                    return;
                }
                match = category;
            }
        }
        if (match == null) {
            message(sender, EnumChatFormatting.YELLOW, "incompatible", id);
            return;
        }
        tracker.assignments.assign(pos, match.id);
        tracker.invalidate();
        String name = EnumChatFormatting.getTextWithoutFormattingCodes(stack.getDisplayName());
        message(sender, EnumChatFormatting.GREEN, "assigned", name, hit.blockX, hit.blockY, hit.blockZ,
                RecipeMachines.title(match.id));
    }

    @Override
    @SuppressWarnings("unchecked")
    public List<String> addTabCompletionOptions(ICommandSender sender, String[] args) {
        if (args.length == 1) {
            return getListOfStringsMatchingLastWord(args, "handler", "help", "recipetabs");
        }
        if (args.length == 2 && "recipetabs".equals(args[0])) {
            return getListOfStringsMatchingLastWord(args, "diagnose", "reload");
        }
        if (args.length >= 2 && "handler".equals(args[0])) {
            if (args.length == 2) {
                return getListOfStringsMatchingLastWord(args, "assign", "revoke", "manual_assign", "display");
            }
            if ((args.length == 3 && "manual_assign".equals(args[1]))
                    || (args.length == 4 && "display".equals(args[1]))) {
                return getListOfStringsMatchingLastWord(args, "true", "false");
            }
            if (args.length == 3 && ("assign".equals(args[1]) || "display".equals(args[1]))) {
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
