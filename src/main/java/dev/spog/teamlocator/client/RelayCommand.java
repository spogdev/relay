package dev.spog.teamlocator.client;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import dev.spog.teamlocator.client.config.TeamConfig;
import dev.spog.teamlocator.client.config.TrustEntry;
import dev.spog.teamlocator.client.gui.TeamLocatorConfigScreen;
import dev.spog.teamlocator.client.net.NameLookup;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandManager;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.PlayerListEntry;
import net.minecraft.command.CommandSource;

import java.util.Locale;
import java.util.UUID;

/**
 * {@code /relay}, typed in chat:
 * <ul>
 *   <li>{@code /relay trust add <player>} adds a player to the trust list in use, by name, whether
 *       or not they are online -- the same as the Add box on the Trust List tab;</li>
 *   <li>{@code /relay trust remove <player>} takes them off it;</li>
 *   <li>{@code /relay config} opens the settings.</li>
 * </ul>
 * A client command, so it never reaches the server.
 */
@Environment(EnvType.CLIENT)
public final class RelayCommand {
    /** Set by {@code /relay config}; the settings open on the next tick, once chat has closed. */
    private static boolean openConfig;

    private RelayCommand() {
    }

    public static void register() {
        // Names in the tab list, for adding someone you are playing alongside.
        SuggestionProvider<FabricClientCommandSource> online = (ctx, builder) ->
                CommandSource.suggestMatching(ctx.getSource().getPlayerNames(), builder);
        // Names on the list in use, for taking someone off it.
        SuggestionProvider<FabricClientCommandSource> trusted = (ctx, builder) -> {
            TeamConfig.TrustList list = TeamLocatorClient.CONFIG.activeList();
            return CommandSource.suggestMatching(list == null ? java.util.List.of()
                    : list.trusted.stream().map(e -> e.name).filter(n -> n != null).toList(), builder);
        };
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, buildContext) ->
                dispatcher.register(ClientCommandManager.literal("relay")
                        .then(ClientCommandManager.literal("trust")
                                .then(ClientCommandManager.literal("add")
                                        .then(ClientCommandManager.argument("player", StringArgumentType.word())
                                                .suggests(online)
                                                .executes(ctx -> {
                                                    add(StringArgumentType.getString(ctx, "player"));
                                                    return 1;
                                                })))
                                .then(ClientCommandManager.literal("remove")
                                        .then(ClientCommandManager.argument("player", StringArgumentType.word())
                                                .suggests(trusted)
                                                .executes(ctx -> {
                                                    remove(StringArgumentType.getString(ctx, "player"));
                                                    return 1;
                                                }))))
                        .then(ClientCommandManager.literal("config").executes(ctx -> {
                            openConfig = true;
                            return 1;
                        }))));
    }

    /** Opens the settings if {@code /relay config} asked for them. Called every client tick. */
    public static void tick(MinecraftClient mc) {
        if (openConfig) {
            openConfig = false;
            mc.setScreen(new TeamLocatorConfigScreen(null, TeamLocatorClient.CONFIG));
        }
    }

    /**
     * Adds {@code name} to the list in use: straight from the tab list when they are on this
     * server, else looked up with Mojang, so an offline teammate can be added too.
     */
    private static void add(String name) {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (TeamLocatorClient.CONFIG.activeList() == null) {
            RelayChat.send(RelayLang.text("relay.command.no_list"));
            return;
        }
        PlayerListEntry listed = mc.getNetworkHandler() != null
                ? mc.getNetworkHandler().getPlayerListEntry(name) : null;
        if (listed != null) {
            add(listed.getProfile().id(), listed.getProfile().name());
            return;
        }
        NameLookup.resolve(name).whenComplete((resolved, error) -> mc.execute(() -> {
            if (error != null || resolved == null) {
                RelayChat.send(RelayLang.text("relay.config.lookup_failed", RelayChat.value(name)));
            } else {
                add(resolved.id(), resolved.name());
            }
        }));
    }

    private static void add(UUID id, String name) {
        TeamConfig.TrustList list = TeamLocatorClient.CONFIG.activeList();
        if (list == null) {
            RelayChat.send(RelayLang.text("relay.command.no_list"));
            return;
        }
        if (list.trusted.stream().anyMatch(e -> id.toString().equals(e.uuid))) {
            RelayChat.send(RelayLang.text("relay.command.already_trusted", RelayChat.value(name)));
            return;
        }
        list.trusted.add(new TrustEntry(id, name));
        TeamLocatorClient.CONFIG.save();
        TeamLocatorClient.syncToServer();
        RelayChat.send(RelayLang.text("relay.toggle_target.added", RelayChat.value(name)));
    }

    /** Takes {@code name} off the list in use, matched on the name stored with them. */
    private static void remove(String name) {
        TeamConfig.TrustList list = TeamLocatorClient.CONFIG.activeList();
        if (list == null) {
            RelayChat.send(RelayLang.text("relay.command.no_list"));
            return;
        }
        String wanted = name.toLowerCase(Locale.ROOT);
        TrustEntry match = list.trusted.stream()
                .filter(e -> e.name != null && e.name.toLowerCase(Locale.ROOT).equals(wanted))
                .findFirst().orElse(null);
        if (match == null) {
            RelayChat.send(RelayLang.text("relay.command.not_trusted", RelayChat.value(name)));
            return;
        }
        list.trusted.remove(match);
        TeamLocatorClient.CONFIG.save();
        TeamLocatorClient.syncToServer();
        RelayChat.send(RelayLang.text("relay.toggle_target.removed", RelayChat.value(match.name)));
    }
}
