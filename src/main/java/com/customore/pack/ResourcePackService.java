package com.customore.pack;

import com.customore.CustomOrePlugin;
import org.bukkit.ChatColor;
import org.bukkit.entity.Player;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.util.Enumeration;
import java.util.HexFormat;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.zip.Deflater;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

public final class ResourcePackService {

    private final CustomOrePlugin plugin;
    private final AtomicBoolean rebuilding = new AtomicBoolean(false);
    private HttpServer server;
    private volatile Path packZip;
    private volatile byte[] sha1;
    private volatile String packUrl;
    private boolean enabled;
    private boolean require;
    private String prompt;

    public ResourcePackService(CustomOrePlugin plugin) {
        this.plugin = plugin;
    }

    public void start() {
        enabled = plugin.getConfig().getBoolean("resource-pack.enabled", true);
        if (!enabled) {
            plugin.getLogger().info("Resource pack serving is disabled.");
            return;
        }

        require = plugin.getConfig().getBoolean("resource-pack.require", false);
        prompt = ChatColor.translateAlternateColorCodes(
                '&',
                plugin.getConfig().getString("resource-pack.prompt", "&bCustomOre textures")
        );
        int port = plugin.getConfig().getInt("resource-pack.port", 8163);

        try {
            rebuildPackZip();

            String publicHost = plugin.getConfig().getString("resource-pack.host", "");
            if (publicHost == null || publicHost.isBlank()) {
                publicHost = detectHost();
            }
            packUrl = "http://" + publicHost + ":" + port + "/CustomOrePack.zip";

            stopServer();
            server = HttpServer.create(new InetSocketAddress(port), 0);
            server.createContext("/CustomOrePack.zip", this::handleDownload);
            server.setExecutor(Executors.newCachedThreadPool());
            server.start();

            plugin.getLogger().info("Resource pack ready: " + packUrl);
            plugin.getLogger().info("SHA-1: " + HexFormat.of().formatHex(sha1));
        } catch (Exception ex) {
            enabled = false;
            plugin.getLogger().severe("Failed to start resource pack server: " + ex.getMessage());
            ex.printStackTrace();
        }
    }

