package station;

import station.Models.*;
import station.Models.Event;
import javax.swing.*;
import java.awt.*;
import java.awt.event.*;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import static station.StationStyle.*;

/**
 * 桌面端主窗口，负责页面路由、登录会话管理与异步刷新调度。
 * 数据库调用全部在后台线程执行，Swing 组件仅在 EDT 线程读写，且不直接依赖 java.sql。
 */
public final class StationFrame extends JFrame {
    private enum Page {
        PARCEL("包裹台账", "台账", "parcel"),
        DELEGATED("代取任务", "代取", "delegation"),
        POOL("代取广场", "广场", "delegation"),
        OUTBOUND("在线寄件", "寄件", "parcel"),
        WALLET("钱包收银", "钱包", "type"),
        OVERDUE("超时预警", "预警", "warning"),
        CHART("数据统计", "统计", "chart"),
        NOTICE("通知短信", "通知", "notice"),
        LOG("操作日志", "日志", "log"),
        STUDENT("学生管理", "学生", "student"),
        SLOT("货架管理", "货架", "shelf"),
        TYPE("类型费率", "费率", "type");
        final String label, shortLabel, glyph;
        Page(String label, String shortLabel, String glyph) {
            this.label = label; this.shortLabel = shortLabel; this.glyph = glyph;
        }
    }

    final StationService service;
    private final String mode;
    private final StationDialogs dialogs = new StationDialogs(this);
    // 将弹窗展示与表单逻辑分离，离屏测试可以直接操作同一组 Swing 控件。
    final BiConsumer<String, JOptionPane> present;
    private final Map<String, String> names = new HashMap<>(), types = new HashMap<>();
    private final Map<String, Parcel> occupied = new HashMap<>();
    private final Map<Long, Delegation> activeDelegations = new HashMap<>();
    private final Map<Long, Delegation> latestDelegations = new HashMap<>();
    private final Map<Long, ParcelCase> openCases = new HashMap<>();
    private final Map<Long, ParcelCase> latestCases = new HashMap<>();
    private final Map<Long, PoolOrder> openPoolByParcel = new HashMap<>();
    private final Map<String, CreditSummary> creditByStudent = new HashMap<>();
    private final JLabel loading = text("", 14, true, INK);
    private Page page = Page.PARCEL;
    private StationTable<?> table;
    private String pendingSearch;
    private long lastPingMs = 3L;
    private DbHealthBadge footerHealthBadge;
    User actor;
    Snapshot data;
    private int epoch;
    private boolean busy;

    public static void installTheme() { StationStyle.install(); }

    public StationFrame(StationService service, String mode) {
        this(service, mode, null);
    }

    StationFrame(StationService service, String mode, BiConsumer<String, JOptionPane> presenter) {
        super("校园快递驿站包裹管理与代取系统");
        this.service = service; this.mode = mode;
        this.present = presenter != null ? presenter : (title, pane) -> {
            JDialog dialog = pane.createDialog(this, title);
            try { dialog.setVisible(true); } finally { dialog.dispose(); }
        };
        setDefaultCloseOperation(DISPOSE_ON_CLOSE);
        Rectangle work = GraphicsEnvironment.getLocalGraphicsEnvironment().getMaximumWindowBounds();
        setMinimumSize(new Dimension(Math.min(780, work.width), Math.min(540, work.height)));
        setSize(Math.min(1360, work.width), Math.min(820, work.height));
        setLocationRelativeTo(null);
        addWindowListener(new WindowAdapter() {
            @Override public void windowClosed(WindowEvent e) {
                if (actor != null) service.logout(actor);
                service.close();
            }
        });
        initOverlay();
        getRootPane().registerKeyboardAction(e -> { if (actor != null) refresh(); },
                KeyStroke.getKeyStroke("F5"), JComponent.WHEN_IN_FOCUSED_WINDOW);
        getRootPane().registerKeyboardAction(e -> { if (!busy && table != null) table.focusSearch(); },
                KeyStroke.getKeyStroke("control F"), JComponent.WHEN_IN_FOCUSED_WINDOW);
        getRootPane().registerKeyboardAction(e -> { if (!busy && actor != null && !student()) dialogs.quickCheckout(); },
                KeyStroke.getKeyStroke("control K"), JComponent.WHEN_IN_FOCUSED_WINDOW);
        getRootPane().registerKeyboardAction(e -> { if (!busy && actor != null && !student()) dialogs.receive(); },
                KeyStroke.getKeyStroke("control N"), JComponent.WHEN_IN_FOCUSED_WINDOW);
        loginScreen();
    }

    private void initOverlay() {
        JPanel shade = new JPanel(new GridBagLayout()) {
            @Override protected void paintComponent(Graphics g) {
                g.setColor(SHADE); g.fillRect(0, 0, getWidth(), getHeight());
            }
        };
        shade.setOpaque(false); shade.setFocusTraversalKeysEnabled(false);
        shade.setFocusable(true); shade.addMouseListener(new MouseAdapter() {});
        shade.setCursor(Cursor.getPredefinedCursor(Cursor.WAIT_CURSOR));
        JPanel toast = card(new BorderLayout(0, 10));
        toast.setBorder(gap(16, 26, 16, 26));
        JPanel bar = new JPanel();
        bar.setBackground(CRIMSON);
        bar.setPreferredSize(new Dimension(210, 3));
        loading.setHorizontalAlignment(SwingConstants.CENTER);
        toast.add(loading, BorderLayout.CENTER);
        toast.add(bar, BorderLayout.SOUTH);
        shade.add(toast);
        setGlassPane(shade);
    }

    private void loginScreen() {
        epoch++;
        if (actor != null) service.logout(actor);
        actor = null; data = null; table = null; page = Page.PARCEL;
        names.clear(); types.clear(); occupied.clear();
        activeDelegations.clear(); latestDelegations.clear();
        openCases.clear(); latestCases.clear();
        openPoolByParcel.clear(); creditByStudent.clear();
        StationLogin form = new StationLogin(mode, this::login, service::pingMs,
                dialogs::registerStudent, dialogs::resetPassword);
        setContentPane(form); revalidate(); repaint();
    }

    /** 自助注册成功后直接免重填自动进入学生端工作台。 */
    void loginAfterRegister(String id, String password, String welcomeMsg) {
        job("正在自动登录新账号…", () -> {
            long t0 = System.nanoTime();
            User user = service.login(id, password);
            try {
                Snapshot snap = service.load(user);
                long ms = Math.max(1L, Math.round((System.nanoTime() - t0) / 1_000_000.0));
                return new Session(user, snap, ms);
            } catch (RuntimeException e) {
                service.logout(user);
                throw e;
            }
        }, session -> {
            this.lastPingMs = session.latencyMs();
            showForDemo(session.user(), session.initial(), "PARCEL");
            info(welcomeMsg);
        }, this::warn);
    }

    /** 找回密码成功后回填学号并在登录卡展示绿色确认提示。 */
    void notifyLoginResetOk(String id, String message) {
        if (getContentPane() instanceof StationLogin loginPane) {
            loginPane.prefillAndNotify(id, message);
        } else {
            info(message);
        }
    }

    private record Session(User user, Snapshot initial, long latencyMs) {}

    private void login(String id, String password) {
        StationLogin form = (StationLogin) getContentPane();
        job("正在读取驿站数据…", () -> {
            long t0 = System.nanoTime();
            User user = service.login(id, password);
            try {
                Snapshot snap = service.load(user);
                long ms = Math.max(1L, Math.round((System.nanoTime() - t0) / 1_000_000.0));
                return new Session(user, snap, ms);
            } catch (RuntimeException e) {
                service.logout(user);
                throw e;
            }
        }, session -> {
            this.lastPingMs = session.latencyMs();
            showForDemo(session.user(), session.initial(), "PARCEL");
        }, form::error);
    }

    /** 接收已登录会话的首屏快照。页面复用同一快照，便于离线渲染和测试。 */
    void showForDemo(User actor, Snapshot data, String page) {
        this.actor = actor; this.data = data; this.page = Page.valueOf(page);
        table = null;
        index();
        render();
    }

    void setDemoPingMs(long ms) {
        this.lastPingMs = ms;
        if (footerHealthBadge != null) footerHealthBadge.setStatus(ms);
        if (getContentPane() instanceof StationLogin sl) sl.setHealthLatency(ms);
    }

    /** 供自动化测试触发当前表内选中行的行内按钮（如“核验出库”“委托代取”）。 */
    boolean triggerRowAction(String label) {
        return table != null && table.triggerRowAction(label);
    }

    /** 供演示/测试直接打开核验出库双栏弹窗。 */
    void openCheckoutFor(Parcel p) {
        dialogs.checkout(p);
    }

    private void index() {
        names.clear(); types.clear(); occupied.clear();
        activeDelegations.clear(); latestDelegations.clear();
        openCases.clear(); latestCases.clear();
        openPoolByParcel.clear(); creditByStudent.clear();
        data.users().forEach(u -> names.put(u.id(), u.name()));
        data.kinds().forEach(k -> types.put(k.id(), k.name()));
        for (Parcel p : data.parcels()) if (p.waiting()) occupied.put(p.slotId(), p);
        for (Delegation d : data.delegations()) {
            latestDelegations.putIfAbsent(d.parcelId(), d);
            if (d.isActive()) activeDelegations.putIfAbsent(d.parcelId(), d);
        }
        for (ParcelCase pc : data.cases()) {
            latestCases.putIfAbsent(pc.parcelId(), pc);
            if (pc.isOpen()) openCases.putIfAbsent(pc.parcelId(), pc);
        }
        for (PoolOrder po : data.poolOrders()) {
            if (po.isOpen() && po.parcelId() > 0) openPoolByParcel.putIfAbsent(po.parcelId(), po);
        }
        for (CreditSummary cs : data.credits()) {
            creditByStudent.put(cs.studentId(), cs);
        }
    }

