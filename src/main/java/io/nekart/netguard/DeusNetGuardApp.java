package io.nekart.netguard;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import javax.swing.border.LineBorder;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.DefaultTableModel;
import java.awt.*;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.geom.Path2D;
import java.awt.image.BufferedImage;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.LinkedList;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

public class DeusNetGuardApp extends JFrame {

    private static final Color BG_DARK = new Color(13, 14, 18);
    private static final Color PANEL_DARK = new Color(20, 22, 28);
    private static final Color GOLD_ACCENT = new Color(255, 176, 0);
    private static final Color CYAN_NEON = new Color(0, 229, 255);
    private static final Color TEXT_LIGHT = new Color(235, 238, 245);
    private static final Color GRID_COLOR = new Color(45, 50, 62);

    private final FastProxyPool proxyPool;
    private final LocalProxyTunnel proxyTunnel;
    private final ZapretAutoManager zapretManager;

    private final JLabel tgStatusLabel = new JLabel("TG MTPROTO: Поиск...");
    private final JLabel zapretStatusLabel = new JLabel("YT: ... | DC: ...");
    private final JLabel speedLabel = new JLabel("0.0 КБ/с | 0 мс");
    private final JTextArea logArea = new JTextArea();
    private final TelemetryChartPanel chartPanel = new TelemetryChartPanel();

    private final DefaultTableModel tableModel = new DefaultTableModel(
            new Object[]{"Стратегия (клик = включить)", "YT пинг", "DC пинг", "Статус"}, 0) {
        @Override
        public boolean isCellEditable(int row, int column) { return false; }
    };
    private final JTable strategyTable = new JTable(tableModel);

    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor();

    public DeusNetGuardApp() {
        super("DEUS NET GUARD // NEKART SYSTEMS");
        this.proxyPool = new FastProxyPool(this::appendLog);
        this.proxyTunnel = new LocalProxyTunnel(proxyPool, this::appendLog);
        this.zapretManager = new ZapretAutoManager(this::appendLog, this::refreshStrategyTable);

        setupUi();
        setupSystemTray();
        startBackgroundEngines();
    }

    private void setupUi() {
        setSize(1080, 720);
        setLocationRelativeTo(null);
        getContentPane().setBackground(BG_DARK);
        setLayout(new BorderLayout(14, 14));

        JPanel topPanel = new JPanel(new GridLayout(1, 3, 12, 0));
        topPanel.setBackground(BG_DARK);
        topPanel.setBorder(new EmptyBorder(14, 14, 0, 14));

        topPanel.add(createMetricCard("TELEGRAM DESKTOP (MTPROTO)", tgStatusLabel, CYAN_NEON));
        topPanel.add(createMetricCard("YOUTUBE // DISCORD SHIELD", zapretStatusLabel, GOLD_ACCENT));
        topPanel.add(createMetricCard("GATEWAY // STRATEGY PING", speedLabel, TEXT_LIGHT));
        add(topPanel, BorderLayout.NORTH);

        // Центральный блок: сверху график, снизу разделение (слева таблица стратегий, справа лог)
        JPanel centerPanel = new JPanel(new BorderLayout(12, 12));
        centerPanel.setBackground(BG_DARK);
        centerPanel.setBorder(new EmptyBorder(0, 14, 0, 14));

        chartPanel.setPreferredSize(new Dimension(1040, 210));
        chartPanel.setBorder(new LineBorder(new Color(80, 62, 22), 1));
        centerPanel.add(chartPanel, BorderLayout.NORTH);

        JSplitPane splitPane = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT);
        splitPane.setDividerLocation(530);
        splitPane.setBackground(BG_DARK);
        splitPane.setBorder(null);

        setupStrategyTable();
        JScrollPane tableScroll = new JScrollPane(strategyTable);
        tableScroll.getViewport().setBackground(PANEL_DARK);
        tableScroll.setBorder(new LineBorder(new Color(80, 62, 22), 1));
        splitPane.setLeftComponent(tableScroll);

