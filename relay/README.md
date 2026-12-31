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

## Build

```
./gradlew :relay:shadowJar
```

Produces `relay/build/libs/teamlocator-relay-all.jar` (self-contained).

## Run on a VPS

```
java -jar teamlocator-relay-all.jar --port 8080
```

Flags: `--port` (default 8080), `--host` (default 0.0.0.0), `--data-dir` (default: working
directory), `--dashboard-url` (default `https://dash.spog.dev/`), `--dashboard-secret`.

## Moderation (SpogStats dashboard)

There are no in-game admin commands. The blacklist / whitelist, the global blacklist and ping-colour
overrides are all managed on the relay's page of the SpogStats dashboard. The relay reports its
connected players there once a minute and pulls the rules back, then enforces them itself: a denied
player is refused at auth and disconnected if they are already connected.

Give the relay the project secret from the dashboard (Relay page → Integration) through the
environment, so it does not show up in `ps`:

```ini
# in the [Service] section
Environment=RELAY_DASHBOARD_SECRET=...
```

The last rules received are cached in `dashboard-cache.json` in the data dir, so a relay restarted
while the dashboard is down keeps enforcing them. Without a secret the relay runs open to everyone.

Run it under systemd so it survives logout:

```ini
# /etc/systemd/system/teamlocator-relay.service
[Unit]
Description=TeamLocator Relay
After=network.target

[Service]
ExecStart=/usr/bin/java -jar /opt/teamlocator/teamlocator-relay-all.jar --port 8080
Restart=always
User=teamlocator

[Install]
WantedBy=multi-user.target
```

```
sudo systemctl enable --now teamlocator-relay
```

## Client settings and trust lists

The relay configures part of the mod's settings screen from `client-config.json` in its data
directory. It is written with the defaults on first start and re-read within a few seconds of being
saved, so changes need no restart. A file that will not parse is ignored, with a warning in the log.

```json
{
  "trustList": true,
  "banners": [
    { "tab": "trust", "before": "top", "text": "Trust lists are going away. Use [groups](groups)." }
  ]
}
```

`trustList: false` takes trust lists out of current clients (protocol v6+): no Trust List tab, their
saved lists ignored (not deleted), and they only hear from players they share a group with. Older
clients keep their trust lists and the relay keeps serving `trust-update` for them. Set it back to
`true` and everyone's lists return.

`banners` show in the settings screen of current clients:

- `tab`: `general`, `locations`, `chat`, `groups`, `hud`, `pings`, `toasts`, `integrations` or `trust` (the last
  is gone while `trustList` is false).
- `before`: `top` (default), `bottom`, a section as `section.<name>` or a setting by name, taken from
  the mod's language keys after `relay.config.`: for example `section.sharing`, `share_location`,
  `hud_scale`. An unknown name puts the banner at the bottom.
- `text`: any message. `\n` breaks the line; `[words](groups)` links to the Groups menu.

## TLS (use `wss://` for real use)

Don't terminate TLS in Java — put Caddy in front and let it handle certs automatically:

```
# /etc/caddy/Caddyfile
relay.example.com {
    reverse_proxy localhost:8080
}
```

Clients then point at `wss://relay.example.com`. Plain `ws://host:8080` is fine for local testing,
but over the internet it would send coordinates in the clear — use `wss://`.

Open the port in your firewall (or just 443 if Caddy fronts it).

## Protocol

JSON over WebSocket, one object per frame, discriminated by `type`. See
`protocol/Messages.java`. Client → relay: `hello`, `auth-response`, `trust-update`, `block-update`,
`position-update`, `ping`. Relay → client: `auth-challenge`, `auth-ok`, `auth-fail`,
`position-snapshot`, `ping-broadcast`.

## Tests

```
./gradlew :relay:test
```

Drives the real relay over real WebSockets and asserts the security properties: no leak to untrusted
viewers, mutual-trust ping gating, block-list suppression, cross-server isolation, and that an
unauthenticated socket can neither inject trust state nor read positions.
