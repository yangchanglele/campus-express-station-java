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
import java.util.Locale;
import java.util.function.BiPredicate;
import java.util.function.Consumer;
import static station.StationStyle.*;

/** 表格保留领域对象，所有操作从视图行映射回模型行，排序后也能定位原记录。 */
final class StationTable<T> extends JPanel {
    private final ArrayList<T> objects = new ArrayList<>();
    private final ArrayList<String> matches = new ArrayList<>();
    private final JTextField search = new JTextField();
    private final JComboBox<String> filters = new JComboBox<>();
    private final JLabel instructions=text("双击或按回车查看详情，点击列名排序",12,false,DIM);
    private final ArrayList<JButton> recordActions=new ArrayList<>();
    private final JLabel total = text("", 12, false, DIM);
    private final JPanel actions = panel(new FlowLayout(FlowLayout.TRAILING,5,0));
    private final JTable table;
    private final DefaultTableModel model;
    private final TableRowSorter<DefaultTableModel> sorter;
    private final int status;
    private Consumer<T> onDetail;
    private BiPredicate<T, String> customFilter;
    private final JLabel blank = text("暂无记录", 15, false, DIM);
    private final JLabel help = text("",13,false,DIM);
    private String emptyMessage="暂无记录";
    private final JPanel region = panel(new CardLayout());

