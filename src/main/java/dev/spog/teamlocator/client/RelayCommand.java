package dev.spog.teamlocator.client;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import dev.spog.teamlocator.client.config.TeamConfig;
import dev.spog.teamlocator.client.groups.Group;
import dev.spog.teamlocator.client.groups.Groups;
import dev.spog.teamlocator.client.gui.RelayMenuScreen;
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

import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * {@code /relay}, typed in chat:
 * <ul>
 *   <li>{@code /relay group create <name>} starts a group on this server;</li>
 *   <li>{@code /relay group invite <player>} invites a player, by name, whether or not they are
 *       online, to the group on this server you can invite to;</li>
 *   <li>{@code /relay group accept <name>} takes the invite to the group with that name;</li>
 *   <li>{@code /relay config} opens the settings.</li>
 * </ul>
 * A client command, so it never reaches the server.
 */
@Environment(EnvType.CLIENT)
public final class RelayCommand {
    /** The longest group name, as the menu's Create box allows. */
    private static final int MAX_GROUP_NAME = 24;

    /** Set by {@code /relay config}; the settings open on the next tick, once chat has closed. */
    private static boolean openConfig;
    /** The invite {@code accept} has a question about before taking it. */
    private static Groups.Invite toAsk;

    private RelayCommand() {
    }

