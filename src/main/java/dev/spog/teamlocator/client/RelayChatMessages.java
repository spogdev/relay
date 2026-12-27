package dev.spog.teamlocator.client;

import dev.spog.teamlocator.client.config.TeamConfig;
import dev.spog.teamlocator.client.groups.Group;
import dev.spog.teamlocator.client.groups.Groups;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;

import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Renders relay chat and shared waypoints into the Minecraft chat log.
 *
 * <p>Relay messages are deliberately distinct from server chat: they carry a coloured
 * {@code [Relay Chat]} prefix so it is never ambiguous whether something was said to your trusted
 * group or to everyone on the server. Confusing the two is the failure mode that actually matters —
 * it is how a private message gets read aloud in public.
 */
@Environment(EnvType.CLIENT)
public final class RelayChatMessages {
    /**
     * The prefix's colour. Aqua reads clearly on both the light and dark chat backgrounds and is not
     * used by vanilla system messages, so it does not collide with anything the server sends.
     */
    private static final ChatFormatting PREFIX_COLOR = ChatFormatting.AQUA;
    /** The message body: white, so the text itself stays as readable as ordinary chat. */
    private static final ChatFormatting BODY_COLOR = ChatFormatting.WHITE;
    private static final ChatFormatting WAYPOINT_COLOR = ChatFormatting.GREEN;

    private RelayChatMessages() {
    }

    /**
     * Show an incoming relay chat message as {@code [Relay Chat] <player>: <message>}.
     *
     * <p>The prefix carries a hover listing everyone the relay delivered to, so you can check who
     * could read a message before or after saying something sensitive.
     */
    public static void show(Minecraft mc, UUID sender, String text, List<UUID> recipients) {
        MutableComponent prefix = Component.literal("[Relay Chat]")
                .withStyle(PREFIX_COLOR)
                .withStyle(style -> style.withHoverEvent(
                        new HoverEvent.ShowText(recipientTooltip(mc, recipients))));

        RelayChat.send(prefix
                .append(Component.literal(" <" + PlayerNames.displayName(mc, sender) + "> ")
                        .withStyle(PREFIX_COLOR))
                .append(Mentions.styled(text, Style.EMPTY.withColor(BODY_COLOR), Mentions.namesHere())));
        if (!sender.equals(mc.getUser().getProfileId()) && Mentions.sharesGroupHere(sender)
                && Mentions.mentionsMe(text)) {
            Mentions.ping();
        }
    }

    /**
     * Show a group chat message as {@code [<group>] <player> <message>}, the group's name in the
     * relay chat colour so it reads as relay chat rather than the server's.
     */
    public static void showGroup(Group group, String sender, String text) {
        RelayChat.send(Component.literal("[" + group.name + "]").withStyle(PREFIX_COLOR)
                .append(Component.literal(" <" + sender + "> ").withStyle(PREFIX_COLOR))
                .append(Mentions.styled(text, Style.EMPTY.withColor(BODY_COLOR), Mentions.names(group))));
    }

    /** Show a line about the group, as {@code [<group>] <player> joined the group}. */
    public static void showGroupEvent(String group, String player, String what) {
        RelayChat.send(Component.literal("[" + group + "]").withStyle(PREFIX_COLOR)
                .append(Component.literal(" " + player + " " + what).withStyle(ChatFormatting.GRAY)));
    }

    /**
     * Show a shared waypoint as {@code [<group>] Waypoint: <name> @ <x>, <y>, <z> [Add]}, the same
     * line for the player who shared it and for those who receive it.
     *
     * <p>It follows Chat Forwarding like any group message, on both ends.
     *
     * <p>Presented as an offer rather than written straight into the receiver's waypoint list:
     * sharing is one-way, so anyone who has added you could otherwise drop entries into your map
     * without consent.
     */
    public static void showWaypoint(UUID sender, String name, int x, int y, int z, String dimension) {
        // Quote the name so one containing spaces still parses as a single argument.
        String command = "/relaywaypoint \"" + name.replace("\"", "") + "\" "
                + x + " " + y + " " + z + " " + dimension;

        Group group = waypointGroup(sender);
        // A group's waypoint follows Chat Forwarding, as its messages do. It has no @ to pass Mentions Only.
        if (group != null && TeamLocatorClient.CONFIG.chatForwarding != TeamConfig.ChatForwarding.ENABLED) {
            return;
        }
        String heading = group == null ? "Relay Chat" : group.name;
        MutableComponent line = Component.literal("[" + heading + "]").withStyle(PREFIX_COLOR)
                .append(Component.literal(" Waypoint: ").withStyle(WAYPOINT_COLOR))
                .append(Component.literal(name).withStyle(ChatFormatting.WHITE))
                .append(Component.literal(" @ " + x + ", " + y + ", " + z + " ")
                        .withStyle(ChatFormatting.GRAY))
                .append(Component.literal("[Add]")
                        .withStyle(Style.EMPTY
                                .withColor(ChatFormatting.GREEN)
                                .withUnderlined(true)
                                // SuggestCommand, not RunCommand: RunCommand routes through
                                // sendUnattendedCommand straight to the Minecraft server, which
                                // would both fail (this is a client-only command the server has
                                // never heard of) and publish the coordinates to everyone. Suggest
                                // only calls insertText locally, so the click prefills the chat box
                                // and the user presses enter to run it client-side.
                                .withClickEvent(new ClickEvent.SuggestCommand(command))
                                .withHoverEvent(new HoverEvent.ShowText(
                                        Component.literal(
                                                "Click to fill in the add command, then press "
                                                        + "enter")))));
        RelayChat.send(line);
    }

    /**
     * The group a waypoint's line is headed by, or null if there is none. A share reaches every group
     * the sharer is in, so of those on this server that both ends are in (for the sharer, those with a
     * member they share with) it is the Default Chat's, else the first.
     */
    private static Group waypointGroup(UUID sender) {
        TeamConfig config = TeamLocatorClient.CONFIG;
        boolean mine = sender.equals(Groups.self());
        Set<UUID> shared = config.effectiveSharingSet();
        List<Group> both = Groups.here().stream()
                .filter(g -> mine ? shared.stream().anyMatch(g::has) : g.has(sender))
                .toList();
        return both.stream()
                .filter(g -> g.id.equals(config.defaultGroupId()))
                .findFirst()
                .orElse(both.isEmpty() ? null : both.get(0));
    }

    /** The hover text listing who a message reached. */
    private static Component recipientTooltip(Minecraft mc, List<UUID> recipients) {
        if (recipients == null || recipients.isEmpty()) {
            return Component.literal("Nobody else received this message")
                    .withStyle(ChatFormatting.GRAY);
        }
        MutableComponent tooltip = Component.literal("Received by:\n")
                .withStyle(ChatFormatting.GRAY);
        for (int i = 0; i < recipients.size(); i++) {
            tooltip.append(Component.literal(PlayerNames.displayName(mc, recipients.get(i)))
                    .withStyle(ChatFormatting.WHITE));
            if (i < recipients.size() - 1) {
                tooltip.append(Component.literal("\n").withStyle(ChatFormatting.GRAY));
            }
        }
        return tooltip;
    }
}
