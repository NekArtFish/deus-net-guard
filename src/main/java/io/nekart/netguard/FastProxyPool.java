package io.nekart.netguard;

import java.awt.Desktop;
import java.io.*;
import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class FastProxyPool {

    public record ProxyCandidate(InetSocketAddress address, long pingMs) implements Comparable<ProxyCandidate> {
        @Override
        public int compareTo(ProxyCandidate o) {
            return Long.compare(this.pingMs, o.pingMs);
        }
    }

    public record MtprotoCandidate(String host, int port, String secret, long pingMs) implements Comparable<MtprotoCandidate> {
        @Override
        public int compareTo(MtprotoCandidate o) {
            return Long.compare(this.pingMs, o.pingMs);
        }

        public String toTgLink() {
            return "tg://proxy?server=" + host + "&port=" + port + "&secret=" + secret;
        }
    }

    private static final List<String> HTTP_SOURCES = List.of(
            "https://" + String.join(".", "cdn", "jsdelivr", "net") + "/gh/monosans/proxy-list@main/proxies/http.txt",
            "https://" + String.join(".", "api", "proxyscrape", "com") + "/v2/?request=displayproxies&protocol=http&timeout=4000&country=all"
    );

    private static final List<String> MTPROTO_SOURCES = List.of(
            "https://" + String.join(".", "cdn", "jsdelivr", "net") + "/gh/SoliSpirit/mtproto@master/all_proxies.txt",
            "https://" + String.join(".", "cdn", "jsdelivr", "net") + "/gh/ALIILAPRO/MTProtoProxy@main/mtproto.txt",
            "https://" + String.join(".", "raw", "githubusercontent", "com") + "/SoliSpirit/mtproto/master/all_proxies.txt",
            "https://" + String.join(".", "raw", "githubusercontent", "com") + "/ALIILAPRO/MTProtoProxy/main/mtproto.txt"
    );

    private final List<ProxyCandidate> sortedHttpPool = new CopyOnWriteArrayList<>();
    private final AtomicReference<ProxyCandidate> bestHttp = new AtomicReference<>();

    private final List<MtprotoCandidate> sortedMtprotoPool = new CopyOnWriteArrayList<>();
    private final AtomicReference<MtprotoCandidate> bestMtproto = new AtomicReference<>();

    private final Consumer<String> logger;

    public FastProxyPool(Consumer<String> logger) {
        this.logger = logger;
    }

    public ProxyCandidate getBest() { return bestHttp.get(); }
    public MtprotoCandidate getBestMtproto() { return bestMtproto.get(); }
    public int getAliveCount() { return sortedHttpPool.size(); }
    public int getAliveMtprotoCount() { return sortedMtprotoPool.size(); }

    public void markDead(InetSocketAddress deadAddr) {
        if (deadAddr == null) return;
        sortedHttpPool.removeIf(p -> p.address().equals(deadAddr));
        ProxyCandidate next = sortedHttpPool.isEmpty() ? null : sortedHttpPool.get(0);
        bestHttp.set(next);
    }

    public void refreshAndBenchmark() {
        refreshHttpPool();
        refreshMtprotoPool();
    }
    private void refreshHttpPool() {
        logger.accept("🔄 Сканирую HTTP-узлы для API/Бота...");
        List<InetSocketAddress> raw = downloadHttpCandidates();
        if (raw.isEmpty()) return;

        List<InetSocketAddress> batch = raw.subList(0, Math.min(200, raw.size()));
        List<ProxyCandidate> alive = new CopyOnWriteArrayList<>();

        try (ExecutorService exec = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<?>> tasks = new ArrayList<>();
            for (InetSocketAddress addr : batch) {
                tasks.add(exec.submit(() -> {
                    long ping = measureHttpConnectPing(addr);
                    if (ping > 0) alive.add(new ProxyCandidate(addr, ping));
                }));
            }
            for (Future<?> f : tasks) {
                try { f.get(5, TimeUnit.SECONDS); } catch (Exception ignored) {}
            }
        }

        if (!alive.isEmpty()) {
            Collections.sort(alive);
            sortedHttpPool.clear();
            sortedHttpPool.addAll(alive);
            bestHttp.set(alive.get(0));
            logger.accept("✅ HTTP-шлюз: " + alive.size() + " узлов | Топ-1: " + alive.get(0).pingMs() + " мс");
        }
    }

    public void refreshMtprotoPool() {
        logger.accept("🔄 Сканирую MTProto-серверы для Telegram Desktop...");
        List<MtprotoCandidate> raw = downloadMtprotoCandidates();
        if (raw.isEmpty()) {
            logger.accept("⚠️ Списки MTProto не ответили.");
            return;
        }

        List<MtprotoCandidate> batch = raw.subList(0, Math.min(150, raw.size()));
        List<MtprotoCandidate> alive = new CopyOnWriteArrayList<>();
        try (ExecutorService exec = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<?>> tasks = new ArrayList<>();
            for (MtprotoCandidate c : batch) {
                tasks.add(exec.submit(() -> {
                    long ping = measureTcpPing(c.host(), c.port());
                    if (ping > 0) alive.add(new MtprotoCandidate(c.host(), c.port(), c.secret(), ping));
                }));
            }
            for (Future<?> f : tasks) {
                try { f.get(4, TimeUnit.SECONDS); } catch (Exception ignored) {}
            }
        }

        if (!alive.isEmpty()) {
            Collections.sort(alive);
            sortedMtprotoPool.clear();
            sortedMtprotoPool.addAll(alive);
            bestMtproto.set(alive.get(0));
            logger.accept("🚀 MTProto для Desktop: " + alive.size() + " живых | Топ-1: " + alive.get(0).host() + " (" + alive.get(0).pingMs() + " мс)");
        } else {
            logger.accept("❌ Нет доступных MTProto-серверов.");
        }
    }

    public void applyBestMtprotoToDesktop() {
        MtprotoCandidate best = bestMtproto.get();
        if (best == null) {
            refreshMtprotoPool();
            best = bestMtproto.get();
        }
        if (best == null) {
            logger.accept("❌ Не найден рабочий MTProto-сервер.");
            return;
        }
        String link = best.toTgLink();

        // 1. Сразу копируем ссылку в буфер обмена Windows
        try {
            var selection = new java.awt.datatransfer.StringSelection(link);
            java.awt.Toolkit.getDefaultToolkit().getSystemClipboard().setContents(selection, selection);
        } catch (Exception ignored) {}

        // 2. Ищем запущенный Telegram.exe или стандартный путь установки и передаём ссылку напрямую
        try {
            Optional<String> runningTg = ProcessHandle.allProcesses()
                    .map(p -> p.info().command().orElse(""))
                    .filter(cmd -> cmd.toLowerCase().endsWith("telegram.exe"))
                    .findFirst();

            String tgPath = runningTg.orElseGet(() -> {
                java.nio.file.Path def = java.nio.file.Paths.get(System.getenv("APPDATA"), "Telegram Desktop", "Telegram.exe");
                return java.nio.file.Files.exists(def) ? def.toString() : null;
            });

            if (tgPath != null) {
                logger.accept("📲 Передаю MTProto (" + best.pingMs() + " мс) напрямую в Telegram.exe...");
                new ProcessBuilder(tgPath, "--", link).start();
            } else {
                logger.accept("📋 Ссылка скопирована в буфер обмена (" + best.pingMs() + " мс)! Вставь Ctrl+V в любой чат Telegram.");
            }
        } catch (Exception e) {
            logger.accept("📋 Ссылка в буфере обмена (" + best.pingMs() + " мс): " + link);
        }
    }


    private List<InetSocketAddress> downloadHttpCandidates() {
        HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(6)).build();
        for (String url : HTTP_SOURCES) {
            try {
                HttpRequest req = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(6)).GET().build();
                HttpResponse<String> resp = client.send(req, HttpResponse.BodyHandlers.ofString());
                if (resp.statusCode() != 200) continue;
                List<InetSocketAddress> list = new ArrayList<>();
                for (String line : resp.body().split("\\r?\\n")) {
                    String s = line.trim();
                    if (s.contains(":")) {
                        String[] p = s.split(":");
                        try { list.add(new InetSocketAddress(p[0], Integer.parseInt(p[1]))); } catch (Exception ignored) {}
                    }
                }
                if (!list.isEmpty()) return list;
            } catch (Exception ignored) {}
        }
        return List.of();
    }

    private List<MtprotoCandidate> downloadMtprotoCandidates() {
        HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8)).build();
        Pattern linkPattern = Pattern.compile("server=([^&\\s]+)&port=(\\d+)&secret=([a-zA-Z0-9_=-]+)");
        for (String url : MTPROTO_SOURCES) {
            try {
                HttpRequest req = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(8)).GET().build();
                HttpResponse<String> resp = client.send(req, HttpResponse.BodyHandlers.ofString());
                if (resp.statusCode() != 200) continue;
                Matcher m = linkPattern.matcher(resp.body());
                List<MtprotoCandidate> list = new ArrayList<>();
                while (m.find()) {
                    list.add(new MtprotoCandidate(m.group(1), Integer.parseInt(m.group(2)), m.group(3), 0));
                }
                if (!list.isEmpty()) return list;
            } catch (Exception ignored) {}
        }
        return List.of();
    }

    private long measureTcpPing(String host, int port) {
        long start = System.nanoTime();
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(host, port), 2000);
            return (System.nanoTime() - start) / 1_000_000L;
        } catch (Exception e) {
            return -1;
        }
    }

    private long measureHttpConnectPing(InetSocketAddress proxyAddr) {
        long start = System.nanoTime();
        try (Socket socket = new Socket()) {
            socket.connect(proxyAddr, 2000);
            socket.setSoTimeout(2000);
            String req = "CONNECT 149.154.167.91:443 HTTP/1.1\r\nHost: 149.154.167.91:443\r\n\r\n";
            socket.getOutputStream().write(req.getBytes(StandardCharsets.US_ASCII));
            socket.getOutputStream().flush();
            BufferedReader reader = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.US_ASCII));
            String line = reader.readLine();
            return (line != null && line.contains(" 200 ")) ? (System.nanoTime() - start) / 1_000_000L : -1;
        } catch (Exception e) {
            return -1;
        }
    }
}
