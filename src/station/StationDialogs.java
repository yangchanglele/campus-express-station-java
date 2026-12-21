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

/** 表单只收集输入、展示预估值，最终的权限、状态和费用由 StationService 复核。 */
final class StationDialogs {
    private final StationFrame frame;
    StationDialogs(StationFrame frame) { this.frame=frame; }

    private static JTextField field(String value,String hint) {
        JTextField t=new JTextField(value);
        t.putClientProperty("JTextField.placeholderText",hint);
        return t;
    }
    private static JPasswordField secret(String hint) {
        JPasswordField f=new JPasswordField();
        f.putClientProperty("JTextField.placeholderText",hint);
        return f;
    }
    private static JTextField id(String value,String hint) {
        JTextField field=field(value,hint); field.setEditable(value==null);
        return field;
    }
    private static String identifier(JTextField field,int max,String label) {
        String s=field.getText().strip();
        if(s.isEmpty()) return "请填写"+label;
        if(s.length()>max) return label+"最多 "+max+" 位";
        return s.matches("[A-Za-z0-9_-]+") ? null : label+"仅支持字母、数字、下划线和短横线";
    }
    private static String name(JTextField field,int max,String label) {
        String s=field.getText().strip();
        return s.isEmpty() || s.length()>max ? label+"应为 1 至 "+max+" 个字符" : null;
    }
    private static String password(JPasswordField field,boolean optional) {
        String s=new String(field.getPassword());
        if(optional && s.isEmpty()) return null;
        return s.isBlank() || s.length()<6 || s.length()>64 ? "密码须为 6 至 64 位，不能全为空格" : null;
    }
    private User studentById(String id) {
        return frame.data.users().stream().filter(u -> u.active() && u.isStudent()
                && u.id().equalsIgnoreCase(id.strip())).findFirst().orElse(null);
    }
    private record Choice(String key,String label) {
        @Override public String toString() { return label; }
    }
    private JComboBox<Choice> choices(String selected,boolean activeOnly) {
        JComboBox<Choice> list=new JComboBox<>();
        for(Kind k:frame.data.kinds()) if(k.active() || !activeOnly) {
            Choice item=new Choice(k.id(),k.name()+"   /   "+k.id()+(k.active() ? "" : "（已停用）"));
            list.addItem(item);
            if(Objects.equals(selected,k.id())) list.setSelectedItem(item);
        }
        return list;
    }

    private static JTextArea value(String value,int width) {
        JTextArea t=new JTextArea(value==null || value.isBlank() ? "—" : value);
        t.setLineWrap(true); t.setWrapStyleWord(true);
        t.setEditable(false); t.setOpaque(false);
        t.setFocusTraversalKeys(KeyboardFocusManager.FORWARD_TRAVERSAL_KEYS,null);
        t.setFocusTraversalKeys(KeyboardFocusManager.BACKWARD_TRAVERSAL_KEYS,null);
        t.setFont(font(14,false)); t.setForeground(INK); t.setBorder(null);
        t.setSize(width,Short.MAX_VALUE);
        t.setPreferredSize(new Dimension(width,t.getPreferredSize().height));
        return t;
    }

