package station;

import station.Models.*;
import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import java.awt.*;
import java.awt.event.FocusAdapter;
import java.awt.event.FocusEvent;
import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;
import static station.StationStyle.*;
import static station.StationFrame.date;
import static station.StationFrame.yuan;

/**
 * 业务表单与详情弹窗（含双栏核验出库窗、委托代取、基础资料维护与改密）。
 * 表单只收集输入并展示预估值，最终的权限、状态和费用由 StationService 复核。
 */
final class StationDialogs {
    private final StationFrame frame;
    StationDialogs(StationFrame frame) { this.frame = frame; }

    private static JTextField field(String value, String hint) {
        JTextField t = new JTextField(value);
        t.putClientProperty("JTextField.placeholderText", hint);
        t.setFont(font(13.5f, false));
        t.setForeground(INK);
        t.setBackground(WHITE);
        t.putClientProperty("FlatLaf.style", Map.of(
                "arc", 0, "borderWidth", 1.25f, "borderColor", Color.BLACK, "focusedBorderColor", CRIMSON));
        return t;
    }

    private static JPasswordField secret(String hint) {
        JPasswordField f = new JPasswordField();
        f.putClientProperty("JTextField.placeholderText", hint);
        f.setFont(font(13.5f, false));
        f.setForeground(INK);
        f.setBackground(WHITE);
        f.putClientProperty("FlatLaf.style", Map.of(
                "arc", 0, "borderWidth", 1.25f, "borderColor", Color.BLACK, "focusedBorderColor", CRIMSON));
        return f;
    }

    private static JTextField id(String value, String hint) {
        JTextField field = field(value, hint);
        field.setEditable(value == null);
        return field;
    }

    private static String identifier(JTextField field, int max, String label) {
        String s = field.getText().strip();
        if (s.isEmpty()) return "请填写" + label;
        if (s.length() > max) return label + "最多 " + max + " 位";
        return s.matches("[A-Za-z0-9_-]+") ? null : label + "仅支持字母、数字、下划线和短横线";
    }

    private static String name(JTextField field, int max, String label) {
        String s = field.getText().strip();
        return s.isEmpty() || s.length() > max ? label + "应为 1 至 " + max + " 个字符" : null;
    }

    private static String password(JPasswordField field, boolean optional) {
        String s = new String(field.getPassword());
        if (optional && s.isEmpty()) return null;
        return s.isBlank() || s.length() < 6 || s.length() > 64 ? "密码须为 6 至 64 位，不能全为空格" : null;
    }

    private User studentById(String id) {
        return frame.data.users().stream().filter(u -> u.active() && u.isStudent()
                && u.id().equalsIgnoreCase(id.strip())).findFirst().orElse(null);
    }

    private record Choice(String key, String label) {
        @Override public String toString() { return label; }
    }

    private JComboBox<Choice> choices(String selected, boolean activeOnly) {
        JComboBox<Choice> list = new JComboBox<>();
        list.setFont(font(13.5f, true));
        list.setForeground(INK);
        list.setBackground(WHITE);
        list.putClientProperty("FlatLaf.style", Map.of(
                "arc", 0, "borderWidth", 1.25f, "borderColor", Color.BLACK, "focusedBorderColor", CRIMSON));
        for (Kind k : frame.data.kinds()) if (k.active() || !activeOnly) {
            Choice item = new Choice(k.id(), k.name() + "   /   " + k.id() + (k.active() ? "" : "（已停用）"));
            list.addItem(item);
            if (Objects.equals(selected, k.id())) list.setSelectedItem(item);
        }
        return list;
    }

    private static JTextArea value(String value, int width) {
        JTextArea t = new JTextArea(value == null || value.isBlank() ? "—" : value);
        t.setLineWrap(true); t.setWrapStyleWord(true);
        t.setEditable(false); t.setOpaque(false);
        t.setFocusTraversalKeys(KeyboardFocusManager.FORWARD_TRAVERSAL_KEYS, null);
        t.setFocusTraversalKeys(KeyboardFocusManager.BACKWARD_TRAVERSAL_KEYS, null);
        t.setFont(font(13.5f, true)); t.setForeground(INK); t.setBorder(null);
        t.setSize(width, Short.MAX_VALUE);
        t.setPreferredSize(new Dimension(width, t.getPreferredSize().height));
        return t;
    }

    /** 虚线底边详情键值行。 */
    private static JPanel dashedDetailRow(String key, String val, int width) {
        String safe = (val == null || val.isBlank()) ? "—" : val;
        JPanel row = new JPanel(new BorderLayout(12, 0)) {
            @Override protected void paintComponent(Graphics graphics) {
                super.paintComponent(graphics);
                Graphics2D g = smooth(graphics);
                try {
                    g.setColor(RULE);
                    g.setStroke(new BasicStroke(1f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER, 10f, new float[]{3f, 3f}, 0f));
                    g.drawLine(0, getHeight() - 1, getWidth(), getHeight() - 1);
                } finally {
                    g.dispose();
                }
            }
        };
        row.setOpaque(false);
        row.setAlignmentX(Component.LEFT_ALIGNMENT);
        row.setMaximumSize(new Dimension(Integer.MAX_VALUE, 36));
        row.setBorder(gap(5, 0, 6, 0));
        JLabel kLbl = text(key, 13.5f, true, INK);
        row.add(kLbl, BorderLayout.WEST);

        boolean pureNum = digits(14f, true).canDisplayUpTo(safe) == -1;
        if (safe.length() <= 28) {
            JLabel vLbl = new JLabel(safe, SwingConstants.RIGHT);
            vLbl.setFont(pureNum ? digits(14f, true) : font(13.5f, true));
            vLbl.setForeground(INK);
            vLbl.getAccessibleContext().setAccessibleName(key);
            row.add(vLbl, BorderLayout.EAST);
        } else {
            JTextArea area = value(safe, Math.max(160, width - 110));
            area.getAccessibleContext().setAccessibleName(key);
            row.add(area, BorderLayout.CENTER);
        }
        return row;
    }

