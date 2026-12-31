package dev.spog.teamlocator.relay;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParseException;
import dev.spog.teamlocator.relay.protocol.Messages;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * What the relay tells current clients about their own settings screen: whether trust lists still
 * exist, and the banners to show in it. Read from {@code client-config.json} in the data directory
 * and re-read when that file is written, so neither needs a restart or a mod update.
 */
final class ClientConfigFile {
    private static final Logger LOG = LoggerFactory.getLogger(ClientConfigFile.class);
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

    /** Null for no file: the defaults, for good. */
    private final Path file;
    private volatile Messages.ClientConfig current = defaults();
    private FileTime seen;

    ClientConfigFile(Path file) {
        this.file = file;
        if (file != null && !Files.exists(file)) {
            try {
                // Written out so there is something to edit.
                Files.writeString(file, GSON.toJson(current), StandardCharsets.UTF_8);
            } catch (IOException e) {
                LOG.warn("could not write {}: {}", file, e.toString());
            }
        }
        reload();
    }

    Messages.ClientConfig current() {
        return current;
    }

    /** Re-reads the file if it has been written since; true if what clients are told changed. */
    synchronized boolean reload() {
        if (file == null || !Files.exists(file)) {
            return false;
        }
        try {
            FileTime modified = Files.getLastModifiedTime(file);
            if (modified.equals(seen)) {
                return false;
            }
            seen = modified;
            Messages.ClientConfig read = GSON.fromJson(Files.readString(file, StandardCharsets.UTF_8),
                    Messages.ClientConfig.class);
            if (read == null) {
                return false;
            }
            read.type = "client-config";
            if (!read.customColors) {
                // A client offers to sell whatever it has a link for.
                read.supportLink = "";
            }
            List<Messages.Banner> banners = read.banners != null ? new ArrayList<>(read.banners) : new ArrayList<>();
            banners.removeIf(b -> b == null || Objects.toString(b.text, "").isBlank() || b.tab == null);
            read.banners = banners;
            boolean changed = !GSON.toJson(read).equals(GSON.toJson(current));
            current = read;
            if (changed) {
                LOG.info("client settings: trust lists {}, custom colours {}, {} banner(s)",
                        read.trustList ? "on" : "off", read.customColors ? "on" : "off", banners.size());
            }
            return changed;
        } catch (IOException | JsonParseException e) {
            LOG.warn("could not read {}; keeping the last settings: {}", file, e.toString());
            return false;
        }
    }

    private static Messages.ClientConfig defaults() {
        Messages.ClientConfig config = new Messages.ClientConfig();
        config.banners.add(new Messages.Banner("trust", "top", "Trust lists have been replaced by the "
                + "[groups](groups) system and is subject to removal in future updates. We strongly recommend "
                + "switching before this."));
        return config;
    }
}
