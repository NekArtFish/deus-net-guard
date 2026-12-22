package io.nekart.netguard;

import java.io.*;
import java.net.URI;
import java.net.http.*;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

public class ZapretAutoManager {

    public record StrategyResult(String name, long ytPing, long dcPing, long avgPing, boolean ok)
            implements Comparable<StrategyResult> {
        @Override
        public int compareTo(StrategyResult o) {
            if (this.ok != o.ok) return this.ok ? -1 : 1;
            return Long.compare(this.avgPing, o.avgPing);
        }
    }

    private static final String GITHUB_API_LATEST =
            "https://" + String.join(".", "api", "github", "com") + "/repos/Flowseal/zapret-discord-youtube/releases/latest";
    private static final Charset WIN_1251 = Charset.forName("windows-1251");

    private final Path coreDir = Paths.get("core");
    private final Path customListsDir = Paths.get("custom-lists");
    private final Path versionFile = coreDir.resolve("version.txt");
    private final Path lastBatFile = coreDir.resolve("last_working.txt");
    private final Consumer<String> logger;
    private final Runnable onTableUpdated;
    private final AtomicBoolean busy = new AtomicBoolean(false);
    private final Map<String, StrategyResult> resultsMap = new ConcurrentHashMap<>();

    private Process activeProcess;
    private volatile String activeStrategyName = "Не запущено";
    private volatile boolean youtubeOk = false;
    private volatile boolean discordOk = false;
    private volatile long strategyPingMs = 0;

    public ZapretAutoManager(Consumer<String> logger, Runnable onTableUpdated) {
        this.logger = logger;
        this.onTableUpdated = onTableUpdated;
    }

    public String getActiveStrategyName() { return activeStrategyName; }
    public boolean isYoutubeOk() { return youtubeOk; }
    public boolean isDiscordOk() { return discordOk; }
    public long getStrategyPingMs() { return strategyPingMs; }

    public List<StrategyResult> getSortedResults() {
        List<StrategyResult> list = new ArrayList<>(resultsMap.values());
        Collections.sort(list);
        return list;
    }

    public void initStrategyList() {
        for (Path p : findStrategyBats()) {
            String n = p.getFileName().toString();
            resultsMap.putIfAbsent(n, new StrategyResult(n, -1, -1, 99999, false));
        }
        onTableUpdated.run();
    }
    public void checkAndUpdate() {
        try {
            Files.createDirectories(coreDir);
            Files.createDirectories(customListsDir);
            HttpClient client = HttpClient.newBuilder()
                    .followRedirects(HttpClient.Redirect.ALWAYS)
                    .connectTimeout(Duration.ofSeconds(10))
                    .build();

            HttpRequest req = HttpRequest.newBuilder(URI.create(GITHUB_API_LATEST))
                    .header("Accept", "application/vnd.github+json")
                    .header("User-Agent", "DeusNetGuard/1.0")
                    .timeout(Duration.ofSeconds(10))
                    .GET()
                    .build();

            HttpResponse<String> resp = client.send(req, HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() != 200) {
                logger.accept("⚠️ GitHub API ответил кодом " + resp.statusCode() + ", работаю на локальных файлах.");
                return;
            }

            String json = resp.body();
            String latestTag = extractJsonValue(json, "\"tag_name\"\\s*:\\s*\"([^\"]+)\"");
            String zipUrl = extractJsonValue(json, "\"browser_download_url\"\\s*:\\s*\"([^\"]+\\.zip)\"");

            String currentTag = Files.exists(versionFile) ? Files.readString(versionFile).trim() : "";
            boolean hasBatFiles = hasAnyBatFile();

            if (latestTag != null && zipUrl != null && (!latestTag.equals(currentTag) || !hasBatFiles)) {
                logger.accept("⬇️ Найдена версия " + latestTag + ". Скачиваю...");
                stopCurrent();
                downloadAndExtractZip(client, zipUrl, coreDir);
                Files.writeString(versionFile, latestTag, StandardCharsets.UTF_8);
                logger.accept("✅ Ядро обновлено до версии " + latestTag);
            } else {
                logger.accept("✅ Актуальная версия ядра: " + (currentTag.isEmpty() ? "локальная" : currentTag));
            }
            applyCustomLists();
            initStrategyList();
        } catch (Exception e) {
            logger.accept("⚠️ Ошибка проверки обновлений: " + e.getMessage());
        }
    }