    /** 高亮提示条（用于取件码与应收金额核对）。 */
    private static JPanel yellowHighlight(String title, String content, boolean isNumeric) {
        JPanel box = new JPanel(new BorderLayout(10, 0));
        box.setBackground(MARKER);
        box.setAlignmentX(Component.LEFT_ALIGNMENT);
        box.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(Color.BLACK, 1),
                gap(9, 12, 9, 12)));
        box.add(text(title, 13.5f, true, INK), BorderLayout.WEST);
        JLabel val = new JLabel(content);
        Font numFont = digits(20f, true);
        val.setFont(isNumeric && content != null && numFont.canDisplayUpTo(content) == -1 ? numFont : font(15.5f, true));
        val.setForeground(isNumeric ? ALERT_RED : INK);
        val.getAccessibleContext().setAccessibleName(title);
        box.add(val, BorderLayout.EAST);
        return box;
    }

    /** 表单辅助提示盒。 */
    private static JPanel tipBox(String content, int width) {
        JPanel box = new JPanel(new BorderLayout());
        box.setBackground(STAGE_BG);
        box.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(Color.BLACK, 1),
                gap(8, 10, 8, 10)));
        JTextArea note = value(content, Math.max(180, width - 24));
        note.setFont(font(12.5f, false));
        note.setForeground(INK);
        note.setFocusable(false);
        box.add(note, BorderLayout.CENTER);
        return box;
    }

    /** 表单保留原控件，校验不通过时不关闭窗口，也不抹掉已经填写的内容。 */
    private final class Form extends JPanel {
        private final GridBagConstraints k = new GridBagConstraints();
        private final int width;
        private final Map<JComponent, Supplier<String>> rules = new LinkedHashMap<>();
        private final JLabel error = text(" ", 13f, true, ALERT_RED);
        private JComponent first, invalid;

        Form() {
            this(Math.min(448, Math.max(300, frame.getWidth() - 90)));
        }

        Form(int width) {
            super(new GridBagLayout());
            this.width = width;
            setBackground(WHITE);
            setBorder(gap(2, 6, 2, 6));
            k.gridy = 0; k.gridx = 0; k.weightx = 1;
            k.fill = GridBagConstraints.HORIZONTAL;
        }

        private void line(Component content, int above, int below) {
            k.insets = new Insets(above, 0, below, 0);
            add(content, k); k.gridy++;
        }

        void addRow(String label, JComponent input) {
            JPanel caption = panel(new FlowLayout(FlowLayout.LEADING, 0, 0));
            JLabel name = text(label, 13f, true, INK);
            name.setLabelFor(input);
            caption.add(name);
            input.getAccessibleContext().setAccessibleName(label);
            if (input instanceof JTextField field && !field.isEditable()) {
                field.setBackground(SURFACE_SUBTLE);
                field.setForeground(INK);
            } else if (first == null) {
                first = input;
            }
            if (input instanceof JCheckBox box) {
                box.setOpaque(false);
                box.setForeground(INK);
                box.setFont(font(13.5f, true));
                box.putClientProperty("FlatLaf.style", Map.of(
                        "icon.selectedBorderColor", Color.BLACK, "icon.checkmarkColor", WHITE,
                        "icon.selectedBackground", CSAI_NAVY, "icon.focusColor", CRIMSON));
                box.getAccessibleContext().setAccessibleName(box.getText());
                line(box, 8, 2);
            } else {
                if (input instanceof JTextField t && t.isEditable() && !label.contains("选填")) {
                    caption.add(text(" *", 13f, true, ALERT_RED));
                    input.getAccessibleContext().setAccessibleName(label + "，必填");
                }
                line(caption, k.gridy == 0 ? 0 : 8, 4);
                input.setPreferredSize(new Dimension(width, 36));
                line(input, 0, 0);
            }
            input.addFocusListener(new FocusAdapter() {
                @Override public void focusGained(FocusEvent e) {
                    input.scrollRectToVisible(new Rectangle(0, -24, input.getWidth(), input.getHeight() + 28));
                }
            });
        }

        void label(String title, String content) {
            line(dashedDetailRow(title, content, width), 0, 0);
        }

        void highlight(String title, JComponent detail) {
            JPanel box = new JPanel(new BorderLayout(10, 0));
            box.setBackground(MARKER);
            box.setBorder(BorderFactory.createCompoundBorder(
                    BorderFactory.createLineBorder(Color.BLACK, 1),
                    gap(9, 12, 9, 12)));
            detail.setForeground(INK);
            detail.getAccessibleContext().setAccessibleName(title);
            box.add(text(title, 13.5f, true, INK), BorderLayout.WEST);
            box.add(detail, BorderLayout.EAST);
            line(box, 8, 4);
        }

        void number(String title, String content) {
            line(yellowHighlight(title, content, true), 8, 4);
        }

        void tip(String content) {
            line(tipBox(content, width), 10, 0);
        }

        void rule(JComponent field, Supplier<String> validate) {
            rules.put(field, validate);
            if (field instanceof JComboBox<?> box) {
                box.addActionListener(e -> { if (invalid == box) showError(box, validate.get()); });
            } else if (field instanceof JTextField t) {
                t.addFocusListener(new FocusAdapter() {
                    @Override public void focusLost(FocusEvent e) {
                        if (!e.isTemporary() && t.isShowing() && invalid == null) showError(t, validate.get());
                    }
                });
                t.getDocument().addDocumentListener(new DocumentListener() {
                    private void changed() { if (invalid == t) showError(t, validate.get()); }
                    public void insertUpdate(DocumentEvent e) { changed(); }
                    public void removeUpdate(DocumentEvent e) { changed(); }
                    public void changedUpdate(DocumentEvent e) { changed(); }
                });
            }
        }

        private void showError(JComponent field, String problem) {
            if (invalid != null) {
                invalid.putClientProperty("JComponent.outline", null);
                invalid.getAccessibleContext().setAccessibleDescription(null);
            }
            invalid = problem == null ? null : field;
            error.setText(problem == null ? " " : problem);
            if (invalid != null) {
                invalid.putClientProperty("JComponent.outline", ALERT_RED);
                invalid.getAccessibleContext().setAccessibleDescription(problem);
            }
        }

        private boolean validInput() {
            for (var entry : rules.entrySet()) {
                String problem = entry.getValue().get();
                if (problem == null) continue;
                showError(entry.getKey(), problem);
                invalid.requestFocusInWindow();
                return false;
            }
            return true;
        }

        private JOptionPane option(String action, boolean editing) {
            JPanel body = panel(new BorderLayout(0, 6));
            int maxHeight = Math.min(540, Math.max(240, frame.getHeight() - 140));
            if (getPreferredSize().height > maxHeight) {
                JScrollPane scroll = new JScrollPane(this, ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED,
                        ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
                scroll.setPreferredSize(new Dimension(getPreferredSize().width + 16, maxHeight));
                scroll.setBorder(null);
                scroll.getVerticalScrollBar().setUnitIncrement(24);
                body.add(scroll);
            } else body.add(this);
            if (!rules.isEmpty()) {
                error.setBorder(gap(2, 6, 0, 6));
                body.add(error, BorderLayout.SOUTH);
            }
            JOptionPane pane = new JOptionPane(body, JOptionPane.PLAIN_MESSAGE, JOptionPane.DEFAULT_OPTION);
            pane.setBackground(WHITE);
            JButton save = button(action, null, true, () -> { if (validInput()) pane.setValue(action); });
            JButton cancel = button("取消", null, false, () -> pane.setValue("取消"));
            cancel.setPreferredSize(new Dimension(72, 34));
            pane.setOptions(editing ? new Object[]{cancel, save} : new Object[]{save});
            pane.setInitialValue(save);
            pane.addHierarchyListener(e -> {
                if (!pane.isShowing()) return;
                SwingUtilities.invokeLater(() -> {
                    if (!pane.isShowing()) return;
                    pane.getRootPane().setDefaultButton(save);
                    (first == null ? save : first).requestFocusInWindow();
                });
            });
            return pane;
        }

        boolean confirm(String title, String action) {
            JOptionPane pane = option(action, true);
            frame.present.accept(title, pane);
            return action.equals(pane.getValue());
        }

        void showInfo(String title) {
            frame.present.accept(title, option("关闭", false));
        }
    }

    void info(String title, String... pairs) {
        Form f = new Form();
        for (int i = 0; i < pairs.length; i += 2) f.label(pairs[i], pairs[i + 1]);
        f.showInfo(title);
    }

    void parcel(Parcel p) {
        Form f = new Form();
        f.label("运单号", p.tracking());
        f.label("收件人", frame.who(p.studentId()));
        f.label("类型及货位", frame.kind(p.kindId()) + "   /   " + p.slotId());
        if (frame.student() && p.waiting()) f.number("有效取件码", p.code());
        f.label("代取人", frame.who(p.delegateId()));
        f.label("入库时间", date(p.arrived()));
        f.label("免费截止", date(p.deadline()));
        f.label("入库时标准", "免费 " + p.freeHours() + " 小时，超时 " + yuan(p.dailyCents()) + " / 天");
        if (!p.waiting()) {
            f.label("实际取件人", frame.who(p.pickerId()));
            f.label("出库时间", date(p.picked()));
        }
        f.number(p.waiting() ? "预估费用" : "实收费用", yuan(frame.fee(p)));
        if (p.waiting()) f.tip("从免费截止时间起，每满或不足 24 小时计 1 天。金额以实际出库时核算为准。");
        f.showInfo("包裹详情");
    }

    void password() {
        Form f = new Form();
        JPasswordField old = secret(""), first = secret("6 至 64 位"), second = secret("");
        f.label("当前账号", frame.actor.id());
        f.addRow("原密码", old); f.addRow("新密码", first); f.addRow("确认新密码", second);
        f.rule(old, () -> old.getPassword().length == 0 ? "请填写原密码" : null);
        f.rule(first, () -> java.util.Arrays.equals(old.getPassword(), first.getPassword())
                ? "新密码不能与原密码相同" : password(first, false));
        f.rule(second, () -> java.util.Arrays.equals(first.getPassword(), second.getPassword())
                ? null : "两次输入的新密码不一致，请重新确认");
        if (!f.confirm("修改密码", "保存密码")) return;
        String previous = new String(old.getPassword()), next = new String(first.getPassword());
        frame.write(() -> { frame.service.changePassword(frame.actor, previous, next); return "密码已更新，请使用新密码登录。"; });
    }

    void receive() {
        Form f = new Form();
        JTextField tracking = field("", "例如 SF123456789 或 XY20261218");
        JTextField student = field("", "例如 20250001");
        JComboBox<Choice> types = choices("NORMAL", true);
        if (types.getItemCount() == 0) { frame.warn("请先启用至少一种快递类型"); return; }
        f.addRow("运单号", tracking); f.addRow("收件学号", student); f.addRow("快递类型", types);
        f.rule(tracking, () -> {
            String problem = identifier(tracking, 40, "运单号");
            if (problem != null) return problem;
            return frame.data.parcels().stream().anyMatch(p -> p.tracking().equalsIgnoreCase(tracking.getText().strip()))
                    ? "此运单号已登记，请核对包裹" : null;
        });
        f.rule(student, () -> studentById(student.getText()) == null ? "请填写已启用的收件学生学号" : null);

        JLabel rate = text("", 13f, true, INK);
        rate.setOpaque(true);
        rate.setBackground(ICE);
        rate.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(Color.BLACK, 1), gap(7, 10, 7, 10)));
        Runnable refreshRate = () -> frame.data.kinds().stream()
                .filter(k -> k.id().equals(((Choice) types.getSelectedItem()).key())).findFirst()
                .ifPresent(k -> rate.setText("免费 " + k.freeHours() + " 小时，超时每天 " + yuan(k.dailyCents())));
        types.addActionListener(e -> refreshRate.run());
        refreshRate.run();
        f.line(rate, 8, 0);
        f.tip("系统将优先选择当前较空闲货区的可用货位，入库后自动向收件人发送取件通知。");
        if (!f.confirm("入库上架", "确认入库")) return;
        String number = tracking.getText(), owner = student.getText(), type = ((Choice) types.getSelectedItem()).key();
        frame.write(() -> {
            Parcel saved = frame.service.receive(frame.actor, number, owner, type);
            return "运单  " + saved.tracking() + "  已入库\n货位  " + saved.slotId() + "       取件码  " + saved.code()
                    + "\n免费截止  " + date(saved.deadline()) + "\n已向 " + saved.studentId() + " 发送站内通知。";
        });
    }

    private boolean waiting(Parcel p) {
        if (p.waiting()) return true;
        frame.warn("该包裹已出库。"); return false;
    }

    /** 双栏核验出库窗（左栏展示包裹凭证与应收金额，右栏录入取件人学号与取件码）。 */
    void checkout(Parcel p) {
        if (!waiting(p)) return;
        int amount = frame.fee(p);
        Form f = new Form(656);

        JTextField picker = field("", "核验学生证上的学号");
        JTextField code = field("", "输入 6 位数字取件码");
        picker.setPreferredSize(new Dimension(280, 36));
        code.setPreferredSize(new Dimension(280, 36));
        f.first = picker;

        // 左栏：包裹核对信息（#F8FAFC 底色 + 右侧 1px 纯黑竖线）
        JPanel left = new JPanel();
        left.setBackground(SURFACE_SUBTLE);
        left.setLayout(new BoxLayout(left, BoxLayout.Y_AXIS));
        left.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(0, 0, 0, 1, Color.BLACK),
                gap(14, 16, 14, 16)));
        left.add(columnTag("包裹核对信息"));
        left.add(Box.createVerticalStrut(8));
        left.add(dashedDetailRow("运单号", p.tracking(), 310));
        left.add(dashedDetailRow("货位 / 类型", p.slotId() + " · " + frame.kind(p.kindId()), 310));
        left.add(dashedDetailRow("收件人", frame.who(p.studentId()), 310));
        left.add(dashedDetailRow("代取人", frame.who(p.delegateId()), 310));
        left.add(dashedDetailRow("免费截止", date(p.deadline()), 310));
        left.add(dashedDetailRow("收费标准", "免费 " + p.freeHours() + " 小时 · 超期 " + yuan(p.dailyCents()) + "/天", 310));
        left.add(Box.createVerticalStrut(12));
        JPanel money = yellowHighlight("本次应收金额", yuan(amount), true);
        money.setMaximumSize(new Dimension(Integer.MAX_VALUE, 46));
        left.add(money);

        // 右栏：取件人信息核验（纯白底色）
        JPanel right = new JPanel();
        right.setBackground(WHITE);
        right.setLayout(new BoxLayout(right, BoxLayout.Y_AXIS));
        right.setBorder(gap(14, 16, 14, 16));
        right.add(columnTag("取件人信息核验"));
        right.add(Box.createVerticalStrut(10));
        right.add(labeledInput("实际取件人学号", picker));
        right.add(Box.createVerticalStrut(12));
        right.add(labeledInput("6 位有效取件码", code));
        right.add(Box.createVerticalStrut(14));
        JPanel tip = tipBox("请当面核对取件人学生证学号及应收费用。确认出库后，系统将自动完成核销、登记实收金额并释放对应货位（费用由现场收取，暂不支持线上支付）。", 290);
        tip.setAlignmentX(Component.LEFT_ALIGNMENT);
        right.add(tip);
        right.add(Box.createVerticalGlue());

        JPanel split = new JPanel(new GridLayout(1, 2, 0, 0));
        split.setBackground(WHITE);
        split.setBorder(BorderFactory.createLineBorder(Color.BLACK, 1));
        split.setPreferredSize(new Dimension(656, 326));
        split.add(left);
        split.add(right);

        f.line(split, 2, 2);
        f.rule(picker, () -> {
            String id = picker.getText().strip();
            return p.canPickup(id) ? null : "请核对学生证，取件人须为收件人或有效代取人";
        });
        f.rule(code, () -> code.getText().strip().matches("[0-9]{6}") ? null : "请填写 6 位数字取件码");

        if (!f.confirm("核验出库", amount > 0 ? "确认收款并出库" : "确认出库")) return;
        String actual = picker.getText(), token = code.getText();
        frame.write(() -> {
            int collected = frame.service.checkout(frame.actor, p.tracking(), token, actual, amount);
            return "运单 " + p.tracking() + " 已出库，实收 " + yuan(collected) + "。\n货位 " + p.slotId() + " 已释放。";
        });
    }

    private static JPanel columnTag(String title) {
        JPanel head = new JPanel(new BorderLayout());
        head.setOpaque(false);
        head.setAlignmentX(Component.LEFT_ALIGNMENT);
        head.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(0, 0, 1, 0, Color.BLACK), gap(0, 0, 6, 0)));
        head.add(text(title, 12.5f, true, INK), BorderLayout.WEST);
        head.setMaximumSize(new Dimension(Integer.MAX_VALUE, 26));
        return head;
    }

    private static JPanel labeledInput(String caption, JTextField input) {
        JPanel block = new JPanel(new BorderLayout(0, 5));
        block.setOpaque(false);
        block.setAlignmentX(Component.LEFT_ALIGNMENT);
        JPanel lbl = panel(new FlowLayout(FlowLayout.LEADING, 0, 0));
        lbl.add(text(caption, 13f, true, INK));
        lbl.add(text(" *", 13f, true, ALERT_RED));
        input.getAccessibleContext().setAccessibleName(caption + "，必填");
        block.add(lbl, BorderLayout.NORTH);
        block.add(input, BorderLayout.CENTER);
        block.setMaximumSize(new Dimension(Integer.MAX_VALUE, 62));
        return block;
    }

    void delegate(Parcel p) {
        if (!waiting(p)) return;
        Form f = new Form();
        f.label("运单号", p.tracking());
        JTextField student = field("", "例如 20250002");
        if (p.delegateId() != null) f.label("原代取人", frame.who(p.delegateId()));
        f.addRow("代取人学号", student);
        f.rule(student, () -> {
            User target = studentById(student.getText());
            if (target == null || target.id().equals(frame.actor.id())) return "请填写另一名已启用学生的学号";
            return target.id().equals(p.delegateId()) ? "该同学已是当前代取人，请核对学号" : null;
        });
        f.tip("请在下一步核对姓名。代取人将收到包含取件码的站内通知，变更委托时原取件码失效。");
        while (f.confirm("委托代取", "核对姓名")) {
            String id = student.getText().strip();
            User target = studentById(id);
            if (target == null || target.id().equals(frame.actor.id())) { frame.warn("请填写另一名有效学生的学号。"); continue; }
            Form review = new Form();
            review.label("运单号", p.tracking());
            review.highlight("授权给", value(frame.who(target.id()), review.width - 115));
            review.tip(p.delegateId() == null ? "确认后，代取人将收到取件码。"
                    : "确认后，原取件码失效。新代取人将收到新的取件码。");
            if (!review.confirm("核对代取人", "确认委托")) continue;
            frame.write(() -> {
                frame.service.delegate(frame.actor, p.id(), target.id());
                return "已授权 " + target.name() + " 代取，站内通知已发送。";
            });
            break;
        }
    }

    void revoke(Parcel p) {
        if (!waiting(p)) return;
        if (p.delegateId() == null) { frame.warn("当前包裹没有委托。"); return; }
        Form f = new Form(); f.label("运单号", p.tracking()); f.label("代取人", frame.who(p.delegateId()));
        f.tip("撤销将使原取件码失效。新码可在“我的包裹”中查看。");
        if (f.confirm("撤销委托", "确认撤销")) frame.write(() -> {
            frame.service.delegate(frame.actor, p.id(), null);
            return "委托已撤销，取件码已更新。";
        });
    }

    void student(User current) {
        boolean create = current == null;
        Form f = new Form();
        JTextField id = id(create ? null : current.id(), "例如 20250016"), name = field(create ? "" : current.name(), "");
        JTextField phone = field(create ? "" : current.phone(), "11 位手机号");
        JTextField email = field(create ? "" : current.email(), "例如 1265466664@qq.com");
        JPasswordField pass = secret(create ? "6 至 64 位" : "留空保留原密码");
        JCheckBox active = new JCheckBox("启用学生账号", create || current.active());
        f.addRow("学号", id); f.addRow("姓名", name); f.addRow("联系电话（选填）", phone);
        f.addRow("提醒邮箱（选填）", email);
        f.addRow(create ? "初始密码" : "重置密码（选填）", pass); f.addRow("状态", active);
        if (create) f.rule(id, () -> frame.data.users().stream().anyMatch(u -> u.id().equalsIgnoreCase(id.getText().strip()))
                ? "该学号或账号已存在，请核对学号" : identifier(id, 32, "学号"));
        f.rule(name, () -> name(name, 40, "姓名"));
        f.rule(phone, () -> phone.getText().strip().matches("(?:[0-9]{11})?") ? null : "请输入 11 位手机号或留空");
        f.rule(email, () -> {
            String s = email.getText().strip();
            return s.isEmpty() || s.matches("^[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}$") ? null : "请输入有效邮箱地址或留空";
        });
        f.rule(pass, () -> password(pass, !create));
        if (!f.confirm(create ? "新增学生" : "编辑学生", "保存")) return;
        User u = new User(id.getText(), name.getText(), "STUDENT", phone.getText(), email.getText(), active.isSelected());
        String password = new String(pass.getPassword());
        frame.write(() -> { frame.service.saveStudent(frame.actor, u, password, create); return "学生信息已保存。"; });
    }

    /** QQ 邮箱发件通道配置窗（统一默认 1265466664@qq.com @ smtp.qq.com:465，支持测试发信）。 */
    void mailConfig() {
        MailConfig cur = frame.service.getMailConfig();
        Form f = new Form(480);
        JTextField host = field(cur.host(), "smtp.qq.com");
        JTextField port = field(String.valueOf(cur.port()), "465");
        JTextField from = field(cur.fromAddress(), MailConfig.DEFAULT_SENDER);
        JPasswordField auth = secret(cur.isConfigured() ? "已配置授权码（留空保持不变）" : "请输入 16 位 QQ 邮箱 SMTP 授权码");
        JTextField lead = field(String.valueOf(cur.leadHours()), "1 至 72 小时，默认 2");
        JTextField interval = field(String.valueOf(cur.scanIntervalSec()), "10 至 3600 秒，默认 60");
        JCheckBox autoScan = new JCheckBox("开启后台守护线程定时自动巡检到期包裹", cur.autoEnabled());
        JCheckBox saveLocal = new JCheckBox("同时保存到本机用户主目录私有配置（不写入项目源码）", false);
        JTextField testTo = field(cur.fromAddress(), "测试收件邮箱，如 1265466664@qq.com");
        JCheckBox sendTest = new JCheckBox("保存后立即发送一封测试邮件验证通道", false);

        f.addRow("SMTP 服务器", host);
        f.addRow("SMTPS 端口", port);
        f.addRow("发件 QQ 邮箱", from);
        f.addRow("QQ 邮箱授权码（选填）", auth);
        f.addRow("提前提醒窗口（小时）", lead);
        f.addRow("巡检周期（秒）", interval);
        f.addRow("后台巡检", autoScan);
        f.addRow("本地持久化", saveLocal);
        f.addRow("测试收件邮箱（选填）", testTo);
        f.addRow("通道核验", sendTest);
        f.tip("授权码与 Hub 站通用：QQ 邮箱 → 设置 → 账户 → 开启 POP3/SMTP 服务获取 16 位授权码。密码仅驻留内存或用户主目录，绝不写入仓库。");

        f.rule(host, () -> host.getText().strip().isEmpty() ? "请填写 SMTP 服务器主机" : null);
        f.rule(port, () -> {
            String s = port.getText().strip();
            return s.matches("[0-9]{1,5}") && Integer.parseInt(s) >= 1 && Integer.parseInt(s) <= 65535 ? null : "端口须为 1 至 65535";
        });
        f.rule(from, () -> from.getText().strip().matches("^[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}$") ? null : "请填写有效的发件 QQ 邮箱");
        f.rule(lead, () -> {
            String s = lead.getText().strip();
            return s.matches("[0-9]{1,2}") && Integer.parseInt(s) >= 1 && Integer.parseInt(s) <= 72 ? null : "提前提醒窗口应为 1 至 72 小时";
        });
        f.rule(interval, () -> {
            String s = interval.getText().strip();
            return s.matches("[0-9]{2,4}") && Integer.parseInt(s) >= 10 && Integer.parseInt(s) <= 3600 ? null : "巡检周期应为 10 至 3600 秒";
        });

        if (!f.confirm("QQ 邮箱提醒配置", "保存配置")) return;
        String sender = from.getText().strip();
        String passText = new String(auth.getPassword()).strip();
        MailConfig next = new MailConfig(
                host.getText().strip(), Integer.parseInt(port.getText().strip()),
                sender, passText, sender, MailConfig.DEFAULT_FROM_NAME,
                Integer.parseInt(lead.getText().strip()), autoScan.isSelected(),
                Integer.parseInt(interval.getText().strip()));
        boolean persist = saveLocal.isSelected();
        boolean doTest = sendTest.isSelected();
        String testTarget = testTo.getText().strip();
        frame.write(() -> {
            frame.service.updateMailConfig(frame.actor, next, persist);
            if (doTest) {
                return "配置已保存。\n" + frame.service.sendTestEmail(frame.actor, testTarget.isEmpty() ? sender : testTarget);
            }
            return "QQ 邮箱提醒配置已更新：\n" + frame.service.getMailConfig().maskedSummary();
        });
    }

    /** 批量扫描即将超时与已超时包裹，经由 wait/notifyAll 生产者-消费者队列异步发信。 */
    void triggerExpiryBatch() {
        MailConfig mc = frame.service.getMailConfig();
        Form f = new Form(460);
        f.label("发件通道", mc.maskedSummary());
        f.label("扫描范围", "全部已超时及 " + mc.leadHours() + " 小时内即将到期在库包裹");
        f.label("去重机制", "可空唯一键 dedupe_key（同阶段已送达自动跳过）");
        f.tip(mc.isConfigured()
                ? "确认后将把待提醒包裹压入有界 wait/notifyAll 队列，由后台投递线程通过 SMTPS 逐封发送并记入审计日志。"
                : "当前尚未填写 QQ 邮箱 16 位授权码：可先点击“QQ邮箱配置”完成授权，或继续运行演练跳过记录。");
        if (!f.confirm("批量发送到期邮箱提醒", "开始扫描并发送")) return;
        frame.write(() -> frame.service.triggerExpiryReminders(frame.actor).summary());
    }

    /** 单件在库包裹即时人工催取发信弹窗（支持覆盖收件邮箱便于现场演示）。 */
    void sendParcelMail(Parcel p) {
        if (!waiting(p)) return;
        User stu = frame.data.users().stream().filter(u -> u.id().equals(p.studentId())).findFirst().orElse(null);
        String defaultMail = stu == null ? "" : stu.email();
        Form f = new Form(460);
        f.label("运单号 / 货位", p.tracking() + " · " + p.slotId());
        f.label("收件人", frame.who(p.studentId()));
        f.label("免费截止", date(p.deadline()));
        f.label("发件箱", frame.service.getMailConfig().fromAddress());
        JTextField target = field(defaultMail, "输入收件人 QQ 邮箱，如 xxx@qq.com");
        f.addRow("目标收件邮箱", target);
        f.rule(target, () -> target.getText().strip().matches("^[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}$")
                ? null : "请填写有效的收件邮箱地址");
        f.tip("将通过异步投递线程由 " + frame.service.getMailConfig().fromAddress() + " 发送包含货位号、6 位取件码与当前预估费用的提醒邮件。");
        if (!f.confirm("发送到期催取邮件", "立即发送")) return;
        String recipient = target.getText().strip();
        frame.write(() -> {
            EmailReminder res = frame.service.sendManualParcelReminder(frame.actor, p.id(), recipient);
            return "运单 " + res.tracking() + " 邮件状态：" + res.statusLabel()
                    + "\n收件邮箱：" + res.recipientEmail()
                    + "\n说明：" + res.detail();
        });
    }

    /** 学生本人绑定或修改接收到期提醒的 QQ 邮箱。 */
    void bindOwnEmail() {
        User self = frame.data.users().stream().filter(u -> u.id().equals(frame.actor.id())).findFirst().orElse(frame.actor);
        Form f = new Form(440);
        f.label("当前学号", self.id() + " · " + self.name());
        JTextField email = field(self.email(), "例如 1265466664@qq.com（留空取消）");
        f.addRow("提醒邮箱（选填）", email);
        f.rule(email, () -> {
            String s = email.getText().strip();
            return s.isEmpty() || s.matches("^[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}$") ? null : "请输入有效邮箱地址或留空";
        });
        f.tip("包裹即将超出免费保管期或已超时时，驿站将从 1265466664@qq.com 向该邮箱发送提醒。");
        if (!f.confirm("绑定到期提醒邮箱", "保存邮箱")) return;
        String next = email.getText().strip();
        frame.write(() -> {
            frame.service.updateOwnEmail(frame.actor, next);
            return next.isEmpty() ? "已清空提醒邮箱。" : "提醒邮箱已更新为：" + next;
        });
    }

    /** 邮件提醒审计记录查看窗。 */
    void emailLog() {
        Form f = new Form(660);
        var list = frame.data.reminders();
        if (list.isEmpty()) {
            f.tip("尚无 QQ 邮箱到期提醒发送记录。可在超时预警页点击“一键邮箱提醒”或行内“发邮件”按钮发起投递。");
        } else {
            int limit = Math.min(12, list.size());
            for (int i = 0; i < limit; i++) {
                EmailReminder r = list.get(i);
                f.label(date(r.sentAt()) + " · " + r.tracking(),
                        "[" + r.stageLabel() + " / " + r.statusLabel() + "] → " + r.recipientEmail() + "（" + r.detail() + "）");
            }
            if (list.size() > limit) {
                f.tip("共 " + list.size() + " 条邮件投递审计记录，以上展示最近 " + limit + " 条。");
            }
        }
        f.showInfo("QQ 邮箱到期提醒记录");
    }

    void slot(Slot current) {
        boolean create = current == null;
        Form f = new Form();
        JTextField id = id(create ? null : current.id(), "例如 A-13"), zone = field(create ? "" : current.zone(), "例如 A 区");
        JComboBox<Choice> types = choices(create ? "NORMAL" : current.kindId(), false);
        if (types.getItemCount() == 0) { frame.warn("请先添加快递类型"); return; }
        JCheckBox active = new JCheckBox("启用货位", create || current.active());
        f.addRow("货位编号", id); f.addRow("分区", zone); f.addRow("适用类型", types); f.addRow("状态", active);
        if (create) f.rule(id, () -> {
            String code = id.getText().strip();
            if (!code.matches("[\\p{IsHan}A-Za-z0-9_-]{1,24}")) return "货位编号须为 1 至 24 位汉字、字母、数字或短横线、下划线";
            return frame.data.slots().stream().anyMatch(s -> s.id().equalsIgnoreCase(code)) ? "该货位编号已存在" : null;
        });
        f.rule(zone, () -> name(zone, 20, "分区"));
        f.rule(types, () -> active.isSelected() && frame.data.kinds().stream().anyMatch(k ->
                !k.active() && k.id().equals(((Choice) types.getSelectedItem()).key())) ? "请选择已启用的快递类型" : null);
        if (!f.confirm(create ? "新增货位" : "编辑货位", "保存")) return;
        Slot s = new Slot(id.getText(), zone.getText(), ((Choice) types.getSelectedItem()).key(), active.isSelected());
        frame.write(() -> { frame.service.saveSlot(frame.actor, s, create); return "货位信息已保存。"; });
    }

    void kind(Kind current) {
        boolean create = current == null;
        Form f = new Form();
        JTextField id = id(create ? null : current.id(), "字母、数字、下划线或短横线"), name = field(create ? "" : current.name(), "类型名称");
        JTextField hours = field(create ? "48" : String.valueOf(current.freeHours()), "0 至 8760 小时");
        JTextField fee = field(create ? "1.00" : BigDecimal.valueOf(current.dailyCents(), 2).toPlainString(), "0 至 1000 元");
        JCheckBox active = new JCheckBox("启用快递类型", create || current.active());
        f.addRow("类型编号", id); f.addRow("类型名称", name); f.addRow("免费时长（小时）", hours);
        f.addRow("日费用（元）", fee); f.addRow("状态", active);
        if (create) f.rule(id, () -> frame.data.kinds().stream().anyMatch(k -> k.id().equalsIgnoreCase(id.getText().strip()))
                ? "该类型编号已存在，请核对编号" : identifier(id, 20, "类型编号"));
        f.rule(name, () -> frame.data.kinds().stream().anyMatch(k -> k.name().equalsIgnoreCase(name.getText().strip())
                && !k.id().equalsIgnoreCase(id.getText().strip())) ? "该类型名称已存在" : name(name, 30, "类型名称"));
        f.rule(hours, () -> {
            String s = hours.getText().strip();
            return s.matches("[0-9]{1,4}") && Integer.parseInt(s) <= 8760 ? null : "免费时长须为 0 至 8760 之间的整数";
        });
        f.rule(fee, () -> {
            String s = fee.getText().strip();
            return s.matches("[0-9]{1,4}(\\.[0-9]{1,2})?") && new BigDecimal(s).compareTo(BigDecimal.valueOf(1000)) <= 0
                    ? null : "日费用应为 0 至 1000 元，最多保留两位小数";
        });
        f.tip("超时每满或不足 24 小时计 1 天。新标准仅适用于之后入库的包裹。");
        if (!f.confirm(create ? "新增类型与收费" : "编辑类型与收费", "保存")) return;
        int cents = new BigDecimal(fee.getText().strip()).movePointRight(2).intValueExact();
        Kind k = new Kind(id.getText(), name.getText(), Integer.parseInt(hours.getText().strip()), cents, active.isSelected());
        frame.write(() -> { frame.service.saveKind(frame.actor, k, create); return "类型与收费标准已保存。"; });
    }

    /** 登录页「新同学注册」独立模态窗：QQ 邮箱 6 位验证码核验 + 固定 STUDENT 角色落库并自动登录。 */
    void registerStudent() {
        Form f = new Form(468);
        JTextField sid = field("", "学号，至少 3 位字母或数字（如 202515040128）");
        JTextField sname = field("", "真实姓名");
        JTextField phone = field("", "11 位手机号，可留空");
        JTextField email = field("", "用于接收验证码与包裹临期提醒（如 xxx@qq.com）");
        JTextField code = field("", "请输入 6 位数字验证码");
        JPasswordField pwd = secret("6 至 64 位登录口令");
        JPasswordField pwd2 = secret("再次输入登录口令");
        JLabel sendStatus = text(" ", 12f, true, FOREST);

        JButton sendBtn = buildOtpSendButton(sendStatus, () -> {
            String idErr = identifier(sid, 32, "学号");
            if (idErr != null) throw new IllegalArgumentException(idErr);
            if (sid.getText().strip().length() < 3) throw new IllegalArgumentException("学号至少 3 位字符");
            String em = email.getText().strip();
            if (!em.matches("^[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}$")) {
                throw new IllegalArgumentException("请先填写有效的提醒邮箱地址");
            }
            return frame.service.sendRegistrationCode(sid.getText().strip(), em);
        });
        JPanel otpRow = panel(new BorderLayout(8, 0));
        otpRow.add(code, BorderLayout.CENTER);
        otpRow.add(sendBtn, BorderLayout.EAST);

        f.addRow("学生学号", sid);
        f.addRow("姓名", sname);
        f.addRow("手机号（选填）", phone);
        f.addRow("提醒邮箱", email);
        f.addRow("邮箱验证码", otpRow);
        f.addRow("", sendStatus);
        f.addRow("登录口令", pwd);
        f.addRow("确认口令", pwd2);

        f.rule(sid, () -> {
            String err = identifier(sid, 32, "学号");
            if (err != null) return err;
            return sid.getText().strip().length() < 3 ? "学号至少 3 位字符" : null;
        });
        f.rule(sname, () -> name(sname, 40, "姓名"));
        f.rule(phone, () -> {
            String p = phone.getText().strip();
            return p.isEmpty() || p.matches("[0-9]{11}") ? null : "手机号应为 11 位数字，或留空";
        });
        f.rule(email, () -> {
            String e = email.getText().strip();
            return e.matches("^[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}$") ? null : "请输入有效邮箱地址";
        });
        f.rule(code, () -> code.getText().strip().matches("[0-9]{6}") ? null : "请输入 6 位数字邮箱验证码");
        f.rule(pwd, () -> password(pwd, false));
        f.rule(pwd2, () -> new String(pwd.getPassword()).equals(new String(pwd2.getPassword())) ? null : "两次输入的登录口令不一致");

        String from = frame.service.getMailConfig().fromAddress();
        f.tip("验证码将由 " + from + " 经 QQ 邮箱 SMTPS 发送（5 分钟有效、单次消费）；注册后角色固定为学生并自动绑定临期提醒邮箱。");
        if (!f.confirm("新同学自助注册", "确认注册并登录")) return;

        String finalId = sid.getText().strip();
        String finalName = sname.getText().strip();
        String finalPhone = phone.getText().strip();
        String finalEmail = email.getText().strip();
        String finalCode = code.getText().strip();
        String finalPwd = new String(pwd.getPassword());

        frame.job("正在核验邮箱并创建学生账号…", () -> {
            frame.service.registerStudent(finalId, finalName, finalPhone, finalEmail, finalCode, finalPwd);
            return finalId;
        }, createdId -> frame.loginAfterRegister(
                createdId, finalPwd,
                "注册成功！欢迎 " + finalName + "（" + createdId + "），已自动绑定提醒邮箱 " + finalEmail + "。"),
                frame::warn);
    }

    /** 登录页「忘记密码」独立模态窗：学生通过已绑定 QQ/校园邮箱 6 位验证码重置登录口令。 */
    void resetPassword() {
        Form f = new Form(468);
        JTextField sid = field("", "请输入已注册的学生学号");
        JTextField email = field("", "请输入该学号已绑定的提醒邮箱");
        JTextField code = field("", "请输入 6 位数字验证码");
        JPasswordField pwd = secret("设置新的登录口令（6 至 64 位）");
        JPasswordField pwd2 = secret("再次输入新口令");
        JLabel sendStatus = text(" ", 12f, true, FOREST);

        JButton sendBtn = buildOtpSendButton(sendStatus, () -> {
            String idErr = identifier(sid, 32, "学生学号");
            if (idErr != null) throw new IllegalArgumentException(idErr);
            String em = email.getText().strip();
            if (!em.matches("^[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}$")) {
                throw new IllegalArgumentException("请先填写已绑定的有效邮箱地址");
            }
            return frame.service.sendPasswordResetCode(sid.getText().strip(), em);
        });
        JPanel otpRow = panel(new BorderLayout(8, 0));
        otpRow.add(code, BorderLayout.CENTER);
        otpRow.add(sendBtn, BorderLayout.EAST);

        f.addRow("学生学号", sid);
        f.addRow("已绑定邮箱", email);
        f.addRow("邮箱验证码", otpRow);
        f.addRow("", sendStatus);
        f.addRow("新登录口令", pwd);
        f.addRow("确认新口令", pwd2);

        f.rule(sid, () -> identifier(sid, 32, "学生学号"));
        f.rule(email, () -> email.getText().strip().matches("^[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}$")
                ? null : "请输入有效邮箱地址");
        f.rule(code, () -> code.getText().strip().matches("[0-9]{6}") ? null : "请输入 6 位数字邮箱验证码");
        f.rule(pwd, () -> password(pwd, false));
        f.rule(pwd2, () -> new String(pwd.getPassword()).equals(new String(pwd2.getPassword())) ? null : "两次输入的新口令不一致");

        f.tip("仅支持学生账号通过已绑定提醒邮箱自助重置口令；管理员/站员账号请联系系统维护人员。重置后原登录会话立即失效。");
        if (!f.confirm("学生账号找回密码", "验证并重置口令")) return;

        String finalId = sid.getText().strip();
        String finalEmail = email.getText().strip();
        String finalCode = code.getText().strip();
        String finalPwd = new String(pwd.getPassword());

        frame.job("正在核验验证码并重置登录口令…", () -> {
            frame.service.resetStudentPassword(finalId, finalEmail, finalCode, finalPwd);
            return finalId;
        }, targetId -> frame.notifyLoginResetOk(
                targetId, "学号 " + targetId + " 口令已重置，请使用新口令登录。"),
                frame::warn);
    }

    /** 构造带 SwingWorker 异步发信与 60 秒倒计时的「获取验证码」按钮（零 EDT 阻塞）。 */
    private JButton buildOtpSendButton(
            JLabel statusLabel,
            java.util.concurrent.Callable<StationService.VerificationDispatch> dispatcher) {
        JButton[] btnRef = new JButton[1];
        btnRef[0] = button("获取验证码", null, false, () -> {
            JButton btn = btnRef[0];
            btn.setEnabled(false);
            btn.setText("发送中…");
            statusLabel.setForeground(NAVY);
            statusLabel.setText("正在通过 QQ 邮箱 SMTPS 发送 6 位验证码…");
            new SwingWorker<StationService.VerificationDispatch, Void>() {
                @Override protected StationService.VerificationDispatch doInBackground() throws Exception {
                    return dispatcher.call();
                }
                @Override protected void done() {
                    try {
                        StationService.VerificationDispatch res = get();
                        statusLabel.setForeground(FOREST);
                        statusLabel.setText("验证码已发往 " + res.email() + "（" + res.ttlMinutes() + " 分钟有效）");
                        final int[] remain = {Math.max(10, res.cooldownSeconds())};
                        btn.setText(remain[0] + "s 后重发");
                        Timer timer = new Timer(1000, null);
                        timer.addActionListener(ev -> {
                            remain[0]--;
                            if (remain[0] <= 0 || !btn.isDisplayable()) {
                                timer.stop();
                                btn.setText("重新获取");
                                btn.setEnabled(true);
                            } else {
                                btn.setText(remain[0] + "s 后重发");
                            }
                        });
                        timer.start();
                    } catch (Exception ex) {
                        Throwable cause = ex instanceof java.util.concurrent.ExecutionException && ex.getCause() != null
                                ? ex.getCause() : ex;
                        statusLabel.setForeground(ALERT_RED);
                        String msg = cause.getMessage() == null ? "发送失败，请稍后重试" : cause.getMessage();
                        statusLabel.setText(msg.length() > 46 ? msg.substring(0, 46) + "…" : msg);
                        statusLabel.setToolTipText(msg);
                        btn.setText("获取验证码");
                        btn.setEnabled(true);
                    }
                }
            }.execute();
        });
        btnRef[0].setPreferredSize(new Dimension(112, 34));
        return btnRef[0];
    }
}
