package dev.spog.teamlocator.relay;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.time.Duration;
import java.util.Optional;

/**
 * Group chat archived to a Discord channel by a bot: a public thread per group, and a message per
 * batch of lines. See {@link ChatLog} for what goes in them.
 *
 * <p>Every call waits out Discord's rate limits rather than failing on them: a 429 is retried after
 * the {@code retry_after} it carries, and a call that used the last request of its bucket waits for
 * the bucket to reset before returning, so the next one does not hit the limit at all.
 *
 * <p>Mentions are switched off on every post, so a line of chat saying {@code @everyone} is only
 * text in the archive.
 */
final class DiscordArchive implements ChatLog.Archive {
    private static final Logger LOG = LoggerFactory.getLogger(DiscordArchive.class);
    private static final Gson GSON = new Gson();
    private static final String API = "https://discord.com/api/v10/";
    /** Discord's error code for posting to an archived thread. */
    private static final int THREAD_ARCHIVED = 50083;
    /** Discord's error code for a channel or thread that does not exist. */
    private static final int UNKNOWN_CHANNEL = 10003;
    private static final int ATTEMPTS = 6;

    private final String token;
    private final String channel;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();

    DiscordArchive(String token, String channel) {
        this.token = token;
        this.channel = channel;
    }

    @Override
    public String createThread(String name) throws IOException {
        JsonObject body = new JsonObject();
        body.addProperty("name", name.length() > 100 ? name.substring(0, 100) : name);
        body.addProperty("type", 11); // public, without a starter message
        body.addProperty("auto_archive_duration", 10080);
        return call("POST", "channels/" + channel + "/threads", body).get("id").getAsString();
    }

    @Override
    public String post(String thread, String content) throws IOException {
        JsonObject body = new JsonObject();
        body.addProperty("content", content);
        JsonObject mentions = new JsonObject();
        mentions.add("parse", new JsonArray());
        body.add("allowed_mentions", mentions);
        try {
            return call("POST", "channels/" + thread + "/messages", body).get("id").getAsString();
        } catch (DiscordError e) {
            if (e.code == UNKNOWN_CHANNEL || e.status == 404) {
                throw new ChatLog.ThreadGone("thread " + thread + " is gone");
            }
            if (e.code != THREAD_ARCHIVED) {
                throw e;
            }
        }
        // Archived after a week quiet: open it again and post once more.
        JsonObject open = new JsonObject();
        open.addProperty("archived", false);
        call("PATCH", "channels/" + thread, open);
        return call("POST", "channels/" + thread + "/messages", body).get("id").getAsString();
    }

    @Override
    public String read(String thread, String message) throws IOException {
        return call("GET", "channels/" + thread + "/messages/" + message, null).get("content").getAsString();
    }

    @Override
    public List<String> ownThreads() throws IOException {
        // The guild's open threads are listed by the guild, the archived ones by the channel.
        // Only the bot's own count: anyone else's thread in the channel is not the archive's.
        String me = call("GET", "users/@me", null).get("id").getAsString();
        String guild = call("GET", "channels/" + channel, null).get("guild_id").getAsString();
        List<String> out = new ArrayList<>();
        collect(call("GET", "guilds/" + guild + "/threads/active", null), me, out);
        String before = null;
        while (true) {
            JsonObject page = call("GET", "channels/" + channel + "/threads/archived/public?limit=100"
                    + (before == null ? "" : "&before=" + URLEncoder.encode(before, StandardCharsets.UTF_8)), null);
            JsonArray threads = page.getAsJsonArray("threads");
            collect(page, me, out);
            if (threads == null || threads.isEmpty() || !page.has("has_more") || !page.get("has_more").getAsBoolean()) {
                return out;
            }
            before = threads.get(threads.size() - 1).getAsJsonObject().getAsJsonObject("thread_metadata")
                    .get("archive_timestamp").getAsString();
        }
    }

    /** The ids of the threads in {@code page} that are this channel's and the bot's. */
    private void collect(JsonObject page, String me, List<String> out) {
        JsonArray threads = page.getAsJsonArray("threads");
        if (threads == null) {
            return;
        }
        for (var element : threads) {
            JsonObject t = element.getAsJsonObject();
            if (channel.equals(string(t, "parent_id")) && me.equals(string(t, "owner_id"))) {
                out.add(t.get("id").getAsString());
            }
        }
    }

    private static String string(JsonObject o, String key) {
        return o.has(key) && !o.get(key).isJsonNull() ? o.get(key).getAsString() : null;
    }

    @Override
    public void deleteThread(String thread) throws IOException {
        try {
            call("DELETE", "channels/" + thread, null);
        } catch (DiscordError e) {
            if (e.code != UNKNOWN_CHANNEL && e.status != 404) {
                throw e;
            }
        }
    }

    /** A refusal from Discord: the HTTP status and Discord's own error code. */
    private static final class DiscordError extends IOException {
        final int status;
        final int code;

        DiscordError(int status, int code, String body) {
            super("Discord answered " + status + ": " + body);
            this.status = status;
            this.code = code;
        }
    }

    private JsonObject call(String method, String path, JsonObject body) throws IOException {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(API + path))
                .timeout(Duration.ofSeconds(20))
                .header("Authorization", "Bot " + token)
                .header("User-Agent", "DiscordBot (https://relay.spog.dev, 1)");
        if (body != null) {
            request.header("Content-Type", "application/json")
                    .method(method, HttpRequest.BodyPublishers.ofString(GSON.toJson(body)));
        } else {
            request.method(method, HttpRequest.BodyPublishers.noBody());
        }
        for (int attempt = 1; ; attempt++) {
            HttpResponse<String> response;
            try {
                response = http.send(request.build(), HttpResponse.BodyHandlers.ofString());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException("interrupted", e);
            }
            int status = response.statusCode();
            if (status == 429 && attempt < ATTEMPTS) {
                double wait = 1;
                try {
                    wait = GSON.fromJson(response.body(), JsonObject.class).get("retry_after").getAsDouble();
                } catch (RuntimeException ignored) {
                    // Fall back to a second.
                }
                LOG.info("Discord rate limit on {} {}; waiting {}s", method, path, wait);
                sleep((long) Math.ceil(wait * 1000) + 50);
                continue;
            }
            if (status >= 500 && attempt < ATTEMPTS) {
                sleep(1000L * attempt);
                continue;
            }
            if (status / 100 != 2) {
                int code = 0;
                try {
                    code = GSON.fromJson(response.body(), JsonObject.class).get("code").getAsInt();
                } catch (RuntimeException ignored) {
                    // Not Discord's JSON; the status says enough.
                }
                throw new DiscordError(status, code, response.body());
            }
            // The last request this bucket allows: wait for it to fill before anyone calls again.
            Optional<String> remaining = response.headers().firstValue("X-RateLimit-Remaining");
            Optional<String> resetAfter = response.headers().firstValue("X-RateLimit-Reset-After");
            if (remaining.isPresent() && remaining.get().equals("0") && resetAfter.isPresent()) {
                try {
                    sleep((long) Math.ceil(Double.parseDouble(resetAfter.get()) * 1000));
                } catch (NumberFormatException ignored) {
                    // No wait, then; a 429 would still be handled above.
                }
            }
            String text = response.body();
            return text == null || text.isBlank() ? new JsonObject() : GSON.fromJson(text, JsonObject.class);
        }
    }

    private static void sleep(long millis) throws IOException {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("interrupted", e);
        }
    }
}
