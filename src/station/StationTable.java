package station;

import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.DefaultTableModel;
import javax.swing.table.TableColumn;
import javax.swing.table.TableRowSorter;
import java.awt.*;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.BiPredicate;
import java.util.function.Consumer;
import java.util.function.Function;
import static station.StationStyle.*;

/**
 * 泛型数据表格组件（支持模糊检索、列排序、行内滞留进度条、快捷按钮与 RFC-4180 CSV 导出）。
 * 保留领域对象映射，排序与模糊筛选后仍精准定位原记录。
 */
final class StationTable<T> extends JPanel {
    record RetentionSpec(boolean waiting, double ratio, Color barColor, Color textColor, String label,
                         boolean delegated, String badgeText, Color badgeBg, Color badgeFg) {
        RetentionSpec(boolean waiting, double ratio, Color barColor, Color textColor, String label, boolean delegated) {
            this(waiting, ratio, barColor, textColor, label, delegated, delegated ? "已委托" : "", ICE, INK);
        }
    }
    record RowAction(String label, boolean primary, Runnable run) {}

    private final ArrayList<T> objects = new ArrayList<>();
    private final ArrayList<String> matches = new ArrayList<>();
    private final JTextField search = new JTextField();
    private final JComboBox<String> filters = new JComboBox<>();
    private final JLabel instructions = text("双击或按回车查看详情，点击列名排序", 12f, true, INK);
    private final ArrayList<JButton> recordActions = new ArrayList<>();
    private final JLabel total = text("", 12f, true, INK);
    private final JPanel actions = panel(new FlowLayout(FlowLayout.TRAILING, 8, 0));
    private final JTable table;
    private final DefaultTableModel model;
    private final TableRowSorter<DefaultTableModel> sorter;
    private final int status;
    private Consumer<T> onDetail;
    private BiPredicate<T, String> customFilter;
    private Function<T, Color> rowTintRule;
    private int retentionCol = -1;
    private Function<T, RetentionSpec> retentionRule;
    private int actionCol = -1;
    private Function<T, List<RowAction>> rowActionRule;
    private int hoverRow = -1, hoverBtnIdx = -1;
    private String syncStamp = "";
    private final JLabel blank = text("暂无记录", 15.5f, true, INK);
    private final JLabel help = text("", 13f, false, INK);
    private String emptyMessage = "暂无记录";
    private final JPanel region = panel(new CardLayout());

