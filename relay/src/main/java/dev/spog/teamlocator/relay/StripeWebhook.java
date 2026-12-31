package dev.spog.teamlocator.relay;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.IntSupplier;

/**
 * Where Stripe says who has paid. A small HTTP server beside the relay's WebSocket one, listening
 * on this machine only for the reverse proxy to pass {@value #PATH} to. Every request must carry
 * Stripe's signature, made with the endpoint's secret: nothing else can grant anyone anything.
 *
 * <p>The player is the {@code client_reference_id} the mod puts on the payment link.
 */
final class StripeWebhook {
    static final String PATH = "/stripe/webhook";
    static final String CURRENCY = "gbp";
    /** How old a signed request may be, so a captured one cannot be replayed later. */
    private static final long TOLERANCE_SECONDS = 300;
    private static final int MAX_BODY = 256 * 1024;

    private static final Logger LOG = LoggerFactory.getLogger(StripeWebhook.class);
    private static final Gson GSON = new Gson();

    private final HttpServer server;
    private final String secret;
    private final Supporters supporters;
    private final IntSupplier minimumPence;
    /** Told whose entitlement may have changed. */
    private final Consumer<UUID> changed;

    StripeWebhook(InetSocketAddress address, String secret, Supporters supporters, IntSupplier minimumPence,
                  Consumer<UUID> changed) throws IOException {
        this.secret = secret;
        this.supporters = supporters;
        this.minimumPence = minimumPence;
        this.changed = changed;
        server = HttpServer.create(address, 0);
        server.createContext(PATH, this::handle);
    }

    void start() {
        server.start();
        LOG.info("Stripe webhook listening on {}{}", server.getAddress(), PATH);
    }

    void stop() {
        server.stop(0);
    }

    int port() {
        return server.getAddress().getPort();
    }

    private void handle(HttpExchange exchange) throws IOException {
        int status = 500;
        try {
            if (!"POST".equals(exchange.getRequestMethod()) || !PATH.equals(exchange.getRequestURI().getPath())) {
                status = 404;
                return;
            }
            byte[] body;
            try (InputStream in = exchange.getRequestBody()) {
                body = in.readNBytes(MAX_BODY + 1);
            }
            if (body.length > MAX_BODY || !signed(exchange.getRequestHeaders().getFirst("Stripe-Signature"),
                    body, secret, System.currentTimeMillis() / 1000)) {
                LOG.warn("refused a Stripe webhook request: not signed with our secret");
                status = 400;
                return;
            }
            apply(GSON.fromJson(new String(body, StandardCharsets.UTF_8), JsonObject.class));
            status = 200;
        } catch (RuntimeException e) {
            // Anything but success and Stripe sends the event again.
            LOG.warn("could not handle a Stripe event", e);
        } finally {
            exchange.sendResponseHeaders(status, -1);
            exchange.close();
        }
    }

    /** Whether {@code header} is Stripe's signature of {@code body}, made recently. */
    static boolean signed(String header, byte[] body, String secret, long nowSeconds) {
        if (header == null) {
            return false;
        }
        String time = null;
        List<String> signatures = new ArrayList<>();
        for (String part : header.split(",")) {
            String[] pair = part.trim().split("=", 2);
            if (pair.length == 2 && pair[0].equals("t")) {
                time = pair[1];
            } else if (pair.length == 2 && pair[0].equals("v1")) {
                signatures.add(pair[1]);
            }
        }
        if (time == null || !time.matches("\\d{1,12}")
                || Math.abs(nowSeconds - Long.parseLong(time)) > TOLERANCE_SECONDS) {
            return false;
        }
        byte[] expected = sign(time, body, secret).getBytes(StandardCharsets.US_ASCII);
        return signatures.stream()
                .anyMatch(s -> MessageDigest.isEqual(expected, s.getBytes(StandardCharsets.US_ASCII)));
    }

    static String sign(String time, byte[] body, String secret) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            mac.update((time + ".").getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(mac.doFinal(body));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Acts on a verified event; ones we have no use for are accepted and left alone. */
    void apply(JsonObject event) {
        String type = text(event, "type");
        JsonObject object = event.getAsJsonObject("data").getAsJsonObject("object");
        String payment = text(object, "payment_intent");
        if (payment == null) {
            return;
        }
        UUID player = null;
        switch (type != null ? type : "") {
            case "checkout.session.completed", "checkout.session.async_payment_succeeded" -> {
                player = payer(object);
                if (player != null) {
                    supporters.paid(payment, player);
                    LOG.info("{} paid: they may choose their ping colour", player);
                }
            }
            case "charge.refunded" -> {
                // A partial refund that leaves the minimum paid takes nothing back.
                if (number(object, "amount") - number(object, "amount_refunded") < minimumPence.getAsInt()) {
                    player = supporters.revoke(payment);
                    LOG.info("payment refunded: unlock removed from {}", player);
                }
            }
            case "charge.dispute.created" -> {
                player = supporters.revoke(payment);
                LOG.info("payment disputed: unlock removed from {}", player);
            }
            case "charge.dispute.closed" -> {
                if ("won".equals(text(object, "status"))) {
                    player = supporters.restore(payment);
                    LOG.info("dispute won: unlock returned to {}", player);
                }
            }
            default -> {
            }
        }
        if (player != null) {
            changed.accept(player);
        }
    }

    /** Who a finished checkout unlocks, or null if it unlocks nobody. */
    private UUID payer(JsonObject session) {
        if (!"paid".equals(text(session, "payment_status"))) {
            return null;
        }
        String reference = text(session, "client_reference_id");
        long amount = number(session, "amount_total");
        if (reference == null || !CURRENCY.equals(text(session, "currency")) || amount < minimumPence.getAsInt()) {
            LOG.warn("a payment unlocked nothing (reference {}, {} {}): refund it or check the payment link",
                    reference != null ? "given" : "missing", amount, text(session, "currency"));
            return null;
        }
        try {
            return UUID.fromString(reference);
        } catch (IllegalArgumentException e) {
            LOG.warn("a payment unlocked nothing: its reference is not a player's UUID");
            return null;
        }
    }

    private static String text(JsonObject object, String field) {
        JsonElement value = object.get(field);
        return value != null && value.isJsonPrimitive() ? value.getAsString() : null;
    }

    private static long number(JsonObject object, String field) {
        JsonElement value = object.get(field);
        return value != null && value.isJsonPrimitive() ? value.getAsLong() : 0;
    }
}
