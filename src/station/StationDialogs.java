package station;

import station.Models.*;
import javax.imageio.ImageIO;
import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.filechooser.FileNameExtensionFilter;
import java.awt.*;
import java.awt.event.FocusAdapter;
import java.awt.event.FocusEvent;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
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
        Delegation del = frame.latestDelegation(p.id());
        ParcelCase pc = frame.latestCase(p.id());
        Form f = new Form((del != null || pc != null) ? 540 : 460);
        f.label("运单号", p.tracking());
        f.label("收件人", frame.who(p.studentId()));
        f.label("类型及货位", frame.kind(p.kindId()) + "   /   " + p.slotId());
        if (frame.student() && p.waiting()) {
            if (p.code() == null || p.code().isEmpty()) {
                f.label("取件码状态", "受托人确认接单后自动解锁");
            } else {
                f.number("有效取件码", p.code());
            }
        }
        f.label("代取人", frame.who(p.delegateId()));
        f.label("入库时间", date(p.arrived()));
        f.label("免费截止", date(p.deadline()));
        f.label("入库时标准", "免费 " + p.freeHours() + " 小时，超时 " + yuan(p.dailyCents()) + " / 天");
        if (!p.waiting()) {
            String pickerDisp = p.isReturned() ? "已退回快递员"
                    : p.isCleared() ? "站方滞留清架归档" : frame.who(p.pickerId());
            f.label(p.isReturned() || p.isCleared() ? "处置结果" : "实际取件人", pickerDisp);
            f.label(p.isReturned() || p.isCleared() ? "办结时间" : "出库时间", date(p.picked()));
            if (p.isNormallyPicked() && (p.paidCents() > 0 || p.waivedCents() > 0)) {
                f.label("收款渠道", Models.channelLabel(p.payChannel()));
                if (p.waivedCents() > 0) {
                    f.label("管理员减免", yuan(p.waivedCents()) + (p.waiveReason().isEmpty() ? "" : "（" + p.waiveReason() + "）"));
                }
            }
        }
        f.number(p.waiting() ? "预估费用" : "实收费用", yuan(frame.fee(p)));

        if (pc != null) {
            appendCaseSection(f, pc);
        }
        if (del != null) {
            appendDelegationSection(f, del);
        }
        if (p.waiting()) f.tip("从免费截止时间起，每满或不足 24 小时计 1 天。金额以实际出库时核算为准。");
        f.showInfo("包裹详情");
    }

    /** 在详情或异常处置弹窗中渲染逆向退件/破损异常工单及照片存证。 */
    private void appendCaseSection(Form f, ParcelCase pc) {
        f.line(columnTag("逆向/异常件处置工单 · " + pc.caseTypeLabel() + "（" + pc.statusLabel() + "）"), 10, 4);
        f.label("发起人 / 时间", frame.who(pc.openedBy()) + " · " + date(pc.openedAt()));
        if (!pc.reason().isEmpty()) f.highlight("异常/退件说明", value(pc.reason(), f.width - 120));
        if (pc.hasPhoto()) {
            f.line(buildAsyncCasePhotoBox(pc), 8, 4);
        }
        if (pc.handledAt() != null) {
            f.label("经办人 / 时间", frame.who(pc.handledBy()) + " · " + date(pc.handledAt()));
            if (!pc.handleNote().isEmpty()) f.label("站方处置结论", pc.handleNote());
        }
    }

    /** 异步加载并展示破损/异常件现场照片缩略图（点击可查看原图）。 */
    private JPanel buildAsyncCasePhotoBox(ParcelCase pc) {
        JPanel box = new JPanel(new BorderLayout(0, 6));
        box.setBackground(SURFACE_SUBTLE);
        box.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(Color.BLACK, 1), gap(8, 10, 8, 10)));
        String shortSha = pc.proofSha256().length() > 16 ? pc.proofSha256().substring(0, 16) + "…" : pc.proofSha256();
        String sizeKb = String.format(java.util.Locale.ROOT, "%.1f KB", pc.proofSize() / 1024.0);
        JLabel head = text("破损/异常现场照片存证（" + sizeKb + " · SHA256: " + shortSha + "）", 12f, true, ALERT_RED);
        JLabel imgLbl = new JLabel("正在加载异常现场照片…", SwingConstants.CENTER);
        imgLbl.setFont(font(12.5f, false));
        imgLbl.setForeground(INK);
        imgLbl.setPreferredSize(new Dimension(360, 190));
        imgLbl.setBorder(BorderFactory.createLineBorder(RULE, 1));
        imgLbl.setOpaque(true);
        imgLbl.setBackground(WHITE);
        box.add(head, BorderLayout.NORTH);
        box.add(imgLbl, BorderLayout.CENTER);
        new SwingWorker<BufferedImage, Void>() {
            @Override protected BufferedImage doInBackground() throws Exception {
                CasePhoto photo = frame.service.loadCasePhoto(frame.actor, pc.id());
                return ImageIO.read(new ByteArrayInputStream(photo.bytes()));
            }
            @Override protected void done() {
                try {
                    BufferedImage raw = get();
                    if (raw == null) { imgLbl.setText("异常照片解码失败"); return; }
                    imgLbl.setText("");
                    imgLbl.setIcon(new ImageIcon(fitImage(raw, 360, 190)));
                    imgLbl.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
                    imgLbl.setToolTipText("点击查看原尺寸异常照片");
                    imgLbl.addMouseListener(new java.awt.event.MouseAdapter() {
                        @Override public void mouseClicked(java.awt.event.MouseEvent e) {
                            showFullImagePreview(raw, "破损/异常现场存证 · " + pc.tracking());
                        }
                    });
                } catch (Exception ex) {
                    imgLbl.setText("照片暂不可读取");
                }
            }
        }.execute();
        return box;
    }

    /** 在详情/签收/仲裁弹窗中渲染结构化代取交接链路与现场照片存证。 */
    private void appendDelegationSection(Form f, Delegation d) {
        f.line(columnTag("代取安全交接链路 · " + d.statusLabel()), 10, 4);
        f.label("交付方式", d.deliveryModeLabel());
        if (!d.targetLocation().isEmpty()) f.label("约定放置地点", d.targetLocation());
        if (!d.ownerNote().isEmpty()) f.label("收件人备注", d.ownerNote());
        if (!d.feeNote().isEmpty()) f.label("费用/时间约定", d.feeNote());
        if (!d.ownerPhone().isEmpty()) f.label("收件人电话", d.ownerPhone());
        if (!d.delegatePhone().isEmpty()) f.label("代取人电话", d.delegatePhone());
        if (!d.delegateReply().isEmpty()) f.label("受托人留言", d.delegateReply());
        if (!d.handoverCode().isEmpty() && d.isActive()) {
            f.number("4 位当面交接核验码", d.handoverCode());
        }
        if (!d.actualLocation().isEmpty()) f.highlight("实际放置位置", value(d.actualLocation(), f.width - 120));
        if (!d.deliveryNote().isEmpty()) f.label("送达说明", d.deliveryNote());
        f.label("发起 / 接单", date(d.createdAt()) + "  /  " + date(d.acceptedAt()));
        if (d.pickedAt() != null || d.deliveredAt() != null) {
            f.label("代取出库 / 送达", date(d.pickedAt()) + "  /  " + date(d.deliveredAt()));
        }
        if (d.confirmedAt() != null) {
            f.label("收件人签收时间", date(d.confirmedAt()));
            if (!d.confirmNote().isEmpty()) f.label("签收留言", d.confirmNote());
        }
        if (d.hasPhoto()) {
            f.line(buildAsyncPhotoBox(d), 8, 4);
        }
        if (!d.disputeReason().isEmpty()) {
            f.label("异常申诉时间", date(d.disputedAt()));
            f.label("异常申诉说明", d.disputeReason());
        }
        if (d.resolvedAt() != null) {
            f.label("仲裁经办 / 时间", frame.who(d.resolvedBy()) + " · " + date(d.resolvedAt()));
            f.label("驿站仲裁结论", d.resolutionNote());
        }
    }

    /** 异步加载并展示代取现场送达照片缩略图（点击可查看原尺寸大图与 SHA-256 存证指纹）。 */
    private JPanel buildAsyncPhotoBox(Delegation d) {
        JPanel box = new JPanel(new BorderLayout(0, 6));
        box.setBackground(SURFACE_SUBTLE);
        box.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(Color.BLACK, 1), gap(8, 10, 8, 10)));
        String shortSha = d.proofSha256().length() > 16 ? d.proofSha256().substring(0, 16) + "…" : d.proofSha256();
        String sizeKb = String.format(java.util.Locale.ROOT, "%.1f KB", d.proofSize() / 1024.0);
        JLabel head = text("现场放置照片存证（" + sizeKb + " · SHA256: " + shortSha + "）", 12f, true, INK);
        JLabel imgLbl = new JLabel("正在加载现场照片…", SwingConstants.CENTER);
        imgLbl.setFont(font(12.5f, false));
        imgLbl.setForeground(INK);
        imgLbl.setPreferredSize(new Dimension(360, 190));
        imgLbl.setBorder(BorderFactory.createLineBorder(RULE, 1));
        imgLbl.setOpaque(true);
        imgLbl.setBackground(WHITE);
        box.add(head, BorderLayout.NORTH);
        box.add(imgLbl, BorderLayout.CENTER);

        new SwingWorker<BufferedImage, Void>() {
            @Override protected BufferedImage doInBackground() throws Exception {
                ProofPhoto p = frame.service.loadDelegationPhoto(frame.actor, d.id());
                return ImageIO.read(new ByteArrayInputStream(p.bytes()));
            }
            @Override protected void done() {
                try {
                    BufferedImage full = get();
                    if (full == null) { imgLbl.setText("照片解码失败"); return; }
                    BufferedImage thumb = fitImage(full, 360, 190);
                    imgLbl.setText("");
                    imgLbl.setIcon(new ImageIcon(thumb));
                    imgLbl.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
                    imgLbl.setToolTipText("点击查看高清原图");
                    imgLbl.addMouseListener(new java.awt.event.MouseAdapter() {
                        @Override public void mouseClicked(java.awt.event.MouseEvent e) {
                            showFullImagePreview(full, "送达现场照片 · " + d.tracking() + " · " + d.actualLocation());
                        }
                    });
                } catch (Exception ex) {
                    Throwable cause = ex instanceof java.util.concurrent.ExecutionException && ex.getCause() != null ? ex.getCause() : ex;
                    imgLbl.setText("照片加载失败：" + (cause.getMessage() == null ? "请重试" : cause.getMessage()));
                }
            }
        }.execute();
        return box;
    }

    private static BufferedImage fitImage(BufferedImage src, int maxW, int maxH) {
        double scale = Math.min(1.0, Math.min((double) maxW / src.getWidth(), (double) maxH / src.getHeight()));
        int w = Math.max(1, (int) Math.round(src.getWidth() * scale));
        int h = Math.max(1, (int) Math.round(src.getHeight() * scale));
        return scaleUltraHD("proof_" + src.hashCode(), src, w, h);
    }

    private void showFullImagePreview(BufferedImage img, String title) {
        BufferedImage display = fitImage(img, 860, 620);
        JLabel view = new JLabel(new ImageIcon(display));
        view.setBorder(BorderFactory.createLineBorder(Color.BLACK, 1));
        JOptionPane pane = new JOptionPane(view, JOptionPane.PLAIN_MESSAGE, JOptionPane.DEFAULT_OPTION);
        pane.setBackground(WHITE);
        pane.setOptions(new Object[]{"关闭"});
        frame.present.accept(title, pane);
    }

    /** 将本地图片缩放压缩为清晰 JPEG 字节数组（≤ 1280px，满足 512 KB 存证上限）。 */
    private static byte[] compressPhotoFile(File file) throws Exception {
        BufferedImage src = ImageIO.read(file);
        if (src == null) throw new IllegalArgumentException("所选文件不是有效的图片格式（支持 JPG / PNG / BMP）");
        int maxEdge = 1280;
        double scale = Math.min(1.0, (double) maxEdge / Math.max(src.getWidth(), src.getHeight()));
        int tw = Math.max(1, (int) Math.round(src.getWidth() * scale));
        int th = Math.max(1, (int) Math.round(src.getHeight() * scale));
        BufferedImage rgb = new BufferedImage(tw, th, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = rgb.createGraphics();
        try {
            g.setColor(Color.WHITE);
            g.fillRect(0, 0, tw, th);
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
            g.drawImage(src, 0, 0, tw, th, null);
        } finally {
            g.dispose();
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(rgb, "jpg", out);
        byte[] bytes = out.toByteArray();
        if (bytes.length > StationService.MAX_PROOF_PHOTO_BYTES) {
            // 二次温和降采样至 800px，确保大像素照片稳定落入 512 KB 内
            double scale2 = Math.min(1.0, 800.0 / Math.max(tw, th));
            int w2 = Math.max(1, (int) Math.round(tw * scale2));
            int h2 = Math.max(1, (int) Math.round(th * scale2));
            BufferedImage rgb2 = new BufferedImage(w2, h2, BufferedImage.TYPE_INT_RGB);
            Graphics2D g2 = rgb2.createGraphics();
            try {
                g2.setColor(Color.WHITE);
                g2.fillRect(0, 0, w2, h2);
                g2.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
                g2.drawImage(rgb, 0, 0, w2, h2, null);
            } finally {
                g2.dispose();
            }
            out.reset();
            ImageIO.write(rgb2, "jpg", out);
            bytes = out.toByteArray();
        }
        if (bytes.length > StationService.MAX_PROOF_PHOTO_BYTES) {
            throw new IllegalArgumentException("压缩后照片仍超过 512 KB，请选择分辨率更低的照片");
        }
        return bytes;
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
        receive(false);
    }

    private void receive(boolean defaultContinue) {
        Form f = new Form();
        JTextField tracking = field("", "例如 SF123456789 或 XY20261218");
        JTextField student = field("", "输入学号或姓名（如 20250001 或 林一帆）");
        JComboBox<Choice> types = choices("NORMAL", true);
        if (types.getItemCount() == 0) { frame.warn("请先启用至少一种快递类型"); return; }
        JLabel matchHint = text("输入学号或姓名自动匹配收件同学", 12f, true, NAVY);
        JCheckBox keepOpen = new JCheckBox("入库成功后继续录入下一件（高峰连录）", defaultContinue);

        f.addRow("运单号", tracking);
        f.addRow("收件学生", student);
        f.line(matchHint, 3, 2);
        f.addRow("快递类型", types);
        f.addRow("连录模式", keepOpen);

        Runnable refreshStudent = () -> {
            User matched = resolveStudentInput(student.getText());
            if (student.getText().isBlank()) {
                matchHint.setForeground(NAVY);
                matchHint.setText("输入学号或姓名自动匹配收件同学");
            } else if (matched != null) {
                matchHint.setForeground(FOREST);
                matchHint.setText("已匹配：" + matched.name() + "（" + matched.id() + "）"
                        + (matched.email().isEmpty() ? " · 未绑邮箱" : " · 已绑邮箱"));
            } else {
                List<User> hits = searchActiveStudents(student.getText(), 3);
                if (hits.isEmpty()) {
                    matchHint.setForeground(ALERT_RED);
                    matchHint.setText("未找到匹配的活跃学生账号");
                } else {
                    matchHint.setForeground(NAVY);
                    StringBuilder sb = new StringBuilder("候选：");
                    for (int i = 0; i < hits.size(); i++) {
                        if (i > 0) sb.append(" / ");
                        sb.append(hits.get(i).name()).append('(').append(hits.get(i).id()).append(')');
                    }
                    matchHint.setText(sb.toString());
                }
            }
        };
        DocumentListener stuWatch = new DocumentListener() {
            public void insertUpdate(DocumentEvent e) { refreshStudent.run(); }
            public void removeUpdate(DocumentEvent e) { refreshStudent.run(); }
            public void changedUpdate(DocumentEvent e) { refreshStudent.run(); }
        };
        student.getDocument().addDocumentListener(stuWatch);

        f.rule(tracking, () -> {
            String problem = identifier(tracking, 40, "运单号");
            if (problem != null) return problem;
            return frame.data.parcels().stream().anyMatch(p -> p.tracking().equalsIgnoreCase(tracking.getText().strip()))
                    ? "此运单号已登记，请核对包裹" : null;
        });
        f.rule(student, () -> resolveStudentInput(student.getText()) == null ? "请填写准确的活跃学生学号或唯一姓名" : null);

        JLabel rate = text("", 13f, true, INK);
        rate.setOpaque(true);
        rate.setBackground(ICE);
        rate.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(Color.BLACK, 1), gap(7, 10, 7, 10)));
        Runnable refreshRate = () -> {
            String selId = ((Choice) types.getSelectedItem()).key();
            long totalSlots = frame.data.slots().stream().filter(s -> s.active() && s.kindId().equals(selId)).count();
            long busySlots = frame.data.parcels().stream().filter(p -> p.waiting() && p.kindId().equals(selId)).count();
            long freeSlots = Math.max(0, totalSlots - busySlots);
            frame.data.kinds().stream().filter(k -> k.id().equals(selId)).findFirst().ifPresent(k ->
                    rate.setText("免费 " + k.freeHours() + " 小时 · 超期 " + yuan(k.dailyCents()) + "/天 · 当前空闲货位 " + freeSlots + "/" + totalSlots));
        };
        types.addActionListener(e -> refreshRate.run());
        refreshRate.run();
        f.line(rate, 8, 0);
        f.tip("系统按最小负载策略自动选区并生成 6 位取件码，入库后同步发送站内取件通知。");
        if (!f.confirm("入库上架", "确认入库")) return;

        User targetStu = resolveStudentInput(student.getText());
        String number = tracking.getText().strip();
        String owner = targetStu != null ? targetStu.id() : student.getText().strip();
        String type = ((Choice) types.getSelectedItem()).key();
        boolean cont = keepOpen.isSelected();
        frame.writeThen(() -> {
            Parcel saved = frame.service.receive(frame.actor, number, owner, type);
            return "运单  " + saved.tracking() + "  已入库\n货位  " + saved.slotId() + "       取件码  " + saved.code()
                    + "\n免费截止  " + date(saved.deadline()) + "\n已向 " + saved.studentId() + " 发送站内通知。";
        }, cont ? () -> receive(true) : null);
    }

    /** 柜台扫码/合单极速核销入口（Ctrl+K）：支持扫码枪扫描电子取件二维码、6 位取件码、手机尾号 4 位、运单号或学号聚合出库。 */
    void quickCheckout() {
        Form f = new Form(500);
        JTextField query = field("", "扫描电子取件二维码，或输入 6 位取件码 / 手机尾号 4 位 / 运单号 / 学号");
        f.addRow("扫码 / 检索", query);
        f.rule(query, () -> query.getText().strip().isEmpty() ? "请扫描二维码或输入取件码、手机尾号 4 位、运单号、学号" : null);
        f.tip("支持 USB 扫码枪直接录入标准电子取件二维码（ZZUEXP|V1|...），或输 6 位取件码、手机尾号 4 位（如 0001）、运单号、学号一键聚合该学生名下全部本人件与已接单代取件。");
        if (!f.confirm("扫码/合单核销", "查找并核验")) return;
        String q = query.getText().strip();
        frame.job("正在核验扫码并聚合待领包裹…",
                () -> frame.service.lookupPickupBundle(frame.actor, q),
                this::batchCheckout,
                frame::warn);
    }

    /** 同人多件单事务打包核销确认窗（本人待取 + 已接单代取件 + 阻断原因明示）。 */
    void batchCheckout(PickupBundle bundle) {
        if (bundle.items().isEmpty()) {
            frame.warn(bundle.picker().name() + "（" + bundle.picker().id() + "）当前名下没有在库待领包裹。");
            return;
        }
        Form f = new Form(600);
        f.label("核验来源", bundle.matchSource());
        f.label("领件学生", bundle.picker().name() + "（" + bundle.picker().id() + "）");
        f.label("核算基准时刻", date(bundle.asOf()));

        JPanel listBox = new JPanel();
        listBox.setLayout(new BoxLayout(listBox, BoxLayout.Y_AXIS));
        listBox.setBackground(WHITE);
        listBox.setBorder(BorderFactory.createLineBorder(Color.BLACK, 1));

        List<JCheckBox> boxes = new java.util.ArrayList<>();
        List<BundleItem> boxItems = new java.util.ArrayList<>();
        JLabel sumLbl = numLabel(yuan(bundle.totalPickableCents()), 18f, true, CRIMSON);
        JLabel cntLbl = text("已勾选 " + bundle.pickableCount() + " 件（共 " + bundle.items().size() + " 件在库）", 12.5f, true, INK);
        JComboBox<Choice> chBox = counterChannelBox("CASH", true);
        JTextField waiveYuan = field("0", "减免金额（元，选填，如 1.00）");
        JTextField waiveReason = field("", "减免原因（减免金额 > 0 时必填，4–160 字）");

        java.util.function.IntSupplier calcRawTotal = () -> {
            int total = 0;
            for (int i = 0; i < boxes.size(); i++) {
                if (boxes.get(i).isSelected()) total += boxItems.get(i).feeCents();
            }
            return total;
        };
        java.util.function.IntSupplier calcWaiveCents = () -> {
            if (!frame.admin()) return 0;
            String s = waiveYuan.getText().strip();
            if (s.isEmpty() || !s.matches("[0-9]{1,4}(\\.[0-9]{1,2})?")) return 0;
            return new BigDecimal(s).movePointRight(2).intValueExact();
        };

        Runnable recalc = () -> {
            int total = calcRawTotal.getAsInt(), cnt = 0;
            for (JCheckBox b : boxes) if (b.isSelected()) cnt++;
            int w = Math.min(total, calcWaiveCents.getAsInt());
            int net = Math.max(0, total - w);
            sumLbl.setText(yuan(net) + (w > 0 ? "（已减 " + yuan(w) + "）" : ""));
            cntLbl.setText("已勾选 " + cnt + " 件（共 " + bundle.items().size() + " 件在库）");
        };

        for (BundleItem it : bundle.items()) {
            Parcel p = it.parcel();
            String roleTag = it.delegated() ? "[代取·原收件:" + it.ownerName() + "]" : "[本人件]";
            String line = p.tracking() + "（" + p.carrierName() + "） · " + p.slotId() + " · " + it.kindName()
                    + "  " + roleTag + " · " + yuan(it.feeCents())
                    + (it.pickable() ? "" : "  【阻断：" + it.blockReason() + "】");
            JCheckBox cb = new JCheckBox(line, it.pickable());
            cb.setEnabled(it.pickable());
            cb.setOpaque(true);
            cb.setBackground(it.pickable() ? WHITE : ROW_OVERDUE);
            cb.setForeground(it.pickable() ? INK : ALERT_RED);
            cb.setFont(font(12.5f, it.parcel().id() == (bundle.triggerParcelId() == null ? -1L : bundle.triggerParcelId())));
            cb.setBorder(gap(6, 8, 6, 8));
            cb.addActionListener(e -> recalc.run());
            listBox.add(cb);
            boxes.add(cb);
            boxItems.add(it);
        }

        JScrollPane sp = new JScrollPane(listBox);
        sp.setPreferredSize(new Dimension(560, Math.min(240, Math.max(88, bundle.items().size() * 38 + 10))));
        sp.setBorder(BorderFactory.createEmptyBorder());
        f.line(sp, 8, 6);

        if (bundle.totalPickableCents() > 0) {
            if (frame.admin()) {
                f.label("领件学生校园余额", yuan(bundle.picker().walletCents()));
            }
            f.addRow("收款渠道", chBox);
            if (frame.admin()) {
                f.addRow("管理员减免金额（元，选填）", waiveYuan);
                f.addRow("减免原因（选填）", waiveReason);
                DocumentListener wWatch = new DocumentListener() {
                    public void insertUpdate(DocumentEvent e) { recalc.run(); }
                    public void removeUpdate(DocumentEvent e) { recalc.run(); }
                    public void changedUpdate(DocumentEvent e) { recalc.run(); }
                };
                waiveYuan.getDocument().addDocumentListener(wWatch);
                f.rule(waiveYuan, () -> {
                    String s = waiveYuan.getText().strip();
                    if (s.isEmpty()) return null;
                    if (!s.matches("[0-9]{1,4}(\\.[0-9]{1,2})?")) return "减免金额应为有效金额（最多两位小数）";
                    int wc = new BigDecimal(s).movePointRight(2).intValueExact();
                    return wc > calcRawTotal.getAsInt() ? "减免金额不能超过已勾选包裹的实时应收总额" : null;
                });
                f.rule(waiveReason, () -> {
                    int wc = calcWaiveCents.getAsInt();
                    if (wc <= 0) return null;
                    String r = waiveReason.getText().strip();
                    return (r.length() < 4 || r.length() > 160) ? "执行超期费减免须填写 4 至 160 字原因" : null;
                });
            }
        }

        JPanel summary = new JPanel(new BorderLayout(8, 0));
        summary.setBackground(MARKER);
        summary.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(Color.BLACK, 1), gap(8, 12, 8, 12)));
        summary.add(cntLbl, BorderLayout.WEST);
        JPanel rightSum = panel(new FlowLayout(FlowLayout.TRAILING, 6, 0));
        rightSum.add(text("净应收：", 13f, true, INK));
        rightSum.add(sumLbl);
        summary.add(rightSum, BorderLayout.EAST);
        f.line(summary, 4, 4);
        f.tip("核销将在单笔排他写事务内原子执行：支持校园余额实时扣款与多渠道登记，任一包裹冲突或余额不足时整批回滚。");

        if (!f.confirm("同人多件打包核销", "确认合单出库")) return;
        List<Long> chosen = new java.util.ArrayList<>();
        int expectedRaw = 0;
        for (int i = 0; i < boxes.size(); i++) {
            if (boxes.get(i).isSelected()) {
                chosen.add(boxItems.get(i).parcel().id());
                expectedRaw += boxItems.get(i).feeCents();
            }
        }
        if (chosen.isEmpty()) {
            frame.warn("请至少勾选 1 件可领包裹。");
            return;
        }
        final int finalWaive = Math.min(expectedRaw, calcWaiveCents.getAsInt());
        final int finalNet = expectedRaw - finalWaive;
        final String finalChannel = ((Choice) chBox.getSelectedItem()).key();
        final String finalWaiveReason = waiveReason.getText().strip();
        frame.write(() -> {
            BatchCheckoutResult r = frame.service.checkoutBatch(frame.actor, bundle.picker().id(), chosen, finalNet,
                    finalChannel, finalWaive, finalWaiveReason);
            return "合单核销成功：取件人 " + bundle.picker().name() + "（" + r.pickerId() + "）共出库 "
                    + r.trackings().size() + " 件（本人 " + r.selfCount() + " / 代取 " + r.delegateCount()
                    + "），合计实收 " + yuan(r.totalCents()) + (r.totalCents() > 0 ? "（" + Models.channelLabel(finalChannel) + "）" : "") + "。";
        });
    }

    /** 学生专属电子取件凭证卡：大字号货位号、6 位取件码、离线标准 ISO/IEC 18004 取件二维码与一键复制。 */
    void pickupVoucher(Parcel p) {
        if (!waiting(p)) return;
        if (p.code() == null || p.code().isEmpty()) {
            frame.warn("该代取委托尚未确认接单，请先点击「接受委托」解锁 6 位取件码与电子二维码。");
            return;
        }
        Delegation del = frame.activeDelegation(p.id());
        String qrPayload = QrCode.voucherPayload(p.tracking(), p.code());
        boolean[][] qrMatrix = QrCode.encode(qrPayload);

        Form f = new Form(500);
        f.label("运单号", p.tracking());
        f.label("收件人", frame.who(p.studentId()));
        if (p.delegateId() != null) f.label("当前代取人", frame.who(p.delegateId()));
        if (del != null) {
            f.label("委托状态", del.statusLabel());
            if (!del.targetLocation().isEmpty()) f.label("约定放置地点", del.targetLocation());
            if (!del.ownerNote().isEmpty()) f.label("收件人备注", del.ownerNote());
            if (!del.ownerPhone().isEmpty() && !frame.actor.id().equals(del.ownerId())) f.label("收件人电话", del.ownerPhone());
            if (!del.delegatePhone().isEmpty() && frame.actor.id().equals(del.ownerId())) f.label("代取人电话", del.delegatePhone());
        }
        f.line(yellowHighlight("货位 " + p.slotId() + "  ·  取件码", p.code(), true), 8, 6);

        // 纯黑白离线标准 QR Code 面板（可被任意扫码枪/手机相机直接识别）
        JPanel qrCard = new JPanel(new BorderLayout(12, 0));
        qrCard.setBackground(WHITE);
        qrCard.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(Color.BLACK, 1), gap(10, 12, 10, 12)));
        JPanel qrCanvas = new JPanel() {
            @Override protected void paintComponent(Graphics g) {
                super.paintComponent(g);
                int n = qrMatrix.length, quiet = 3;
                int cell = Math.max(2, Math.min(getWidth(), getHeight()) / (n + 2 * quiet));
                int draw = cell * (n + 2 * quiet);
                int ox = (getWidth() - draw) / 2, oy = (getHeight() - draw) / 2;
                g.setColor(WHITE);
                g.fillRect(0, 0, getWidth(), getHeight());
                g.setColor(Color.BLACK);
                for (int r = 0; r < n; r++) {
                    for (int c = 0; c < n; c++) {
                        if (qrMatrix[r][c]) g.fillRect(ox + (c + quiet) * cell, oy + (r + quiet) * cell, cell, cell);
                    }
                }
            }
        };
        qrCanvas.setPreferredSize(new Dimension(144, 144));
        qrCanvas.setBackground(WHITE);
        qrCard.add(qrCanvas, BorderLayout.WEST);

        JPanel qrInfo = new JPanel();
        qrInfo.setLayout(new BoxLayout(qrInfo, BoxLayout.Y_AXIS));
        qrInfo.setOpaque(false);
        qrInfo.add(text("电子取件二维码（离线标准 QR · M 级纠错）", 12.5f, true, INK));
        qrInfo.add(Box.createVerticalStrut(6));
        qrInfo.add(value("到站向值班站员出示此二维码，扫码枪一扫即可自动核验取件码并一键合并同人全部在库包裹。", 270));
        qrInfo.add(Box.createVerticalStrut(6));
        qrInfo.add(text("负载：" + qrPayload, 11.5f, false, INK));
        qrCard.add(qrInfo, BorderLayout.CENTER);
        f.line(qrCard, 4, 6);

        f.label("免费截止", date(p.deadline()));
        f.label("当前预估费用", yuan(frame.fee(p)) + "（" + p.statusLabel(frame.data.now()) + "）");
        String copyText = "【郑州大学校园快递驿站取件凭证】运单 " + p.tracking()
                + "｜货位 " + p.slotId() + "｜取件码 " + p.code()
                + (del != null && !del.targetLocation().isEmpty() ? "｜约定地点 " + del.targetLocation() : "")
                + "｜免费截止 " + date(p.deadline());
        JPanel btnRow = panel(new FlowLayout(FlowLayout.LEADING, 8, 0));
        btnRow.add(button("复制凭证发给同学", null, false, () -> {
            Toolkit.getDefaultToolkit().getSystemClipboard().setContents(
                    new java.awt.datatransfer.StringSelection(copyText), null);
            frame.info("取件凭证已复制到剪贴板：\n" + copyText);
        }));
        btnRow.add(button("复制二维码核验串", null, false, () -> {
            Toolkit.getDefaultToolkit().getSystemClipboard().setContents(
                    new java.awt.datatransfer.StringSelection(qrPayload), null);
            frame.info("二维码核验串已复制，可直接粘贴到柜台「扫码/合单核销」验证：\n" + qrPayload);
        }));
        f.line(btnRow, 6, 2);
        f.tip("前往驿站取件时请向值班站员出示上方二维码或 6 位取件码与本人学生证。");
        f.showInfo("电子取件凭证");
    }

    /** 学生在线申请拒收退件（提交后由站员核验交接快递员退回）。 */
    void requestReturn(Parcel p) {
        if (!waiting(p)) return;
        Form f = new Form(470);
        f.label("运单号 / 货位", p.tracking() + " · " + p.slotId());
        ParcelCase oc = frame.openCase(p.id());
        if (oc != null && oc.isDamageHold()) {
            f.highlight("当前异常说明", value(oc.reason(), 330));
        }
        JTextField reason = field("", "请输入至少 4 字拒收原因（如：买错商品已联系商家退回）");
        f.addRow("拒收原因", reason);
        f.rule(reason, () -> {
            String s = reason.getText().strip();
            return (s.length() < 4 || s.length() > 180) ? "请填写 4 至 180 字的具体拒收原因" : null;
        });
        JPanel chips = panel(new FlowLayout(FlowLayout.LEADING, 6, 4));
        for (String tag : new String[]{"买错商品无需签收，申请原路拒收", "外包装明显破损，申请拒收退回", "已与商家协商重发，请退回快递员"}) {
            JButton b = button("+" + tag.substring(0, 6), null, false, () -> { reason.setText(tag); reason.requestFocusInWindow(); });
            b.setFont(font(11.5f, false));
            b.setMargin(new Insets(2, 7, 2, 7));
            chips.add(b);
        }
        f.line(chips, 0, 4);
        f.tip("提交后站员核验并退回快递员即可自动释放货位并免除保管费；站员处理前您可随时撤回。");
        if (!f.confirm("申请拒收退件", "提交拒收申请")) return;
        String r = reason.getText().strip();
        frame.write(() -> {
            frame.service.requestParcelReturn(frame.actor, p.id(), r);
            return "已提交包裹 " + p.tracking() + " 的拒收退件申请，等待驿站核验交接快递员。";
        });
    }

    /** 学生撤回尚未处理的拒收申请。 */
    void cancelReturn(Parcel p) {
        Form f = new Form(420);
        f.label("运单号", p.tracking());
        f.tip("撤回拒收申请后，包裹将恢复正常待取状态，您可继续凭原取件码或二维码领取。");
        if (!f.confirm("撤回拒收申请", "确认撤回")) return;
        frame.write(() -> {
            frame.service.cancelParcelReturn(frame.actor, p.id());
            return "已撤回包裹 " + p.tracking() + " 的拒收申请，恢复待取状态。";
        });
    }

    /** 站员/管理员核验学生拒收申请并交接快递员退回。 */
    void confirmReturn(Parcel p) {
        if (!waiting(p)) return;
        ParcelCase oc = frame.openCase(p.id());
        if (oc == null || !oc.isReturnRequest()) {
            frame.warn("该包裹当前没有待核验的拒收退件申请。");
            return;
        }
        Form f = new Form(500);
        f.label("运单号 / 收件人", p.tracking() + " · " + frame.who(p.studentId()));
        f.label("当前货位", p.slotId());
        f.highlight("学生拒收原因", value(oc.reason(), 360));
        if (oc.hasPhoto()) f.line(buildAsyncCasePhotoBox(oc), 6, 4);
        JTextField note = field("已核验面单并交接快递员原路退回", "退回交接说明（4–180 字）");
        f.addRow("退回交接备注", note);
        f.rule(note, () -> {
            String s = note.getText().strip();
            return (s.length() < 4 || s.length() > 180) ? "请填写 4 至 180 字的退回交接备注" : null;
        });
        f.tip("确认退回后将立即释放货位与取件码、免除超期保管费、取消关联代取委托并通知收件学生。");
        if (!f.confirm("核验退回快递员", "确认退回并释位")) return;
        String n = note.getText().strip();
        frame.write(() -> {
            frame.service.confirmParcelReturn(frame.actor, p.id(), n);
            return "包裹 " + p.tracking() + " 已核验退回快递员，货位 " + p.slotId() + " 已释放。";
        });
    }

    /** 站员/管理员登记到站破损或异常包裹（强制拍照上传存证并挂起拦截出库）。 */
    void reportException(Parcel p) {
        if (!waiting(p)) return;
        Form f = new Form(520);
        f.label("运单号 / 收件人", p.tracking() + " · " + frame.who(p.studentId()));
        f.label("所在货位", p.slotId());
        JTextField reason = field("", "请描述破损/漏液/面单异常等具体情况（4–180 字）");
        f.addRow("异常情况说明", reason);
        f.rule(reason, () -> {
            String s = reason.getText().strip();
            return (s.length() < 4 || s.length() > 180) ? "请填写 4 至 180 字的具体异常说明" : null;
        });

        final byte[][] photoHolder = new byte[1][];
        JLabel photoStatus = text("尚未选择异常现场照片（登记破损件必须上传现场拍照存证）", 12f, true, ALERT_RED);
        JLabel preview = new JLabel("点击下方按钮选择破损现场照片（自动压缩 ≤ 512 KB）", SwingConstants.CENTER);
        preview.setPreferredSize(new Dimension(360, 150));
        preview.setBorder(BorderFactory.createLineBorder(RULE, 1));
        preview.setOpaque(true);
        preview.setBackground(SURFACE_SUBTLE);
        JButton pickBtn = button("选择破损现场照片", null, false, () -> {
            JFileChooser fc = new JFileChooser();
            fc.setDialogTitle("选择破损/异常现场照片（JPG / PNG / WebP）");
            if (fc.showOpenDialog(frame) != JFileChooser.APPROVE_OPTION) return;
            try {
                byte[] compressed = compressPhotoFile(fc.getSelectedFile());
                photoHolder[0] = compressed;
                BufferedImage img = ImageIO.read(new ByteArrayInputStream(compressed));
                preview.setText("");
                preview.setIcon(new ImageIcon(fitImage(img, 360, 150)));
                photoStatus.setText("已就绪：" + fc.getSelectedFile().getName() + "（" + (compressed.length / 1024 + 1) + " KB）");
                photoStatus.setForeground(FOREST);
            } catch (Exception ex) {
                frame.warn("照片读取失败：" + ex.getMessage());
            }
        });
        JPanel pBox = new JPanel(new BorderLayout(0, 6));
        pBox.setOpaque(false);
        pBox.add(photoStatus, BorderLayout.NORTH);
        pBox.add(preview, BorderLayout.CENTER);
        pBox.add(pickBtn, BorderLayout.SOUTH);
        f.line(pBox, 6, 4);
        f.tip("挂起后该包裹在验货解除或办理退件前禁止直接出库，系统将立即通知收件学生看图核验。");
        if (!f.confirm("登记破损/异常件挂起", "拍照挂起并通知")) return;
        if (photoHolder[0] == null || photoHolder[0].length == 0) {
            frame.warn("登记破损/异常件必须选择一张现场照片。");
            return;
        }
        String r = reason.getText().strip();
        frame.write(() -> {
            frame.service.reportParcelException(frame.actor, p.id(), r, photoHolder[0]);
            return "包裹 " + p.tracking() + " 已拍照存证并进入破损/异常挂起状态，已通知收件人。";
        });
    }

    /** 站员/管理员处置破损/异常挂起件（解除挂起恢复领取 或 确认破损退回快递员）。 */
    void resolveException(Parcel p) {
        if (!waiting(p)) return;
        ParcelCase oc = frame.openCase(p.id());
        if (oc == null || !oc.isDamageHold()) {
            frame.warn("该包裹当前不处于破损/异常挂起状态。");
            return;
        }
        Form f = new Form(540);
        f.label("运单号 / 收件人", p.tracking() + " · " + frame.who(p.studentId()));
        f.highlight("登记异常情况", value(oc.reason(), 380));
        if (oc.hasPhoto()) f.line(buildAsyncCasePhotoBox(oc), 6, 4);
        JComboBox<Choice> actionBox = new JComboBox<>(new Choice[]{
                new Choice("RELEASE", "验货无误·解除挂起（恢复正常待取）"),
                new Choice("RETURN", "确认破损·退回快递员（释放货位并免除费用）")
        });
        actionBox.setFont(font(13.5f, true));
        actionBox.setBackground(WHITE);
        actionBox.setForeground(INK);
        JTextField note = field("", "请输入现场验货或退回交接结论（4–180 字）");
        f.addRow("处置方式", actionBox);
        f.addRow("处置结论", note);
        f.rule(note, () -> {
            String s = note.getText().strip();
            return (s.length() < 4 || s.length() > 180) ? "请填写 4 至 180 字的处置结论" : null;
        });
        if (!f.confirm("处置破损/异常挂起件", "确认处置")) return;
        boolean ret = "RETURN".equals(((Choice) actionBox.getSelectedItem()).key());
        String n = note.getText().strip();
        frame.write(() -> {
            frame.service.resolveParcelException(frame.actor, p.id(), ret, n);
            return ret
                    ? "异常包裹 " + p.tracking() + " 已确认破损退回快递员，货位 " + p.slotId() + " 已释放。"
                    : "包裹 " + p.tracking() + " 已解除异常挂起，恢复正常待取状态。";
        });
    }

    /** 管理员专属：长期滞留僵尸件清架归档。 */
    void clearStale(Parcel p) {
        if (!waiting(p)) return;
        long overH = p.overdue(frame.data.now()) ? java.time.Duration.between(p.deadline(), frame.data.now()).toHours() : 0;
        Form f = new Form(480);
        f.label("运单号 / 收件人", p.tracking() + " · " + frame.who(p.studentId()));
        f.label("所在货位 / 超期时长", p.slotId() + " · 已超期 " + overH + " 小时");
        JTextField note = field("长期滞留无人认领，统一清架退回分拨中心", "清架归档说明（4–180 字）");
        f.addRow("清架归档说明", note);
        f.rule(note, () -> {
            String s = note.getText().strip();
            return (s.length() < 4 || s.length() > 180) ? "请填写 4 至 180 字的清架归档说明" : null;
        });
        f.tip("仅允许管理员清架超期满 " + StationService.STALE_CLEAR_MIN_OVERDUE_HOURS + " 小时的僵尸件；清架后立即释放货位并归档审计日志。");
        if (!f.confirm("长期滞留件清架归档", "确认清架释位")) return;
        String n = note.getText().strip();
        frame.write(() -> {
            frame.service.clearStaleParcel(frame.actor, p.id(), n);
            return "滞留包裹 " + p.tracking() + " 已清架归档，货位 " + p.slotId() + " 已释放。";
        });
    }

    /** 站员/管理员柜台移库换位窗。 */
    void relocate(Parcel p) {
        if (!waiting(p)) return;
        List<Slot> freeSlots = frame.data.slots().stream()
                .filter(s -> s.active() && s.kindId().equals(p.kindId())
                        && !s.id().equals(p.slotId())
                        && frame.data.parcels().stream().noneMatch(x -> x.waiting() && s.id().equals(x.slotId())))
                .toList();
        if (freeSlots.isEmpty()) {
            frame.warn("当前没有同类型（" + frame.kind(p.kindId()) + "）的其它空闲货位可供移库。");
            return;
        }
        Form f = new Form(460);
        f.label("运单号 / 收件人", p.tracking() + " · " + frame.who(p.studentId()));
        f.label("当前货位 / 类型", p.slotId() + " · " + frame.kind(p.kindId()));
        JComboBox<Choice> slotBox = new JComboBox<>();
        slotBox.setFont(font(13.5f, true));
        slotBox.setForeground(INK);
        slotBox.setBackground(WHITE);
        slotBox.putClientProperty("FlatLaf.style", Map.of(
                "arc", 0, "borderWidth", 1.25f, "borderColor", Color.BLACK, "focusedBorderColor", CRIMSON));
        for (Slot s : freeSlots) slotBox.addItem(new Choice(s.id(), s.id() + "（" + s.zone() + " · 空闲）"));
        JTextField reason = field("货架整理调位", "移库原因（选填，最多 80 字）");
        f.addRow("目标空闲货位", slotBox);
        f.addRow("移库原因", reason);
        f.rule(reason, () -> reason.getText().strip().length() > 80 ? "移库原因不能超过 80 个字符" : null);
        f.tip("确认后将在排他行锁下原子变更货位，并自动向收件人及代取人发送站内换位通知（原 6 位取件码不变）。");
        if (!f.confirm("移库换位", "确认换位")) return;
        String targetSlot = ((Choice) slotBox.getSelectedItem()).key();
        String r = reason.getText().strip();
        frame.write(() -> {
            Parcel moved = frame.service.relocateParcel(frame.actor, p.id(), targetSlot, r);
            return "运单 " + moved.tracking() + " 已移库至货位 " + moved.slotId() + "，已通知收件学生。";
        });
    }

    /** 受托人确认接受代取委托：查明收件人期望放置地点与备注后接单，接单后解锁 6 位有效取件码。 */
    void acceptDelegation(Parcel p) {
        if (!waiting(p)) return;
        Delegation del = frame.activeDelegation(p.id());
        if (del == null || !del.isPendingAccept()) {
            frame.warn("当前包裹不在待接单状态，请刷新查看。");
            return;
        }
        Form f = new Form(480);
        f.label("运单号", p.tracking());
        f.label("委托同学", frame.who(p.studentId()));
        if (!del.ownerPhone().isEmpty()) f.label("收件人电话", del.ownerPhone());
        f.label("类型及货位", frame.kind(p.kindId()) + " · " + p.slotId());
        f.label("免费截止", date(p.deadline()));
        f.label("交付方式", del.deliveryModeLabel());
        f.highlight("约定放置地点", value(del.targetLocation(), f.width - 120));
        if (!del.ownerNote().isEmpty()) f.label("收件人备注", del.ownerNote());
        if (!del.feeNote().isEmpty()) f.label("费用/时间约定", del.feeNote());
        JTextField reply = field("", "选填接单留言（如：下午 17:30 下课帮你带回宿舍）");
        f.addRow("接单回复（选填）", reply);
        f.rule(reply, () -> reply.getText().strip().length() > 160 ? "接单留言不能超过 160 个字符" : null);
        f.tip("确认接单后系统将为您解锁 6 位有效取件码；从驿站取件后，请按约定地点交付并拍照上传送达凭证。");
        if (!f.confirm("接受代取委托", "确认接单")) return;
        String replyNote = reply.getText().strip();
        frame.write(() -> {
            frame.service.acceptDelegation(frame.actor, p.id(), replyNote);
            return "已接受运单 " + p.tracking() + " 的代取委托，6 位取件码已解锁。";
        });
    }

    /** 受托人主动退回代取委托（可填退回原因，自动轮换取件码防旧截屏冒领）。 */
    void declineDelegation(Parcel p) {
        if (!waiting(p)) return;
        Form f = new Form(450);
        f.label("运单号", p.tracking());
        f.label("委托同学", frame.who(p.studentId()));
        f.label("所在货位", p.slotId());
        JTextField reason = field("", "选填退回原因（如：今天外出不在校/课满来不及）");
        f.addRow("退回原因（选填）", reason);
        f.rule(reason, () -> reason.getText().strip().length() > 160 ? "退回原因不能超过 160 个字符" : null);
        f.tip("退回后您将不再拥有该包裹的代取权限，系统会立即轮换新的 6 位取件码并通知原收件同学自行领取或改派。");
        if (!f.confirm("退回代取委托", "确认退回")) return;
        String r = reason.getText().strip();
        frame.write(() -> {
            frame.service.declineDelegation(frame.actor, p.id(), r);
            return "已退回运单 " + p.tracking() + " 的代取委托，原取件码已作废并已通知收件人。";
        });
    }

    /** 收件人实时更新约定放置地点、交付方式、备注与联系电话共享开关。 */
    void editDelegationInstruction(Parcel p) {
        Delegation del = frame.activeDelegation(p.id());
        if (del == null || (!del.isPendingAccept() && !del.isAccepted() && !del.isPicked())) {
            frame.warn("当前代取状态不支持修改交付地点。");
            return;
        }
        Form f = new Form(490);
        f.label("运单号 / 代取人", p.tracking() + " · " + frame.who(del.delegateId()));
        f.label("当前阶段", del.statusLabel());
        JComboBox<Choice> modeBox = deliveryModeBox(del.deliveryMode());
        JTextField loc = field(del.targetLocation(), "如：菊园 3 号楼 412 门口鞋柜上");
        JTextField note = field(del.ownerNote(), "如：生鲜放阴凉处 / 易碎品轻放（选填）");
        JTextField feeNote = field(del.feeNote(), "如：今日 20:00 前 / 超期费事后结清（选填）");
        JCheckBox sharePhone = new JCheckBox("在本次活跃代取期间向代取人显示我的联系电话", del.sharePhone());
        f.addRow("期望交付方式", modeBox);
        f.addRow("约定放置/送达地点", loc);
        f.line(quickLocationStrip(loc), 3, 2);
        f.addRow("交付备注（选填）", note);
        f.addRow("费用/时间约定（选填）", feeNote);
        f.addRow("隐私授权", sharePhone);
        f.rule(loc, () -> name(loc, 120, "约定放置/送达地点"));
        f.rule(note, () -> note.getText().strip().length() > 200 ? "交付备注不能超过 200 个字符" : null);
        f.rule(feeNote, () -> feeNote.getText().strip().length() > 80 ? "费用与时间约定不能超过 80 个字符" : null);
        f.tip("保存后系统会立即通过站内通知告知代取同学新的放置地点与备注。");
        if (!f.confirm("修改代取交付约定", "保存并通知代取人")) return;
        String mode = ((Choice) modeBox.getSelectedItem()).key();
        String targetLoc = loc.getText().strip(), ownerNote = note.getText().strip(), fn = feeNote.getText().strip();
        boolean share = sharePhone.isSelected();
        frame.write(() -> {
            frame.service.updateDelegationInstruction(frame.actor, p.id(), mode, targetLoc, ownerNote, fn, share);
            return "运单 " + p.tracking() + " 的交付地点已更新为：" + targetLoc;
        });
    }

    /** 代取人上传放置位置与现场照片留证（或输入 4 位当面交接码一步直签）。 */
    void deliverDelegation(Parcel p) {
        Delegation del = frame.activeDelegation(p.id());
        if (del == null || (!del.isPicked() && !del.isDelivered())) {
            frame.warn("仅在已代取出库且收件人尚未确认收货时可提交送达凭证。");
            return;
        }
        Form f = new Form(520);
        f.label("运单号 / 收件人", p.tracking() + " · " + frame.who(del.ownerId()));
        if (!del.ownerPhone().isEmpty()) f.label("收件人电话", del.ownerPhone());
        f.highlight("收件人期望地点", value(del.targetLocation(), f.width - 125));
        if (!del.ownerNote().isEmpty()) f.label("收件人备注", del.ownerNote());

        JComboBox<Choice> modeBox = deliveryModeBox(del.deliveryMode());
        JTextField actualLoc = field(
                !del.actualLocation().isEmpty() ? del.actualLocation() : del.targetLocation(),
                "精确填写实际放置位置（如：412 门右侧鞋柜上层）");
        JTextField handoverCode = field("", "当面交接时填收件人出示的 4 位交接码（选填，填对即自动签收）");
        JTextField deliveryNote = field(del.deliveryNote(), "选填送达说明（如：已放妥并套好防尘袋）");

        final byte[][] photoHolder = new byte[1][];
        JLabel photoStatus = text(del.hasPhoto()
                ? "已有历史现场照片（重新选图将覆盖更新）"
                : "尚未选择照片（放至指定地点时必传现场放置照片）", 12f, true, del.hasPhoto() ? FOREST : ALERT_RED);
        JLabel previewLbl = new JLabel(del.hasPhoto() ? "保留现有照片，或点击左侧按钮重新选择" : "点击下方按钮选择现场照片（自动压缩 ≤ 512 KB）", SwingConstants.CENTER);
        previewLbl.setFont(font(12f, false));
        previewLbl.setForeground(MUTED);
        previewLbl.setPreferredSize(new Dimension(340, 150));
        previewLbl.setOpaque(true);
        previewLbl.setBackground(SURFACE_SUBTLE);
        previewLbl.setBorder(BorderFactory.createLineBorder(Color.BLACK, 1));

        JButton pickBtn = button("选择现场照片…", null, false, () -> {
            JFileChooser chooser = new JFileChooser();
            chooser.setDialogTitle("选择快递放置现场照片（JPG / PNG / BMP）");
            chooser.setFileFilter(new FileNameExtensionFilter("图片文件 (*.jpg, *.jpeg, *.png, *.bmp)", "jpg", "jpeg", "png", "bmp"));
            if (chooser.showOpenDialog(frame) != JFileChooser.APPROVE_OPTION) return;
            try {
                byte[] compressed = compressPhotoFile(chooser.getSelectedFile());
                BufferedImage img = ImageIO.read(new ByteArrayInputStream(compressed));
                photoHolder[0] = compressed;
                previewLbl.setText("");
                previewLbl.setIcon(new ImageIcon(fitImage(img, 340, 150)));
                photoStatus.setForeground(FOREST);
                photoStatus.setText("已就绪：" + chooser.getSelectedFile().getName()
                        + "（压缩后 " + String.format(java.util.Locale.ROOT, "%.1f", compressed.length / 1024.0) + " KB）");
            } catch (Exception ex) {
                frame.warn("照片读取失败：" + ex.getMessage());
            }
        });
        JButton clearBtn = button("清除已选", null, false, () -> {
            photoHolder[0] = null;
            previewLbl.setIcon(null);
            previewLbl.setText("已清除本地选中照片");
            photoStatus.setForeground(del.hasPhoto() ? FOREST : ALERT_RED);
            photoStatus.setText(del.hasPhoto() ? "将保留已有现场照片" : "尚未选择照片");
        });
        JPanel photoBar = panel(new FlowLayout(FlowLayout.LEADING, 8, 0));
        photoBar.add(pickBtn);
        photoBar.add(clearBtn);

        f.addRow("实际交付方式", modeBox);
        f.addRow("实际放置/交接位置", actualLoc);
        f.addRow("4 位当面交接码（选填）", handoverCode);
        f.addRow("送达留言（选填）", deliveryNote);
        f.line(photoBar, 8, 4);
        f.line(photoStatus, 2, 4);
        f.line(previewLbl, 2, 4);

        f.rule(actualLoc, () -> name(actualLoc, 120, "实际放置/交接位置"));
        f.rule(handoverCode, () -> {
            String c = handoverCode.getText().strip();
            if (c.isEmpty()) return null;
            return c.matches("[0-9]{4}") ? null : "当面交接码应为 4 位数字";
        });
        f.rule(deliveryNote, () -> deliveryNote.getText().strip().length() > 200 ? "送达留言不能超过 200 个字符" : null);
        f.rule(modeBox, () -> {
            String mode = ((Choice) modeBox.getSelectedItem()).key();
            boolean hasPhoto = photoHolder[0] != null || del.hasPhoto();
            if ("DROP_OFF".equals(mode) && !hasPhoto) {
                return "放至指定地点时必须选择并上传现场放置照片";
            }
            if ("FACE_TO_FACE".equals(mode) && handoverCode.getText().strip().isEmpty()
                    && !hasPhoto && deliveryNote.getText().strip().isEmpty()) {
                return "当面交接未填 4 位交接码时，请上传照片或填写送达说明";
            }
            return null;
        });
        f.tip("放置指定地点请务必清晰拍出快递包裹及周边门牌/参照物；当面交接可输入收件人 4 位交接码一步验码签收。");
        if (!f.confirm("提交代取送达凭证", "提交凭证")) return;

        String mode = ((Choice) modeBox.getSelectedItem()).key();
        String locStr = actualLoc.getText().strip();
        String noteStr = deliveryNote.getText().strip();
        String codeStr = handoverCode.getText().strip();
        byte[] photo = photoHolder[0];
        frame.write(() -> {
            Delegation res = frame.service.submitDelegationDelivery(frame.actor, p.id(), mode, locStr, noteStr, codeStr, photo);
            return res.isConfirmed()
                    ? "当面交接码核验通过，运单 " + p.tracking() + " 已自动签收完结！"
                    : "运单 " + p.tracking() + " 的送达位置与现场照片已提交，已通知收件同学查看并确认收货。";
        });
    }

    /** 收件人查看代取送达现场照片并确认收到包裹（亦支持直达反馈异常）。 */
    void confirmReceipt(Parcel p) {
        Delegation del = frame.activeDelegation(p.id());
        if (del == null || (!del.isPicked() && !del.isDelivered())) {
            frame.warn("当前包裹不处于待确认收货状态。");
            return;
        }
        Form f = new Form(530);
        f.label("运单号 / 代取人", p.tracking() + " · " + frame.who(del.delegateId()));
        f.label("当前交接状态", del.statusLabel());
        if (!del.delegatePhone().isEmpty()) f.label("代取人电话", del.delegatePhone());
        if (!del.handoverCode().isEmpty()) f.number("4 位当面交接核验码", del.handoverCode());
        if (!del.actualLocation().isEmpty()) f.highlight("实际放置位置", value(del.actualLocation(), f.width - 120));
        else f.label("约定放置地点", del.targetLocation());
        if (!del.deliveryNote().isEmpty()) f.label("代取人留言", del.deliveryNote());
        if (del.deliveredAt() != null) f.label("送达时间", date(del.deliveredAt()));
        if (del.hasPhoto()) f.line(buildAsyncPhotoBox(del), 8, 4);

        JTextField confirmNote = field("", "选填收货留言（如：已拿到，谢谢同学！）");
        f.addRow("确认留言（选填）", confirmNote);
        f.rule(confirmNote, () -> confirmNote.getText().strip().length() > 160 ? "签收留言不能超过 160 个字符" : null);
        f.tip("请确认已实际拿到包裹且外包装完好后再点击确认；如按照片位置未找到或有破损，请取消后点击行内「异常」发起申诉。");
        if (!f.confirm("查验凭证并确认收货", "确认已收到包裹")) return;
        String note = confirmNote.getText().strip();
        frame.write(() -> {
            frame.service.confirmDelegationReceipt(frame.actor, p.id(), note);
            return "已确认收到运单 " + p.tracking() + "，本次代取交接圆满完结。";
        });
    }

    /** 收件人反馈代取交接异常（如未找到包裹、破损、超时未送达），流转至驿站介入核查。 */
    void reportDispute(Parcel p) {
        Delegation del = frame.activeDelegation(p.id());
        if (del == null || (!del.isPicked() && !del.isDelivered())) {
            frame.warn("当前包裹状态不可发起交接异常申诉。");
            return;
        }
        Form f = new Form(480);
        f.label("运单号 / 代取人", p.tracking() + " · " + frame.who(del.delegateId()));
        if (!del.actualLocation().isEmpty()) f.label("申报放置位置", del.actualLocation());
        JTextField reason = field("", "请至少填写 4 个字的具体异常情况（最多 200 字）");
        f.addRow("异常情况说明", reason);
        JPanel presets = panel(new FlowLayout(FlowLayout.LEADING, 6, 2));
        for (String tag : new String[]{"按照片位置未找到包裹", "外包装明显破损", "放错楼栋或寝室", "代取后久未交付"}) {
            presets.add(linkButton(tag, true, () -> { reason.setText(tag + "，请求核查"); reason.requestFocusInWindow(); }));
        }
        f.line(presets, 3, 2);
        f.rule(reason, () -> {
            String s = reason.getText().strip();
            return (s.length() < 4 || s.length() > 200) ? "请填写 4 至 200 字的具体异常说明" : null;
        });
        f.tip("提交后将冻结本次交接单并标记为「交接异常」，通知代取人并推送至驿站工作台，由站员调取记录与照片凭证协助核查。");
        if (!f.confirm("反馈代取交接异常", "提交异常申诉")) return;
        String r = reason.getText().strip();
        frame.write(() -> {
            frame.service.reportDelegationDispute(frame.actor, p.id(), r);
            return "运单 " + p.tracking() + " 的交接异常申诉已登记，驿站值班人员将介入处理。";
        });
    }

    /** 一键催办交接或收货确认。 */
    void remindHandover(Parcel p) {
        frame.write(() -> frame.service.remindDelegationHandover(frame.actor, p.id()));
    }

    /** 管理员/站员处理交接异常申诉并结案。 */
    void resolveDispute(Parcel p) {
        Delegation del = frame.activeDelegation(p.id());
        if (del == null || !del.isDisputed()) {
            frame.warn("该包裹当前没有待处理的交接异常申诉。");
            return;
        }
        Form f = new Form(540);
        f.label("运单号", p.tracking());
        f.label("收件人 / 电话", frame.who(del.ownerId()) + (del.ownerPhone().isEmpty() ? "" : " · " + del.ownerPhone()));
        f.label("代取人 / 电话", frame.who(del.delegateId()) + (del.delegatePhone().isEmpty() ? "" : " · " + del.delegatePhone()));
        f.label("约定 / 实际位置", del.targetLocation() + "  →  " + (del.actualLocation().isEmpty() ? "未提交" : del.actualLocation()));
        f.highlight("收件人申诉原因", value(del.disputeReason(), f.width - 125));
        if (del.hasPhoto()) f.line(buildAsyncPhotoBox(del), 8, 4);
        JTextField resolution = field("", "录入站方调取监控/核对照片后的仲裁处理结论（4–200 字）");
        JComboBox<Choice> penaltyBox = new JComboBox<>(new Choice[]{
                new Choice("0", "无责不扣分（0 分）"),
                new Choice("5", "轻微疏忽（代取人信用 -5 分）"),
                new Choice("15", "严重违约/丢件责任（代取人信用 -15 分）")
        });
        penaltyBox.setFont(font(13.5f, true));
        penaltyBox.setForeground(INK);
        penaltyBox.setBackground(WHITE);
        f.addRow("站方处理结论", resolution);
        f.addRow("代取责任扣分", penaltyBox);
        f.rule(resolution, () -> {
            String s = resolution.getText().strip();
            return (s.length() < 4 || s.length() > 200) ? "请填写 4 至 200 字的处理结论" : null;
        });
        f.tip("结案后异常状态将关闭，处理结论与信用变动将同步送达收件人与代取人并永久归档操作日志。");
        if (!f.confirm("处理代取交接异常", "确认结案")) return;
        String res = resolution.getText().strip();
        int penalty = Integer.parseInt(((Choice) penaltyBox.getSelectedItem()).key());
        frame.write(() -> {
            frame.service.resolveDelegationDispute(frame.actor, p.id(), res, penalty);
            return "运单 " + p.tracking() + " 的交接异常已仲裁结案"
                    + (penalty > 0 ? "（代取人信用 -" + penalty + "）" : "") + "，已双向通知当事同学。";
        });
    }

    private JComboBox<Choice> deliveryModeBox(String selected) {
        JComboBox<Choice> box = new JComboBox<>();
        box.setFont(font(13.5f, true));
        box.setForeground(INK);
        box.setBackground(WHITE);
        box.putClientProperty("FlatLaf.style", Map.of(
                "arc", 0, "borderWidth", 1.25f, "borderColor", Color.BLACK, "focusedBorderColor", CRIMSON));
        Choice drop = new Choice("DROP_OFF", "放至指定地点（需拍照留证）");
        Choice face = new Choice("FACE_TO_FACE", "当面交接（4 位交接码 / 确认）");
        box.addItem(drop);
        box.addItem(face);
        box.setSelectedItem("FACE_TO_FACE".equals(selected) ? face : drop);
        return box;
    }

    private JPanel quickLocationStrip(JTextField locField) {
        JPanel row = panel(new FlowLayout(FlowLayout.LEADING, 6, 0));
        for (String preset : new String[]{"宿舍门口鞋柜", "宿舍 1 楼快递架", "宿管值班台", "教学楼/实验室工位"}) {
            row.add(linkButton("+" + preset, true, () -> {
                locField.setText(preset + "（请补充楼栋/房号）");
                locField.requestFocusInWindow();
                locField.selectAll();
            }));
        }
        return row;
    }

    private User resolveStudentInput(String raw) {
        if (raw == null || raw.isBlank()) return null;
        String q = raw.strip();
        User byId = studentById(q);
        if (byId != null) return byId;
        List<User> byName = frame.data.users().stream()
                .filter(u -> u.active() && u.isStudent() && u.name().equalsIgnoreCase(q))
                .toList();
        return byName.size() == 1 ? byName.get(0) : null;
    }

    private List<User> searchActiveStudents(String raw, int limit) {
        String q = raw == null ? "" : raw.strip().toLowerCase(java.util.Locale.ROOT);
        if (q.isEmpty()) return List.of();
        return frame.data.users().stream()
                .filter(u -> u.active() && u.isStudent()
                        && (u.id().toLowerCase(java.util.Locale.ROOT).contains(q)
                        || u.name().toLowerCase(java.util.Locale.ROOT).contains(q)))
                .limit(limit)
                .toList();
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

        Delegation del = frame.activeDelegation(p.id());
        boolean delegateReady = p.delegateId() != null && (del == null || del.isAccepted());
        String delStateText = p.delegateId() == null ? "无委托"
                : (del != null && del.isPendingAccept() ? frame.who(p.delegateId()) + "（待接单，暂不可代取）"
                : frame.who(p.delegateId()) + "（已接单·可代取）");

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
        left.add(dashedDetailRow("代取授权", delStateText, 310));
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
        JPanel quickFill = panel(new FlowLayout(FlowLayout.LEADING, 6, 0));
        quickFill.setAlignmentX(Component.LEFT_ALIGNMENT);
        quickFill.add(linkButton("填入本人(" + p.studentId() + ")", true, () -> {
            picker.setText(p.studentId());
            code.requestFocusInWindow();
        }));
        if (delegateReady) {
            quickFill.add(linkButton("填入代取人(" + p.delegateId() + ")", true, () -> {
                picker.setText(p.delegateId());
                code.requestFocusInWindow();
            }));
        } else if (p.delegateId() != null) {
            quickFill.add(text("代取人尚未确认接单，暂仅支持本人自取", 11.5f, true, ALERT_RED));
        }
        right.add(Box.createVerticalStrut(4));
        right.add(quickFill);
        JComboBox<Choice> chBox = counterChannelBox("CASH", true);
        JTextField waiveYuan = field("0", "减免金额（元，选填）");
        JTextField waiveReason = field("", "减免原因（减免时必填 4 字以上）");

        right.add(Box.createVerticalStrut(10));
        right.add(labeledInput("6 位有效取件码", code));
        if (amount > 0) {
            right.add(Box.createVerticalStrut(8));
            JPanel chBlock = new JPanel(new BorderLayout(0, 4));
            chBlock.setOpaque(false);
            chBlock.setAlignmentX(Component.LEFT_ALIGNMENT);
            chBlock.add(text("收款方式（余额扣取件人校园钱包）", 12.5f, true, INK), BorderLayout.NORTH);
            chBox.setMaximumSize(new Dimension(Integer.MAX_VALUE, 34));
            chBlock.add(chBox, BorderLayout.CENTER);
            chBlock.setMaximumSize(new Dimension(Integer.MAX_VALUE, 56));
            right.add(chBlock);
        }
        right.add(Box.createVerticalStrut(10));
        JPanel tip = tipBox("请当面核对取件人学生证学号及应收费用。若为代取出库，系统将自动流转至“待拍照交付”阶段并生成 4 位当面交接码发给收件人。", 290);
        tip.setAlignmentX(Component.LEFT_ALIGNMENT);
        right.add(tip);
        right.add(Box.createVerticalGlue());

        JPanel split = new JPanel(new GridLayout(1, 2, 0, 0));
        split.setBackground(WHITE);
        split.setBorder(BorderFactory.createLineBorder(Color.BLACK, 1));
        split.setPreferredSize(new Dimension(656, amount > 0 ? 378 : 336));
        split.add(left);
        split.add(right);

        f.line(split, 2, 2);
        if (amount > 0 && frame.admin()) {
            f.addRow("管理员超期费减免（元，选填）", waiveYuan);
            f.addRow("减免原因（选填，减免时必填 4 字以上）", waiveReason);
            f.rule(waiveYuan, () -> {
                String s = waiveYuan.getText().strip();
                if (s.isEmpty()) return null;
                if (!s.matches("[0-9]{1,4}(\\.[0-9]{1,2})?")) return "减免金额格式不正确（最多两位小数）";
                int wc = new BigDecimal(s).movePointRight(2).intValueExact();
                return wc > amount ? "减免金额不能超过本次应收 " + yuan(amount) : null;
            });
            f.rule(waiveReason, () -> {
                String s = waiveYuan.getText().strip();
                int wc = (!s.isEmpty() && s.matches("[0-9]{1,4}(\\.[0-9]{1,2})?"))
                        ? new BigDecimal(s).movePointRight(2).intValueExact() : 0;
                if (wc <= 0) return null;
                String r = waiveReason.getText().strip();
                return (r.length() < 4 || r.length() > 160) ? "执行超期费减免须填写 4 至 160 字原因" : null;
            });
        }
        f.rule(picker, () -> {
            String id = picker.getText().strip();
            if (!p.canPickup(id)) return "请核对学生证，取件人须为收件人或有效代取人";
            if (!id.equalsIgnoreCase(p.studentId()) && !delegateReady) {
                return "代取人尚未在「代取任务」确认接单，暂不可代取";
            }
            return null;
        });
        f.rule(code, () -> code.getText().strip().matches("[0-9]{6}") ? null : "请填写 6 位数字取件码");

        if (!f.confirm("核验出库", amount > 0 ? "确认收款并出库" : "确认出库")) return;
        String actual = picker.getText(), token = code.getText();
        int waiveCents = 0;
        if (amount > 0 && frame.admin()) {
            String s = waiveYuan.getText().strip();
            if (!s.isEmpty() && s.matches("[0-9]{1,4}(\\.[0-9]{1,2})?")) {
                waiveCents = new BigDecimal(s).movePointRight(2).intValueExact();
            }
        }
        final int finalWaive = waiveCents;
        final int finalExpected = amount - finalWaive;
        final String finalChannel = ((Choice) chBox.getSelectedItem()).key();
        final String finalWaiveReason = waiveReason.getText().strip();
        frame.write(() -> {
            int collected = frame.service.checkout(frame.actor, p.tracking(), token, actual, finalExpected,
                    finalChannel, finalWaive, finalWaiveReason);
            String note = collected > 0 ? "（" + Models.channelLabel(finalChannel) + "）"
                    : (finalWaive > 0 ? "（管理员减免 " + yuan(finalWaive) + "）" : "");
            return "运单 " + p.tracking() + " 已出库，实收 " + yuan(collected) + note + "。\n货位 " + p.slotId() + " 已释放。";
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
        Delegation existing = frame.activeDelegation(p.id());
        Form f = new Form(490);
        f.label("运单号", p.tracking());
        JTextField student = field("", "输入代取同学的学号或姓名（如 20250002）");
        JLabel matchHint = text("支持按学号或姓名搜索同校活跃同学（仅展示姓名与学号）", 12f, true, NAVY);
        if (p.delegateId() != null) f.label("原代取人", frame.who(p.delegateId()));
        JComboBox<Choice> modeBox = deliveryModeBox(existing != null ? existing.deliveryMode() : "DROP_OFF");
        JTextField targetLoc = field(existing != null ? existing.targetLocation() : "", "如：菊园 3 号楼 412 门口鞋柜上");
        JTextField ownerNote = field(existing != null ? existing.ownerNote() : "", "如：易碎轻放 / 放好拍张照告诉我（选填）");
        JTextField feeNote = field(existing != null ? existing.feeNote() : "", "如：今日 20:00 前 / 如有超期费我事后结清（选填）");
        JCheckBox sharePhone = new JCheckBox("仅在本次有效代取期间向代取人显示我的联系电话", existing == null || existing.sharePhone());

        f.addRow("代取同学", student);
        f.line(matchHint, 3, 2);
        f.addRow("期望交付方式", modeBox);
        f.addRow("约定放置/送达地点", targetLoc);
        f.line(quickLocationStrip(targetLoc), 3, 2);
        f.addRow("交付备注（选填）", ownerNote);
        f.addRow("费用/时间约定（选填）", feeNote);
        f.addRow("隐私授权", sharePhone);
        DocumentListener watch = new DocumentListener() {
            void sync() {
                User m = resolveStudentInput(student.getText());
                if (student.getText().isBlank()) {
                    matchHint.setForeground(NAVY);
                    matchHint.setText("支持按学号或姓名搜索同校活跃同学（仅展示姓名与学号）");
                } else if (m != null && !m.id().equals(frame.actor.id())) {
                    matchHint.setForeground(FOREST);
                    matchHint.setText("已匹配：" + m.name() + "（" + m.id() + "）");
                } else {
                    List<User> hits = searchActiveStudents(student.getText(), 3).stream()
                            .filter(u -> !u.id().equals(frame.actor.id())).toList();
                    if (hits.isEmpty()) {
                        matchHint.setForeground(ALERT_RED);
                        matchHint.setText("未找到匹配的其他活跃同学");
                    } else {
                        matchHint.setForeground(NAVY);
                        StringBuilder sb = new StringBuilder("候选：");
                        for (int i = 0; i < hits.size(); i++) {
                            if (i > 0) sb.append(" / ");
                            sb.append(hits.get(i).name()).append('(').append(hits.get(i).id()).append(')');
                        }
                        matchHint.setText(sb.toString());
                    }
                }
            }
            public void insertUpdate(DocumentEvent e) { sync(); }
            public void removeUpdate(DocumentEvent e) { sync(); }
            public void changedUpdate(DocumentEvent e) { sync(); }
        };
        student.getDocument().addDocumentListener(watch);
        f.rule(student, () -> {
            User target = resolveStudentInput(student.getText());
            if (target == null || target.id().equals(frame.actor.id())) return "请填写另一名已启用学生的学号或唯一姓名";
            return target.id().equals(p.delegateId()) ? "该同学已是当前代取人，请核对学号" : null;
        });
        f.rule(targetLoc, () -> name(targetLoc, 120, "约定放置/送达地点"));
        f.rule(ownerNote, () -> ownerNote.getText().strip().length() > 200 ? "交付备注不能超过 200 个字符" : null);
        f.rule(feeNote, () -> feeNote.getText().strip().length() > 80 ? "费用与时间约定不能超过 80 个字符" : null);
        f.tip("安全机制：发出邀请后，须待受托人在「代取任务」确认接单后才会解锁 6 位取件码；取件后对方须拍照上传放置位置供您核验签收。");
        while (f.confirm("委托代取", "核对姓名")) {
            User target = resolveStudentInput(student.getText());
            if (target == null || target.id().equals(frame.actor.id())) { frame.warn("请填写另一名有效学生的学号或姓名。"); continue; }
            String mode = ((Choice) modeBox.getSelectedItem()).key();
            String modeLabel = ((Choice) modeBox.getSelectedItem()).label();
            String locStr = targetLoc.getText().strip();
            String noteStr = ownerNote.getText().strip();
            String feeStr = feeNote.getText().strip();
            boolean share = sharePhone.isSelected();
            Form review = new Form(460);
            review.label("运单号", p.tracking());
            review.highlight("授权给", value(frame.who(target.id()), review.width - 115));
            review.label("交付方式", modeLabel);
            review.label("约定放置地点", locStr);
            if (!noteStr.isEmpty()) review.label("交付备注", noteStr);
            review.tip(p.delegateId() == null
                    ? "确认后将向对方发出代取邀请（暂不泄露取件码），对方点击接单后自动下发取件码。"
                    : "确认后原取件码立即失效，并向新受托人发出代取邀请，待对方接单后生效。");
            if (!review.confirm("核对代取人", "确认委托")) continue;
            frame.write(() -> {
                frame.service.delegate(frame.actor, p.id(), target.id(), mode, locStr, noteStr, feeStr, share);
                return "已向 " + target.name() + " 发起代取委托，待对方确认接单后系统将发放取件码。";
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

    /** 统一自助个人资料维护窗（手机号 + 提醒邮箱）。 */
    void profile() {
        User self = frame.data.users().stream().filter(u -> u.id().equals(frame.actor.id())).findFirst().orElse(frame.actor);
        Form f = new Form(460);
        f.label("账号 / 角色", self.id() + " · " + self.name() + "（" + self.roleLabel() + "）");
        JTextField phone = field(self.phone(), "11 位手机号，可留空");
        JTextField email = field(self.email(), "例如 1265466664@qq.com（用于临期提醒与找回密码）");
        f.addRow("联系电话（选填）", phone);
        f.addRow("提醒邮箱（选填）", email);
        f.rule(phone, () -> phone.getText().strip().matches("(?:[0-9]{11})?") ? null : "手机号须为 11 位数字或留空");
        f.rule(email, () -> {
            String s = email.getText().strip();
            return s.isEmpty() || s.matches("^[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}$") ? null : "请输入有效邮箱地址或留空";
        });
        f.tip("绑定提醒邮箱后，包裹临期或超期时将由 1265466664@qq.com 自动发信提醒；学生账号还可通过该邮箱自助找回密码。");
        if (!f.confirm("个人资料与提醒设置", "保存资料")) return;
        String nextPhone = phone.getText().strip(), nextEmail = email.getText().strip();
        frame.write(() -> {
            frame.service.updateOwnProfile(frame.actor, nextPhone, nextEmail);
            return "个人资料已更新。";
        });
    }

    /** 管理员专属：新增或编辑值班站员账号。 */
    void staffAccount(User current) {
        boolean create = current == null;
        Form f = new Form(460);
        JTextField id = id(create ? null : current.id(), "站员工号，如 staff02");
        JTextField name = field(create ? "" : current.name(), "值班站员姓名");
        JTextField phone = field(create ? "" : current.phone(), "11 位手机号");
        JTextField email = field(create ? "" : current.email(), "工作邮箱（选填）");
        JPasswordField pass = secret(create ? "6 至 64 位初始口令" : "留空保留原密码");
        JCheckBox active = new JCheckBox("启用站员账号（停用后立即踢出在线会话）", create || current.active());
        f.addRow("站员工号", id);
        f.addRow("姓名", name);
        f.addRow("联系电话（选填）", phone);
        f.addRow("联系邮箱（选填）", email);
        f.addRow(create ? "初始密码" : "重置密码（选填）", pass);
        f.addRow("状态", active);
        if (create) f.rule(id, () -> frame.data.users().stream().anyMatch(u -> u.id().equalsIgnoreCase(id.getText().strip()))
                ? "该工号或账号已存在" : identifier(id, 32, "站员工号"));
        f.rule(name, () -> name(name, 40, "站员姓名"));
        f.rule(phone, () -> phone.getText().strip().matches("(?:[0-9]{11})?") ? null : "请输入 11 位手机号或留空");
        f.rule(email, () -> {
            String s = email.getText().strip();
            return s.isEmpty() || s.matches("^[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}$") ? null : "请输入有效邮箱地址或留空";
        });
        f.rule(pass, () -> password(pass, !create));
        f.tip("站员可办理包裹入库、取件码核销、移库换位、催取发信与站内公告，无权修改系统 SMTP 授权码与货架费率规则。");
        if (!f.confirm(create ? "新增站员账号" : "编辑站员账号", "保存")) return;
        User u = new User(id.getText(), name.getText(), "STAFF", phone.getText(), email.getText(), active.isSelected());
        String password = new String(pass.getPassword());
        frame.write(() -> { frame.service.saveStaff(frame.actor, u, password, create); return "站员账号已保存。"; });
    }

    /** 管理员专属：按前缀和起止编号批量开设整排货位。 */
    void batchSlots() {
        Form f = new Form(460);
        JTextField prefix = field("E", "前缀，如 E（将生成 E-01、E-02…）");
        JTextField zone = field("E 区", "分区名称，如 E 区");
        JComboBox<Choice> types = choices("NORMAL", true);
        if (types.getItemCount() == 0) { frame.warn("请先启用至少一种快递类型"); return; }
        JTextField startNo = field("1", "起始编号（1–999）");
        JTextField count = field("8", "批量数量（1–50）");
        f.addRow("货位前缀", prefix);
        f.addRow("所属分区", zone);
        f.addRow("适用类型", types);
        f.addRow("起始编号", startNo);
        f.addRow("新增数量", count);
        f.rule(prefix, () -> prefix.getText().strip().matches("[\\p{IsHan}A-Za-z0-9_]{1,10}") ? null : "前缀仅支持 1–10 位汉字/字母/数字/下划线");
        f.rule(zone, () -> name(zone, 20, "分区"));
        f.rule(startNo, () -> {
            String s = startNo.getText().strip();
            return s.matches("[0-9]{1,3}") && Integer.parseInt(s) >= 1 ? null : "起始编号须为 1 至 999 整数";
        });
        f.rule(count, () -> {
            String s = count.getText().strip();
            return s.matches("[0-9]{1,2}") && Integer.parseInt(s) >= 1 && Integer.parseInt(s) <= 50 ? null : "单次数量须为 1 至 50 整数";
        });
        f.tip("单事务原子生成整排货位；若其中任意编号已存在，系统将整批回滚并提示调整。");
        if (!f.confirm("批量新增货位", "批量生成")) return;
        String pre = prefix.getText().strip(), zn = zone.getText().strip(), kindId = ((Choice) types.getSelectedItem()).key();
        int st = Integer.parseInt(startNo.getText().strip()), cnt = Integer.parseInt(count.getText().strip());
        frame.write(() -> {
            int created = frame.service.batchCreateSlots(frame.actor, pre, zn, kindId, st, cnt);
            return "已成功在 " + zn + " 批量新增 " + created + " 个可用货位。";
        });
    }

    /** 发布站内通知（管理员支持 ALL 全站公告或定向通知；站员仅支持向具体学号发送定向通知）。 */
    void publishNotice() {
        boolean canBroadcast = frame.admin();
        Form f = new Form(480);
        JTextField target = field(canBroadcast ? "ALL" : "",
                canBroadcast ? "填 ALL 广播全部活跃学生，或填指定学号/姓名" : "输入活跃学生学号或姓名（站员仅可发定向通知）");
        JTextArea content = new JTextArea(4, 30);
        content.setLineWrap(true);
        content.setWrapStyleWord(true);
        content.setFont(font(13.5f, false));
        content.setForeground(INK);
        content.setBackground(WHITE);
        content.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(Color.BLACK, 1), gap(6, 8, 6, 8)));
        JScrollPane contentScroll = new JScrollPane(content);
        contentScroll.setBorder(null);
        f.addRow(canBroadcast ? "通知对象" : "收件学生", target);
        f.addRow("通知内容", contentScroll);
        contentScroll.setPreferredSize(new Dimension(f.width, 96));
        f.rule(target, () -> {
            String t = target.getText().strip();
            if (t.isEmpty() || "ALL".equalsIgnoreCase(t)) {
                return canBroadcast ? null : "仅管理员可发布全站公告，站员请填写具体学生学号或姓名";
            }
            return resolveStudentInput(t) == null
                    ? (canBroadcast ? "请填 ALL（全员）或准确的活跃学生学号/唯一姓名" : "请输入准确的活跃学生学号或唯一姓名")
                    : null;
        });
        f.rule(content, () -> {
            String s = content.getText().strip();
            return s.isEmpty() || s.length() > 240 ? "通知内容须为 1 至 240 个字符" : null;
        });
        f.tip(canBroadcast
                ? "适用于期末营业时间调整、暴雨延时取件公告或对个别滞留同学发送专属提醒。"
                : "站员仅可向具体收件学生发送一对一定向站内通知；全站群发公告须由管理员发布。");
        if (!f.confirm(canBroadcast ? "发布站内通知 / 全站公告" : "发送学生定向站内通知", "立即发送")) return;
        String rawTarget = target.getText().strip();
        String finalTarget = (canBroadcast && (rawTarget.isEmpty() || "ALL".equalsIgnoreCase(rawTarget)))
                ? "ALL" : resolveStudentInput(rawTarget).id();
        String body = content.getText().strip();
        frame.write(() -> {
            int n = frame.service.publishNotice(frame.actor, finalTarget, body);
            return "ALL".equals(finalTarget)
                    ? "全站公告已成功送达 " + n + " 名活跃学生。"
                    : "定向通知已成功发送给 " + finalTarget + "。";
        });
    }

    /** 学生本人绑定或修改接收到期提醒的 QQ 邮箱（兼容入口，转至统一个人资料窗）。 */
    void bindOwnEmail() {
        profile();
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

    /** 早高峰批量入库上架窗（支持 CSV / 扫码枪连扫多行导入，成功后一键弹出离线二维码货架贴纸预览与打印）。 */
    void batchReceive() {
        JComboBox<Choice> defKind = choices("NORMAL", true);
        if (defKind.getItemCount() == 0) { frame.warn("当前没有启用的快递类型，请先启用类型。"); return; }
        Form f = new Form(560);
        JTextArea area = new JTextArea(8, 42);
        area.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 13));
        area.setForeground(INK);
        area.setBackground(WHITE);
        area.setLineWrap(false);
        area.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(Color.BLACK, 1), gap(6, 8, 6, 8)));
        JScrollPane scroll = new JScrollPane(area);
        scroll.setPreferredSize(new Dimension(f.width, 168));
        scroll.setBorder(null);

        JPanel tools = panel(new FlowLayout(FlowLayout.LEADING, 8, 0));
        tools.add(linkButton("填入 3 条示例", true, () -> {
            long ts = System.currentTimeMillis() % 10000;
            area.setText("运单号, 学号, 类型\n"
                    + "BATCH" + ts + "A, 20250001, NORMAL\n"
                    + "BATCH" + ts + "B, 20250002, FRESH\n"
                    + "BATCH" + ts + "C, 20250003, LARGE");
        }));
        tools.add(linkButton("清空", false, () -> area.setText("")));

        f.addRow("默认快递类型", defKind);
        f.addRow("批量入库清单", scroll);
        f.line(tools, 2, 4);
        f.rule(area, () -> area.getText().isBlank() ? "请粘贴或录入至少 1 条“运单号, 学号[, 类型]”记录" : null);
        f.tip("支持逗号/制表符/空格分隔（每行 2–3 列，类型支持 NORMAL/FRESH/LARGE 或中文，留空按默认类型）；单事务最多 50 件，任一行错误自动整批回滚。");
        if (!f.confirm("批量入库上架（早高峰极速上架）", "批量入库并生成贴纸")) return;

        String raw = area.getText();
        String dk = ((Choice) defKind.getSelectedItem()).key();
        final java.util.concurrent.atomic.AtomicReference<List<Parcel>> createdHolder = new java.util.concurrent.atomic.AtomicReference<>();
        frame.writeThen(() -> {
            List<BatchReceiveRequest> reqs = StationService.parseBatchReceiveLines(raw, dk);
            BatchReceiveResult res = frame.service.receiveBatch(frame.actor, reqs);
            createdHolder.set(res.parcels());
            return "批量入库上架成功：共入库 " + res.count() + " 件，已均衡分位并发送通知。\n关闭提示后将自动打开离线二维码货架贴纸预览窗。";
        }, () -> {
            List<Parcel> created = createdHolder.get();
            if (created != null && !created.isEmpty()) {
                shelfLabels(created, "新入库批次货架二维码贴纸（共 " + created.size() + " 张）");
            }
        });
    }

    private static BufferedImage renderQrImage(String payload, int modulePx, int quiet) {
        boolean[][] m = QrCode.encode(payload);
        int n = m.length, q = Math.max(2, quiet), px = Math.max(2, modulePx);
        int dim = (n + 2 * q) * px;
        BufferedImage img = new BufferedImage(dim, dim, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        try {
            g.setColor(Color.WHITE);
            g.fillRect(0, 0, dim, dim);
            g.setColor(Color.BLACK);
            for (int r = 0; r < n; r++) {
                for (int c = 0; c < n; c++) {
                    if (m[r][c]) g.fillRect((c + q) * px, (r + q) * px, px, px);
                }
            }
        } finally {
            g.dispose();
        }
        return img;
    }

    /** 离线标准二维码货架贴纸预览、原生打印（PrinterJob）与离线 HTML 导出窗。 */
    void shelfLabels(List<Parcel> parcels, String title) {
        if (parcels == null || parcels.isEmpty()) { frame.warn("没有可打印贴纸的在库包裹。"); return; }
        Form f = new Form(660);
        f.label("打印批次", title);
        JPanel grid = new JPanel(new GridLayout(0, 2, 8, 8));
        grid.setBackground(WHITE);
        grid.setBorder(gap(6, 6, 6, 6));
        for (Parcel p : parcels) {
            JPanel card = new JPanel(new BorderLayout(8, 0));
            card.setBackground(WHITE);
            card.setBorder(BorderFactory.createCompoundBorder(
                    BorderFactory.createLineBorder(Color.BLACK, 1), gap(8, 10, 8, 10)));
            JPanel info = new JPanel();
            info.setOpaque(false);
            info.setLayout(new BoxLayout(info, BoxLayout.Y_AXIS));
            info.add(text(p.slotId() + "   " + p.code(), 16f, true, INK));
            info.add(Box.createVerticalStrut(4));
            info.add(text("运单：" + p.tracking(), 12f, true, INK));
            info.add(text("收件：" + frame.who(p.studentId()), 12f, false, INK));
            info.add(text("类型：" + frame.kind(p.kindId()) + " · " + date(p.deadline()), 11.5f, false, MUTED));
            card.add(info, BorderLayout.CENTER);
            try {
                BufferedImage qrImg = renderQrImage(QrCode.voucherPayload(p.tracking(), p.code()), 3, 2);
                JLabel qrLbl = new JLabel(new ImageIcon(fitImage(qrImg, 76, 76)));
                qrLbl.setBorder(BorderFactory.createLineBorder(Color.BLACK, 1));
                card.add(qrLbl, BorderLayout.EAST);
            } catch (Exception ignored) {}
            grid.add(card);
        }
        JScrollPane sc = new JScrollPane(grid);
        sc.setPreferredSize(new Dimension(620, Math.min(360, Math.max(150, ((parcels.size() + 1) / 2) * 114))));
        sc.setBorder(BorderFactory.createLineBorder(Color.BLACK, 1));
        f.line(sc, 6, 6);

        JPanel bar = panel(new FlowLayout(FlowLayout.LEADING, 8, 0));
        bar.add(button("原生打印贴纸", null, true, () -> {
            java.awt.print.PrinterJob job = java.awt.print.PrinterJob.getPrinterJob();
            job.setJobName(title);
            job.setPrintable((graphics, pageFormat, pageIndex) -> {
                if (pageIndex > 0) return java.awt.print.Printable.NO_SUCH_PAGE;
                Graphics2D g2 = (Graphics2D) graphics;
                g2.translate(pageFormat.getImageableX(), pageFormat.getImageableY());
                double scale = Math.min(pageFormat.getImageableWidth() / Math.max(1, grid.getWidth()),
                        pageFormat.getImageableHeight() / Math.max(1, grid.getHeight()));
                if (scale < 1.0) g2.scale(scale, scale);
                grid.printAll(g2);
                return java.awt.print.Printable.PAGE_EXISTS;
            });
            if (job.printDialog()) {
                try { job.print(); frame.info("已将货架贴纸发送至打印队列。"); }
                catch (Exception ex) { frame.warn("打印失败：" + ex.getMessage()); }
            }
        }));
        bar.add(button("导出离线打印 HTML…", "export", false, () -> {
            JFileChooser chooser = new JFileChooser();
            chooser.setSelectedFile(new File("shelf-labels.html"));
            if (chooser.showSaveDialog(frame) != JFileChooser.APPROVE_OPTION) return;
            File out = chooser.getSelectedFile();
            List<Long> ids = parcels.stream().map(Parcel::id).toList();
            frame.job("正在生成离线二维码贴纸页…", () -> {
                String html = frame.service.shelfLabelsHtml(frame.actor, ids, title);
                java.nio.file.Files.writeString(out.toPath(), html, java.nio.charset.StandardCharsets.UTF_8);
                return out.getAbsolutePath();
            }, path -> frame.info("离线货架二维码贴纸页已保存：\n" + path + "\n用浏览器打开即可零外链打印 A4/热敏贴纸。"), frame::warn);
        }));
        f.line(bar, 4, 4);
        f.tip("贴纸内嵌标准 ISO/IEC 18004 二维码（ZZUEXP|V1|运单号|取件码），全程离线生成，柜台扫码枪即扫即合单。");
        f.showInfo("离线二维码货架贴纸预览");
    }

    /** 学生将本人待取包裹发布到校内公开代取广场（抢单前自动隐去姓名、学号、运单号、门牌与取件码）。 */
    void publishPool(Parcel p) {
        if (!waiting(p)) return;
        Form f = new Form(500);
        f.label("运单号 / 货位", p.tracking() + " · " + p.slotId() + "（" + frame.kind(p.kindId()) + "）");
        JTextField dormArea = field("菊园片区", "公开可见的宿舍片区，如 菊园片区 / 松园片区");
        JPanel areaPresets = panel(new FlowLayout(FlowLayout.LEADING, 6, 0));
        for (String a : new String[]{"菊园片区", "松园片区", "柳园片区", "荷园片区", "核心教学区"}) {
            areaPresets.add(linkButton(a, true, () -> dormArea.setText(a)));
        }
        JComboBox<Choice> modeBox = deliveryModeBox("DROP_OFF");
        JTextField targetLoc = field("", "仅抢单成功后向代取人解锁（如：菊园 3 号楼 412 门口鞋柜）");
        JTextField rewardNote = field("顺路酬谢 2 元", "如：顺路酬谢 2 元 / 请喝奶茶（最多 80 字）");
        JTextField ownerNote = field("", "选填包裹特征或轻放提示（勿写具体房号与隐私）");
        JCheckBox sharePhone = new JCheckBox("仅在有人抢单成功后向该代取人临时显示我的手机号", true);

        f.addRow("公开宿舍片区", dormArea);
        f.line(areaPresets, 2, 2);
        f.addRow("期望交付方式", modeBox);
        f.addRow("详细放置地点", targetLoc);
        f.addRow("顺路酬谢说明", rewardNote);
        f.addRow("包裹备注（选填）", ownerNote);
        f.addRow("隐私授权", sharePhone);
        f.rule(dormArea, () -> name(dormArea, 60, "公开宿舍片区"));
        f.rule(targetLoc, () -> name(targetLoc, 120, "详细放置地点"));
        f.rule(rewardNote, () -> rewardNote.getText().strip().length() > 80 ? "酬谢说明不能超过 80 个字符" : null);
        f.tip("隐私最小化保护：公开广场仅展示片区、货区、快递类型与酬劳；姓名、学号、运单号、门牌与 6 位取件码均隐藏，仅向并发抢单胜出的唯一同学解锁。");
        if (!f.confirm("发布至校内公开代取广场", "确认公开挂单")) return;
        String area = dormArea.getText().strip(), mode = ((Choice) modeBox.getSelectedItem()).key();
        String loc = targetLoc.getText().strip(), rw = rewardNote.getText().strip(), note = ownerNote.getText().strip();
        boolean share = sharePhone.isSelected();
        frame.write(() -> {
            frame.service.publishPoolOrder(frame.actor, p.id(), area, mode, loc, note, rw, share);
            return "运单 " + p.tracking() + " 已发布至公开代取广场（" + area + "），抢单前已隐藏门牌与取件码。";
        });
    }

    /** 校内同学在公开代取广场抢单承接（要求信用分 >= 60，行锁防并发超卖）。 */
    void claimPool(PoolOrder po) {
        CreditSummary my = frame.creditOf(frame.actor.id());
        Form f = new Form(490);
        f.label("广场单号 / 片区", "#" + po.id() + " · " + po.dormArea());
        f.label("货区与快递类型", (po.zoneHint().isEmpty() ? "驿站货架" : po.zoneHint()) + " · " + po.kindName());
        f.label("期望交付方式", po.deliveryModeLabel());
        f.highlight("顺路酬谢说明", value(po.rewardNote(), f.width - 125));
        if (!po.ownerNote().isEmpty()) f.label("发单人提示", po.ownerNote());
        f.label("您的代取信用", my.score() + " 分（" + my.tier() + " · 抢单门槛 ≥ 60 分）");
        JTextField reply = field("正在去驿站路上，顺路帮你带回", "给发单同学的抢单留言（选填，最多 160 字）");
        f.addRow("抢单留言（选填）", reply);
        f.rule(reply, () -> reply.getText().strip().length() > 160 ? "留言不能超过 160 个字符" : null);
        f.tip("点击确认抢单后由数据库行锁原子判定归属；抢单成功立即转入您的「代取任务」并解锁 6 位取件码与详细送达地点；按时完单信用 +3，接单后反悔退回 -2。");
        if (!f.confirm("公开代取广场 · 抢单接取", "立即抢单")) return;
        String rep = reply.getText().strip();
        frame.write(() -> {
            Delegation d = frame.service.claimPoolOrder(frame.actor, po.id(), rep);
            return "抢单成功！运单 " + d.tracking() + " 已转入您的「代取任务」，6 位取件码与详细送达地点【" + d.targetLocation() + "】已解锁。";
        });
    }

    /** 撤回尚未被抢走的公开代取广场挂单。 */
    void cancelPool(PoolOrder po) {
        Form f = new Form(440);
        f.label("广场单号 / 片区", "#" + po.id() + " · " + po.dormArea());
        if (!po.tracking().isEmpty()) f.label("运单号", po.tracking());
        f.label("酬谢说明", po.rewardNote());
        f.tip("撤回后该单将立即从公开代取广场下架，包裹保持在库待您自取或定向委托。");
        if (!f.confirm("撤回公开代取挂单", "确认撤回")) return;
        frame.write(() -> {
            frame.service.cancelPoolOrder(frame.actor, po.id());
            return "公开代取挂单 #" + po.id() + " 已撤回下架。";
        });
    }

    /** 查看个人代取信用画像与变更流水（或站方查看全校学生信用榜单）。 */
    void creditDetail(String studentId) {
        Form f = new Form(620);
        if (studentId != null && !studentId.isBlank()) {
            CreditSummary cs = frame.creditOf(studentId);
            f.highlight("当前代取信用", value(cs.score() + " 分 · " + cs.tier()
                    + (cs.canClaimPool() ? "（可参与广场抢单）" : "（低于 60 分，暂限广场抢单）"), f.width - 125));
            f.label("历史履约统计", "按时签收 " + cs.completedCount() + " 次 · 接单退回 " + cs.cancelledCount()
                    + " 次 · 仲裁扣责 " + cs.penaltyCount() + " 次");
            var logs = frame.data.creditLogs().stream().filter(r -> studentId.equals(r.studentId())).limit(12).toList();
            if (logs.isEmpty()) {
                f.tip("尚无信用分变动流水（默认初始基准分 100 分；完成代取签收 +3 分、接单反悔 -2 分）。");
            } else {
                for (CreditRecord r : logs) {
                    String deltaStr = r.delta() > 0 ? ("+" + r.delta()) : Integer.toString(r.delta());
                    f.label(date(r.createdAt()), deltaStr + " → " + r.scoreAfter() + " 分 · " + r.reason()
                            + (r.refTracking().isEmpty() ? "" : "（" + r.refTracking() + "）"));
                }
            }
            f.showInfo("学生代取信用画像");
        } else {
            f.tip("全校学生代取信用榜单（初始 100 分；≥ 110 分金牌代取，＜ 60 分自动限制公开广场抢单）：");
            int limit = Math.min(15, frame.data.credits().size());
            for (int i = 0; i < limit; i++) {
                CreditSummary cs = frame.data.credits().get(i);
                f.label("#" + (i + 1) + " " + cs.studentName() + "（" + cs.studentId() + "）",
                        cs.score() + " 分 · " + cs.tier() + " · 完单 " + cs.completedCount()
                        + " / 反悔 " + cs.cancelledCount() + " / 扣责 " + cs.penaltyCount());
            }
            f.showInfo("全校学生代取信用榜单");
        }
    }

    /** 管理员专属：手工调整学生代取信用分（写入不可篡改 credit_ledger 流水并通知学生）。 */
    void adjustCredit(User target) {
        CreditSummary cur = frame.creditOf(target.id());
        Form f = new Form(460);
        f.label("学生账号", target.name() + "（" + target.id() + "）");
        f.label("当前信用分", cur.score() + " 分 · " + cur.tier());
        JTextField delta = field("5", "输入非零整数（-50 至 +50，例如 +10 或 -10）");
        JTextField reason = field("", "填写 4–140 字信用调整原因（如：拾金不昧表扬 / 申诉核实修复）");
        f.addRow("调整分值", delta);
        f.addRow("调整原因", reason);
        f.rule(delta, () -> {
            String s = delta.getText().strip();
            if (!s.matches("[+-]?[0-9]{1,2}")) return "请输入 -50 至 +50 之间的非零整数";
            int v = Integer.parseInt(s);
            return (v == 0 || v < -50 || v > 50) ? "调整分值须在 -50 至 +50 且不为 0" : null;
        });
        f.rule(reason, () -> {
            String s = reason.getText().strip();
            return (s.length() < 4 || s.length() > 140) ? "请填写 4 至 140 字的调整原因" : null;
        });
        if (!f.confirm("调整学生代取信用分", "确认调整")) return;
        int d = Integer.parseInt(delta.getText().strip());
        String r = reason.getText().strip();
        frame.write(() -> {
            CreditSummary after = frame.service.adjustStudentCredit(frame.actor, target.id(), d, r);
            return "已调整 " + target.name() + " 代取信用分，当前 " + after.score() + " 分（" + after.tier() + "）。";
        });
    }

    // ==================== 学生在线寄件、校园钱包与支付宝官方沙箱弹窗（v6） ====================

    private static JComboBox<Choice> counterChannelBox(String selected, boolean includeWallet) {
        JComboBox<Choice> box = new JComboBox<>();
        box.setFont(font(13.5f, true));
        box.setForeground(INK);
        box.setBackground(WHITE);
        box.putClientProperty("FlatLaf.style", Map.of(
                "arc", 0, "borderWidth", 1.25f, "borderColor", Color.BLACK, "focusedBorderColor", CRIMSON));
        if (includeWallet) box.addItem(new Choice("WALLET", "校园余额（实时扣款）"));
        box.addItem(new Choice("WECHAT_COUNTER", "柜台微信扫码"));
        box.addItem(new Choice("ALIPAY_COUNTER", "柜台支付宝扫码"));
        box.addItem(new Choice("CAMPUS_CARD", "校园一卡通"));
        box.addItem(new Choice("CASH", "现金"));
        for (int i = 0; i < box.getItemCount(); i++) {
            if (box.getItemAt(i).key().equals(selected)) { box.setSelectedIndex(i); break; }
        }
        return box;
    }

    private static JComboBox<Choice> carrierBox(String selected) {
        JComboBox<Choice> box = new JComboBox<>();
        box.setFont(font(13.5f, true));
        box.setForeground(INK);
        box.setBackground(WHITE);
        for (String c : new String[]{"顺丰速运", "中通快递", "圆通速递", "韵达快递", "申通快递", "京东快递", "邮政EMS"}) {
            Choice item = new Choice(c, c);
            box.addItem(item);
            if (c.equals(selected)) box.setSelectedItem(item);
        }
        return box;
    }

    private static JComboBox<Choice> provinceBox(String selected) {
        JComboBox<Choice> box = new JComboBox<>();
        box.setFont(font(13.5f, true));
        box.setForeground(INK);
        box.setBackground(WHITE);
        for (String p : new String[]{
                "河南省", "北京市", "上海市", "江苏省", "浙江省", "广东省", "山东省", "湖北省",
                "陕西省", "四川省", "湖南省", "河北省", "安徽省", "福建省", "重庆市", "天津市",
                "新疆维吾尔自治区", "西藏自治区", "青海省", "海南省", "内蒙古自治区"}) {
            Choice item = new Choice(p, p);
            box.addItem(item);
            if (p.equals(selected)) box.setSelectedItem(item);
        }
        return box;
    }

    /** 运费试算器（直接调用服务端 ShippingFeePolicy 多态计价）。 */
    void estimateShipping() {
        Form f = new Form(460);
        JComboBox<Choice> prov = provinceBox("北京市");
        JComboBox<Choice> carrier = carrierBox("中通快递");
        JTextField grams = field("1500", "重量（克），如 1500 表示 1.5 kg");
        JCheckBox insured = new JCheckBox("附加保价服务（+¥2.00）", false);
        JLabel resultLbl = numLabel("¥16.00", 20f, true, CRIMSON);

        Runnable calc = () -> {
            String g = grams.getText().strip();
            if (!g.matches("[0-9]{1,5}") || Integer.parseInt(g) <= 0) {
                resultLbl.setText("请输入有效重量");
                return;
            }
            int fee = frame.service.estimateShippingFee(
                    ((Choice) prov.getSelectedItem()).key(),
                    Integer.parseInt(g),
                    ((Choice) carrier.getSelectedItem()).key(),
                    insured.isSelected());
            resultLbl.setText(yuan(fee));
        };
        prov.addActionListener(e -> calc.run());
        carrier.addActionListener(e -> calc.run());
        insured.addActionListener(e -> calc.run());
        grams.getDocument().addDocumentListener(new DocumentListener() {
            public void insertUpdate(DocumentEvent e) { calc.run(); }
            public void removeUpdate(DocumentEvent e) { calc.run(); }
            public void changedUpdate(DocumentEvent e) { calc.run(); }
        });
        calc.run();

        f.addRow("目的省份", prov);
        f.addRow("承运快递", carrier);
        f.addRow("物品重量（克）", grams);
        f.addRow("保价选项", insured);
        f.highlight("预估阶梯运费", resultLbl);
        f.tip("计价规则：" + frame.service.describeShippingFee() + "。最终金额以到站开箱验视与实称重量为准。");
        f.showInfo("出站寄件运费试算");
    }

    /** 学生在线提交寄件预约单（含实时运费估算）。 */
    void createOutbound() {
        Form f = new Form(510);
        JTextField rName = field("", "收件人真实姓名");
        JTextField rPhone = field("", "收件人手机/固话（7–20 位数字）");
        JComboBox<Choice> prov = provinceBox("北京市");
        JTextField addr = field("", "精确到市/区/街道与门牌号");
        JTextField cat = field("图书/日用品", "如：教材图书 / 换季衣物 / 数码配件");
        JComboBox<Choice> carrier = carrierBox("中通快递");
        JTextField grams = field("1200", "预估重量（克，1–50000）");
        JCheckBox insured = new JCheckBox("附加基础保价（+¥2.00）", false);
        JTextField note = field("", "给柜台站员的寄递备注（选填，最多 160 字）");
        JLabel estLbl = numLabel("¥16.00", 18f, true, CRIMSON);

        Runnable calc = () -> {
            String g = grams.getText().strip();
            if (!g.matches("[0-9]{1,5}") || Integer.parseInt(g) <= 0 || Integer.parseInt(g) > 50_000) {
                estLbl.setText("—");
                return;
            }
            int fee = frame.service.estimateShippingFee(
                    ((Choice) prov.getSelectedItem()).key(), Integer.parseInt(g),
                    ((Choice) carrier.getSelectedItem()).key(), insured.isSelected());
            estLbl.setText(yuan(fee));
        };
        prov.addActionListener(e -> calc.run());
        carrier.addActionListener(e -> calc.run());
        insured.addActionListener(e -> calc.run());
        grams.getDocument().addDocumentListener(new DocumentListener() {
            public void insertUpdate(DocumentEvent e) { calc.run(); }
            public void removeUpdate(DocumentEvent e) { calc.run(); }
            public void changedUpdate(DocumentEvent e) { calc.run(); }
        });
        calc.run();

        f.addRow("收件人姓名", rName);
        f.addRow("收件人电话", rPhone);
        f.addRow("目的省份", prov);
        f.addRow("详细收件地址", addr);
        f.addRow("物品类别", cat);
        f.addRow("承运快递", carrier);
        f.addRow("预估重量（克）", grams);
        f.addRow("保价服务", insured);
        f.addRow("寄件备注（选填）", note);
        f.highlight("实时预估运费", estLbl);

        f.rule(rName, () -> name(rName, 40, "收件人姓名"));
        f.rule(rPhone, () -> rPhone.getText().strip().matches("[0-9-]{7,20}") ? null : "请填写 7 至 20 位收件人联系电话");
        f.rule(addr, () -> name(addr, 180, "详细收件地址"));
        f.rule(cat, () -> name(cat, 40, "物品类别"));
        f.rule(grams, () -> {
            String s = grams.getText().strip();
            return s.matches("[0-9]{1,5}") && Integer.parseInt(s) >= 1 && Integer.parseInt(s) <= 50_000
                    ? null : "预估重量须为 1 至 50000 克";
        });
        f.rule(note, () -> note.getText().strip().length() > 160 ? "寄件备注不能超过 160 字" : null);
        f.tip("提交后请携带未封口物品至驿站柜台，由站员完成违禁品开箱验视与实称核价，随后可使用校园余额或支付宝沙箱支付并打印热敏二维码面单。");
        if (!f.confirm("学生在线寄件下单", "提交寄件预约")) return;

        String rn = rName.getText().strip(), rp = rPhone.getText().strip(),
                pr = ((Choice) prov.getSelectedItem()).key(), ad = addr.getText().strip(),
                ct = cat.getText().strip(), cr = ((Choice) carrier.getSelectedItem()).key(),
                nt = note.getText().strip();
        int wg = Integer.parseInt(grams.getText().strip());
        boolean ins = insured.isSelected();
        frame.write(() -> {
            OutboundOrder o = frame.service.createOutboundOrder(frame.actor, rn, rp, pr, ad, ct, cr, wg, ins, nt);
            return "寄件预约单 " + o.orderNo() + " 已创建（预估运费 " + yuan(o.feeCents()) + "），请带件到柜台验视称重。";
        });
    }

    /** 站员/管理员柜台开箱验视与实称核价窗（强制勾选违禁品验视）。 */
    void weighOutbound(OutboundOrder o) {
        Form f = new Form(500);
        f.label("寄件单号 / 寄件人", o.orderNo() + " · " + frame.who(o.studentId()));
        f.label("收件人 / 目的地", o.recipientName() + "（" + o.recipientPhone() + "） · " + o.destProvince());
        f.label("物品类别 / 预估重量", o.itemCategory() + " · " + o.estWeightGrams() + "g");
        JComboBox<Choice> carrier = carrierBox(o.carrier());
        JTextField grams = field(String.valueOf(o.actualWeightGrams() > 0 ? o.actualWeightGrams() : o.estWeightGrams()), "实称重量（克）");
        JCheckBox insured = new JCheckBox("客户已选择附加保价（+¥2.00）", o.insured());
        JCheckBox inspected = new JCheckBox("【必选】已完成开箱安全验视，确认无易燃易爆/管制违禁品", o.inspected());
        JLabel feeLbl = numLabel(yuan(o.feeCents()), 18f, true, CRIMSON);

        Runnable calc = () -> {
            String g = grams.getText().strip();
            if (!g.matches("[0-9]{1,5}") || Integer.parseInt(g) <= 0 || Integer.parseInt(g) > 50_000) {
                feeLbl.setText("—"); return;
            }
            int fee = frame.service.estimateShippingFee(
                    o.destProvince(), Integer.parseInt(g),
                    ((Choice) carrier.getSelectedItem()).key(), insured.isSelected());
            feeLbl.setText(yuan(fee));
        };
        carrier.addActionListener(e -> calc.run());
        insured.addActionListener(e -> calc.run());
        grams.getDocument().addDocumentListener(new DocumentListener() {
            public void insertUpdate(DocumentEvent e) { calc.run(); }
            public void removeUpdate(DocumentEvent e) { calc.run(); }
            public void changedUpdate(DocumentEvent e) { calc.run(); }
        });
        calc.run();

        f.addRow("承运快递", carrier);
        f.addRow("实称重量（克）", grams);
        f.addRow("保价选项", insured);
        f.addRow("安全验视", inspected);
        f.highlight("核定精准运费", feeLbl);
        f.rule(grams, () -> {
            String s = grams.getText().strip();
            return s.matches("[0-9]{1,5}") && Integer.parseInt(s) >= 1 && Integer.parseInt(s) <= 50_000
                    ? null : "实称重量须为 1 至 50000 克";
        });
        f.rule(inspected, () -> inspected.isSelected() ? null : "必须勾选确认已完成违禁品开箱验视");
        if (!f.confirm("开箱验视与实称核价", "确认核价")) return;
        int w = Integer.parseInt(grams.getText().strip());
        String cr = ((Choice) carrier.getSelectedItem()).key();
        boolean ins = insured.isSelected();
        boolean ok = inspected.isSelected();
        frame.write(() -> {
            OutboundOrder res = frame.service.weighOutboundOrder(frame.actor, o.id(), w, ok, cr, ins);
            return "寄件单 " + res.orderNo() + " 验视称重完成（" + res.actualWeightGrams() + "g），核定运费 " + yuan(res.feeCents()) + "，已通知寄件学生支付。";
        });
    }

    /** 支付寄件运费（支持校园余额实时扣款、支付宝沙箱扫码或柜台多渠道收款）。 */
    void payOutbound(OutboundOrder o) {
        Form f = new Form(480);
        boolean showBal = frame.admin() || frame.student();
        long bal = showBal ? frame.walletCentsOf(o.studentId()) : 0L;
        f.label("寄件单号 / 快递", o.orderNo() + " · " + o.carrier());
        f.label(showBal ? "寄件人 / 校园余额" : "寄件学生", showBal ? frame.who(o.studentId()) + " · " + yuan(bal) : frame.who(o.studentId()));
        f.label("实称重量 / 目的省", o.actualWeightGrams() + "g · " + o.destProvince());
        f.number("核定应付运费", yuan(o.feeCents()));

        JComboBox<Choice> chBox = new JComboBox<>();
        chBox.setFont(font(13.5f, true));
        chBox.setForeground(INK);
        chBox.setBackground(WHITE);
        chBox.addItem(new Choice("WALLET", showBal ? "校园余额实时扣款（当前余额 " + yuan(bal) + "）" : "校园余额实时扣款"));
        chBox.addItem(new Choice("ALIPAY_SANDBOX", frame.service.getAlipayConfig().isConfigured()
                ? "支付宝官方沙箱扫码支付（实时验签出单）"
                : "支付宝沙箱/扫码待审单（柜台核验确认）"));
        if (!frame.student()) {
            chBox.addItem(new Choice("WECHAT_COUNTER", "柜台微信扫码已收款"));
            chBox.addItem(new Choice("ALIPAY_COUNTER", "柜台支付宝扫码已收款"));
            chBox.addItem(new Choice("CAMPUS_CARD", "校园一卡通已扣款"));
            chBox.addItem(new Choice("CASH", "现金已收款"));
        }
        f.addRow("选择支付方式", chBox);
        f.tip("使用校园余额或柜台收款确认后将立即签发标准出站运单号（ZZUS...）并可打印离线二维码热敏面单；取消未揽收寄件自动原路退回钱包。");
        if (!f.confirm("支付寄件运费", "确认支付")) return;

        String ch = ((Choice) chBox.getSelectedItem()).key();
        final java.util.concurrent.atomic.AtomicReference<PaymentOrder> pendingHolder = new java.util.concurrent.atomic.AtomicReference<>();
        frame.writeThen(() -> {
            PaymentOrder po = frame.service.payOutboundOrder(frame.actor, o.id(), ch);
            if (po.isPending()) {
                pendingHolder.set(po);
                return "已生成寄件支付单 " + po.outTradeNo() + "（" + yuan(po.amountCents()) + "），关闭提示后将展示扫码付款二维码。";
            }
            return "寄件单 " + o.orderNo() + " 支付成功（" + po.channelLabel() + " · " + yuan(po.amountCents()) + "），出站运单号与离线面单已签发。";
        }, () -> {
            PaymentOrder po = pendingHolder.get();
            if (po != null) showPaymentQr(po);
        });
    }

    /** 站员/管理员交接快递员揽收出站（PAID -> SHIPPED）。 */
    void dispatchOutbound(OutboundOrder o) {
        Form f = new Form(460);
        f.label("寄件单号 / 出站运单", o.orderNo() + " · " + o.trackingNo());
        f.label("承运快递 / 目的省", o.carrier() + " · " + o.destProvince());
        JTextField note = field(o.carrier() + "驻校揽收员张师傅已扫描揽收", "填写快递员姓名或揽收批次备注（2–160 字）");
        f.addRow("揽收交接备注", note);
        f.rule(note, () -> {
            String s = note.getText().strip();
            return (s.length() < 2 || s.length() > 160) ? "请填写 2 至 160 字的揽收交接备注" : null;
        });
        if (!f.confirm("交接快递员揽收出站", "确认已揽收")) return;
        String n = note.getText().strip();
        frame.write(() -> {
            OutboundOrder res = frame.service.dispatchOutboundOrder(frame.actor, o.id(), n);
            return "出站单 " + res.trackingNo() + " 已交接快递员揽收发出，已通知寄件学生。";
        });
    }

    /** 取消未揽收寄件单（已付自动退回校园余额）。 */
    void cancelOutbound(OutboundOrder o) {
        Form f = new Form(460);
        f.label("寄件单号 / 当前状态", o.orderNo() + " · " + o.statusLabel());
        if (o.isPaid()) {
            f.highlight("退款说明", value(
                    ("WALLET".equals(o.payChannel()) || "ALIPAY_SANDBOX".equals(o.payChannel()))
                            ? "取消后实付运费 " + yuan(o.feeCents()) + " 将原子退回寄件学生校园余额并写 REFUND 流水。"
                            : "该单由 " + o.payChannelLabel() + " 线下收款，取消后请在柜台办理线下原渠道退款 " + yuan(o.feeCents()) + "。",
                    f.width - 120));
        }
        JTextField reason = field("暂不寄递，申请取消", "取消原因（选填，最多 160 字）");
        f.addRow("取消原因", reason);
        f.rule(reason, () -> reason.getText().strip().length() > 160 ? "取消原因不能超过 160 字" : null);
        if (!f.confirm("取消寄件单", "确认取消")) return;
        String r = reason.getText().strip();
        frame.write(() -> {
            frame.service.cancelOutboundOrder(frame.actor, o.id(), r);
            return "寄件单 " + o.orderNo() + " 已取消" + (o.isPaid() ? "并完成退款处理。" : "。");
        });
    }

    /** 寄件单全链路详情窗。 */
    void outboundDetail(OutboundOrder o) {
        Form f = new Form(500);
        f.label("寄件单号", o.orderNo());
        f.label("出站运单号", o.trackingNo().isEmpty() ? "支付后签发" : o.trackingNo());
        f.label("当前状态", o.statusLabel());
        f.label("寄件学生", frame.who(o.studentId()));
        f.label("承运快递", o.carrier() + (o.insured() ? "（含保价）" : ""));
        f.label("收件人", o.recipientName() + " · " + o.recipientPhone());
        f.label("目的地址", o.destProvince() + " " + o.destAddress());
        f.label("物品类别", o.itemCategory());
        f.label("预估 / 实称重量", o.estWeightGrams() + "g  /  " + (o.actualWeightGrams() > 0 ? o.actualWeightGrams() + "g" : "待称重"));
        f.label("违禁品开箱验视", o.inspected() ? "已通过安全验视" : "待柜台验视");
        f.number("核定运费", yuan(o.feeCents()));
        f.label("支付方式", o.payChannelLabel());
        if (!o.studentNote().isEmpty()) f.label("寄件备注", o.studentNote());
        if (!o.courierNote().isEmpty()) f.label("揽收/取消备注", o.courierNote());
        f.label("下单 / 核价", date(o.createdAt()) + "  /  " + date(o.weighedAt()));
        f.label("支付 / 揽收", date(o.paidAt()) + "  /  " + date(o.shippedAt()));
        f.showInfo("出站寄件单详情");
    }

    /** 离线热敏二维码电子面单预览、原生打印与离线 HTML 导出窗。 */
    void outboundWaybill(OutboundOrder o) {
        if (!o.isPaid() && !o.isShipped()) {
            frame.warn("寄件单完成支付并生成运单号后方可打印面单。");
            return;
        }
        Form f = new Form(520);
        JPanel sheet = new JPanel(new BorderLayout(10, 8));
        sheet.setBackground(WHITE);
        sheet.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(Color.BLACK, 2), gap(10, 12, 10, 12)));
        JPanel top = new JPanel(new BorderLayout());
        top.setOpaque(false);
        top.setBorder(BorderFactory.createMatteBorder(0, 0, 2, 0, Color.BLACK));
        top.add(text(o.carrier() + "  ·  校园驿站出站面单", 15f, true, INK), BorderLayout.WEST);
        top.add(numLabel(o.trackingNo(), 15f, true, INK), BorderLayout.EAST);
        sheet.add(top, BorderLayout.NORTH);

        JPanel body = new JPanel();
        body.setOpaque(false);
        body.setLayout(new BoxLayout(body, BoxLayout.Y_AXIS));
        body.add(text("目的省：" + o.destProvince() + "   ·   寄件单号：" + o.orderNo(), 13f, true, INK));
        body.add(Box.createVerticalStrut(4));
        body.add(text("收件人：" + o.recipientName() + "（" + o.recipientPhone() + "）", 13f, true, INK));
        body.add(value("地址：" + o.destAddress(), 310));
        body.add(Box.createVerticalStrut(4));
        body.add(text("寄件人：" + frame.who(o.studentId()) + " · " + o.itemCategory()
                + " · " + o.actualWeightGrams() + "g · 运费 " + yuan(o.feeCents()), 12f, false, INK));
        body.add(text("已通过开箱违禁品验视 · 支付方式：" + o.payChannelLabel(), 12f, true, FOREST));
        sheet.add(body, BorderLayout.CENTER);

        String qrPayload = QrCode.outboundWaybillPayload(o.trackingNo(), o.orderNo());
        BufferedImage qrImg = renderQrImage(qrPayload, 3, 2);
        JLabel qrLbl = new JLabel(new ImageIcon(fitImage(qrImg, 112, 112)));
        qrLbl.setBorder(BorderFactory.createLineBorder(Color.BLACK, 1));
        sheet.add(qrLbl, BorderLayout.EAST);

        f.line(sheet, 4, 6);
        JPanel bar = panel(new FlowLayout(FlowLayout.LEADING, 8, 0));
        bar.add(button("原生打印面单", null, true, () -> {
            java.awt.print.PrinterJob job = java.awt.print.PrinterJob.getPrinterJob();
            job.setJobName("出站面单-" + o.trackingNo());
            job.setPrintable((graphics, pf, idx) -> {
                if (idx > 0) return java.awt.print.Printable.NO_SUCH_PAGE;
                Graphics2D g2 = (Graphics2D) graphics;
                g2.translate(pf.getImageableX(), pf.getImageableY());
                sheet.printAll(g2);
                return java.awt.print.Printable.PAGE_EXISTS;
            });
            if (job.printDialog()) {
                try { job.print(); frame.info("出站电子面单已发送至打印队列。"); }
                catch (Exception ex) { frame.warn("打印失败：" + ex.getMessage()); }
            }
        }));
        bar.add(button("导出离线热敏 HTML…", "export", false, () -> {
            JFileChooser chooser = new JFileChooser();
            chooser.setSelectedFile(new File("waybill-" + o.trackingNo() + ".html"));
            if (chooser.showSaveDialog(frame) != JFileChooser.APPROVE_OPTION) return;
            File out = chooser.getSelectedFile();
            frame.job("正在生成离线热敏面单 HTML…", () -> {
                String html = frame.service.outboundWaybillHtml(frame.actor, o.id());
                java.nio.file.Files.writeString(out.toPath(), html, java.nio.charset.StandardCharsets.UTF_8);
                return out.getAbsolutePath();
            }, path -> frame.info("离线热敏二维码面单已保存：\n" + path), frame::warn);
        }));
        f.line(bar, 2, 4);
        f.tip("面单二维码负载：" + qrPayload + "，全程纯 JDK 离线生成，支持 100×150mm 热敏纸打印。");
        f.showInfo("离线二维码出站面单");
    }

    /** 学生在线发起校园钱包充值单（优先支付宝官方沙箱当面付，未配密钥自动降级柜台审核二维码）。 */
    void rechargeWallet() {
        Form f = new Form(480);
        f.label("当前可用余额", yuan(frame.walletCentsOf(frame.actor.id())));
        JTextField amount = field("20.00", "输入充值金额（¥1.00 至 ¥2000.00）");
        JPanel presets = panel(new FlowLayout(FlowLayout.LEADING, 6, 0));
        for (String v : new String[]{"0.01", "0.10", "5.00", "10.00", "20.00", "50.00"}) {
            presets.add(linkButton("¥" + v, true, () -> amount.setText(v)));
        }
        JComboBox<Choice> chBox = new JComboBox<>();
        chBox.setFont(font(13.5f, true));
        chBox.setForeground(INK);
        chBox.setBackground(WHITE);
        chBox.addItem(new Choice("ALIPAY_COUNTER", "个人支付宝收款码（精确金额防撞单 · 自动核验秒到账）"));
        chBox.addItem(new Choice("WECHAT_COUNTER", "个人微信收款码（精确金额防撞单 · 自动核验秒到账）"));
        chBox.addItem(new Choice("ALIPAY_SANDBOX", frame.service.getAlipayConfig().isConfigured()
                ? "支付宝官方沙箱扫码（真实 precreate + 查单/回调）"
                : "支付宝官方沙箱（未配密钥自动降级柜台审核）"));
        chBox.addItem(new Choice("CAMPUS_CARD", "校园一卡通柜台充值"));
        chBox.addItem(new Choice("CASH", "柜台现金充值"));
        JTextField note = field("", "充值备注（选填，最多 160 字）");

        f.addRow("充值金额（元）", amount);
        f.line(presets, 2, 2);
        f.addRow("充值方式", chBox);
        f.addRow("备注（选填）", note);
        f.rule(amount, () -> {
            String s = amount.getText().strip();
            if (!s.matches("[0-9]{1,4}(\\.[0-9]{1,2})?")) return "请输入有效的充值金额（最多两位小数）";
            int cents = new BigDecimal(s).movePointRight(2).intValueExact();
            return (cents < 1 || cents > 200_000) ? "单次充值金额须在 ¥0.01 至 ¥2000.00 之间" : null;
        });
        f.tip("选择个人支付宝/微信收款码后，系统将在 5 分钟窗口内自动分配全站唯一的精确应付金额（最低支持 ¥0.01 体验测试），手机付款后自动核验入账。");
        if (!f.confirm("校园余额在线充值", "打开扫码收银台")) return;
        int cents = new BigDecimal(amount.getText().strip()).movePointRight(2).intValueExact();
        String ch = ((Choice) chBox.getSelectedItem()).key();
        String nt = note.getText().strip();
        final java.util.concurrent.atomic.AtomicReference<PaymentOrder> createdHolder = new java.util.concurrent.atomic.AtomicReference<>();
        frame.writeThen(() -> {
            PaymentOrder po = frame.service.createRechargeOrder(frame.actor, cents, ch, nt);
            createdHolder.set(po);
            return "充值订单 " + po.outTradeNo() + "（" + yuan(po.amountCents()) + "）已创建，关闭提示后展示付款二维码。";
        }, () -> {
            PaymentOrder po = createdHolder.get();
            if (po != null) showPaymentQr(po);
        });
    }

    /** 展示支付单实拍个人收款码 / 离线二维码与 2 秒自动核验入口。 */
    void showPaymentQr(PaymentOrder po) {
        Form f = new Form(510);
        f.label("商户支付单号", po.outTradeNo());
        f.label("业务类型 / 渠道", po.bizTypeLabel() + " · " + po.channelLabel());
        f.number(po.isAmountAdjusted() ? "精确应付金额（到账 " + yuan(po.amountCents()) + "）" : "精确应付金额", yuan(po.payableCents()));
        StationQrAsset personalQr = po.isPersonalQr() ? frame.service.loadPersonalQrAsset(po.channel()) : null;
        if (personalQr != null && personalQr.data().length > 0) {
            try {
                BufferedImage qrImg = javax.imageio.ImageIO.read(new java.io.ByteArrayInputStream(personalQr.dataCopy()));
                if (qrImg != null) {
                    JPanel qrCard = new JPanel(new BorderLayout(12, 0));
                    qrCard.setBackground(WHITE);
                    qrCard.setBorder(BorderFactory.createCompoundBorder(
                            BorderFactory.createLineBorder(Color.BLACK, 1), gap(10, 12, 10, 12)));
                    qrCard.add(new JLabel(new ImageIcon(fitImage(qrImg, 176, 176))), BorderLayout.WEST);
                    JPanel info = new JPanel();
                    info.setOpaque(false);
                    info.setLayout(new BoxLayout(info, BoxLayout.Y_AXIS));
                    info.add(text("站长真实" + po.channelLabel() + "码 · 自动核验", 13f, true, INK));
                    info.add(Box.createVerticalStrut(6));
                    info.add(value("请用手机扫描左侧真实收款码，严格输入应付金额 " + yuan(po.payableCents())
                            + " 完成付款；付款后可点击下方「我已付款 · 通知站长核验」，站长确认或快捷指令回调后自动到账。", 260));
                    qrCard.add(info, BorderLayout.CENTER);
                    f.line(qrCard, 6, 6);
                }
            } catch (Exception ignored) {}
        } else if (!po.qrCode().isEmpty()) {
            JPanel qrCard = new JPanel(new BorderLayout(12, 0));
            qrCard.setBackground(WHITE);
            qrCard.setBorder(BorderFactory.createCompoundBorder(
                    BorderFactory.createLineBorder(Color.BLACK, 1), gap(10, 12, 10, 12)));
            BufferedImage qrImg = renderQrImage(po.qrCode(), 4, 2);
            JLabel qrLbl = new JLabel(new ImageIcon(fitImage(qrImg, 156, 156)));
            qrCard.add(qrLbl, BorderLayout.WEST);
            JPanel info = new JPanel();
            info.setOpaque(false);
            info.setLayout(new BoxLayout(info, BoxLayout.Y_AXIS));
            boolean isLiveAlipay = po.qrCode().startsWith("http");
            info.add(text(isLiveAlipay ? "支付宝官方沙箱当面付二维码" : "驿站收银核验付款凭证二维码", 13f, true, INK));
            info.add(Box.createVerticalStrut(6));
            info.add(value(isLiveAlipay
                    ? "请使用「支付宝沙箱版」App 扫码付款；付款完成后点击下方「我已支付·主动查单」或等待异步回调自动入账。"
                    : "请管理员先在「个人收款码」上传支付宝/微信实码，或出示单号 " + po.outTradeNo() + " 由柜台核验收款即刻入账。", 250));
            qrCard.add(info, BorderLayout.CENTER);
            f.line(qrCard, 6, 6);
        }
        if (!po.note().isEmpty()) f.tip(po.note());
        JPanel btns = panel(new FlowLayout(FlowLayout.LEADING, 8, 0));
        if (po.isPending() && po.isPersonalQr()) {
            btns.add(button("我已付款 · 通知站长核验", null, true, () ->
                    frame.write(() -> frame.service.notifyOwnerPaymentSubmitted(frame.actor, po.outTradeNo()))));
        }
        if (po.isPending() && "ALIPAY_SANDBOX".equals(po.channel())) {
            btns.add(button("我已支付 · 主动查单", null, true, () -> pollPayment(po)));
        }
        btns.add(button("复制支付单号", null, false, () -> {
            Toolkit.getDefaultToolkit().getSystemClipboard().setContents(
                    new java.awt.datatransfer.StringSelection(po.outTradeNo()), null);
            frame.info("已复制支付单号：" + po.outTradeNo());
        }));
        f.line(btns, 4, 2);
        f.showInfo("在线扫码收银台");
    }

    /** 管理员专属：个人收款码（支付宝/微信实码上传）与自动核验回调参数配置。 */
    void personalPayConfig() {
        PersonalPayConfig cur = frame.service.getPersonalPayConfig();
        Map<String, StationQrAsset> qrs = frame.service.listPersonalQrMeta();
        Form f = new Form(560);
        f.label("收款码上传状态", (qrs.containsKey("ALIPAY_COUNTER") ? "个人支付宝实码已上传" : "个人支付宝待上传")
                + "  ·  " + (qrs.containsKey("WECHAT_COUNTER") ? "个人微信实码已上传" : "个人微信待上传"));
        f.label("自动回调 Webhook", cur.callbackEndpointUrl());
        f.label("回调密钥（摘要）", cur.maskedToken());
        JPanel qrBtns = panel(new FlowLayout(FlowLayout.LEADING, 8, 0));
        qrBtns.add(button("上传个人支付宝收款码", null, true, () -> uploadPersonalQrFile("ALIPAY_COUNTER", "个人支付宝收款码")));
        qrBtns.add(button("上传个人微信收款码", null, false, () -> uploadPersonalQrFile("WECHAT_COUNTER", "个人微信收款码")));
        qrBtns.add(button("复制回调密钥", null, false, () -> {
            Toolkit.getDefaultToolkit().getSystemClipboard().setContents(
                    new java.awt.datatransfer.StringSelection(frame.service.getPersonalPayConfig().callbackToken()), null);
            frame.info("已复制个人收款自动回调密钥（X-Callback-Token）");
        }));
        f.line(qrBtns, 4, 6);
        JTextField ownerEmail = field(cur.effectiveOwnerEmail(frame.service.getMailConfig()), "站长接收一键放行邮件的 QQ 邮箱");
        JTextField baseUrl = field(cur.publicBaseUrl(), PersonalPayConfig.DEFAULT_PUBLIC_BASE_URL);
        JTextField expMin = field(Integer.toString(cur.expireMinutes()), "防撞单有效窗口分钟数（2–30）");
        JCheckBox autoEmail = new JCheckBox("学生下单时自动向站长手机发送一键放行邮件", cur.autoEmailOnOrder());
        JCheckBox persist = new JCheckBox("保存到本机私有配置（~/.campus-express-personal-pay.properties）", false);
        f.addRow("站长通知邮箱", ownerEmail);
        f.addRow("公网回调基址", baseUrl);
        f.addRow("防撞单窗口(分)", expMin);
        f.addRow("自动发核验邮件", autoEmail);
        f.addRow("本地持久化", persist);
        f.tip("支持 iPhone 快捷指令自动化向 Webhook POST {\"text\":\"支付宝收款到账0.01元\"}（Header 带 X-Callback-Token），或直接点收到的 QQ 邮箱一次性签名卡片 1 秒放行入账。");
        if (!f.confirm("个人收款码与自动核验配置", "保存参数")) return;
        int minutes = 5;
        try { minutes = Integer.parseInt(expMin.getText().strip()); } catch (NumberFormatException ignored) {}
        PersonalPayConfig next = new PersonalPayConfig("", ownerEmail.getText().strip(),
                baseUrl.getText().strip(), minutes, autoEmail.isSelected());
        boolean saveLocal = persist.isSelected();
        frame.write(() -> {
            frame.service.updatePersonalPayConfig(frame.actor, next, saveLocal);
            return "个人收款码自动核验参数已更新生效。";
        });
    }

    private void uploadPersonalQrFile(String channel, String title) {
        JFileChooser chooser = new JFileChooser();
        chooser.setDialogTitle("选择" + title + "图片（PNG / JPG / WebP，≤ 1 MB）");
        if (chooser.showOpenDialog(frame) != JFileChooser.APPROVE_OPTION) return;
        java.io.File selected = chooser.getSelectedFile();
        if (selected == null) return;
        frame.write(() -> {
            try {
                byte[] bytes = java.nio.file.Files.readAllBytes(selected.toPath());
                StationQrAsset saved = frame.service.uploadPersonalQrAsset(frame.actor, channel, bytes);
                return saved.channelLabel() + "个人收款码已上传生效（" + (saved.sizeBytes() / 1024) + " KB）。";
            } catch (java.io.IOException e) {
                throw new IllegalStateException("读取收款码图片失败：" + e.getMessage(), e);
            }
        });
    }

    /** 站员/管理员柜台直接为学生充值校园余额。 */
    void counterTopUp(User preselect) {
        Form f = new Form(470);
        JTextField sid = field(preselect == null ? "" : preselect.id(), "输入学生学号或姓名（如 20250001）");
        JTextField amount = field("50.00", "充值金额（¥1.00 至 ¥2000.00）");
        JComboBox<Choice> chBox = counterChannelBox("WECHAT_COUNTER", false);
        JTextField note = field("柜台扫码收款充值", "充值备注（选填，最多 160 字）");

        f.addRow("学生学号/姓名", sid);
        f.addRow("充值金额（元）", amount);
        f.addRow("柜台收款渠道", chBox);
        f.addRow("备注（选填）", note);
        f.rule(sid, () -> resolveStudentInput(sid.getText()) == null ? "请填写有效的活跃学生学号或唯一姓名" : null);
        f.rule(amount, () -> {
            String s = amount.getText().strip();
            if (!s.matches("[0-9]{1,4}(\\.[0-9]{1,2})?")) return "请输入有效的充值金额";
            int cents = new BigDecimal(s).movePointRight(2).intValueExact();
            return (cents < 100 || cents > 200_000) ? "单次充值须在 ¥1.00 至 ¥2000.00 之间" : null;
        });
        f.tip("确认后将原子增加学生校园钱包余额、写入不可篡改 wallet_ledger 流水并发送站内到账通知。");
        if (!f.confirm("柜台为学生钱包充值", "确认入账")) return;
        User stu = resolveStudentInput(sid.getText());
        int cents = new BigDecimal(amount.getText().strip()).movePointRight(2).intValueExact();
        String ch = ((Choice) chBox.getSelectedItem()).key();
        String nt = note.getText().strip();
        frame.write(() -> {
            WalletRecord wr = frame.service.counterTopUp(frame.actor, stu.id(), cents, ch, nt);
            return "已为 " + stu.name() + "（" + stu.id() + "）充值 " + yuan(wr.deltaCents())
                    + "，当前可用余额 " + yuan(wr.balanceAfter()) + "。";
        });
    }

    /** 站员/管理员核验并确认待支付订单（充值单入账余额 / 寄件单转已支付出单号）。 */
    void confirmPayment(PaymentOrder po) {
        Form f = new Form(470);
        f.label("支付单号 / 学生", po.outTradeNo() + " · " + frame.who(po.studentId()));
        f.label("业务类型 / 摘要", po.bizTypeLabel() + " · " + po.subject());
        f.number("待确认收款金额", yuan(po.amountCents()));
        JComboBox<Choice> chBox = counterChannelBox("WECHAT_COUNTER", false);
        JTextField note = field("柜台核验实收无误", "收款核验备注（选填，最多 160 字）");
        f.addRow("实际收款渠道", chBox);
        f.addRow("核验备注（选填）", note);
        f.tip("幂等防重：每笔待支付单仅可确认入账一次；确认后充值单立即增加校园余额，寄件单立即签发出站运单号。");
        if (!f.confirm("柜台核验收款确认", "确认已收款并入账")) return;
        String ch = ((Choice) chBox.getSelectedItem()).key();
        String nt = note.getText().strip();
        frame.write(() -> {
            PaymentOrder done = frame.service.confirmPaymentOrder(frame.actor, po.outTradeNo(), ch, nt);
            return "支付单 " + done.outTradeNo() + "（" + yuan(done.amountCents()) + " · " + done.channelLabel() + "）已确认入账生效。";
        });
    }

    void cancelPayment(PaymentOrder po) {
        Form f = new Form(420);
        f.label("支付单号", po.outTradeNo());
        f.label("待付金额", yuan(po.amountCents()));
        if (!f.confirm("取消待支付订单", "确认取消")) return;
        frame.write(() -> {
            frame.service.cancelPaymentOrder(frame.actor, po.outTradeNo());
            return "支付单 " + po.outTradeNo() + " 已取消。";
        });
    }

    void pollPayment(PaymentOrder po) {
        frame.write(() -> {
            PaymentOrder res = frame.service.pollAlipayOrder(frame.actor, po.outTradeNo());
            return "支付宝沙箱查单确认成功！单号 " + res.outTradeNo() + "（" + yuan(res.amountCents()) + "）已入账生效。";
        });
    }

    /** 查看个人或全站校园钱包资金变动流水。 */
    void walletLedger(String studentId) {
        Form f = new Form(640);
        if (studentId != null && !studentId.isBlank()) {
            f.highlight("当前校园钱包余额", value(yuan(frame.walletCentsOf(studentId)), 200));
        }
        var list = frame.data.walletLogs().stream()
                .filter(r -> studentId == null || studentId.isBlank() || studentId.equals(r.studentId()))
                .limit(20).toList();
        if (list.isEmpty()) {
            f.tip("尚无校园钱包资金变动流水。");
        } else {
            for (WalletRecord r : list) {
                String delta = (r.deltaCents() >= 0 ? "+" : "-") + yuan(Math.abs(r.deltaCents()));
                f.label(date(r.createdAt()) + (studentId == null ? " · " + r.studentId() : ""),
                        delta + " → 余额 " + yuan(r.balanceAfter()) + " · " + r.bizTypeLabel()
                        + "（" + r.channelLabel() + "）" + (r.note().isEmpty() ? "" : " · " + r.note()));
            }
        }
        f.showInfo(studentId == null ? "全站校园钱包资金总账" : "我的校园钱包余额流水");
    }

    /** 管理员专属：支付宝官方沙箱（openapi-sandbox.dl.alipaydev.com）RSA2 网关配置窗。 */
    void alipayConfig() {
        AlipayConfig cur = frame.service.getAlipayConfig();
        Form f = new Form(540);
        f.label("当前通道状态", cur.maskedSummary());
        JTextField gateway = field(cur.gatewayUrl(), AlipayConfig.DEFAULT_SANDBOX_GATEWAY);
        JTextField appId = field(cur.appId(), "支付宝开放平台沙箱 AppID（如 90210001xxxxxxxx）");
        JTextField notifyUrl = field(cur.notifyUrl(), "公网异步回调 URL（选填，如 https://你的域名/express/api/pay/alipay/notify）");
        JTextArea privKey = new JTextArea(3, 36);
        privKey.setLineWrap(true);
        privKey.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));
        privKey.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createLineBorder(Color.BLACK, 1), gap(4, 6, 4, 6)));
        JTextArea pubKey = new JTextArea(3, 36);
        pubKey.setLineWrap(true);
        pubKey.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));
        pubKey.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createLineBorder(Color.BLACK, 1), gap(4, 6, 4, 6)));
        JScrollPane privSp = new JScrollPane(privKey); privSp.setPreferredSize(new Dimension(f.width, 64)); privSp.setBorder(null);
        JScrollPane pubSp = new JScrollPane(pubKey); pubSp.setPreferredSize(new Dimension(f.width, 64)); pubSp.setBorder(null);
        JCheckBox sandbox = new JCheckBox("沙箱测试环境（openapi-sandbox.dl.alipaydev.com）", cur.sandbox());
        JCheckBox persist = new JCheckBox("同时保存到本机私有配置文件（~/.campus-express-alipay.properties，不入仓库）", false);

        f.addRow("网关地址", gateway);
        f.addRow("应用 AppID", appId);
        f.addRow("异步回调地址（选填）", notifyUrl);
        f.addRow(cur.appPrivateKey().isEmpty() ? "应用 RSA2 私钥 PKCS8（选填）" : "应用 RSA2 私钥（已配置，留空保持不变）", privSp);
        f.addRow(cur.alipayPublicKey().isEmpty() ? "支付宝 RSA2 公钥 X509（选填）" : "支付宝 RSA2 公钥（已配置，留空保持不变）", pubSp);
        f.addRow("运行模式", sandbox);
        f.addRow("本地持久化", persist);
        f.tip("免费个人接入步骤：登录支付宝开放平台控制台 → 研发服务 → 沙箱，复制 AppID、应用私钥（PKCS8）与支付宝公钥（RSA2）填入此处，即可用「支付宝沙箱版」App 真实扫码付款。私钥绝不落库、绝不提交仓库。");
        if (!f.confirm("支付宝官方沙箱（RSA2）通道配置", "保存配置")) return;
        AlipayConfig next = new AlipayConfig(
                gateway.getText().strip(),
                appId.getText().strip(),
                privKey.getText().strip(),
                pubKey.getText().strip(),
                notifyUrl.getText().strip(),
                sandbox.isSelected());
        boolean saveLocal = persist.isSelected();
        frame.write(() -> {
            frame.service.updateAlipayConfig(frame.actor, next, saveLocal);
            return "支付宝沙箱配置已更新：\n" + frame.service.getAlipayConfig().maskedSummary();
        });
    }

    /** 站员/管理员：针对在库包裹给收件人手机号发送/重发取件码或超期催取短信（站员锁定收件人预留手机号，不可手填陌生号码）。 */
    void sendParcelSms(Parcel p, boolean overdueDefault) {
        if (!waiting(p)) return;
        boolean canOverridePhone = frame.admin();
        User owner = frame.data.users().stream().filter(u -> u.id().equals(p.studentId())).findFirst().orElse(null);
        String defaultPhone = owner == null ? "" : owner.phone();
        if (!canOverridePhone && !defaultPhone.matches("1[3-9][0-9]{9}")) {
            frame.warn("该收件学生尚未登记有效 11 位手机号，站员不可手动指定陌生号码；请先联系学生在「资料」中补充手机号或由管理员处理。");
            return;
        }
        SmsConfig sc = frame.service.getSmsConfig();
        Form f = new Form(490);
        f.label("运单号 / 货位 / 取件码", p.tracking() + " · " + p.slotId() + " · " + p.code());
        f.label("收件学生", frame.who(p.studentId()));
        f.label("当前生效短信通道", sc.effectiveProviderLabel() + "（签名【" + sc.signName() + "】）");
        JComboBox<Choice> sceneBox = new JComboBox<>(new Choice[]{
                new Choice("ARRIVAL", "入库取件码短信（发送货位 + 6 位取件码）"),
                new Choice("OVERDUE", "到期/超期催取短信（含当前预估费用）")
        });
        sceneBox.setSelectedIndex(overdueDefault ? 1 : 0);
        f.addRow("短信模板场景", sceneBox);
        JTextField phone = null;
        if (canOverridePhone) {
            phone = field(defaultPhone, "11 位中国大陆手机号（管理员可临时改为本人手机号真机测试）");
            f.addRow("收件手机号", phone);
            JTextField phoneRef = phone;
            f.rule(phoneRef, () -> phoneRef.getText().strip().matches("1[3-9][0-9]{9}") ? null : "请填写有效的 11 位中国大陆手机号");
        } else {
            f.label("收件人预留手机号", defaultPhone + "（站员仅限模板重发至预留号码）");
        }
        f.tip("网络请求严格在写锁外执行；已配置阿里云 SMS 或 HTTP/Spug 网关时真实下发至手机，未配置时自动写入仿真手机收件箱。");
        if (!f.confirm("发送收件人手机短信", "立即发送短信")) return;
        String overridePhone = canOverridePhone ? phone.getText().strip() : "";
        String scene = ((Choice) sceneBox.getSelectedItem()).key();
        frame.write(() -> {
            SmsRecord rec = frame.service.sendParcelSms(frame.actor, p.id(), overridePhone, scene);
            return "手机短信已处理：" + rec.statusLabel() + "（" + rec.channelLabel() + "）\n收件手机号："
                    + rec.phone() + "\n短信内容：" + rec.content();
        });
    }

    /** 站员/管理员：超时预警页多选批量发送催取手机短信（严格按预留手机号发模板短信，写锁外执行）。 */
    void batchSendOverdueSms(List<Parcel> candidates) {
        if (candidates == null || candidates.isEmpty()) {
            frame.warn("当前预警列表中没有可发送催取短信的在库包裹。");
            return;
        }
        List<Parcel> capped = candidates.size() > StationService.MAX_BATCH_RECEIVE
                ? candidates.subList(0, StationService.MAX_BATCH_RECEIVE) : candidates;
        Form f = new Form(540);
        JPanel listBox = new JPanel();
        listBox.setLayout(new BoxLayout(listBox, BoxLayout.Y_AXIS));
        listBox.setBackground(WHITE);
        listBox.setBorder(BorderFactory.createLineBorder(Color.BLACK, 1));
        List<JCheckBox> checks = new java.util.ArrayList<>();
        for (Parcel p : capped) {
            String row = p.tracking() + "（" + p.carrierName() + "） · " + frame.name(p.studentId())
                    + " · 货位 " + p.slotId() + " · " + p.statusLabel(frame.data.now());
            JCheckBox cb = new JCheckBox(row, true);
            cb.setOpaque(true);
            cb.setBackground(WHITE);
            cb.setForeground(INK);
            cb.setFont(font(12.2f, false));
            cb.setBorder(gap(5, 8, 5, 8));
            listBox.add(cb);
            checks.add(cb);
        }
        JScrollPane sp = new JScrollPane(listBox);
        sp.setPreferredSize(new Dimension(500, Math.min(260, Math.max(96, capped.size() * 32 + 10))));
        sp.setBorder(BorderFactory.createEmptyBorder());
        f.line(sp, 6, 6);
        f.tip("将按收件人预留 11 位手机号逐件发送超期催取模板短信；未登记手机号自动跳过记 SKIPPED，不阻断其余包裹。");
        if (!f.confirm("批量勾选催取短信（共 " + capped.size() + " 件候选）", "立即批量发送")) return;
        List<Long> chosenIds = new java.util.ArrayList<>();
        for (int i = 0; i < checks.size(); i++) {
            if (checks.get(i).isSelected()) chosenIds.add(capped.get(i).id());
        }
        if (chosenIds.isEmpty()) {
            frame.warn("请至少勾选 1 件包裹。");
            return;
        }
        frame.write(() -> frame.service.sendParcelSmsBatch(frame.actor, chosenIds, "OVERDUE").summary());
    }

    /** 站员/管理员：超时预警页多选批量发送催取 QQ 邮箱提醒（写锁外执行，未填邮箱自动跳过）。 */
    void batchSendOverdueEmail(List<Parcel> candidates) {
        if (candidates == null || candidates.isEmpty()) {
            frame.warn("当前预警列表中没有可发送催取邮件的在库包裹。");
            return;
        }
        List<Parcel> capped = candidates.size() > StationService.MAX_BATCH_RECEIVE
                ? candidates.subList(0, StationService.MAX_BATCH_RECEIVE) : candidates;
        Form f = new Form(540);
        JPanel listBox = new JPanel();
        listBox.setLayout(new BoxLayout(listBox, BoxLayout.Y_AXIS));
        listBox.setBackground(WHITE);
        listBox.setBorder(BorderFactory.createLineBorder(Color.BLACK, 1));
        List<JCheckBox> checks = new java.util.ArrayList<>();
        for (Parcel p : capped) {
            String row = p.tracking() + "（" + p.carrierName() + "） · " + frame.name(p.studentId())
                    + " · 货位 " + p.slotId() + " · " + p.statusLabel(frame.data.now());
            JCheckBox cb = new JCheckBox(row, true);
            cb.setOpaque(true);
            cb.setBackground(WHITE);
            cb.setForeground(INK);
            cb.setFont(font(12.2f, false));
            cb.setBorder(gap(5, 8, 5, 8));
            listBox.add(cb);
            checks.add(cb);
        }
        JScrollPane sp = new JScrollPane(listBox);
        sp.setPreferredSize(new Dimension(500, Math.min(260, Math.max(96, capped.size() * 32 + 10))));
        sp.setBorder(BorderFactory.createEmptyBorder());
        f.line(sp, 6, 6);
        f.tip("将经 QQ 邮箱提醒通道向已勾选收件人批量发送临期/超期提醒邮件；未绑定邮箱自动跳过，不阻断其余包裹。");
        if (!f.confirm("批量勾选催取邮件（共 " + capped.size() + " 件候选）", "立即批量发邮件")) return;
        List<Long> chosenIds = new java.util.ArrayList<>();
        for (int i = 0; i < checks.size(); i++) {
            if (checks.get(i).isSelected()) chosenIds.add(capped.get(i).id());
        }
        if (chosenIds.isEmpty()) {
            frame.warn("请至少勾选 1 件包裹。");
            return;
        }
        frame.write(() -> frame.service.sendOverdueEmailBatch(frame.actor, chosenIds).summary());
    }

    /** 站员/管理员：向指定学生或任意 11 位收件人手机号发送自定义手机短信。 */
    void sendCustomSms(User preselected) {
        SmsConfig sc = frame.service.getSmsConfig();
        Form f = new Form(500);
        f.label("当前生效短信通道", sc.effectiveProviderLabel() + " · " + sc.maskedSummary());
        JTextField studentInput = field(preselected == null ? "" : preselected.id(), "选填：学生学号或姓名（留空则仅按下方手机号发送）");
        JTextField phone = field(preselected == null ? "" : preselected.phone(), "11 位收件人手机号（如选定学生已登记手机可留空自动带出）");
        JTextArea body = new JTextArea(3, 36);
        body.setLineWrap(true);
        body.setWrapStyleWord(true);
        body.setText("您好，您有快递包裹在郑州大学校园驿站待处理，请及时携带校园卡或取件码到站领取。");
        body.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createLineBorder(Color.BLACK, 1), gap(5, 7, 5, 7)));
        JScrollPane sp = new JScrollPane(body);
        sp.setPreferredSize(new Dimension(f.width, 72));
        sp.setBorder(null);

        f.addRow("关联学生（选填）", studentInput);
        f.addRow("收件手机号", phone);
        f.addRow("短信正文内容", sp);
        f.rule(phone, () -> {
            String ph = phone.getText().strip();
            String st = studentInput.getText().strip();
            if (!ph.isEmpty()) return ph.matches("1[3-9][0-9]{9}") ? null : "手机号应为 11 位中国大陆手机号";
            User resolved = st.isEmpty() ? null : resolveStudentInput(st);
            return (resolved != null && resolved.phone().matches("1[3-9][0-9]{9}")) ? null : "请填写 11 位手机号，或输入已登记手机号的活跃学生";
        });
        f.tip("短信前缀将自动补齐签名【" + sc.signName() + "】，全部发送结果均写入 sms_logs 审计表与仿真收件箱。");
        if (!f.confirm("向收件人发送手机短信", "发送短信")) return;
        User resolved = studentInput.getText().strip().isEmpty() ? null : resolveStudentInput(studentInput.getText());
        String sid = resolved == null ? "" : resolved.id();
        String ph = phone.getText().strip();
        String textBody = body.getText().strip();
        frame.write(() -> {
            SmsRecord rec = frame.service.sendCustomSms(frame.actor, sid, ph, textBody);
            return "手机短信处理完成：" + rec.statusLabel() + "（" + rec.channelLabel() + "）\n收件手机号："
                    + rec.phone() + "\n短信内容：" + rec.content();
        });
    }

    /** 查看学生仿真手机短信收件箱或全站短信发送审计日志。 */
    void smsLog() {
        boolean isStu = frame.actor.isStudent();
        Form f = new Form(660);
        f.label("当前通道", frame.service.getSmsConfig().maskedSummary());
        List<SmsRecord> list = frame.data.smsLogs();
        if (list.isEmpty()) {
            f.tip(isStu ? "您当前暂无手机短信记录；有新包裹入库上架后将自动推送取件码短信。"
                    : "当前暂无手机短信发送记录；包裹入库上架或点击「发短信」后将实时记录在此。");
        } else {
            int limit = Math.min(18, list.size());
            for (int i = 0; i < limit; i++) {
                SmsRecord r = list.get(i);
                String title = date(r.sentAt()) + " · " + r.sceneLabel() + " · " + r.statusLabel();
                String body = r.phone() + (r.tracking().isEmpty() ? "" : " · " + r.tracking())
                        + (r.pickupCode().isEmpty() ? "" : " · 取件码 " + r.pickupCode())
                        + "\n" + r.content()
                        + "（" + r.channelLabel() + (r.providerMsgId().isEmpty() ? "" : " · " + r.providerMsgId()) + "）";
                f.label(title, body);
            }
        }
        f.showInfo(isStu ? "我的手机短信收件箱" : "全站收件人手机短信审计日志");
    }

    /** 管理员专属：多通道手机短信网关配置（离线仿真收件箱 / 阿里云 SMS HMAC-SHA1 / 通用 HTTP-Spug 网关）与测试发信。 */
    void smsConfig() {
        SmsConfig cur = frame.service.getSmsConfig();
        Form f = new Form(560);
        f.label("当前通道状态", cur.maskedSummary());
        JComboBox<Choice> providerBox = new JComboBox<>(new Choice[]{
                new Choice(SmsConfig.PROVIDER_SIMULATED, "SIMULATED · 离线仿真手机收件箱（默认零门槛）"),
                new Choice(SmsConfig.PROVIDER_ALIYUN, "ALIYUN · 阿里云 SMS（纯 JDK HMAC-SHA1 直连）"),
                new Choice(SmsConfig.PROVIDER_HTTP_WEBHOOK, "HTTP_WEBHOOK · 通用 HTTP / Spug 推送助手短信网关")
        });
        for (int i = 0; i < providerBox.getItemCount(); i++) {
            if (providerBox.getItemAt(i).key().equals(cur.provider())) {
                providerBox.setSelectedIndex(i);
                break;
            }
        }
        JTextField signName = field(cur.signName(), "短信签名，如：恒创联众（号码认证赠送签名）或郑州大学快递驿站");
        JTextField aliEndpoint = field(cur.aliyunEndpoint(), SmsConfig.DEFAULT_ALIYUN_PNVS_ENDPOINT);
        JTextField aliKeyId = field(cur.aliyunAccessKeyId(), "阿里云 AccessKeyId（选择 ALIYUN 时填写）");
        JPasswordField aliSecret = new JPasswordField(24);
        aliSecret.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createLineBorder(Color.BLACK, 1), gap(5, 7, 5, 7)));
        JTextField aliTpl = field(cur.aliyunTemplateCode(), "号码认证赠送模板 100001 或普通短信模板 SMS_154950909");
        JTextField hookUrl = field(cur.webhookUrl(), "如 https://push.spug.cc/send/<key> 或自定义 HTTP JSON 短信接口");
        JPasswordField hookTok = new JPasswordField(24);
        hookTok.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createLineBorder(Color.BLACK, 1), gap(5, 7, 5, 7)));
        JCheckBox autoOnReceive = new JCheckBox("包裹入库上架后自动向收件人手机号发送取件码短信", cur.autoOnReceive());
        JCheckBox persist = new JCheckBox("同时保存到本机私有配置文件（~/.campus-express-sms.properties，严禁提交仓库）", false);
        JTextField testPhone = field("", "选填：填入 11 位手机号，保存后立即触发一条测试短信");

        f.addRow("运行通道模式", providerBox);
        f.addRow("短信签名名称", signName);
        f.addRow("阿里云 API 地址", aliEndpoint);
        f.addRow("阿里云 KeyId", aliKeyId);
        f.addRow(cur.aliyunAccessKeySecret().isEmpty() ? "阿里云 KeySecret" : "阿里云 KeySecret（已配置，留空保持）", aliSecret);
        f.addRow("阿里云模板 Code", aliTpl);
        f.addRow("HTTP/Spug 地址", hookUrl);
        f.addRow(cur.webhookToken().isEmpty() ? "Webhook Token（选填）" : "Webhook Token（已配置，留空保持）", hookTok);
        f.addRow("入库自动触发", autoOnReceive);
        f.addRow("本地持久化", persist);
        f.addRow("保存并测试手机号", testPhone);
        f.rule(testPhone, () -> {
            String ph = testPhone.getText().strip();
            return ph.isEmpty() || ph.matches("1[3-9][0-9]{9}") ? null : "测试手机号须为 11 位中国大陆手机号";
        });
        f.tip("个人免营业执照真发推荐：开通阿里云「号码认证服务 · 短信认证」，端点填 https://dypnsapi.aliyuncs.com、模板填 100001、签名填赠送签名（如恒创联众），即可自动走 SendSmsVerifyCode 给任意 11 位手机号下发 6 位取件码；也兼容普通 SendSms 与 HTTP/Spug Webhook。密钥永不落库。");
        if (!f.confirm("多通道手机短信网关配置", "保存配置")) return;
        SmsConfig next = new SmsConfig(
                ((Choice) providerBox.getSelectedItem()).key(),
                signName.getText().strip(),
                aliEndpoint.getText().strip(),
                aliKeyId.getText().strip(),
                new String(aliSecret.getPassword()).strip(),
                aliTpl.getText().strip(),
                hookUrl.getText().strip(),
                new String(hookTok.getPassword()).strip(),
                autoOnReceive.isSelected());
        boolean saveLocal = persist.isSelected();
        String tp = testPhone.getText().strip();
        frame.write(() -> {
            frame.service.updateSmsConfig(frame.actor, next, saveLocal);
            if (!tp.isEmpty()) {
                SmsRecord rec = frame.service.sendTestSms(frame.actor, tp);
                return "短信网关配置已保存，测试短信结果：" + rec.statusLabel() + "（" + rec.channelLabel()
                        + "）\n收件手机号：" + rec.phone() + "\n" + rec.content();
            }
            return "多通道短信网关配置已更新：\n" + frame.service.getSmsConfig().maskedSummary();
        });
    }
}
