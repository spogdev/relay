package dev.spog.teamlocator.relay;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Who has paid to choose their own ping colour, kept as one entry per Stripe payment so a refund
 * takes back only what that payment gave. Written to {@code supporters.json} in the data directory.
 */
final class Supporters {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    private static final class Payment {
        /** Null when the payment was refunded before Stripe told us who made it. */
        String player;
        boolean revoked;
    }

    /** Null to keep nothing: tests, and a relay with no payments set up. */
    private final Path file;
    private final Map<String, Payment> payments = new HashMap<>();
    /** Everyone with a payment that stands; read on every position update. */
    private volatile Set<UUID> current = Set.of();

    Supporters(Path file) {
        this.file = file;
        if (file != null && Files.exists(file)) {
            try {
                Map<String, Payment> read = GSON.fromJson(Files.readString(file, StandardCharsets.UTF_8),
                        new TypeToken<Map<String, Payment>>() { }.getType());
                if (read != null) {
                    payments.putAll(read);
                }
            } catch (IOException e) {
                // Starting empty would overwrite what people paid for with the next payment.
                throw new UncheckedIOException("could not read " + file, e);
            }
            index();
        }
    }

    boolean has(UUID player) {
        return current.contains(player);
    }

    /** Records that {@code player} made {@code payment}. */
    synchronized void paid(String payment, UUID player) {
        entry(payment).player = player.toString();
        changed();
    }

    /** Takes back what {@code payment} gave; returns who made it, if known. */
    synchronized UUID revoke(String payment) {
        return mark(payment, true);
    }

    /** Puts back what {@code payment} gave, after a dispute found for us. */
    synchronized UUID restore(String payment) {
        return mark(payment, false);
    }

    private UUID mark(String payment, boolean revoked) {
        Payment entry = entry(payment);
        entry.revoked = revoked;
        changed();
        return entry.player != null ? UUID.fromString(entry.player) : null;
    }

    private Payment entry(String payment) {
        return payments.computeIfAbsent(payment, p -> new Payment());
    }

    private void index() {
        Set<UUID> next = new HashSet<>();
        for (Payment p : payments.values()) {
            if (p.player != null && !p.revoked) {
                next.add(UUID.fromString(p.player));
            }
        }
        current = Set.copyOf(next);
    }

    /** Saved every time, changed or not, so an event Stripe sends again retries a failed write. */
    private void changed() {
        index();
        if (file == null) {
            return;
        }
        try {
            Path next = file.resolveSibling(file.getFileName() + ".tmp");
            Files.writeString(next, GSON.toJson(payments), StandardCharsets.UTF_8);
            Files.move(next, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            throw new UncheckedIOException("could not write " + file, e);
        }
    }
}