    /** 表单保留原控件，校验不通过时不关闭窗口，也不抹掉已经填写的内容。 */
    private final class Form extends JPanel {
        private final GridBagConstraints k=new GridBagConstraints();
        private final int width=Math.min(412,Math.max(290,frame.getWidth()-90));
        private final Map<JComponent,Supplier<String>> rules=new LinkedHashMap<>();
        private final JLabel error=text(" ",13,false,RED);
        private JComponent first, invalid;
        Form() {
            super(new GridBagLayout());
            setBackground(WHITE);
            setBorder(gap(1,6,1,6));
            k.gridy=0; k.gridx=0; k.weightx=1;
            k.fill=GridBagConstraints.HORIZONTAL;
        }
        private void line(Component content,int above,int below) {
            k.insets=new Insets(above,0,below,0);
            add(content,k); k.gridy++;
        }
        void addRow(String label,JComponent input) {
            JLabel name=text(label,13,true,INK);
            name.setLabelFor(input);
            input.getAccessibleContext().setAccessibleName(label);
            if(input instanceof JTextField field && !field.isEditable()) {
                field.setBackground(HEAD);
                field.setForeground(DIM);
            } else if(first==null) first=input;
            if(input instanceof JCheckBox box) {
                box.setOpaque(false);
                box.setForeground(INK);
                box.putClientProperty("FlatLaf.style",Map.of(
                        "icon.selectedBorderColor",TEAL, "icon.checkmarkColor",FOREST,
                        "icon.selectedBackground",PALE, "icon.focusColor",FOCUS,
                        "icon.focusedSelectedBorderColor",FOCUS, "icon.hoverSelectedBorderColor",FOREST,
                        "icon.focusedCheckmarkColor",FOREST, "icon.hoverCheckmarkColor",FOREST));
                box.getAccessibleContext().setAccessibleName(box.getText());
                line(box,7,1);
            } else {
                JPanel caption=panel(new BorderLayout());
                caption.add(name,BorderLayout.WEST);
                if(input instanceof JTextField t && t.isEditable() && !label.contains("选填")) {
                    caption.add(text("必填",12,false,DIM),BorderLayout.EAST);
                    input.getAccessibleContext().setAccessibleName(label+"，必填");
                }
                line(caption,k.gridy==0?0:6,2);
                input.setPreferredSize(new Dimension(width,38));
                line(input,0,0);
            }
            input.addFocusListener(new FocusAdapter() {
                @Override public void focusGained(FocusEvent e) {
                    input.scrollRectToVisible(new Rectangle(0,-24,input.getWidth(),input.getHeight()+28));
                }
            });
        }
        void label(String title,String content) {
            JPanel row=panel(new BorderLayout(12,0));
            JLabel key=text(title,13,false,DIM);
            key.setPreferredSize(new Dimension(90,key.getPreferredSize().height));
            key.setVerticalAlignment(SwingConstants.TOP);
            JTextArea detail=value(content,width-102);
            detail.getAccessibleContext().setAccessibleName(title);
            key.setLabelFor(detail);
            row.add(key,BorderLayout.WEST);
            row.add(detail);
            line(row,3,3);
        }
        void highlight(String title,JComponent detail) {
            JPanel row=new JPanel(new BorderLayout(10,0));
            row.setBackground(MARKER);
            row.setBorder(BorderFactory.createCompoundBorder(
                    BorderFactory.createLineBorder(Color.BLACK,1),
                    BorderFactory.createCompoundBorder(
                            BorderFactory.createMatteBorder(0,4,0,0,CRIMSON),gap(7,11,7,11))));
            detail.setForeground(INK);
            detail.getAccessibleContext().setAccessibleName(title);
            row.add(text(title,14,true,INK),BorderLayout.WEST);
            row.add(detail,BorderLayout.EAST);
            line(row,6,4);
        }
        void number(String title,String content) {
            boolean charge = content.startsWith("¥") && !content.equals("¥0.00");
            JLabel figure=text(content,21,true,charge ? CRIMSON : INK);
            figure.setFont(digits(21,true));
            highlight(title,figure);
            if(charge) figure.setForeground(CRIMSON);
        }
        void tip(String content) {
            JTextArea note=value(content,width);
            note.setFont(font(13,false)); note.setForeground(DIM);
            note.setPreferredSize(null);
            note.setSize(width,Short.MAX_VALUE);
            note.setPreferredSize(new Dimension(width,note.getPreferredSize().height));
            note.setFocusable(false);
            line(note,10,0);
        }
        void rule(JComponent field,Supplier<String> validate) {
            rules.put(field,validate);
            if(field instanceof JComboBox<?> box) {
                box.addActionListener(e -> { if(invalid==box) showError(box,validate.get()); });
            } else if(field instanceof JTextField t) {
                t.addFocusListener(new FocusAdapter() {
                    @Override public void focusLost(FocusEvent e) {
                        if(!e.isTemporary() && t.isShowing() && invalid==null) showError(t,validate.get());
                    }
                });
                t.getDocument().addDocumentListener(new DocumentListener() {
                    private void changed(){ if(invalid==t) showError(t,validate.get()); }
                    public void insertUpdate(DocumentEvent e){ changed(); }
                    public void removeUpdate(DocumentEvent e){ changed(); }
                    public void changedUpdate(DocumentEvent e){ changed(); }
                });
            }
        }
        private void showError(JComponent field,String problem) {
            if(invalid!=null) {
                invalid.putClientProperty("JComponent.outline",null);
                invalid.getAccessibleContext().setAccessibleDescription(null);
            }
            invalid=problem==null ? null : field;
            error.setText(problem==null ? " " : problem);
            if(invalid!=null) {
                invalid.putClientProperty("JComponent.outline", RED);
                invalid.getAccessibleContext().setAccessibleDescription(problem);
            }
        }
        private boolean validInput() {
            for(var entry:rules.entrySet()) {
                String problem=entry.getValue().get();
                if(problem==null) continue;
                showError(entry.getKey(),problem);
                invalid.requestFocusInWindow();
                return false;
            }
            return true;
        }
        private JOptionPane option(String action,boolean editing) {
            JPanel body=panel(new BorderLayout(0,4));
            int maxHeight=Math.min(500,Math.max(220,frame.getHeight()-145));
            if(getPreferredSize().height>maxHeight) {
                JScrollPane scroll=new JScrollPane(this,ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED,
                        ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
                scroll.setPreferredSize(new Dimension(getPreferredSize().width+16,maxHeight));
                scroll.setBorder(null);
                scroll.getVerticalScrollBar().setUnitIncrement(24);
                body.add(scroll);
            } else body.add(this);
            if(!rules.isEmpty()) {
                error.setBorder(gap(0,6,0,6));
                body.add(error,BorderLayout.SOUTH);
            }
            JOptionPane pane=new JOptionPane(body,JOptionPane.PLAIN_MESSAGE,JOptionPane.DEFAULT_OPTION);
            pane.setBackground(WHITE);
            JButton save=button(action,null,true,() -> { if(validInput()) pane.setValue(action); });
            JButton cancel=button("取消",null,false,() -> pane.setValue("取消"));
            pane.setOptions(editing ? new Object[]{cancel,save} : new Object[]{save});
            pane.setInitialValue(save);
            // 设置按钮后再交给原有展示入口，保留窗口的 Esc 和默认确认键。
            pane.addHierarchyListener(e -> {
                if(!pane.isShowing()) return;
                SwingUtilities.invokeLater(() -> {
                    if(!pane.isShowing()) return;
                    pane.getRootPane().setDefaultButton(save);
                    (first==null ? save : first).requestFocusInWindow();
                });
            });
            return pane;
        }
        boolean confirm(String title,String action) {
            JOptionPane pane=option(action,true);
            frame.present.accept(title,pane);
            return action.equals(pane.getValue());
        }
        void showInfo(String title) {
            frame.present.accept(title,option("关闭",false));
        }
    }

