package station;

import station.Models.Parcel;
import station.Models.Slot;
import station.Models.Snapshot;
import javax.swing.*;
import java.awt.*;
import java.awt.event.*;
import java.awt.geom.AffineTransform;
import java.awt.geom.Path2D;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.List;
import java.util.function.Consumer;
import static station.StationStyle.*;

/**
 * 三联统计分析面板（1:1 复刻在线端 Stat-2 · 纯黑霞鹜文楷 MATLAB 四边封闭学术框图）。
 * 三张图使用同一次查询的业务快照，绘制期间不访问数据库；支持键盘导航与点击钻取。
 */
final class AnalyticsPanel extends JPanel {
    private static final Font LABEL = font(12.5f, true);
    private static final Font TITLE = font(14f, true), VALUE = font(12.5f, true);
    private static final Font AXIS = digits(12.5f, true), NUMBER = digits(13f, true);
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("MM/dd");

    record Zone(String name, int occupied, int capacity) {
        double ratio() { return (double) occupied / capacity; }
        String count() { return occupied + "/" + capacity; }
    }

    /** 计算口径与坐标绘制分开，便于在不创建窗体的情况下核对图表数据。 */
    record Report(LocalDate first, int[] days, List<Parcel> top, int waiting, List<Zone> zones) {
        static Report from(Snapshot data) {
            LocalDate first = data.now().toLocalDate().minusDays(29);
            int[] days = new int[30];
            Set<String> occupied = new HashSet<>();
            List<Parcel> waiting = new ArrayList<>();
            for (Parcel p : data.parcels()) {
                long day = p.arrived().toLocalDate().toEpochDay() - first.toEpochDay();
                if (day >= 0 && day < days.length) days[(int) day]++;
                if (p.waiting()) {
                    occupied.add(p.slotId());
                    waiting.add(p);
                }
            }
            waiting.sort(Comparator.comparing(Parcel::arrived).thenComparingLong(Parcel::id));
            Map<String, Zone> areas = new TreeMap<>();
            for (Slot slot : data.slots()) {
                if (!slot.active()) continue;
                Zone old = areas.getOrDefault(slot.zone(), new Zone(slot.zone(), 0, 0));
                int used = old.occupied + (occupied.contains(slot.id()) ? 1 : 0);
                areas.put(slot.zone(), new Zone(slot.zone(), used, old.capacity + 1));
            }
            return new Report(first, days, waiting.stream().limit(10).toList(),
                    waiting.size(), List.copyOf(areas.values()));
        }
    }

    AnalyticsPanel(Snapshot snapshot) {
        this(snapshot, null, null);
    }

    AnalyticsPanel(Snapshot snapshot, Consumer<Parcel> onParcelClick, Consumer<String> onZoneClick) {
        super(new GridBagLayout());
        setOpaque(false);
        setMinimumSize(new Dimension(705, 520));
        setPreferredSize(new Dimension(960, 580));

        Report report = Report.from(snapshot);
        int total30 = Arrays.stream(report.days).sum();
        int todayCount = report.days[29];
        int lateCount = 0;
        for (Parcel p : snapshot.parcels()) {
            if (p.waiting() && p.overdue(snapshot.now())) lateCount++;
        }
        int totOcc = 0, totCap = 0;
        for (Zone z : report.zones) { totOcc += z.occupied; totCap += z.capacity; }
        double weightedRatio = totCap > 0 ? (double) totOcc / totCap : 0.0;

        GridBagConstraints c = new GridBagConstraints();
        c.fill = GridBagConstraints.BOTH;
        c.gridx = 0; c.weightx = 1;

        // 顶部 KPI 汇总条（1:1 匹配 .analytics-kpi-bar）
        c.gridy = 0; c.weighty = 0;
        c.insets = new Insets(0, 0, 8, 0);
        add(kpiBar(total30, todayCount, report.waiting, lateCount, weightedRatio), c);

        // 上栏：近 30 天包裹入库趋势
        c.gridy = 1; c.weighty = 0.44;
        c.insets = new Insets(0, 0, 9, 0);
        add(new Trend(report), c);

        // 下栏：1.15 : 1 双列（左：滞留时长前十；右：各区货架利用率）
        c.gridy = 2; c.weighty = 0.56;
        c.insets = new Insets(0, 0, 0, 0);
        JPanel lower = new JPanel(new GridBagLayout());
        lower.setOpaque(false);
        GridBagConstraints lc = new GridBagConstraints();
        lc.fill = GridBagConstraints.BOTH;
        lc.gridy = 0; lc.weighty = 1;
        lc.gridx = 0; lc.weightx = 1.15; lc.insets = new Insets(0, 0, 0, 5);
        lower.add(new Ranking(report, snapshot.now(), onParcelClick), lc);
        lc.gridx = 1; lc.weightx = 1.0; lc.insets = new Insets(0, 5, 0, 0);
        lower.add(new Usage(report.zones, weightedRatio, onZoneClick), lc);
        add(lower, c);
    }