    Delegation activeDelegation(long parcelId) { return activeDelegations.get(parcelId); }
    Delegation latestDelegation(long parcelId) { return latestDelegations.get(parcelId); }
    ParcelCase openCase(long parcelId) { return openCases.get(parcelId); }
    ParcelCase latestCase(long parcelId) { return latestCases.get(parcelId); }
    PoolOrder openPoolOrder(long parcelId) { return openPoolByParcel.get(parcelId); }
    CreditSummary creditOf(String studentId) {
        return creditByStudent.getOrDefault(studentId,
                new CreditSummary(studentId, name(studentId), StationService.BASE_CREDIT_SCORE, 0, 0, 0, "信用良好", true));
    }

    <T> void job(String message, Callable<T> task, Consumer<T> success, Consumer<String> failure) {
        if (busy) return;
        int token = epoch;
        busy = true; loading.setText(message); loading.getAccessibleContext().setAccessibleName(message);
        getGlassPane().setVisible(true); getGlassPane().requestFocusInWindow();
        new SwingWorker<T, Void>() {
            @Override protected T doInBackground() throws Exception { return task.call(); }
            @Override protected void done() {
                busy = false; getGlassPane().setVisible(false);
                if (token != epoch || !isDisplayable()) return;
                try { success.accept(get()); }
                catch (InterruptedException e) { Thread.currentThread().interrupt(); failure.accept("任务已中断"); }
                catch (ExecutionException e) {
                    String detail = e.getCause().getMessage();
                    failure.accept(detail == null ? "处理失败，请检查网络后重试" : detail);
                }
            }
        }.execute();
    }

    void refresh() {
        long t0 = System.nanoTime();
        job("正在刷新数据…", () -> service.load(actor), value -> {
            lastPingMs = Math.max(1L, Math.round((System.nanoTime() - t0) / 1_000_000.0));
            data = value; index(); render();
        }, problem -> warn("刷新失败，仍显示上次读取的数据。请按 F5 重试。\n" + problem));
    }

    private void probeFooterHealth() {
        if (footerHealthBadge == null) return;
        footerHealthBadge.setChecking();
        new SwingWorker<Long, Void>() {
            @Override protected Long doInBackground() { return service.pingMs(); }
            @Override protected void done() {
                try {
                    long ms = get();
                    lastPingMs = ms;
                    if (footerHealthBadge != null) footerHealthBadge.setStatus(ms);
                } catch (Exception e) {
                    if (footerHealthBadge != null) footerHealthBadge.setStatus(-1);
                }
            }
        }.execute();
    }

    void write(Callable<String> operation) {
        writeThen(operation, null);
    }

    void writeThen(Callable<String> operation, Runnable afterSuccess) {
        job("正在提交…", operation, message -> {
            long t0 = System.nanoTime();
            job("提交成功，正在同步…", () -> service.load(actor), value -> {
                lastPingMs = Math.max(1L, Math.round((System.nanoTime() - t0) / 1_000_000.0));
                data = value; index(); table = null; render();
                present.accept("操作成功", new JOptionPane(message, JOptionPane.INFORMATION_MESSAGE));
                if (afterSuccess != null) SwingUtilities.invokeLater(afterSuccess);
            }, problem -> warn(message + "\n\n数据已提交，界面未刷新。请按 F5 重试刷新。\n" + problem));
        }, this::warn);
    }

    void info(String message) {
        present.accept("操作成功", new JOptionPane(message, JOptionPane.INFORMATION_MESSAGE));
    }

    void warn(String message) {
        present.accept("操作提示", new JOptionPane(message, JOptionPane.WARNING_MESSAGE));
    }

    boolean student() { return actor.isStudent(); }
    boolean admin() { return actor.isAdmin(); }
    int fee(Parcel p) { return service.estimateFee(p, data.now()); }
    String name(String id) { return id == null ? "—" : names.getOrDefault(id, id); }
    String kind(String id) { return types.getOrDefault(id, id); }
    String who(String id) { return id == null ? "—" : names.containsKey(id) ? name(id) + "  " + id : id; }
    static String yuan(int cents) { return "¥" + BigDecimal.valueOf(cents, 2).toPlainString(); }
    static String yuan(long cents) { return "¥" + BigDecimal.valueOf(cents, 2).toPlainString(); }
    long walletCentsOf(String userId) {
        return data.users().stream().filter(u -> u.id().equals(userId)).mapToLong(User::walletCents).findFirst().orElse(0L);
    }
    private static final DateTimeFormatter FULL = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final DateTimeFormatter SYNC = DateTimeFormatter.ofPattern("MM-dd HH:mm:ss");
    static String date(LocalDateTime value) { return value == null ? "—" : FULL.format(value); }

    private String title(Page p) {
        if (student() && p == Page.PARCEL) return "我的包裹";
        if (student() && p == Page.NOTICE) return "我的通知";
        if (p == Page.OUTBOUND) return student() ? "在线寄件" : "寄件出站";
        if (p == Page.WALLET) return student() ? "校园钱包" : "钱包收银";
        if (p == Page.STUDENT) return admin() ? "账号管理" : "学生名录";
        return p.label;
    }

    private String railLabel(Page p) {
        if (student() && p == Page.PARCEL) return "我的";
        if (p == Page.WALLET && !student()) return "收银";
        if (p == Page.STUDENT && admin()) return "账号";
        return p.shortLabel;
    }

    private record Counts(int today, int pending, int late, int warning, int myOwnPending,
                          int myDelegatedPending, int handoverTodo, int delegateTodo, int disputed,
                          int openCaseCount, int openPoolCount, int pendingOutbound, int pendingPayment,
                          long myWalletCents, List<AnalyticsPanel.Zone> zones) {}

    private Counts liveCounts() {
        int today = 0, pending = 0, late = 0, warning = 0, myOwn = 0, myDel = 0;
        for (Parcel p : data.parcels()) {
            if (student() && !actor.id().equals(p.studentId()) && !actor.id().equals(p.delegateId())) continue;
            if (p.arrived().toLocalDate().equals(data.now().toLocalDate())) today++;
            if (p.waiting()) {
                pending++;
                if (student() && actor.id().equals(p.studentId())) myOwn++;
                if (student() && actor.id().equals(p.delegateId())) myDel++;
                if (p.overdue(data.now())) late++;
                String st = p.statusLabel(data.now());
                if ("已超时".equals(st) || "即将超时".equals(st)) warning++;
            }
        }
        int handoverTodo = 0, delegateTodo = 0, disputed = 0;
        for (Delegation d : activeDelegations.values()) {
            if (d.isDisputed()) disputed++;
            if (student()) {
                boolean isOwner = actor.id().equals(d.ownerId());
                boolean isDel = actor.id().equals(d.delegateId());
                if ((isOwner && (d.isDelivered() || d.isDisputed()))
                        || (isDel && (d.isPendingAccept() || d.isPicked() || d.isDisputed()))) {
                    handoverTodo++;
                }
                if (isDel && (d.isPendingAccept() || d.isPicked() || d.isDisputed())) {
                    delegateTodo++;
                }
            }
        }
        int openCaseCount = openCases.size();
        int openPoolCount = (int) data.poolOrders().stream().filter(PoolOrder::isOpen).count();
        int pendingOutbound = (int) data.outbounds().stream().filter(o ->
                student() ? (o.isCreated() || o.isWeighed()) : (o.isCreated() || o.isWeighed() || o.isPaid())).count();
        int pendingPayment = (int) data.payments().stream().filter(PaymentOrder::isPending).count();
        long myWalletCents = student() ? walletCentsOf(actor.id()) : 0L;
        Map<String, AnalyticsPanel.Zone> areaMap = new TreeMap<>();
        for (Slot s : data.slots()) {
            if (!s.active()) continue;
            AnalyticsPanel.Zone cur = areaMap.getOrDefault(s.zone(), new AnalyticsPanel.Zone(s.zone(), 0, 0));
            areaMap.put(s.zone(), new AnalyticsPanel.Zone(s.zone(), cur.occupied() + (occupied.containsKey(s.id()) ? 1 : 0), cur.capacity() + 1));
        }
        return new Counts(today, pending, late, warning, myOwn, myDel, handoverTodo, delegateTodo,
                disputed, openCaseCount, openPoolCount, pendingOutbound, pendingPayment, myWalletCents,
                List.copyOf(areaMap.values()));
    }

