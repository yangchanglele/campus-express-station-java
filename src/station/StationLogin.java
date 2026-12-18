package station;

import javax.swing.*;
import javax.swing.event.*;
import java.awt.*;
import java.util.Arrays;
import java.util.function.BiConsumer;
import static station.StationStyle.*;

/** 桌面端账号登录面板。取消装饰插画分栏，采用紧凑的业务工位登录框。 */
final class StationLogin extends JPanel {
    private static final String SUBMIT = "登录";
    private final JTextField account = new JTextField();
    private final JPasswordField password = new JPasswordField();
    private final JLabel hint = text(" ", 13, false, RED);
    private final JButton submit;
    private final JPanel sheet;
    private final JPanel presets = panel(new GridLayout(1, 4, 6, 0));

    StationLogin(String mode, BiConsumer<String, String> login) {
        super(null);
        setBackground(BG);

        sheet = new JPanel(new BorderLayout());
        sheet.setBackground(WHITE);
        sheet.setBorder(BorderFactory.createLineBorder(EDGE, 1));

        // 顶部系统标识与当前连接的数据源栏
        JPanel top = new JPanel(new BorderLayout(0, 6));
        top.setBackground(HEAD);
        top.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(3, 0, 0, 0, TEAL),
                BorderFactory.createCompoundBorder(
                        BorderFactory.createMatteBorder(0, 0, 1, 0, RULE),
                        gap(16, 28, 14, 28))));
        JPanel brand = panel(new BorderLayout(10, 0));
        JLabel title = text("校园快递驿站管理系统", 19, true, INK);
        title.setIcon(icon("logo", TEAL, 22));
        title.setIconTextGap(9);
        brand.add(title, BorderLayout.WEST);
        top.add(brand, BorderLayout.NORTH);
        JPanel sub = panel(new BorderLayout());
        sub.add(text("包裹入库、委托代取与核验出库", 13, false, DIM), BorderLayout.WEST);
        JLabel envTag = text(mode.replace(" · ", " / "), 12, true, FOREST);
        sub.add(envTag, BorderLayout.EAST);
        top.add(sub, BorderLayout.SOUTH);
        sheet.add(top, BorderLayout.NORTH);

        // 中部登录表单
        JPanel form = panel(new GridBagLayout());
        form.setBorder(gap(18, 28, 14, 28));
        GridBagConstraints k = new GridBagConstraints();
        k.gridx = 0; k.fill = GridBagConstraints.HORIZONTAL;
        k.weightx = 1; k.insets = new Insets(0, 0, 0, 0);

        account.putClientProperty("JTextField.placeholderText", "请输入学号或工作账号");
        password.putClientProperty("JTextField.placeholderText", "请输入登录密码");
        account.putClientProperty("JTextField.showClearButton", true);

        field(form, "登录账号", account, k, 2);
        field(form, "登录密码", password, k, 12);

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
        submit.setPreferredSize(new Dimension(240, 38));
        submit.getAccessibleContext().setAccessibleName("登录");
        k.insets.top = 3;
        form.add(submit, k);
        sheet.add(form, BorderLayout.CENTER);

        // 底部低调的测试账号填入栏
        JPanel foot = new JPanel(new BorderLayout(0, 7));
        foot.setBackground(HEAD);
        foot.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(1, 0, 0, 0, RULE), gap(12, 28, 16, 28)));
        foot.add(text("预置账号填入（修改过密码的账号请手动输入新密码）", 12, false, DIM), BorderLayout.NORTH);
        presets.add(preset("学生 01", "20250001", "Student123"));
        presets.add(preset("学生 02", "20250002", "Student123"));
        presets.add(preset("站员", "staff", "Staff123"));
        presets.add(preset("管理员", "admin", "Admin123"));
        foot.add(presets, BorderLayout.CENTER);
        sheet.add(foot, BorderLayout.SOUTH);

        add(sheet);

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

    private void field(JPanel target, String caption, JTextField field, GridBagConstraints k, int above) {
        JLabel l = text(caption, 13, true, INK);
        l.setLabelFor(field);
        field.getAccessibleContext().setAccessibleName(caption);
        field.setPreferredSize(new Dimension(240, 38));
        k.insets.top = above; target.add(l, k);
        k.insets.top = 5; target.add(field, k);
    }

    @Override public void doLayout() {
        int w = Math.min(436, Math.max(320, getWidth() - 40));
        int h = Math.min(442, Math.max(380, sheet.getPreferredSize().height));
        sheet.setBounds((getWidth() - w) / 2, Math.max(12, (getHeight() - h) / 2), w, h);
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
        b.setFont(font(12, false)); b.setMargin(new Insets(4, 2, 4, 2));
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
