package station;

import station.Models.*;
import station.Models.Event;
import javax.swing.*;
import java.awt.*;
import java.awt.event.*;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import static station.StationStyle.*;

/** 主窗口控制页面与登录态。数据库调用在后台线程，Swing 组件只在事件线程读写。 */
public final class StationFrame extends JFrame {
    private enum Page {
        PARCEL("包裹台账","parcel"), DELEGATED("代取任务","delegation"),
        OVERDUE("超时预警","warning"), CHART("数据统计","chart"),
        NOTICE("通知记录","notice"), STUDENT("学生管理","student"),
        SLOT("货架管理","shelf"), TYPE("类型与收费","type"), LOG("操作日志","log");
        final String label, glyph;
        Page(String label,String glyph) { this.label=label; this.glyph=glyph; }
    }

    final StationService service;
    private final String mode;
    private final StationDialogs dialogs = new StationDialogs(this);
    // 将弹窗展示与表单逻辑分离，离屏测试可以直接操作同一组 Swing 控件。
    final BiConsumer<String,JOptionPane> present;
    private final Map<String,String> names = new HashMap<>(), types = new HashMap<>();
    private final Map<String,Parcel> occupied = new HashMap<>();
    private final JLabel loading = text("",15,true,INK);
    private Page page = Page.PARCEL;
    private StationTable<?> table;
    User actor;
    Snapshot data;
    private int epoch;
    private boolean busy;

    public static void installTheme() { StationStyle.install(); }

    public StationFrame(StationService service, String mode) {
        this(service,mode,null);
    }
    StationFrame(StationService service, String mode, BiConsumer<String,JOptionPane> presenter) {
        super("校园快递驿站包裹管理与代取系统");
        this.service = service; this.mode = mode;
        this.present = presenter!=null ? presenter : (title,pane) -> {
            JDialog dialog=pane.createDialog(this,title);
            try { dialog.setVisible(true); } finally { dialog.dispose(); }
        };
        setDefaultCloseOperation(DISPOSE_ON_CLOSE);
        Rectangle work = GraphicsEnvironment.getLocalGraphicsEnvironment().getMaximumWindowBounds();
        setMinimumSize(new Dimension(Math.min(800,work.width),Math.min(540,work.height)));
        setSize(Math.min(1240,work.width),Math.min(780,work.height));
        setLocationRelativeTo(null);
        addWindowListener(new WindowAdapter() {
            @Override public void windowClosed(WindowEvent e) {
                if (actor != null) service.logout(actor);
            }
        });
        initOverlay();
        getRootPane().registerKeyboardAction(e -> { if (actor!=null) refresh(); },
                KeyStroke.getKeyStroke("F5"),JComponent.WHEN_IN_FOCUSED_WINDOW);
        getRootPane().registerKeyboardAction(e -> { if (!busy && table!=null) table.focusSearch(); },
                KeyStroke.getKeyStroke("control F"),JComponent.WHEN_IN_FOCUSED_WINDOW);
        loginScreen();
    }

    private void initOverlay() {
        JPanel shade = new JPanel(new GridBagLayout()) {
            @Override protected void paintComponent(Graphics g) {
                g.setColor(SHADE); g.fillRect(0,0,getWidth(),getHeight());
            }
        };
        shade.setOpaque(false); shade.setFocusTraversalKeysEnabled(false);
        shade.setFocusable(true); shade.addMouseListener(new MouseAdapter(){});
        shade.setCursor(Cursor.getPredefinedCursor(Cursor.WAIT_CURSOR));
        JPanel toast = card(new BorderLayout(0,12));
        toast.setBorder(gap(18,25,18,25));
        // 不使用持续滚动动画。剩余时长未知，直接显示当前阶段。
        JSeparator bar = new JSeparator(); bar.setForeground(TEAL);
        toast.add(loading); toast.add(bar,BorderLayout.SOUTH); shade.add(toast);
        setGlassPane(shade);
    }

    private void loginScreen() {
        epoch++;
        if (actor != null) service.logout(actor);
        actor=null; data=null; table=null; page=Page.PARCEL;
        names.clear(); types.clear(); occupied.clear();
        StationLogin form = new StationLogin(mode,this::login);
        setContentPane(form); revalidate(); repaint();
    }