    private void render() {
        StationTable<?> old = table;
        table = null;
        Counts counts = liveCounts();

        JPanel nav = navigationRail(counts);
        JButton menu = button("导航", "menu", false, () -> {});
        menu.removeActionListener(menu.getActionListeners()[0]);
        menu.addActionListener(e -> showMenu(menu, counts));
        menu.setFont(font(12.5f, true));
        menu.setMargin(new Insets(3, 9, 3, 9));
        menu.setPreferredSize(new Dimension(74, 30));
        menu.setToolTipText("打开页面导航和账号操作");

        JPanel workspaceMain = new JPanel(new BorderLayout());
        workspaceMain.setBackground(WHITE);
        workspaceMain.add(topHeader(menu, counts), BorderLayout.NORTH);

        JPanel pageContent = new JPanel(new BorderLayout(0, 10));
        pageContent.setBackground(WHITE);
        pageContent.setBorder(gap(13, 18, 10, 18));

        switch (page) {
            case PARCEL, DELEGATED, OVERDUE -> pageContent.add(parcels());
            case POOL -> pageContent.add(poolPage());
            case OUTBOUND -> pageContent.add(outboundPage());
            case WALLET -> pageContent.add(walletPage());
            case CHART -> pageContent.add(analytics());
            case STUDENT -> pageContent.add(students());
            case TYPE -> pageContent.add(kinds());
            case SLOT -> pageContent.add(slots());
            case NOTICE -> pageContent.add(notices());
            case LOG -> pageContent.add(events());
        }
        if (table != null) {
            table.syncStamp(SYNC.format(data.now()));
            if (pendingSearch != null) {
                table.setQueryText(pendingSearch);
                pendingSearch = null;
            } else {
                table.remember(old);
            }
            table.describe(title(page), switch (page) {
                case PARCEL -> student() ? "包裹到站后，这里会显示货位和取件码。" : "使用“新件入库上架”或“批量入库”登记包裹。";
                case DELEGATED -> "收到同学的委托或广场抢单后，可在这里查看取件码与交接状态。";
                case POOL -> "暂无公开代取广场挂单；学生可在「我的包裹」点击「发至广场」发布顺路代取。";
                case OUTBOUND -> student() ? "点击右上角「在线下单寄件」预约寄递，到站验视称重后支持校园余额或支付宝沙箱结算。" : "暂无学生寄件预约单；学生下单后可在此完成验视称重、收款出单与快递员揽收。";
                case WALLET -> student() ? "暂无充值或消费支付单；点击「在线余额充值」可通过支付宝沙箱或柜台审核入账。" : "暂无待审核或历史收款记录；可点击「柜台余额充值」为学生即时入账。";
                case OVERDUE -> "没有已超时或两小时内到期的在库包裹。";
                case NOTICE -> "入库、委托和取件后，站内通知会显示在这里。";
                case LOG -> "完成业务操作后，可在这里查看记录。";
                default -> admin() ? "点击“新增”登记第一条记录。" : "请联系管理员录入基础数据。";
            });
        }
        workspaceMain.add(pageContent, BorderLayout.CENTER);
        workspaceMain.add(statusFooter(counts), BorderLayout.SOUTH);

        // 窄屏（<960px）自动收起左侧导览栏并显示顶部“导航”菜单按钮
        JPanel shellBody = new JPanel(new BorderLayout()) {
            private Boolean narrow;
            @Override public void doLayout() {
                boolean compact = getWidth() < 960;
                if (narrow == null || narrow != compact) {
                    narrow = compact;
                    nav.setVisible(!compact);
                    menu.setVisible(compact);
                    pageContent.setBorder(compact ? gap(9, 12, 8, 12) : gap(13, 18, 10, 18));
                }
                super.doLayout();
            }
        };
        shellBody.setBackground(WHITE);
        shellBody.add(nav, BorderLayout.WEST);
        shellBody.add(workspaceMain, BorderLayout.CENTER);

        JPanel root = new JPanel(new BorderLayout());
        root.setBackground(WHITE);
        root.add(ribbon(), BorderLayout.NORTH);
        root.add(shellBody, BorderLayout.CENTER);

        setContentPane(root); revalidate(); repaint();
    }

    private JComponent analytics() {
        AnalyticsPanel chart = new AnalyticsPanel(
                data,
                dialogs::parcel,
                zoneName -> {
                    if (!student()) {
                        pendingSearch = zoneName;
                        page = Page.SLOT;
                        table = null;
                        render();
                    }
                });
        JScrollPane view = new JScrollPane(chart);
        view.setBorder(null);
        view.getViewport().setBackground(WHITE);
        view.getVerticalScrollBar().setUnitIncrement(28);
        return view;
    }

    private Page[] pages() {
        if (student()) {
            return new Page[]{Page.PARCEL, Page.DELEGATED, Page.POOL, Page.OUTBOUND, Page.WALLET, Page.NOTICE};
        }
        if (admin()) {
            return new Page[]{Page.PARCEL, Page.OVERDUE, Page.OUTBOUND, Page.WALLET, Page.POOL, Page.CHART, Page.NOTICE, Page.LOG, Page.STUDENT, Page.SLOT, Page.TYPE};
        }
        // 站员（STAFF）最小权限工作台：与财务/收银台账隔离，聚焦入库、出库、异常件、寄件履约与常规催取
        return new Page[]{Page.PARCEL, Page.OVERDUE, Page.OUTBOUND, Page.POOL, Page.CHART, Page.NOTICE, Page.LOG, Page.STUDENT, Page.SLOT, Page.TYPE};
    }

    private void navigate(Page target) {
        if (!busy && page != target) {
            page = target; table = null; render();
            if (table != null) table.focusSearch();
        }
    }

    private String role() { return actor.roleLabel(); }

    private int pageBadge(Page p, Counts counts) {
        return switch (p) {
            case OVERDUE -> counts.warning;
            case DELEGATED -> counts.delegateTodo;
            case POOL -> counts.openPoolCount;
            case OUTBOUND -> counts.pendingOutbound;
            case WALLET -> counts.pendingPayment;
            default -> 0;
        };
    }

    private void showMenu(JButton anchor, Counts counts) {
        JPopupMenu choices = new JPopupMenu();
        choices.setBackground(WHITE);
        choices.setBorder(BorderFactory.createLineBorder(Color.BLACK, 1));
        JMenuItem headerItem = new JMenuItem(name(actor.id()) + "（" + (student() ? actor.id() : role()) + "）");
        headerItem.setEnabled(false);
        headerItem.setFont(font(13, true));
        choices.add(headerItem);
        choices.addSeparator();
        for (Page p : pages()) {
            int badge = pageBadge(p, counts);
            String text = title(p) + (badge > 0 ? "  (" + badge + ")" : "");
            JMenuItem item = new JMenuItem(text);
            item.setFont(font(13, true));
            item.setForeground(p == page ? WHITE : INK);
            item.setBackground(p == page ? CSAI_NAVY : WHITE);
            item.setOpaque(true);
            item.addActionListener(e -> navigate(p));
            choices.add(item);
        }
        choices.addSeparator();
        JMenuItem pwd = new JMenuItem("修改密码");
        pwd.setFont(font(13, true));
        pwd.addActionListener(e -> dialogs.password());
        choices.add(pwd);
        JMenuItem out = new JMenuItem("退出登录");
        out.setFont(font(13, true));
        out.addActionListener(e -> loginScreen());
        choices.add(out);
        choices.show(anchor, 0, anchor.getHeight() + 2);
    }

