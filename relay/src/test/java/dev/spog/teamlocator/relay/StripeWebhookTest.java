package dev.spog.teamlocator.relay;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.file.attribute.FileTime;
import java.nio.file.Files;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class StripeWebhookTest {
    private static final String SECRET = "whsec_test";
    private static final UUID PLAYER = UUID.fromString("404c65c6-4d60-4e25-bdf3-65ba27257df3");

    @TempDir
    Path dir;

    private final List<UUID> told = new ArrayList<>();

    private StripeWebhook webhook(Supporters supporters) throws IOException {
        return new StripeWebhook(new InetSocketAddress("127.0.0.1", 0), SECRET, supporters, () -> 500, told::add);
    }

    private static String paid(String reference, int amount, String currency, String status) {
        return """
                {"type":"checkout.session.completed","data":{"object":{"payment_intent":"pi_1",\
                "client_reference_id":%s,"amount_total":%d,"currency":"%s","payment_status":"%s"}}}"""
                .formatted(reference == null ? "null" : "\"" + reference + "\"", amount, currency, status);
    }

    private static String event(String type, String fields) {
        return "{\"type\":\"" + type + "\",\"data\":{\"object\":{\"payment_intent\":\"pi_1\"" + fields + "}}}";
    }

    private static void send(StripeWebhook hook, String json) {
        hook.apply(new Gson().fromJson(json, JsonObject.class));
    }

    @Test
    void onlyAFullPaymentInPoundsNamingAPlayerUnlocks() throws IOException {
        Supporters supporters = new Supporters(null);
        StripeWebhook hook = webhook(supporters);
        send(hook, paid(PLAYER.toString(), 499, "gbp", "paid"));
        send(hook, paid(PLAYER.toString(), 500, "usd", "paid"));
        send(hook, paid(PLAYER.toString(), 500, "gbp", "unpaid"));
        send(hook, paid(null, 500, "gbp", "paid"));
        send(hook, paid("not-a-uuid", 500, "gbp", "paid"));
        assertFalse(supporters.has(PLAYER));
        send(hook, paid(PLAYER.toString(), 500, "gbp", "paid"));
        assertTrue(supporters.has(PLAYER));
        assertEquals(List.of(PLAYER), told);
    }

    @Test
    void refundsAndLostDisputesTakeItBackAndItIsRemembered() throws IOException {
        Path file = dir.resolve("supporters.json");
        Supporters supporters = new Supporters(file);
        StripeWebhook hook = webhook(supporters);
        send(hook, paid(PLAYER.toString(), 1000, "gbp", "paid"));
        send(hook, event("charge.refunded", ",\"amount\":1000,\"amount_refunded\":500"));
        assertTrue(supporters.has(PLAYER), "the minimum is still paid");
        send(hook, event("charge.refunded", ",\"amount\":1000,\"amount_refunded\":1000"));
        assertFalse(supporters.has(PLAYER));
        assertFalse(new Supporters(file).has(PLAYER));
        send(hook, event("charge.dispute.closed", ",\"status\":\"won\""));
        assertTrue(new Supporters(file).has(PLAYER));
        send(hook, event("charge.dispute.created", ""));
        assertFalse(supporters.has(PLAYER));
    }

    @Test
    void aRefundHeardFirstStillHolds() throws IOException {
        Supporters supporters = new Supporters(null);
        StripeWebhook hook = webhook(supporters);
        send(hook, event("charge.refunded", ",\"amount\":500,\"amount_refunded\":500"));
        send(hook, paid(PLAYER.toString(), 500, "gbp", "paid"));
        assertFalse(supporters.has(PLAYER));
    }

    @Test
    void onlyStripesSignatureIsAccepted() throws Exception {
        Supporters supporters = new Supporters(null);
        StripeWebhook hook = webhook(supporters);
        hook.start();
        try (HttpClient http = HttpClient.newHttpClient()) {
            String body = paid(PLAYER.toString(), 500, "gbp", "paid");
            long now = System.currentTimeMillis() / 1000;
            assertEquals(400, post(http, hook, body, now, "whsec_wrong"));
            assertEquals(400, post(http, hook, body, now - 3600, SECRET), "too old to be replayed");
            assertFalse(supporters.has(PLAYER));
            assertEquals(200, post(http, hook, body, now, SECRET));
            assertTrue(supporters.has(PLAYER));
        } finally {
            hook.stop();
        }
    }

    private static int post(HttpClient http, StripeWebhook hook, String body, long time, String secret)
            throws Exception {
        String signature = StripeWebhook.sign(Long.toString(time), body.getBytes(StandardCharsets.UTF_8), secret);
        HttpRequest request = HttpRequest.newBuilder(
                        URI.create("http://127.0.0.1:" + hook.port() + StripeWebhook.PATH))
                .header("Stripe-Signature", "t=" + time + ",v1=" + signature)
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();
        return http.send(request, HttpResponse.BodyHandlers.discarding()).statusCode();
    }

    @Test
    void theSettingsCanTakeCustomColoursAway() throws IOException {
        Path config = dir.resolve("client-config.json");
        Files.writeString(config, "{\"customColors\": false, \"supportLink\": \"https://buy.example\"}");
        RelayServer server = new RelayServer(new InetSocketAddress("127.0.0.1", 0));
        server.useClientConfig(config);
        server.storeSupportersIn(dir.resolve("supporters.json")).paid("pi_1", PLAYER);
        assertNull(server.forcedColor(PLAYER, "#ff0000"), "paid for, but switched off");

        Files.writeString(config, "{\"customColors\": true}");
        Files.setLastModifiedTime(config, FileTime.fromMillis(System.currentTimeMillis() + 2000));
        server.reloadClientConfig();
        assertEquals("#ff0000", server.forcedColor(PLAYER, "#ff0000"));
    }

    @Test
    void aSupporterMaySendAnyColourAndOthersMayNot() {
        RelayServer server = new RelayServer(new InetSocketAddress("127.0.0.1", 0));
        Supporters supporters = server.storeSupportersIn(dir.resolve("supporters.json"));
        assertEquals("#404c65", RelayRouter.resolvePingColor(PLAYER, "#ff0000",
                server.forcedColor(PLAYER, "#ff0000")));
        supporters.paid("pi_1", PLAYER);
        assertEquals("#ff0000", RelayRouter.resolvePingColor(PLAYER, "#FF0000",
                server.forcedColor(PLAYER, "#FF0000")));
        assertEquals("#404c65", RelayRouter.resolvePingColor(PLAYER, "nonsense",
                server.forcedColor(PLAYER, "nonsense")));
    }
}