    private record Session(User user,Snapshot initial) {}
    private void login(String id,String password) {
        StationLogin form = (StationLogin)getContentPane();
        job("正在读取驿站数据…", () -> {
            User user = service.login(id,password);
            try { return new Session(user,service.load(user)); }
            catch (RuntimeException e) { service.logout(user); throw e; }
        }, session -> showForDemo(session.user(),session.initial(),"PARCEL"), form::error);
    }

    /** 接收已登录会话的首屏快照。页面复用同一快照，便于离线渲染和测试。 */
    void showForDemo(User actor,Snapshot data,String page) {
        this.actor=actor; this.data=data; this.page=Page.valueOf(page);
        table=null;
        index();
        render();
    }
    private void index() {
        names.clear(); types.clear(); occupied.clear();
        data.users().forEach(u -> names.put(u.id(),u.name()));
        data.kinds().forEach(k -> types.put(k.id(),k.name()));
        for (Parcel p : data.parcels()) if (p.waiting()) occupied.put(p.slotId(),p);
    }

    private <T> void job(String message, Callable<T> task, Consumer<T> success, Consumer<String> failure) {
        if (busy) return;
        int token=epoch;
        busy=true; loading.setText(message); loading.getAccessibleContext().setAccessibleName(message); getGlassPane().setVisible(true); getGlassPane().requestFocusInWindow();
        new SwingWorker<T,Void>() {
            @Override protected T doInBackground() throws Exception { return task.call(); }
            @Override protected void done() {
                busy=false; getGlassPane().setVisible(false);
                if (token!=epoch || !isDisplayable()) return;
                try { success.accept(get()); }
                catch (InterruptedException e) { Thread.currentThread().interrupt(); failure.accept("任务已中断"); }
                catch (ExecutionException e) {
                    String detail=e.getCause().getMessage();
                    failure.accept(detail==null ? "处理失败，请检查网络后重试" : detail);
                }
            }
        }.execute();
    }

    private void refresh() {
        job("正在刷新数据…", () -> service.load(actor), value -> {
            data=value; index(); render();
        }, problem -> warn("刷新失败，仍显示上次读取的数据。请按 F5 重试。\n"+problem));
    }
    void write(Callable<String> operation) {
        job("正在提交…",operation, message -> {
            // 写操作已成功，刷新失败时应告知已提交，避免用户重复入库或出库。
            job("提交成功，正在同步…", () -> service.load(actor), value -> {
                data=value; index(); table=null; render();
                present.accept("操作成功",new JOptionPane(message,JOptionPane.INFORMATION_MESSAGE));
            }, problem -> warn(message+"\n\n数据已提交，界面未刷新。请按 F5 重试刷新。\n"+problem));
        },this::warn);
    }
    void warn(String message) {
        present.accept("操作提示",new JOptionPane(message,JOptionPane.WARNING_MESSAGE));
    }

    boolean student() { return actor.isStudent(); }
    private boolean admin() { return actor.isAdmin(); }
    int fee(Parcel p) { return service.estimateFee(p, data.now()); }
    String name(String id) { return id==null ? "—" : names.getOrDefault(id,id); }
    String kind(String id) { return types.getOrDefault(id,id); }
    String who(String id) { return id==null ? "—" : names.containsKey(id) ? name(id)+"  "+id : id; }
    static String yuan(int cents) { return "¥"+BigDecimal.valueOf(cents,2).toPlainString(); }
    private static final DateTimeFormatter FULL=DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    static String date(LocalDateTime value) { return value==null ? "—" : FULL.format(value); }
    private String title(Page p) {
        if (student() && p==Page.PARCEL) return "我的包裹";
        if (student() && p==Page.NOTICE) return "我的通知";
        return p.label;
    }