    /**
     * Re-extract from jar, rebuild zip + SHA-1. Safe to call while the HTTP server is running
     * so {@code /csi pack} picks up newly deployed textures without a full restart.
     * <p>
     * Must not be called on the main server thread for large packs — use
     * {@link #rebuildPackZipAsync(Consumer, Consumer)} instead.
     */
    public void rebuildPackZip() throws Exception {
        Path packRoot = plugin.getDataFolder().toPath().resolve("resourcepack");
        extractBundledPack(packRoot);
        Path zipOut = plugin.getDataFolder().toPath().resolve("CustomOrePack.zip");
        Path zipTmp = plugin.getDataFolder().toPath().resolve("CustomOrePack.zip.tmp");
        zipDirectory(packRoot, zipTmp);
        try {
            Files.move(zipTmp, zipOut, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException moveEx) {
            Files.move(zipTmp, zipOut, StandardCopyOption.REPLACE_EXISTING);
        }
        packZip = zipOut;
        sha1 = sha1(packZip);
        plugin.getLogger().info("Resource pack zip rebuilt. SHA-1: " + HexFormat.of().formatHex(sha1));
    }

    /**
     * Rebuild the pack off the main thread so the server does not watchdog.
     * {@code onSuccess}/{@code onFailure} run on the main thread.
     *
     * @return false if a rebuild is already in progress
     */
    public boolean rebuildPackZipAsync(Consumer<Void> onSuccess, Consumer<Exception> onFailure) {
        if (!rebuilding.compareAndSet(false, true)) {
            return false;
        }
        plugin.getServer().getScheduler().runTaskAsynchronously(plugin, () -> {
            try {
                rebuildPackZip();
                plugin.getServer().getScheduler().runTask(plugin, () -> {
                    rebuilding.set(false);
                    onSuccess.accept(null);
                });
            } catch (Exception ex) {
                plugin.getServer().getScheduler().runTask(plugin, () -> {
                    rebuilding.set(false);
                    onFailure.accept(ex);
                });
            }
        });
        return true;
    }

    public void stop() {
        stopServer();
    }

    public void sendTo(Player player) {
        if (!enabled || packUrl == null || sha1 == null) {
            return;
        }
        player.setResourcePack(packUrl, sha1, prompt, require);
    }

    public boolean isEnabled() {
        return enabled;
    }

    private void stopServer() {
        if (server != null) {
            server.stop(0);
            server = null;
        }
    }

    private void handleDownload(HttpExchange exchange) throws IOException {
        if (!"GET".equalsIgnoreCase(exchange.getRequestMethod())) {
            exchange.sendResponseHeaders(405, -1);
            return;
        }
        Path zip = packZip;
        if (zip == null || !Files.isRegularFile(zip)) {
            exchange.sendResponseHeaders(503, -1);
            return;
        }
        byte[] data = Files.readAllBytes(zip);
        exchange.getResponseHeaders().add("Content-Type", "application/zip");
        exchange.getResponseHeaders().add("Content-Disposition", "attachment; filename=\"CustomOrePack.zip\"");
        exchange.sendResponseHeaders(200, data.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(data);
        }
    }

    private void extractBundledPack(Path target) throws IOException {
        Files.createDirectories(target);
        // Always refresh JSON/mcmeta from jar; refresh PNGs from jar so new textures ship.
        extractAllFromJar(target, true);
        // Cleanup obsolete host remaps
        Files.deleteIfExists(target.resolve("assets/minecraft/blockstates/brown_mushroom_block.json"));
        Files.deleteIfExists(target.resolve("assets/minecraft/blockstates/light_blue_terracotta.json"));
        Files.deleteIfExists(target.resolve("assets/minecraft/blockstates/orange_terracotta.json"));
        Files.deleteIfExists(target.resolve("assets/minecraft/blockstates/white_terracotta.json"));
        Files.deleteIfExists(target.resolve("assets/minecraft/items/light_blue_terracotta.json"));
        Files.deleteIfExists(target.resolve("assets/minecraft/items/orange_terracotta.json"));
        Files.deleteIfExists(target.resolve("assets/minecraft/items/white_terracotta.json"));
    }

    /** Copy every file under classpath resourcepack/ into the served pack folder. */
    private void extractAllFromJar(Path target, boolean replacePng) throws IOException {
        Path jarPath = plugin.getPluginJarFile().toPath();
        if (!Files.isRegularFile(jarPath)) {
            plugin.getLogger().warning("Plugin jar not found; resource pack extract skipped.");
            return;
        }
        int copied = 0;
        try (JarFile jar = new JarFile(jarPath.toFile())) {
            Enumeration<JarEntry> entries = jar.entries();
            while (entries.hasMoreElements()) {
                JarEntry entry = entries.nextElement();
                String name = entry.getName();
                if (entry.isDirectory() || !name.startsWith("resourcepack/")) {
                    continue;
                }
                String relative = name.substring("resourcepack/".length());
                if (relative.isEmpty() || shouldSkipPackFile(relative)) {
                    continue;
                }
                Path out = target.resolve(relative);
                boolean isPng = relative.endsWith(".png");
                if (isPng && Files.exists(out) && !replacePng) {
                    continue;
                }
                Files.createDirectories(out.getParent());
                try (InputStream in = jar.getInputStream(entry)) {
                    Files.copy(in, out, StandardCopyOption.REPLACE_EXISTING);
                    copied++;
                }
            }
        }
        plugin.getLogger().info("Extracted " + copied + " resource pack file(s) from jar.");
    }

    private static boolean shouldSkipPackFile(String relative) {
        String name = relative.substring(Math.max(relative.lastIndexOf('/') + 1, 0));
        return name.equalsIgnoreCase("CHANGELOG.md")
                || name.equalsIgnoreCase("CREDITS-WHIMSCAPE.txt");
    }

    private static void zipDirectory(Path sourceDir, Path zipFile) throws IOException {
        Files.deleteIfExists(zipFile);
        byte[] buffer = new byte[65536];
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(zipFile))) {
            // PNGs are already compressed; fast level avoids long main-thread stalls.
            zos.setLevel(Deflater.BEST_SPEED);
            Files.walkFileTree(sourceDir, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                    String entryName = sourceDir.relativize(file).toString().replace('\\', '/');
                    if (shouldSkipPackFile(entryName)) {
                        return FileVisitResult.CONTINUE;
                    }
                    zos.putNextEntry(new ZipEntry(entryName));
                    // Avoid Files.copy(Path, OutputStream) — on Java 25 it calls a native
                    // isOther() check per file and can stall for seconds under AV/slow FS.
                    try (InputStream in = new BufferedInputStream(Files.newInputStream(file), buffer.length)) {
                        int n;
                        while ((n = in.read(buffer)) != -1) {
                            zos.write(buffer, 0, n);
                        }
                    }
                    zos.closeEntry();
                    return FileVisitResult.CONTINUE;
                }
            });
        }
    }

    private static byte[] sha1(Path file) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-1");
        try (InputStream in = Files.newInputStream(file)) {
            byte[] buffer = new byte[8192];
            int read;
            while ((read = in.read(buffer)) != -1) {
                digest.update(buffer, 0, read);
            }
        }
        return digest.digest();
    }

    private String detectHost() {
        String configured = System.getProperty("customore.pack.host");
        if (configured != null && !configured.isBlank()) {
            return configured.trim();
        }
        // Prefer Paper/Spigot server-ip when set (LAN/public bind address).
        try {
            String serverIp = plugin.getServer().getIp();
            if (serverIp != null && !serverIp.isBlank()
                    && !"0.0.0.0".equals(serverIp)
                    && !"*".equals(serverIp)) {
                return serverIp.trim();
            }
        } catch (Exception ignored) {
            // fall through
        }
        // Prefer a real LAN/public IPv4 so remote clients can download the pack.
        try {
            java.util.Enumeration<java.net.NetworkInterface> nics =
                    java.net.NetworkInterface.getNetworkInterfaces();
            java.util.List<String> candidates = new java.util.ArrayList<>();
            while (nics.hasMoreElements()) {
                java.net.NetworkInterface nic = nics.nextElement();
                if (!nic.isUp() || nic.isLoopback() || nic.isVirtual()) {
                    continue;
                }
                java.util.Enumeration<java.net.InetAddress> addrs = nic.getInetAddresses();
                while (addrs.hasMoreElements()) {
                    java.net.InetAddress addr = addrs.nextElement();
                    if (addr.isLoopbackAddress() || !(addr instanceof java.net.Inet4Address)) {
                        continue;
                    }
                    String host = addr.getHostAddress();
                    if (host.startsWith("10.") || host.startsWith("192.168.")
                            || host.matches("172\\.(1[6-9]|2[0-9]|3[0-1])\\..*")) {
                        candidates.add(0, host); // prefer private LAN
                    } else {
                        candidates.add(host);
                    }
                }
            }
            if (!candidates.isEmpty()) {
                return candidates.get(0);
            }
        } catch (Exception ignored) {
            // fall through
        }
        return "127.0.0.1";
    }
}