    void info(String title,String... pairs) {
        Form f=new Form();
        for(int i=0;i<pairs.length;i+=2) f.label(pairs[i],pairs[i+1]);
        f.showInfo(title);
    }
    void parcel(Parcel p) {
        Form f=new Form();
        f.label("运单号",p.tracking()); f.label("收件人",frame.who(p.studentId()));
        f.label("类型及货位",frame.kind(p.kindId())+"   /   "+p.slotId());
        if(frame.student() && p.waiting()) f.number("有效取件码",p.code());
        f.label("代取人",frame.who(p.delegateId()));
        f.label("入库时间",date(p.arrived())); f.label("免费截止",date(p.deadline()));
        f.label("入库时标准","免费 "+p.freeHours()+" 小时，超时 "+yuan(p.dailyCents())+" / 天");
        if(!p.waiting()) {
            f.label("实际取件人",frame.who(p.pickerId()));
            f.label("出库时间",date(p.picked()));
        }
        f.number(p.waiting() ? "预估费用" : "实收费用",yuan(frame.fee(p)));
        if(p.waiting()) f.tip("从免费截止时间起，每满或不足 24 小时计 1 天。金额以实际出库时核算为准。");
        f.showInfo("包裹详情");
    }
    void password() {
        Form f=new Form();
        JPasswordField old=secret(""), first=secret("6 至 64 位"), second=secret("");
        f.label("当前账号",frame.actor.id());
        f.addRow("原密码",old); f.addRow("新密码",first); f.addRow("确认新密码",second);
        f.rule(old,() -> old.getPassword().length==0 ? "请填写原密码" : null);
        f.rule(first,() -> java.util.Arrays.equals(old.getPassword(),first.getPassword()) ?
                "新密码不能与原密码相同" : password(first,false));
        f.rule(second,() -> java.util.Arrays.equals(first.getPassword(),second.getPassword()) ?
                null : "两次输入的新密码不一致，请重新确认");
        if(!f.confirm("修改密码","保存密码")) return;
        String previous=new String(old.getPassword()), next=new String(first.getPassword());
        frame.write(() -> { frame.service.changePassword(frame.actor,previous,next); return "密码已更新，请使用新密码登录。"; });
    }
    void receive() {
        Form f=new Form();
        JTextField tracking=field("","例如 SF123456789");
        JTextField student=field("","例如 20250001");
        JComboBox<Choice> types=choices("NORMAL",true);
        if(types.getItemCount()==0) { frame.warn("请先启用至少一种快递类型"); return; }
        f.addRow("运单号",tracking); f.addRow("收件学号",student); f.addRow("快递类型",types);
        f.rule(tracking,() -> {
            String problem=identifier(tracking,40,"运单号");
            if(problem!=null) return problem;
            return frame.data.parcels().stream().anyMatch(p -> p.tracking().equalsIgnoreCase(tracking.getText().strip()))
                    ? "此运单号已登记，请核对包裹" : null;
        });
        f.rule(student,() -> studentById(student.getText())==null ? "请填写已启用的收件学生学号" : null);
        JLabel rate=text("",13,true,FOREST);
        rate.setBorder(gap(0,3,0,3));
        Runnable refreshRate=() -> frame.data.kinds().stream()
            .filter(k -> k.id().equals(((Choice)types.getSelectedItem()).key())).findFirst()
            .ifPresent(k -> rate.setText("免费 "+k.freeHours()+" 小时，超时每天 "+yuan(k.dailyCents())));
        types.addActionListener(e -> refreshRate.run());
        refreshRate.run();
        f.line(rate,4,0);
        f.tip("系统将在同类型的可用货位中自动分配，入库后向收件人发送站内取件通知。");
        if(!f.confirm("入库上架","确认入库")) return;
        String number=tracking.getText(), owner=student.getText(), type=((Choice)types.getSelectedItem()).key();
        frame.write(() -> {
            Parcel saved=frame.service.receive(frame.actor,number,owner,type);
            return "运单  "+saved.tracking()+"  已入库\n货位  "+saved.slotId()+"       取件码  "+saved.code()+
                    "\n免费截止  "+date(saved.deadline())+"\n已向 "+saved.studentId()+" 发送站内通知。";
        });
    }
    private boolean waiting(Parcel p) {
        if(p.waiting()) return true;
        frame.warn("该包裹已出库。"); return false;
    }
    void checkout(Parcel p) {
        if(!waiting(p)) return;
        Form f=new Form();
        JTextField picker=field("","学生证上的学号"), code=field("","6 位数字");
        f.label("运单号",p.tracking()); f.label("货位",p.slotId());
        f.label("收件人",frame.who(p.studentId())); f.label("代取人",frame.who(p.delegateId()));
        f.label("免费截止",date(p.deadline()));
        int amount=frame.fee(p);
        f.number("应收金额",yuan(amount));
        f.addRow("取件人学号",picker); f.addRow("取件码",code);
        f.rule(picker,() -> {
            String id=picker.getText().strip();
            return p.canPickup(id) ? null :
                    "请核对学生证，取件人须为收件人或有效代取人";
        });
        f.rule(code,() -> code.getText().strip().matches("[0-9]{6}") ? null : "请填写 6 位数字取件码");
        f.tip("请核对实际取件人及金额。确认后记录实收费用并释放货位，系统不发起线上支付。");
        if(!f.confirm("核验出库",amount>0 ? "确认收款并出库" : "确认出库")) return;
        String actual=picker.getText(), token=code.getText();
        frame.write(() -> {
            int collected=frame.service.checkout(frame.actor,p.tracking(),token,actual,amount);
            return "运单 "+p.tracking()+" 已出库，实收 "+yuan(collected)+"。\n货位 "+p.slotId()+" 已释放。";
        });
    }
    void delegate(Parcel p) {
        if(!waiting(p)) return;
        Form f=new Form();
        f.label("运单号",p.tracking());
        JTextField student=field("","例如 20250002");
        if(p.delegateId()!=null) f.label("原代取人",frame.who(p.delegateId()));
        f.addRow("代取人学号",student);
        f.rule(student,() -> {
            User target=studentById(student.getText());
            if(target==null || target.id().equals(frame.actor.id())) return "请填写另一名已启用学生的学号";
            return target.id().equals(p.delegateId()) ? "该同学已是当前代取人，请核对学号" : null;
        });
        f.tip("请在下一步核对姓名。代取人将收到包含取件码的站内通知，变更委托时原取件码失效。");
        while(f.confirm("委托代取","核对姓名")) {
            String id=student.getText().strip();
            User target=studentById(id);
            if(target==null || target.id().equals(frame.actor.id())) { frame.warn("请填写另一名有效学生的学号。"); continue; }
            Form review=new Form();
            review.label("运单号",p.tracking());
            review.highlight("授权给",value(frame.who(target.id()),review.width-115));
            review.tip(p.delegateId()==null ? "确认后，代取人将收到取件码。"
                    : "确认后，原取件码失效。新代取人将收到新的取件码。");
            if(!review.confirm("核对代取人","确认委托")) continue;
            frame.write(() -> {
                frame.service.delegate(frame.actor,p.id(),target.id());
                return "已授权 "+target.name()+" 代取，站内通知已发送。";
            });
            break;
        }
    }
    void revoke(Parcel p) {
        if(!waiting(p)) return;
        if(p.delegateId()==null) { frame.warn("当前包裹没有委托。"); return; }
        Form f=new Form(); f.label("运单号",p.tracking()); f.label("代取人",frame.who(p.delegateId()));
        f.tip("撤销将使原取件码失效。新码可在“我的包裹”中查看。");
        if(f.confirm("撤销委托","确认撤销")) frame.write(() -> {
            frame.service.delegate(frame.actor,p.id(),null);
            return "委托已撤销，取件码已更新。";
        });
    }