    public void autoSelectBestStrategy() {
        if (!busy.compareAndSet(false, true)) {
            logger.accept("⏳ Подбор стратегии уже выполняется...");
            return;
        }
        try {
            if (!hasAnyBatFile()) checkAndUpdate();
            applyCustomLists();
            initStrategyList();

            if (!isRunningAsAdmin()) {
                activeStrategyName = "Нужны права Админа";
                logger.accept("⚠️ Нужны права Администратора.");
                return;
            }

            List<Path> candidates = findStrategyBats();
            if (Files.exists(lastBatFile)) {
                String savedName = Files.readString(lastBatFile).trim();
                candidates.sort(Comparator.comparingInt(p -> p.getFileName().toString().equals(savedName) ? 0 : 1));
            }

            for (Path bat : candidates) {
                if (tryApplyStrategy(bat)) return;
            }

            youtubeOk = false;
            discordOk = false;
            activeStrategyName = "Не подобрана";
            logger.accept("⚠️ Ни одна стратегия не пробила одновременно YouTube и Discord.");
        } catch (Exception ignored) {
        } finally {
            busy.set(false);
        }
    }
    public void benchmarkAllStrategies() {
        if (!busy.compareAndSet(false, true)) {
            logger.accept("⏳ Дождись окончания текущей проверки...");
            return;
        }
        try {
            if (!isRunningAsAdmin()) {
                logger.accept("⚠️ Нужны права Администратора.");
                return;
            }
            List<Path> candidates = findStrategyBats();
            logger.accept("📊 Запускаю полный бенчмарк всех стратегий (" + candidates.size() + " шт)...");
            for (Path bat : candidates) {
                tryApplyStrategy(bat);
            }
            List<StrategyResult> sorted = getSortedResults();
            if (!sorted.isEmpty() && sorted.get(0).ok()) {
                String bestName = sorted.get(0).name();
                logger.accept("🏆 Лучшая по пингу: " + bestName + " (" + sorted.get(0).avgPing() + " мс). Включаю!");
                findStrategyBats().stream()
                        .filter(p -> p.getFileName().toString().equals(bestName))
                        .findFirst()
                        .ifPresent(this::tryApplyStrategy);
            }
        } finally {
            busy.set(false);
        }
    }

    public void startSpecificStrategy(String strategyName) {
        if (!busy.compareAndSet(false, true)) {
            logger.accept("⏳ Дождись завершения текущего переключения...");
            return;
        }
        try {
            findStrategyBats().stream()
                    .filter(p -> p.getFileName().toString().equals(strategyName))
                    .findFirst()
                    .ifPresent(this::tryApplyStrategy);
        } finally {
            busy.set(false);
        }
    }

    public void switchToNextStrategy() {
        List<StrategyResult> all = getSortedResults();
        if (all.isEmpty()) return;
        int idx = 0;
        for (int i = 0; i < all.size(); i++) {
            if (all.get(i).name().equals(activeStrategyName)) {
                idx = (i + 1) % all.size();
                break;
            }
        }
        String nextName = all.get(idx).name();
        logger.accept("⏭ Переключаю на: " + nextName);
        startSpecificStrategy(nextName);
    }

    private boolean tryApplyStrategy(Path bat) {
        try {
            String name = bat.getFileName().toString();
            logger.accept("🧪 Тест: " + name + "...");
            stopCurrent();
            startSilentViaPowerShell(bat);
            Thread.sleep(4500);

            long ytPing = measureUrlPing("https://" + String.join(".", "i", "ytimg", "com") + "/vi/dQw4w9WgXcQ/default.jpg");
            long dcPing = measureUrlPing("https://" + String.join(".", "discord", "com"));

            boolean ok = ytPing > 0 && dcPing > 0;
            long avg = ok ? (ytPing + dcPing) / 2 : 99999;
            resultsMap.put(name, new StrategyResult(name, ytPing, dcPing, avg, ok));
            onTableUpdated.run();

            youtubeOk = ytPing > 0;
            discordOk = dcPing > 0;

            if (ok) {
                activeStrategyName = name;
                strategyPingMs = avg;
                Files.writeString(lastBatFile, name, StandardCharsets.UTF_8);
                logger.accept("🚀 Активна: " + name + " [YT: " + ytPing + " мс | DC: " + dcPing + " мс]");
                return true;
            } else {
                logger.accept("⚠️ " + name + " — YT:" + (ytPing > 0 ? ytPing + "мс" : "FAIL") + " | DC:" + (dcPing > 0 ? dcPing + "мс" : "FAIL"));
                return false;
            }
        } catch (Exception e) {
            return false;
        }
    }
    private long measureUrlPing(String url) {
        try {
            HttpClient client = HttpClient.newBuilder()
                    .followRedirects(HttpClient.Redirect.ALWAYS)
                    .connectTimeout(Duration.ofSeconds(4))
                    .build();
            HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                    .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/131.0.0.0 Safari/537.36")
                    .timeout(Duration.ofSeconds(4))
                    .GET()
                    .build();
            long start = System.nanoTime();
            HttpResponse<Void> resp = client.send(req, HttpResponse.BodyHandlers.discarding());
            long ms = (System.nanoTime() - start) / 1_000_000L;
            return (resp.statusCode() >= 200 && resp.statusCode() < 400) ? ms : -1;
        } catch (Exception e) {
            return -1;
        }
    }

