package station;

import javax.swing.*;
import javax.swing.event.*;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.util.Arrays;
import java.util.function.BiConsumer;
import java.util.function.LongSupplier;
import static station.StationStyle.*;

/**
 * 桌面端账号登录面板，提供账号密码核验、演示账号快捷填入与数据库连通延迟探测。
 */
final class StationLogin extends JPanel {
    private static final String SUBMIT = "登录系统 →";
    private final JTextField account = new JTextField();
    private final JPasswordField password = new JPasswordField();
    private final JLabel hint = text(" ", 12.5f, true, ALERT_RED);
    private final JButton submit;
    private final JComponent topRibbon;
    private final JPanel topBar;
    private final JPanel stage;
    private final JPanel card;
    private final JPanel bottomBar;
    private final DbHealthBadge healthBadge;
    private final LongSupplier pingAction;
    private final JPanel presetsRow = panel(new BorderLayout(8, 0));
    private final JPanel presetLinks = panel(new GridLayout(1, 4, 8, 0));
    private final JPanel authLinksRow = panel(new BorderLayout(8, 0));
    private JButton registerBtn;
    private JButton resetPwdBtn;
    private final BufferedImage skyline = loadImage("zzu-skyline-uhd.png");

    StationLogin(String mode, BiConsumer<String, String> login) {
        this(mode, login, () -> 3L, null, null);
    }

    StationLogin(String mode, BiConsumer<String, String> login, LongSupplier pingAction) {
        this(mode, login, pingAction, null, null);
    }

