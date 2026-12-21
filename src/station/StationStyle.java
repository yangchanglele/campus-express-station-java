package station;

import com.formdev.flatlaf.FlatLightLaf;
import javax.imageio.ImageIO;
import javax.swing.*;
import javax.swing.border.EmptyBorder;
import java.awt.*;
import java.awt.font.TextAttribute;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Path2D;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

/**
 * Swing 桌面工作台视觉体系、超高清栅格资源与字体管理（零 SVG 依赖）。
 * 1:1 复刻在线端纯白机构级工程工作台（UI-3 + Nav-3 + Row-4 + Stat-2 + Modal-3 + Login-1A）：
 * 100% #000000 纯黑霞鹜文楷 + Times New Roman 英文数字 + 郑大绛红 #880000 + 计智院深海蓝 #0E2F56。
 */
final class StationStyle {
    static final Color WHITE = Color.WHITE, BG = Color.WHITE, STAGE_BG = color(0xFAFBFD);
    static final Color SURFACE_SUBTLE = color(0xF8FAFC);
    static final Color INK = Color.BLACK, DIM = Color.BLACK, MUTED = color(0x4B5563);
    static final Color CRIMSON = color(0x880000), CRIMSON_HOVER = color(0x630000);
    static final Color CSAI_NAVY = color(0x0E2F56), CSAI_NAVY_HOVER = color(0x081E38), RAIL_HOVER = color(0x184273);
    static final Color MARKER = color(0xFFF3A1), ICE = color(0xDCEEFB);
    static final Color ROW_OVERDUE = color(0xFFF6F6), ROW_WARN = color(0xFFFBEB);
    static final Color ROW_SEL = color(0xEEF6FD), ROW_HOVER = color(0xF5F8FC);
    static final Color STATUS_ONLINE = color(0x15803D), STATUS_CHECKING = color(0xD97706), STATUS_OFFLINE = color(0xB91C1C);
    static final Color ALERT_RED = color(0x9B1C1C), ALERT_AMBER = color(0x9A4D00), BAR_WARN = color(0xC26A00);
    static final Color SEAL_RED_BG = color(0xFDE8E8), PLOT_DARK = color(0x1A1A1A), GRID_DASH = color(0xC8CDD3);

    // 兼容旧符号引用
    static final Color PAPER = SURFACE_SUBTLE, PALE = STAGE_BG, MINT = ICE;
    static final Color TEAL = CRIMSON, FOREST = CSAI_NAVY, SOFT = color(0xCBD5E1);
    static final Color ACCENT = CSAI_NAVY, NAVY = Color.BLACK, FOCUS = CRIMSON;
    static final Color RED = ALERT_RED, BLUE = CSAI_NAVY, AMBER = ALERT_AMBER, OCEAN = CSAI_NAVY;
    static final Color PILL_MINT = ICE, PILL_RED = SEAL_RED_BG, PILL_AMBER = MARKER, PILL_GRAY = color(0xF1F4F7), TRACK = color(0xEAEFF5);
    static final Color EDGE = Color.BLACK, RULE = color(0xCBD5E1), DIVIDER = color(0x94A3B8), OUTLINE = Color.BLACK, ZEBRA = Color.WHITE;
    static final Color RAIL = CSAI_NAVY, HEAD = Color.WHITE, SHADE = new Color(255, 255, 255, 184);