    private void applyCustomLists() {
        try {
            if (!Files.exists(customListsDir)) return;
            List<String> extraDomains = new ArrayList<>();
            try (var s = Files.list(customListsDir)) {
                s.filter(p -> p.toString().endsWith(".txt")).forEach(p -> {
                    try { extraDomains.addAll(Files.readAllLines(p, StandardCharsets.UTF_8)); } catch (Exception ignored) {}
                });
            }
            if (extraDomains.isEmpty()) return;

            try (var walk = Files.walk(coreDir, 4)) {
                walk.filter(p -> p.getFileName().toString().equalsIgnoreCase("list-general.txt"))
                        .forEach(listFile -> {
                            try {
                                Set<String> existing = new LinkedHashSet<>(Files.readAllLines(listFile, StandardCharsets.UTF_8));
                                existing.addAll(extraDomains);
                                Files.write(listFile, existing, StandardCharsets.UTF_8);
                            } catch (Exception ignored) {}
                        });
            }
        } catch (Exception ignored) {}
    }

    public static boolean isRunningAsAdmin() {
        try {
            Process p = new ProcessBuilder("net", "session").redirectErrorStream(true).start();
            return p.waitFor() == 0;
        } catch (Exception e) {
            return false;
        }
    }

    public void stopCurrent() {
        try {
            if (activeProcess != null && activeProcess.isAlive()) {
                activeProcess.destroyForcibly();
            }
            new ProcessBuilder("taskkill", "/F", "/IM", "winws.exe")
                    .redirectErrorStream(true)
                    .start()
                    .waitFor();
        } catch (Exception ignored) {}
    }

    private void startSilentViaPowerShell(Path bat) throws IOException {
        Path batDir = bat.getParent().toAbsolutePath();
        String content = Files.readString(bat, WIN_1251)
                .replaceAll("(?i)\\bpause\\b", "rem pause")
                .replaceAll("(?i)start\\s+\"[^\"]*\"\\s*(/min)?\\s*", "");

        String wrapped = "@echo off\r\ncd /d \"" + batDir + "\"\r\n" + content;
        Path runner = batDir.resolve("_silent_" + UUID.randomUUID().toString().substring(0, 6) + ".bat");
        Files.writeString(runner, wrapped, WIN_1251);

        try (var s = Files.list(batDir)) {
            s.filter(p -> p.getFileName().toString().startsWith("_silent_") && !p.equals(runner))
                    .forEach(p -> { try { Files.deleteIfExists(p); } catch (Exception ignored) {} });
        }

        ProcessBuilder pb = new ProcessBuilder(
                "powershell.exe", "-NoProfile", "-WindowStyle", "Hidden", "-Command",
                "Start-Process -FilePath 'cmd.exe' -ArgumentList '/c', '" + runner.getFileName() + "' -WorkingDirectory '" + batDir + "' -WindowStyle Hidden"
        );
        pb.directory(batDir.toFile());
        activeProcess = pb.start();
    }

    private boolean hasAnyBatFile() { return !findStrategyBats().isEmpty(); }

    private List<Path> findStrategyBats() {
        if (!Files.exists(coreDir)) return List.of();
        try (var stream = Files.walk(coreDir, 3)) {
            return stream
                    .filter(Files::isRegularFile)
                    .filter(p -> {
                        String n = p.getFileName().toString().toLowerCase();
                        return n.startsWith("general") && n.endsWith(".bat");
                    })
                    .sorted(Comparator.comparing(p -> p.getFileName().toString()))
                    .collect(java.util.stream.Collectors.toList());
        } catch (IOException e) {
            return List.of();
        }
    }

    private void downloadAndExtractZip(HttpClient client, String zipUrl, Path targetDir) throws Exception {
        HttpRequest req = HttpRequest.newBuilder(URI.create(zipUrl)).timeout(Duration.ofSeconds(30)).GET().build();
        HttpResponse<InputStream> resp = client.send(req, HttpResponse.BodyHandlers.ofInputStream());
        if (resp.statusCode() != 200) throw new IOException("HTTP " + resp.statusCode());

        try (ZipInputStream zis = new ZipInputStream(resp.body())) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                Path outPath = targetDir.resolve(entry.getName()).normalize();
                if (!outPath.startsWith(targetDir.normalize())) continue;
                if (entry.isDirectory()) {
                    Files.createDirectories(outPath);
                } else {
                    Files.createDirectories(outPath.getParent());
                    Files.copy(zis, outPath, StandardCopyOption.REPLACE_EXISTING);
                }
                zis.closeEntry();
            }
        }
    }

    private String extractJsonValue(String json, String regex) {
        Matcher m = Pattern.compile(regex).matcher(json);
        return m.find() ? m.group(1) : null;
    }
}
