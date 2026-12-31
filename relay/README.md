# TeamLocator Relay

A standalone WebSocket service that routes coordinates and attack pings between mutually-trusting
TeamLocator players — **independently of the Minecraft server they're on**. This is what lets the mod
work on any server, including public ones that don't (and can't) install a Fabric mod.

## Why this exists

Minecraft custom packets are relayed by the game server, so a server without the mod simply drops
them. The only way to share data between two modded clients on an arbitrary server is an out-of-game
side channel — this relay, which you host.

## Security model

- **Identity is verified with Mojang.** On connect, the relay issues a random nonce; the client calls
  `joinServer(profileId, accessToken, nonce)` against Mojang's session server, and the relay then
  calls `hasJoinedServer(name, nonce, ip)`. Only if Mojang vouches does the connection get a UUID —
  **taken from Mojang's response, never from anything the client claimed.** A griefer cannot connect
  as someone else's UUID to harvest their teammates' coordinates.
- **Trust gating is enforced here, not on the client.** A position is sent to a viewer only if the
  owner's uploaded trust set contains that viewer. Patching a client cannot make it see more.
- **Pings require mutual trust** and are dropped if the recipient blocked the sender.
- **Scoped per Minecraft server.** You only ever see teammates who are on the *same* MC server as
  you, so a global trust list can't leak your position across unrelated servers.

Known limits, stated plainly:
- The relay operator (you) can see the coordinates it routes — it must, in order to route them.
- On **offline-mode / cracked** servers there is no real Mojang account to verify, so identity
  can't be established this way.
- Coordinates are self-reported by each client, so a client could report false positions. Fine for a
  cooperative friend group; not a defense against a malicious teammate.
