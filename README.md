# Relay Mod

A client-side Fabric mod that lets a team find each other: teammates' faces, coordinates, health
and armor on your HUD, markers in the world, map pings, and a team chat, all passed through a small
relay server rather than the Minecraft server you are playing on.

## Groups

Who you share with comes from your **groups**. A group belongs to the server it was made on, and
everyone in it shares with everyone else there.

- **Open Menu** (unbound by default, set it in Controls) opens the Groups menu in game. The
  multiplayer screen has a **Groups** button too.
- Make a group, invite players, and chat with them from the menu. Each group's settings let you
  mute it, or mute or hide one member.

Commands:

| Command | What it does |
|---|---|
| `/relay group create <name>` | Makes a group on the server you are on |
| `/relay group invite <player>` | Invites a player to your group here |
| `/relay group accept <name>` | Accepts an invite to the group with that name |
| `/relay config` | Opens the settings |

## Chat and mentions

Start a message with the chat prefix (`#` by default) to send it to your group instead of the
server. `@name` of someone in the group shows in blue and plays a ping for them. **Chat Forwarding**
(Settings → Groups) picks which group messages also show in Minecraft chat: all of them, none, or
only the ones that mention you.

## Keybinds

All unbound by default: **Open Config**, **Open Menu**, **Toggle HUD**, **Toggle Player Markers**,
**Ping** and **Show Paths (Hold)**.

## Blocking and permissions

Block a player on the Relay menu's Blocked tab to hide their relay chat messages and waypoints;
accepting an invite to a group they are in asks first. **Per Player Permission Syncing** (Settings →
Groups) decides whether muting a member, or not sharing with them, applies in one group, in every
group on that server, or everywhere.

## Trust lists

Trust lists still work and can be edited in Settings → Trust List, but groups replace them and they
may be removed in a future update. Switch to groups before then.

The relay can switch them off, and put messages in the settings screen; see
[relay/README.md](relay/README.md#client-settings-and-trust-lists).

## More

- [Setting up a relay](docs/SETUP.md)
- [How it works](docs/ARCHITECTURE.md)