    StationTable(String hint, String[] labels, int[] widths, int status, String... options) {
        super(new BorderLayout(0, 10));
        this.status = status;
        setOpaque(false);

        // 工具栏（左：黑框检索 + 状态筛选；右：黑框操作 + 郑大绛红主按钮）
        JPanel strip = panel(new BorderLayout(10, 0));
        JPanel find = panel(new FlowLayout(FlowLayout.LEADING, 9, 0));
        search.getAccessibleContext().setAccessibleName(hint);
        search.setToolTipText(hint + "   Ctrl+F");
        search.getAccessibleContext().setAccessibleDescription("输入关键词即时筛选，按 Ctrl+F 聚焦此处");
        search.putClientProperty("JTextField.placeholderText", hint);
        search.putClientProperty("JTextField.leadingIcon", icon("search", INK, 15));
        search.putClientProperty("JTextField.showClearButton", true);
        search.setFont(font(13.5f, false));
        search.setForeground(INK);
        search.setBackground(WHITE);
        search.putClientProperty("FlatLaf.style", java.util.Map.of(
                "arc", 0, "borderWidth", 1.25f, "borderColor", Color.BLACK, "focusedBorderColor", CRIMSON));
        search.setPreferredSize(new Dimension(280, 34));
        find.add(search);

        filters.getAccessibleContext().setAccessibleName("按状态筛选");
        filters.setFont(font(13.5f, true));
        filters.setForeground(INK);
        filters.setBackground(WHITE);
        filters.putClientProperty("FlatLaf.style", java.util.Map.of(
                "arc", 0, "borderWidth", 1.25f, "borderColor", Color.BLACK, "focusedBorderColor", CRIMSON));
        for (String s : options) filters.addItem(s);
        if (options.length > 0) {
            filters.setPreferredSize(new Dimension(Math.max(128, filters.getPreferredSize().width + 14), 34));
            find.add(filters);
        }
        strip.add(find, BorderLayout.WEST);
        strip.add(actions, BorderLayout.EAST);
        add(strip, BorderLayout.NORTH);

        // 上下粗边框表格容器
        JPanel wrap = new JPanel(new BorderLayout());
        wrap.setBackground(WHITE);
        wrap.setBorder(BorderFactory.createMatteBorder(2, 0, 2, 0, Color.BLACK));

        model = new DefaultTableModel(labels, 0) {
            @Override public boolean isCellEditable(int r, int c) { return false; }
        };
        table = new JTable(model) {
            @Override public void doLayout() {
                if (getParent() instanceof JViewport viewport && viewport.getHeight() >= 120) {
                    int height = viewport.getHeight();
                    int rows = Math.max(1, Math.round(height / 40f));
                    int best = Math.max(36, Math.min(44, height / rows));
                    if (getRowHeight() != best) setRowHeight(best);
                }
                super.doLayout();
            }
        };
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        table.setRowHeight(40);
        table.setShowHorizontalLines(true);
        table.setShowVerticalLines(false);
        table.setIntercellSpacing(new Dimension(0, 1));
        table.setGridColor(RULE);
        table.setFont(font(13.5f, false));
        table.setBackground(WHITE);
        table.setForeground(INK);
        table.setAutoResizeMode(JTable.AUTO_RESIZE_ALL_COLUMNS);
        table.setFillsViewportHeight(true);
        table.getTableHeader().setReorderingAllowed(false);
        table.getTableHeader().setPreferredSize(new Dimension(100, 38));
        table.getTableHeader().setDefaultRenderer(new Heading());
        table.getTableHeader().setToolTipText("点击列名按升序或降序排列");
        table.getTableHeader().setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        sorter = new TableRowSorter<>(model);
        table.setRowSorter(sorter);
        for (int c = 0; c < labels.length; c++) {
            TableColumn column = table.getColumnModel().getColumn(c);
            column.setPreferredWidth(widths[c]);
            column.setMinWidth(switch (labels[c]) {
                case "入库时间", "免费截止" -> 92;
                case "类型" -> 62;
                case "货位" -> 56;
                case "滞留进度" -> 164;
                case "快捷操作", "操作" -> Math.min(296, Math.max(150, widths[c]));
                case "状态", "费用", "应收费用", "金额", "核定运费" -> 74;
                case "运单号" -> 100;
                case "取件码" -> 76;
                case "操作时间", "发送时间" -> 152;
                case "创建时间", "发布时间" -> 98;
                default -> Math.min(120, Math.max(54, widths[c] * 2 / 3));
            });
            if (labels[c].contains("费用") || labels[c].contains("单价") || labels[c].contains("时长") || labels[c].contains("金额") || labels[c].contains("运费")) {
                sorter.setComparator(c, (a, b) -> Double.compare(number(a), number(b)));
            }
            if ("快捷操作".equals(labels[c]) || "操作".equals(labels[c])) {
                sorter.setSortable(c, false);
            }
        }
        table.setDefaultRenderer(Object.class, new Cell());

        JScrollPane scroll = new JScrollPane(table);
        scroll.setBorder(BorderFactory.createEmptyBorder());
        scroll.getViewport().setBackground(WHITE);
        scroll.setColumnHeaderView(table.getTableHeader());
        scroll.getColumnHeader().setBackground(WHITE);
        JPanel corner = new JPanel();
        corner.setBackground(WHITE);
        corner.setBorder(BorderFactory.createMatteBorder(0, 0, 1, 0, Color.BLACK));
        scroll.setCorner(JScrollPane.UPPER_RIGHT_CORNER, corner);

        JPanel empty = panel(new GridLayout(2, 1, 0, 7));
        blank.setForeground(INK);
        blank.setHorizontalAlignment(SwingConstants.CENTER);
        help.setHorizontalAlignment(SwingConstants.CENTER);
        empty.add(blank); empty.add(help);
        JPanel center = panel(new GridBagLayout()); center.add(empty);
        region.add(scroll, "table"); region.add(center, "empty");
        wrap.add(region);

        JPanel bottom = new JPanel(new BorderLayout());
        bottom.setBackground(WHITE);
        bottom.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(1, 0, 0, 0, RULE), gap(6, 10, 6, 10)));
        bottom.add(total, BorderLayout.WEST);
        bottom.add(instructions, BorderLayout.EAST);
        wrap.add(bottom, BorderLayout.SOUTH);
        add(wrap);

        table.getSelectionModel().addListSelectionListener(e -> {
            boolean hasSel = table.getSelectedRow() >= 0;
            for (JButton b : recordActions) b.setEnabled(hasSel);
        });

        MouseAdapter mouse = new MouseAdapter() {
            @Override public void mouseClicked(MouseEvent e) {
                if (!SwingUtilities.isLeftMouseButton(e)) return;
                int row = table.rowAtPoint(e.getPoint());
                int col = table.columnAtPoint(e.getPoint());
                if (row < 0) return;
                if (actionCol >= 0 && col == actionCol) {
                    int btnIdx = hitRowActionButton(row, e.getPoint());
                    if (btnIdx >= 0) {
                        table.setRowSelectionInterval(row, row);
                        T item = itemAtViewRow(row);
                        List<RowAction> list = rowActionRule.apply(item);
                        if (btnIdx < list.size()) list.get(btnIdx).run().run();
                        return;
                    }
                }
                if (e.getClickCount() == 2) detail();
            }

            @Override public void mouseMoved(MouseEvent e) {
                if (actionCol < 0) return;
                int row = table.rowAtPoint(e.getPoint());
                int col = table.columnAtPoint(e.getPoint());
                int btnIdx = (row >= 0 && col == actionCol) ? hitRowActionButton(row, e.getPoint()) : -1;
                if (row != hoverRow || btnIdx != hoverBtnIdx) {
                    hoverRow = row;
                    hoverBtnIdx = btnIdx;
                    table.setCursor(btnIdx >= 0 ? Cursor.getPredefinedCursor(Cursor.HAND_CURSOR) : Cursor.getDefaultCursor());
                    table.repaint();
                }
            }

            @Override public void mouseExited(MouseEvent e) {
                if (hoverRow >= 0 || hoverBtnIdx >= 0) {
                    hoverRow = -1; hoverBtnIdx = -1;
                    table.setCursor(Cursor.getDefaultCursor());
                    table.repaint();
                }
            }
        };
        table.addMouseListener(mouse);
        table.addMouseMotionListener(mouse);

        table.registerKeyboardAction(e -> detail(), KeyStroke.getKeyStroke("ENTER"), WHEN_FOCUSED);
        filters.addActionListener(e -> filter());
        search.getDocument().addDocumentListener(new DocumentListener() {
            public void insertUpdate(DocumentEvent e) { filter(); }
            public void removeUpdate(DocumentEvent e) { filter(); }
            public void changedUpdate(DocumentEvent e) { filter(); }
        });
    }

    private T itemAtViewRow(int viewRow) {
        return objects.get(table.convertRowIndexToModel(viewRow));
    }

    private Rectangle[] layoutActionButtons(Rectangle cellRect, List<RowAction> acts, FontMetrics fm) {
        Rectangle[] rects = new Rectangle[acts.size()];
        int x = cellRect.x + cellRect.width - 8;
        int bh = 25;
        int by = cellRect.y + (cellRect.height - bh) / 2;
        for (int i = acts.size() - 1; i >= 0; i--) {
            int bw = fm.stringWidth(acts.get(i).label()) + 18;
            x -= bw;
            rects[i] = new Rectangle(x, by, bw, bh);
            x -= 5;
        }
        return rects;
    }

    private int hitRowActionButton(int viewRow, Point pt) {
        if (rowActionRule == null || actionCol < 0 || viewRow < 0) return -1;
        List<RowAction> acts = rowActionRule.apply(itemAtViewRow(viewRow));
        if (acts == null || acts.isEmpty()) return -1;
        Rectangle cellRect = table.getCellRect(viewRow, actionCol, false);
        Rectangle[] rects = layoutActionButtons(cellRect, acts, table.getFontMetrics(font(12f, true)));
        for (int i = 0; i < rects.length; i++) {
            if (rects[i].contains(pt)) return i;
        }
        return -1;
    }

    /** 供自动化回归测试触发当前选中行的行内快捷操作按钮。 */
    boolean triggerRowAction(String label) {
        if (rowActionRule == null) return false;
        int row = table.getSelectedRow();
        if (row < 0) return false;
        List<RowAction> acts = rowActionRule.apply(itemAtViewRow(row));
        for (RowAction act : acts) {
            if (label.equals(act.label()) || (label.equals("委托代取") && ("改派".equals(act.label()) || "改派代取".equals(act.label())))) {
                act.run().run();
                return true;
            }
        }
        return false;
    }

    void syncStamp(String stamp) {
        this.syncStamp = stamp == null ? "" : stamp;
        filter();
    }

    void rowTint(Function<T, Color> rule) {
        this.rowTintRule = rule;
    }

    void retentionCell(int col, Function<T, RetentionSpec> rule) {
        this.retentionCol = col;
        this.retentionRule = rule;
    }

    void rowActions(int col, Function<T, List<RowAction>> rule) {
        this.actionCol = col;
        this.rowActionRule = rule;
        if (col >= 0 && col < table.getColumnCount()) {
            sorter.setSortable(col, false);
        }
    }

    void setQueryText(String query) {
        search.setText(query == null ? "" : query);
    }

    void describe(String title, String emptyText) {
        emptyMessage = emptyText;
        table.getAccessibleContext().setAccessibleName(title);
        table.getAccessibleContext().setAccessibleDescription("上下键选行，回车打开详情");
        filter();
    }

    private static double number(Object value) {
        String cleaned = value.toString().replaceAll("[^0-9.]", "");
        return cleaned.isEmpty() ? 0 : Double.parseDouble(cleaned);
    }

    void record(T object, String extra, String... cells) {
        objects.add(object);
        matches.add((String.join(" ", cells) + " " + extra).toLowerCase(Locale.ROOT));
        model.addRow(cells);
    }

    void action(String title, String glyph, boolean primary, Runnable run) {
        addAction(title, glyph, primary, true, run);
    }

    void addAction(String title, String glyph, boolean primary, boolean requiresRecord, Runnable run) {
        JButton b = button(title, glyph, primary, run);
        if (requiresRecord) {
            recordActions.add(b);
            b.setEnabled(table.getSelectedRow() >= 0);
        }
        if (!primary) {
            b.setMargin(new Insets(4, 12, 4, 12));
            b.setPreferredSize(new Dimension(b.getPreferredSize().width + 6, 34));
        }
        actions.add(b);
    }

    void selected(Consumer<T> run) {
        int i = table.getSelectedRow();
        if (i < 0) { JOptionPane.showMessageDialog(this, "请先选择一条记录。", "选择记录", JOptionPane.INFORMATION_MESSAGE); return; }
        run.accept(objects.get(table.convertRowIndexToModel(i)));
    }

    void details(Consumer<T> callback) { onDetail = callback; filter(); }
    void filterRule(BiPredicate<T, String> rule) { customFilter = rule; filter(); }
    private void detail() { if (onDetail != null) selected(onDetail); }
    void focusSearch() { search.requestFocusInWindow(); search.selectAll(); }

    /** 将当前筛选与排序后的可见表格行写出为 RFC-4180 CSV 字符流（自动跳过“快捷操作”列）。 */
    int writeCsv(Writer out) throws IOException {
        int cols = table.getColumnCount(), rows = table.getRowCount();
        boolean firstCol = true;
        for (int c = 0; c < cols; c++) {
            if (c == actionCol) continue;
            if (!firstCol) out.write(',');
            firstCol = false;
            out.write(csvCell(table.getColumnName(c)));
        }
        out.write("\r\n");
        for (int r = 0; r < rows; r++) {
            firstCol = true;
            for (int c = 0; c < cols; c++) {
                if (c == actionCol) continue;
                if (!firstCol) out.write(',');
                firstCol = false;
                Object val = table.getValueAt(r, c);
                out.write(csvCell(val == null ? "" : val.toString()));
            }
            out.write("\r\n");
        }
        out.flush();
        return rows;
    }

    /** 使用带 UTF-8 BOM 的缓冲字符流导出 CSV 文件，便于电子表格直接打开中文列。 */
    int exportCsv(Path target) throws IOException {
        try (BufferedWriter out = Files.newBufferedWriter(target, StandardCharsets.UTF_8)) {
            out.write('\uFEFF');
            return writeCsv(out);
        }
    }

    private static String csvCell(String text) {
        if (text.indexOf(',') < 0 && text.indexOf('"') < 0 && text.indexOf('\n') < 0 && text.indexOf('\r') < 0)
            return text;
        return "\"" + text.replace("\"", "\"\"") + "\"";
    }

    void remember(StationTable<?> old) {
        if (old == null) return;
        search.setText(old.search.getText());
        if (old.filters.getSelectedIndex() < filters.getItemCount()) filters.setSelectedIndex(old.filters.getSelectedIndex());
        sorter.setSortKeys(old.sorter.getSortKeys());
    }

    private void filter() {
        String q = search.getText().strip().toLowerCase(Locale.ROOT);
        sorter.setRowFilter(new RowFilter<>() {
            public boolean include(Entry<? extends DefaultTableModel, ? extends Integer> e) {
                boolean stateMatch = filters.getSelectedIndex() <= 0 || (customFilter != null
                        ? customFilter.test(objects.get(e.getIdentifier()), String.valueOf(filters.getSelectedItem()))
                        : filters.getSelectedItem().equals(e.getStringValue(status)));
                return stateMatch && matches.get(e.getIdentifier()).contains(q);
            }
        });
        int n = table.getRowCount();
        instructions.setVisible(n > 0);
        boolean hasSel = table.getSelectedRow() >= 0;
        for (JButton b : recordActions) b.setEnabled(hasSel);
        String base = n == objects.size() ? "共 " + n + " 条记录" : "已筛选 " + n + " 条，共 " + objects.size() + " 条";
        total.setText(syncStamp.isEmpty() ? base : base + " · 同步于 " + syncStamp);
        blank.setText(objects.isEmpty() ? "暂无记录" : "没有匹配的记录");
        help.setText(objects.isEmpty() ? emptyMessage : filters.getSelectedIndex() > 0
                ? "可选择首项取消状态筛选，或更换搜索内容。" : "请更换关键词，或清空搜索框查看全部记录。");
        ((CardLayout) region.getLayout()).show(region, n > 0 ? "table" : "empty");
    }

    private static boolean amount(String label) {
        return label.contains("费用") || label.contains("单价") || label.contains("时长");
    }

    private static boolean isNumericColumn(String title) {
        return switch (title) {
            case "运单号", "取件码", "学号", "费用", "应收费用", "货位", "货位编号", "联系电话",
                 "发送时间", "操作时间", "入库时间", "免费截止" -> true;
            default -> false;
        };
    }

    private static final class Heading extends DefaultTableCellRenderer {
        @Override public Component getTableCellRendererComponent(JTable t, Object value, boolean selected, boolean focus, int row, int col) {
            super.getTableCellRendererComponent(t, value, selected, focus, row, col);
            String colName = t.getColumnName(col);
            setForeground(INK);
            setFont(font(13.5f, true));
            setBackground(WHITE);
            boolean rightAlign = amount(colName) || "快捷操作".equals(colName);
            setBorder(BorderFactory.createCompoundBorder(
                    BorderFactory.createMatteBorder(0, 0, 1, 0, Color.BLACK),
                    gap(0, 10, 0, rightAlign ? 12 : 10)));
            setHorizontalAlignment(rightAlign ? RIGHT : LEFT);
            setToolTipText(colName.contains("费用")
                    ? "在库包裹显示按刷新时间估算的费用，已出库包裹显示实收金额"
                    : "快捷操作".equals(colName) ? null : "点击列名按升序或降序排列");
            setIcon(null);
            var order = t.getRowSorter().getSortKeys();
            if (!order.isEmpty() && order.get(0).getColumn() == t.convertColumnIndexToModel(col)) {
                setIcon(UIManager.getIcon(order.get(0).getSortOrder() == SortOrder.ASCENDING
                        ? "Table.ascendingSortIcon" : "Table.descendingSortIcon"));
                setForeground(CRIMSON);
            }
            return this;
        }
    }

    private final class Cell extends DefaultTableCellRenderer {
        private Color rowBg = WHITE;
        private Color sealFill, sealFg;
        private boolean liveCode;
        private RetentionSpec retention;
        private List<RowAction> cellActions;
        private int currentRow = -1;

        Cell() { putClientProperty("html.disable", Boolean.TRUE); }

        @Override public Component getTableCellRendererComponent(JTable t, Object value, boolean sel, boolean focus, int row, int col) {
            super.getTableCellRendererComponent(t, value, sel, false, row, col);
            currentRow = row;
            String title = t.getColumnName(col);
            String raw = value == null ? "" : value.toString();
            T item = itemAtViewRow(row);
            String rowState = (status >= 0 && status < t.getColumnCount()) ? String.valueOf(t.getValueAt(row, status)) : "";

            if (sel) rowBg = ROW_SEL;
            else if (rowTintRule != null) rowBg = rowTintRule.apply(item);
            else rowBg = "已超时".equals(rowState) ? ROW_OVERDUE : "即将超时".equals(rowState) ? ROW_WARN : WHITE;

            retention = (col == retentionCol && retentionRule != null) ? retentionRule.apply(item) : null;
            cellActions = (col == actionCol && rowActionRule != null) ? rowActionRule.apply(item) : null;
            liveCode = "取件码".equals(title) && raw.matches("[0-9]{6}");

            sealFill = null; sealFg = INK;
            boolean isStatusSeal = col == status && retention == null && !raw.isEmpty();
            if (isStatusSeal) {
                switch (raw) {
                    case "已超时", "已停用", "已取消", "发送失败", "无手机号跳过" -> { sealFill = SEAL_RED_BG; sealFg = ALERT_RED; }
                    case "即将超时", "已委托", "待验视称重", "已核价·待支付", "待支付/待确认", "待抢单", "仿真收件箱" -> { sealFill = MARKER; sealFg = INK; }
                    case "待取件", "使用中", "已启用", "已支付·待揽收", "已支付入账", "快递员已揽收", "已被抢单接取", "已真发送达" -> { sealFill = ICE; sealFg = INK; }
                    default -> { sealFill = null; sealFg = INK; }
                }
            }

            boolean custom = retention != null || cellActions != null || liveCode || sealFill != null;
            setOpaque(!custom);
            setBackground(rowBg);
            setToolTipText(cellActions != null ? null : raw);

            if (retention != null || cellActions != null) {
                setText("");
                setBorder(gap(0, 0, 0, 0));
                return this;
            }

            boolean rightAlign = amount(title);
            int padLeft = (liveCode || sealFill != null) ? 14 : 10;
            int padRight = rightAlign ? 14 : 10;
            setBorder(gap(0, padLeft, 0, padRight));

            String display = raw;
            if (("入库时间".equals(title) || "免费截止".equals(title) || "创建时间".equals(title) || "发布时间".equals(title)) && raw.length() == 19) {
                display = raw.substring(5, 16);
            }
            setText(display);

            boolean feeAlert = title.contains("费用") && !"¥0.00".equals(raw) && !"—".equals(raw);
            boolean strong = col == 0 || liveCode || isStatusSeal || feeAlert;
            boolean numeric = isNumericColumn(title);
            float sz = t.getWidth() < 840 ? 12.5f : 13.5f;
            setHorizontalAlignment(rightAlign ? RIGHT : LEFT);
            setFont(numeric && digits(sz, strong).canDisplayUpTo(display) == -1 ? digits(sz, strong) : font(sz, strong));
            setForeground(feeAlert ? ALERT_RED : (isStatusSeal ? sealFg : INK));
            return this;
        }

        @Override protected void paintComponent(Graphics graphics) {
            if (retention != null) {
                paintRetention(graphics);
                return;
            }
            if (cellActions != null) {
                paintActions(graphics);
                return;
            }
            if (liveCode || sealFill != null) {
                Graphics2D g = smooth(graphics);
                try {
                    g.setColor(rowBg);
                    g.fillRect(0, 0, getWidth(), getHeight());
                    FontMetrics fm = g.getFontMetrics(getFont());
                    int tw = fm.stringWidth(getText());
                    int bx = 10;
                    int bw = Math.min(getWidth() - 16, tw + 12);
                    int bh = 22;
                    int by = (getHeight() - bh) / 2;
                    g.setColor(liveCode ? MARKER : sealFill);
                    g.fillRect(bx, by, bw, bh);
                    g.setColor(Color.BLACK);
                    g.setStroke(new BasicStroke(1.0f));
                    g.drawRect(bx, by, bw, bh);
                    g.setFont(getFont());
                    g.setColor(liveCode ? INK : sealFg);
                    int baseline = by + (bh + fm.getAscent() - fm.getDescent()) / 2;
                    g.drawString(getText(), bx + 6, baseline);
                } finally {
                    g.dispose();
                }
                return;
            }
            super.paintComponent(graphics);
        }

        private void paintRetention(Graphics graphics) {
            Graphics2D g = smooth(graphics);
            try {
                int w = getWidth(), h = getHeight();
                g.setColor(rowBg);
                g.fillRect(0, 0, w, h);

                if (!retention.waiting()) {
                    Font f = font(13f, true);
                    g.setFont(f);
                    g.setColor(retention.textColor() != null ? retention.textColor() : INK);
                    FontMetrics fm = g.getFontMetrics();
                    int baseY = (h + fm.getAscent() - fm.getDescent()) / 2;
                    g.drawString(retention.label(), 10, baseY);
                    if (retention.badgeText() != null && !retention.badgeText().isEmpty()) {
                        int dx = 10 + fm.stringWidth(retention.label()) + 6;
                        drawInlineBadge(g, dx, w, h, retention.badgeText(), retention.badgeBg(), retention.badgeFg());
                    }
                    return;
                }

                int trackW = table.getWidth() < 920 ? 38 : 68;
                int trackH = 8;
                int tx = 10;
                int ty = (h - trackH) / 2;

                g.setColor(WHITE);
                g.fillRect(tx, ty, trackW, trackH);
                int fillW = Math.max(2, (int) Math.round((trackW - 1) * Math.max(0.03, Math.min(1.0, retention.ratio()))));
                g.setColor(retention.barColor());
                g.fillRect(tx + 1, ty + 1, Math.min(trackW - 1, fillW), trackH - 1);
                g.setColor(Color.BLACK);
                g.setStroke(new BasicStroke(1.0f));
                g.drawRect(tx, ty, trackW, trackH);

                Font lf = font(12.5f, true);
                g.setFont(lf);
                g.setColor(retention.textColor());
                FontMetrics lfm = g.getFontMetrics();
                int lx = tx + trackW + 8;
                int baseY = (h + lfm.getAscent() - lfm.getDescent()) / 2;
                g.drawString(retention.label(), lx, baseY);

                if (retention.badgeText() != null && !retention.badgeText().isEmpty()) {
                    int dx = lx + lfm.stringWidth(retention.label()) + 6;
                    drawInlineBadge(g, dx, w, h, retention.badgeText(), retention.badgeBg(), retention.badgeFg());
                }
            } finally {
                g.dispose();
            }
        }

        private void drawInlineBadge(Graphics2D g, int dx, int cellW, int cellH, String text, Color bg, Color fg) {
            Font df = font(11f, true);
            g.setFont(df);
            FontMetrics dfm = g.getFontMetrics();
            int dw = dfm.stringWidth(text) + 10;
            int dh = 19;
            int dy = (cellH - dh) / 2;
            if (dx + dw < cellW - 4) {
                g.setColor(bg != null ? bg : ICE);
                g.fillRect(dx, dy, dw, dh);
                g.setColor(Color.BLACK);
                g.setStroke(new BasicStroke(1.0f));
                g.drawRect(dx, dy, dw, dh);
                g.setColor(fg != null ? fg : INK);
                g.drawString(text, dx + 5, dy + (dh + dfm.getAscent() - dfm.getDescent()) / 2);
            }
        }

        private void paintActions(Graphics graphics) {
            Graphics2D g = smooth(graphics);
            try {
                int w = getWidth(), h = getHeight();
                g.setColor(rowBg);
                g.fillRect(0, 0, w, h);
                if (cellActions.isEmpty()) return;

                Font bf = font(12f, true);
                g.setFont(bf);
                FontMetrics fm = g.getFontMetrics();
                Rectangle localCell = new Rectangle(0, 0, w, h);
                Rectangle[] rects = layoutActionButtons(localCell, cellActions, fm);
                for (int i = 0; i < cellActions.size(); i++) {
                    RowAction act = cellActions.get(i);
                    Rectangle r = rects[i];
                    boolean isHover = (currentRow == hoverRow && i == hoverBtnIdx);
                    if (act.primary()) {
                        g.setColor(isHover ? CSAI_NAVY_HOVER : CSAI_NAVY);
                    } else {
                        g.setColor(isHover ? ICE : WHITE);
                    }
                    g.fillRect(r.x, r.y, r.width, r.height);
                    g.setColor(Color.BLACK);
                    g.setStroke(new BasicStroke(1.15f));
                    g.drawRect(r.x, r.y, r.width, r.height);

                    g.setColor(act.primary() ? WHITE : INK);
                    int tw = fm.stringWidth(act.label());
                    int tx = r.x + (r.width - tw) / 2;
                    int ty = r.y + (r.height + fm.getAscent() - fm.getDescent()) / 2;
                    g.drawString(act.label(), tx, ty);
                }
            } finally {
                g.dispose();
            }
        }
    }
}