    private void render() {
        StationTable<?> old=table;
        table=null;
        JPanel nav=navigation();
        JButton menu=button("导航","menu",false,() -> {});
        menu.removeActionListener(menu.getActionListeners()[0]);
        menu.addActionListener(e -> showMenu(menu));
        menu.setToolTipText("打开页面导航和账号操作");
        JPanel body=panel(new BorderLayout(0,12));
        body.add(header(menu),BorderLayout.NORTH);

        // 在低分辨率或较高缩放比例下收起侧栏。调整窗口不会重建表格、清空检索或改变选中行。
        JPanel shell=new JPanel(new BorderLayout()) {
            private Boolean narrow;
            @Override public void doLayout() {
                boolean compact=getWidth()<960 || getHeight()<nav.getPreferredSize().height;
                if(narrow==null || narrow!=compact) {
                    narrow=compact;
                    nav.setVisible(!compact);
                    menu.setVisible(compact);
                    body.setBorder(compact ? gap(10,14,10,14) : gap(14,20,14,20));
                }
                super.doLayout();
            }
        };
        shell.setBackground(WHITE);
        shell.add(ribbon(),BorderLayout.NORTH);
        shell.add(nav,BorderLayout.WEST);
        switch(page) {
            case PARCEL, DELEGATED, OVERDUE -> body.add(parcels());
            case CHART -> body.add(analytics());
            case STUDENT -> body.add(students());
            case TYPE -> body.add(kinds());
            case SLOT -> body.add(slots());
            case NOTICE -> body.add(notices());
            case LOG -> body.add(events());
        }
        if(table!=null) {
            table.remember(old);
            table.describe(title(page),switch(page) {
                case PARCEL -> student() ? "包裹到站后，这里会显示货位和取件码。" : "使用“入库上架”登记第一件包裹。";
                case DELEGATED -> "收到同学的委托后，可在这里查看取件码。";
                case OVERDUE -> "没有已超时或两小时内到期的在库包裹。";
                case NOTICE -> "入库、委托和取件后，站内通知会显示在这里。";
                case LOG -> "完成业务操作后，可在这里查看记录。";
                default -> admin() ? "点击“新增”登记第一条记录。" : "请联系管理员录入基础数据。";
            });
        }
        shell.add(body);
        setContentPane(shell); revalidate(); repaint();
    }

    private JComponent analytics() {
        AnalyticsPanel chart=new AnalyticsPanel(data);
        JScrollPane view=new JScrollPane(chart);
        view.setBorder(null); view.getViewport().setBackground(WHITE);
        view.getVerticalScrollBar().setUnitIncrement(28);
        return view;
    }

    private Page[] pages() {
        return student() ? new Page[]{Page.PARCEL,Page.DELEGATED,Page.NOTICE}
                : new Page[]{Page.PARCEL,Page.OVERDUE,Page.CHART,Page.NOTICE,Page.LOG,Page.STUDENT,Page.SLOT,Page.TYPE};
    }
    private void navigate(Page target) {
        if(!busy && page!=target) {
            page=target; table=null; render();
            if(table!=null) table.focusSearch();
        }
    }
    private String role() { return actor.roleLabel(); }

    private void showMenu(JButton anchor) {
        JPopupMenu choices=new JPopupMenu();
        choices.add(text("  "+name(actor.id())+"  /  "+role(),13,false,DIM));
        choices.addSeparator();
        for(Page p : pages()) {
            JMenuItem item=new JMenuItem(title(p),icon(p.glyph,p==page ? FOREST : DIM,17));
            item.addActionListener(e -> navigate(p));
            if(p==page) item.setBackground(MINT);
            choices.add(item);
        }
        choices.addSeparator();
        choices.add("修改密码").addActionListener(e -> dialogs.password());
        choices.add("退出登录").addActionListener(e -> loginScreen());
        choices.show(anchor,0,anchor.getHeight());
    }