    public static void register() {
        // Names in the tab list, for inviting someone you are playing alongside.
        SuggestionProvider<FabricClientCommandSource> online = (ctx, builder) ->
                CommandSource.suggestMatching(ctx.getSource().getPlayerNames(), builder);
        // The groups this player has been invited to.
        SuggestionProvider<FabricClientCommandSource> invited = (ctx, builder) ->
                CommandSource.suggestMatching(Groups.invites().stream().map(Groups.Invite::name).toList(),
                        builder);
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, buildContext) ->
                dispatcher.register(ClientCommandManager.literal("relay")
                        .then(ClientCommandManager.literal("group")
                                .then(ClientCommandManager.literal("create")
                                        .then(ClientCommandManager.argument("name", StringArgumentType.greedyString())
                                                .executes(ctx -> {
                                                    create(StringArgumentType.getString(ctx, "name"));
                                                    return 1;
                                                })))
                                .then(ClientCommandManager.literal("invite")
                                        .then(ClientCommandManager.argument("player", StringArgumentType.word())
                                                .suggests(online)
                                                .executes(ctx -> {
                                                    invite(StringArgumentType.getString(ctx, "player"));
                                                    return 1;
                                                })))
                                .then(ClientCommandManager.literal("accept")
                                        .then(ClientCommandManager.argument("name", StringArgumentType.greedyString())
                                                .suggests(invited)
                                                .executes(ctx -> {
                                                    accept(StringArgumentType.getString(ctx, "name"));
                                                    return 1;
                                                }))))
                        .then(ClientCommandManager.literal("config").executes(ctx -> {
                            openConfig = true;
                            return 1;
                        }))));
    }

    /** Opens the screen a command asked for, if one did. Called every client tick. */
    public static void tick(MinecraftClient mc) {
        if (toAsk != null) {
            Groups.Invite invite = toAsk;
            toAsk = null;
            RelayMenuScreen menu = RelayMenuScreen.inGame();
            mc.setScreen(menu);
            menu.askToJoin(invite, () -> join(invite), menu::close);
        }
        if (openConfig) {
            openConfig = false;
            mc.setScreen(new TeamLocatorConfigScreen(null, TeamLocatorClient.CONFIG));
        }
    }

    /** Starts a group called {@code name} on the server this player is on. */
    private static void create(String name) {
        String trimmed = name.trim();
        if (!connected()) {
            return;
        }
        if (MinecraftClient.getInstance().getNetworkHandler() == null) {
            RelayChat.send(RelayLang.text("relay.command.group.not_on_server"));
            return;
        }
        if (trimmed.length() > MAX_GROUP_NAME) {
            RelayChat.send(RelayLang.text("relay.command.group.name_too_long", MAX_GROUP_NAME));
            return;
        }
        Groups.create(trimmed);
        RelayChat.send(RelayLang.text("relay.command.group.created", RelayChat.value(trimmed)));
    }

    /**
     * Invites {@code name} to the group on this server this player can invite to: straight from the
     * tab list when they are on this server, else looked up with Mojang, so an offline teammate can
     * be invited too.
     */
    private static void invite(String name) {
        if (!connected()) {
            return;
        }
        Group group = inviteTarget();
        if (group == null) {
            return;
        }
        MinecraftClient mc = MinecraftClient.getInstance();
        PlayerListEntry listed = mc.getNetworkHandler() != null ? mc.getNetworkHandler().getPlayerListEntry(name) : null;
        if (listed != null) {
            invite(group, listed.getProfile().id(), listed.getProfile().name());
            return;
        }
        NameLookup.resolve(name).whenComplete((resolved, error) -> mc.execute(() -> {
            if (error != null || resolved == null) {
                RelayChat.send(RelayLang.text("relay.config.lookup_failed", RelayChat.value(name)));
            } else {
                invite(group, resolved.id(), resolved.name());
            }
        }));
    }

    private static void invite(Group group, UUID id, String name) {
        Groups.invite(group, id, name);
        RelayChat.send(RelayLang.text("relay.command.group.invited", RelayChat.value(name),
                RelayChat.value(group.name)));
    }

    /**
     * The group an invite goes to: the only group on this server this player can invite to, or,
     * when there are several, the one the chat prefix sends to. Null, having said why, when
     * neither picks one.
     */
    private static Group inviteTarget() {
        UUID self = Groups.self();
        List<Group> open = Groups.here().stream().filter(g -> g.ownedBy(self) || g.invites).toList();
        if (open.isEmpty()) {
            RelayChat.send(RelayLang.text("relay.command.group.none_here"));
            return null;
        }
        if (open.size() == 1) {
            return open.get(0);
        }
        TeamConfig config = TeamLocatorClient.CONFIG;
        String chatting = config.defaultGroupId();
        for (Group g : open) {
            if (g.id.equals(chatting)) {
                return g;
            }
        }
        RelayChat.send(RelayLang.text("relay.command.group.which"));
        return null;
    }

    /**
     * Takes the invite to the group called {@code name}, ignoring case: one to a group on this
     * server first, should two groups share the name.
     */
    private static void accept(String name) {
        if (!connected()) {
            return;
        }
        String wanted = name.trim().toLowerCase(Locale.ROOT);
        String here = TeamConfig.currentRelayScope();
        Groups.Invite match = null;
        for (Groups.Invite invite : Groups.invites()) {
            if (invite.name() == null || !invite.name().toLowerCase(Locale.ROOT).equals(wanted)) {
                continue;
            }
            if (match == null || (here != null && here.equals(invite.server()))) {
                match = invite;
            }
        }
        if (match == null) {
            RelayChat.send(RelayLang.text("relay.command.group.no_invite", RelayChat.value(name.trim())));
            return;
        }
        if (JoinChecks.needed(TeamLocatorClient.CONFIG, match)) {
            // Asked in the Relay menu, which opens on the next tick, once chat has closed.
            toAsk = match;
            return;
        }
        join(match);
    }

    private static void join(Groups.Invite invite) {
        // Asked again: time has passed if the player was answering questions.
        if (!connected()) {
            return;
        }
        if (Groups.invites().stream().noneMatch(i -> i.group().equals(invite.group()))) {
            RelayChat.send(RelayLang.text("relay.command.group.no_invite", RelayChat.value(invite.name())));
            return;
        }
        Groups.answer(invite, true);
        RelayChat.send(RelayLang.text("relay.command.group.accepted", RelayChat.value(invite.name())));
    }

    /** Whether the relay is there to send to, saying so when it is not. */
    private static boolean connected() {
        if (TeamLocatorClient.RELAY.isReady()) {
            return true;
        }
        RelayChat.send(RelayLang.text("relay.command.not_connected"));
        return false;
    }
}