    void student(User current) {
        boolean create=current==null;
        Form f=new Form();
        JTextField id=id(create ? null : current.id(),"例如 20250016"), name=field(create ? "" : current.name(),"");
        JTextField phone=field(create ? "" : current.phone(),"11 位手机号");
        JPasswordField pass=secret(create ? "6 至 64 位" : "留空保留原密码");
        JCheckBox active=new JCheckBox("启用学生账号",create || current.active());
        f.addRow("学号",id); f.addRow("姓名",name); f.addRow("联系电话（选填）",phone);
        f.addRow(create ? "初始密码" : "重置密码（选填）",pass); f.addRow("状态",active);
        if(create) f.rule(id,() -> frame.data.users().stream().anyMatch(u -> u.id().equalsIgnoreCase(id.getText().strip())) ?
                "该学号或账号已存在，请核对学号" : identifier(id,32,"学号"));
        f.rule(name,() -> name(name,40,"姓名"));
        f.rule(phone,() -> phone.getText().strip().matches("(?:[0-9]{11})?") ? null : "请输入 11 位手机号或留空");
        f.rule(pass,() -> password(pass,!create));
        if(!f.confirm(create ? "新增学生" : "编辑学生","保存")) return;
        User u=new User(id.getText(),name.getText(),"STUDENT",phone.getText(),active.isSelected());
        String password=new String(pass.getPassword());
        frame.write(() -> { frame.service.saveStudent(frame.actor,u,password,create); return "学生信息已保存。"; });
    }
    void slot(Slot current) {
        boolean create=current==null;
        Form f=new Form();
        JTextField id=id(create ? null : current.id(),"例如 A-01-02"), zone=field(create ? "" : current.zone(),"例如 A 区");
        JComboBox<Choice> types=choices(create ? "NORMAL" : current.kindId(),false);
        if(types.getItemCount()==0) { frame.warn("请先添加快递类型"); return; }
        JCheckBox active=new JCheckBox("启用货位",create || current.active());
        f.addRow("货位编号",id); f.addRow("分区",zone); f.addRow("适用类型",types); f.addRow("状态",active);
        if(create) f.rule(id,() -> {
            String code=id.getText().strip();
            if(!code.matches("[\\p{IsHan}A-Za-z0-9_-]{1,24}")) return "货位编号须为 1 至 24 位汉字、字母、数字或短横线、下划线";
            return frame.data.slots().stream().anyMatch(s -> s.id().equalsIgnoreCase(code)) ? "该货位编号已存在" : null;
        });
        f.rule(zone,() -> name(zone,20,"分区"));
        f.rule(types,() -> active.isSelected() && frame.data.kinds().stream().anyMatch(k ->
                !k.active() && k.id().equals(((Choice)types.getSelectedItem()).key())) ? "请选择已启用的快递类型" : null);
        if(!f.confirm(create ? "新增货位" : "编辑货位","保存")) return;
        Slot s=new Slot(id.getText(),zone.getText(),((Choice)types.getSelectedItem()).key(),active.isSelected());
        frame.write(() -> { frame.service.saveSlot(frame.actor,s,create); return "货位信息已保存。"; });
    }
    void kind(Kind current) {
        boolean create=current==null;
        Form f=new Form();
        JTextField id=id(create ? null : current.id(),"字母、数字、下划线或短横线"), name=field(create ? "" : current.name(),"类型名称");
        JTextField hours=field(create ? "48" : String.valueOf(current.freeHours()),"0 至 8760 小时");
        JTextField fee=field(create ? "1.00" : BigDecimal.valueOf(current.dailyCents(),2).toPlainString(),"0 至 1000 元");
        JCheckBox active=new JCheckBox("启用快递类型",create || current.active());
        f.addRow("类型编号",id); f.addRow("类型名称",name); f.addRow("免费时长（小时）",hours);
        f.addRow("日费用（元）",fee); f.addRow("状态",active);
        if(create) f.rule(id,() -> frame.data.kinds().stream().anyMatch(k -> k.id().equalsIgnoreCase(id.getText().strip())) ?
                "该类型编号已存在，请核对编号" : identifier(id,20,"类型编号"));
        f.rule(name,() -> frame.data.kinds().stream().anyMatch(k -> k.name().equalsIgnoreCase(name.getText().strip())
                && !k.id().equalsIgnoreCase(id.getText().strip())) ? "该类型名称已存在" : name(name,30,"类型名称"));
        f.rule(hours,() -> {
            String s=hours.getText().strip();
            return s.matches("[0-9]{1,4}") && Integer.parseInt(s)<=8760 ? null : "免费时长须为 0 至 8760 之间的整数";
        });
        f.rule(fee,() -> {
            String s=fee.getText().strip();
            return s.matches("[0-9]{1,4}(\\.[0-9]{1,2})?") && new BigDecimal(s).compareTo(BigDecimal.valueOf(1000))<=0 ?
                    null : "日费用应为 0 至 1000 元，最多保留两位小数";
        });
        f.tip("超时每满或不足 24 小时计 1 天。新标准仅适用于之后入库的包裹。");
        if(!f.confirm(create ? "新增类型与收费" : "编辑类型与收费","保存")) return;
        int cents=new BigDecimal(fee.getText().strip()).movePointRight(2).intValueExact();
        Kind k=new Kind(id.getText(),name.getText(),Integer.parseInt(hours.getText().strip()),cents,active.isSelected());
        frame.write(() -> { frame.service.saveKind(frame.actor,k,create); return "类型与收费标准已保存。"; });
    }
}
