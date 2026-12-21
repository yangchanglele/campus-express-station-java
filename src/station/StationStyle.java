package station;

import com.formdev.flatlaf.FlatLightLaf;
import javax.swing.*;
import javax.swing.border.EmptyBorder;
import java.awt.*;
import java.awt.geom.Path2D;

/** Swing 桌面工作台配色、字体与线性图标定义。采用纯白机构级工程排印体系（郑大绛红 #880000 + 计智院深海蓝 #0E2F56）。 */
final class StationStyle {
    static final Color WHITE = Color.WHITE, BG = Color.WHITE, INK = Color.BLACK, DIM = color(0x2B2B2B);
    static final Color CRIMSON = color(0x880000), CRIMSON_HOVER = color(0x6B0000);
    static final Color CSAI_NAVY = color(0x0E2F56), CSAI_NAVY_HOVER = color(0x184273);
    static final Color MARKER = color(0xFFF3A1), ICE = color(0xE6F1F8);
    static final Color ROW_OVERDUE = color(0xFFF3F3), ROW_WARN = color(0xFFF9EE);

    static final Color PAPER = color(0xF6F9FC), PALE = color(0xF3F8FC), MINT = ICE;
    static final Color TEAL = CRIMSON, FOREST = CSAI_NAVY, SOFT = color(0xC6E1EC);
    static final Color ACCENT = CSAI_NAVY, NAVY = Color.BLACK, FOCUS = CRIMSON;
    static final Color RED = CRIMSON, BLUE = CSAI_NAVY, AMBER = color(0x9A3400), OCEAN = CSAI_NAVY;
    static final Color PILL_MINT = ICE, PILL_RED = color(0xFFF0F0), PILL_AMBER = color(0xFFF5E8), PILL_GRAY = color(0xF1F4F7), TRACK = color(0xEAEFF5);
    static final Color EDGE = Color.BLACK, RULE = color(0xCBD5E1), OUTLINE = Color.BLACK, ZEBRA = Color.WHITE;
    static final Color RAIL = CSAI_NAVY, HEAD = Color.WHITE, SHADE = new Color(0, 0, 0, 72);

    private static final String FAMILY = pickFont("LXGW WenKai", "Microsoft YaHei UI", "PingFang SC", Font.DIALOG);
    private static final String NUMBERS = pickFont("Times New Roman", "Liberation Serif", "Georgia", Font.SERIF);

    private StationStyle() {}

    private static String pickFont(String... candidates) {
        String[] available = GraphicsEnvironment.getLocalGraphicsEnvironment().getAvailableFontFamilyNames();
        java.util.Set<String> set = new java.util.HashSet<>(java.util.Arrays.asList(available));
        for (String name : candidates) {
            if (set.contains(name)) return name;
        }
        return candidates[candidates.length - 1];
    }

    static void install() {
        FlatLightLaf.setup();
        UIManager.put("defaultFont", font(14, false));
        UIManager.put("Component.arc", 0);
        UIManager.put("Component.focusWidth", 1);
        UIManager.put("Component.focusColor", CRIMSON);
        UIManager.put("Component.focusedBorderColor", CRIMSON);
        UIManager.put("Component.borderColor", Color.BLACK);
        UIManager.put("Button.arc", 0);
        UIManager.put("Button.margin", new Insets(5, 12, 5, 12));
        UIManager.put("Button.background", WHITE);
        UIManager.put("Button.foreground", INK);
        UIManager.put("Button.borderColor", Color.BLACK);
        UIManager.put("Button.hoverBackground", ICE);
        UIManager.put("Button.pressedBackground", SOFT);
        UIManager.put("Button.focusedBorderColor", CRIMSON);
        UIManager.put("Button.default.background", CRIMSON);
        UIManager.put("Button.default.hoverBackground", CRIMSON_HOVER);
        UIManager.put("Button.default.pressedBackground", Color.BLACK);
        UIManager.put("Button.default.foreground", WHITE);
        UIManager.put("Button.default.borderColor", CRIMSON);
        UIManager.put("TextComponent.arc", 0);
        UIManager.put("TextField.margin", new Insets(5, 9, 5, 9));
        UIManager.put("PasswordField.margin", new Insets(5, 9, 5, 9));
        UIManager.put("PasswordField.showRevealButton", true);
        UIManager.put("ComboBox.padding", new Insets(4, 8, 4, 8));
        UIManager.put("ComboBox.selectionBackground", ICE);
        UIManager.put("ComboBox.selectionForeground", INK);
        for (String type : new String[]{"TextField", "PasswordField", "TextArea"}) {
            UIManager.put(type + ".placeholderForeground", color(0x525252));
            UIManager.put(type + ".foreground", INK);
            UIManager.put(type + ".caretForeground", CRIMSON);
            UIManager.put(type + ".selectionBackground", MARKER);
            UIManager.put(type + ".selectionForeground", INK);
        }
        UIManager.put("TableHeader.background", WHITE);
        UIManager.put("TableHeader.foreground", INK);
        UIManager.put("TableHeader.font", font(13, true));
        UIManager.put("TableHeader.height", 36);
        UIManager.put("TableHeader.separatorColor", WHITE);
        UIManager.put("TableHeader.bottomSeparatorColor", Color.BLACK);
        UIManager.put("Table.selectionBackground", ICE);
        UIManager.put("Table.selectionForeground", INK);
        UIManager.put("ScrollBar.width", 10);
        UIManager.put("ScrollBar.trackArc", 0);
        UIManager.put("ScrollBar.thumbArc", 0);
        UIManager.put("ScrollBar.thumb", color(0x94A3B8));
        UIManager.put("ScrollBar.hoverThumbColor", CSAI_NAVY);
        UIManager.put("OptionPane.background", WHITE);
        UIManager.put("Panel.background", WHITE);
    }

