package station;

import javax.swing.*;
import javax.swing.event.*;
import java.awt.*;
import java.util.Arrays;
import java.util.function.BiConsumer;
import static station.StationStyle.*;

/** 桌面端账号登录面板。纯白机构级入口画布 + 矢量郑大钟楼天际线 + 居中锐角核验卡。 */
final class StationLogin extends JPanel {
    private static final String SUBMIT = "登录";
    private final JTextField account = new JTextField();
    private final JPasswordField password = new JPasswordField();
    private final JLabel hint = text(" ", 13, true, CRIMSON);
    private final JButton submit;
    private final JComponent topRibbon;
    private final JPanel topBar;
    private final JPanel sheet;
    private final JPanel bottomBar;
    private final JPanel presets = panel(new GridLayout(1, 4, 6, 0));

    StationLogin(String mode, BiConsumer<String, String> login) {
        super(null);
        setBackground(WHITE);

        topRibbon = ribbon();
        add(topRibbon);

        // 顶部机构栏（郑州大学 · 计算机与人工智能学院 + 当前连接引擎徽标）
        topBar = new JPanel(new BorderLayout());
        topBar.setBackground(WHITE);
        topBar.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(0, 0, 1, 0, Color.BLACK),
                gap(8, 22, 8, 22)));
        JLabel school = text("郑州大学 · 计算机与人工智能学院", 14, true, INK);
        school.setIcon(icon("logo", CSAI_NAVY, 18));
        school.setIconTextGap(8);
        topBar.add(school, BorderLayout.WEST);

        JLabel envPill = text("  ■ " + mode.replace(" · ", " / ") + "  ", 12, true, CSAI_NAVY);
        envPill.setOpaque(true);
        envPill.setBackground(PALE);
        envPill.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(Color.BLACK, 1), gap(3, 6, 3, 6)));
        topBar.add(envPill, BorderLayout.EAST);
        add(topBar);

        // 居中锐角白底黑框登录卡
        sheet = new JPanel(new BorderLayout());
        sheet.setBackground(WHITE);
        sheet.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(Color.BLACK, 1),
                BorderFactory.createMatteBorder(3, 0, 0, 0, CRIMSON)));

        JPanel top = new JPanel(new BorderLayout(0, 4));
        top.setBackground(WHITE);
        top.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(0, 0, 1, 0, RULE),
                gap(18, 26, 13, 26)));
        JLabel title = text("校园快递驿站系统", 20, true, INK);
        top.add(title, BorderLayout.NORTH);
        top.add(text("面向对象原理与语言 · 统一身份核验", 13, false, DIM), BorderLayout.SOUTH);
        sheet.add(top, BorderLayout.NORTH);

        JPanel form = panel(new GridBagLayout());
        form.setBorder(gap(16, 26, 12, 26));
        GridBagConstraints k = new GridBagConstraints();
        k.gridx = 0; k.fill = GridBagConstraints.HORIZONTAL;
        k.weightx = 1; k.insets = new Insets(0, 0, 0, 0);

        account.putClientProperty("JTextField.placeholderText", "请输入学号或工作账号");
        password.putClientProperty("JTextField.placeholderText", "请输入登录密码");
        account.putClientProperty("JTextField.showClearButton", true);

        field(form, "学号 / 工作账号", account, k, 2);
        field(form, "登录口令", password, k, 12);

        k.insets.top = 5;
        hint.setPreferredSize(new Dimension(240, 21));
        hint.getAccessibleContext().setAccessibleName("登录提示");
        form.add(hint, k);

        submit = button(SUBMIT, null, true, () -> {
            String id = account.getText().strip();
            if (id.isEmpty()) { fail(account, "请输入学号或工作账号"); return; }
            char[] secret = password.getPassword();
            try {
                if (secret.length == 0) { fail(password, "请输入密码"); return; }
                busy(true);
                login.accept(id, new String(secret));
            } finally { Arrays.fill(secret, '\0'); }
        });
        submit.setFont(font(14, true));
        submit.setPreferredSize(new Dimension(240, 38));
        submit.getAccessibleContext().setAccessibleName("登录");
        k.insets.top = 3;
        form.add(submit, k);
        sheet.add(form, BorderLayout.CENTER);

        JPanel foot = new JPanel(new BorderLayout(0, 7));
        foot.setBackground(PALE);
        foot.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(1, 0, 0, 0, Color.BLACK), gap(11, 26, 14, 26)));
        foot.add(text("快捷填入演示账号（修改过密码的账号请手动输入）", 12, true, INK), BorderLayout.NORTH);
        presets.add(preset("学生 01", "20250001", "Student123"));
        presets.add(preset("学生 02", "20250002", "Student123"));
        presets.add(preset("站员", "staff", "Staff123"));
        presets.add(preset("管理员", "admin", "Admin123"));
        foot.add(presets, BorderLayout.CENTER);
        sheet.add(foot, BorderLayout.SOUTH);
        add(sheet);

        // 底部学号署名栏
        bottomBar = new JPanel(new BorderLayout());
        bottomBar.setBackground(WHITE);
        bottomBar.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(1, 0, 0, 0, Color.BLACK),
                gap(5, 22, 5, 22)));
        JLabel leftFoot = text("Java 17 · Swing + JDBC 双引擎桌面工作台", 12, false, DIM);
        JLabel rightFoot = text("202515040128 杨常乐 · 软件工程（卓越工程师）1班", 12, true, INK);
        bottomBar.add(leftFoot, BorderLayout.WEST);
        bottomBar.add(rightFoot, BorderLayout.EAST);
        add(bottomBar);

        account.addActionListener(e -> password.requestFocusInWindow());
        password.addActionListener(e -> submit.doClick());
        DocumentListener changes = new DocumentListener() {
            public void insertUpdate(DocumentEvent e) { resetHint(); }
            public void removeUpdate(DocumentEvent e) { resetHint(); }
            public void changedUpdate(DocumentEvent e) { resetHint(); }
        };
        account.getDocument().addDocumentListener(changes);
        password.getDocument().addDocumentListener(changes);
    }

    /** 在纯白背景底层绘制极简郑大求是担当钟楼与建筑天际线机械线稿（零外部图片依赖，任意 HiDPI 无损锐利）。 */
    @Override protected void paintComponent(Graphics graphics) {
        super.paintComponent(graphics);
        int w = getWidth(), h = getHeight();
        if (w < 680 || h < 420) return;
        Graphics2D g = smooth(graphics);
        try {
            int baseY = h - 38;
            g.setColor(color(0xE2E8F0));
            g.setStroke(new BasicStroke(1.25f, BasicStroke.CAP_SQUARE, BasicStroke.JOIN_MITER));

            // 广场地平线与弧形步道
            g.drawLine(24, baseY, w - 24, baseY);
            g.setColor(color(0xEDF2F7));
            g.drawArc(-w / 6, baseY - 26, (int) (w * 1.15), 90, 12, 156);

            // 左侧低层教学楼群线稿
            g.setColor(color(0xDFE6EF));
            int lx = Math.max(46, w / 2 - 440);
            g.drawRect(lx, baseY - 122, 92, 122);
            g.drawRect(lx + 92, baseY - 94, 72, 94);
            for (int r = 0; r < 6; r++) {
                int wy = baseY - 108 + r * 17;
                for (int c = 0; c < 4; c++) g.drawRect(lx + 10 + c * 19, wy, 12, 9);
            }
            for (int r = 0; r < 4; r++) {
                int wy = baseY - 80 + r * 18;
                for (int c = 0; c < 3; c++) g.drawRect(lx + 102 + c * 19, wy, 12, 10);
            }

            // 右侧标志性郑大钟楼线稿
            int tx = Math.min(w - 175, w / 2 + 275);
            int tw = 74, th = 278;
            // 基座裙楼
            g.drawRect(tx - 64, baseY - 68, 206, 68);
            g.drawLine(tx - 64, baseY - 42, tx + 142, baseY - 42);
            for (int i = 0; i < 9; i++) g.drawRect(tx - 54 + i * 21, baseY - 32, 12, 22);
            // 钟楼塔身
            g.setColor(color(0xCFD9E6));
            g.drawRect(tx, baseY - th, tw, th);
            g.drawRect(tx + 9, baseY - th - 26, tw - 18, 26);
            g.drawLine(tx + tw / 2, baseY - th - 58, tx + tw / 2, baseY - th - 26);
            // 圆形钟面与指针
            int cx = tx + tw / 2, cy = baseY - th + 36;
            g.drawOval(cx - 19, cy - 19, 38, 38);
            g.drawOval(cx - 15, cy - 15, 30, 30);
            g.drawLine(cx, cy, cx, cy - 11);
            g.drawLine(cx, cy, cx + 8, cy + 4);
            // 塔身竖向窗格
            for (int r = 0; r < 7; r++) {
                int wy = baseY - th + 72 + r * 26;
                g.drawRect(tx + 14, wy, tw - 28, 13);
            }
            // 钟楼右侧副楼
            g.setColor(color(0xDFE6EF));
            g.drawRect(tx + tw + 18, baseY - 104, 86, 104);
            for (int r = 0; r < 4; r++) {
                int wy = baseY - 90 + r * 20;
                for (int c = 0; c < 3; c++) g.drawRect(tx + tw + 28 + c * 23, wy, 14, 11);
            }
        } finally {
            g.dispose();
        }
    }

    private void field(JPanel target, String caption, JTextField field, GridBagConstraints k, int above) {
        JLabel l = text(caption, 13, true, INK);
        l.setLabelFor(field);
        field.getAccessibleContext().setAccessibleName(caption);
        field.setPreferredSize(new Dimension(240, 38));
        k.insets.top = above; target.add(l, k);
        k.insets.top = 5; target.add(field, k);
    }

    @Override public void doLayout() {
        int gw = getWidth(), gh = getHeight();
        int topH = 42, footH = 30;
        topRibbon.setBounds(0, 0, gw, 3);
        topBar.setBounds(0, 3, gw, topH);
        bottomBar.setBounds(0, Math.max(topH + 3, gh - footH), gw, footH);

        int availH = Math.max(360, gh - topH - footH - 16);
        int w = Math.min(438, Math.max(320, gw - 40));
        int h = Math.min(450, Math.max(390, sheet.getPreferredSize().height));
        int y = topH + 3 + Math.max(8, (availH - h) / 2);
        sheet.setBounds((gw - w) / 2, y, w, h);
    }

    private void busy(boolean flag) {
        submit.setEnabled(!flag); submit.setText(flag ? "正在验证…" : SUBMIT);
        account.setEditable(!flag); password.setEditable(!flag);
        for (Component c : presets.getComponents()) c.setEnabled(!flag);
    }

    private void resetHint() {
        hint.setText(" "); hint.setToolTipText(null);
        account.putClientProperty("JComponent.outline", null);
        password.putClientProperty("JComponent.outline", null);
    }

    private void fail(JTextField field, String message) {
        resetHint(); hint.setText(message); hint.setToolTipText(message);
        field.putClientProperty("JComponent.outline", "error");
        field.requestFocusInWindow(); field.selectAll();
    }

    private JButton preset(String label, String id, String secret) {
        JButton b = button(label, null, false, () -> {
            account.setText(id); password.setText(secret);
            resetHint(); password.requestFocusInWindow(); password.selectAll();
        });
        b.setFont(font(12, true)); b.setMargin(new Insets(4, 2, 4, 2));
        b.setPreferredSize(new Dimension(68, 30));
        b.setToolTipText(id);
        b.getAccessibleContext().setAccessibleDescription("填入账号 " + id);
        return b;
    }

    void error(String detail) { busy(false); fail(password, detail); }

    @Override public void addNotify() {
        super.addNotify(); SwingUtilities.invokeLater(account::requestFocusInWindow);
    }
}