    StationLogin(String mode, BiConsumer<String, String> login, LongSupplier pingAction,
                 Runnable onRegister, Runnable onResetPassword) {
        super(new BorderLayout());
        this.pingAction = pingAction != null ? pingAction : () -> 3L;
        setBackground(STAGE_BG);

        // 顶部容器：4px 郑大绛红+深海蓝双色丝带 + 机构顶栏
        JPanel north = new JPanel(new BorderLayout());
        north.setBackground(WHITE);
        topRibbon = ribbon();
        north.add(topRibbon, BorderLayout.NORTH);

        topBar = new JPanel(new BorderLayout(16, 0));
        topBar.setBackground(WHITE);
        topBar.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(0, 0, 1, 0, Color.BLACK),
                gap(10, 26, 10, 26)));

        JPanel inst = panel(new FlowLayout(FlowLayout.LEADING, 10, 0));
        inst.add(emblemView("zzu-emblem.png", 26, false));
        inst.add(emblemView("csai-emblem.png", 26, false));
        JLabel instName = text("郑州大学 · 计算机与人工智能学院", 15.5f, true, INK);
        inst.add(instName);
        topBar.add(inst, BorderLayout.WEST);

        healthBadge = new DbHealthBadge(mode, this::probeHealth);
        JPanel rightWrap = panel(new GridBagLayout());
        rightWrap.add(healthBadge);
        topBar.add(rightWrap, BorderLayout.EAST);
        north.add(topBar, BorderLayout.CENTER);
        add(north, BorderLayout.NORTH);

        // 中央舞台（#FAFBFD 底色 + 超高清 4K 郑大校园天际线 PNG + 居中黑框锐角核验卡）
        stage = new JPanel(null) {
            @Override protected void paintComponent(Graphics graphics) {
                super.paintComponent(graphics);
                int w = getWidth(), h = getHeight();
                if (skyline == null || w < 860 || h < 340) return;
                int maxH = Math.round(h * 0.82f);
                double aspect = (double) skyline.getWidth() / skyline.getHeight();
                int drawW = w;
                int drawH = (int) Math.round(drawW / aspect);
                if (drawH > maxH) {
                    drawH = maxH;
                    drawW = (int) Math.round(drawH * aspect);
                }
                int drawX = (w - drawW) / 2;
                int drawY = h - drawH;
                Graphics2D g = smooth(graphics);
                try {
                    g.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, 0.46f));
                    drawImageHiDPI(g, "zzu-skyline-uhd.png", skyline, drawX, drawY, drawW, drawH);
                } finally {
                    g.dispose();
                }
            }

            @Override public void doLayout() {
                int sw = getWidth(), sh = getHeight();
                int cw = Math.min(386, Math.max(304, sw - 40));
                int ch = Math.max(418, card.getPreferredSize().height);
                int cx = (sw - cw) / 2;
                int cy = Math.max(14, (sh - ch) / 2 - 8);
                card.setBounds(cx, cy, cw, ch);
            }
        };
        stage.setBackground(STAGE_BG);

        // 居中纯白黑框登录卡（4px 4px 0 rgba(0,0,0,0.08) 锐角硬影 + 1.6px 纯黑描边）
        card = new JPanel(new BorderLayout()) {
            @Override protected void paintComponent(Graphics graphics) {
                Graphics2D g = smooth(graphics);
                try {
                    int w = getWidth() - 4, h = getHeight() - 4;
                    g.setColor(new Color(0, 0, 0, 22));
                    g.fillRect(4, 4, w, h);
                    g.setColor(WHITE);
                    g.fillRect(0, 0, w, h);
                    g.setColor(Color.BLACK);
                    g.setStroke(new BasicStroke(1.6f));
                    g.drawRect(0, 0, w - 1, h - 1);
                } finally {
                    g.dispose();
                }
            }
        };
        card.setOpaque(false);
        card.setBorder(gap(24, 28, 24, 32));

        JPanel head = panel(new BorderLayout(0, 4));
        head.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(0, 0, 1, 0, Color.BLACK),
                gap(0, 0, 12, 0)));
        head.add(text("校园快递驿站系统", 22f, true, INK), BorderLayout.NORTH);
        head.add(text("面向对象原理与语言 · 统一身份核验", 13f, true, INK), BorderLayout.SOUTH);
        card.add(head, BorderLayout.NORTH);

        JPanel form = panel(new GridBagLayout());
        form.setBorder(gap(16, 0, 0, 0));
        GridBagConstraints k = new GridBagConstraints();
        k.gridx = 0; k.fill = GridBagConstraints.HORIZONTAL;
        k.weightx = 1; k.insets = new Insets(0, 0, 0, 0);

        styleInput(account, "请输入学号或工作账号");
        account.putClientProperty("JTextField.showClearButton", true);
        styleInput(password, "请输入登录口令");

        addField(form, "学号 / 工作账号", account, k, 0);
        addField(form, "登录口令", password, k, 12);

        k.insets = new Insets(6, 0, 6, 0);
        hint.setPreferredSize(new Dimension(240, 18));
        hint.getAccessibleContext().setAccessibleName("登录提示");
        form.add(hint, k);

        submit = tactilePrimaryButton(SUBMIT, null, 3, () -> {
            String id = account.getText().strip();
            if (id.isEmpty()) { fail(account, "请输入学号或工作账号"); return; }
            char[] secret = password.getPassword();
            try {
                if (secret.length == 0) { fail(password, "请输入登录口令"); return; }
                busy(true);
                login.accept(id, new String(secret));
            } finally { Arrays.fill(secret, '\0'); }
        });
        submit.setFont(trackedFont(15f, true, 0.14f));
        submit.setPreferredSize(new Dimension(240, 45));
        submit.getAccessibleContext().setAccessibleName("登录");
        k.insets = new Insets(2, 0, 0, 0);
        form.add(submit, k);

        // 学生自助注册与邮箱找回密码入口行（保持登录卡干净紧凑，点击弹出独立模态窗）
        if (onRegister != null || onResetPassword != null) {
            JPanel regLeft = panel(new FlowLayout(FlowLayout.LEADING, 4, 0));
            if (onRegister != null) {
                regLeft.add(text("没有账号？", 12.5f, false, INK));
                registerBtn = linkButton("新同学注册", true, onRegister);
                registerBtn.setFont(font(12.5f, true));
                registerBtn.setForeground(CRIMSON);
                registerBtn.getAccessibleContext().setAccessibleName("新同学注册");
                regLeft.add(registerBtn);
            }
            authLinksRow.add(regLeft, BorderLayout.WEST);
            if (onResetPassword != null) {
                resetPwdBtn = linkButton("忘记密码？", true, onResetPassword);
                resetPwdBtn.setFont(font(12.5f, true));
                resetPwdBtn.setForeground(NAVY);
                resetPwdBtn.getAccessibleContext().setAccessibleName("忘记密码");
                authLinksRow.add(resetPwdBtn, BorderLayout.EAST);
            }
            k.insets = new Insets(10, 0, 0, 0);
            form.add(authLinksRow, k);
        }

        // 演示账号快捷填入链接行
        presetsRow.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(1, 0, 0, 0, DIVIDER),
                gap(10, 0, 0, 0)));
        presetsRow.add(text("快捷填入：", 12.5f, true, INK), BorderLayout.WEST);
        presetLinks.add(preset("学生 01", "20250001", "Student123"));
        presetLinks.add(preset("学生 02", "20250002", "Student123"));
        presetLinks.add(preset("站员", "staff", "Staff123"));
        presetLinks.add(preset("管理员", "admin", "Admin123"));
        presetsRow.add(presetLinks, BorderLayout.CENTER);
        k.insets = new Insets(11, 0, 0, 0);
        form.add(presetsRow, k);

        card.add(form, BorderLayout.CENTER);
        stage.add(card);
        add(stage, BorderLayout.CENTER);

        // 纯净底部署名栏（右侧唯一署名，左下零赘余标签）
        bottomBar = new JPanel(new BorderLayout());
        bottomBar.setBackground(WHITE);
        bottomBar.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(1, 0, 0, 0, Color.BLACK),
                gap(8, 26, 8, 26)));
        JPanel sign = panel(new FlowLayout(FlowLayout.TRAILING, 0, 0));
        sign.add(numLabel("@yangchanglele", 12.5f, true, INK));
        sign.add(text(" 杨常乐 · 软件工程（卓越工程师）", 12.5f, true, INK));
        sign.add(numLabel("1", 12.5f, true, INK));
        sign.add(text("班", 12.5f, true, INK));
        bottomBar.add(sign, BorderLayout.EAST);
        add(bottomBar, BorderLayout.SOUTH);

        account.addActionListener(e -> password.requestFocusInWindow());
        password.addActionListener(e -> submit.doClick());
        DocumentListener changes = new DocumentListener() {
            public void insertUpdate(DocumentEvent e) { resetHint(); }
            public void removeUpdate(DocumentEvent e) { resetHint(); }
            public void changedUpdate(DocumentEvent e) { resetHint(); }
        };
        account.getDocument().addDocumentListener(changes);
        password.getDocument().addDocumentListener(changes);
        probeHealth();
    }

    private void styleInput(JTextField field, String placeholder) {
        field.setFont(font(14f, false));
        field.setForeground(INK);
        field.setBackground(WHITE);
        field.putClientProperty("JTextField.placeholderText", placeholder);
        field.putClientProperty("FlatLaf.style", java.util.Map.of(
                "arc", 0,
                "borderWidth", 1.3f,
                "borderColor", Color.BLACK,
                "focusedBorderColor", CRIMSON));
    }

    private void addField(JPanel target, String caption, JTextField field, GridBagConstraints k, int above) {
        JLabel l = text(caption, 13.5f, true, INK);
        l.setLabelFor(field);
        field.getAccessibleContext().setAccessibleName(caption);
        field.setPreferredSize(new Dimension(240, 38));
        k.insets = new Insets(above, 0, 5, 0);
        target.add(l, k);
        k.insets = new Insets(0, 0, 0, 0);
        target.add(field, k);
    }

    private void probeHealth() {
        healthBadge.setChecking();
        new SwingWorker<Long, Void>() {
            @Override protected Long doInBackground() { return pingAction.getAsLong(); }
            @Override protected void done() {
                try { healthBadge.setStatus(get()); }
                catch (Exception e) { healthBadge.setStatus(-1); }
            }
        }.execute();
    }

    /** 供离线截图与演示直接设定实测延迟显示。 */
    void setHealthLatency(long ms) { healthBadge.setStatus(ms); }

    /** 供演示截图预设输入值。 */
    void prefill(String id, String secret) {
        account.setText(id);
        password.setText(secret);
    }

    private void busy(boolean flag) {
        submit.setEnabled(!flag);
        submit.setText(flag ? "正在验证…" : SUBMIT);
        account.setEditable(!flag);
        password.setEditable(!flag);
        if (registerBtn != null) registerBtn.setEnabled(!flag);
        if (resetPwdBtn != null) resetPwdBtn.setEnabled(!flag);
        for (Component c : presetLinks.getComponents()) c.setEnabled(!flag);
    }

    private void resetHint() {
        hint.setForeground(ALERT_RED);
        hint.setText(" ");
        hint.setToolTipText(null);
        account.putClientProperty("JComponent.outline", null);
        password.putClientProperty("JComponent.outline", null);
        account.setBackground(WHITE);
        password.setBackground(WHITE);
    }

    /** 注册或找回密码成功后回填学号并显示深绿确认提示。 */
    void prefillAndNotify(String id, String okMessage) {
        account.setText(id == null ? "" : id);
        password.setText("");
        resetHint();
        hint.setForeground(FOREST);
        hint.setText(okMessage);
        hint.setToolTipText(okMessage);
        password.requestFocusInWindow();
    }

    private void fail(JTextField field, String message) {
        resetHint();
        hint.setText(message);
        hint.setToolTipText(message);
        field.putClientProperty("JComponent.outline", "error");
        field.setBackground(ROW_OVERDUE);
        field.requestFocusInWindow();
        field.selectAll();
    }

    private JButton preset(String label, String id, String secret) {
        JButton b = linkButton(label, true, () -> {
            account.setText(id);
            password.setText(secret);
            resetHint();
            password.requestFocusInWindow();
            password.selectAll();
        });
        b.setFont(font(12.5f, true));
        b.setToolTipText("填入账号 " + id);
        b.getAccessibleContext().setAccessibleDescription("填入账号 " + id);
        return b;
    }

    void error(String detail) { busy(false); fail(password, detail); }

    @Override public void addNotify() {
        super.addNotify();
        SwingUtilities.invokeLater(account::requestFocusInWindow);
    }
}