    private static JPanel kpiBar(int total30, int today, int waiting, int late, double weightedRatio) {
        JPanel bar = new JPanel(new BorderLayout(12, 0));
        bar.setBackground(WHITE);
        bar.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(Color.BLACK, 1),
                gap(7, 13, 7, 13)));
        bar.add(text("数据统计分析", 14.5f, true, INK), BorderLayout.WEST);

        JPanel metrics = panel(new FlowLayout(FlowLayout.TRAILING, 14, 0));
        metrics.add(metricSpan("近 30 天入库 ", Integer.toString(total30), " 件", INK));
        metrics.add(metricSpan("今日入库 ", Integer.toString(today), " 件", INK));
        metrics.add(metricSpan("在库待取 ", Integer.toString(waiting), " 件", INK));
        metrics.add(metricSpan("已超时 ", Integer.toString(late), " 件", late > 0 ? ALERT_RED : INK));
        metrics.add(metricSpan("加权利用率 ", String.format(Locale.ROOT, "%.1f%%", weightedRatio * 100), "", INK));
        bar.add(metrics, BorderLayout.EAST);
        return bar;
    }

    private static JPanel metricSpan(String prefix, String num, String suffix, Color numColor) {
        JPanel p = panel(new FlowLayout(FlowLayout.LEADING, 0, 0));
        p.add(text(prefix, 13f, true, INK));
        p.add(numLabel(num, 14.5f, true, numColor));
        if (!suffix.isEmpty()) p.add(text(suffix, 13f, true, INK));
        return p;
    }

    /** 共用标题、悬停提示、焦点、点击钻取和键盘导航（模板方法模式）。 */
    private abstract static class Chart extends JPanel {
        private record Hit(Rectangle bounds, String label, String tooltip, Runnable onClick) {}
        private final List<Hit> hits = new ArrayList<>();
        private final String title, summary;
        private boolean viaKeyboard;
        int selected = -1;
        int reserved;

        Chart(String title, String summary) {
            super(null);
            this.title = title;
            this.summary = summary;
            setOpaque(false);
            setFocusable(true);
            setPreferredSize(new Dimension(0, 0));
            setMinimumSize(new Dimension(0, 0));
            setToolTipText("");
            getAccessibleContext().setAccessibleName(title);
            getAccessibleContext().setAccessibleDescription(instructions());
            MouseAdapter pointer = new MouseAdapter() {
                @Override public void mouseMoved(MouseEvent e) {
                    viaKeyboard = false;
                    int idx = indexOf(e);
                    select(idx);
                    boolean clickable = idx >= 0 && hits.get(idx).onClick != null;
                    setCursor(clickable ? Cursor.getPredefinedCursor(Cursor.HAND_CURSOR) : Cursor.getDefaultCursor());
                }
                @Override public void mouseExited(MouseEvent e) {
                    if (!viaKeyboard) select(-1);
                    setCursor(Cursor.getDefaultCursor());
                }
                @Override public void mousePressed(MouseEvent e) {
                    requestFocusInWindow();
                    mouseMoved(e);
                }
                @Override public void mouseClicked(MouseEvent e) {
                    if (!SwingUtilities.isLeftMouseButton(e)) return;
                    int idx = indexOf(e);
                    if (idx >= 0 && hits.get(idx).onClick != null) hits.get(idx).onClick.run();
                }
            };
            addMouseMotionListener(pointer);
            addMouseListener(pointer);
            addFocusListener(new FocusAdapter() {
                @Override public void focusGained(FocusEvent e) { repaint(); }
                @Override public void focusLost(FocusEvent e) { select(-1); repaint(); }
            });
            bind(KeyEvent.VK_LEFT, () -> select(Math.max(0, selected - 1)));
            bind(KeyEvent.VK_UP, () -> select(Math.max(0, selected - 1)));
            bind(KeyEvent.VK_RIGHT, () -> select(Math.min(hits.size() - 1, selected + 1)));
            bind(KeyEvent.VK_DOWN, () -> select(Math.min(hits.size() - 1, selected + 1)));
            bind(KeyEvent.VK_HOME, () -> select(0));
            bind(KeyEvent.VK_END, () -> select(hits.size() - 1));
            bind(KeyEvent.VK_ESCAPE, () -> select(-1));
        }

        private String instructions() {
            return summary + "。按方向键查看各项数据，Home 和 End 跳至首尾，Esc 清除选择。";
        }

        final void bind(int key, Runnable action) {
            KeyStroke stroke = KeyStroke.getKeyStroke(key, 0);
            getInputMap(WHEN_FOCUSED).put(stroke, stroke);
            getActionMap().put(stroke, new AbstractAction() {
                @Override public void actionPerformed(ActionEvent e) {
                    viaKeyboard = true;
                    action.run();
                }
            });
        }

        final void select(int index) {
            if (index < 0 || index >= hits.size()) index = -1;
            if (index == selected) return;
            selected = index;
            getAccessibleContext().setAccessibleDescription(index >= 0 ? hits.get(index).tooltip : instructions());
            repaint();
        }

        private int indexOf(MouseEvent e) {
            for (int i = 0; i < hits.size(); i++)
                if (hits.get(i).bounds.contains(e.getPoint())) return i;
            return -1;
        }

        @Override public String getToolTipText() {
            return selected >= 0 && selected < hits.size() ? hits.get(selected).tooltip : instructions();
        }

        @Override public String getToolTipText(MouseEvent e) {
            if (e == null) return getToolTipText();
            int i = indexOf(e);
            return i < 0 ? null : hits.get(i).tooltip;
        }

        void hit(Rectangle bounds, String label, String tooltip) {
            hits.add(new Hit(bounds, label, tooltip, null));
        }

        void hit(Rectangle bounds, String label, String tooltip, Runnable onClick) {
            hits.add(new Hit(bounds, label, tooltip, onClick));
        }

        @Override protected final void paintComponent(Graphics graphics) {
            super.paintComponent(graphics);
            Graphics2D g = smooth(graphics);
            try {
                int w = getWidth(), h = getHeight();
                g.setColor(WHITE);
                g.fillRect(0, 0, w - 1, h - 1);
                if (isFocusOwner()) {
                    g.setColor(CRIMSON);
                    g.setStroke(new BasicStroke(1.6f));
                    g.drawRect(1, 1, w - 3, h - 3);
                    g.setStroke(new BasicStroke(1f));
                } else {
                    g.setColor(Color.BLACK);
                    g.setStroke(new BasicStroke(1.3f));
                    g.drawRect(0, 0, w - 1, h - 1);
                    g.setStroke(new BasicStroke(1f));
                }
                hits.clear();
                if (w < 220 || h < 120) return;
                g.setFont(LABEL);
                plot(g, w, h);

                // 顶部标题与右侧实时摘要（无多余横分割线，1:1 匹配 .stat2-panel-head）
                g.setColor(INK);
                g.setFont(TITLE);
                g.drawString(title, 12, 22);
                int available = w - 30 - reserved - g.getFontMetrics().stringWidth(title);
                boolean active = selected >= 0 && selected < hits.size();
                g.setColor(active ? CRIMSON : INK);
                g.setFont(active ? VALUE : summaryFont());
                right(g, fit(g, active ? hits.get(selected).label : summary, available), w - 12 - reserved, 22);
            } finally {
                g.dispose();
            }
        }

        abstract void plot(Graphics2D g, int w, int h);
        Font summaryFont() { return LABEL; }

        static void empty(Graphics2D g, int w, int h, String message, String hint) {
            g.setFont(VALUE);
            g.setColor(INK);
            center(g, message, w / 2, h / 2 + 10);
            g.setFont(LABEL);
            g.setColor(INK);
            center(g, fit(g, hint, w - 32), w / 2, h / 2 + 34);
        }

        static void right(Graphics2D g, String text, int x, int y) {
            g.drawString(text, x - g.getFontMetrics().stringWidth(text), y);
        }

        static void center(Graphics2D g, String text, int x, int y) {
            g.drawString(text, x - g.getFontMetrics().stringWidth(text) / 2, y);
        }

        static String fit(Graphics2D g, String text, int width) {
            FontMetrics fm = g.getFontMetrics();
            if (fm.stringWidth(text) <= width) return text;
            if (width < fm.stringWidth("…")) return "";
            int n = text.length();
            while (n > 0 && fm.stringWidth(text.substring(0, n) + "…") > width)
                n = text.offsetByCodePoints(n, -1);
            return text.substring(0, n) + "…";
        }

        static String shortCode(Graphics2D g, String value, int width) {
            FontMetrics fm = g.getFontMetrics();
            if (fm.stringWidth(value) <= width) return value;
            int suffixSize = Math.min(4, value.codePointCount(0, value.length()) / 2);
            while (suffixSize > 0) {
                int split = value.offsetByCodePoints(value.length(), -suffixSize);
                String suffix = value.substring(split);
                String prefix = fit(g, value.substring(0, split), width - fm.stringWidth(suffix));
                if (prefix.length() > 1) return prefix + suffix;
                suffixSize--;
            }
            return fit(g, value, width);
        }
    }

    /** 上栏：近 30 天包裹入库趋势（MATLAB 4 边纯黑封闭框 + 旋转纵轴题名 + 纯黑折线空心圆点 + 左上角图例框）。 */
    private static final class Trend extends Chart {
        private final Report data;
        private final int total;

        Trend(Report data) {
            super("近 30 天包裹入库趋势", "累计 " + Arrays.stream(data.days).sum() + " 件 · 今日 " + data.days[29] + " 件");
            this.data = data;
            this.total = Arrays.stream(data.days).sum();
        }

        @Override Font summaryFont() { return VALUE; }

        @Override void plot(Graphics2D g, int w, int h) {
            int[] days = data.days;
            int peak = Math.max(1, Arrays.stream(days).max().orElse(0));
            int step = peak <= 12 ? 3 : (peak + 3) / 4;
            int maxY = Math.max(15, (int) Math.ceil((peak * 1.25) / step) * step);
            int tickCount = Math.max(1, Math.round((float) maxY / step));

            int l = 66, r = w - 20, t = 36, b = h - 30;
            Stroke prev = g.getStroke();
            Stroke dashed = new BasicStroke(0.85f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER, 10f, new float[]{2.5f, 2.5f}, 0f);
            Stroke tickStroke = new BasicStroke(1.15f);

            // 水平虚线网格 + 左右向内刻度
            g.setFont(AXIS);
            for (int i = 0; i <= tickCount; i++) {
                int val = i * step;
                int y = b - (int) Math.round((double) (b - t) * val / maxY);
                if (i > 0 && i < tickCount) {
                    g.setStroke(dashed);
                    g.setColor(GRID_DASH);
                    g.drawLine(l, y, r, y);
                }
                g.setStroke(tickStroke);
                g.setColor(Color.BLACK);
                g.drawLine(l, y, l + 6, y);
                g.drawLine(r - 6, y, r, y);
                right(g, Integer.toString(val), l - 9, y + 4);
            }

            // 坐标点 + 垂直虚线网格 + 上下向内刻度
            double stride = (r - l) / 29.0;
            int[] xs = new int[30], ys = new int[30];
            Path2D.Double poly = new Path2D.Double();
            for (int i = 0; i < days.length; i++) {
                int x = xs[i] = l + (int) Math.round(stride * i);
                int y = ys[i] = b - (int) Math.round((double) days[i] * (b - t) / maxY);
                if (i == 0) poly.moveTo(x, y); else poly.lineTo(x, y);
                LocalDate d = data.first.plusDays(i);
                String readout = d + " 入库 " + days[i] + " 件";
                int hs = l + (int) Math.round((i - 0.5) * stride);
                int he = l + (int) Math.round((i + 0.5) * stride);
                hit(new Rectangle(hs, t, Math.max(4, he - hs), b - t), readout, readout);

                if (i % 5 == 0 || i == 29) {
                    if (i > 0 && i < 29) {
                        g.setStroke(dashed);
                        g.setColor(GRID_DASH);
                        g.drawLine(x, t, x, b);
                    }
                    g.setStroke(tickStroke);
                    g.setColor(Color.BLACK);
                    g.drawLine(x, b, x, b - 6);
                    g.drawLine(x, t, x, t + 6);
                    center(g, DATE.format(d), x, b + 18);
                }
            }

            // 悬停竖直红色虚线（默认静态打印态不显示）
            if (selected >= 0 && selected < days.length) {
                g.setStroke(new BasicStroke(1.1f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER, 10f, new float[]{3f, 3f}, 0f));
                g.setColor(ALERT_RED);
                g.drawLine(xs[selected], t, xs[selected], b);
            }

            // 纯黑折线 + 白心黑边圆点（无彩色填充）
            g.setStroke(new BasicStroke(1.85f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER));
            g.setColor(Color.BLACK);
            g.draw(poly);
            g.setStroke(new BasicStroke(1.55f));
            for (int i = 0; i < days.length; i++) {
                g.setColor(WHITE);
                g.fillOval(xs[i] - 3, ys[i] - 3, 7, 7);
                g.setColor(Color.BLACK);
                g.drawOval(xs[i] - 3, ys[i] - 3, 7, 7);
            }

            if (selected >= 0 && selected < days.length) {
                int sx = xs[selected], sy = ys[selected];
                g.setStroke(new BasicStroke(1.6f));
                g.setColor(ALERT_RED);
                g.drawOval(sx - 6, sy - 6, 12, 12);
                g.fillOval(sx - 3, sy - 3, 6, 6);
            }

            // 四边封闭纯黑学术轴框
            g.setStroke(new BasicStroke(1.35f));
            g.setColor(Color.BLACK);
            g.drawRect(l, t, r - l, b - t);

            // 旋转 -90° 霞鹜文楷纵轴标题
            AffineTransform oldTx = g.getTransform();
            int midY = (t + b) / 2;
            g.rotate(-Math.PI / 2.0, 20, midY);
            g.setFont(font(13f, true));
            g.setColor(INK);
            center(g, "日入库量（件）", 20, midY + 4);
            g.setTransform(oldTx);

            // 左上角锐角白底黑框 MATLAB 图例
            String legText = "近 30 日入库（累计 " + total + " 件）";
            g.setFont(font(12.5f, true));
            int legW = 54 + g.getFontMetrics().stringWidth(legText) + 12;
            int lx = l + 10, ly = t + 7, lh = 24;
            g.setColor(WHITE);
            g.fillRect(lx, ly, legW, lh);
            g.setColor(Color.BLACK);
            g.setStroke(new BasicStroke(1.0f));
            g.drawRect(lx, ly, legW, lh);
            g.setStroke(new BasicStroke(1.8f));
            g.drawLine(lx + 8, ly + 12, lx + 34, ly + 12);
            g.setColor(WHITE);
            g.fillOval(lx + 18, ly + 9, 6, 6);
            g.setColor(Color.BLACK);
            g.setStroke(new BasicStroke(1.5f));
            g.drawOval(lx + 18, ly + 9, 6, 6);
            g.drawString(legText, lx + 42, ly + 17);

            g.setStroke(prev);
        }
    }

    /** 左下栏：在库滞留时长前十（深红=已超时，纯黑=免费期内，支持点击钻取包裹详情）。 */
    private static final class Ranking extends Chart {
        private final List<Parcel> parcels;
        private final LocalDateTime now;
        private final Consumer<Parcel> onParcelClick;

        Ranking(Report data, LocalDateTime now, Consumer<Parcel> onParcelClick) {
            super("在库滞留时长前十", "共 " + data.waiting + " 件待取");
            this.parcels = data.top;
            this.now = now;
            this.onParcelClick = onParcelClick;
        }

        private long minutes(Parcel p) {
            return Math.max(0, Duration.between(p.arrived(), now).toMinutes());
        }

        @Override void plot(Graphics2D g, int w, int h) {
            if (parcels.isEmpty()) {
                empty(g, w, h, "暂无待取包裹", "包裹入库后，按滞留时间从长到短排列。");
                return;
            }
            int l = 96, r = w - 74, t = 34, b = h - 30;
            if (r - l < 80) return;

            Stroke prev = g.getStroke();
            Stroke dashed = new BasicStroke(0.85f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER, 10f, new float[]{2.5f, 2.5f}, 0f);
            for (double frac : new double[]{0.25, 0.5, 0.75}) {
                int xx = l + (int) Math.round((r - l) * frac);
                g.setStroke(dashed);
                g.setColor(RULE);
                g.drawLine(xx, t, xx, b);
            }

            long maxMin = Math.max(1L, minutes(parcels.get(0)));
            double rowH = (double) (b - t - 8) / parcels.size();
            int barH = Math.max(9, Math.min(14, (int) Math.round(rowH * 0.65)));

            for (int i = 0; i < parcels.size(); i++) {
                Parcel p = parcels.get(i);
                long age = minutes(p);
                boolean overdue = p.overdue(now);
                String durTxt = age >= 1440
                        ? String.format(Locale.ROOT, "%d天%02d时", age / 1440, (age % 1440) / 60)
                        : Math.max(1L, age / 60) + "小时";
                String fullDur = age < 60 ? age + " 分钟"
                        : age < 1440 ? (age / 60) + " 小时 " + (age % 60) + " 分"
                        : (age / 1440) + " 天 " + (age / 60 % 24) + " 小时";
                int yTop = t + 4 + (int) Math.round(i * rowH);
                int by = yTop + (int) Math.round((rowH - barH) / 2.0);
                int baseY = by + barH - 1;

                hit(new Rectangle(8, yTop, w - 16, Math.max(12, (int) Math.round(rowH))),
                        "货位 " + p.slotId() + " · " + (overdue ? "已超时" : "免费期内") + (onParcelClick != null ? " · 点击查详情" : ""),
                        p.tracking() + "（货位 " + p.slotId() + "）滞留 " + fullDur,
                        onParcelClick != null ? () -> onParcelClick.accept(p) : null);

                if (selected == i) {
                    g.setColor(ROW_SEL);
                    g.fillRect(l + 1, yTop, r - l - 2, Math.max(10, (int) Math.round(rowH)));
                }

                // 左侧粗体 Times New Roman 运单号
                g.setFont(digits(12f, true));
                g.setColor(INK);
                right(g, shortCode(g, p.tracking(), l - 14), l - 8, baseY);

                // 深红/纯黑实心条 + 黑边
                int bw = Math.max(4, (int) Math.round((double) (r - l - 10) * age / maxMin));
                g.setColor(overdue ? ALERT_RED : PLOT_DARK);
                g.fillRect(l, by, bw, barH);
                g.setStroke(new BasicStroke(0.95f));
                g.setColor(Color.BLACK);
                g.drawRect(l, by, bw, barH);

                // 右侧时长标注
                g.setFont(font(11.5f, true));
                g.setColor(overdue ? ALERT_RED : INK);
                g.drawString(durTxt, r + 8, baseY);
            }

            // 四边封闭纯黑学术轴框 + 底部图注
            g.setStroke(new BasicStroke(1.3f));
            g.setColor(Color.BLACK);
            g.drawRect(l, t, r - l, b - t);
            g.setFont(font(12f, true));
            g.setColor(INK);
            center(g, "滞留时长（深红=已超时，纯黑=免费期内）", (l + r) / 2, h - 10);
            g.setStroke(prev);
        }
    }

    /** 右下栏：各货区货架利用率（纯黑柱状图 + 柱内白字百分比 + 红色虚线加权均值 + 右上角图例框 + 点击钻取货架）。 */
    private static final class Usage extends Chart {
        private final List<Zone> zones;
        private final double weightedRatio;
        private final Consumer<String> onZoneClick;

        Usage(List<Zone> zones, double weightedRatio, Consumer<String> onZoneClick) {
            super("各货区货架利用率（已占 / 启用）", String.format(Locale.ROOT, "全站加权利用率 %.1f%%", weightedRatio * 100));
            this.zones = zones;
            this.weightedRatio = weightedRatio;
            this.onZoneClick = onZoneClick;
        }

        @Override void plot(Graphics2D g, int w, int h) {
            if (zones.isEmpty()) {
                empty(g, w, h, "暂无已启用货位", "管理员可在货架管理中启用货位。");
                return;
            }
            int l = 54, r = w - 18, t = 34, b = h - 32;
            Stroke prev = g.getStroke();
            Stroke dashed = new BasicStroke(0.85f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER, 10f, new float[]{2.5f, 2.5f}, 0f);
            Stroke tickStroke = new BasicStroke(1.15f);

            // 水平百分比网格 + 左右向内刻度
            g.setFont(AXIS);
            for (int i = 0; i <= 4; i++) {
                int y = b - (int) Math.round((b - t) * i / 4.0);
                if (i > 0 && i < 4) {
                    g.setStroke(dashed);
                    g.setColor(RULE);
                    g.drawLine(l, y, r, y);
                }
                g.setStroke(tickStroke);
                g.setColor(Color.BLACK);
                g.drawLine(l, y, l + 5, y);
                g.drawLine(r - 5, y, r, y);
                right(g, (i * 25) + "%", l - 8, y + 4);
            }

            // 红色虚线全站加权总利用率参考线（绘制在柱体之前，零文字遮挡）
            int avgY = b - (int) Math.round((b - t) * Math.min(1.0, Math.max(0.0, weightedRatio)));
            g.setStroke(new BasicStroke(1.45f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER, 10f, new float[]{5f, 3f}, 0f));
            g.setColor(ALERT_RED);
            g.drawLine(l, avgY, r, avgY);

            double stride = (double) (r - l) / zones.size();
            int barW = Math.min(54, Math.max(24, (int) Math.round(stride * 0.52)));

            for (int i = 0; i < zones.size(); i++) {
                Zone z = zones.get(i);
                int cx = l + (int) Math.round((i + 0.5) * stride);
                int barH = (int) Math.round((b - t) * z.ratio());
                String pct = String.format(Locale.ROOT, "%.1f%%", z.ratio() * 100);
                int hs = l + (int) Math.round(i * stride);
                int he = l + (int) Math.round((i + 1) * stride);
                hit(new Rectangle(hs, t, Math.max(10, he - hs), h - t),
                        z.name + "  " + z.count() + "（" + pct + "）" + (onZoneClick != null ? " · 点击查货架" : ""),
                        z.name + "：占用 " + z.occupied + " / 启用 " + z.capacity + "（" + pct + "）",
                        onZoneClick != null ? () -> onZoneClick.accept(z.name) : null);

                if (z.occupied > 0) {
                    int drawH = Math.max(6, barH);
                    g.setColor(selected == i ? CRIMSON : PLOT_DARK);
                    g.fillRect(cx - barW / 2, b - drawH, barW, drawH);
                    g.setStroke(new BasicStroke(1.15f));
                    g.setColor(Color.BLACK);
                    g.drawRect(cx - barW / 2, b - drawH, barW, drawH);
                }

                // 柱内居中白色粗体 Times New Roman 百分比（彻底避开 50% 红色参考线）
                g.setFont(NUMBER);
                if (z.occupied > 0 && barH >= 28 && g.getFontMetrics().stringWidth(pct) <= barW - 4) {
                    g.setColor(WHITE);
                    center(g, pct, cx, b - barH / 2 + 5);
                } else {
                    int aboveY = Math.min(b - barH - 8, avgY - 8);
                    int pw = g.getFontMetrics().stringWidth(pct) + 6;
                    g.setColor(WHITE);
                    g.fillRect(cx - pw / 2, aboveY - 12, pw, 15);
                    g.setColor(INK);
                    center(g, pct, cx, aboveY);
                }

                // 底部货区名 + 占/启分数
                g.setFont(font(12.5f, true));
                g.setColor(INK);
                center(g, shortCode(g, z.name + " " + z.count(), (int) stride - 4), cx, b + 20);
            }

            // 右上角锐角白底黑框 MATLAB 均线图例
            String legText = String.format(Locale.ROOT, "加权总利用 %.1f%%", weightedRatio * 100);
            g.setFont(font(12f, true));
            int legW = 36 + g.getFontMetrics().stringWidth(legText) + 10;
            int lx = r - legW - 8, ly = t + 7, lh = 24;
            g.setColor(WHITE);
            g.fillRect(lx, ly, legW, lh);
            g.setColor(Color.BLACK);
            g.setStroke(new BasicStroke(1.0f));
            g.drawRect(lx, ly, legW, lh);
            g.setColor(ALERT_RED);
            g.setStroke(new BasicStroke(1.5f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER, 10f, new float[]{4f, 2.5f}, 0f));
            g.drawLine(lx + 8, ly + 12, lx + 30, ly + 12);
            g.setColor(INK);
            g.drawString(legText, lx + 36, ly + 16);

            // 四边封闭纯黑学术轴框
            g.setStroke(new BasicStroke(1.35f));
            g.setColor(Color.BLACK);
            g.drawRect(l, t, r - l, b - t);
            g.setStroke(prev);
        }
    }
}
