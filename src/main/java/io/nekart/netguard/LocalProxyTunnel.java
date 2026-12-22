package io.nekart.netguard;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

public class LocalProxyTunnel {

    public static final int LOCAL_PORT = 8899;

    private final FastProxyPool proxyPool;
    private final Consumer<String> logger;
    private final AtomicLong totalBytes = new AtomicLong(0);
    private volatile boolean running = true;
    private ServerSocket serverSocket;

    public LocalProxyTunnel(FastProxyPool proxyPool, Consumer<String> logger) {
        this.proxyPool = proxyPool;
        this.logger = logger;
    }

    public long getAndResetBytes() {
        return totalBytes.getAndSet(0);
    }

    public void startAsync() {
        Thread.ofVirtual().start(() -> {
            try (ServerSocket server = new ServerSocket()) {
                this.serverSocket = server;
                server.bind(new InetSocketAddress("127.0.0.1", LOCAL_PORT));
                logger.accept("🛡️ Локальный шлюз запущен: 127.0.0.1:" + LOCAL_PORT);

                try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
                    while (running && !server.isClosed()) {
                        Socket client = server.accept();
                        executor.submit(() -> handleClient(client));
                    }
                }
            } catch (IOException e) {
                if (running) {
                    logger.accept("❌ Ошибка локального шлюза: " + e.getMessage());
                }
            }
        });
    }

    public void stop() {
        running = false;
        try {
            if (serverSocket != null) serverSocket.close();
        } catch (IOException ignored) {}
    }

    private void handleClient(Socket client) {
        try (client) {
            client.setSoTimeout(30_000);
            InputStream clientIn = client.getInputStream();
            OutputStream clientOut = client.getOutputStream();

            byte[] initialHeaders = readHttpHeaders(clientIn);
            if (initialHeaders.length == 0) return;

            for (int attempt = 0; attempt < 5; attempt++) {
                FastProxyPool.ProxyCandidate best = proxyPool.getBest();
                if (best == null) {
                    clientOut.write("HTTP/1.1 503 Service Unavailable\r\n\r\n".getBytes(StandardCharsets.UTF_8));
                    return;
                }

                InetSocketAddress upstreamAddr = best.address();
                try (Socket upstream = new Socket()) {
                    upstream.connect(upstreamAddr, 2500);
                    upstream.setSoTimeout(30_000);

                    OutputStream upOut = upstream.getOutputStream();
                    InputStream upIn = upstream.getInputStream();

                    upOut.write(initialHeaders);
                    upOut.flush();

                    // Читаем ВЕСЬ HTTP-ответ прокси до пустой строки \r\n\r\n
                    byte[] upstreamHeaders = readHttpHeaders(upIn);
                    String headerText = new String(upstreamHeaders, StandardCharsets.US_ASCII);
                    String firstLine = headerText.split("\\r?\\n")[0];

                    if (firstLine.contains(" 200 ")) {
                        clientOut.write(upstreamHeaders);
                        clientOut.flush();

                        Thread c2u = Thread.ofVirtual().start(() -> pipe(clientIn, upOut));
                        pipe(upIn, clientOut);
                        c2u.join(500);
                        return;
                    } else {
                        proxyPool.markDead(upstreamAddr);
                    }
                } catch (IOException e) {
                    proxyPool.markDead(upstreamAddr);
                }
            }
        } catch (Exception ignored) {}
    }

    private byte[] readHttpHeaders(InputStream in) throws IOException {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        int b;
        while ((b = in.read()) != -1) {
            buf.write(b);
            byte[] arr = buf.toByteArray();
            int len = arr.length;
            if (len >= 4 && arr[len - 4] == '\r' && arr[len - 3] == '\n'
                    && arr[len - 2] == '\r' && arr[len - 1] == '\n') {
                break;
            }
            if (len > 16_384) break;
        }
        return buf.toByteArray();
    }

    private void pipe(InputStream in, OutputStream out) {
        byte[] buf = new byte[16_384];
        try {
            int n;
            while ((n = in.read(buf)) != -1) {
                totalBytes.addAndGet(n);
                out.write(buf, 0, n);
                out.flush();
            }
        } catch (IOException ignored) {}
    }
}