        logArea.setEditable(false);
        logArea.setBackground(PANEL_DARK);
        logArea.setForeground(new Color(205, 215, 225));
        logArea.setFont(new Font("Consolas", Font.PLAIN, 14));
        logArea.setBorder(new EmptyBorder(10, 10, 10, 10));
        JScrollPane logScroll = new JScrollPane(logArea);
        logScroll.setBorder(new LineBorder(GRID_COLOR, 1));
        splitPane.setRightComponent(logScroll);

        centerPanel.add(splitPane, BorderLayout.CENTER);
        add(centerPanel, BorderLayout.CENTER);

        // Нижняя панель крупных кнопок управления
        JPanel btnPanel = new JPanel(new FlowLayout(FlowLayout.RIGHT, 12, 12));
        btnPanel.setBackground(BG_DARK);

        JButton btnBenchAll = createDeusButton("📊 БЕНЧМАРК ВСЕХ (ПИНГ)", GOLD_ACCENT);
        btnBenchAll.addActionListener(e -> Thread.ofVirtual().start(zapretManager::benchmarkAllStrategies));

        JButton btnNextStrat = createDeusButton("⏭ СЛЕДУЮЩАЯ", GOLD_ACCENT);
        btnNextStrat.addActionListener(e -> Thread.ofVirtual().start(zapretManager::switchToNextStrategy));

        JButton btnAutoStrat = createDeusButton("🔄 АВТО-ПОДБОР", TEXT_LIGHT);
        btnAutoStrat.addActionListener(e -> Thread.ofVirtual().start(zapretManager::autoSelectBestStrategy));

        JButton btnBestProxy = createDeusButton("⚡ ЛУЧШИЙ TG", CYAN_NEON);
        btnBestProxy.addActionListener(e -> Thread.ofVirtual().start(() -> {
            proxyPool.refreshMtprotoPool();
            proxyPool.applyBestMtprotoToDesktop();
        }));