    StationTable(String hint, String[] labels, int[] widths, int status, String... options) {
        super(new BorderLayout(0,10));
        this.status = status;
        setOpaque(false);
        JPanel strip = panel(new BorderLayout(4,0));
        JPanel find=panel(new BorderLayout(6,0));
        search.getAccessibleContext().setAccessibleName(hint);
        search.setToolTipText(hint+"   Ctrl+F");
        filters.getAccessibleContext().setAccessibleName("按状态筛选");
        search.getAccessibleContext().setAccessibleDescription("输入关键词即时筛选，按 Ctrl+F 聚焦此处");
        search.putClientProperty("JTextField.placeholderText", hint);
        search.putClientProperty("JTextField.leadingIcon", icon("search",DIM,16));
        search.putClientProperty("JTextField.showClearButton",true);
        search.setPreferredSize(new Dimension(250,36));
        find.add(search);
        for (String s : options) filters.addItem(s);
        if(options.length>0) {
            filters.setPreferredSize(new Dimension(filters.getPreferredSize().width + 8, 36));
            find.add(filters,BorderLayout.EAST);
        }
        strip.add(find,BorderLayout.WEST);
        strip.add(actions,BorderLayout.EAST);
        add(strip,BorderLayout.NORTH);

        JPanel wrap=new JPanel(new BorderLayout());
        wrap.setBackground(WHITE);
        wrap.setBorder(BorderFactory.createLineBorder(EDGE,1));
        model = new DefaultTableModel(labels,0) {
            @Override public boolean isCellEditable(int r, int c) { return false; }
        };
        table = new JTable(model) {
            @Override public void doLayout() {
                // 依据可见区调整行高，避免首次显示时只露出最后一行的一半。
                if(getParent() instanceof JViewport viewport && viewport.getHeight()>=120) {
                    int height=viewport.getHeight();
                    int rows=Math.max(1,Math.round(height/39f));
                    int best=height/rows;
                    if(getRowHeight()!=best) setRowHeight(best);
                }
                super.doLayout();
            }
        };
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        table.setRowHeight(39);
        table.setShowHorizontalLines(true);
        table.setShowVerticalLines(false);
        table.setIntercellSpacing(new Dimension(0, 1));
        table.setGridColor(RULE);
        table.setFont(font(13,false));
        table.setBackground(WHITE);
        table.setForeground(INK);
        table.setAutoResizeMode(JTable.AUTO_RESIZE_ALL_COLUMNS);
        table.setFillsViewportHeight(true);
        table.getTableHeader().setReorderingAllowed(false);
        table.getTableHeader().setPreferredSize(new Dimension(100,36));
        table.getTableHeader().setDefaultRenderer(new Heading());
        table.getTableHeader().setToolTipText("点击列名按升序或降序排列");
        table.getTableHeader().setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        sorter = new TableRowSorter<>(model);
        table.setRowSorter(sorter);
        for(int c=0; c<labels.length; c++) {
            TableColumn column = table.getColumnModel().getColumn(c);
            column.setPreferredWidth(widths[c]);
            column.setMinWidth(switch(labels[c]){
                case "入库时间", "免费截止" -> 92;
                case "状态", "费用" -> 71;
                case "运单号" -> 102;
                case "取件码" -> 68;
                case "操作时间", "发送时间" -> 156;
                default -> Math.min(124,Math.max(55,widths[c]*2/3));
            });
            if (labels[c].contains("费用") || labels[c].contains("单价") || labels[c].contains("时长")) {
                sorter.setComparator(c, (a,b) -> Double.compare(number(a),number(b)));
            }
        }
        table.setDefaultRenderer(Object.class,new Cell());
        JScrollPane scroll = new JScrollPane(table);
        scroll.setBorder(BorderFactory.createEmptyBorder()); scroll.getViewport().setBackground(WHITE);
        scroll.setColumnHeaderView(table.getTableHeader());
        scroll.getColumnHeader().setBackground(HEAD);
        JPanel empty=panel(new GridLayout(2,1,0,7));
        blank.setForeground(INK);
        blank.setHorizontalAlignment(SwingConstants.CENTER);
        help.setHorizontalAlignment(SwingConstants.CENTER);
        empty.add(blank); empty.add(help);
        JPanel center=panel(new GridBagLayout()); center.add(empty);
        region.add(scroll,"table"); region.add(center,"empty");
        wrap.add(region);
        JPanel bottom = new JPanel(new BorderLayout());
        bottom.setBackground(HEAD);
        bottom.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(1,0,0,0,EDGE),gap(7,10,7,10)));
        bottom.add(total,BorderLayout.WEST);
        bottom.add(instructions,BorderLayout.EAST);
        wrap.add(bottom,BorderLayout.SOUTH);
        add(wrap);

        table.getSelectionModel().addListSelectionListener(e -> {
            boolean hasSel = table.getSelectedRow() >= 0;
            for (JButton b : recordActions) b.setEnabled(hasSel);
        });
        table.addMouseListener(new MouseAdapter() {
            @Override public void mouseClicked(MouseEvent e) {
                if (e.getClickCount()==2 && SwingUtilities.isLeftMouseButton(e) && table.rowAtPoint(e.getPoint())>=0) detail();
            }
        });
        table.registerKeyboardAction(e -> detail(), KeyStroke.getKeyStroke("ENTER"), WHEN_FOCUSED);
        filters.addActionListener(e -> filter());
        search.getDocument().addDocumentListener(new DocumentListener() {
            public void insertUpdate(DocumentEvent e) { filter(); }
            public void removeUpdate(DocumentEvent e) { filter(); }
            public void changedUpdate(DocumentEvent e) { filter(); }
        });
    }
    void describe(String title,String emptyText) {
        emptyMessage=emptyText;
        table.getAccessibleContext().setAccessibleName(title);
        table.getAccessibleContext().setAccessibleDescription("上下键选行，回车打开详情");
        filter();
    }
    private static double number(Object value) {
        String cleaned = value.toString().replaceAll("[^0-9.]","");
        return cleaned.isEmpty() ? 0 : Double.parseDouble(cleaned);
    }
    void record(T object, String extra, String... cells) {
        objects.add(object);
        matches.add((String.join(" ", cells)+" "+extra).toLowerCase(Locale.ROOT));
        model.addRow(cells);
    }
    void action(String title, String glyph, boolean primary, Runnable run) {
        addAction(title,glyph,primary,true,run);
    }
    void addAction(String title,String glyph,boolean primary,boolean requiresRecord,Runnable run) {
        JButton b=button(title,glyph,primary,run);
        if(requiresRecord) {
            recordActions.add(b);
            b.setEnabled(table.getSelectedRow()>=0);
        }
        b.setMargin(new Insets(4,10,4,10));
        b.setPreferredSize(new Dimension(b.getPreferredSize().width + 10,36));
        actions.add(b);
    }
    void selected(Consumer<T> run) {
        int i = table.getSelectedRow();
        if (i < 0) { JOptionPane.showMessageDialog(this,"请先选择一条记录。","选择记录",JOptionPane.INFORMATION_MESSAGE); return; }
        run.accept(objects.get(table.convertRowIndexToModel(i)));
    }
    void details(Consumer<T> callback) { onDetail = callback; filter(); }
    void filterRule(BiPredicate<T, String> rule) { customFilter = rule; filter(); }
    private void detail() { if (onDetail != null) selected(onDetail); }
    void focusSearch() { search.requestFocusInWindow(); search.selectAll(); }

    /** 将当前筛选与排序后的可见表格行写出为 RFC-4180 CSV 字符流。 */
    int writeCsv(Writer out) throws IOException {
        int cols = table.getColumnCount(), rows = table.getRowCount();
        for (int c = 0; c < cols; c++) {
            if (c > 0) out.write(',');
            out.write(csvCell(table.getColumnName(c)));
        }
        out.write("\r\n");
        for (int r = 0; r < rows; r++) {
            for (int c = 0; c < cols; c++) {
                if (c > 0) out.write(',');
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
            public boolean include(Entry<? extends DefaultTableModel,? extends Integer> e) {
                boolean stateMatch = filters.getSelectedIndex() <= 0 || (customFilter != null
                        ? customFilter.test(objects.get(e.getIdentifier()), String.valueOf(filters.getSelectedItem()))
                        : filters.getSelectedItem().equals(e.getStringValue(status)));
                return stateMatch && matches.get(e.getIdentifier()).contains(q);
            }
        });
        int n = table.getRowCount();
        instructions.setVisible(n>0);
        boolean hasSel = table.getSelectedRow() >= 0;
        for(JButton b:recordActions) b.setEnabled(hasSel);
        total.setText(n==objects.size() ? "共 "+n+" 条记录" : "已筛选 "+n+" 条，共 "+objects.size()+" 条");
        blank.setText(objects.isEmpty() ? "暂无记录" : "没有匹配的记录");
        help.setText(objects.isEmpty() ? emptyMessage : filters.getSelectedIndex()>0
                ? "可选择首项取消状态筛选，或更换搜索内容。" : "请更换关键词，或清空搜索框查看全部记录。");
        ((CardLayout)region.getLayout()).show(region,n>0 ? "table":"empty");
    }
    private static Color tone(String state) {
        return switch(state) {
            case "已超时", "已停用" -> RED;
            case "即将超时", "已委托" -> AMBER;
            case "已出库", "空闲" -> DIM;
            default -> INK;
        };
    }
    private static Color exceptionFill(String state) {
        return switch(state) {
            case "已超时", "已停用" -> PILL_RED;
            case "即将超时" -> PILL_AMBER;
            default -> null;
        };
    }
    private static Color statusDot(String state) {
        return switch(state) {
            case "待取件", "使用中", "已启用" -> CSAI_NAVY;
            case "已委托" -> AMBER;
            default -> null;
        };
    }
    private static boolean amount(String label) {
        return label.contains("费用") || label.contains("单价") || label.contains("时长");
    }
    private static final class Heading extends DefaultTableCellRenderer {
        @Override public Component getTableCellRendererComponent(JTable t,Object value,boolean selected,boolean focus,int row,int col) {
            super.getTableCellRendererComponent(t,value,selected,focus,row,col);
            String colName = t.getColumnName(col);
            setForeground(INK); setFont(font(13,true));
            setBackground(WHITE);
            boolean rightAlign = amount(colName);
            setBorder(BorderFactory.createCompoundBorder(
                    BorderFactory.createMatteBorder(0,0,2,0,Color.BLACK),gap(0,8,0,rightAlign ? 18 : 8)));
            setHorizontalAlignment(rightAlign ? RIGHT : LEFT);
            setToolTipText("费用".equals(colName) ? "在库包裹显示按刷新时间估算的费用，已出库包裹显示实收金额" : "点击列名按升序或降序排列");
            setIcon(null);
            var order=t.getRowSorter().getSortKeys();
            if(!order.isEmpty() && order.get(0).getColumn()==t.convertColumnIndexToModel(col)) {
                setIcon(UIManager.getIcon(order.get(0).getSortOrder()==SortOrder.ASCENDING
                        ? "Table.ascendingSortIcon" : "Table.descendingSortIcon"));
                setForeground(CRIMSON);
            }
            return this;
        }
    }
    private final class Cell extends DefaultTableCellRenderer {
        private Color tagFill, tagBorder, dotColor, rowBg;
        Cell() { putClientProperty("html.disable", Boolean.TRUE); }
        @Override public Component getTableCellRendererComponent(JTable t,Object value,boolean sel,boolean focus,int row,int col) {
            super.getTableCellRendererComponent(t,value,sel,false,row,col);
            String title=t.getColumnName(col);
            String raw=value==null ? "" : value.toString();
            String rowState = (status >= 0 && status < t.getColumnCount()) ? String.valueOf(t.getValueAt(row, status)) : "";
            rowBg = sel ? ICE : "已超时".equals(rowState) ? ROW_OVERDUE : "即将超时".equals(rowState) ? ROW_WARN : WHITE;
            boolean isStatus = col==status && !raw.isEmpty();
            boolean isLiveCode = "取件码".equals(title) && !raw.isEmpty() && !"已失效".equals(raw) && !"—".equals(raw);
            tagFill = isLiveCode ? MARKER : (isStatus && !sel) ? exceptionFill(raw) : null;
            tagBorder = isLiveCode ? Color.BLACK : ("已超时".equals(raw) || "已停用".equals(raw)) ? CRIMSON : "即将超时".equals(raw) ? AMBER : null;
            dotColor = isStatus ? statusDot(raw) : null;
            boolean customPaint = tagFill != null || dotColor != null;
            setOpaque(!customPaint);
            boolean rightAlign = amount(title);
            int padLeft = tagFill != null ? 10 : (dotColor != null ? 18 : 8);
            int padRight = rightAlign ? 18 : 8;
            setBorder(focus ? BorderFactory.createCompoundBorder(BorderFactory.createLineBorder(CRIMSON,1),
                    gap(0,padLeft-1,0,padRight-1)) : gap(0,padLeft,0,padRight));
            setToolTipText(raw);
            if(("入库时间".equals(title) || "免费截止".equals(title)) && raw.length()==19)
                setText(raw.substring(5,16));
            boolean strong=col==0 || tagFill!=null || isLiveCode;
            boolean numeric=switch(title) {
                case "运单号", "取件码", "学号", "费用", "货位", "联系电话", "发送时间", "操作时间", "入库时间", "免费截止" -> true;
                default -> false;
            };
            int size=t.getWidth()<800 ? 12 : 13;
            setHorizontalAlignment(amount(title) ? RIGHT : LEFT);
            setFont(numeric && digits(size,strong).canDisplayUpTo(raw)==-1 ? digits(size,strong) : font(size,strong));
            setBackground(rowBg);
            setForeground(isLiveCode ? INK : isStatus ? tone(raw) : "—".equals(raw) || "已失效".equals(raw) ? DIM : INK);
            return this;
        }
        @Override protected void paintComponent(Graphics g) {
            if (tagFill != null || dotColor != null) {
                g.setColor(rowBg);
                g.fillRect(0, 0, getWidth(), getHeight());
                Graphics2D d = smooth(g);
                if (tagFill != null) {
                    int pw = Math.min(getWidth() - 8, getFontMetrics(getFont()).stringWidth(getText()) + 12);
                    int ph = 22, py = (getHeight() - ph) / 2;
                    d.setColor(tagFill);
                    d.fillRect(5, py, pw, ph);
                    if (tagBorder != null) {
                        d.setColor(tagBorder);
                        d.drawRect(5, py, pw, ph);
                    }
                } else if (dotColor != null) {
                    d.setColor(dotColor);
                    d.fillRect(7, (getHeight() - 6) / 2, 6, 6);
                }
                d.dispose();
            }
            super.paintComponent(g);
        }
    }
}