    /** 顶部 3px 双色机构色带：左 30% 郑大绛红 #880000，右 70% 计智院深海蓝 #0E2F56。 */
    static JComponent ribbon() {
        JPanel bar = new JPanel() {
            @Override protected void paintComponent(Graphics g) {
                int w = getWidth(), h = getHeight();
                int split = Math.round(w * 0.30f);
                g.setColor(CRIMSON);
                g.fillRect(0, 0, split, h);
                g.setColor(CSAI_NAVY);
                g.fillRect(split, 0, w - split, h);
            }
        };
        bar.setPreferredSize(new Dimension(10, 3));
        bar.setMinimumSize(new Dimension(10, 3));
        bar.setMaximumSize(new Dimension(Integer.MAX_VALUE, 3));
        return bar;
    }

    static Font digits(int size, boolean bold) { return new Font(NUMBERS, bold ? Font.BOLD : Font.PLAIN, size); }

    /** 深海蓝侧边导航栏按钮样式：选中态纯白底黑框 + 左侧 4px 郑大绛红标识条。 */
    static void quiet(JButton button, boolean selected) {
        button.setBackground(selected ? WHITE : CSAI_NAVY);
        button.setForeground(selected ? INK : WHITE);
        button.putClientProperty("FlatLaf.style", java.util.Map.of(
                "arc", 0,
                "borderWidth", selected ? 1f : 0f,
                "borderColor", Color.BLACK,
                "hoverBackground", selected ? WHITE : CSAI_NAVY_HOVER,
                "pressedBackground", selected ? ICE : color(0x09213E)));
        if (selected) {
            button.setBorder(BorderFactory.createCompoundBorder(
                    BorderFactory.createMatteBorder(0, 4, 0, 0, CRIMSON),
                    gap(5, 8, 5, 8)));
        }
    }

    static Color color(int rgb) { return new Color(rgb); }
    static Font font(int size, boolean bold) { return new Font(FAMILY, bold ? Font.BOLD : Font.PLAIN, size); }
    static EmptyBorder gap(int top, int left, int bottom, int right) {
        return new EmptyBorder(top, left, bottom, right);
    }
    static JLabel text(String name, int size, boolean bold, Color fg) {
        JLabel l = new JLabel(name);
        l.setFont(font(size, bold)); l.setForeground(fg);
        return l;
    }
    static JPanel panel(LayoutManager layout) {
        JPanel panel = new JPanel(layout);
        panel.setOpaque(false);
        return panel;
    }
    static JPanel row(int spacing, Component... children) {
        JPanel p = panel(new FlowLayout(FlowLayout.LEADING, spacing, 0));
        for (Component c : children) p.add(c);
        return p;
    }
    static JPanel card(LayoutManager layout) {
        JPanel p = new JPanel(layout) {
            @Override protected void paintComponent(Graphics g) {
                Graphics2D d = smooth(g);
                d.setColor(WHITE);
                d.fillRect(0, 0, getWidth() - 1, getHeight() - 1);
                d.setColor(Color.BLACK);
                d.drawRect(0, 0, getWidth() - 1, getHeight() - 1);
                d.dispose();
            }
        };
        p.setOpaque(false);
        return p;
    }
    static JButton button(String caption, String icon, boolean primary, Runnable action) {
        JButton b = new JButton(caption);
        b.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        b.getAccessibleContext().setAccessibleName(caption);
        b.setFocusPainted(true);
        b.setFont(font(13, true));
        if (primary) {
            b.setBackground(CRIMSON); b.setForeground(WHITE);
            b.putClientProperty("FlatLaf.style", java.util.Map.of(
                    "arc", 0, "borderWidth", 1f, "borderColor", CRIMSON,
                    "hoverBackground", CRIMSON_HOVER, "pressedBackground", Color.BLACK));
        } else {
            b.setBackground(WHITE); b.setForeground(INK);
            b.putClientProperty("FlatLaf.style", java.util.Map.of(
                    "arc", 0, "borderWidth", 1f, "borderColor", Color.BLACK,
                    "hoverBackground", ICE, "pressedBackground", SOFT));
        }
        if (icon != null) { b.setIcon(icon(icon, primary ? WHITE : INK, 15)); b.setIconTextGap(6); }
        b.addActionListener(e -> action.run());
        return b;
    }
    static Graphics2D smooth(Graphics g) {
        Graphics2D d = (Graphics2D) g.create();
        d.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        d.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
        return d;
    }
    static Path2D line(double... xy) {
        Path2D path = new Path2D.Double();
        path.moveTo(xy[0], xy[1]);
        for (int i = 2; i < xy.length; i += 2) path.lineTo(xy[i], xy[i + 1]);
        return path;
    }