    /** 左侧 72px 竖直导览栏（徽标、页面切换与底部竖排院训）。 */
    private JPanel navigationRail(Counts counts) {
        JPanel rail = new JPanel(new BorderLayout(0, 6));
        rail.setBackground(CSAI_NAVY);
        rail.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(0, 0, 0, 2, Color.BLACK),
                gap(8, 6, 10, 6)));
        rail.setPreferredSize(new Dimension(72, 600));
        rail.setMinimumSize(new Dimension(72, 420));

        JPanel top = new JPanel();
        top.setOpaque(false);
        top.setLayout(new BoxLayout(top, BoxLayout.Y_AXIS));

        // 校徽 + 院徽双圆白底黑框徽标
        JComponent zzuEmblem = emblemView("zzu-emblem.png", 34, true);
        zzuEmblem.setAlignmentX(Component.CENTER_ALIGNMENT);
        zzuEmblem.setToolTipText("郑州大学");
        JComponent csaiEmblem = emblemView("csai-emblem.png", 34, true);
        csaiEmblem.setAlignmentX(Component.CENTER_ALIGNMENT);
        csaiEmblem.setToolTipText("计算机与人工智能学院");
        top.add(zzuEmblem);
        top.add(Box.createVerticalStrut(5));
        top.add(csaiEmblem);
        top.add(Box.createVerticalStrut(8));

        // 精简竖直导航项
        Page[] list = pages();
        boolean dense = list.length > 9;
        for (Page target : list) {
            int badgeCount = pageBadge(target, counts);
            JButton item = railButton(target, badgeCount, dense);
            item.setAlignmentX(Component.CENTER_ALIGNMENT);
            top.add(item);
            top.add(Box.createVerticalStrut(dense ? 2 : 4));
        }
        rail.add(top, BorderLayout.NORTH);

        // 底部竖排白色院训（计往开来 智行合一）
        JPanel mottoWrap = panel(new FlowLayout(FlowLayout.CENTER, 0, 2));
        mottoWrap.add(mottoView(42));
        rail.add(mottoWrap, BorderLayout.SOUTH);
        return rail;
    }

    private JButton railButton(Page target, int badgeCount, boolean dense) {
        boolean active = page == target;
        String label = railLabel(target);
        String badge = badgeCount > 0 ? "(" + badgeCount + ")" : "";
        JButton b = new JButton(label) {
            private boolean hovered;
            {
                setOpaque(false);
                setContentAreaFilled(false);
                setBorderPainted(false);
                setFocusPainted(false);
                setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
                addMouseListener(new MouseAdapter() {
                    @Override public void mouseEntered(MouseEvent e) { hovered = true; repaint(); }
                    @Override public void mouseExited(MouseEvent e) { hovered = false; repaint(); }
                });
            }
            @Override protected void paintComponent(Graphics graphics) {
                Graphics2D g = smooth(graphics);
                try {
                    int w = getWidth(), h = getHeight();
                    if (active) {
                        g.setColor(WHITE);
                        g.fillRect(0, 0, w - 1, h - 1);
                        g.setColor(CRIMSON);
                        g.fillRect(1, 1, 4, h - 2);
                        g.setColor(Color.BLACK);
                        g.setStroke(new BasicStroke(1.2f));
                        g.drawRect(0, 0, w - 1, h - 1);
                    } else if (hovered) {
                        g.setColor(RAIL_HOVER);
                        g.fillRect(0, 0, w, h);
                    }

                    Font lf = font(12.5f, true);
                    g.setFont(lf);
                    g.setColor(active ? INK : WHITE);
                    FontMetrics lfm = g.getFontMetrics();
                    int lw = lfm.stringWidth(label);
                    if (badge.isEmpty()) {
                        g.drawString(label, (w - lw) / 2, (h + lfm.getAscent() - lfm.getDescent()) / 2);
                    } else {
                        Font bf = digits(11f, true);
                        FontMetrics bfm = g.getFontMetrics(bf);
                        int totalH = lfm.getAscent() + bfm.getAscent() + 3;
                        int y1 = (h - totalH) / 2 + lfm.getAscent();
                        g.drawString(label, (w - lw) / 2, y1);
                        g.setFont(bf);
                        g.setColor(active ? ALERT_RED : MARKER);
                        int bw = bfm.stringWidth(badge);
                        g.drawString(badge, (w - bw) / 2, y1 + bfm.getAscent() + 2);
                    }
                } finally {
                    g.dispose();
                }
            }
        };
        int h = badge.isEmpty() ? (dense ? 27 : 32) : (dense ? 36 : 42);
        Dimension dim = new Dimension(58, h);
        b.setPreferredSize(dim);
        b.setMinimumSize(dim);
        b.setMaximumSize(new Dimension(60, h));
        b.setToolTipText(title(target));
        b.getAccessibleContext().setAccessibleName(title(target));
        if (active) b.getAccessibleContext().setAccessibleDescription("当前页面");
        b.addActionListener(e -> navigate(target));
        return b;
    }

    /** 顶部单行面包屑、实时汇总计数及右侧用户操作区。 */
    private JPanel topHeader(JButton menu, Counts counts) {
        JPanel p = new JPanel(new BorderLayout(12, 0));
        p.setBackground(WHITE);
        p.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(0, 0, 1, 0, Color.BLACK),
                gap(9, 18, 9, 18)));

        JPanel left = panel(new FlowLayout(FlowLayout.LEADING, 12, 0));
        left.add(menu);
        left.add(text("校园快递驿站 / " + title(page), 15f, true, INK));

        JPanel kpi = panel(new FlowLayout(FlowLayout.LEADING, 7, 0));
        kpi.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(0, 1, 0, 0, Color.BLACK),
                gap(0, 12, 0, 0)));
        if (student()) {
            kpi.add(text("待取包裹", 13f, true, INK));
            kpi.add(numLabel(Integer.toString(counts.myOwnPending), 14f, true, INK));
            kpi.add(text("|", 13f, true, INK));
            kpi.add(text("受托代取", 13f, true, INK));
            kpi.add(numLabel(Integer.toString(counts.myDelegatedPending), 14f, true, INK));
            kpi.add(text("|", 13f, true, INK));
            kpi.add(text("待交接/确认", 13f, true, INK));
            kpi.add(numLabel(Integer.toString(counts.handoverTodo), 14f, true, counts.handoverTodo > 0 ? CRIMSON : INK));
            kpi.add(text("|", 13f, true, INK));
            kpi.add(text("临期/超时", 13f, true, INK));
            kpi.add(numLabel(Integer.toString(counts.warning), 14f, true, counts.warning > 0 ? ALERT_RED : INK));
            CreditSummary myCredit = creditOf(actor.id());
            kpi.add(text("|", 13f, true, INK));
            kpi.add(text("信用", 13f, true, INK));
            kpi.add(numLabel(myCredit.score() + "分", 14f, true, myCredit.canClaimPool() ? FOREST : ALERT_RED));
            kpi.add(text("|", 13f, true, INK));
            kpi.add(text("余额", 13f, true, INK));
            kpi.add(numLabel(yuan(counts.myWalletCents), 14f, true, counts.myWalletCents > 0 ? FOREST : CRIMSON));
        } else {
            kpi.add(text("今日入库", 13f, true, INK));
            kpi.add(numLabel(Integer.toString(counts.today), 14f, true, INK));
            kpi.add(text("|", 13f, true, INK));
            kpi.add(text("在库", 13f, true, INK));
            kpi.add(numLabel(Integer.toString(counts.pending), 14f, true, INK));
            kpi.add(text("|", 13f, true, INK));
            kpi.add(text("已超时", 13f, true, INK));
            kpi.add(numLabel(Integer.toString(counts.late), 14f, true, counts.late > 0 ? ALERT_RED : INK));
            if (counts.pendingOutbound > 0) {
                kpi.add(text("|", 13f, true, INK));
                kpi.add(text("待办寄件", 13f, true, INK));
                kpi.add(numLabel(Integer.toString(counts.pendingOutbound), 14f, true, CSAI_NAVY));
            }
            if (admin() && counts.pendingPayment > 0) {
                kpi.add(text("|", 13f, true, INK));
                kpi.add(text("待审收银", 13f, true, ALERT_RED));
                kpi.add(numLabel(Integer.toString(counts.pendingPayment), 14f, true, ALERT_RED));
            }
            if (counts.disputed > 0) {
                kpi.add(text("|", 13f, true, INK));
                kpi.add(text("交接异常", 13f, true, ALERT_RED));
                kpi.add(numLabel(Integer.toString(counts.disputed), 14f, true, ALERT_RED));
            }
            if (counts.openCaseCount > 0) {
                kpi.add(text("|", 13f, true, INK));
                kpi.add(text("异常/退件", 13f, true, ALERT_RED));
                kpi.add(numLabel(Integer.toString(counts.openCaseCount), 14f, true, ALERT_RED));
            }
        }
        left.add(kpi);
        p.add(left, BorderLayout.WEST);

        JPanel right = panel(new FlowLayout(FlowLayout.TRAILING, 8, 0));
        JPanel actorWrap = panel(new FlowLayout(FlowLayout.LEADING, 0, 0));
        actorWrap.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(0, 0, 0, 1, Color.BLACK),
                gap(0, 0, 0, 10)));
        if (student()) {
            actorWrap.add(text(name(actor.id()) + "（", 13f, true, INK));
            actorWrap.add(numLabel(actor.id(), 13.5f, true, INK));
            actorWrap.add(text("）", 13f, true, INK));
        } else {
            actorWrap.add(text("值班：" + name(actor.id()), 13f, true, INK));
        }
        actorWrap.setToolTipText(who(actor.id()));
        right.add(actorWrap);

        JButton refreshBtn = linkButton("刷新", false, this::refresh);
        refreshBtn.setToolTipText("刷新当前数据 (F5)");
        JButton profileBtn = linkButton("资料", false, dialogs::profile);
        profileBtn.setToolTipText("维护联系电话与提醒邮箱");
        profileBtn.getAccessibleContext().setAccessibleName("个人资料");
        JButton pwdBtn = linkButton("改密", false, dialogs::password);
        pwdBtn.setToolTipText("修改当前账号密码");
        pwdBtn.getAccessibleContext().setAccessibleName("修改密码");
        JButton outBtn = linkButton("退出", false, this::loginScreen);
        outBtn.setToolTipText("退出当前登录会话");
        outBtn.getAccessibleContext().setAccessibleName("退出登录");

        right.add(refreshBtn);
        right.add(profileBtn);
        right.add(pwdBtn);
        right.add(outBtn);
        p.add(right, BorderLayout.EAST);
        return p;
    }

    /** 底部状态栏（各货区利用率汇总、同步时间与数据库连接延迟徽标）。 */
    private JPanel statusFooter(Counts counts) {
        JPanel foot = new JPanel(new BorderLayout(14, 0));
        foot.setBackground(WHITE);
        foot.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(1, 0, 0, 0, Color.BLACK),
                gap(5, 18, 5, 18)));

        JPanel zoneStrip = panel(new FlowLayout(FlowLayout.LEADING, 8, 0));
        if (!student() && !counts.zones.isEmpty()) {
            int totOcc = 0, totCap = 0;
            for (int i = 0; i < counts.zones.size(); i++) {
                AnalyticsPanel.Zone z = counts.zones.get(i);
                totOcc += z.occupied();
                totCap += z.capacity();
                if (i > 0) zoneStrip.add(text("|", 12.5f, true, INK));
                JPanel chip = panel(new FlowLayout(FlowLayout.LEADING, 4, 0));
                chip.add(text(z.name(), 12.5f, true, INK));
                chip.add(numLabel(z.occupied() + "/" + z.capacity(), 12.5f, true, INK));
                zoneStrip.add(chip);
            }
            String pct = totCap > 0 ? String.format(Locale.ROOT, "%.1f%%", totOcc * 100.0 / totCap) : "0.0%";
            zoneStrip.add(text("（容量加权总利用率 " + pct + "）", 12.5f, true, INK));
        } else {
            zoneStrip.add(text("郑州大学校园快递驿站", 12.5f, true, INK));
        }
        JPanel leftWrap = panel(new GridBagLayout());
        leftWrap.add(zoneStrip);
        foot.add(leftWrap, BorderLayout.WEST);

        JPanel rightGroup = panel(new FlowLayout(FlowLayout.TRAILING, 12, 0));
        JPanel syncWrap = panel(new FlowLayout(FlowLayout.LEADING, 4, 0));
        syncWrap.add(text("同步于", 12.5f, true, INK));
        syncWrap.add(numLabel(SYNC.format(data.now()), 13f, true, INK));
        rightGroup.add(syncWrap);

        footerHealthBadge = new DbHealthBadge(mode, this::probeFooterHealth);
        footerHealthBadge.setStatus(lastPingMs);
        rightGroup.add(footerHealthBadge);
        JPanel rightWrap = panel(new GridBagLayout());
        rightWrap.add(rightGroup);
        foot.add(rightWrap, BorderLayout.EAST);
        return foot;
    }

    private StationTable.RetentionSpec retentionOf(Parcel p) {
        Delegation del = activeDelegations.get(p.id());
        Delegation latest = latestDelegations.get(p.id());
        ParcelCase openCase = openCases.get(p.id());
        if (!p.waiting()) {
            if (p.isReturned()) {
                return new StationTable.RetentionSpec(false, 0, INK, INK, "已拒收退回", false, "退回快递", MARKER, INK);
            }
            if (p.isCleared()) {
                return new StationTable.RetentionSpec(false, 0, INK, INK, "已滞留清架", false, "清架归档", ICE, INK);
            }
            if (del != null) {
                if (del.isDisputed()) {
                    return new StationTable.RetentionSpec(false, 0, ALERT_RED, ALERT_RED, "已出库", false, "交接异常", SEAL_RED_BG, ALERT_RED);
                }
                if (del.isDelivered()) {
                    return new StationTable.RetentionSpec(false, 0, BAR_WARN, INK, "已出库", false, "待确认收货", MARKER, INK);
                }
                if (del.isPicked()) {
                    return new StationTable.RetentionSpec(false, 0, CSAI_NAVY, INK, "已出库", false, "待拍照交接", ICE, INK);
                }
            }
            if (latest != null && latest.isConfirmed()) {
                return new StationTable.RetentionSpec(false, 0, INK, INK, "已出库", false, "已签收", ICE, INK);
            }
            if (latest != null && latest.isResolved()) {
                return new StationTable.RetentionSpec(false, 0, INK, INK, "已出库", false, "已仲裁", ICE, INK);
            }
            return new StationTable.RetentionSpec(false, 0, INK, INK, "已出库", false, "", ICE, INK);
        }
        LocalDateTime now = data.now();
        long totalFreeMin = Math.max(1L, Duration.between(p.arrived(), p.deadline()).toMinutes());
        long elapsedMin = Math.max(0L, Duration.between(p.arrived(), now).toMinutes());
        int rawPct = (int) Math.min(100, Math.max(0, Math.round(elapsedMin * 100.0 / totalFreeMin)));
        String status = p.statusLabel(now);
        String badge = "";
        Color badgeBg = ICE, badgeFg = INK;
        if (openCase != null && openCase.isDamageHold()) {
            badge = "破损挂起"; badgeBg = SEAL_RED_BG; badgeFg = ALERT_RED;
        } else if (openCase != null && openCase.isReturnRequest()) {
            badge = "申请拒收"; badgeBg = MARKER; badgeFg = INK;
        } else if (del != null) {
            if (del.isPendingAccept()) { badge = "待接单"; badgeBg = MARKER; badgeFg = INK; }
            else if (del.isAccepted()) { badge = "已接单"; badgeBg = ICE; badgeFg = INK; }
        } else if (openPoolByParcel.containsKey(p.id())) {
            badge = "广场待抢"; badgeBg = MARKER; badgeFg = INK;
        } else if (p.delegated()) {
            badge = "已委托";
        }

        if (p.overdue(now) || "已超时".equals(status)) {
            long overMin = Math.max(0L, Duration.between(p.deadline(), now).toMinutes());
            String txt;
            if (overMin < 60) {
                txt = "超期 " + Math.max(1L, overMin) + "分钟";
            } else {
                long hrs = overMin / 60;
                long d = hrs / 24, h = hrs % 24;
                txt = d > 0 ? String.format(Locale.ROOT, "超期 %d天%02d时", d, h) : "超期 " + h + "小时";
            }
            return new StationTable.RetentionSpec(true, 1.0, ALERT_RED, ALERT_RED, txt, p.delegated(), badge, badgeBg, badgeFg);
        }
        if ("即将超时".equals(status)) {
            double ratio = Math.max(0.85, Math.min(0.99, rawPct / 100.0));
            return new StationTable.RetentionSpec(true, ratio, BAR_WARN, ALERT_AMBER, "即将超时 " + rawPct + "%", p.delegated(), badge, badgeBg, badgeFg);
        }
        double ratio = Math.max(0.03, rawPct / 100.0);
        return new StationTable.RetentionSpec(true, ratio, CSAI_NAVY, INK, "免费期 " + rawPct + "%", p.delegated(), badge, badgeBg, badgeFg);
    }

    private JPanel parcels() {
        List<Parcel> all = data.parcels().stream().filter(p -> !student() ||
                (page == Page.DELEGATED ? actor.id().equals(p.delegateId()) : p.studentId().equals(actor.id()))).toList();
        JPanel stack = panel(new BorderLayout(0, 8));
        boolean warning = page == Page.OVERDUE;
        boolean delegatedPage = page == Page.DELEGATED;

        // 包裹台账 9 列（运单号 | 收件人/取件码 | 类型 | 货位 | 免费截止 | 滞留进度 | 代取人/委托人 | 应收费用 | 快捷操作）
        StationTable<Parcel> t = new StationTable<>(
                student() ? "搜索运单号、快递公司、取件码、地点或姓名" : "搜索运单号、快递公司、姓名、学号或货位",
                new String[]{
                        "运单号", student() ? "取件码" : "收件人", "类型", "货位",
                        "免费截止", "滞留进度", delegatedPage ? "委托人" : "代取人", "应收费用", "快捷操作"
                },
                new int[]{108, 82, 62, 56, 98, 200, 74, 74, 294},
                5,
                warning
                        ? new String[]{"所有预警", "已超时", "即将超时"}
                        : new String[]{"全部状态", "全部在库", "待取件", "即将超时", "已超时", "异常/退件", "委托中", "交接进行中", "交接异常", "已出库", "已拒收退回", "已滞留清架"});

        for (Parcel p : all) {
            String status = p.statusLabel(data.now());
            if (warning && !"已超时".equals(status) && !"即将超时".equals(status)) continue;
            Delegation del = activeDelegations.get(p.id());
            Delegation latest = latestDelegations.get(p.id());
            ParcelCase latestCase = latestCases.get(p.id());
            String codeCol;
            if (student()) {
                if (!p.waiting()) codeCol = "已失效";
                else if (p.code() == null || p.code().isEmpty()) codeCol = "待接单";
                else codeCol = p.code();
            } else {
                codeCol = name(p.studentId());
            }
            String extra = p.carrierName() + " " + who(p.studentId()) + " " + who(p.delegateId()) + " " + who(p.pickerId()) + " "
                    + p.kindId() + " " + date(p.arrived()) + " " + date(p.picked())
                    + (latest != null ? " " + latest.statusLabel() + " " + latest.targetLocation() + " " + latest.actualLocation() : "")
                    + (latestCase != null ? " " + latestCase.caseTypeLabel() + " " + latestCase.statusLabel() + " " + latestCase.reason() : "");
            t.record(p, extra,
                    p.tracking(),
                    codeCol,
                    kind(p.kindId()),
                    p.slotId(),
                    date(p.deadline()),
                    status,
                    name(delegatedPage ? p.studentId() : p.delegateId()),
                    yuan(fee(p)),
                    "");
        }
        t.filterRule((p, opt) -> {
            Delegation del = activeDelegations.get(p.id());
            ParcelCase oc = openCases.get(p.id());
            return switch (opt) {
                case "全部在库" -> p.waiting();
                case "异常/退件" -> oc != null || p.isReturned() || p.isCleared();
                case "委托中" -> p.delegated();
                case "交接进行中" -> del != null && (del.isPendingAccept() || del.isAccepted() || del.isPicked() || del.isDelivered());
                case "交接异常" -> del != null && del.isDisputed();
                default -> opt.equals(p.statusLabel(data.now()));
            };
        });
        t.rowTint(p -> {
            Delegation del = activeDelegations.get(p.id());
            ParcelCase oc = openCases.get(p.id());
            if ((del != null && del.isDisputed()) || (oc != null && oc.isDamageHold())) return ROW_OVERDUE;
            if ((del != null && del.isDelivered()) || (oc != null && oc.isReturnRequest())) return ROW_WARN;
            if (!p.waiting()) return WHITE;
            return p.overdue(data.now()) ? ROW_OVERDUE : p.dueSoon(data.now()) ? ROW_WARN : WHITE;
        });
        t.retentionCell(5, this::retentionOf);
        t.rowActions(8, p -> {
            List<StationTable.RowAction> acts = new ArrayList<>();
            Delegation del = activeDelegations.get(p.id());
            ParcelCase oc = openCases.get(p.id());
            if (student()) {
                if (page == Page.PARCEL) {
                    if (p.waiting()) {
                        if (oc != null && oc.isDamageHold()) {
                            acts.add(new StationTable.RowAction("看破损图", true, () -> dialogs.parcel(p)));
                            acts.add(new StationTable.RowAction("申退", false, () -> dialogs.requestReturn(p)));
                        } else if (oc != null && oc.isReturnRequest()) {
                            acts.add(new StationTable.RowAction("凭证", true, () -> dialogs.pickupVoucher(p)));
                            if (!oc.hasPhoto()) acts.add(new StationTable.RowAction("撤回拒收", false, () -> dialogs.cancelReturn(p)));
                        } else {
                            acts.add(new StationTable.RowAction("凭证", true, () -> dialogs.pickupVoucher(p)));
                            if (p.delegated()) {
                                acts.add(new StationTable.RowAction("改地点", false, () -> dialogs.editDelegationInstruction(p)));
                                acts.add(new StationTable.RowAction("改派", false, () -> dialogs.delegate(p)));
                                acts.add(new StationTable.RowAction("撤销", false, () -> dialogs.revoke(p)));
                            } else if (openPoolByParcel.containsKey(p.id())) {
                                PoolOrder po = openPoolByParcel.get(p.id());
                                acts.add(new StationTable.RowAction("撤回挂单", false, () -> dialogs.cancelPool(po)));
                            } else {
                                acts.add(new StationTable.RowAction("委托代取", false, () -> dialogs.delegate(p)));
                                acts.add(new StationTable.RowAction("发至广场", false, () -> dialogs.publishPool(p)));
                                acts.add(new StationTable.RowAction("拒收", false, () -> dialogs.requestReturn(p)));
                            }
                        }
                    } else if (del != null && actor.id().equals(del.ownerId())) {
                        if (del.isDelivered()) {
                            acts.add(new StationTable.RowAction("看图签收", true, () -> dialogs.confirmReceipt(p)));
                            acts.add(new StationTable.RowAction("异常", false, () -> dialogs.reportDispute(p)));
                        } else if (del.isPicked()) {
                            acts.add(new StationTable.RowAction("确认收货", true, () -> dialogs.confirmReceipt(p)));
                            acts.add(new StationTable.RowAction("改地点", false, () -> dialogs.editDelegationInstruction(p)));
                            acts.add(new StationTable.RowAction("催交接", false, () -> dialogs.remindHandover(p)));
                            acts.add(new StationTable.RowAction("异常", false, () -> dialogs.reportDispute(p)));
                        }
                    }
                } else if (page == Page.DELEGATED) {
                    if (p.waiting()) {
                        if (del != null && del.isPendingAccept()) {
                            acts.add(new StationTable.RowAction("接受委托", true, () -> dialogs.acceptDelegation(p)));
                            acts.add(new StationTable.RowAction("退回", false, () -> dialogs.declineDelegation(p)));
                        } else {
                            acts.add(new StationTable.RowAction("凭证", true, () -> dialogs.pickupVoucher(p)));
                            acts.add(new StationTable.RowAction("退回", false, () -> dialogs.declineDelegation(p)));
                        }
                    } else if (del != null && actor.id().equals(del.delegateId())) {
                        if (del.isPicked()) {
                            acts.add(new StationTable.RowAction("拍照交付", true, () -> dialogs.deliverDelegation(p)));
                        } else if (del.isDelivered()) {
                            acts.add(new StationTable.RowAction("重传凭证", false, () -> dialogs.deliverDelegation(p)));
                            acts.add(new StationTable.RowAction("催确认", false, () -> dialogs.remindHandover(p)));
                        }
                    }
                }
            } else {
                if (p.waiting()) {
                    if (oc != null && oc.isDamageHold()) {
                        acts.add(new StationTable.RowAction("异常处置", true, () -> dialogs.resolveException(p)));
                        acts.add(new StationTable.RowAction("换位", false, () -> dialogs.relocate(p)));
                    } else if (oc != null && oc.isReturnRequest()) {
                        acts.add(new StationTable.RowAction("核验退件", true, () -> dialogs.confirmReturn(p)));
                        acts.add(new StationTable.RowAction("核验出库", false, () -> dialogs.checkout(p)));
                    } else {
                        acts.add(new StationTable.RowAction("核验出库", true, () -> dialogs.checkout(p)));
                        if (warning) {
                            acts.add(new StationTable.RowAction("发短信", false, () -> dialogs.sendParcelSms(p, true)));
                            acts.add(new StationTable.RowAction("发邮件", false, () -> dialogs.sendParcelMail(p)));
                            long overH = p.overdue(data.now()) ? Duration.between(p.deadline(), data.now()).toHours() : -1;
                            if (admin() && overH >= StationService.STALE_CLEAR_MIN_OVERDUE_HOURS) {
                                acts.add(new StationTable.RowAction("清架", false, () -> dialogs.clearStale(p)));
                            }
                        } else {
                            acts.add(new StationTable.RowAction("发短信", false, () -> dialogs.sendParcelSms(p, false)));
                            acts.add(new StationTable.RowAction("换位", false, () -> dialogs.relocate(p)));
                            acts.add(new StationTable.RowAction("破损", false, () -> dialogs.reportException(p)));
                        }
                    }
                } else if (admin() && del != null && del.isDisputed()) {
                    acts.add(new StationTable.RowAction("处理异常", true, () -> dialogs.resolveDispute(p)));
                }
            }
            acts.add(new StationTable.RowAction("详情", false, () -> dialogs.parcel(p)));
            return acts;
        });
        t.details(dialogs::parcel);
        if (!student()) {
            if (warning) {
                t.addAction("批量发短信", "notice", true, false, () -> {
                    List<Parcel> warnList = data.parcels().stream()
                            .filter(p -> {
                                String st = p.statusLabel(data.now());
                                return "已超时".equals(st) || "即将超时".equals(st);
                            }).toList();
                    dialogs.batchSendOverdueSms(warnList);
                });
                t.addAction("批量发邮件", "notice", false, false, () -> {
                    List<Parcel> warnList = data.parcels().stream()
                            .filter(p -> {
                                String st = p.statusLabel(data.now());
                                return "已超时".equals(st) || "即将超时".equals(st);
                            }).toList();
                    dialogs.batchSendOverdueEmail(warnList);
                });
                t.addAction("全量扫描发信", "notice", false, false, dialogs::triggerExpiryBatch);
                if (admin()) t.addAction("QQ邮箱配置", "edit", false, false, dialogs::mailConfig);
                t.addAction("邮件记录", null, false, false, dialogs::emailLog);
                t.addAction("导出 CSV", "export", false, false, () -> exportCsv(t, "超时预警"));
            } else {
                t.addAction("扫码/合单核销", null, false, false, dialogs::quickCheckout);
                t.addAction("新件入库上架", "plus", true, false, dialogs::receive);
                t.addAction("批量入库", "plus", false, false, dialogs::batchReceive);
                t.addAction("打印贴纸", null, false, false, () -> {
                    List<Parcel> waitingList = data.parcels().stream().filter(Parcel::waiting).limit(20).toList();
                    if (waitingList.isEmpty()) warn("当前没有可打印贴纸的在库包裹。");
                    else dialogs.shelfLabels(waitingList, "当前在库包裹货架二维码贴纸（前 " + waitingList.size() + " 件）");
                });
                t.addAction("导出 CSV", "export", false, false, () -> exportCsv(t, "包裹台账"));
            }
        } else if (page == Page.PARCEL) {
            t.addAction("信用画像", null, false, false, () -> dialogs.creditDetail(actor.id()));
            t.addAction("个人资料/邮箱", "notice", false, false, dialogs::profile);
        }
        table = t;
        stack.add(t, BorderLayout.CENTER);
        if (warning) {
            MailConfig mc = service.getMailConfig();
            ExpiryReminderEngine.EngineStatus es = service.reminderEngineStatus();
            long sentTotal = data.reminders().stream().filter(r -> "SENT".equals(r.status())).count();
            String statusText = admin()
                    ? ("到期提醒通道：" + mc.maskedSummary()
                            + " · 提前 " + mc.leadHours() + " 小时预警 · 累计已送达 " + sentTotal + " 封"
                            + " · 投递线程 " + es.dispatcherState() + "（队列 " + es.queuedNow() + "/" + es.capacity() + "）")
                    : ("到期提醒：提前 " + mc.leadHours() + " 小时自动预警 · 累计已送达 " + sentTotal + " 封（通道配置由管理员统一维护）");
            JLabel foot = text(statusText, 12.2f, true, INK);
            foot.setBorder(gap(2, 2, 0, 2));
            stack.add(foot, BorderLayout.SOUTH);
        } else if (student() && page == Page.PARCEL) {
            User self = data.users().stream().filter(u -> u.id().equals(actor.id())).findFirst().orElse(actor);
            String phonePart = self.phone().isEmpty()
                    ? " · 未登记短信手机号"
                    : " · 绑定手机号：" + self.phone();
            String mailTip = self.email().isEmpty()
                    ? "尚未绑定提醒邮箱：点击右上角「资料」绑定提醒邮箱" + phonePart
                    : "已绑定提醒邮箱：" + self.email() + phonePart;
            JLabel foot = text(mailTip, 12.2f, true, self.email().isEmpty() ? ALERT_RED : FOREST);
            foot.setBorder(gap(2, 2, 0, 2));
            stack.add(foot, BorderLayout.SOUTH);
        }
        return stack;
    }

    /** 校内公开代取广场页（隐私最小化：公开待抢阶段隐藏发单学号、运单号与门牌；抢单成功自动转入两阶段代取任务）。 */
    private JPanel poolPage() {
        JPanel stack = panel(new BorderLayout(0, 8));
        StationTable<PoolOrder> t = new StationTable<>(
                "搜宿舍片区、货区、类型或酬劳",
                new String[]{"单号", "宿舍片区", "货区 / 类型", "交付方式", "顺路酬谢", "发单人信用", "状态", "发布时间", "操作"},
                new int[]{56, 106, 118, 140, 148, 106, 96, 106, 174},
                6,
                "全部挂单", "待抢单", "已被抢单接取", "发单人已撤单");
        for (PoolOrder po : data.poolOrders()) {
            String ownerDisp = po.mine() ? "本人发单（" + po.ownerCreditScore() + "分）"
                    : (!student() ? po.ownerName() + " · " + po.ownerCreditScore() + "分"
                    : "匿名同学 · " + po.ownerCreditScore() + "分");
            String extra = po.tracking() + " " + po.ownerId() + " " + po.ownerName() + " " + po.ownerNote() + " " + po.targetLocation();
            t.record(po, extra,
                    "#" + po.id(),
                    po.dormArea(),
                    (po.zoneHint().isEmpty() ? "" : po.zoneHint() + " · ") + po.kindName(),
                    po.deliveryModeLabel(),
                    po.rewardNote(),
                    ownerDisp,
                    po.statusLabel(),
                    date(po.createdAt()),
                    "");
        }
        t.filterRule((po, opt) -> opt.equals(po.statusLabel()));
        t.rowTint(po -> po.isOpen() ? ROW_WARN : WHITE);
        t.rowActions(8, po -> {
            List<StationTable.RowAction> acts = new ArrayList<>();
            if (po.isOpen()) {
                if (student() && !po.mine()) {
                    acts.add(new StationTable.RowAction("抢单接取", true, () -> dialogs.claimPool(po)));
                }
                if (po.mine() || !student()) {
                    acts.add(new StationTable.RowAction("撤回挂单", false, () -> dialogs.cancelPool(po)));
                }
            }
            acts.add(new StationTable.RowAction("详情", false, () -> dialogs.info(
                    "公开代取广场挂单 #" + po.id(),
                    "宿舍片区", po.dormArea(),
                    "货区 / 类型", (po.zoneHint().isEmpty() ? "—" : po.zoneHint()) + " · " + po.kindName(),
                    "交付方式", po.deliveryModeLabel(),
                    "顺路酬谢", po.rewardNote(),
                    "发单备注", po.ownerNote().isEmpty() ? "无" : po.ownerNote(),
                    "当前状态", po.statusLabel(),
                    "详细地点/运单", po.tracking().isEmpty() ? "（抢单成功后自动向胜出同学解锁）" : po.tracking() + " · " + po.targetLocation(),
                    "发布时间", date(po.createdAt()))));
            return acts;
        });
        if (student()) {
            t.addAction("我的信用流水", null, true, false, () -> dialogs.creditDetail(actor.id()));
        } else {
            t.addAction("学生信用榜单", null, true, false, () -> dialogs.creditDetail(null));
        }
        table = t;
        stack.add(t, BorderLayout.CENTER);
        String footText = student()
                ? "当前您的代取信用分：" + creditOf(actor.id()).score() + " 分（" + creditOf(actor.id()).tier()
                + "）· 按时签收 +3 分、接单后反悔 -2 分；信用 ≥ 60 分即可参与公开广场并发抢单。"
                : "公开代取广场实时展示全校待抢挂单与发单信用；并发抢单由 station_lock 行锁防超卖，抢单后自动衔接拍照留证与 4 位交接码闭环。";
        JLabel foot = text(footText, 12.2f, true, INK);
        foot.setBorder(gap(2, 2, 0, 2));
        stack.add(foot, BorderLayout.SOUTH);
        return stack;
    }

    /** 学生在线寄件 / 站方出站物流全生命周期工作台（预约 → 开箱验视称重核价 → 余额/沙箱/柜台收款出单 → 快递员揽收）。 */
    private JPanel outboundPage() {
        JPanel stack = panel(new BorderLayout(0, 8));
        StationTable<OutboundOrder> t = new StationTable<>(
                "搜寄件单号、运单号、收件人或省份",
                new String[]{"寄件单号", student() ? "出站运单号" : "寄件学生", "快递", "收件人 / 目的省", "物品 / 重量", "核定运费", "支付渠道", "状态", "快捷操作"},
                new int[]{116, 86, 66, 128, 122, 74, 86, 98, 256},
                7,
                "全部状态", "待验视称重", "已核价·待支付", "已支付·待揽收", "快递员已揽收", "已取消");
        for (OutboundOrder o : data.outbounds()) {
            String weightText = o.actualWeightGrams() > 0
                    ? String.format(Locale.ROOT, "%.2fkg(实称)", o.actualWeightGrams() / 1000.0)
                    : String.format(Locale.ROOT, "%.2fkg(预估)", o.estWeightGrams() / 1000.0);
            String extra = o.trackingNo() + " " + who(o.studentId()) + " " + o.recipientPhone()
                    + " " + o.destAddress() + " " + o.studentNote() + " " + o.courierNote();
            t.record(o, extra,
                    o.orderNo(),
                    student() ? (o.trackingNo().isEmpty() ? "支付后签发" : o.trackingNo()) : name(o.studentId()),
                    o.carrier(),
                    o.recipientName() + " · " + o.destProvince(),
                    o.itemCategory() + " · " + weightText,
                    yuan(o.feeCents()),
                    o.payChannelLabel(),
                    o.statusLabel(),
                    "");
        }
        t.filterRule((o, opt) -> opt.equals(o.statusLabel()));
        t.rowTint(o -> o.isWeighed() ? ROW_WARN : o.isCreated() ? WHITE : o.isPaid() ? ICE : WHITE);
        t.rowActions(8, o -> {
            List<StationTable.RowAction> acts = new ArrayList<>();
            if (student()) {
                if (o.isWeighed()) {
                    acts.add(new StationTable.RowAction("立即支付", true, () -> dialogs.payOutbound(o)));
                    acts.add(new StationTable.RowAction("取消", false, () -> dialogs.cancelOutbound(o)));
                } else if (o.isCreated()) {
                    acts.add(new StationTable.RowAction("取消预约", false, () -> dialogs.cancelOutbound(o)));
                } else if (o.isPaid()) {
                    acts.add(new StationTable.RowAction("打印面单", true, () -> dialogs.outboundWaybill(o)));
                    acts.add(new StationTable.RowAction("取消退款", false, () -> dialogs.cancelOutbound(o)));
                } else if (o.isShipped()) {
                    acts.add(new StationTable.RowAction("打印面单", true, () -> dialogs.outboundWaybill(o)));
                }
            } else {
                if (o.isCreated()) {
                    acts.add(new StationTable.RowAction("验视核价", true, () -> dialogs.weighOutbound(o)));
                    acts.add(new StationTable.RowAction("取消", false, () -> dialogs.cancelOutbound(o)));
                } else if (o.isWeighed()) {
                    acts.add(new StationTable.RowAction("柜台收款", true, () -> dialogs.payOutbound(o)));
                    acts.add(new StationTable.RowAction("重称", false, () -> dialogs.weighOutbound(o)));
                    acts.add(new StationTable.RowAction("取消", false, () -> dialogs.cancelOutbound(o)));
                } else if (o.isPaid()) {
                    acts.add(new StationTable.RowAction("快递揽收", true, () -> dialogs.dispatchOutbound(o)));
                    acts.add(new StationTable.RowAction("面单", false, () -> dialogs.outboundWaybill(o)));
                    if (admin()) acts.add(new StationTable.RowAction("取消退款", false, () -> dialogs.cancelOutbound(o)));
                } else if (o.isShipped()) {
                    acts.add(new StationTable.RowAction("打印面单", false, () -> dialogs.outboundWaybill(o)));
                }
            }
            acts.add(new StationTable.RowAction("详情", false, () -> dialogs.outboundDetail(o)));
            return acts;
        });
        t.details(dialogs::outboundDetail);
        if (student()) {
            t.addAction("在线下单寄件", "plus", true, false, dialogs::createOutbound);
            t.addAction("运费试算", null, false, false, dialogs::estimateShipping);
            t.addAction("钱包充值", null, false, false, dialogs::rechargeWallet);
        } else {
            t.addAction("运费试算", null, false, false, dialogs::estimateShipping);
            t.addAction("导出 CSV", "export", false, false, () -> exportCsv(t, "出站寄件台账"));
        }
        table = t;
        stack.add(t, BorderLayout.CENTER);
        JLabel foot = text("运费计价规则（ShippingFeePolicy）：" + service.describeShippingFee()
                + " · 须开箱验视违禁品后核价，取消已付未揽收寄件自动原路退回校园余额。", 12.2f, true, INK);
        foot.setBorder(gap(2, 2, 0, 2));
        stack.add(foot, BorderLayout.SOUTH);
        return stack;
    }

    /** 校园余额钱包与多渠道收银对账中心（余额充值、支付宝官方沙箱预下单/查单、柜台审核入账与资金流水）。 */
    private JPanel walletPage() {
        JPanel stack = panel(new BorderLayout(0, 8));
        StationTable<PaymentOrder> t = new StationTable<>(
                "搜支付单号、学生、渠道或说明",
                new String[]{"支付单号", "学生", "业务类型", "金额", "支付渠道", "状态", "摘要说明", "创建时间", "操作"},
                new int[]{126, 84, 80, 72, 102, 98, 214, 106, 198},
                5,
                "全部状态", "待支付/待确认", "已支付入账", "已取消", "已原路退款");
        long paidSum = 0L;
        int paidCnt = 0;
        for (PaymentOrder po : data.payments()) {
            if (po.isPaid()) { paidSum += po.amountCents(); paidCnt++; }
            String extra = who(po.studentId()) + " " + po.gatewayTradeNo() + " " + po.note() + " " + po.qrCode();
            t.record(po, extra,
                    po.outTradeNo(),
                    name(po.studentId()),
                    po.bizTypeLabel(),
                    yuan(po.amountCents()),
                    po.channelLabel(),
                    po.statusLabel(),
                    po.subject(),
                    date(po.createdAt()),
                    "");
        }
        t.filterRule((po, opt) -> opt.equals(po.statusLabel()));
        t.rowTint(po -> po.isPending() ? ROW_WARN : WHITE);
        t.rowActions(8, po -> {
            List<StationTable.RowAction> acts = new ArrayList<>();
            if (po.isPending()) {
                if (student()) {
                    acts.add(new StationTable.RowAction("付款码", true, () -> dialogs.showPaymentQr(po)));
                    if ("ALIPAY_SANDBOX".equals(po.channel())) {
                        acts.add(new StationTable.RowAction("查单", false, () -> dialogs.pollPayment(po)));
                    }
                    acts.add(new StationTable.RowAction("取消", false, () -> dialogs.cancelPayment(po)));
                } else {
                    acts.add(new StationTable.RowAction("核验收款", true, () -> dialogs.confirmPayment(po)));
                    if ("ALIPAY_SANDBOX".equals(po.channel()) && service.getAlipayConfig().isConfigured()) {
                        acts.add(new StationTable.RowAction("查单", false, () -> dialogs.pollPayment(po)));
                    }
                    acts.add(new StationTable.RowAction("取消", false, () -> dialogs.cancelPayment(po)));
                }
            }
            acts.add(new StationTable.RowAction("详情", false, () -> dialogs.info(
                    "支付单详情 · " + po.outTradeNo(),
                    "商户单号", po.outTradeNo(),
                    "学生账号", who(po.studentId()),
                    "业务类型", po.bizTypeLabel(),
                    "交易金额", yuan(po.amountCents()),
                    "支付渠道", po.channelLabel(),
                    "当前状态", po.statusLabel(),
                    "支付宝交易号", po.gatewayTradeNo().isEmpty() ? "—" : po.gatewayTradeNo(),
                    "摘要说明", po.subject(),
                    "备注", po.note().isEmpty() ? "—" : po.note(),
                    "创建 / 入账", date(po.createdAt()) + "  /  " + date(po.paidAt()))));
            return acts;
        });
        if (student()) {
            t.addAction("在线余额充值", "plus", true, false, dialogs::rechargeWallet);
            t.addAction("余额流水明细", null, false, false, () -> dialogs.walletLedger(actor.id()));
        } else {
            t.addAction("柜台余额充值", "plus", true, false, () -> dialogs.counterTopUp(null));
            t.addAction("余额流水总账", null, false, false, () -> dialogs.walletLedger(null));
            if (admin()) {
                t.addAction("个人收款码", "edit", false, false, dialogs::personalPayConfig);
                t.addAction("支付宝沙箱", "edit", false, false, dialogs::alipayConfig);
            }
            t.addAction("导出 CSV", "export", false, false, () -> exportCsv(t, "钱包收银对账单"));
        }
        table = t;
        stack.add(t, BorderLayout.CENTER);
        String footText = student()
                ? "当前校园钱包可用余额：" + yuan(walletCentsOf(actor.id()))
                + " · 支付宝沙箱通道：" + (service.getAlipayConfig().isConfigured() ? "已对接官方沙箱当面付" : "柜台审核降级模式")
                + " · 余额可用于超期费扣款与在线寄件秒付。"
                : "已确认入账 " + paidCnt + " 笔（合计 " + yuan(paidSum) + "） · 支付宝通道：" + service.getAlipayConfig().maskedSummary();
        JLabel foot = text(footText, 12.2f, true, INK);
        foot.setBorder(gap(2, 2, 0, 2));
        stack.add(foot, BorderLayout.SOUTH);
        return stack;
    }

    private static String state(boolean active) { return active ? "已启用" : "已停用"; }

    private <T> StationTable<T> master(StationTable<T> t, Consumer<T> view, Consumer<T> edit) {
        t.details(view);
        t.action("详情", null, false, () -> t.selected(view));
        if (admin()) {
            t.action("编辑", "edit", false, () -> t.selected(edit));
            t.addAction("新增", "plus", true, false, () -> edit.accept(null));
        }
        table = t; return t;
    }

    private StationTable<User> students() {
        if (admin()) {
            StationTable<User> t = new StationTable<>("搜学号/工号、姓名、手机号或邮箱",
                    new String[]{"账号/学号", "姓名", "角色", "联系电话", "提醒邮箱", "账号状态"},
                    new int[]{132, 118, 86, 138, 250, 102}, 5,
                    "全部账号", "学生", "站员", "已启用", "已停用");
            for (User u : data.users()) {
                if ("STUDENT".equals(u.role()) || "STAFF".equals(u.role())) {
                    t.record(u, state(u.active()), u.id(), u.name(), u.roleLabel(),
                            u.phone().isEmpty() ? "—" : u.phone(),
                            u.email().isEmpty() ? "—" : u.email(), state(u.active()));
                }
            }
            t.filterRule((u, opt) -> "学生".equals(opt) ? u.isStudent()
                    : "站员".equals(opt) ? u.isStaff()
                    : "已启用".equals(opt) ? u.active()
                    : "已停用".equals(opt) ? !u.active() : true);
            Consumer<User> view = u -> dialogs.info("账号详情", "账号", u.id(), "姓名", u.name(),
                    "角色", u.roleLabel(), "手机", u.phone(), "提醒邮箱", u.email(),
                    "校园余额", u.isStudent() ? yuan(u.walletCents()) : "—", "状态", state(u.active()));
            Consumer<User> edit = u -> {
                if (u.isStaff()) dialogs.staffAccount(u);
                else dialogs.student(u);
            };
            t.details(view);
            t.action("详情", null, false, () -> t.selected(view));
            t.action("编辑", "edit", false, () -> t.selected(edit));
            t.action("调信用", null, false, () -> t.selected(u -> {
                if (u.isStudent()) dialogs.adjustCredit(u);
                else warn("仅支持对学生账号调整代取信用分。");
            }));
            t.action("充值", null, false, () -> t.selected(u -> {
                if (u.isStudent()) dialogs.counterTopUp(u);
                else warn("仅支持为学生账号充值校园钱包。");
            }));
            t.addAction("新增学生", "plus", true, false, () -> dialogs.student(null));
            t.addAction("新增站员", "plus", false, false, () -> dialogs.staffAccount(null));
            t.addAction("导出 CSV", "export", false, false, () -> exportCsv(t, "账号管理"));
            table = t;
            return t;
        }
        StationTable<User> t = new StationTable<>("搜学号、姓名、手机号或邮箱",
                new String[]{"学号", "学生姓名", "联系电话", "提醒邮箱", "账号状态"},
                new int[]{145, 130, 155, 285, 120}, 4, "全部状态", "已启用", "已停用");
        for (User u : data.users()) if ("STUDENT".equals(u.role()))
            t.record(u, "", u.id(), u.name(), u.phone().isEmpty() ? "—" : u.phone(),
                    u.email().isEmpty() ? "—" : u.email(), state(u.active()));
        return master(t, u -> dialogs.info("学生信息", "学号", u.id(), "姓名", u.name(),
                "手机", u.phone(), "提醒邮箱", u.email(), "状态", state(u.active())), dialogs::student);
    }

    private StationTable<Slot> slots() {
        StationTable<Slot> t = new StationTable<>("搜货位、分区、类型或运单",
                new String[]{"货位编号", "分区", "适用类型", "状态", "当前运单号"},
                new int[]{160, 165, 165, 130, 230}, 3, "全部状态", "空闲", "使用中", "已停用");
        for (Slot s : data.slots()) {
            Parcel parcel = occupied.get(s.id());
            t.record(s, s.kindId(), s.id(), s.zone(), kind(s.kindId()),
                    !s.active() ? "已停用" : parcel == null ? "空闲" : "使用中",
                    parcel == null ? "—" : parcel.tracking());
        }
        master(t, s -> dialogs.info("货位详情", "货位编号", s.id(), "分区", s.zone(), "适用类型", kind(s.kindId()),
                "状态", state(s.active()), "运单", occupied.containsKey(s.id()) ? occupied.get(s.id()).tracking() : "—"), dialogs::slot);
        if (admin()) t.addAction("批量增位", "plus", false, false, dialogs::batchSlots);
        t.addAction("导出 CSV", "export", false, false, () -> exportCsv(t, "货架管理"));
        return t;
    }

    private StationTable<Kind> kinds() {
        StationTable<Kind> t = new StationTable<>("搜类型编号、名称或单价",
                new String[]{"类型编号", "类型名称", "免费时长", "超期单价", "状态"},
                new int[]{170, 185, 180, 180, 130}, 4, "全部状态", "已启用", "已停用");
        for (Kind k : data.kinds()) t.record(k, "", k.id(), k.name(), k.freeHours() + " 小时", yuan(k.dailyCents()) + " / 天", state(k.active()));
        return master(t, k -> dialogs.info("收费标准", "类型编号", k.id(), "类型名称", k.name(), "免费时长", k.freeHours() + " 小时",
                "超期单价", yuan(k.dailyCents()) + " / 天", "计费规则", "超时每满或不足 24 小时均计 1 天。", "状态", state(k.active())), dialogs::kind);
    }

    private JPanel notices() {
        JPanel stack = panel(new BorderLayout(0, 8));
        StationTable<Notice> t = new StationTable<>("搜通知内容、收件人或日期",
                new String[]{"发送时间", "收件人", "通知内容"},
                new int[]{187, 160, 560}, -1);
        for (Notice n : data.notices()) t.record(n, "", date(n.created()), who(n.studentId()), n.body());
        t.details(n -> dialogs.info("站内通知", "时间", date(n.created()), "收件人", who(n.studentId()), "内容", n.body()));
        t.action("查看通知", "notice", false, () -> t.selected(n -> dialogs.info("站内通知", "时间", date(n.created()), "收件人", who(n.studentId()), "内容", n.body())));
        if (student()) {
            t.addAction("短信发送记录 (" + data.smsLogs().size() + ")", "notice", false, false, dialogs::smsLog);
        } else {
            t.addAction(admin() ? "发布通知" : "发定向通知", "plus", true, false, dialogs::publishNotice);
            if (admin()) t.addAction("发手机短信", "notice", false, false, () -> dialogs.sendCustomSms(null));
            t.addAction("短信发送记录 (" + data.smsLogs().size() + ")", null, false, false, dialogs::smsLog);
            if (admin()) t.addAction("短信网关配置", "edit", false, false, dialogs::smsConfig);
        }
        table = t;
        stack.add(t, BorderLayout.CENTER);
        SmsConfig sc = service.getSmsConfig();
        long realSent = data.smsLogs().stream().filter(r -> "SENT".equals(r.status())).count();
        long skipCnt = data.smsLogs().stream().filter(r -> "SKIPPED".equals(r.status())).count();
        long failCnt = data.smsLogs().stream().filter(r -> "FAILED".equals(r.status())).count();
        String smsFoot = student()
                ? "收件人手机短信通道：" + sc.effectiveProviderLabel() + " · 您当前共有 " + data.smsLogs().size()
                + " 条短信发送记录（可点击上方「短信发送记录」查看历史回执）。"
                : (admin() ? ("多通道手机短信网关：" + sc.maskedSummary()) : ("当前手机短信通道：" + sc.effectiveProviderLabel()))
                + " · 累计记录 " + data.smsLogs().size()
                + " 条（已送达 " + realSent + " / 已跳过 " + skipCnt + " / 失败 " + failCnt + "）。";
        JLabel foot = text(smsFoot, 12.2f, true, INK);
        foot.setBorder(gap(2, 2, 0, 2));
        stack.add(foot, BorderLayout.SOUTH);
        return stack;
    }

    private StationTable<Event> events() {
        StationTable<Event> t = new StationTable<>("搜操作人、操作类型或内容",
                new String[]{"操作时间", "操作人", "操作类型", "详细内容"},
                new int[]{183, 158, 120, 450}, -1);
        for (Event e : data.events()) t.record(e, "", date(e.created()), who(e.actorId()), e.action(), e.detail());
        t.details(e -> dialogs.info("操作详情", "操作时间", date(e.created()), "操作人", who(e.actorId()), "操作", e.action(), "内容", e.detail()));
        t.addAction("导出 CSV", "export", false, false, () -> exportCsv(t, "操作日志"));
        table = t; return t;
    }

    private void exportCsv(StationTable<?> target, String prefix) {
        JFileChooser chooser = new JFileChooser();
        chooser.setDialogTitle("导出 " + prefix + "（UTF-8 CSV）");
        String stamp = data.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmm"));
        chooser.setSelectedFile(new java.io.File(prefix + "-" + stamp + ".csv"));
        if (chooser.showSaveDialog(this) != JFileChooser.APPROVE_OPTION) return;
        java.nio.file.Path file = chooser.getSelectedFile().toPath();
        if (!file.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".csv"))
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
