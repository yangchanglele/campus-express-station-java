package station;

import station.Models.Parcel;
import station.Models.Slot;
import station.Models.Snapshot;
import javax.swing.*;
import java.awt.*;
import java.awt.event.*;
import java.awt.geom.Path2D;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.List;
import static station.StationStyle.*;

/** 三张图使用同一次查询的业务快照，绘制期间不访问数据库。 */
final class AnalyticsPanel extends JPanel {
    private static final Font LABEL = font(13, false);
    private static final Font TITLE = font(14, true), VALUE = font(13, true);
    private static final Font AXIS = digits(12, false), NUMBER = digits(13, true);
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
        super(new GridBagLayout());
        setOpaque(false);
        setMinimumSize(new Dimension(705, 414));
        setPreferredSize(getMinimumSize());
        Report report = Report.from(snapshot);
        GridBagConstraints c = new GridBagConstraints();
        c.fill = GridBagConstraints.BOTH;
        c.weightx = 1;
        c.weighty = .42;
        c.gridx = c.gridy = 0;
        c.insets = new Insets(0, 0, 12, 0);
        add(new Trend(report), c);
        c.gridy = 1;
        c.weighty = .58;
        c.insets = new Insets(0, 0, 0, 0);
        JPanel lower = new JPanel(new GridLayout(1, 2, 12, 0));
        lower.setOpaque(false);
        lower.add(new Ranking(report, snapshot.now()));
        lower.add(new Usage(report.zones));
        add(lower, c);
    }

    /** 共用标题、悬停提示、焦点和键盘导航。键盘与鼠标选择同一个数据项。 */
    private abstract static class Chart extends JPanel {
        private record Hit(Rectangle bounds, String label, String tooltip) {}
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
                    select(indexOf(e));
                }
                @Override public void mouseExited(MouseEvent e) { if (!viaKeyboard) select(-1); }
                @Override public void mousePressed(MouseEvent e) {
                    requestFocusInWindow();
                    mouseMoved(e);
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

        // Swing 的 Ctrl+F1 调取无参数版本，也应能读取被截短的完整运单号和货区名。
        @Override public String getToolTipText() {
            return selected >= 0 && selected < hits.size() ? hits.get(selected).tooltip : instructions();
        }

        @Override public String getToolTipText(MouseEvent e) {
            if (e == null) return getToolTipText();
            int i = indexOf(e);
            return i < 0 ? null : hits.get(i).tooltip;
        }

        void hit(Rectangle bounds, String label, String tooltip) {
            hits.add(new Hit(bounds, label, tooltip));
        }

        @Override protected final void paintComponent(Graphics graphics) {
            super.paintComponent(graphics);
            Graphics2D g = (Graphics2D) graphics.create();
            try {
                int w = getWidth(), h = getHeight();
                g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
                g.setColor(WHITE);
                g.fillRect(0, 0, w - 1, h - 1);
                g.setColor(Color.BLACK);
                g.drawLine(1, 37, w - 2, 37);
                if (isFocusOwner()) {
                    g.setColor(CRIMSON);
                    g.setStroke(new BasicStroke(1.8f));
                    g.drawRect(1, 1, w - 3, h - 3);
                    g.setStroke(new BasicStroke(1f));
                } else {
                    g.setColor(Color.BLACK);
                    g.drawRect(0, 0, w - 1, h - 1);
                }
                hits.clear();
                if (w < 230 || h < 125) return;
                g.setFont(LABEL);
                plot(g, w, h);
                g.setColor(INK);
                g.setFont(TITLE);
                g.drawString(title, 14, 24);
                int available = w - 36 - reserved - g.getFontMetrics().stringWidth(title);
                boolean active = selected >= 0 && selected < hits.size();
                g.setColor(active ? CRIMSON : INK);
                g.setFont(active ? VALUE : summaryFont());
                right(g, fit(g, active ? hits.get(selected).label : summary, available), w - 14 - reserved, 24);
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
            g.setColor(DIM);
            center(g, fit(g, hint, w - 32), w / 2, h / 2 + 35);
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

        // 运单号、货区名的末几位常用于区分同一前缀下的记录。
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

        static void grid(Graphics2D g, int left, int right, int top, int bottom, int step, String unit) {
            Stroke prev = g.getStroke();
            Stroke dashed = new BasicStroke(0.8f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER, 10f, new float[]{3f, 3f}, 0f);
            g.setFont(AXIS);
            for (int i = 0; i <= 4; i += bottom - top < 72 ? 2 : 1) {
                int y = bottom - Math.round((bottom - top) * i / 4f);
                if (i > 0 && i < 4) {
                    g.setStroke(dashed);
                    g.setColor(RULE);
                    g.drawLine(left + 1, y, right - 1, y);
                }
                g.setStroke(prev);
                g.setColor(Color.BLACK);
                g.drawLine(left, y, left + 4, y);
                g.drawLine(right - 4, y, right, y);
                right(g, step * i + unit, left - 8, y + 4);
            }
            // 四边封闭纯黑学术轴框
            g.setStroke(new BasicStroke(1.1f));
            g.setColor(Color.BLACK);
            g.drawRect(left, top, right - left, bottom - top);
            g.setStroke(prev);
        }
    }

    private static final class Trend extends Chart {
        private final Report data;
        Trend(Report data) {
            super("近 30 天入库量（件）", "累计 " + Arrays.stream(data.days).sum() + " 件    今日 " + data.days[29] + " 件");
            this.data = data;
        }

        @Override Font summaryFont() { return VALUE; }

        @Override void plot(Graphics2D g, int w, int h) {
            int[] days = data.days;
            int peak = Arrays.stream(days).max().orElse(0);
            int step = Math.max(1, (peak + 3) / 4);
            if (step > 5) step = ((step + 4) / 5) * 5;
            g.setFont(AXIS);
            int l = Math.max(45, g.getFontMetrics().stringWidth("" + 4 * step) + 25);
            int r = w - 36, t = 54, b = h - 36;
            grid(g, l, r, t, b, step, "");
            Path2D.Double line = new Path2D.Double();
            int[] xs = new int[30], ys = new int[30];
            double stride = (r - l) / 29.0;
            for (int i = 0; i < days.length; i++) {
                int x = xs[i] = l + (int) Math.round(stride * i);
                int y = ys[i] = b - (int) Math.round((double) days[i] * (b - t) / (4 * step));
                if (i == 0) line.moveTo(x, y);
                else line.lineTo(x, y);
                LocalDate date = data.first.plusDays(i);
                String count = date + " 入库 " + days[i] + " 件";
                int start = l + (int) Math.round((i - .5) * stride);
                int end = l + (int) Math.round((i + .5) * stride);
                hit(new Rectangle(start, t - 8, end - start, h - t), count, count);
                if (i % 5 == 0 || i == 29) {
                    g.setColor(Color.BLACK);
                    g.drawLine(x, b, x, b - 4);
                    g.drawLine(x, t, x, t + 4);
                    center(g, DATE.format(date), x, h - 12);
                }
            }
            int cursor = selected < 0 ? days.length - 1 : selected;
            int x = xs[cursor], y = ys[cursor];
            if (peak > 0) {
                Path2D.Double area = new Path2D.Double(line);
                area.lineTo(xs[days.length - 1], b);
                area.lineTo(xs[0], b);
                area.closePath();
                g.setColor(new Color(14, 47, 86, 18));
                g.fill(area);
            }
            if (selected >= 0) {
                g.setColor(CRIMSON);
                g.drawLine(x, t + 1, x, b - 1);
            } else if (peak == 0) {
                g.setColor(WHITE);
                g.fillRect(w / 2 - 94, (t + b) / 2 - 12, 188, 24);
                g.setColor(INK);
                g.setFont(LABEL);
                center(g, "近 30 天暂无入库记录", w / 2, (t + b) / 2 + 5);
            }
            g.setColor(CSAI_NAVY);
            g.setStroke(new BasicStroke(2.0f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            g.draw(line);
            for (int i = 0; i < days.length; i++) {
                if (i == cursor) continue;
                g.setColor(WHITE);
                g.fillOval(xs[i] - 3, ys[i] - 3, 6, 6);
                g.setColor(CSAI_NAVY);
                g.drawOval(xs[i] - 3, ys[i] - 3, 6, 6);
            }
            g.setColor(WHITE);
            g.fillOval(x - 6, y - 6, 12, 12);
            g.setColor(CRIMSON);
            g.fillOval(x - 4, y - 4, 8, 8);
        }
    }

    private static final class Ranking extends Chart {
        private final List<Parcel> parcels;
        private final LocalDateTime now;
        Ranking(Report data, LocalDateTime now) {
            super("在库滞留时长前十", "共 " + data.waiting + " 件待取");
            parcels = data.top;
            this.now = now;
        }

        private long minutes(Parcel p) {
            return Math.max(0, Duration.between(p.arrived(), now).toMinutes());
        }

        @Override void plot(Graphics2D g, int w, int h) {
            if (parcels.isEmpty()) {
                empty(g, w, h, "暂无待取包裹", "包裹入库后，按滞留时间从长到短排列。");
                return;
            }
            long max = Math.max(1, minutes(parcels.get(0)));
            int longest = parcels.stream().mapToInt(p -> g.getFontMetrics().stringWidth(p.tracking())).max().orElse(0);
            int start = Math.min(52 + longest, Math.min(184, Math.round(w * .36f)));
            int end = w - 168;
            double row = Math.min(44, (h - 52.0) / parcels.size());
            for (int i = 0; i < parcels.size(); i++) {
                Parcel p = parcels.get(i);
                int y = 42 + (int) Math.round((i + .5) * row);
                long age = minutes(p);
                String duration = age < 60 ? age + " 分钟" :
                        age < 1440 ? (age / 60) + " 小时 " + (age % 60) + " 分" :
                                (age / 1440) + " 天 " + (age / 60 % 24) + " 小时";
                boolean overdue = p.overdue(now);
                String mark = overdue ? "已超时" : "免费期内";
                int top = 42 + (int) Math.round(i * row);
                int height = 42 + (int) Math.round((i + 1) * row) - top;
                hit(new Rectangle(8, top, w - 16, height), "货位 " + p.slotId() + "，" + mark,
                        "运单 " + p.tracking() + "，货位 " + p.slotId() + "，已滞留 " +
                                age / 60 + " 小时 " + age % 60 + " 分钟，" + mark);
                if (selected == i) {
                    g.setColor(ICE);
                    g.fillRect(8, top, w - 16, height);
                }
                g.setFont(NUMBER);
                g.setColor(INK);
                right(g, Integer.toString(i + 1), 30, y + 5);
                g.setFont(LABEL);
                g.drawString(shortCode(g, p.tracking(), start - 46), 38, y + 5);
                int trackW = Math.max(4, end - start);
                g.setColor(WHITE);
                g.fillRect(start, y - 4, trackW, 9);
                g.setColor(overdue ? CRIMSON : CSAI_NAVY);
                int width = (int) Math.round((double) age * trackW / max);
                if (age > 0) g.fillRect(start, y - 4, Math.max(4, width), 9);
                g.setColor(Color.BLACK);
                g.drawRect(start, y - 4, trackW, 9);
                g.setColor(overdue ? CRIMSON : INK);
                g.setFont(font(12, overdue));
                g.drawString(mark, end + 9, y + 5);
                g.setColor(INK);
                g.setFont(font(12, true));
                right(g, fit(g, duration, 92), w - 16, y + 5);
            }
        }
    }

    private static final class Usage extends Chart {
        private final List<Zone> zones;
        private final JButton next = new JButton();
        private int page, perPage, pages;

        Usage(List<Zone> zones) {
            super("各区货架利用率", "已占 / 启用");
            this.zones = zones;
            next.setFont(LABEL);
            next.setMargin(new Insets(1, 3, 1, 3));
            next.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            next.setToolTipText("切换至下一页货区，末页后回到首页。可用 Page Up 和 Page Down 翻页。");
            next.addActionListener(e -> turn(1));
            bind(KeyEvent.VK_PAGE_UP, () -> turn(-1));
            bind(KeyEvent.VK_PAGE_DOWN, () -> turn(1));
            add(next);
        }

        private void turn(int delta) {
            if (pages <= 1) return;
            page = Math.floorMod(page + delta, pages);
            select(-1);
            revalidate();
            repaint();
        }

        @Override public void doLayout() {
            int capacity = Math.max(1, (getWidth() - 76) / 66);
            if (capacity != perPage) {
                page = page * perPage / capacity;
                perPage = capacity;
                select(-1);
            }
            pages = Math.max(1, (zones.size() + perPage - 1) / perPage);
            if (page >= pages) page = 0;
            reserved = pages > 1 ? 100 : 0;
            next.setVisible(pages > 1);
            next.setText((page + 1) + "/" + pages + "  下页");
            next.getAccessibleContext().setAccessibleName("货区第 " + (page + 1) + " 页，共 " + pages + " 页，切换到下一页");
            next.setBounds(getWidth() - 106, 5, 94, 28);
        }

        @Override void plot(Graphics2D g, int w, int h) {
            if (zones.isEmpty()) {
                empty(g, w, h, "暂无已启用货位", "管理员可在货架管理中启用货位。");
                return;
            }
            int l = 58, r = w - 18, t = 64, b = h - 54;
            grid(g, l, r, t, b, 25, "%");
            int offset = page * perPage, n = Math.min(zones.size() - offset, perPage);
            double stride = (double) (r - l) / n;
            int bar = Math.min(34, (int) Math.round(stride * .48));
            for (int i = 0; i < n; i++) {
                Zone z = zones.get(offset + i);
                int x = l + (int) Math.round((i + .5) * stride);
                int height = (int) Math.round((b - t) * z.ratio());
                String percent = String.format(Locale.ROOT, "%.1f%%", z.ratio() * 100);
                int start = l + (int) Math.round(i * stride);
                int end = l + (int) Math.round((i + 1) * stride);
                hit(new Rectangle(start, 44, end - start, h - 44),
                        z.name + "  " + percent, "货区 " + z.name + "，占用 " + z.occupied +
                                " / 启用 " + z.capacity + "，利用率 " + percent);
                if (selected == i) {
                    g.setColor(ICE);
                    g.fillRect(start + 2, b + 1, end - start - 4, 48);
                }
                int barH = Math.max(height, 3);
                Color barColor = (selected == i || z.ratio() >= 0.75) ? CRIMSON : CSAI_NAVY;
                if (z.occupied > 0) {
                    g.setColor(barColor);
                    g.fillRect(x - bar / 2, b - barH, bar, barH);
                    g.setColor(Color.BLACK);
                    g.drawRect(x - bar / 2, b - barH, bar, barH);
                }
                g.setFont(NUMBER);
                if (z.occupied > 0 && barH >= 24 && g.getFontMetrics().stringWidth(percent) <= bar - 4) {
                    g.setColor(WHITE);
                    center(g, percent, x, b - barH + 17);
                } else {
                    int labelWidth = g.getFontMetrics().stringWidth(percent) + 6;
                    g.setColor(WHITE);
                    g.fillRect(x - labelWidth / 2, Math.max(t + 2, b - height - 21), labelWidth, 18);
                    g.setColor(INK);
                    center(g, percent, x, Math.max(t + 15, b - height - 7));
                }
                g.setColor(INK);
                g.setFont(font(13, true));
                center(g, shortCode(g, z.name, (int) stride - 5), x, b + 20);
                g.setColor(INK);
                g.setFont(AXIS);
                center(g, fit(g, z.count(), (int) stride - 5), x, b + 39);
            }
        }
    }
}