    private JPanel navigation() {
        JPanel bar=new JPanel(new BorderLayout(0,10));
        bar.setBackground(CSAI_NAVY);
        bar.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createMatteBorder(0,0,0,1,Color.BLACK),gap(14,10,12,10)));
        JPanel links=panel(new GridBagLayout());
        GridBagConstraints k=new GridBagConstraints();
        k.gridx=0; k.weightx=1; k.fill=GridBagConstraints.HORIZONTAL;
        JPanel brandBox=panel(new BorderLayout(0,2));
        brandBox.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(0,0,1,0,color(0x2D5380)),gap(0,6,11,4)));
        JLabel mark=text("校园快递驿站",16,true,WHITE);
        mark.setIcon(icon("logo",WHITE,20)); mark.setIconTextGap(8);
        brandBox.add(mark,BorderLayout.NORTH);
        brandBox.add(text("郑州大学 · 计算机与人工智能学院",11,false,color(0xC6E1EC)),BorderLayout.SOUTH);
        links.add(brandBox,k);
        group(links,k,student() ? "学生端功能" : "站务工作台");
        for(Page target:pages()) {
            if(target==Page.STUDENT) group(links,k,admin() ? "基础资料维护" : "基础资料查阅");
            links.add(link(target),k);
        }
        bar.add(links,BorderLayout.NORTH);
        JPanel user=panel(new BorderLayout(0,8));
        user.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createMatteBorder(1,0,0,0,color(0x2D5380)),gap(10,0,0,0)));
        JPanel identity=panel(new BorderLayout(8,0));
        identity.setBorder(gap(0,6,2,6));
        JLabel account=text(name(actor.id()),13,true,WHITE);
        account.setToolTipText(who(actor.id()));
        identity.add(account); identity.add(text(student() ? role() : actor.id(),12,false,color(0xC6E1EC)),BorderLayout.EAST);
        user.add(identity);
        JPanel bottom=panel(new GridLayout(1,2,6,0));
        bottom.add(footButton("修改密码",dialogs::password));
        bottom.add(footButton("退出登录",this::loginScreen)); user.add(bottom,BorderLayout.SOUTH);
        bar.add(user,BorderLayout.SOUTH);
        bar.setPreferredSize(new Dimension(202,bar.getPreferredSize().height));
        return bar;
    }
    private JButton footButton(String caption,Runnable action) {
        JButton b=button(caption,null,false,action);
        b.setMargin(new Insets(5,0,5,0)); b.setFont(font(12,true));
        b.setBackground(color(0x163D6B)); b.setForeground(WHITE);
        b.putClientProperty("FlatLaf.style", java.util.Map.of(
                "arc", 0, "borderWidth", 1f, "borderColor", color(0x46709E),
                "hoverBackground", CRIMSON, "pressedBackground", CRIMSON_HOVER));
        return b;
    }
    private void group(JPanel links,GridBagConstraints k,String label) {
        JLabel group=text(label,11,true,color(0xC6E1EC));
        group.setBorder(gap(11,8,4,0)); links.add(group,k);
    }
    private JButton link(Page target) {
        boolean active=page==target;
        JButton b=button(title(target),null,false,() -> navigate(target));
        b.setHorizontalAlignment(SwingConstants.LEADING);
        b.setFont(font(13,true)); b.setMargin(new Insets(6,10,6,8));
        b.setIcon(icon(target.glyph,active ? INK : WHITE,15)); b.setIconTextGap(9);
        b.setPreferredSize(new Dimension(178,36));
        if(active) b.getAccessibleContext().setAccessibleDescription("当前页面");
        quiet(b,active);
        return b;
    }

    private JPanel header(JButton menu) {
        JPanel p=panel(new BorderLayout());
        p.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(0,0,2,0,Color.BLACK),gap(0,0,9,0)));
        JPanel titles=panel(new BorderLayout(10,0));
        titles.add(menu,BorderLayout.WEST);
        titles.add(text(title(page),19,true,INK));
        p.add(titles,BorderLayout.WEST);
        JLabel env=text("  ■ "+mode.replace(" · "," / ")+"  ",12,true,CSAI_NAVY);
        env.setOpaque(true); env.setBackground(PALE);
        env.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createLineBorder(Color.BLACK,1),gap(2,5,2,5)));
        JLabel timeLabel=text("同步于",12,false,DIM);
        JLabel timeVal=text(data.now().format(DateTimeFormatter.ofPattern("MM-dd HH:mm:ss")),13,true,INK);
        timeVal.setFont(digits(13,false));
        JPanel time=row(4,timeLabel,timeVal);
        JButton refresh=button("刷新","refresh",false,this::refresh);
        refresh.setFont(font(13,true));
        refresh.setPreferredSize(new Dimension(refresh.getPreferredSize().width + 6, 30));
        refresh.setToolTipText("重新读取数据和超时状态  F5");
        JPanel meta=row(10,env,time,refresh);
        p.add(meta,BorderLayout.EAST);
        return p;
    }

    private JPanel metric(String caption,int count,Color ink,boolean first) {
        JPanel pair=row(6);
        if (!first) {
            pair.setBorder(BorderFactory.createCompoundBorder(
                    BorderFactory.createMatteBorder(0,1,0,0,Color.BLACK),gap(0,14,0,4)));
        } else {
            pair.setBorder(gap(0,4,0,4));
        }
        JLabel label=text(caption,13,true,INK);
        JLabel figure=text(Integer.toString(count),15,true,ink);
        figure.setFont(digits(15,true));
        label.setLabelFor(figure);
        pair.add(label); pair.add(figure);
        return pair;
    }
    private JPanel parcels() {
        List<Parcel> all=data.parcels().stream().filter(p -> !student() ||
                (page==Page.DELEGATED ? actor.id().equals(p.delegateId()) : p.studentId().equals(actor.id()))).toList();
        int today=0,pending=0,late=0,delegated=0;
        for(Parcel p:all) {
            if(p.arrived().toLocalDate().equals(data.now().toLocalDate())) today++;
            if(p.waiting()) { pending++; if(p.delegateId()!=null) delegated++; if(p.overdue(data.now())) late++; }
        }
        JPanel stack=panel(new BorderLayout(0,10));
        JPanel stats=new JPanel(new FlowLayout(FlowLayout.LEADING,8,0));
        stats.setBackground(WHITE);
        stats.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(Color.BLACK,1),
                BorderFactory.createCompoundBorder(
                        BorderFactory.createMatteBorder(0,4,0,0,CSAI_NAVY),gap(6,10,6,10))));
        stats.add(metric("今日入库",today,INK,true));
        stats.add(metric("在库待取",pending,INK,false));
        stats.add(metric("委托中",delegated,INK,false));
        stats.add(metric("已超时",late,late==0 ? INK : RED,false));
        stack.add(stats,BorderLayout.NORTH);
        boolean warning=page==Page.OVERDUE;
        StationTable<Parcel> t=new StationTable<>(student() ? "搜运单、取件码或姓名" : "搜运单、姓名、学号或货位",
            new String[]{"运单号",student() ? "取件码" : "收件人", "类型","货位","入库时间","免费截止","状态",
                         page==Page.DELEGATED ? "委托人" : "代取人","费用"},
            new int[]{148,90,80,76,118,118,86,82,87},6,
            warning ? new String[]{"所有预警","已超时","即将超时"} : new String[]{"全部状态","全部在库","待取件","即将超时","已超时","委托中","已出库"});
        for(Parcel p:all) {
            String status=p.statusLabel(data.now());
            if(warning && !"已超时".equals(status) && !"即将超时".equals(status)) continue;
            String extra=who(p.studentId())+" "+who(p.delegateId())+" "+who(p.pickerId())+" "+p.kindId()+" "+date(p.picked());
            t.record(p,extra,p.tracking(),student() ? (p.waiting() ? p.code() : "已失效") : name(p.studentId()),
                    kind(p.kindId()),p.slotId(),date(p.arrived()),date(p.deadline()),status,
                    name(page==Page.DELEGATED ? p.studentId() : p.delegateId()),yuan(fee(p)));
        }
        t.filterRule((p, opt) -> "全部在库".equals(opt) ? p.waiting() : "委托中".equals(opt) ? p.delegated() : opt.equals(p.statusLabel(data.now())));
        t.details(dialogs::parcel);
        t.action("详情",null,false,() -> t.selected(dialogs::parcel));
        if(student() && page==Page.PARCEL) {
            t.action("撤销委托",null,false,() -> t.selected(dialogs::revoke));
            t.action("委托代取","delegation",true,() -> t.selected(dialogs::delegate));
        } else if(!student()) {
            if(warning) t.addAction("导出 CSV","export",false,false,() -> exportCsv(t,"超时预警"));
            t.action("核验出库","pickup",warning,() -> t.selected(dialogs::checkout));
            if(!warning) t.addAction("入库上架","plus",true,false,dialogs::receive);
        }
        table=t; stack.add(t);
        if(warning) stack.add(text("列出已超时或 2 小时内到期的包裹。费用按刷新时间估算，出库时重新核算。",13,false,DIM),BorderLayout.SOUTH);
        return stack;
    }
    private static String state(boolean active) { return active ? "已启用" : "已停用"; }
    private <T> StationTable<T> master(StationTable<T> t,Consumer<T> view,Consumer<T> edit) {
        t.details(view);
        t.action("详情",null,false,() -> t.selected(view));
        if(admin()) {
            t.action("编辑","edit",false,() -> t.selected(edit));
            t.addAction("新增","plus",true,false,() -> edit.accept(null));
        }
        table=t; return t;
    }
    private StationTable<User> students() {
        StationTable<User> t=new StationTable<>("搜学号、姓名或手机号",new String[]{"学号","学生姓名","联系电话","账号状态"},
                new int[]{215,210,280,155},3,"全部状态","已启用","已停用");
        for(User u:data.users()) if("STUDENT".equals(u.role()))
            t.record(u,"",u.id(),u.name(),u.phone(),state(u.active()));
        return master(t,u -> dialogs.info("学生信息","学号",u.id(),"姓名",u.name(),"手机",u.phone(),"状态",state(u.active())),dialogs::student);
    }
    private StationTable<Slot> slots() {
        StationTable<Slot> t=new StationTable<>("搜货位、分区、类型或运单",new String[]{"货位编号","分区","适用类型","状态","当前运单号"},
                new int[]{160,165,165,130,230},3,"全部状态","空闲","使用中","已停用");
        for(Slot s:data.slots()) {
            Parcel parcel=occupied.get(s.id());
            t.record(s,s.kindId(),s.id(),s.zone(),kind(s.kindId()),!s.active() ? "已停用" : parcel==null ? "空闲" : "使用中",
                    parcel==null ? "—" : parcel.tracking());
        }
        return master(t,s -> dialogs.info("货位详情","货位编号",s.id(),"分区",s.zone(),"适用类型",kind(s.kindId()),
                "状态",state(s.active()),"运单",occupied.containsKey(s.id()) ? occupied.get(s.id()).tracking() : "—"),dialogs::slot);
    }
    private StationTable<Kind> kinds() {
        StationTable<Kind> t=new StationTable<>("搜类型编号、名称或单价",new String[]{"类型编号","类型名称","免费时长","超期单价","状态"},
                new int[]{170,185,180,180,130},4,"全部状态","已启用","已停用");
        for(Kind k:data.kinds()) t.record(k,"",k.id(),k.name(),k.freeHours()+" 小时",yuan(k.dailyCents())+" / 天",state(k.active()));
        return master(t,k -> dialogs.info("收费标准","类型编号",k.id(),"类型名称",k.name(),"免费时长",k.freeHours()+" 小时",
                "超期单价",yuan(k.dailyCents())+" / 天","计费规则","超时每满或不足 24 小时均计 1 天。","状态",state(k.active())),dialogs::kind);
    }
    private StationTable<Notice> notices() {
        StationTable<Notice> t=new StationTable<>("搜通知内容、收件人或日期",new String[]{"发送时间","收件人","通知内容"},
                new int[]{187,160,560},-1);
        for(Notice n:data.notices()) t.record(n,"",date(n.created()),who(n.studentId()),n.body());
        t.details(n -> dialogs.info("站内通知","时间",date(n.created()),"收件人",who(n.studentId()),"内容",n.body()));
        t.action("查看通知","notice",false,() -> t.selected(n -> dialogs.info("站内通知","时间",date(n.created()),"收件人",who(n.studentId()),"内容",n.body())));
        table=t; return t;
    }
    private StationTable<Event> events() {
        StationTable<Event> t=new StationTable<>("搜操作人、操作类型或内容",new String[]{"操作时间","操作人","操作类型","详细内容"},
                new int[]{183,158,120,450},-1);
        for(Event e:data.events()) t.record(e,"",date(e.created()),who(e.actorId()),e.action(),e.detail());
        t.details(e -> dialogs.info("操作详情","操作时间",date(e.created()),"操作人",who(e.actorId()),"操作",e.action(),"内容",e.detail()));
        t.addAction("导出 CSV","export",false,false,() -> exportCsv(t,"操作日志"));
        table=t; return t;
    }

    private void exportCsv(StationTable<?> target, String prefix) {
        JFileChooser chooser = new JFileChooser();
        chooser.setDialogTitle("导出 " + prefix + "（UTF-8 CSV）");
        String stamp = data.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmm"));
        chooser.setSelectedFile(new java.io.File(prefix + "-" + stamp + ".csv"));
        if (chooser.showSaveDialog(this) != JFileChooser.APPROVE_OPTION) return;
        java.nio.file.Path file = chooser.getSelectedFile().toPath();
        if (!file.getFileName().toString().toLowerCase(java.util.Locale.ROOT).endsWith(".csv"))
            file = file.resolveSibling(file.getFileName() + ".csv");
        try {
            int count = target.exportCsv(file);
            present.accept("导出成功", new JOptionPane("已导出 " + count + " 条可见记录至：\n" + file.toAbsolutePath(),
                    JOptionPane.INFORMATION_MESSAGE));
        } catch (java.io.IOException e) {
            warn("导出 CSV 失败，请检查目标目录写入权限。\n" + e.getMessage());
        }
    }
}