        btnPanel.add(btnBenchAll);
        btnPanel.add(btnNextStrat);
        btnPanel.add(btnAutoStrat);
        btnPanel.add(btnBestProxy);
        add(btnPanel, BorderLayout.SOUTH);
    }
    private void setupStrategyTable() {
        strategyTable.setBackground(PANEL_DARK);
        strategyTable.setForeground(TEXT_LIGHT);
        strategyTable.setFont(new Font("Consolas", Font.PLAIN, 13));
        strategyTable.setRowHeight(28);
        strategyTable.setGridColor(GRID_COLOR);
        strategyTable.setSelectionBackground(new Color(65, 52, 20));
        strategyTable.setSelectionForeground(GOLD_ACCENT);

        strategyTable.getTableHeader().setBackground(BG_DARK);
        strategyTable.getTableHeader().setForeground(GOLD_ACCENT);
        strategyTable.getTableHeader().setFont(new Font("Consolas", Font.BOLD, 13));

        strategyTable.getColumnModel().getColumn(0).setPreferredWidth(230);
        strategyTable.getColumnModel().getColumn(1).setPreferredWidth(80);
        strategyTable.getColumnModel().getColumn(2).setPreferredWidth(80);
        strategyTable.getColumnModel().getColumn(3).setPreferredWidth(100);

        DefaultTableCellRenderer renderer = new DefaultTableCellRenderer() {
            @Override
            public Component getTableCellRendererComponent(JTable table, Object value, boolean isSelected, boolean hasFocus, int row, int column) {
                Component c = super.getTableCellRendererComponent(table, value, isSelected, hasFocus, row, column);
                String stratName = table.getValueAt(row, 0).toString();
                if (stratName.equals(zapretManager.getActiveStrategyName())) {
                    c.setForeground(CYAN_NEON);
                    c.setFont(new Font("Consolas", Font.BOLD, 13));
                } else if ("OK".equals(table.getValueAt(row, 3))) {
                    c.setForeground(GOLD_ACCENT);
                } else {
                    c.setForeground(new Color(150, 155, 165));
                }
                if (!isSelected) c.setBackground(PANEL_DARK);
                return c;
            }
        };
        for (int i = 0; i < 4; i++) {
            strategyTable.getColumnModel().getColumn(i).setCellRenderer(renderer);
        }

        // Клик по любой строке в таблице сразу включает эту стратегию
        strategyTable.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                int row = strategyTable.getSelectedRow();
                if (row >= 0) {
                    String chosen = strategyTable.getValueAt(row, 0).toString();
                    Thread.ofVirtual().start(() -> zapretManager.startSpecificStrategy(chosen));
                }
            }
        });
    }

    private void refreshStrategyTable() {
        var list = zapretManager.getSortedResults();
        SwingUtilities.invokeLater(() -> {
            tableModel.setRowCount(0);
            for (var r : list) {
                String yt = r.ytPing() > 0 ? r.ytPing() + " мс" : (r.avgPing() == 99999 && r.dcPing() == -1 ? "—" : "FAIL");
                String dc = r.dcPing() > 0 ? r.dcPing() + " мс" : (r.avgPing() == 99999 && r.ytPing() == -1 ? "—" : "FAIL");
                String status = r.name().equals(zapretManager.getActiveStrategyName()) ? "★ АКТИВНА"
                        : (r.ok() ? "OK" : (r.ytPing() == -1 && r.dcPing() == -1 ? "НЕ ТЕСТ." : "ОШИБКА"));
                tableModel.addRow(new Object[]{r.name(), yt, dc, status});
            }
        });
    }

    private JPanel createMetricCard(String title, JLabel valueLabel, Color accent) {
        JPanel card = new JPanel(new BorderLayout(6, 6));
        card.setBackground(PANEL_DARK);
        card.setBorder(BorderFactory.createCompoundBorder(
                new LineBorder(new Color(80, 62, 22), 1),
                new EmptyBorder(10, 14, 10, 14)
        ));
        JLabel titleLbl = new JLabel(title);
        titleLbl.setFont(new Font("Consolas", Font.BOLD, 12));
        titleLbl.setForeground(accent);

        valueLabel.setFont(new Font("Consolas", Font.BOLD, 16));
        valueLabel.setForeground(TEXT_LIGHT);

        card.add(titleLbl, BorderLayout.NORTH);
        card.add(valueLabel, BorderLayout.CENTER);
        return card;
    }

    private JButton createDeusButton(String text, Color borderColor) {
        JButton btn = new JButton(text);
        btn.setBackground(PANEL_DARK);
        btn.setForeground(TEXT_LIGHT);
        btn.setFocusPainted(false);
        btn.setFont(new Font("Consolas", Font.BOLD, 13));
        btn.setBorder(BorderFactory.createCompoundBorder(
                new LineBorder(borderColor, 1),
                new EmptyBorder(8, 14, 8, 14)
        ));
        return btn;
    }

    private void startBackgroundEngines() {
        proxyTunnel.startAsync();

        Thread.ofVirtual().start(() -> {
            proxyPool.refreshAndBenchmark();
            proxyPool.applyBestMtprotoToDesktop();
            zapretManager.checkAndUpdate();
            zapretManager.autoSelectBestStrategy();
        });

        scheduler.scheduleAtFixedRate(proxyPool::refreshAndBenchmark, 15, 15, TimeUnit.MINUTES);

        scheduler.scheduleAtFixedRate(() -> {
            long bytesPerSec = proxyTunnel.getAndResetBytes();
            double kbPerSec = bytesPerSec / 1024.0;
            var bestMtp = proxyPool.getBestMtproto();
            long tgPing = bestMtp != null ? bestMtp.pingMs() : 0;
            long stratPing = zapretManager.getStrategyPingMs();

            SwingUtilities.invokeLater(() -> {
                if (bestMtp != null) {
                    tgStatusLabel.setText("READY // " + tgPing + " мс (" + proxyPool.getAliveMtprotoCount() + " шт)");
                    tgStatusLabel.setForeground(CYAN_NEON);
                } else {
                    tgStatusLabel.setText("СКАНИРОВАНИЕ...");
                    tgStatusLabel.setForeground(GOLD_ACCENT);
                }

                String ytState = zapretManager.isYoutubeOk() ? "YT:OK" : "YT:--";
                String dcState = zapretManager.isDiscordOk() ? "DC:OK" : "DC:--";
                zapretStatusLabel.setText(ytState + " | " + dcState + " (" + stratPing + " мс)");
                zapretStatusLabel.setForeground((zapretManager.isYoutubeOk() && zapretManager.isDiscordOk()) ? GOLD_ACCENT : Color.GRAY);

                speedLabel.setText(String.format("%.1f КБ/с | TG:%dмс", kbPerSec, tgPing));
                chartPanel.addSample(kbPerSec, stratPing > 0 ? stratPing : tgPing);
            });
        }, 1, 1, TimeUnit.SECONDS);
    }
    private void setupSystemTray() {
        if (!SystemTray.isSupported()) {
            setDefaultCloseOperation(WindowConstants.EXIT_ON_CLOSE);
            return;
        }
        setDefaultCloseOperation(WindowConstants.HIDE_ON_CLOSE);

        BufferedImage iconImg = new BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = iconImg.createGraphics();
        g.setColor(BG_DARK);
        g.fillRect(0, 0, 16, 16);
        g.setColor(GOLD_ACCENT);
        g.drawRect(1, 1, 13, 13);
        g.setColor(CYAN_NEON);
        g.fillRect(5, 5, 6, 6);
        g.dispose();

        PopupMenu popup = new PopupMenu();
        MenuItem openItem = new MenuItem("Открыть панель Deus Net Guard");
        openItem.addActionListener(e -> { setVisible(true); setState(Frame.NORMAL); });

        MenuItem nextStratItem = new MenuItem("⏭ Следующая стратегия (Discord/YT)");
        nextStratItem.addActionListener(e -> Thread.ofVirtual().start(zapretManager::switchToNextStrategy));

        MenuItem bestTgItem = new MenuItem("⚡ Подключить лучший MTProto в Telegram");
        bestTgItem.addActionListener(e -> Thread.ofVirtual().start(proxyPool::applyBestMtprotoToDesktop));

        MenuItem exitItem = new MenuItem("Выход (остановить всё)");
        exitItem.addActionListener(e -> {
            proxyTunnel.stop();
            zapretManager.stopCurrent();
            scheduler.shutdownNow();
            System.exit(0);
        });

        popup.add(openItem);
        popup.add(nextStratItem);
        popup.add(bestTgItem);
        popup.addSeparator();
        popup.add(exitItem);

        TrayIcon trayIcon = new TrayIcon(iconImg, "Deus Net Guard", popup);
        trayIcon.setImageAutoSize(true);
        trayIcon.addActionListener(e -> { setVisible(true); setState(Frame.NORMAL); });

        try { SystemTray.getSystemTray().add(trayIcon); } catch (AWTException ignored) {}
    }

    private void appendLog(String msg) {
        String ts = LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm:ss"));
        SwingUtilities.invokeLater(() -> {
            logArea.append("[" + ts + "] " + msg + "\n");
            logArea.setCaretPosition(logArea.getDocument().getLength());
        });
    }

    public static void main(String[] args) {
        if (!ZapretAutoManager.isRunningAsAdmin() && (args.length == 0 || !"--elevated".equals(args[0]))) {
            try {
                String javaExe = ProcessHandle.current().info().command().orElse("javaw").replace("java.exe", "javaw.exe");
                String classPath = System.getProperty("java.class.path");
                String userDir = System.getProperty("user.dir");
                String psCmd = String.format(
                        "Start-Process -FilePath '%s' -ArgumentList '-cp', '\"%s\"', 'io.nekart.netguard.DeusNetGuardApp', '--elevated' -WorkingDirectory '%s' -Verb RunAs",
                        javaExe, classPath, userDir
                );
                new ProcessBuilder("powershell.exe", "-NoProfile", "-Command", psCmd).start();
                System.exit(0);
                return;
            } catch (Exception ignored) {}
        }
        SwingUtilities.invokeLater(() -> new DeusNetGuardApp().setVisible(true));
    }

    private static class TelemetryChartPanel extends JPanel {
        private static final int MAX_POINTS = 60;
        private final LinkedList<Double> speedHistory = new LinkedList<>();
        private final LinkedList<Long> pingHistory = new LinkedList<>();

        public TelemetryChartPanel() {
            setBackground(PANEL_DARK);
            for (int i = 0; i < MAX_POINTS; i++) {
                speedHistory.add(0.0);
                pingHistory.add(0L);
            }
        }

        public void addSample(double kbSec, long pingMs) {
            speedHistory.addLast(kbSec);
            if (speedHistory.size() > MAX_POINTS) speedHistory.removeFirst();
            pingHistory.addLast(pingMs);
            if (pingHistory.size() > MAX_POINTS) pingHistory.removeFirst();
            repaint();
        }

        @Override
        protected void paintComponent(Graphics g) {
            super.paintComponent(g);
            Graphics2D g2 = (Graphics2D) g;
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);

            int w = getWidth();
            int h = getHeight();

            g2.setColor(GRID_COLOR);
            for (int x = 0; x < w; x += 40) g2.drawLine(x, 0, x, h);
            for (int y = 0; y < h; y += 35) g2.drawLine(0, y, w, y);

            double maxSpeed = Math.max(50.0, speedHistory.stream().mapToDouble(d -> d).max().orElse(50.0));
            long maxPing = Math.max(500L, pingHistory.stream().mapToLong(l -> l).max().orElse(500L));

            drawSeries(g2, w, h, speedHistory, maxSpeed, GOLD_ACCENT, new Color(255, 176, 0, 45));
            drawPingSeries(g2, w, h, pingHistory, maxPing, CYAN_NEON);

            g2.setFont(new Font("Consolas", Font.BOLD, 12));
            g2.setColor(GOLD_ACCENT);
            g2.drawString("■ ТРАФИК ШЛЮЗА (КБ/с)", 14, 20);
            g2.setColor(CYAN_NEON);
            g2.drawString("■ ОТКЛИК / ПИНГ (мс)", 210, 20);
        }

        private void drawSeries(Graphics2D g2, int w, int h, LinkedList<Double> data, double maxVal, Color lineCol, Color fillCol) {
            Path2D line = new Path2D.Double();
            Path2D area = new Path2D.Double();
            double stepX = (double) w / (MAX_POINTS - 1);

            for (int i = 0; i < data.size(); i++) {
                double x = i * stepX;
                double y = h - 10 - (data.get(i) / maxVal) * (h - 35);
                if (i == 0) {
                    line.moveTo(x, y);
                    area.moveTo(x, h);
                    area.lineTo(x, y);
                } else {
                    line.lineTo(x, y);
                    area.lineTo(x, y);
                }
            }
            area.lineTo(w, h);
            area.closePath();

            g2.setColor(fillCol);
            g2.fill(area);
            g2.setColor(lineCol);
            g2.setStroke(new BasicStroke(2f));
            g2.draw(line);
        }

        private void drawPingSeries(Graphics2D g2, int w, int h, LinkedList<Long> data, long maxVal, Color lineCol) {
            Path2D line = new Path2D.Double();
            double stepX = (double) w / (MAX_POINTS - 1);
            for (int i = 0; i < data.size(); i++) {
                double x = i * stepX;
                double y = h - 10 - ((double) data.get(i) / maxVal) * (h - 35);
                if (i == 0) line.moveTo(x, y);
                else line.lineTo(x, y);
            }
            g2.setColor(lineCol);
            g2.setStroke(new BasicStroke(1.8f));
            g2.draw(line);
        }
    }
}