    private static Font WENKAI_REGULAR;
    private static Font WENKAI_BOLD;
    private static final String FALLBACK_FAMILY = pickFont("LXGW WenKai", "Microsoft YaHei UI", "PingFang SC", Font.DIALOG);
    private static final String NUMBERS = pickFont("Times New Roman", "Georgia", "Liberation Serif", Font.SERIF);
    private static final Map<String, BufferedImage> IMAGE_CACHE = new HashMap<>();
    private static final Map<String, BufferedImage> SCALED_CACHE = new LinkedHashMap<>(32, 0.75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<String, BufferedImage> eldest) {
            return size() > 48;
        }
    };

    static {
        loadBundledFonts();
    }

    private StationStyle() {}

    private static String pickFont(String... candidates) {
        String[] available = GraphicsEnvironment.getLocalGraphicsEnvironment().getAvailableFontFamilyNames();
        Set<String> set = new HashSet<>(Arrays.asList(available));
        for (String name : candidates) {
            if (set.contains(name)) return name;
        }
        return candidates[candidates.length - 1];
    }

    private static void loadBundledFonts() {
        WENKAI_REGULAR = loadTrueTypeFont("LXGWWenKai-Regular.ttf");
        WENKAI_BOLD = loadTrueTypeFont("LXGWWenKai-Bold.ttf");
        if (WENKAI_BOLD == null && WENKAI_REGULAR != null) {
            WENKAI_BOLD = WENKAI_REGULAR.deriveFont(Font.BOLD);
        }
        GraphicsEnvironment ge = GraphicsEnvironment.getLocalGraphicsEnvironment();
        if (WENKAI_REGULAR != null) ge.registerFont(WENKAI_REGULAR);
        if (WENKAI_BOLD != null) ge.registerFont(WENKAI_BOLD);
    }

    private static Font loadTrueTypeFont(String fileName) {
        // 1. 优先从 classpath /station/assets/ 加载（随编译产物与打包目录自包含）
        try (InputStream in = StationStyle.class.getResourceAsStream("/station/assets/" + fileName)) {
            if (in != null) return Font.createFont(Font.TRUETYPE_FONT, in);
        } catch (Exception ignored) {}
        // 2. 退回项目源码目录或本机用户字体目录
        Path[] candidates = new Path[]{
                Path.of("src", "station", "assets", fileName),
                Path.of("classes", "station", "assets", fileName),
                Path.of(System.getProperty("user.home", ""), "AppData", "Local", "Microsoft", "Windows", "Fonts", fileName),
                Path.of("C:", "Windows", "Fonts", fileName)
        };
        for (Path p : candidates) {
            if (Files.isRegularFile(p)) {
                try (InputStream in = Files.newInputStream(p)) {
                    return Font.createFont(Font.TRUETYPE_FONT, in);
                } catch (Exception ignored) {}
            }
        }
        return null;
    }

    static Font font(float size, boolean bold) {
        Font base = bold ? WENKAI_BOLD : WENKAI_REGULAR;
        if (base != null) return base.deriveFont(bold ? Font.BOLD : Font.PLAIN, size);
        return new Font(FALLBACK_FAMILY, bold ? Font.BOLD : Font.PLAIN, Math.round(size));
    }

    static Font font(int size, boolean bold) {
        return font((float) size, bold);
    }

    static Font trackedFont(float size, boolean bold, float tracking) {
        Font f = font(size, bold);
        return f.deriveFont(Map.of(TextAttribute.TRACKING, tracking));
    }

    static Font digits(float size, boolean bold) {
        return new Font(NUMBERS, bold ? Font.BOLD : Font.PLAIN, Math.round(size)).deriveFont(size);
    }

    static Font digits(int size, boolean bold) {
        return digits((float) size, bold);
    }

    static void install() {
        System.setProperty("swing.aatext", "true");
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
        UIManager.put("Button.default.borderColor", Color.BLACK);
        UIManager.put("TextComponent.arc", 0);
        UIManager.put("TextField.margin", new Insets(5, 10, 5, 10));
        UIManager.put("PasswordField.margin", new Insets(5, 10, 5, 10));
        UIManager.put("PasswordField.showRevealButton", true);
        UIManager.put("ComboBox.padding", new Insets(4, 10, 4, 10));
        UIManager.put("ComboBox.background", WHITE);
        UIManager.put("ComboBox.foreground", INK);
        UIManager.put("ComboBox.borderColor", Color.BLACK);
        UIManager.put("ComboBox.buttonBackground", WHITE);
        UIManager.put("ComboBox.buttonArrowColor", Color.BLACK);
        UIManager.put("ComboBox.selectionBackground", ICE);
        UIManager.put("ComboBox.selectionForeground", INK);
        for (String type : new String[]{"TextField", "PasswordField", "TextArea"}) {
            UIManager.put(type + ".background", WHITE);
            UIManager.put(type + ".foreground", INK);
            UIManager.put(type + ".placeholderForeground", INK);
            UIManager.put(type + ".caretForeground", CRIMSON);
            UIManager.put(type + ".selectionBackground", MARKER);
            UIManager.put(type + ".selectionForeground", INK);
        }
        UIManager.put("TableHeader.background", WHITE);
        UIManager.put("TableHeader.foreground", INK);
        UIManager.put("TableHeader.font", font(13.5f, true));
        UIManager.put("TableHeader.height", 38);
        UIManager.put("TableHeader.separatorColor", WHITE);
        UIManager.put("TableHeader.bottomSeparatorColor", Color.BLACK);
        UIManager.put("Table.selectionBackground", ROW_SEL);
        UIManager.put("Table.selectionForeground", INK);
        UIManager.put("ScrollBar.width", 10);
        UIManager.put("ScrollBar.trackArc", 0);
        UIManager.put("ScrollBar.thumbArc", 0);
        UIManager.put("ScrollBar.thumb", color(0x94A3B8));
        UIManager.put("ScrollBar.hoverThumbColor", CSAI_NAVY);
        UIManager.put("OptionPane.background", WHITE);
        UIManager.put("Panel.background", WHITE);
        UIManager.put("PopupMenu.background", WHITE);
        UIManager.put("PopupMenu.borderColor", Color.BLACK);
        UIManager.put("MenuItem.selectionBackground", ICE);
        UIManager.put("MenuItem.selectionForeground", INK);
    }

    /** 仅加载纯栅格 PNG 资源（零 SVG），优先 classpath，兜底项目本地路径。 */
    static synchronized BufferedImage loadImage(String name) {
        if (IMAGE_CACHE.containsKey(name)) return IMAGE_CACHE.get(name);
        BufferedImage img = null;
        try (InputStream in = StationStyle.class.getResourceAsStream("/station/assets/" + name)) {
            if (in != null) img = ImageIO.read(in);
        } catch (IOException ignored) {}
        if (img == null) {
            Path[] paths = new Path[]{
                    Path.of("src", "station", "assets", name),
                    Path.of("classes", "station", "assets", name),
                    Path.of("assets", name)
            };
            for (Path p : paths) {
                if (Files.isRegularFile(p)) {
                    try {
                        img = ImageIO.read(p.toFile());
                        if (img != null) break;
                    } catch (IOException ignored) {}
                }
            }
        }
        IMAGE_CACHE.put(name, img);
        return img;
    }

    /** 多级渐进双三次缩放，在高 DPI 物理像素上无锯齿、无发虚。 */
    static BufferedImage scaleUltraHD(String cacheKey, BufferedImage src, int targetW, int targetH) {
        if (src == null || targetW <= 0 || targetH <= 0) return src;
        String key = cacheKey + "@" + targetW + "x" + targetH;
        synchronized (SCALED_CACHE) {
            BufferedImage hit = SCALED_CACHE.get(key);
            if (hit != null) return hit;
        }
        BufferedImage current = src;
        int w = src.getWidth(), h = src.getHeight();
        while (w / 2 >= targetW && h / 2 >= targetH) {
            int nw = Math.max(targetW, w / 2);
            int nh = Math.max(targetH, h / 2);
            current = resizeStep(current, nw, nh);
            w = nw; h = nh;
        }
        if (w != targetW || h != targetH) {
            current = resizeStep(current, targetW, targetH);
        }
        synchronized (SCALED_CACHE) {
            SCALED_CACHE.put(key, current);
        }
        return current;
    }

    private static BufferedImage resizeStep(BufferedImage src, int w, int h) {
        BufferedImage dst = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = dst.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_ALPHA_INTERPOLATION, RenderingHints.VALUE_ALPHA_INTERPOLATION_QUALITY);
        g.drawImage(src, 0, 0, w, h, null);
        g.dispose();
        return dst;
    }

    /** 按设备真实 HiDPI 缩放倍数绘制超高清 PNG，确保 1x/2x/3x 屏幕与导出截图均锐利如印刷品。 */
    static void drawImageHiDPI(Graphics2D g, String key, BufferedImage src, int x, int y, int w, int h) {
        if (src == null || w <= 0 || h <= 0) return;
        double sx = Math.max(1.0, Math.abs(g.getTransform().getScaleX()));
        double sy = Math.max(1.0, Math.abs(g.getTransform().getScaleY()));
        int pw = Math.min(src.getWidth(), Math.max(w, (int) Math.round(w * sx)));
        int ph = Math.min(src.getHeight(), Math.max(h, (int) Math.round(h * sy)));
        BufferedImage crisp = scaleUltraHD(key, src, pw, ph);
        Graphics2D d = smooth(g);
        d.drawImage(crisp, x, y, x + w, y + h, 0, 0, crisp.getWidth(), crisp.getHeight(), null);
        d.dispose();
    }

    /** 顶栏 26x26 校徽/院徽纯栅格图片组件。 */
    static JComponent emblemView(String assetName, int size, boolean circleFrame) {
        BufferedImage img = loadImage(assetName);
        JComponent comp = new JComponent() {
            @Override protected void paintComponent(Graphics graphics) {
                Graphics2D g = smooth(graphics);
                try {
                    int w = getWidth(), h = getHeight();
                    if (circleFrame) {
                        int d = Math.min(w, h) - 2;
                        int ox = (w - d) / 2, oy = (h - d) / 2;
                        Shape circle = new Ellipse2D.Double(ox, oy, d, d);
                        g.setColor(WHITE);
                        g.fill(circle);
                        if (img != null) {
                            Shape oldClip = g.getClip();
                            g.clip(new Ellipse2D.Double(ox + 2, oy + 2, d - 4, d - 4));
                            drawImageHiDPI(g, assetName, img, ox + 2, oy + 2, d - 4, d - 4);
                            g.setClip(oldClip);
                        }
                        g.setColor(Color.BLACK);
                        g.setStroke(new BasicStroke(1.25f));
                        g.draw(circle);
                    } else if (img != null) {
                        int pad = 0;
                        int s = Math.min(w, h) - pad * 2;
                        drawImageHiDPI(g, assetName, img, (w - s) / 2, (h - s) / 2, s, s);
                    }
                } finally {
                    g.dispose();
                }
            }
        };
        comp.setPreferredSize(new Dimension(size, size));
        comp.setMinimumSize(new Dimension(size, size));
        comp.setMaximumSize(new Dimension(size, size));
        comp.setOpaque(false);
        return comp;
    }

    /** 侧边深海蓝导览栏底部竖排院训纯栅格图像组件（计往开来 智行合一）。 */
    static JComponent mottoView(int width) {
        BufferedImage img = loadImage("csai-motto-vertical-white.png");
        int height = img != null ? Math.round((float) width * img.getHeight() / img.getWidth()) : 89;
        JComponent comp = new JComponent() {
            @Override protected void paintComponent(Graphics graphics) {
                if (img == null) return;
                Graphics2D g = smooth(graphics);
                try {
                    drawImageHiDPI(g, "csai-motto-vertical-white.png", img, 0, 0, getWidth(), getHeight());
                } finally {
                    g.dispose();
                }
            }
        };
        comp.setPreferredSize(new Dimension(width, height));
        comp.setMinimumSize(new Dimension(width, height));
        comp.setMaximumSize(new Dimension(width, height));
        comp.setOpaque(false);
        comp.setToolTipText("院训：计往开来 智行合一");
        return comp;
    }

    /** 顶部 4px 双色机构色带：左 28% 郑大绛红 #880000，右 72% 计智院深海蓝 #0E2F56。 */
    static JComponent ribbon() {
        JPanel bar = new JPanel() {
            @Override protected void paintComponent(Graphics g) {
                int w = getWidth(), h = getHeight();
                int split = Math.round(w * 0.28f);
                g.setColor(CRIMSON);
                g.fillRect(0, 0, split, h);
                g.setColor(CSAI_NAVY);
                g.fillRect(split, 0, w - split, h);
            }
        };
        bar.setPreferredSize(new Dimension(10, 4));
        bar.setMinimumSize(new Dimension(10, 4));
        bar.setMaximumSize(new Dimension(Integer.MAX_VALUE, 4));
        return bar;
    }

    /** 实时数据库状态方格徽标（绿方格=在线，黄方格=检测中，红方格=断开），点击立即重测。 */
    static final class DbHealthBadge extends JButton {
        private int state = 1; // 0=checking, 1=online, -1=offline
        private String modeLabel;
        private long latencyMs = -1;
        private boolean hover;

        DbHealthBadge(String modeLabel, Runnable onClick) {
            this.modeLabel = modeLabel;
            setOpaque(false);
            setContentAreaFilled(false);
            setBorderPainted(false);
            setFocusPainted(false);
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            setToolTipText("点击重新检测数据库连通状态");
            addActionListener(e -> { if (onClick != null) onClick.run(); });
            addMouseListener(new java.awt.event.MouseAdapter() {
                @Override public void mouseEntered(java.awt.event.MouseEvent e) { hover = true; repaint(); }
                @Override public void mouseExited(java.awt.event.MouseEvent e) { hover = false; repaint(); }
            });
            updateMetrics();
        }

        void setChecking() {
            this.state = 0;
            this.latencyMs = -1;
            setToolTipText("正在检测数据库连接状态…");
            updateMetrics();
        }

        void setStatus(long ms) {
            if (ms >= 0) {
                this.state = 1;
                this.latencyMs = ms;
                setToolTipText("数据库连接正常（往返 " + ms + " ms），点击立即重测");
            } else {
                this.state = -1;
                this.latencyMs = -1;
                setToolTipText("数据库连接不可达，点击重试连通性检测");
            }
            updateMetrics();
        }

        private String textPart() {
            String s = state == 1 ? "在线" : state == -1 ? "连接断开" : "检测中…";
            return modeLabel + " · " + s;
        }

        private String msPart() {
            return (state == 1 && latencyMs >= 0) ? latencyMs + " ms" : "";
        }

        private void updateMetrics() {
            Font tf = font(12.5f, true);
            Font mf = digits(12.5f, true);
            FontMetrics tfm = getFontMetrics(tf);
            FontMetrics mfm = getFontMetrics(mf);
            String t = textPart(), m = msPart();
            int w = 10 + 10 + 8 + tfm.stringWidth(t) + (m.isEmpty() ? 0 : 7 + mfm.stringWidth(m)) + 10;
            Dimension dim = new Dimension(w, 28);
            setPreferredSize(dim);
            setMinimumSize(dim);
            setMaximumSize(dim);
            revalidate();
            repaint();
        }

        @Override protected void paintComponent(Graphics graphics) {
            Graphics2D g = smooth(graphics);
            try {
                int w = getWidth(), h = getHeight();
                g.setColor(hover ? color(0xF3F6FA) : WHITE);
                g.fillRect(0, 0, w - 1, h - 1);
                g.setColor(Color.BLACK);
                g.setStroke(new BasicStroke(1.2f));
                g.drawRect(0, 0, w - 1, h - 1);

                int sq = 10, sy = (h - sq) / 2;
                g.setColor(state == 1 ? STATUS_ONLINE : state == -1 ? STATUS_OFFLINE : STATUS_CHECKING);
                g.fillRect(10, sy, sq, sq);
                g.setColor(Color.BLACK);
                g.setStroke(new BasicStroke(1.15f));
                g.drawRect(10, sy, sq, sq);

                int tx = 10 + sq + 8;
                Font tf = font(12.5f, true);
                g.setFont(tf);
                g.setColor(INK);
                FontMetrics tfm = g.getFontMetrics();
                int baseline = (h + tfm.getAscent() - tfm.getDescent()) / 2;
                String t = textPart();
                g.drawString(t, tx, baseline);

                String m = msPart();
                if (!m.isEmpty()) {
                    tx += tfm.stringWidth(t) + 7;
                    g.setFont(digits(12.5f, true));
                    g.drawString(m, tx, baseline);
                }
            } finally {
                g.dispose();
            }
        }
    }

    /** 触感建筑风郑大绛红主按钮（带 #000000 描边与 2px/3px 纯黑硬投影，1:1 匹配 .btn-primary / .btn-login-submit）。 */
    static JButton tactilePrimaryButton(String caption, String glyph, int shadowOffset, Runnable action) {
        JButton b = new JButton(caption) {
            private boolean hovered;
            private boolean pressed;
            {
                setOpaque(false);
                setContentAreaFilled(false);
                setBorderPainted(false);
                setFocusPainted(false);
                setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
                setForeground(WHITE);
                setFont(font(13, true));
                addMouseListener(new java.awt.event.MouseAdapter() {
                    @Override public void mouseEntered(java.awt.event.MouseEvent e) { hovered = true; repaint(); }
                    @Override public void mouseExited(java.awt.event.MouseEvent e) { hovered = false; pressed = false; repaint(); }
                    @Override public void mousePressed(java.awt.event.MouseEvent e) { if (isEnabled()) { pressed = true; repaint(); } }
                    @Override public void mouseReleased(java.awt.event.MouseEvent e) { pressed = false; repaint(); }
                });
            }
            @Override protected void paintComponent(Graphics graphics) {
                Graphics2D g = smooth(graphics);
                try {
                    int w = getWidth(), h = getHeight();
                    int bw = w - shadowOffset, bh = h - shadowOffset;
                    int dx = (pressed && isEnabled()) ? shadowOffset : (hovered && isEnabled() ? 1 : 0);
                    int dy = dx;
                    if (!pressed && isEnabled()) {
                        g.setColor(Color.BLACK);
                        g.fillRect(shadowOffset, shadowOffset, bw, bh);
                    }
                    g.setColor(!isEnabled() ? new Color(0x88, 0x00, 0x00, 180) : (hovered ? CRIMSON_HOVER : CRIMSON));
                    g.fillRect(dx, dy, bw - 1, bh - 1);
                    g.setColor(Color.BLACK);
                    g.setStroke(new BasicStroke(shadowOffset >= 3 ? 1.5f : 1.3f));
                    g.drawRect(dx, dy, bw - 1, bh - 1);

                    // 居中绘制图标与文字
                    g.setFont(getFont());
                    g.setColor(WHITE);
                    FontMetrics fm = g.getFontMetrics();
                    Icon ic = getIcon();
                    String txt = getText() == null ? "" : getText();
                    int iw = ic != null ? ic.getIconWidth() + getIconTextGap() : 0;
                    int tw = fm.stringWidth(txt);
                    int startX = dx + (bw - iw - tw) / 2;
                    int baseY = dy + (bh + fm.getAscent() - fm.getDescent()) / 2;
                    if (ic != null) {
                        ic.paintIcon(this, g, startX, dy + (bh - ic.getIconHeight()) / 2);
                        startX += iw;
                    }
                    g.drawString(txt, startX, baseY);
                } finally {
                    g.dispose();
                }
            }
        };
        if (glyph != null) { b.setIcon(icon(glyph, WHITE, 15)); b.setIconTextGap(6); }
        b.getAccessibleContext().setAccessibleName(caption);
        b.addActionListener(e -> action.run());
        FontMetrics fm = b.getFontMetrics(b.getFont());
        int prefW = fm.stringWidth(caption) + (glyph != null ? 21 : 0) + 28 + shadowOffset;
        b.setPreferredSize(new Dimension(prefW, 34 + shadowOffset));
        return b;
    }

    /** 顶栏文字链接按钮（纯黑加粗，悬停荧光黄底 + 下划线，1:1 匹配 .header-link-btn / .preset-link）。 */
    static JButton linkButton(String caption, boolean alwaysUnderline, Runnable action) {
        JButton b = new JButton(caption) {
            private boolean hovered;
            {
                setOpaque(false);
                setContentAreaFilled(false);
                setBorderPainted(false);
                setFocusPainted(false);
                setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
                setMargin(new Insets(2, 5, 2, 5));
                setForeground(INK);
                setFont(font(13, true));
                addMouseListener(new java.awt.event.MouseAdapter() {
                    @Override public void mouseEntered(java.awt.event.MouseEvent e) { hovered = true; repaint(); }
                    @Override public void mouseExited(java.awt.event.MouseEvent e) { hovered = false; repaint(); }
                });
            }
            @Override protected void paintComponent(Graphics graphics) {
                Graphics2D g = smooth(graphics);
                try {
                    int w = getWidth(), h = getHeight();
                    if (hovered && isEnabled()) {
                        g.setColor(MARKER);
                        g.fillRect(0, 0, w, h);
                    }
                    g.setFont(getFont());
                    g.setColor(!isEnabled() ? MUTED : (hovered && alwaysUnderline ? CRIMSON : INK));
                    FontMetrics fm = g.getFontMetrics();
                    String txt = getText();
                    int tw = fm.stringWidth(txt);
                    int tx = (w - tw) / 2;
                    int ty = (h + fm.getAscent() - fm.getDescent()) / 2;
                    g.drawString(txt, tx, ty);
                    if (alwaysUnderline || hovered) {
                        g.setStroke(new BasicStroke(1.05f));
                        g.drawLine(tx, ty + 3, tx + tw, ty + 3);
                    }
                } finally {
                    g.dispose();
                }
            }
        };
        b.getAccessibleContext().setAccessibleName(caption);
        b.addActionListener(e -> action.run());
        return b;
    }

    /** 兼容旧调用的静音导览按钮配置。 */
    static void quiet(JButton button, boolean selected) {
        button.setBackground(selected ? WHITE : CSAI_NAVY);
        button.setForeground(selected ? INK : WHITE);
        button.putClientProperty("FlatLaf.style", Map.of(
                "arc", 0,
                "borderWidth", selected ? 1.2f : 0f,
                "borderColor", Color.BLACK,
                "hoverBackground", selected ? WHITE : RAIL_HOVER,
                "pressedBackground", selected ? ICE : CSAI_NAVY_HOVER));
        if (selected) {
            button.setBorder(BorderFactory.createCompoundBorder(
                    BorderFactory.createMatteBorder(0, 4, 0, 0, CRIMSON),
                    gap(5, 8, 5, 8)));
        }
    }

    static Color color(int rgb) { return new Color(rgb); }
    static EmptyBorder gap(int top, int left, int bottom, int right) {
        return new EmptyBorder(top, left, bottom, right);
    }
    static JLabel text(String name, int size, boolean bold, Color fg) {
        JLabel l = new JLabel(name);
        l.setFont(font(size, bold)); l.setForeground(fg);
        return l;
    }
    static JLabel text(String name, float size, boolean bold, Color fg) {
        JLabel l = new JLabel(name);
        l.setFont(font(size, bold)); l.setForeground(fg);
        return l;
    }
    static JLabel numLabel(String value, float size, boolean bold, Color fg) {
        JLabel l = new JLabel(value);
        l.setFont(digits(size, bold)); l.setForeground(fg);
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
                d.setStroke(new BasicStroke(1.4f));
                d.drawRect(0, 0, getWidth() - 1, getHeight() - 1);
                d.dispose();
            }
        };
        p.setOpaque(false);
        return p;
    }
    static JButton button(String caption, String icon, boolean primary, Runnable action) {
        if (primary) return tactilePrimaryButton(caption, icon, 2, action);
        JButton b = new JButton(caption);
        b.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        b.getAccessibleContext().setAccessibleName(caption);
        b.setFocusPainted(true);
        b.setFont(font(13, true));
        b.setBackground(WHITE); b.setForeground(INK);
        b.putClientProperty("FlatLaf.style", Map.of(
                "arc", 0, "borderWidth", 1.25f, "borderColor", Color.BLACK,
                "hoverBackground", ICE, "pressedBackground", SOFT));
        if (icon != null) { b.setIcon(icon(icon, INK, 15)); b.setIconTextGap(6); }
        b.addActionListener(e -> action.run());
        return b;
    }
    static Graphics2D smooth(Graphics g) {
        Graphics2D d = (Graphics2D) g.create();
        d.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        d.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        d.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS, RenderingHints.VALUE_FRACTIONALMETRICS_ON);
        d.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
        d.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        d.setRenderingHint(RenderingHints.KEY_ALPHA_INTERPOLATION, RenderingHints.VALUE_ALPHA_INTERPOLATION_QUALITY);
        d.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
        return d;
    }
    static Path2D line(double... xy) {
        Path2D path = new Path2D.Double();
        path.moveTo(xy[0], xy[1]);
        for (int i = 2; i < xy.length; i += 2) path.lineTo(xy[i], xy[i + 1]);
        return path;
    }

    /** Java2D 线性小图标（纯 Graphics2D 几何绘制，零 SVG 依赖）。 */
    static Icon icon(String name, Color fg, int size) {
        return new Icon() {
            public int getIconWidth() { return size; }
            public int getIconHeight() { return size; }
            public void paintIcon(Component c, Graphics g, int x, int y) {
                Graphics2D d = smooth(g);
                d.translate(x, y); d.scale(size / 24.0, size / 24.0);
                d.setColor(fg);
                d.setStroke(new BasicStroke(1.8f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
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
                    case "search" -> { d.drawOval(4, 4, 13, 13); d.drawLine(15, 15, 21, 21); }
                    case "export" -> { d.draw(line(4, 15, 4, 20, 20, 20, 20, 15)); d.drawLine(12, 3, 12, 15); d.draw(line(7, 10, 12, 15, 17, 10)); }
                    case "refresh" -> { d.drawArc(3, 3, 18, 18, 45, 275); d.draw(line(20, 2, 20, 7, 14, 7)); }
                    default -> d.drawOval(4, 4, 16, 16);
                }
                d.dispose();
            }
        };
    }
}
