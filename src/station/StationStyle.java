package station;

import com.formdev.flatlaf.FlatLightLaf;
import javax.swing.*;
import javax.swing.border.EmptyBorder;
import java.awt.*;
import java.awt.geom.Path2D;

/** Swing 桌面工作台配色、字体与线性图标定义。采用克制的桌面工具视觉规范。 */
final class StationStyle {
    static final Color WHITE = Color.WHITE, BG = color(0xF3F5F8), INK = color(0x161B22), DIM = color(0x5E6775);
    static final Color PAPER = color(0xF8F9FB), PALE = color(0xEEF3FA), MINT = color(0xE3ECF8);
    static final Color TEAL = color(0x1F4B8E), FOREST = color(0x16386B), SOFT = color(0xC5D7F2);
    static final Color ACCENT = color(0x3B6CB7), NAVY = color(0x273140), FOCUS = color(0x2557A7);
    static final Color RED = color(0xB92525), BLUE = color(0x1F4B8E), AMBER = color(0xA65208), OCEAN = color(0x14325E);
    static final Color PILL_MINT = color(0xEBF1FA), PILL_RED = color(0xFDF0F0), PILL_AMBER = color(0xFEF5EA), PILL_GRAY = color(0xF1F3F6), TRACK = color(0xEAEFF5);
    static final Color EDGE = color(0xD5DCE6), RULE = color(0xE7ECF2), OUTLINE = color(0x9AA5B4), ZEBRA = color(0xFAFBFD);
    static final Color RAIL = color(0xF5F7FA), HEAD = color(0xF7F9FC), SHADE = new Color(22, 27, 34, 56);
    private static final String FAMILY = new Font("Microsoft YaHei UI", 0, 13).canDisplay('校')
            ? "Microsoft YaHei UI" : Font.DIALOG;
    private static final String NUMBERS = new Font("Segoe UI", 0, 13).getFamily().equals("Segoe UI")
            ? "Segoe UI" : Font.SANS_SERIF;

    private StationStyle() {}

    static void install() {
        FlatLightLaf.setup();
        UIManager.put("defaultFont", font(14, false));
        UIManager.put("Component.arc", 6);
        UIManager.put("Component.focusWidth", 1);
        UIManager.put("Component.focusColor", FOCUS);
        UIManager.put("Component.focusedBorderColor", FOCUS);
        UIManager.put("Component.borderColor", OUTLINE);
        UIManager.put("Button.arc", 6);
        UIManager.put("Button.margin", new Insets(5, 12, 5, 12));
        UIManager.put("Button.background", WHITE);
        UIManager.put("Button.foreground", INK);
        UIManager.put("Button.borderColor", EDGE);
        UIManager.put("Button.hoverBackground", RAIL);
        UIManager.put("Button.pressedBackground", MINT);
        UIManager.put("Button.focusedBorderColor", FOCUS);
        UIManager.put("Button.default.background", TEAL);
        UIManager.put("Button.default.hoverBackground", FOREST);
        UIManager.put("Button.default.pressedBackground", INK);
        UIManager.put("Button.default.foreground", WHITE);
        UIManager.put("Button.default.borderColor", TEAL);
        UIManager.put("TextComponent.arc", 6);
        UIManager.put("TextField.margin", new Insets(4, 8, 4, 8));
        UIManager.put("PasswordField.margin", new Insets(4, 8, 4, 8));
        UIManager.put("PasswordField.showRevealButton", true);
        UIManager.put("ComboBox.padding", new Insets(4, 8, 4, 8));
        UIManager.put("ComboBox.selectionBackground", MINT);
        UIManager.put("ComboBox.selectionForeground", INK);
        for (String type : new String[]{"TextField", "PasswordField", "TextArea"}) {
            UIManager.put(type + ".placeholderForeground", DIM);
            UIManager.put(type + ".foreground", INK);
            UIManager.put(type + ".caretForeground", FOREST);
            UIManager.put(type + ".selectionBackground", SOFT);
            UIManager.put(type + ".selectionForeground", INK);
        }
        UIManager.put("TableHeader.background", HEAD);
        UIManager.put("TableHeader.foreground", NAVY);
        UIManager.put("TableHeader.font", font(13, true));
        UIManager.put("TableHeader.height", 36);
        UIManager.put("TableHeader.separatorColor", HEAD);
        UIManager.put("TableHeader.bottomSeparatorColor", EDGE);
        UIManager.put("Table.selectionBackground", MINT);
        UIManager.put("Table.selectionForeground", INK);
        UIManager.put("ScrollBar.width", 10);
        UIManager.put("ScrollBar.trackArc", 6);
        UIManager.put("ScrollBar.thumbArc", 6);
        UIManager.put("ScrollBar.thumb", OUTLINE);
        UIManager.put("ScrollBar.hoverThumbColor", DIM);
    }

    static Font digits(int size, boolean bold) { return new Font(NUMBERS, bold ? Font.BOLD : Font.PLAIN, size); }
    static void quiet(JButton button, boolean selected) {
        button.setBackground(selected ? MINT : RAIL);
        button.setForeground(selected ? FOREST : NAVY);
        button.putClientProperty("FlatLaf.style", java.util.Map.of(
                "arc", 6, "borderWidth", 0f, "hoverBackground", selected ? SOFT : RULE, "pressedBackground", MINT));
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
                d.fillRoundRect(0, 0, getWidth() - 1, getHeight() - 1, 6, 6);
                d.setColor(EDGE);
                d.drawRoundRect(0, 0, getWidth() - 1, getHeight() - 1, 6, 6);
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
        if (primary) {
            b.setBackground(TEAL); b.setForeground(WHITE);
            b.putClientProperty("FlatLaf.style", java.util.Map.of(
                    "arc", 6, "borderWidth", 0f, "hoverBackground", FOREST, "pressedBackground", INK));
        }
        if (icon != null) { b.setIcon(icon(icon, primary ? WHITE : NAVY, 16)); b.setIconTextGap(6); }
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
                d.setStroke(new BasicStroke(1.75f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                switch (name) {
                    case "logo" -> {
                        d.setColor(TEAL);
                        d.drawRoundRect(3, 3, 18, 18, 4, 4);
                        d.draw(line(3, 9, 21, 9));
                        d.draw(line(9, 3, 9, 9));
                        d.draw(line(15, 3, 15, 9));
                        d.draw(line(8, 15, 11, 18, 16, 12));
                    }
                    case "menu" -> { for (int y0 : new int[]{6, 12, 18}) d.drawLine(3, y0, 21, y0); }
                    case "log" -> {
                        d.drawRoundRect(4, 2, 16, 20, 2, 2);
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
                        d.drawRoundRect(2, 4, 20, 16, 2, 2); d.draw(line(2, 6, 12, 13, 22, 6));
                    }
                    case "chart" -> {
                        d.draw(line(3, 3, 3, 21, 22, 21)); d.drawLine(8, 17, 8, 11);
                        d.drawLine(14, 17, 14, 5); d.drawLine(20, 17, 20, 8);
                    }
                    case "student" -> {
                        d.drawOval(8, 3, 8, 8); d.drawArc(4, 13, 16, 14, 0, 180);
                    }
                    case "shelf" -> {
                        for (int a : new int[]{3, 14}) for (int b : new int[]{3, 14}) d.drawRoundRect(a, b, 7, 7, 2, 2);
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
                        d.drawRoundRect(3, 3, 18, 18, 2, 2); d.draw(line(7, 12, 10.5, 15.5, 17, 9));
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