    static Icon icon(String name, Color fg, int size) {
        return new Icon() {
            public int getIconWidth() { return size; }
            public int getIconHeight() { return size; }
            public void paintIcon(Component c, Graphics g, int x, int y) {
                Graphics2D d = smooth(g);
                d.translate(x, y); d.scale(size / 24.0, size / 24.0);
                d.setColor(fg);
                d.setStroke(new BasicStroke(1.8f, BasicStroke.CAP_SQUARE, BasicStroke.JOIN_MITER));
                switch (name) {
                    case "logo" -> {
                        d.drawRect(3, 3, 18, 18);
                        d.draw(line(3, 9, 21, 9));
                        d.draw(line(9, 3, 9, 9));
                        d.draw(line(15, 3, 15, 9));
                        d.setColor(fg == WHITE ? MARKER : CRIMSON);
                        d.draw(line(7.5, 15, 10.8, 18, 16.5, 12));
                    }
                    case "menu" -> { for (int y0 : new int[]{6, 12, 18}) d.drawLine(3, y0, 21, y0); }
                    case "log" -> {
                        d.drawRect(4, 2, 16, 20);
                        d.drawLine(8, 7, 16, 7); d.drawLine(8, 12, 16, 12); d.drawLine(8, 17, 13, 17);
                    }
                    case "parcel" -> {
                        d.draw(line(2, 7, 12, 2, 22, 7, 22, 17, 12, 22, 2, 17, 2, 7, 12, 12, 22, 7));
                        d.drawLine(12, 12, 12, 22); d.draw(line(7, 4.5, 17, 9.5));
                    }
                    case "delegation" -> {
                        d.draw(line(3, 8, 21, 8, 16, 3)); d.draw(line(21, 16, 3, 16, 8, 21));
                    }
                    case "notice" -> {
                        d.drawRect(2, 4, 20, 16); d.draw(line(2, 6, 12, 13, 22, 6));
                    }
                    case "chart" -> {
                        d.draw(line(3, 3, 3, 21, 22, 21)); d.drawLine(8, 17, 8, 11);
                        d.drawLine(14, 17, 14, 5); d.drawLine(20, 17, 20, 8);
                    }
                    case "student" -> {
                        d.drawOval(8, 3, 8, 8); d.drawArc(4, 13, 16, 14, 0, 180);
                    }
                    case "shelf" -> {
                        for (int a : new int[]{3, 14}) for (int b : new int[]{3, 14}) d.drawRect(a, b, 7, 7);
                    }
                    case "type" -> {
                        d.draw(line(3, 3, 13, 3, 21, 11, 11, 21, 3, 13, 3, 3)); d.drawOval(7, 7, 3, 3);
                    }
                    case "warning" -> {
                        d.drawOval(2, 2, 20, 20); d.draw(line(12, 6, 12, 12, 16, 14));
                    }
                    case "logout" -> {
                        d.draw(line(10, 3, 3, 3, 3, 21, 10, 21)); d.draw(line(16, 7, 21, 12, 16, 17)); d.drawLine(21, 12, 9, 12);
                    }
                    case "plus" -> { d.drawLine(4, 12, 20, 12); d.drawLine(12, 4, 12, 20); }
                    case "pickup" -> {
                        d.drawRect(3, 3, 18, 18); d.draw(line(7, 12, 10.5, 15.5, 17, 9));
                    }
                    case "edit" -> {
                        d.draw(line(3, 21, 4, 15, 17, 2, 22, 7, 9, 20, 3, 21)); d.drawLine(14, 5, 19, 10);
                    }
                    case "search" -> { d.drawOval(3, 3, 13, 13); d.drawLine(14, 14, 21, 21); }
                    case "export" -> { d.draw(line(4, 15, 4, 20, 20, 20, 20, 15)); d.drawLine(12, 3, 12, 15); d.draw(line(7, 10, 12, 15, 17, 10)); }
                    case "refresh" -> { d.drawArc(3, 3, 18, 18, 45, 275); d.draw(line(20, 2, 20, 7, 14, 7)); }
                    default -> d.drawOval(4, 4, 16, 16);
                }
                d.dispose();
            }
        };
    }
}
