package dev.cgmap;

import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Properties;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

final class MapPreferences {
    private static final Properties VALUES = new Properties();
    private static final ExecutorService IO = Executors.newSingleThreadExecutor(task ->
            Thread.ofPlatform().daemon().name("cgmap-preferences").unstarted(task));

    private static CompletableFuture<Boolean> inFlight;
    private static boolean dirty;
    private static long retryAt;

    private MapPreferences() {
    }

    private static Path directory() {
        return FabricLoader.getInstance().getConfigDir().resolve("cgmap").resolve("map2");
    }

    private static Path file() { return directory().resolve("view.properties"); }

    static synchronized void load() {
        try (var input = Files.newInputStream(file())) {
            VALUES.load(input);
        } catch (NoSuchFileException ignored) {
            // New map profiles start with the default view.
        } catch (IOException | IllegalArgumentException exception) {
            VALUES.clear();
            CgMapClient.LOGGER.warn("Could not read map preferences", exception);
        }
    }

    static synchronized String get(String section, String scope) {
        return scope == null ? null : VALUES.getProperty(section + "." + scope);
    }

    static synchronized void put(String section, String scope, String value) {
        if (scope != null && !value.equals(VALUES.setProperty(section + "." + scope, value))) {
            dirty = true;
        }
    }

    static synchronized void tick() {
        collect();
        if (!dirty || inFlight != null || System.currentTimeMillis() < retryAt) {
            return;
        }
        Properties copy = snapshot();
        dirty = false;
        inFlight = CompletableFuture.supplyAsync(() -> write(copy), IO);
    }

    private static synchronized void collect() {
        if (inFlight != null && inFlight.isDone()) {
            if (!inFlight.join()) {
                dirty = true;
                retryAt = System.currentTimeMillis() + 5000;
            }
            inFlight = null;
        }
    }

    static synchronized void close() {
        if (inFlight != null) {
            inFlight.join();
            collect();
        }
        if (dirty) {
            write(snapshot());
        }
        IO.shutdown();
    }

    private static Properties snapshot() {
        Properties copy = new Properties();
        copy.putAll(VALUES);
        return copy;
    }

    private static boolean write(Properties values) {
        Path directory = directory();
        Path path = directory.resolve("view.properties");
        try {
            Files.createDirectories(directory);
            Path temp = Files.createTempFile(directory, "view-", ".tmp");
            try {
                try (var output = Files.newOutputStream(temp)) {
                    values.store(output, "CG Map 2.0 preferences");
                }
                Files.move(temp, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                return true;
            } finally {
                Files.deleteIfExists(temp);
            }
        } catch (IOException exception) {
            CgMapClient.LOGGER.warn("Could not save map preferences", exception);
            return false;
        }
    }
}
