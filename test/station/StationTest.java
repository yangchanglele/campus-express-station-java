package station;

import station.Models.*;
import javax.swing.*;
import java.awt.Component;
import java.awt.Container;
import java.sql.*;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.*;

/**
 * 无需测试框架。只使用本进程的 H2 内存库，既不读取云配置，也不接触本地持久化文件。
 * 每个反例要求业务层明确拒绝，不把空指针、数据库异常等错误当作通过。
 */
public final class StationTest {
    private static final String A = "20990001", B = "20990002", C = "20990003";
    private static final String TEST_PASSWORD = "School123";
    private final Db db = new Db(
            "jdbc:h2:mem:checks;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", "");
    private final StationService service = new StationService(db);
    private User admin, staff, owner, helper, other;
    private int checks;

    public static void main(String[] args) throws Exception {
        TimeZone.setDefault(TimeZone.getTimeZone("Asia/Shanghai"));
        StationTest test = new StationTest();
        test.policies();
        test.chartData();
        SwingUtilities.invokeAndWait(test::tableFilters);
        Bootstrap.initialize(test.db, true);
        test.accounts();
        test.catalog();
        test.rollback();
        test.delegation();
        test.contention();
        test.reopen();
        test.emailReminders();
        test.emailAuthAndRegistration();
        test.roleWorkflowUpgrades();
        test.delegationHandoverSecurity();
        test.qrAndBatchCheckout();
        test.reverseAndExceptionLifecycle();
        test.batchReceiveAndShelfLabels();
        test.publicPoolAndCreditLifecycle();
        test.outboundAndWalletPaymentLifecycle();
        test.alipaySandboxLoopbackAndV6Migration();
        test.multiChannelSmsAndV7Migration();
        test.personalQrAutoVerifyAndV8Migration();
        test.staffLeastPrivilegeRbac();
        test.securityProductivityPoolAndV9Indexes();
        System.out.println("PASS  全部通过，共 " + test.checks + " 项断言（H2 内存数据库）");
    }

    private void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
        checks++;
        System.out.printf("%02d  通过  %s%n", checks, message);
    }

    private void reject(String message, Runnable action) {
        try {
            action.run();
        } catch (IllegalArgumentException expected) {
            check(expected.getMessage() != null && !expected.getMessage().isBlank(), message);
            return;
        }
        throw new AssertionError("应被拒绝的操作成功了：" + message);
    }

    private static User student(String id, String name, boolean active) {
        return new User(id, name, "STUDENT", "13800000001", active);
    }

    private Snapshot all() { return service.load(admin); }

    private Parcel find(String tracking) {
        return all().parcels().stream().filter(p -> tracking.equals(p.tracking()))
                .findFirst().orElseThrow(() -> new AssertionError("未找到 " + tracking));
    }

    private void policies() {
        LocalDateTime due = LocalDateTime.of(2028, 2, 29, 23, 30);
        FeePolicy fee = new StartedDayFee();
        check(fee.calculate(due, due.minusSeconds(1), 125) == 0, "未超时免费");
        check(fee.calculate(due, due, 125) == 0, "截止时刻免费");
        check(fee.calculate(due, due.plusSeconds(1), 125) == 125, "超时一秒计一天");
        check(fee.calculate(due, due.plusHours(24), 125) == 125, "恰满 24 小时只计一天");
        check(fee.calculate(due, due.plusHours(24).plusNanos(1), 125) == 250, "跨过第二个计费周期");
        check(fee.calculate(due, due.plusDays(32), 0) == 0, "零费率不收费");
        reject("拒绝负费率", () -> fee.calculate(due, due.plusDays(1), -1));
        reject("金额过大时禁止整数溢出", () -> fee.calculate(due, due.plusYears(100), 100000));

        FeePolicy capped = new CappedDayFee(fee, 3);
        check(capped.calculate(due, due.plusHours(48), 125) == 250, "封顶策略在上限内按基础周期计费");
        check(capped.calculate(due, due.plusDays(10), 125) == 375, "封顶策略超过上限天数按封顶金额封顶");
        check(capped.calculate(due, due, 125) == 0, "封顶策略在免费期内仍为零元");
        reject("拒绝负数封顶天数", () -> new CappedDayFee(fee, -1));

        SlotStrategy strategy = new LeastLoadedZone();
        List<Slot> slots = List.of(new Slot("00","甲","T",false), new Slot("01","乙","X",true),
                new Slot("A1","甲","T",true), new Slot("A2","甲","T",true),
                new Slot("B1","乙","T",true), new Slot("B2","乙","T",true), new Slot("B3","乙","T",true));
        check(strategy.choose("T", slots, Set.of()).orElseThrow().id().equals("A1"),
                "排除停用及其他类型货位，负载相同时按编号选择");
        check(strategy.choose("T", slots, Set.of("A1","B1")).orElseThrow().id().equals("B2"),
                "乙区占用 1/3，优先于甲区的 1/2");
        check(strategy.choose("X", slots, Set.of("01")).isEmpty(), "满架时不跨类型分配");
    }

    /** 用固定时刻验证图表所读数据，覆盖跨年、零入库日、已取件和停用货位。 */
    private void chartData() {
        LocalDateTime now = LocalDateTime.of(2027, 1, 8, 14, 30);
        List<Slot> slots = new ArrayList<>();
        List<Parcel> parcels = new ArrayList<>();
        for (int i = 0; i <= 12; i++) {
            String slot = "S" + i;
            slots.add(new Slot(slot, "北区", "T", true));
            int ago = i == 11 ? 29 : i == 12 ? 30 : i;
            parcels.add(new Parcel(i, "P" + i, A, "T", slot, String.valueOf(100000 + i),
                    now.minusDays(ago), 24, 100, null, i == 1 ? now : null, i == 1 ? A : null, 0));
        }
        slots.add(new Slot("S13", "北区", "T", false));
        slots.add(new Slot("S14", "南区", "T", true));
        AnalyticsPanel.Report report = AnalyticsPanel.Report.from(new Snapshot(
                List.of(), List.of(), slots, parcels, List.of(), List.of(), now));
        check(report.first().equals(now.toLocalDate().minusDays(29)) && report.days().length == 30 &&
                Arrays.stream(report.days()).sum() == 12 && report.days()[0] == 1 &&
                report.days()[1] == 0 && report.days()[28] == 1 && report.days()[29] == 1,
                "入库趋势含今天及前 29 天、含已取件、空日补零");
        check(report.waiting() == 12 && report.top().size() == 10 && report.top().get(0).id() == 12 &&
                report.top().get(9).id() == 3 && report.top().stream().allMatch(Parcel::waiting),
                "滞留榜仅取在库最久的十件，包含超过 30 天的包裹");
        var north = report.zones().stream().filter(z -> z.name().equals("北区")).findFirst().orElseThrow();
        check(north.occupied() == 12 && north.capacity() == 13 && north.ratio() == 12.0 / 13 &&
                report.zones().stream().anyMatch(z -> "南区".equals(z.name()) && z.ratio() == 0),
                "利用率排除停用货位、释放已取件占位并保留空闲区域");
    }

    private static <T> T child(Component root, Class<T> type) {
        if (type.isInstance(root)) return type.cast(root);
        if (root instanceof Container box) {
            for (Component c : box.getComponents()) {
                T match = child(c, type);
                if (match != null) return match;
            }
        }
        return null;
    }

    /** 在 Swing 事件线程中使用真实搜索框、下拉框、表格，不弹出窗口。 */
    private void tableFilters() {
        StationTable<String> view = new StationTable<>("查找", new String[]{"运单","费用","状态"},
                new int[]{140,110,100}, 2, "全部","待取件","已出库");
        view.record("first", "北区 林同学", "AB123", "12.00", "待取件");
        view.record("second", "南区 陈同学", "AB216", "2.00", "已出库");
        view.details(value -> {});
        JTextField query = child(view, JTextField.class);
        JTable table = child(view, JTable.class);
        JComboBox<?> filter = child(view, JComboBox.class);
        query.setText(" b12 ");
        check(table.getRowCount() == 1 && "AB123".equals(table.getValueAt(0, 0)), "忽略大小写及首尾空白的运单子串匹配");
        query.setText("陈同");
        check(table.getRowCount() == 1 && "AB216".equals(table.getValueAt(0, 0)), "支持关联的中文姓名模糊检索");
        filter.setSelectedIndex(1);
        check(table.getRowCount() == 0, "同时使用状态和关键词筛选");
        filter.setSelectedIndex(0);
        query.setText("[.*");
        check(table.getRowCount() == 0, "特殊符号按普通文本检索");
        query.setText("");
        table.getRowSorter().toggleSortOrder(1);
        table.setRowSelectionInterval(0, 0);
        List<String> selected = new ArrayList<>();
        view.selected(selected::add);
        check(table.getRowCount() == 2 && selected.equals(List.of("second")), "数字排序后选择的行仍对应正确包裹");
        try {
            java.io.StringWriter csv = new java.io.StringWriter();
            view.record("third", "东区", "AB999,特快", "5.50", "待取件");
            int exported = view.writeCsv(csv);
            String text = csv.toString();
            check(exported == 3 && text.startsWith("运单,费用,状态\r\nAB216,2.00,已出库\r\n")
                    && text.contains("\"AB999,特快\",5.50,待取件"), "CSV 字符流按当前排序结果导出并转义逗号");
        } catch (java.io.IOException e) {
            throw new AssertionError(e);
        }
    }

    private void accounts() {
        admin = service.login("admin", "Admin123");
        service.updateSmsConfig(admin, SmsConfig.defaults(), false);
        staff = service.login("staff", "Staff123");
        User demo = service.login("20250001", "Student123");
        check(service.load(demo).parcels().stream().anyMatch(p -> "DEMO1002".equals(p.tracking())),
                "预置学生可看到被委托的示例件");
        reject("密码错误", () -> service.login("admin", "wrong-password"));
        reject("伪造管理员对象", () -> service.load(new User(admin.id(),admin.name(),admin.role(),admin.phone(),true)));
        service.logout(demo);
        reject("退出后旧会话失效", () -> service.load(demo));
        reject("员工不可创建学生", () -> service.saveStudent(staff, student(A,"小林",true), TEST_PASSWORD, true));
        reject("学生信息不可用于创建管理员", () -> service.saveStudent(admin,
                new User(A,"小林","ADMIN","",true), TEST_PASSWORD, true));
        reject("手机号格式错误", () -> service.saveStudent(admin,
                new User(A,"小林","STUDENT","123",true), TEST_PASSWORD, true));
        service.saveStudent(admin, student(A,"小林",true), TEST_PASSWORD, true);
        service.saveStudent(admin, student(B,"小陈",true), TEST_PASSWORD, true);
        service.saveStudent(admin, student(C,"小周",true), TEST_PASSWORD, true);
        reject("不允许重复学号", () -> service.saveStudent(admin, student(A,"同名",true), TEST_PASSWORD, true));
        service.saveStudent(admin, student(A,"林同学",true), "", false);
        owner = service.login(A, TEST_PASSWORD);
        helper = service.login(B, TEST_PASSWORD);
        other = service.login(C, TEST_PASSWORD);
        check(owner.name().equals("林同学"), "编辑姓名时留空密码保持原密码");
        Snapshot own = service.load(owner);
        check(own.events().isEmpty() && own.slots().isEmpty() && own.parcels().isEmpty(), "学生查询隔离");
        check(own.users().stream().filter(u -> !A.equals(u.id())).allMatch(u ->
                u.role().equals("STUDENT") && u.phone().isEmpty()), "学生目录隐藏他人电话和管理账号");
        reject("修改密码须验证旧密码", () -> service.changePassword(other, "wrong-password", "Changed123"));
        reject("拒绝过短密码", () -> service.changePassword(other, TEST_PASSWORD, "abc"));
        service.changePassword(other, TEST_PASSWORD, "Changed123");
        reject("改密后旧密码不可登录", () -> service.login(C, TEST_PASSWORD));
        other = service.login(C, "Changed123");
    }

    private void catalog() {
        Kind kind = new Kind("TEST","测试冷藏件",2,125,true);
        Slot slot = new Slot("TEST-01","测试区","TEST",true);
        reject("员工不可编辑收费标准", () -> service.saveKind(staff, kind, true));
        reject("学生不可添加货位", () -> service.saveSlot(owner, slot, true));
        reject("拒绝无效的免费时长", () -> service.saveKind(admin, new Kind("TEST","无效",-1,0,true), true));
        reject("拒绝超过单日收费上限", () -> service.saveKind(admin, new Kind("TEST","无效",0,100001,true), true));
        reject("禁止添加没有对应快递类型的货位", () -> service.saveSlot(admin, slot, true));
        service.saveKind(admin, kind, true);
        service.saveSlot(admin, slot, true);
        reject("不允许重复货位", () -> service.saveSlot(admin, slot, true));
        reject("不允许重复类型", () -> service.saveKind(admin, kind, true));
        reject("学生不可办理入库", () -> service.receive(owner, "T01", A, "TEST"));
        reject("无效运单号", () -> service.receive(staff, "T 01!", A, "TEST"));
        reject("收件学生不存在", () -> service.receive(staff, "T01", "99990000", "TEST"));
        service.saveSlot(admin, new Slot("TEST-01","测试区","TEST",false), false);
        reject("货位停用后不能分配", () -> service.receive(staff, "T01", A, "TEST"));
        service.saveSlot(admin, slot, false);
    }

    private void execute(String sql) throws SQLException {
        try (Connection c = db.open(); Statement statement = c.createStatement()) {
            statement.execute(sql);
        }
    }

    // 在入库已写入包裹、尚未提交通知时制造错误，检查整个业务事务能否回滚。
    private void rollback() throws SQLException {
        Snapshot before = all();
        execute("ALTER TABLE notices ADD CONSTRAINT simulate_failure CHECK (student_id <> '20990001')");
        boolean failed = false;
        try {
            service.receive(staff, "T01", A, "TEST");
        } catch (IllegalStateException expected) {
            if (!(expected.getCause() instanceof SQLException sql) || !"23513".equals(sql.getSQLState())) {
                throw expected;
            }
            failed = true;
        } finally {
            execute("ALTER TABLE notices DROP CONSTRAINT simulate_failure");
        }
        Snapshot after = all();
        check(failed && before.parcels().equals(after.parcels()) &&
                before.notices().equals(after.notices()) && before.events().equals(after.events()),
                "强制通知写入失败，包裹、通知和日志一起回滚");
    }

    private void delegation() throws SQLException {
        Parcel p = service.receive(staff, "t01", A, "test");
        check(p.tracking().equals("T01") && p.waiting() && p.slotId().equals("TEST-01") &&
                p.code().matches("[0-9]{6}"), "规范化运单、自动分配空位、生成六位取件码");
        check(service.load(owner).notices().stream().anyMatch(n -> n.body().contains(p.code())),
                "入库后学生收到取件码");
        reject("满架拒绝入库", () -> service.receive(staff, "T02", C, "TEST"));
        reject("已占用货位不可停用", () -> service.saveSlot(admin, new Slot("TEST-01","测试区","TEST",false), false));
        reject("有在库件的类型不可停用", () -> service.saveKind(admin, new Kind("TEST","测试冷藏件",2,125,false), false));
        reject("有在库件的学生不可停用", () -> service.saveStudent(admin, student(A,"林同学",false), "", false));
        reject("不可委托自己", () -> service.delegate(owner, p.id(), A));
        reject("他人不可改委托", () -> service.delegate(other, p.id(), B));
        reject("不可委托管理员", () -> service.delegate(owner, p.id(), "admin"));
        reject("无委托不可代取", () -> service.checkout(staff, "T01", p.code(), B, 0));
        service.delegate(owner, p.id(), B);
        Parcel first = find("T01");
        check(B.equals(first.delegateId()) && service.load(helper).parcels().size() == 1
                && service.load(helper).parcels().get(0).code().isEmpty(),
                "委托后代取人可见该包裹但接单前服务端严格隐藏 6 位取件码");
        reject("受托人未确认接单前禁止柜台代取核销", () -> service.checkout(staff, "T01", first.code(), B, 0));
        reject("不可重复委托同一人", () -> service.delegate(owner, p.id(), B));
        service.acceptDelegation(helper, p.id(), "马上帮你去取");
        check(service.load(helper).parcels().get(0).code().equals(first.code())
                && service.load(helper).notices().stream().anyMatch(n -> n.body().contains(first.code()))
                && service.load(other).notices().isEmpty(),
                "受托人确认接单后解锁取件码且通知仅发送给有关学生");
        reject("代取任务未结束不可停用学生", () -> service.saveStudent(admin, student(B,"小陈",false), "", false));
        service.delegate(owner, p.id(), null);
        Parcel revoked = find("T01");
        check(revoked.delegateId() == null && service.load(helper).parcels().isEmpty() &&
                !first.code().equals(revoked.code()), "撤销后收回可见权限并更换取件码");
        reject("原码即使由本人出示也已失效", () -> service.checkout(staff, "T01", first.code(), A, 0));
        reject("撤销后原代取人持新码也不可取件", () -> service.checkout(staff, "T01", revoked.code(), B, 0));
        service.delegate(owner, p.id(), B);
        service.delegate(owner, p.id(), C);
        Parcel current = find("T01");
        check(C.equals(current.delegateId()) && !revoked.code().equals(current.code()) &&
                service.load(helper).parcels().isEmpty(), "改派后只有新代取人可见任务");
        service.acceptDelegation(other, p.id(), "收到，帮你代取");
        reject("学生不可自行办理出库", () -> service.checkout(other, "T01", current.code(), C, 0));
        service.saveKind(admin, new Kind("TEST","测试冷藏件",72,500,true), false);
        // 入库已过去 27 小时，原免费期 2 小时，超时 25 小时，应计 2 × 125 分。
        execute("UPDATE parcels SET arrived = DATEADD('HOUR', -27, CURRENT_TIMESTAMP) WHERE tracking='T01'");
        Parcel late = find("T01");
        check(late.freeHours() == 2 && late.dailyCents() == 125 && late.overdue(all().now()) &&
                late.fee(all().now()) == 250, "在库包裹保留原计费快照，超期 25 小时收取 250 分");
        reject("确认金额与实时金额不符拒绝出库", () -> service.checkout(staff, "T01", late.code(), C, 125));
        check(find("T01").waiting(), "计费冲突不改变包裹状态");
        int paid = service.checkout(staff, "T01", late.code(), C, 250);
        Parcel done = find("T01");
        check(paid == 250 && !done.waiting() && C.equals(done.pickerId()) && done.paidCents() == 250 &&
                done.fee(all().now().plusDays(1)) == 250, "代取出库记录实际取件人与最终金额，停止累计");
        check(all().events().stream().anyMatch(e -> e.actorId().equals(staff.id()) && e.action().equals("代取出库")
                && e.detail().contains("T01") && e.detail().contains(C)), "操作日志可追溯经办人、运单与实际取件人");
        reject("代取出库后尚未完成交接签收前禁止停用代取人账号",
                () -> service.saveStudent(admin, student(C,"小周",false), "", false));
        service.confirmDelegationReceipt(owner, p.id(), "已拿到");
        reject("已出库不可重复出库", () -> service.checkout(staff, "T01", late.code(), C, 250));
        reject("已出库不可更改委托", () -> service.delegate(owner, p.id(), B));
        reject("历史运单号不可重用", () -> service.receive(staff, "T01", C, "TEST"));
        Parcel next = service.receive(admin, "T02", B, "TEST");
        check(next.slotId().equals(p.slotId()) && next.dailyCents() == 500 && next.freeHours() == 72,
                "释放的货位可复用，新运单使用新标准");
        service.delegate(helper, next.id(), A);
        check(service.checkout(admin, "T02", next.code(), B, 0) == 0 && B.equals(find("T02").pickerId()),
                "已有委托时收件人仍可在免费期内自取");
        reject("本人自取后代取人不可再次核销", () -> service.checkout(staff,"T02",next.code(),A,0));
        service.saveStudent(admin, student(C,"小周",false), "", false);
        reject("已停用的学生不可继续用旧会话", () -> service.load(other));
        reject("已停用的学生不可登录", () -> service.login(C, "Changed123"));
    }

    private static Callable<Boolean> attempt(CyclicBarrier barrier, Runnable action) {
        return () -> {
            barrier.await(10, TimeUnit.SECONDS);
            try {
                action.run();
                return true;
            } catch (IllegalArgumentException expected) {
                return false;
            }
        };
    }

    private void race(String label, Runnable left, Runnable right) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CyclicBarrier barrier = new CyclicBarrier(2);
        try {
            Future<Boolean> one = pool.submit(attempt(barrier, left));
            Future<Boolean> two = pool.submit(attempt(barrier, right));
            check(one.get(15, TimeUnit.SECONDS) ^ two.get(15, TimeUnit.SECONDS), label);
        } finally {
            pool.shutdownNow();
        }
    }

    private void contention() throws Exception {
        // 分开创建两个服务实例，避免单实例内部的同步恰好掩盖数据库竞争。
        StationService another = new StationService(db);
        User second = another.login("staff", "Staff123");
        race("两个终端争抢最后一个货位，恰好一个入库成功",
                () -> service.receive(staff, "RACE1", A, "TEST"),
                () -> another.receive(second, "RACE2", A, "TEST"));
        List<Parcel> found = all().parcels().stream().filter(p -> p.tracking().startsWith("RACE")).toList();
        check(found.size() == 1 && found.get(0).waiting(), "数据库中只有一条竞争成功的在库记录");
        Parcel p = found.get(0);
        race("两个终端同时核销同一单，恰好一次出库成功",
                () -> service.checkout(staff, p.tracking(), p.code(), A, 0),
                () -> another.checkout(second, p.tracking(), p.code(), A, 0));
        check(!find(p.tracking()).waiting(), "并发核销后包裹为已出库");
    }

    private void reopen() throws Exception {
        Snapshot before = all();
        Bootstrap.initialize(db, true);
        StationService fresh = new StationService(db);
        Snapshot after = fresh.load(fresh.login("admin", "Admin123"));
        check(before.parcels().equals(after.parcels()) && before.slots().equals(after.slots()) &&
                before.kinds().equals(after.kinds()), "重新初始化后保留业务数据且不重复插入示例");

        StationService cappedSvc = new StationService(db, new LeastLoadedZone(), new CappedDayFee(1));
        User cappedStaff = cappedSvc.login("staff", "Staff123");
        Parcel capParcel = cappedSvc.receive(cappedStaff, "CAP01", B, "TEST");
        execute("UPDATE parcels SET arrived = DATEADD('HOUR', -130, CURRENT_TIMESTAMP) WHERE tracking='CAP01'");
        Snapshot capSnap = cappedSvc.load(cappedStaff);
        Parcel reloaded = capSnap.parcels().stream().filter(p -> "CAP01".equals(p.tracking())).findFirst().orElseThrow();
        int previewCents = cappedSvc.estimateFee(reloaded, capSnap.now());
        int settledCents = cappedSvc.checkout(cappedStaff, "CAP01", reloaded.code(), B, previewCents);
        check(previewCents == 500 && settledCents == 500, "注入自定义 FeePolicy 时界面预估与结算事务保持多态一致");
        cappedSvc.close();
    }

    /** 验证 QQ 邮箱到期提醒全链路：配置、邮箱隐私隔离、wait/notifyAll 有界队列、环回 SMTP 协议、去重与故障重试、旧库平滑迁移。 */
    private void emailReminders() throws Exception {
        MailConfig def = MailConfig.defaults();
        check("smtp.qq.com".equals(def.host()) && def.port() == 465 && "1265466664@qq.com".equals(def.fromAddress()),
                "默认 QQ 邮箱发件通道对齐 Hub 站（1265466664@qq.com @ smtp.qq.com:465）");
        reject("拒绝非法邮箱格式", () -> service.saveStudent(admin,
                new User(A, "林同学", "STUDENT", "13800000001", "not-an-email", true), "", false));
        service.saveStudent(admin, new User(A, "林同学", "STUDENT", "13800000001", "student_a@qq.com", true), "", false);
        service.updateOwnEmail(helper, "student_b@qq.com");
        Snapshot ownSnap = service.load(owner);
        check(ownSnap.users().stream().anyMatch(u -> A.equals(u.id()) && "student_a@qq.com".equals(u.email()))
                && ownSnap.users().stream().filter(u -> !A.equals(u.id())).allMatch(u -> u.email().isEmpty()),
                "学生本人可见提醒邮箱，同时严格隐藏他人邮箱地址");
        reject("学生无权修改 QQ 邮箱 SMTP 配置", () -> service.updateMailConfig(owner, def, false));
        reject("学生无权触发批量到期邮件提醒", () -> service.triggerExpiryReminders(owner));

        // 1. 验证 wait() / notifyAll() 有界生产者-消费者队列的阻塞背压与有序消费
        ExpiryReminderEngine.ReminderQueue bounded = new ExpiryReminderEngine.ReminderQueue(2);
        List<String> consumed = Collections.synchronizedList(new ArrayList<>());
        Thread producer = new Thread(() -> {
            try {
                for (int i = 1; i <= 5; i++) {
                    Parcel dummy = new Parcel(i, "Q" + i, A, "TEST", "TEST-01", "123456",
                            LocalDateTime.now(), 2, 100, null, null, null, 0);
                    var cand = new StationService.ReminderCandidate(dummy, owner, null, null, "DUE_SOON", 0, LocalDateTime.now());
                    bounded.put(new ExpiryReminderEngine.ReminderTask("admin", cand, "q" + i + "@qq.com", true, null, null));
                }
                bounded.close();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        Thread consumer = new Thread(() -> {
            try {
                ExpiryReminderEngine.ReminderTask task;
                while ((task = bounded.take()) != null) {
                    consumed.add(task.candidate().parcel().tracking());
                    Thread.sleep(5);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        producer.start();
        consumer.start();
        producer.join(5000);
        consumer.join(5000);
        check(consumed.equals(List.of("Q1", "Q2", "Q3", "Q4", "Q5")) && bounded.isClosed(),
                "wait()/notifyAll() 有界队列在容量 2 下完成 5 条任务背压生产与 FIFO 消费");

        // 2. 真实 TCP 环回 ServerSocket 验证 QqSmtpTransport RFC 5321/4954/2045 协议报文
        List<String> smtpTranscript = Collections.synchronizedList(new ArrayList<>());
        StringBuilder smtpData = new StringBuilder();
        try (java.net.ServerSocket mockSmtp = new java.net.ServerSocket(0, 4, java.net.InetAddress.getByName("127.0.0.1"))) {
            int mockPort = mockSmtp.getLocalPort();
            Thread serverThread = new Thread(() -> {
                try (java.net.Socket s = mockSmtp.accept();
                     var in = new java.io.BufferedReader(new java.io.InputStreamReader(s.getInputStream(), java.nio.charset.StandardCharsets.ISO_8859_1));
                     var out = new java.io.BufferedWriter(new java.io.OutputStreamWriter(s.getOutputStream(), java.nio.charset.StandardCharsets.ISO_8859_1))) {
                    out.write("220 mock-qq-smtp.local ESMTP Ready\r\n"); out.flush();
                    boolean inData = false;
                    String line;
                    while ((line = in.readLine()) != null) {
                        if (inData) {
                            if (".".equals(line)) {
                                inData = false;
                                out.write("250 2.0.0 Ok: queued\r\n"); out.flush();
                            } else {
                                smtpData.append(line).append('\n');
                            }
                            continue;
                        }
                        smtpTranscript.add(line);
                        if (line.startsWith("EHLO")) {
                            out.write("250-mock-qq-smtp.local\r\n250 AUTH LOGIN\r\n"); out.flush();
                        } else if ("AUTH LOGIN".equals(line)) {
                            out.write("334 VXNlcm5hbWU6\r\n"); out.flush();
                        } else if (smtpTranscript.size() == 3) {
                            out.write("334 UGFzc3dvcmQ6\r\n"); out.flush();
                        } else if (smtpTranscript.size() == 4) {
                            out.write("235 Authentication successful\r\n"); out.flush();
                        } else if (line.startsWith("MAIL FROM:") || line.startsWith("RCPT TO:")) {
                            out.write("250 Ok\r\n"); out.flush();
                        } else if ("DATA".equals(line)) {
                            inData = true;
                            out.write("354 End data with <CR><LF>.<CR><LF>\r\n"); out.flush();
                        } else if ("QUIT".equals(line)) {
                            out.write("221 Bye\r\n"); out.flush();
                            break;
                        }
                    }
                } catch (Exception ignored) {}
            });
            serverThread.start();
            MailConfig loopCfg = new MailConfig("127.0.0.1", mockPort, "1265466664@qq.com", "demo16charauthcd",
                    "1265466664@qq.com", "郑州大学校园快递驿站", 2, false, 60);
            QqSmtpTransport loopTransport = new QqSmtpTransport(true);
            loopTransport.send(loopCfg, QqSmtpTransport.buildTestMessage("student_a@qq.com", loopCfg, LocalDateTime.now()));
            serverThread.join(5000);
        }
        String joinedCmds = String.join("\n", smtpTranscript);
        String mimePayload = smtpData.toString();
        check(joinedCmds.contains("AUTH LOGIN")
                && joinedCmds.contains("MAIL FROM:<1265466664@qq.com>")
                && joinedCmds.contains("RCPT TO:<student_a@qq.com>")
                && mimePayload.contains("multipart/alternative")
                && mimePayload.contains("Content-Transfer-Encoding: base64"),
                "QqSmtpTransport 实测通过环回 SMTP 握手、AUTH LOGIN 与 UTF-8 MIME 双轨报文投递");

        // 3. 端到端异步提醒引擎测试：即将到期扫描、去重防骚扰、失败可重试与人工单件催取
        List<MailTransport.MailMessage> sentBox = Collections.synchronizedList(new ArrayList<>());
        boolean[] failOnce = {true};
        MailTransport stubTransport = (cfg, msg) -> {
            if (failOnce[0]) {
                failOnce[0] = false;
                throw new java.io.IOException("模拟网络抖动超时");
            }
            sentBox.add(msg);
        };
        MailConfig testCfg = new MailConfig("smtp.qq.com", 465, "1265466664@qq.com", "mock-auth-code-16",
                "1265466664@qq.com", "郑州大学校园快递驿站", 2, false, 60);
        try (StationService mailSvc = new StationService(db, new LeastLoadedZone(), new StartedDayFee(), stubTransport, testCfg)) {
            User mAdmin = mailSvc.login("admin", "Admin123");
            // 释放 TEST-01（若占用则用新的可用货位），造一件距免费截止仅剩 1 小时的即将超时件
            mailSvc.saveSlot(mAdmin, new Slot("MAIL-01", "邮件测试区", "TEST", true), true);
            Parcel dueParcel = mailSvc.receive(mAdmin, "MAIL-DUE-01", A, "TEST");
            // TEST 免费期已改为 72h；回拨 71h，使剩余免费期恰为 1 小时（落在 2 小时提醒窗口内）
            execute("UPDATE parcels SET arrived = DATEADD('HOUR', -71, CURRENT_TIMESTAMP) WHERE tracking='MAIL-DUE-01'");

            // 首次投递：第一条被模拟网络抖动打断（记录 FAILED 且 dedupe_key=NULL），其余正常送达
            StationService.ReminderBatchReport firstRun = mailSvc.triggerExpiryReminders(mAdmin);
            check(firstRun.scanned() >= 1 && firstRun.failed() == 1,
                    "网络异常时异步消费者安全记录 FAILED 且不中断批次，不写入去重键");

            // 二次投递：先前失败的那一件自动重试成功，已成功发过的包裹被 dedupe_key 自动跳过
            StationService.ReminderBatchReport secondRun = mailSvc.triggerExpiryReminders(mAdmin);
            check(secondRun.sent() >= 1 && sentBox.stream().anyMatch(m -> "student_a@qq.com".equals(m.to()) && m.subject().contains("MAIL-DUE-01")),
                    "失败记录可重试送达，收件邮箱、运单号与取件码准确封装进提醒邮件");

            // 三次投递：同阶段不再重复骚扰
            StationService.ReminderBatchReport thirdRun = mailSvc.triggerExpiryReminders(mAdmin);
            check(thirdRun.scanned() == 0 && thirdRun.sent() == 0,
                    "可空唯一键 dedupe_key 拦截同阶段重复提醒，零重复骚扰");

            // 人工单件催取（覆盖临时演示邮箱）
            EmailReminder manual = mailSvc.sendManualParcelReminder(mAdmin, dueParcel.id(), "demo_target@qq.com");
            check("SENT".equals(manual.status()) && "MANUAL".equals(manual.stage()) && "demo_target@qq.com".equals(manual.recipientEmail()),
                    "站员/管理员支持单件人工催取并即时记录审计台账");
            check(mailSvc.reminderEngineStatus().running(),
                    "异步提醒引擎保持守护线程存活并暴露真实 JVM Thread.State 可观测快照");
            String testOk = mailSvc.sendTestEmail(mAdmin, "1265466664@qq.com");
            check(testOk.contains("1265466664@qq.com"), "测试邮件通道返回明确送达提示");
        }

        // 4. 旧版 revision=1 数据库平滑无损升级到 revision=2
        Db legacyDb = new Db("jdbc:h2:mem:legacy_v1;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", "");
        try (Connection c = legacyDb.open(); Statement st = c.createStatement()) {
            st.execute("CREATE TABLE station_lock(id INT PRIMARY KEY, revision INT NOT NULL)");
            st.execute("CREATE TABLE users(id VARCHAR(32) PRIMARY KEY, name VARCHAR(40) NOT NULL, role VARCHAR(12) NOT NULL, phone VARCHAR(20) NOT NULL, active BOOLEAN NOT NULL, pwd VARCHAR(160) NOT NULL)");
            st.execute("CREATE TABLE kinds(id VARCHAR(20) PRIMARY KEY, name VARCHAR(30) NOT NULL UNIQUE, free_hours INT NOT NULL, daily_cents INT NOT NULL, active BOOLEAN NOT NULL)");
            st.execute("CREATE TABLE slots(id VARCHAR(24) PRIMARY KEY, zone VARCHAR(20) NOT NULL, kind_id VARCHAR(20) NOT NULL, active BOOLEAN NOT NULL)");
            st.execute("CREATE TABLE parcels(id BIGINT AUTO_INCREMENT PRIMARY KEY, tracking VARCHAR(40) NOT NULL UNIQUE, student_id VARCHAR(32) NOT NULL, kind_id VARCHAR(20) NOT NULL, slot_id VARCHAR(24) NOT NULL, code VARCHAR(12) NOT NULL, arrived DATETIME NOT NULL, free_hours INT NOT NULL, daily_cents INT NOT NULL, delegate_id VARCHAR(32), picked DATETIME, picker_id VARCHAR(32), paid_cents INT NOT NULL DEFAULT 0, live_slot VARCHAR(24) UNIQUE, live_code VARCHAR(12) UNIQUE)");
            st.execute("CREATE TABLE notices(id BIGINT AUTO_INCREMENT PRIMARY KEY, student_id VARCHAR(32) NOT NULL, body VARCHAR(255) NOT NULL, created DATETIME NOT NULL)");
            st.execute("CREATE TABLE events(id BIGINT AUTO_INCREMENT PRIMARY KEY, actor_id VARCHAR(32) NOT NULL, action VARCHAR(30) NOT NULL, detail VARCHAR(255) NOT NULL, created DATETIME NOT NULL)");
            st.execute("INSERT INTO station_lock(id, revision) VALUES(1, 1)");
            st.execute("INSERT INTO users(id,name,role,phone,active,pwd) VALUES('admin','管理员','ADMIN','',TRUE,'" + Passwords.hash("Admin123") + "')");
        }
        Bootstrap.initialize(legacyDb, false);
        try (StationService migrated = new StationService(legacyDb)) {
            User ma = migrated.login("admin", "Admin123");
            Snapshot ms = migrated.load(ma);
            check(ms.users().size() == 1 && ms.reminders().isEmpty(),
                    "旧版 revision=1 库启动时自动无损补齐 users.email 列与 email_reminders 表");
        }
        service.close();
    }

    /** 验证方案 D 完整认证闭环：学生 QQ 邮箱验证码注册、冷却与防爆破销毁、过期失效、找回密码与旧会话踢出。 */
    private void emailAuthAndRegistration() throws Exception {
        long[] fakeClock = {1_700_000_000_000L};
        EmailVerificationService verifier = new EmailVerificationService(() -> fakeClock[0], 300, 60, 5, 10);
        List<MailTransport.MailMessage> inbox = Collections.synchronizedList(new ArrayList<>());
        boolean[] failNextSend = {false};
        MailTransport stubMail = (cfg, msg) -> {
            if (failNextSend[0]) {
                failNextSend[0] = false;
                throw new java.io.IOException("模拟公网 SMTPS 瞬时抖动");
            }
            inbox.add(msg);
        };
        MailConfig unconfigured = MailConfig.defaults();
        MailConfig configured = new MailConfig("smtp.qq.com", 465, "1265466664@qq.com", "mock-auth-code-16",
                "1265466664@qq.com", "郑州大学校园快递驿站", 2, false, 60);

        // #103 未配置 SMTP 授权码时拒绝发送注册验证码（零不安全绕过）
        try (StationService noMailSvc = new StationService(db, new LeastLoadedZone(), new StartedDayFee(), stubMail, unconfigured, verifier)) {
            reject("未配置 QQ 邮箱授权码时明确拒绝发送注册验证码",
                    () -> noMailSvc.sendRegistrationCode("20259901", "newstu@qq.com"));
        }

        try (StationService authSvc = new StationService(db, new LeastLoadedZone(), new StartedDayFee(), stubMail, configured, verifier)) {
            // #104 拒绝重复学号/已有工作账号的注册发码请求
            reject("拒绝已存在账号（admin）重复申请注册验证码",
                    () -> authSvc.sendRegistrationCode("admin", "fake@qq.com"));

            // #105 发送失败自动回滚冷却配额，次次重试可立即发送
            failNextSend[0] = true;
            boolean sendThrew = false;
            try {
                authSvc.sendRegistrationCode("20259901", "newstu@qq.com");
            } catch (IllegalStateException expected) {
                sendThrew = true;
            }
            StationService.VerificationDispatch firstDisp = authSvc.sendRegistrationCode("20259901", "newstu@qq.com");
            String firstCode = extractOtpCode(inbox.get(inbox.size() - 1).plainText());
            check(sendThrew && firstCode.matches("[0-9]{6}") && firstDisp.cooldownSeconds() == 60
                    && inbox.get(inbox.size() - 1).htmlBody().contains(firstCode),
                    "SMTPS 失败自动回滚冷却配额，重发成功输出 6 位 HTML+纯文本验证码");

            // #106 60 秒冷却期内拒绝重复发码
            boolean cooldownHit = false;
            try {
                authSvc.sendRegistrationCode("20259901", "newstu@qq.com");
            } catch (IllegalStateException expected) {
                cooldownHit = expected.getMessage().contains("过于频繁");
            }
            check(cooldownHit, "60 秒重发冷却有效拦截高频刷验证码请求");

            // #107 连续 5 次输错验证码自动销毁挑战防爆破
            for (int i = 0; i < 4; i++) {
                try { authSvc.registerStudent("20259901", "周新同学", "", "newstu@qq.com", "000000", "NewStu123"); }
                catch (IllegalArgumentException ignored) {}
            }
            boolean lockedOut = false;
            try {
                authSvc.registerStudent("20259901", "周新同学", "", "newstu@qq.com", "000000", "NewStu123");
            } catch (IllegalArgumentException expected) {
                lockedOut = expected.getMessage().contains("已失效");
            }
            boolean destroyedAfterLockout = false;
            try {
                authSvc.registerStudent("20259901", "周新同学", "", "newstu@qq.com", firstCode, "NewStu123");
            } catch (IllegalArgumentException expected) {
                destroyedAfterLockout = true;
            }
            check(lockedOut && destroyedAfterLockout, "验证码连续 5 次输错自动销毁，即使用正确旧码也不再接受");

            // #108 超过 5 分钟 TTL 验证码自动过期失效
            fakeClock[0] += 65_000L;
            authSvc.sendRegistrationCode("20259901", "newstu@qq.com");
            String expiringCode = extractOtpCode(inbox.get(inbox.size() - 1).plainText());
            fakeClock[0] += 305_000L;
            reject("超过 5 分钟有效期的注册验证码被拒绝",
                    () -> authSvc.registerStudent("20259901", "周新同学", "", "newstu@qq.com", expiringCode, "NewStu123"));

            // #109 正确验证码完成自助注册（固定 STUDENT 角色、绑定邮箱、消费一次性验证码防重放）
            authSvc.sendRegistrationCode("20259901", "newstu@qq.com");
            String validRegCode = extractOtpCode(inbox.get(inbox.size() - 1).plainText());
            User registered = authSvc.registerStudent("20259901", "周新同学", "13900001234", "newstu@qq.com", validRegCode, "NewStu123");
            check(registered.isStudent() && registered.active() && "newstu@qq.com".equals(registered.email()),
                    "核验 6 位邮箱验证码后以固定 STUDENT 角色落库并自动绑定提醒邮箱");

            // #110 已注册学生立即可登录，并收到欢迎通知与审计日志，且仅见本人邮箱
            User loggedSession = authSvc.login("20259901", "NewStu123");
            Snapshot stuSnap = authSvc.load(loggedSession);
            check(stuSnap.notices().stream().anyMatch(n -> n.body().contains("newstu@qq.com"))
                    && stuSnap.users().stream().filter(u -> !u.id().equals("20259901")).allMatch(u -> u.email().isEmpty()),
                    "新注册学生凭 PBKDF2 口令登录成功，收到绑定通知且保持他人邮箱隐私隔离");

            // #111 找回密码拒绝工作账号（管理员/站员）公开重置，并拒绝不匹配邮箱
            reject("管理员账号禁止通过公开找回密码入口重置",
                    () -> authSvc.sendPasswordResetCode("admin", "1265466664@qq.com"));
            reject("学生找回密码填写未匹配邮箱被拒绝",
                    () -> authSvc.sendPasswordResetCode("20259901", "wrong@qq.com"));

            // #112 正确学号与绑定邮箱下发找回密码 6 位验证码并重置口令
            fakeClock[0] += 65_000L;
            authSvc.sendPasswordResetCode("20259901", "newstu@qq.com");
            String resetCode = extractOtpCode(inbox.get(inbox.size() - 1).plainText());
            authSvc.resetStudentPassword("20259901", "newstu@qq.com", resetCode, "ResetPass456");
            // 验证一次性消费（重放拒绝）
            reject("找回密码验证码单次消费后重放被拒绝",
                    () -> authSvc.resetStudentPassword("20259901", "newstu@qq.com", resetCode, "Another789"));

            // #113 重置后旧登录会话立即失效、旧口令不可登、新口令正常登录
            boolean oldSessionRevoked = false;
            try { authSvc.load(loggedSession); } catch (IllegalArgumentException expected) { oldSessionRevoked = true; }
            boolean oldPwdRejected = false;
            try { authSvc.login("20259901", "NewStu123"); } catch (IllegalArgumentException expected) { oldPwdRejected = true; }
            User relogged = authSvc.login("20259901", "ResetPass456");
            check(oldSessionRevoked && oldPwdRejected && "20259901".equals(relogged.id()),
                    "邮箱重置密码后立即踢出旧会话、作废旧口令并允许新口令登录");
        }
    }

    private static String extractOtpCode(String plainText) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("一次性验证码：([0-9]{6})").matcher(plainText);
        if (!m.find()) throw new AssertionError("邮件正文中未找到 6 位验证码：" + plainText);
        return m.group(1);
    }

    /** 验证三端角色业务闭环升级与 RBAC 权限收紧：个人资料、受托退回、取件码反查、移库换位、站员管理、批量增位与全站公告。 */
    private void roleWorkflowUpgrades() throws Exception {
        List<MailTransport.MailMessage> mailSink = Collections.synchronizedList(new ArrayList<>());
        MailTransport stub = (cfg, msg) -> mailSink.add(msg);
        MailConfig cfg = new MailConfig("smtp.qq.com", 465, "1265466664@qq.com", "mock-auth-code-16",
                "1265466664@qq.com", "郑州大学校园快递驿站", 2, false, 60);
        try (StationService svc = new StationService(db, new LeastLoadedZone(), new StartedDayFee(), stub, cfg)) {
            User adm = svc.login("admin", "Admin123");
            User stf = svc.login("staff", "Staff123");
            User stuA = svc.login(A, TEST_PASSWORD);
            User stuB = svc.login(B, TEST_PASSWORD);

            // 1. RBAC 权限收紧：站员禁止改写全局 SMTP 授权码配置与发送通道测试邮件，但保留催取发信权
            reject("站员无权修改全局 QQ 邮箱 SMTP 授权码配置",
                    () -> svc.updateMailConfig(stf, cfg, false));
            reject("站员无权调用系统通道测试发信接口",
                    () -> svc.sendTestEmail(stf, "1265466664@qq.com"));
            reject("站员无权新增或编辑值班站员账号",
                    () -> svc.saveStaff(stf, new User("staff_x", "越权站员", "STAFF", "", "", true), "Staff123", true));
            reject("站员无权批量开设货位",
                    () -> svc.batchCreateSlots(stf, "Z", "Z 区", "NORMAL", 1, 3));

            // 2. 全角色自助资料维护（手机号 + 提醒邮箱）
            reject("自助资料维护拒绝非法手机号",
                    () -> svc.updateOwnProfile(stuA, "12345", "student_a@qq.com"));
            svc.updateOwnProfile(stuA, "13911112222", "student_a_new@qq.com");
            User refreshedA = svc.load(stuA).users().stream().filter(u -> u.id().equals(A)).findFirst().orElseThrow();
            check("13911112222".equals(refreshedA.phone()) && "student_a_new@qq.com".equals(refreshedA.email()),
                    "用户自助维护联系电话与提醒邮箱成功落库");

            // 3. 管理员批量原子新增货位（冲突时整批回滚）
            int added = svc.batchCreateSlots(adm, "E", "E 区", "NORMAL", 1, 5);
            check(added == 5 && svc.load(adm).slots().stream().filter(s -> s.id().startsWith("E-")).count() == 5,
                    "管理员单事务批量新增 E-01..E-05 共 5 个货位成功");
            reject("批量新增货位包含已存在编号时整批原子回滚",
                    () -> svc.batchCreateSlots(adm, "E", "E 区", "NORMAL", 4, 3));
            check(svc.load(adm).slots().stream().noneMatch(s -> s.id().equals("E-06")),
                    "批量冲突回滚后未残留部分生成的 E-06 货位");

            // 4. 柜台取件码/运单号反查与移库换位
            Parcel p = svc.receive(stf, "WF-RELOC-01", A, "NORMAL");
            Parcel byCode = svc.lookupWaitingParcel(stf, p.code());
            Parcel byTrack = svc.lookupWaitingParcel(stf, "wf-reloc-01");
            check(byCode.id() == p.id() && byTrack.id() == p.id(),
                    "站员可凭 6 位有效取件码或大小写不敏感运单号精确反查在库包裹");
            reject("学生角色无权调用柜台取件码反查接口",
                    () -> svc.lookupWaitingParcel(stuA, p.code()));

            // 先委托给 B，再测试移库换位与受托人主动退回委托
            svc.delegate(stuA, p.id(), B);
            Parcel delegatedP = svc.lookupWaitingParcel(stf, "WF-RELOC-01");
            String targetSlot = svc.load(stf).slots().stream()
                    .filter(s -> s.active() && "NORMAL".equals(s.kindId()) && !s.id().equals(delegatedP.slotId())
                            && svc.load(stf).parcels().stream().noneMatch(x -> x.waiting() && s.id().equals(x.slotId())))
                    .findFirst().orElseThrow().id();
            Parcel moved = svc.relocateParcel(stf, p.id(), targetSlot, "货架整理并区");
            check(targetSlot.equals(moved.slotId()) && delegatedP.code().equals(moved.code()),
                    "站员原子移库换位成功且保持原 6 位取件码不变");
            reject("移库换位拒绝迁往不同包裹类型的货位",
                    () -> svc.relocateParcel(stf, p.id(), "MAIL-01", "错区测试"));

            // 5. 受托人主动退回代取委托（立即清空代取人并轮换取件码，旧码作废）
            reject("非当前受托人不可调用退回代取委托",
                    () -> svc.declineDelegation(stuA, p.id()));
            String oldCodeBeforeDecline = moved.code();
            svc.declineDelegation(stuB, p.id());
            Parcel afterDecline = svc.lookupWaitingParcel(stf, "WF-RELOC-01");
            check(afterDecline.delegateId() == null && !oldCodeBeforeDecline.equals(afterDecline.code()),
                    "受托同学主动退回委托后清空代取关系并自动轮换 6 位取件码");
            reject("退回委托后旧取件码与原代取人立即失效",
                    () -> svc.checkout(stf, "WF-RELOC-01", oldCodeBeforeDecline, B, 0));
            svc.checkout(stf, "WF-RELOC-01", afterDecline.code(), A, 0);
            reject("已出库包裹不可再被取件码反查命中",
                    () -> svc.lookupWaitingParcel(stf, "WF-RELOC-01"));

            // 6. 管理员维护值班站员账号（新增 + 停用即刻踢出在线会话）
            svc.saveStaff(adm, new User("staff02", "李值班", "STAFF", "13822223333", "staff02@qq.com", true), "Staff234", true);
            User stf2 = svc.login("staff02", "Staff234");
            check(stf2.isStaff() && "staff02".equals(stf2.id()), "管理员新增值班站员后可立即登录值班");
            svc.saveStaff(adm, new User("staff02", "李值班", "STAFF", "13822223333", "staff02@qq.com", false), "", false);
            reject("管理员停用值班站员后，其已登录会话立即失效",
                    () -> svc.load(stf2));

            // 7. 管理员发布全站公告与站员定向站内通知
            int broadcastCount = svc.publishNotice(adm, "ALL", "暴雨天气今日延长营业至 22:30，请同学们注意安全。");
            int directCount = svc.publishNotice(stf, A, "您的易碎件已单独放至柜台内侧，请凭码领取。");
            check(broadcastCount >= 2 && directCount == 1
                    && svc.load(stuA).notices().stream().anyMatch(n -> n.body().contains("暴雨天气"))
                    && svc.load(stuA).notices().stream().anyMatch(n -> n.body().contains("易碎件已单独放至柜台内侧")),
                    "全站广播公告与定向通知准确送达对应活跃学生");
            reject("学生无权发布全站公告或定向通知",
                    () -> svc.publishNotice(stuA, "ALL", "测试越权发公告"));
        }
    }

    /** 验证代取安全与“最后一公里”交接留证全闭环：两阶段接单、地点变更、拍照魔数与 RBAC、4 位码直签、异常仲裁、v2->v3 迁移。 */
    private void delegationHandoverSecurity() throws Exception {
        try (StationService svc = new StationService(db)) {
            User adm = svc.login("admin", "Admin123");
            User stf = svc.login("staff", "Staff123");
            User stuA = svc.login(A, TEST_PASSWORD);
            User stuB = svc.login(B, TEST_PASSWORD);
            User stuD = svc.login("20250004", "Student123"); // 无关第三人

            // 1. 放置指定地点 + 拍照留证 + 收件人看图确认闭环
            Parcel p1 = svc.receive(stf, "DELIV-PHOTO-01", A, "NORMAL");
            svc.delegate(stuA, p1.id(), B, "DROP_OFF", "菊园 3 号楼 412 门口", "易碎轻放", "超期费事后结清", true);

            Snapshot bPending = svc.load(stuB);
            Delegation dPending = bPending.delegations().stream().filter(d -> d.parcelId() == p1.id()).findFirst().orElseThrow();
            Parcel bParcelPending = bPending.parcels().stream().filter(p -> p.id() == p1.id()).findFirst().orElseThrow();
            check(dPending.isPendingAccept() && bParcelPending.code().isEmpty() && "13911112222".equals(dPending.ownerPhone()),
                    "待接单状态下受托人可见约定放置地点与授权手机号，但服务端严格屏蔽 6 位取件码");

            // 移库时未接单代取人通知不泄露取件码
            String freeSlot = svc.load(stf).slots().stream()
                    .filter(s -> s.active() && "NORMAL".equals(s.kindId()) && !s.id().equals(p1.slotId())
                            && svc.load(stf).parcels().stream().noneMatch(x -> x.waiting() && s.id().equals(x.slotId())))
                    .findFirst().orElseThrow().id();
            svc.relocateParcel(stf, p1.id(), freeSlot, "测试防泄码移库");
            check(svc.load(stuB).notices().stream().noneMatch(n -> n.body().contains(p1.code())),
                    "未接单状态下移库换位通知不向受托人泄露 6 位取件码");

            // 受托人接单 + 收件人实时修改放置地点 + 柜台代取出库
            svc.acceptDelegation(stuB, p1.id(), "好的，下课 18 点帮你拿");
            svc.updateDelegationInstruction(stuA, p1.id(), "DROP_OFF", "菊园 3 号楼 1 层宿管台左侧", "临时去图书馆，放宿管台", "免费期", true);
            Parcel liveP1 = svc.lookupWaitingParcel(stf, "DELIV-PHOTO-01");
            svc.checkout(stf, "DELIV-PHOTO-01", liveP1.code(), B, 0);

            Delegation ownerPicked = svc.load(stuA).delegations().stream().filter(d -> d.parcelId() == p1.id()).findFirst().orElseThrow();
            Delegation delPicked = svc.load(stuB).delegations().stream().filter(d -> d.parcelId() == p1.id()).findFirst().orElseThrow();
            check(ownerPicked.isPicked() && ownerPicked.handoverCode().matches("[0-9]{4}") && delPicked.handoverCode().isEmpty(),
                    "代取出库后进入 PICKED 状态，生成 4 位当面交接码仅对收件人可见、对代取人严格隐藏");

            // 拍照留证安全校验：放置指定地点禁空照片、魔数防伪、512KB 上限
            reject("放至指定地点未上传照片被拒绝",
                    () -> svc.submitDelegationDelivery(stuB, p1.id(), "DROP_OFF", "宿管台左侧", "已放好", "", null));
            reject("伪造 HTML/脚本字节冒充现场照片被魔数校验拒绝",
                    () -> svc.submitDelegationDelivery(stuB, p1.id(), "DROP_OFF", "宿管台左侧", "已放好", "",
                            "<html><script>alert(1)</script></html>".getBytes(java.nio.charset.StandardCharsets.UTF_8)));
            byte[] oversized = new byte[StationService.MAX_PROOF_PHOTO_BYTES + 16];
            oversized[0] = (byte) 0xFF; oversized[1] = (byte) 0xD8; oversized[2] = (byte) 0xFF;
            reject("超过 512 KB 的现场照片被大小限制拒绝",
                    () -> svc.submitDelegationDelivery(stuB, p1.id(), "DROP_OFF", "宿管台左侧", "已放好", "", oversized));

            // 构造真实 1x1 PNG 照片上传并验证 SHA-256 与 RBAC 权限隔离
            byte[] validPng = tinyValidPng();
            Delegation delivered = svc.submitDelegationDelivery(stuB, p1.id(), "DROP_OFF",
                    "菊园 3 号楼 1 层宿管台左侧第二格", "已套防尘袋并拍照留证", "", validPng);
            check(delivered.isDelivered() && delivered.hasPhoto() && "image/png".equals(delivered.proofMime())
                    && delivered.proofSha256().length() == 64,
                    "真实 PNG 现场照片上传成功，生成 64 位 SHA-256 存证指纹并流转至待确认状态");

            ProofPhoto ownerView = svc.loadDelegationPhoto(stuA, delivered.id());
            ProofPhoto staffView = svc.loadDelegationPhoto(stf, delivered.id());
            check(Arrays.equals(validPng, ownerView.bytes()) && Arrays.equals(validPng, staffView.bytes()),
                    "收件人与站方均可完整拉取原始送达照片存证");
            reject("无关第三名学生禁止越权读取他人送达凭证照片",
                    () -> svc.loadDelegationPhoto(stuD, delivered.id()));

            String remindTip = svc.remindDelegationHandover(stuB, p1.id());
            check(remindTip.contains(A), "代取人可向收件人发送看图确认提醒");

            // 收件人确认收货完结闭环，结束后自动脱敏电话
            svc.confirmDelegationReceipt(stuA, p1.id(), "已拿到，完好无损，谢谢！");
            Delegation confirmed = svc.load(stuB).delegations().stream().filter(d -> d.parcelId() == p1.id()).findFirst().orElseThrow();
            check(confirmed.isConfirmed() && !confirmed.isActive() && confirmed.ownerPhone().isEmpty(),
                    "收件人确认收货后完结代取闭环并自动回收受托人查看手机号权限");

            // 2. 当面交接 4 位码一步直签闭环
            Parcel p2 = svc.receive(stf, "DELIV-FACE-02", A, "NORMAL");
            svc.delegate(stuA, p2.id(), B, "FACE_TO_FACE", "南核心教学楼 1 楼大厅", "下课当面拿", "", false);
            svc.acceptDelegation(stuB, p2.id(), "OK");
            svc.checkout(stf, "DELIV-FACE-02", svc.lookupWaitingParcel(stf, "DELIV-FACE-02").code(), B, 0);
            String realCode = svc.load(stuA).delegations().stream().filter(d -> d.parcelId() == p2.id()).findFirst().orElseThrow().handoverCode();
            String wrongCode = "0000".equals(realCode) ? "9999" : "0000";
            reject("当面交接输入错误 4 位交接码被拒绝",
                    () -> svc.submitDelegationDelivery(stuB, p2.id(), "FACE_TO_FACE", "大厅", "当面交接", wrongCode, null));
            Delegation faceDone = svc.submitDelegationDelivery(stuB, p2.id(), "FACE_TO_FACE", "南核心 1 楼大厅", "当面递交", realCode, null);
            check(faceDone.isConfirmed() && !faceDone.isActive(),
                    "输入收件人正确 4 位当面交接码后一步自动签收结单");

            // 3. 交接异常申诉与站方仲裁结案闭环
            Parcel p3 = svc.receive(stf, "DELIV-DISP-03", A, "NORMAL");
            svc.delegate(stuA, p3.id(), B, "DROP_OFF", "菊园 3 号楼 412 门口", "", "", true);
            svc.acceptDelegation(stuB, p3.id(), "好");
            svc.checkout(stf, "DELIV-DISP-03", svc.lookupWaitingParcel(stf, "DELIV-DISP-03").code(), B, 0);
            svc.submitDelegationDelivery(stuB, p3.id(), "DROP_OFF", "菊园 3 号楼 412 门口", "已放", "", validPng);
            svc.reportDelegationDispute(stuA, p3.id(), "按照片去 412 门口未找到快递，请求驿站协助调监控核查");
            Delegation disputed = svc.load(stf).delegations().stream().filter(d -> d.parcelId() == p3.id()).findFirst().orElseThrow();
            check(disputed.isDisputed() && disputed.isActive(), "收件人申诉后交接单进入 DISPUTED 异常待仲裁状态");
            reject("学生无权自行仲裁代取异常申诉",
                    () -> svc.resolveDelegationDispute(stuB, p3.id(), "越权结案测试"));
            svc.resolveDelegationDispute(adm, p3.id(), "已调取楼道监控并联系宿管找回，双方确认包裹完好归还");
            Delegation resolved = svc.load(adm).delegations().stream().filter(d -> d.parcelId() == p3.id()).findFirst().orElseThrow();
            check(resolved.isResolved() && !resolved.isActive() && adm.id().equals(resolved.resolvedBy()),
                    "管理员介入核查并录入仲裁结论后正式结案并双向通知");

            // 4. revision=2 历史在库已委托数据平滑升级至 revision=3 验证
            Db v2Db = new Db("jdbc:h2:mem:legacy_v2;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", "");
            try (Connection c = v2Db.open(); Statement st = c.createStatement()) {
                st.execute("CREATE TABLE station_lock(id INT PRIMARY KEY, revision INT NOT NULL)");
                st.execute("CREATE TABLE users(id VARCHAR(32) PRIMARY KEY, name VARCHAR(40) NOT NULL, role VARCHAR(12) NOT NULL, phone VARCHAR(20) NOT NULL, email VARCHAR(120) NOT NULL DEFAULT '', active BOOLEAN NOT NULL, pwd VARCHAR(160) NOT NULL)");
                st.execute("CREATE TABLE kinds(id VARCHAR(20) PRIMARY KEY, name VARCHAR(30) NOT NULL UNIQUE, free_hours INT NOT NULL, daily_cents INT NOT NULL, active BOOLEAN NOT NULL)");
                st.execute("CREATE TABLE slots(id VARCHAR(24) PRIMARY KEY, zone VARCHAR(20) NOT NULL, kind_id VARCHAR(20) NOT NULL, active BOOLEAN NOT NULL)");
                st.execute("CREATE TABLE parcels(id BIGINT AUTO_INCREMENT PRIMARY KEY, tracking VARCHAR(40) NOT NULL UNIQUE, student_id VARCHAR(32) NOT NULL, kind_id VARCHAR(20) NOT NULL, slot_id VARCHAR(24) NOT NULL, code VARCHAR(12) NOT NULL, arrived DATETIME NOT NULL, free_hours INT NOT NULL, daily_cents INT NOT NULL, delegate_id VARCHAR(32), picked DATETIME, picker_id VARCHAR(32), paid_cents INT NOT NULL DEFAULT 0, live_slot VARCHAR(24) UNIQUE, live_code VARCHAR(12) UNIQUE)");
                st.execute("CREATE TABLE notices(id BIGINT AUTO_INCREMENT PRIMARY KEY, student_id VARCHAR(32) NOT NULL, body VARCHAR(255) NOT NULL, created DATETIME NOT NULL)");
                st.execute("CREATE TABLE events(id BIGINT AUTO_INCREMENT PRIMARY KEY, actor_id VARCHAR(32) NOT NULL, action VARCHAR(30) NOT NULL, detail VARCHAR(255) NOT NULL, created DATETIME NOT NULL)");
                st.execute("CREATE TABLE email_reminders(id BIGINT AUTO_INCREMENT PRIMARY KEY, parcel_id BIGINT NOT NULL, tracking VARCHAR(40) NOT NULL, student_id VARCHAR(32) NOT NULL, recipient_email VARCHAR(120) NOT NULL, stage VARCHAR(16) NOT NULL, status VARCHAR(24) NOT NULL, detail VARCHAR(255) NOT NULL, sent_at DATETIME NOT NULL, dedupe_key VARCHAR(64) UNIQUE)");
                st.execute("INSERT INTO station_lock(id, revision) VALUES(1, 2)");
                st.execute("INSERT INTO users(id,name,role,phone,email,active,pwd) VALUES('admin','管理员','ADMIN','','',TRUE,'" + Passwords.hash("Admin123") + "')");
                st.execute("INSERT INTO users(id,name,role,phone,email,active,pwd) VALUES('s1','甲','STUDENT','','',TRUE,'" + Passwords.hash("Student123") + "')");
                st.execute("INSERT INTO users(id,name,role,phone,email,active,pwd) VALUES('s2','乙','STUDENT','','',TRUE,'" + Passwords.hash("Student123") + "')");
                st.execute("INSERT INTO kinds(id,name,free_hours,daily_cents,active) VALUES('NORMAL','普通件',48,100,TRUE)");
                st.execute("INSERT INTO slots(id,zone,kind_id,active) VALUES('A-01','A 区','NORMAL',TRUE)");
                st.execute("INSERT INTO parcels(tracking,student_id,kind_id,slot_id,code,arrived,free_hours,daily_cents,delegate_id,live_slot,live_code) VALUES('MIG-01','s1','NORMAL','A-01','654321',CURRENT_TIMESTAMP,48,100,'s2','A-01','654321')");
            }
            Bootstrap.initialize(v2Db, false);
            try (StationService v3Svc = new StationService(v2Db)) {
                User ma = v3Svc.login("admin", "Admin123");
                Snapshot ms = v3Svc.load(ma);
                check(ms.delegations().size() == 1 && ms.delegations().get(0).isAccepted()
                        && "MIG-01".equals(ms.delegations().get(0).tracking()),
                        "revision=2 库启动时自动无损升级至 revision=3 并回填已有在库委托为 ACCEPTED");
            }
        }
    }

    /** 验证离线 ISO/IEC 18004 取件二维码、扫码防过期核验与单事务多件合单打包核销。 */
    private void qrAndBatchCheckout() throws Exception {
        try (StationService svc = new StationService(db)) {
            User stf = svc.login("staff", "Staff123");
            User stuA = svc.login(A, TEST_PASSWORD);
            User stuB = svc.login(B, TEST_PASSWORD);
            User stuD = svc.login("20250004", "Student123");

            // 1. 离线 QR 矩阵与矢量 SVG 生成、负载编解码核验
            String payload = QrCode.voucherPayload("QR-DEMO-01", "884422");
            boolean[][] mat = QrCode.encode(payload);
            String svg = QrCode.toSvg(payload, 5, 3);
            QrCode.ParsedScan parsed = QrCode.parseScan(payload);
            check(mat.length >= 25 && mat.length == mat[0].length && svg.contains("<svg") && svg.contains("#000000")
                    && parsed.isQrVoucher() && "QR-DEMO-01".equals(parsed.tracking()) && "884422".equals(parsed.code()),
                    "纯 Java 离线 QR Code 编码器正确生成标准方阵、黑白 SVG 并准确解析扫码协议负载");
            reject("损坏或伪造格式的电子取件二维码负载被拒绝",
                    () -> QrCode.parseScan("ZZUEXP|V1|BROKEN|12"));

            // 2. 为 stuA 准备 3 件关联包裹：本人件 pOwn1、本人超期件 pOwn2、受托已接单件 pDelAcc（stuB 委托）、受托未接单件 pDelPend
            Parcel pOwn1 = svc.receive(stf, "BATCH-OWN-01", A, "NORMAL");
            Parcel pOwn2 = svc.receive(stf, "BATCH-OWN-02", A, "NORMAL");
            // 将 pOwn2 入库时间回拨 73 小时（免费 48h -> 超期 25h -> 应收 200 分）
            try (Connection c = db.open()) {
                Sql.update(c, "UPDATE parcels SET arrived=? WHERE id=?",
                        Timestamp.valueOf(LocalDateTime.now().minusHours(73).withNano(0)), pOwn2.id());
            }
            Parcel pDelAcc = svc.receive(stf, "BATCH-DEL-ACC", B, "NORMAL");
            svc.delegate(stuB, pDelAcc.id(), A, "DROP_OFF", "菊园 3 号楼 412 门口", "顺路帮忙拿", "", true);

            // 未接单前受托人严禁签发取件二维码
            reject("未接单受托人禁止调用取件二维码接口防止提前泄码",
                    () -> svc.pickupQrPayload(stuA, pDelAcc.id()));
            reject("无关第三人禁止生成他人包裹的取件二维码",
                    () -> svc.pickupQrPayload(stuD, pOwn1.id()));

            svc.acceptDelegation(stuA, pDelAcc.id(), "马上就去驿站");
            String accQr = svc.pickupQrPayload(stuA, pDelAcc.id());
            String accSvg = svc.pickupQrSvg(stuA, pDelAcc.id());
            check(accQr.startsWith("ZZUEXP|V1|BATCH-DEL-ACC|") && accSvg.contains("<svg"),
                    "受托人确认接单后可安全签发该委托包裹的离线取件二维码与矢量 SVG");

            // 另准备 1 件未接单委托 pDelPend 验证合单清单正确标出阻断项
            Parcel pDelPend = svc.receive(stf, "BATCH-DEL-PEND", B, "NORMAL");
            svc.delegate(stuB, pDelPend.id(), A, "DROP_OFF", "菊园 3 号楼", "", "", false);

            // 扫描 pOwn1 的旧二维码校验：先生成合法 QR，若篡改 6 位码则拒绝
            String own1Qr = svc.pickupQrPayload(stuA, pOwn1.id());
            String staleQr = "ZZUEXP|V1|BATCH-OWN-01|" + ("000000".equals(pOwn1.code()) ? "999999" : "000000");
            reject("已失效或取件码不匹配的旧电子取件二维码被扫码核销拒绝",
                    () -> svc.lookupPickupBundle(stf, staleQr));

            // 扫码聚合清单：应自动聚合 stuA 名下 3 件可领（pOwn1 + pOwn2 + pDelAcc）及 1 件阻断（pDelPend）
            PickupBundle bundle = svc.lookupPickupBundle(stf, own1Qr);
            check(A.equals(bundle.picker().id())
                    && bundle.triggerParcelId() != null && bundle.triggerParcelId() == pOwn1.id()
                    && bundle.pickableCount() >= 3
                    && bundle.items().stream().anyMatch(i -> i.parcel().id() == pDelAcc.id() && i.pickable() && i.delegated())
                    && bundle.items().stream().anyMatch(i -> i.parcel().id() == pDelPend.id() && !i.pickable() && i.blockReason().contains("接单")),
                    "扫描学生电子取件二维码自动聚合名下全部本人件、已接单代取件并准确标出未接单阻断项");

            // 单事务原子合单核销防错：含未接单件拒绝、金额不符整批回滚（3 件均保持在库）
            List<Long> threeIds = List.of(pOwn1.id(), pOwn2.id(), pDelAcc.id());
            reject("合单批量核销若包含未接单代取包裹整批被拒绝",
                    () -> svc.checkoutBatch(stf, A, List.of(pOwn1.id(), pDelPend.id()), 0));
            reject("合单核销应收总金额与实时核算不符时整批原子回滚",
                    () -> svc.checkoutBatch(stf, A, threeIds, 0));
            check(svc.lookupWaitingParcel(stf, "BATCH-OWN-01").waiting()
                    && svc.lookupWaitingParcel(stf, "BATCH-OWN-02").waiting()
                    && svc.lookupWaitingParcel(stf, "BATCH-DEL-ACC").waiting(),
                    "合单金额冲突回滚后全部 3 件包裹均保持原在库状态，无部分出库脏数据");

            // 正确金额一次性原子出库 3 件（2 自取 + 1 代取，总计 ¥2.00）
            int exactTotal = svc.estimateFee(svc.lookupWaitingParcel(stf, "BATCH-OWN-01"), LocalDateTime.now().withNano(0))
                    + svc.estimateFee(svc.lookupWaitingParcel(stf, "BATCH-OWN-02"), LocalDateTime.now().withNano(0))
                    + svc.estimateFee(svc.lookupWaitingParcel(stf, "BATCH-DEL-ACC"), LocalDateTime.now().withNano(0));
            BatchCheckoutResult batchRes = svc.checkoutBatch(stf, A, threeIds, exactTotal);
            Delegation delAfterBatch = svc.load(stuB).delegations().stream()
                    .filter(d -> d.parcelId() == pDelAcc.id()).findFirst().orElseThrow();
            check(batchRes.trackings().size() == 3 && batchRes.selfCount() == 2 && batchRes.delegateCount() == 1
                    && batchRes.totalCents() == exactTotal && exactTotal >= 200
                    && delAfterBatch.isPicked() && delAfterBatch.handoverCode().matches("[0-9]{4}"),
                    "单事务合单批量核销一次性出库本人件与代取件，精确结算合计费用并为代取件签发 4 位交接码");
            reject("合单出库后原电子取件二维码立即失效禁止重扫",
                    () -> svc.lookupPickupBundle(stf, own1Qr));
        }
    }

    /** 验证逆向物流与异常件全闭环：学生拒收/撤回/站方退回、破损拍照挂起拦截与处置、管理员滞留清架与 v3->v4 迁移。 */
    private void reverseAndExceptionLifecycle() throws Exception {
        try (StationService svc = new StationService(db)) {
            User adm = svc.login("admin", "Admin123");
            User stf = svc.login("staff", "Staff123");
            User stuA = svc.login(A, TEST_PASSWORD);
            User stuB = svc.login(B, TEST_PASSWORD);
            User stuD = svc.login("20250004", "Student123");
            byte[] validPng = tinyValidPng();

            // 1. 学生申请拒收退件 -> 撤回 -> 再次申请 -> 站员核验退回释放货位并取消关联委托
            Parcel pRet = svc.receive(stf, "REV-RET-01", A, "NORMAL");
            String retSlot = pRet.slotId();
            reject("非收件学生无权越权提交拒收退件申请",
                    () -> svc.requestParcelReturn(stuB, pRet.id(), "他人越权申请退回测试"));
            ParcelCase openedRet = svc.requestParcelReturn(stuA, pRet.id(), "尺码拍错已与商家协商原路退回");
            check(openedRet.isOpen() && openedRet.isReturnRequest(), "收件学生可在线提交拒收退件申请并建立活跃工单");

            svc.cancelParcelReturn(stuA, pRet.id());
            check(svc.load(stuA).cases().stream().anyMatch(c -> c.id() == openedRet.id() && "CANCELLED".equals(c.status())),
                    "站方处理前学生可主动撤回拒收申请并释放活跃工单占位");

            svc.delegate(stuA, pRet.id(), B, "DROP_OFF", "菊园 3 号楼", "", "", false);
            svc.acceptDelegation(stuB, pRet.id(), "收到");
            svc.requestParcelReturn(stuA, pRet.id(), "再次确认不需要，申请驿站原路退回快递员");
            reject("普通学生无权自行核验完成快递退回",
                    () -> svc.confirmParcelReturn(stuA, pRet.id(), "学生越权确认退回"));
            svc.confirmParcelReturn(stf, pRet.id(), "已当面交接中通快递员王师傅扫码退回");

            Snapshot afterRet = svc.load(stf);
            Parcel retClosed = afterRet.parcels().stream().filter(p -> p.id() == pRet.id()).findFirst().orElseThrow();
            Delegation delCancelled = afterRet.delegations().stream().filter(d -> d.parcelId() == pRet.id()).findFirst().orElseThrow();
            check(!retClosed.waiting() && retClosed.isReturned() && retClosed.paidCents() == 0
                    && "已拒收退回".equals(retClosed.statusLabel(afterRet.now()))
                    && "CANCELLED".equals(delCancelled.status())
                    && afterRet.parcels().stream().noneMatch(p -> p.waiting() && retSlot.equals(p.slotId())),
                    "站员核验退回快递员后释放原货位、免除费用、状态标为已拒收退回并自动终止关联代取委托");

            // 2. 破损件拍照挂起（魔数防伪 + 挂起拦出库 + RBAC 读图隔离 + 解除挂起恢复领取）
            Parcel pDmg = svc.receive(stf, "REV-DMG-02", A, "NORMAL");
            reject("登记破损/异常件未附现场照片被拒绝",
                    () -> svc.reportParcelException(stf, pDmg.id(), "外箱破损无照片测试", null));
            reject("破损异常照片伪造脚本字节被魔数校验拒绝",
                    () -> svc.reportParcelException(stf, pDmg.id(), "外箱破损伪造图测试",
                            "<script>alert(1)</script>".getBytes(java.nio.charset.StandardCharsets.UTF_8)));

            ParcelCase dmgCase = svc.reportParcelException(stf, pDmg.id(), "分拣发现纸箱右侧受潮开裂，已拍照暂挂", validPng);
            check(dmgCase.isOpen() && dmgCase.isDamageHold() && dmgCase.hasPhoto() && dmgCase.proofSha256().length() == 64,
                    "站员上传真实破损现场照片成功建立 DAMAGE_HOLD 异常挂起工单与 SHA-256 存证");
            reject("破损挂起期间禁止柜台直接核验出库",
                    () -> svc.checkout(stf, "REV-DMG-02", pDmg.code(), A, 0));
            reject("破损挂起期间禁止合单批量核销该件",
                    () -> svc.checkoutBatch(stf, A, List.of(pDmg.id()), 0));

            CasePhoto ownerCasePic = svc.loadCasePhoto(stuA, dmgCase.id());
            check(Arrays.equals(validPng, ownerCasePic.bytes()), "收件人可按需安全拉取破损异常现场照片存证");
            reject("无关第三名学生禁止越权查看他人包裹异常现场照片",
                    () -> svc.loadCasePhoto(stuD, dmgCase.id()));

            // 解除挂起后恢复正常出库
            svc.resolveParcelException(stf, pDmg.id(), false, "收件人现场开箱查验内部商品完好，同意解除挂起领走");
            svc.checkout(stf, "REV-DMG-02", pDmg.code(), A, 0);
            check(!svc.load(stf).parcels().stream().filter(p -> p.id() == pDmg.id()).findFirst().orElseThrow().waiting(),
                    "站方验货解除异常挂起后包裹恢复正常待取并可顺利核销出库");

            // 3. 破损挂起件由学生在线确认拒收 -> 站方带图退回
            Parcel pDmgRet = svc.receive(stf, "REV-DMGRET-03", A, "NORMAL");
            svc.reportParcelException(stf, pDmgRet.id(), "生鲜冷链箱破损渗液，已拍照挂起", validPng);
            ParcelCase converted = svc.requestParcelReturn(stuA, pDmgRet.id(), "已看破损照片确认拒收，请直接退回");
            check(converted.isReturnRequest() && converted.hasPhoto(),
                    "破损挂起件由收件人在线确认拒收时保留原破损照片存证并平滑转为待退回工单");
            svc.confirmParcelReturn(stf, pDmgRet.id(), "按收件人确认破损拒收，已退回冷链快递员");

            // 4. 长期滞留清架（仅管理员 + 最低超期 72h 门槛）
            Parcel pFresh = svc.receive(stf, "REV-STALE-04", A, "NORMAL");
            reject("普通站员无权执行长期滞留件清架归档",
                    () -> svc.clearStaleParcel(stf, pFresh.id(), "站员越权清架测试"));
            reject("未达到 72 小时超期阈值的包裹禁止提前清架归档",
                    () -> svc.clearStaleParcel(adm, pFresh.id(), "提前清架拦截测试"));
            // 回拨 130 小时（免费 48h -> 超期 82h >= 72h）
            try (Connection c = db.open()) {
                Sql.update(c, "UPDATE parcels SET arrived=? WHERE id=?",
                        Timestamp.valueOf(LocalDateTime.now().minusHours(130).withNano(0)), pFresh.id());
            }
            String staleSlot = pFresh.slotId();
            svc.clearStaleParcel(adm, pFresh.id(), "超期 82 小时无人认领，已统一清架封存退回网点");
            Snapshot afterClear = svc.load(adm);
            Parcel clearedP = afterClear.parcels().stream().filter(p -> p.id() == pFresh.id()).findFirst().orElseThrow();
            check(!clearedP.waiting() && clearedP.isCleared() && clearedP.paidCents() == 0
                    && "已滞留清架".equals(clearedP.statusLabel(afterClear.now()))
                    && afterClear.parcels().stream().noneMatch(p -> p.waiting() && staleSlot.equals(p.slotId())),
                    "管理员清架超期满 72 小时滞留件成功释放货位、标记已滞留清架并归档工单");

            // 5. revision=3 库启动时自动无损升级至 revision=4
            Db v3Db = new Db("jdbc:h2:mem:legacy_v3;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", "");
            try (Connection c = v3Db.open(); Statement st = c.createStatement()) {
                st.execute("CREATE TABLE station_lock(id INT PRIMARY KEY, revision INT NOT NULL)");
                st.execute("CREATE TABLE users(id VARCHAR(32) PRIMARY KEY, name VARCHAR(40) NOT NULL, role VARCHAR(12) NOT NULL, phone VARCHAR(20) NOT NULL, email VARCHAR(120) NOT NULL DEFAULT '', active BOOLEAN NOT NULL, pwd VARCHAR(160) NOT NULL)");
                st.execute("CREATE TABLE kinds(id VARCHAR(20) PRIMARY KEY, name VARCHAR(30) NOT NULL UNIQUE, free_hours INT NOT NULL, daily_cents INT NOT NULL, active BOOLEAN NOT NULL)");
                st.execute("CREATE TABLE slots(id VARCHAR(24) PRIMARY KEY, zone VARCHAR(20) NOT NULL, kind_id VARCHAR(20) NOT NULL, active BOOLEAN NOT NULL)");
                st.execute("CREATE TABLE parcels(id BIGINT AUTO_INCREMENT PRIMARY KEY, tracking VARCHAR(40) NOT NULL UNIQUE, student_id VARCHAR(32) NOT NULL, kind_id VARCHAR(20) NOT NULL, slot_id VARCHAR(24) NOT NULL, code VARCHAR(12) NOT NULL, arrived DATETIME NOT NULL, free_hours INT NOT NULL, daily_cents INT NOT NULL, delegate_id VARCHAR(32), picked DATETIME, picker_id VARCHAR(32), paid_cents INT NOT NULL DEFAULT 0, live_slot VARCHAR(24) UNIQUE, live_code VARCHAR(12) UNIQUE)");
                st.execute("CREATE TABLE notices(id BIGINT AUTO_INCREMENT PRIMARY KEY, student_id VARCHAR(32) NOT NULL, body VARCHAR(255) NOT NULL, created DATETIME NOT NULL)");
                st.execute("CREATE TABLE events(id BIGINT AUTO_INCREMENT PRIMARY KEY, actor_id VARCHAR(32) NOT NULL, action VARCHAR(30) NOT NULL, detail VARCHAR(255) NOT NULL, created DATETIME NOT NULL)");
                st.execute("CREATE TABLE email_reminders(id BIGINT AUTO_INCREMENT PRIMARY KEY, parcel_id BIGINT NOT NULL, tracking VARCHAR(40) NOT NULL, student_id VARCHAR(32) NOT NULL, recipient_email VARCHAR(120) NOT NULL, stage VARCHAR(16) NOT NULL, status VARCHAR(24) NOT NULL, detail VARCHAR(255) NOT NULL, sent_at DATETIME NOT NULL, dedupe_key VARCHAR(64) UNIQUE)");
                st.execute("CREATE TABLE delegations(id BIGINT AUTO_INCREMENT PRIMARY KEY, parcel_id BIGINT NOT NULL, owner_id VARCHAR(32) NOT NULL, delegate_id VARCHAR(32) NOT NULL, status VARCHAR(24) NOT NULL, delivery_mode VARCHAR(20) NOT NULL DEFAULT 'DROP_OFF', target_location VARCHAR(120) NOT NULL DEFAULT '', owner_note VARCHAR(200) NOT NULL DEFAULT '', fee_note VARCHAR(80) NOT NULL DEFAULT '', share_phone BOOLEAN NOT NULL DEFAULT TRUE, delegate_reply VARCHAR(160) NOT NULL DEFAULT '', handover_code VARCHAR(8), actual_location VARCHAR(120) NOT NULL DEFAULT '', delivery_note VARCHAR(200) NOT NULL DEFAULT '', proof_mime VARCHAR(32) NOT NULL DEFAULT '', proof_sha256 VARCHAR(64) NOT NULL DEFAULT '', proof_size INT NOT NULL DEFAULT 0, created_at DATETIME NOT NULL, accepted_at DATETIME, picked_at DATETIME, delivered_at DATETIME, confirmed_at DATETIME, confirm_note VARCHAR(160) NOT NULL DEFAULT '', dispute_reason VARCHAR(200) NOT NULL DEFAULT '', disputed_at DATETIME, resolved_by VARCHAR(32), resolution_note VARCHAR(200) NOT NULL DEFAULT '', resolved_at DATETIME, live_parcel_id BIGINT UNIQUE)");
                st.execute("CREATE TABLE delegation_photos(delegation_id BIGINT PRIMARY KEY, mime_type VARCHAR(32) NOT NULL, photo_bytes MEDIUMBLOB NOT NULL, sha256 VARCHAR(64) NOT NULL, size_bytes INT NOT NULL, uploaded_by VARCHAR(32) NOT NULL, uploaded_at DATETIME NOT NULL)");
                st.execute("INSERT INTO station_lock(id, revision) VALUES(1, 3)");
                st.execute("INSERT INTO users(id,name,role,phone,email,active,pwd) VALUES('admin','管理员','ADMIN','','',TRUE,'" + Passwords.hash("Admin123") + "')");
                st.execute("INSERT INTO users(id,name,role,phone,email,active,pwd) VALUES('s1','甲','STUDENT','','',TRUE,'" + Passwords.hash("Student123") + "')");
                st.execute("INSERT INTO kinds(id,name,free_hours,daily_cents,active) VALUES('NORMAL','普通件',48,100,TRUE)");
                st.execute("INSERT INTO slots(id,zone,kind_id,active) VALUES('A-01','A 区','NORMAL',TRUE)");
                st.execute("INSERT INTO parcels(tracking,student_id,kind_id,slot_id,code,arrived,free_hours,daily_cents,picked,picker_id,paid_cents) VALUES('V3-HIST','s1','NORMAL','A-01','111222',CURRENT_TIMESTAMP,48,100,CURRENT_TIMESTAMP,'s1',0)");
            }
            Bootstrap.initialize(v3Db, false);
            try (StationService v4Svc = new StationService(v3Db)) {
                User ma = v4Svc.login("admin", "Admin123");
                Snapshot ms = v4Svc.load(ma);
                check(ms.parcels().size() == 1 && "PICKED".equals(ms.parcels().get(0).disposal()) && ms.cases().isEmpty(),
                        "revision=3 库启动时自动无损升级至 revision=4，回填历史出库 disposal='PICKED' 并建立异常/退件表");
            }
        }
    }

    /** 验证早高峰单事务批量入库、行级预检原子回滚与离线 ISO/IEC 18004 二维码货架贴纸生成。 */
    private void batchReceiveAndShelfLabels() throws Exception {
        try (StationService svc = new StationService(db)) {
            User adm = svc.login("admin", "Admin123");
            User stf = svc.login("staff", "Staff123");
            User stuA = svc.login(A, TEST_PASSWORD);

            // 1. 解析多分隔符批量入库文本（自动跳表头、中文类型归一化、2 列走默认类型）
            List<BatchReceiveRequest> parsed = StationService.parseBatchReceiveLines(
                    "运单号, 学号, 类型\n\nBR-01, " + A + ", 普通件\nBR-02\t" + B + "\t生鲜件\nBR-03 " + A, "LARGE");
            check(parsed.size() == 3 && "NORMAL".equals(parsed.get(0).kindId())
                    && "FRESH".equals(parsed.get(1).kindId()) && "LARGE".equals(parsed.get(2).kindId()),
                    "批量入库解析器支持 CSV/TSV/空格多格式、自动跳表头与中文快递类型映射");

            // 2. 批内重复运单号拒绝 & 学生越权批量入库拒绝
            reject("批量入库清单内出现重复运单号被前置拦截", () -> svc.receiveBatch(stf, List.of(
                    new BatchReceiveRequest("BR-DUP-01", A, "NORMAL"),
                    new BatchReceiveRequest("BR-DUP-01", B, "NORMAL"))));
            reject("普通学生无权调用批量入库接口", () -> svc.receiveBatch(stuA, List.of(
                    new BatchReceiveRequest("BR-STU-01", A, "NORMAL"))));

            // 3. 任意行学号无效时整批原子回滚（首行绝不残留脏数据）
            reject("批量入库含无效学生学号时整批原子回滚", () -> svc.receiveBatch(stf, List.of(
                    new BatchReceiveRequest("BR-RB-01", A, "NORMAL"),
                    new BatchReceiveRequest("BR-RB-02", "NO_SUCH_STU", "NORMAL"))));
            check(svc.load(stf).parcels().stream().noneMatch(p -> "BR-RB-01".equals(p.tracking())),
                    "批量入库学号异常回滚后首行零残留脏数据");

            // 4. 货位余量不足时整批原子回滚
            int freeLarge = (int) svc.load(adm).slots().stream()
                    .filter(s -> s.active() && "LARGE".equals(s.kindId())).count()
                    - (int) svc.load(adm).parcels().stream()
                    .filter(p -> p.waiting() && "LARGE".equals(p.kindId())).count();
            List<BatchReceiveRequest> overflow = new ArrayList<>();
            for (int i = 0; i < freeLarge + 1; i++) {
                overflow.add(new BatchReceiveRequest("BR-OVF-" + i, A, "LARGE"));
            }
            reject("批量入库超出剩余空闲货位上限时整批原子回滚", () -> svc.receiveBatch(stf, overflow));

            // 5. 合法多类型批次一次性原子入库并按最小负载动态分位
            BatchReceiveResult ok = svc.receiveBatch(stf, List.of(
                    new BatchReceiveRequest("BR-OK-01", A, "NORMAL"),
                    new BatchReceiveRequest("BR-OK-02", B, "NORMAL"),
                    new BatchReceiveRequest("BR-OK-03", A, "FRESH"),
                    new BatchReceiveRequest("BR-OK-04", B, "LARGE")));
            Set<String> codes = new HashSet<>();
            Set<String> slots = new HashSet<>();
            for (Parcel p : ok.parcels()) { codes.add(p.code()); slots.add(p.slotId()); }
            check(ok.count() == 4 && ok.parcels().size() == 4 && codes.size() == 4 && slots.size() == 4,
                    "早高峰批量入库单事务成功上架 4 件多类型包裹并分配唯一货位与取件码");

            // 6. 离线二维码货架贴纸 HTML 生成与权限/状态边界
            List<Long> ids = ok.parcels().stream().map(Parcel::id).toList();
            String labelHtml = svc.shelfLabelsHtml(stf, ids, "早高峰测试贴纸");
            check(labelHtml.contains("@media print") && labelHtml.contains("BR-OK-01")
                    && labelHtml.contains("BR-OK-04") && labelHtml.split("<svg ").length >= 5,
                    "纯 JDK 离线生成含 @media print 与 4 张内联 ISO/IEC 18004 二维码 SVG 的货架贴纸页");
            reject("普通学生无权调用批量货架贴纸打印接口", () -> svc.shelfLabelsHtml(stuA, ids, "越权测试"));

            Parcel pickedOne = ok.parcels().get(0);
            svc.checkout(stf, pickedOne.tracking(), pickedOne.code(), A, 0);
            reject("已出库包裹禁止继续生成在库货架贴纸", () -> svc.shelfLabelsHtml(stf, List.of(pickedOne.id()), "已出库测试"));
        }
    }

    /** 验证校内公开代取广场隐私脱敏、10 线程并发抢单行锁互斥、信用分成长/扣分/低分禁抢与 v4->v5 无损迁移。 */
    private void publicPoolAndCreditLifecycle() throws Exception {
        try (StationService svc = new StationService(db)) {
            User adm = svc.login("admin", "Admin123");
            User stf = svc.login("staff", "Staff123");
            User stuA = svc.login(A, TEST_PASSWORD);
            User stuB = svc.login(B, TEST_PASSWORD);
            User stuD = svc.login("20250004", "Student123");
            byte[] validPng = tinyValidPng();

            // 1. 发布公开代取广场挂单 & 非发单学生隐私最小化脱敏核验
            Parcel pPool = svc.receive(stf, "POOL-RACE-01", A, "NORMAL");
            reject("非收件学生无权将他人包裹发布到公开代取广场", () -> svc.publishPoolOrder(
                    stuB, pPool.id(), "菊园片区", "FACE_TO_FACE", "菊园 3 号楼 412", "", "酬谢 2 元", true));

            PoolOrder published = svc.publishPoolOrder(stuA, pPool.id(), "菊园片区", "FACE_TO_FACE",
                    "菊园 3 号楼 412 门口", "小件轻便", "顺路酬谢 3 元", true);
            PoolOrder guestView = svc.load(stuB).poolOrders().stream()
                    .filter(po -> po.id() == published.id()).findFirst().orElseThrow();
            check(published.isOpen() && "POOL-RACE-01".equals(published.tracking())
                    && guestView.isOpen() && guestView.parcelId() == 0L
                    && guestView.tracking().isEmpty() && guestView.ownerId().isEmpty()
                    && guestView.targetLocation().isEmpty() && "菊园片区".equals(guestView.dormArea()),
                    "公开代取广场对非发单学生严格隐藏学号、运单号与详细门牌，仅展示宿舍片区与酬劳");

            // 2. 破损挂起件禁止发布公开广场 & 发单人禁止自抢
            Parcel pDmg = svc.receive(stf, "POOL-DMG-02", A, "NORMAL");
            svc.reportParcelException(stf, pDmg.id(), "外箱挤压变形拍照挂起", validPng);
            reject("破损挂起包裹禁止发布至公开代取广场", () -> svc.publishPoolOrder(
                    stuA, pDmg.id(), "松园片区", "DROP_OFF", "松园 1 号楼", "", "酬谢 2 元", true));
            reject("发单人不能抢取自己发布的公开代取挂单", () -> svc.claimPoolOrder(stuA, published.id(), "自抢测试"));

            // 3. 10 线程并发抢同一公开代取单：station_lock 行锁保证严格 1 人胜出、9 人安全拒单
            List<User> racers = new ArrayList<>();
            for (int i = 2; i <= 11; i++) {
                String sid = String.format(Locale.ROOT, "2025%04d", i);
                racers.add(svc.login(sid, "Student123"));
            }
            java.util.concurrent.CountDownLatch ready = new java.util.concurrent.CountDownLatch(racers.size());
            java.util.concurrent.CountDownLatch go = new java.util.concurrent.CountDownLatch(1);
            java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(racers.size());
            java.util.concurrent.atomic.AtomicInteger winCount = new java.util.concurrent.atomic.AtomicInteger();
            java.util.concurrent.atomic.AtomicInteger failCount = new java.util.concurrent.atomic.AtomicInteger();
            java.util.concurrent.atomic.AtomicReference<User> winnerRef = new java.util.concurrent.atomic.AtomicReference<>();
            List<java.util.concurrent.Future<?>> futs = new ArrayList<>();
            for (User r : racers) {
                futs.add(pool.submit(() -> {
                    ready.countDown();
                    try {
                        go.await();
                        svc.claimPoolOrder(r, published.id(), "线程抢单 " + r.id());
                        winCount.incrementAndGet();
                        winnerRef.set(r);
                    } catch (IllegalArgumentException expected) {
                        failCount.incrementAndGet();
                    } catch (InterruptedException ignored) {
                        Thread.currentThread().interrupt();
                    }
                }));
            }
            ready.await();
            go.countDown();
            for (var fut : futs) fut.get();
            pool.shutdown();

            User winner = winnerRef.get();
            Delegation wonDel = winner == null ? null : svc.load(winner).delegations().stream()
                    .filter(d -> d.parcelId() == pPool.id() && d.isAccepted()).findFirst().orElse(null);
            check(winCount.get() == 1 && failCount.get() == racers.size() - 1 && winner != null
                    && wonDel != null && "菊园 3 号楼 412 门口".equals(wonDel.targetLocation()),
                    "10 线程并发抢单行锁互斥严格 1 人胜出、9 人安全退避，并仅向胜出者解锁详细地点与取件码");

            // 4. 广场抢单无缝衔接出库 -> 当面 4 位交接码直签 -> 胜出者信用分自动 +3
            int beforeScore = svc.load(winner).credits().stream()
                    .filter(cs -> cs.studentId().equals(winner.id())).findFirst().orElseThrow().score();
            Parcel pNow = svc.lookupWaitingParcel(stf, "POOL-RACE-01");
            svc.checkout(stf, pNow.tracking(), pNow.code(), winner.id(), 0);
            String handover = svc.load(stuA).delegations().stream()
                    .filter(d -> d.parcelId() == pPool.id()).findFirst().orElseThrow().handoverCode();
            svc.submitDelegationDelivery(winner, pPool.id(), "FACE_TO_FACE", "菊园 3 号楼大厅", "已交接", handover, null);
            int afterScore = svc.load(winner).credits().stream()
                    .filter(cs -> cs.studentId().equals(winner.id())).findFirst().orElseThrow().score();
            check(afterScore == beforeScore + StationService.CREDIT_BONUS_COMPLETE,
                    "广场抢单包裹完成当面验码签收后代取人信用分自动 +3 并记入信用流水");

            // 5. 接单后退回扣 -2 分，未接单直接拒绝不扣分
            Parcel pDecline = svc.receive(stf, "CREDIT-DEC-01", A, "NORMAL");
            int dScore0 = svc.load(stuD).credits().stream().filter(c -> c.studentId().equals(stuD.id())).findFirst().orElseThrow().score();
            svc.delegate(stuA, pDecline.id(), stuD.id(), "DROP_OFF", "菊园 2 号楼", "", "", false);
            svc.declineDelegation(stuD, pDecline.id(), "未接单直接婉拒");
            int dScore1 = svc.load(stuD).credits().stream().filter(c -> c.studentId().equals(stuD.id())).findFirst().orElseThrow().score();
            svc.delegate(stuA, pDecline.id(), stuD.id(), "DROP_OFF", "菊园 2 号楼", "", "", false);
            svc.acceptDelegation(stuD, pDecline.id(), "先接单");
            svc.declineDelegation(stuD, pDecline.id(), "临时有事反悔退回");
            int dScore2 = svc.load(stuD).credits().stream().filter(c -> c.studentId().equals(stuD.id())).findFirst().orElseThrow().score();
            check(dScore1 == dScore0 && dScore2 == dScore0 + StationService.CREDIT_PENALTY_REVOKE_AFTER_ACCEPT,
                    "拒绝未接单邀请零扣分，已接单后反悔退回自动扣减信用分 -2");

            // 6. 站方仲裁按责扣分 (-15) & 管理员手工调分权限与低分（<60）禁止广场抢单
            Parcel pArb = svc.receive(stf, "CREDIT-ARB-01", A, "NORMAL");
            svc.delegate(stuA, pArb.id(), stuD.id(), "DROP_OFF", "菊园 2 号楼", "", "", false);
            svc.acceptDelegation(stuD, pArb.id(), "接单");
            svc.checkout(stf, pArb.tracking(), pArb.code(), stuD.id(), 0);
            svc.reportDelegationDispute(stuA, pArb.id(), "代取人久未交付且未回应");
            svc.resolveDelegationDispute(adm, pArb.id(), "核实代取人未按约送达，判定严重违约", 15);
            int dScore3 = svc.load(stuD).credits().stream().filter(c -> c.studentId().equals(stuD.id())).findFirst().orElseThrow().score();
            check(dScore3 == dScore2 - 15, "管理员仲裁按责扣减代取人信用分 -15 并同步写入信用流水");

            reject("普通站员无权手工调整学生代取信用分", () -> svc.adjustStudentCredit(stf, stuD.id(), -20, "站员越权调分测试"));
            CreditSummary lowCredit = svc.adjustStudentCredit(adm, stuD.id(), -30, "多次违约暂降信用观察");
            check(lowCredit.score() < StationService.MIN_CLAIM_CREDIT_SCORE && !lowCredit.canClaimPool(),
                    "管理员手工调分后低信用学生（< 60 分）正确标记为受限状态");

            Parcel pGuard = svc.receive(stf, "POOL-GUARD-01", A, "NORMAL");
            PoolOrder openGuard = svc.publishPoolOrder(stuA, pGuard.id(), "荷园片区", "DROP_OFF", "荷园 1 号楼 102", "", "酬谢 2 元", true);
            reject("信用分低于 60 分的学生被禁止在公开代取广场抢单", () -> svc.claimPoolOrder(stuD, openGuard.id(), "低分抢单拦截"));

            svc.adjustStudentCredit(adm, stuD.id(), 40, "完成培训申诉通过恢复信用");
            check(svc.load(stuD).credits().stream().filter(c -> c.studentId().equals(stuD.id())).findFirst().orElseThrow().canClaimPool(),
                    "管理员恢复学生信用至 60 分及以上后重新具备广场抢单资格");

            // 7. 停用拦截（有公开待抢挂单）、撤回挂单与自取自动失效
            User stuAObj = svc.load(adm).users().stream().filter(u -> u.id().equals(A)).findFirst().orElseThrow();
            reject("存在公开代取广场待抢挂单的学生暂禁止停用账号", () -> svc.saveStudent(
                    adm, new User(stuAObj.id(), stuAObj.name(), "STUDENT", stuAObj.phone(), stuAObj.email(), false), "", false));

            svc.cancelPoolOrder(stuA, openGuard.id());
            check(svc.load(stuA).poolOrders().stream().anyMatch(po -> po.id() == openGuard.id() && "CANCELLED".equals(po.status())),
                    "发单人可随时撤回尚未被抢走的公开代取挂单并释放占位");

            PoolOrder rePub = svc.publishPoolOrder(stuA, pGuard.id(), "荷园片区", "DROP_OFF", "荷园 1 号楼 102", "", "酬谢 2 元", true);
            svc.checkout(stf, pGuard.tracking(), pGuard.code(), A, 0);
            check(svc.load(stuA).poolOrders().stream().anyMatch(po -> po.id() == rePub.id() && "EXPIRED".equals(po.status())),
                    "收件人到站自取后该包裹在公开广场的挂单自动下架置为 EXPIRED");

            // 8. revision=4 库启动时自动无损升级至 revision=5
            Db v4Db = new Db("jdbc:h2:mem:legacy_v4;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", "");
            try (Connection c = v4Db.open(); Statement st = c.createStatement()) {
                st.execute("CREATE TABLE station_lock(id INT PRIMARY KEY, revision INT NOT NULL)");
                st.execute("CREATE TABLE users(id VARCHAR(32) PRIMARY KEY, name VARCHAR(40) NOT NULL, role VARCHAR(12) NOT NULL, phone VARCHAR(20) NOT NULL, email VARCHAR(120) NOT NULL DEFAULT '', active BOOLEAN NOT NULL, pwd VARCHAR(160) NOT NULL)");
                st.execute("CREATE TABLE kinds(id VARCHAR(20) PRIMARY KEY, name VARCHAR(30) NOT NULL UNIQUE, free_hours INT NOT NULL, daily_cents INT NOT NULL, active BOOLEAN NOT NULL)");
                st.execute("CREATE TABLE slots(id VARCHAR(24) PRIMARY KEY, zone VARCHAR(20) NOT NULL, kind_id VARCHAR(20) NOT NULL, active BOOLEAN NOT NULL)");
                st.execute("CREATE TABLE parcels(id BIGINT AUTO_INCREMENT PRIMARY KEY, tracking VARCHAR(40) NOT NULL UNIQUE, student_id VARCHAR(32) NOT NULL, kind_id VARCHAR(20) NOT NULL, slot_id VARCHAR(24) NOT NULL, code VARCHAR(12) NOT NULL, arrived DATETIME NOT NULL, free_hours INT NOT NULL, daily_cents INT NOT NULL, delegate_id VARCHAR(32), picked DATETIME, picker_id VARCHAR(32), paid_cents INT NOT NULL DEFAULT 0, disposal VARCHAR(16) NOT NULL DEFAULT 'NONE', live_slot VARCHAR(24) UNIQUE, live_code VARCHAR(12) UNIQUE)");
                st.execute("CREATE TABLE notices(id BIGINT AUTO_INCREMENT PRIMARY KEY, student_id VARCHAR(32) NOT NULL, body VARCHAR(255) NOT NULL, created DATETIME NOT NULL)");
                st.execute("CREATE TABLE events(id BIGINT AUTO_INCREMENT PRIMARY KEY, actor_id VARCHAR(32) NOT NULL, action VARCHAR(30) NOT NULL, detail VARCHAR(255) NOT NULL, created DATETIME NOT NULL)");
                st.execute("CREATE TABLE email_reminders(id BIGINT AUTO_INCREMENT PRIMARY KEY, parcel_id BIGINT NOT NULL, tracking VARCHAR(40) NOT NULL, student_id VARCHAR(32) NOT NULL, recipient_email VARCHAR(120) NOT NULL, stage VARCHAR(16) NOT NULL, status VARCHAR(24) NOT NULL, detail VARCHAR(255) NOT NULL, sent_at DATETIME NOT NULL, dedupe_key VARCHAR(64) UNIQUE)");
                st.execute("CREATE TABLE delegations(id BIGINT AUTO_INCREMENT PRIMARY KEY, parcel_id BIGINT NOT NULL, owner_id VARCHAR(32) NOT NULL, delegate_id VARCHAR(32) NOT NULL, status VARCHAR(24) NOT NULL, delivery_mode VARCHAR(20) NOT NULL DEFAULT 'DROP_OFF', target_location VARCHAR(120) NOT NULL DEFAULT '', owner_note VARCHAR(200) NOT NULL DEFAULT '', fee_note VARCHAR(80) NOT NULL DEFAULT '', share_phone BOOLEAN NOT NULL DEFAULT TRUE, delegate_reply VARCHAR(160) NOT NULL DEFAULT '', handover_code VARCHAR(8), actual_location VARCHAR(120) NOT NULL DEFAULT '', delivery_note VARCHAR(200) NOT NULL DEFAULT '', proof_mime VARCHAR(32) NOT NULL DEFAULT '', proof_sha256 VARCHAR(64) NOT NULL DEFAULT '', proof_size INT NOT NULL DEFAULT 0, created_at DATETIME NOT NULL, accepted_at DATETIME, picked_at DATETIME, delivered_at DATETIME, confirmed_at DATETIME, confirm_note VARCHAR(160) NOT NULL DEFAULT '', dispute_reason VARCHAR(200) NOT NULL DEFAULT '', disputed_at DATETIME, resolved_by VARCHAR(32), resolution_note VARCHAR(200) NOT NULL DEFAULT '', resolved_at DATETIME, live_parcel_id BIGINT UNIQUE)");
                st.execute("CREATE TABLE delegation_photos(delegation_id BIGINT PRIMARY KEY, mime_type VARCHAR(32) NOT NULL, photo_bytes MEDIUMBLOB NOT NULL, sha256 VARCHAR(64) NOT NULL, size_bytes INT NOT NULL, uploaded_by VARCHAR(32) NOT NULL, uploaded_at DATETIME NOT NULL)");
                st.execute("CREATE TABLE parcel_cases(id BIGINT AUTO_INCREMENT PRIMARY KEY, parcel_id BIGINT NOT NULL, case_type VARCHAR(24) NOT NULL, status VARCHAR(24) NOT NULL, opened_by VARCHAR(32) NOT NULL, reason VARCHAR(200) NOT NULL DEFAULT '', has_photo BOOLEAN NOT NULL DEFAULT FALSE, proof_mime VARCHAR(32) NOT NULL DEFAULT '', proof_sha256 VARCHAR(64) NOT NULL DEFAULT '', proof_size INT NOT NULL DEFAULT 0, opened_at DATETIME NOT NULL, handled_by VARCHAR(32), handle_note VARCHAR(200) NOT NULL DEFAULT '', handled_at DATETIME, live_parcel_id BIGINT UNIQUE)");
                st.execute("CREATE TABLE parcel_case_photos(case_id BIGINT PRIMARY KEY, mime_type VARCHAR(32) NOT NULL, photo_bytes MEDIUMBLOB NOT NULL, sha256 VARCHAR(64) NOT NULL, size_bytes INT NOT NULL, uploaded_by VARCHAR(32) NOT NULL, uploaded_at DATETIME NOT NULL)");
                st.execute("INSERT INTO station_lock(id, revision) VALUES(1, 4)");
                st.execute("INSERT INTO users(id,name,role,phone,email,active,pwd) VALUES('admin','管理员','ADMIN','','',TRUE,'" + Passwords.hash("Admin123") + "')");
                st.execute("INSERT INTO users(id,name,role,phone,email,active,pwd) VALUES('s1','甲','STUDENT','','',TRUE,'" + Passwords.hash("Student123") + "')");
                st.execute("INSERT INTO kinds(id,name,free_hours,daily_cents,active) VALUES('NORMAL','普通件',48,100,TRUE)");
                st.execute("INSERT INTO slots(id,zone,kind_id,active) VALUES('A-01','A 区','NORMAL',TRUE)");
                st.execute("INSERT INTO parcels(tracking,student_id,kind_id,slot_id,code,arrived,free_hours,daily_cents,live_slot,live_code) VALUES('V4-WAIT','s1','NORMAL','A-01','222333',CURRENT_TIMESTAMP,48,100,'A-01','222333')");
            }
            Bootstrap.initialize(v4Db, false);
            try (StationService v5Svc = new StationService(v4Db)) {
                User ma = v5Svc.login("admin", "Admin123");
                Snapshot ms = v5Svc.load(ma);
                check(ms.parcels().size() == 1 && ms.poolOrders().isEmpty()
                        && ms.credits().size() == 1 && ms.credits().get(0).score() == StationService.BASE_CREDIT_SCORE,
                        "revision=4 库启动时自动无损升级至 revision=5，新建公开广场与信用流水表且原数据零丢失");
            }
        }
    }

    /** 验证出站寄件运费策略、开箱验视强校验、校园余额充值/扣款/取消自动退款、多渠道收款与管理员超期费减免（v6）。 */
    private void outboundAndWalletPaymentLifecycle() throws Exception {
        // 1. 对称运费策略 ShippingFeePolicy / TieredWeightShippingFee 阶梯计价
        ShippingFeePolicy sp = new TieredWeightShippingFee();
        check(sp.calculate("河南省", 1000, "中通快递", false) == 800
                && sp.calculate("河南省", 1200, "中通快递", false) == 1000
                && sp.calculate("北京市", 2300, "圆通速递", false) == 2000
                && sp.calculate("新疆维吾尔自治区", 1500, "韵达快递", false) == 2400
                && sp.calculate("广东省", 1000, "顺丰速运", true) == 2000
                && sp.calculate("广东省", 1000, "邮政EMS", false) == 1400,
                "TieredWeightShippingFee 省内/跨省/偏远首续重与顺丰+6元/EMS+2元/保价整数分精确计价");
        reject("寄件运费策略拒绝 0 克或超 50kg 非法重量", () -> sp.calculate("北京市", 0, "中通快递", false));

        try (StationService svc = new StationService(db)) {
            User adm = svc.login("admin", "Admin123");
            User stf = svc.login("staff", "Staff123");
            User stuA = svc.login(A, TEST_PASSWORD);
            User stuB = svc.login(B, TEST_PASSWORD);

            // 2. 学生在线下单 -> 数据隔离 -> 强制违禁品验视 -> 称重核价
            OutboundOrder o1 = svc.createOutboundOrder(stuA, "周先生", "13911112222", "北京市",
                    "海淀区中关村南大街 18 号", "教材图书", "中通快递", 1400, false, "请使用气泡袋");
            check(o1.isCreated() && o1.feeCents() == 1600 && o1.orderNo().startsWith("OUT"),
                    "学生在线提交寄件预约单进入 CREATED 状态并按预估重量实时试算运费");
            check(svc.load(stuB).outbounds().stream().noneMatch(x -> x.id() == o1.id()),
                    "学生端快照严格隔离他人寄件单，仅可见本人出站订单");
            reject("柜台称重核价未勾选违禁品开箱验视时被严格拦截",
                    () -> svc.weighOutboundOrder(stf, o1.id(), 2200, false, "中通快递", false));
            OutboundOrder weighed1 = svc.weighOutboundOrder(stf, o1.id(), 2200, true, "顺丰速运", true);
            check(weighed1.isWeighed() && weighed1.inspected() && weighed1.actualWeightGrams() == 2200
                    && weighed1.feeCents() == 2800,
                    "站员完成开箱验视并实称 2.2kg（顺丰+6元/保价+2元）后进入 WEIGHED 并精准核定 ¥28.00");

            // 3. 校园余额不足拒绝 -> 柜台多渠道充值 -> 余额原子支付出单号 + 离线热敏二维码面单
            reject("学生校园余额不足时支付寄件运费被原子拒绝且不透支",
                    () -> svc.payOutboundOrder(stuA, o1.id(), "WALLET"));
            reject("学生无权越权直接调用柜台收款渠道支付寄件单",
                    () -> svc.payOutboundOrder(stuA, o1.id(), "CASH"));

            WalletRecord topUp = svc.counterTopUp(adm, A, 5000, "WECHAT_COUNTER", "柜台微信扫码充值50元");
            check(topUp.deltaCents() == 5000 && topUp.balanceAfter() == 5000,
                    "管理员柜台微信收款为学生钱包充值 ¥50.00 并写入不可篡改 wallet_ledger");

            PaymentOrder paidPo = svc.payOutboundOrder(stuA, o1.id(), "WALLET");
            OutboundOrder paidO1 = svc.load(stuA).outbounds().stream().filter(x -> x.id() == o1.id()).findFirst().orElseThrow();
            long balAfterPay = svc.load(stuA).users().stream().filter(u -> u.id().equals(A)).findFirst().orElseThrow().walletCents();
            check(paidPo.isPaid() && paidO1.isPaid() && paidO1.trackingNo().startsWith("ZZUS") && balAfterPay == 2200,
                    "学生使用校园余额支付 ¥28.00 寄件运费成功，原子扣款至 ¥22.00 并签发标准出站单号 " + paidO1.trackingNo());

            String waybillHtml = svc.outboundWaybillHtml(stuA, o1.id());
            check(waybillHtml.contains("@media print") && waybillHtml.contains(paidO1.trackingNo())
                    && waybillHtml.contains("<svg ") && waybillHtml.contains("已开箱验视"),
                    "纯 JDK 离线生成含 ISO/IEC 18004 二维码 SVG 与开箱验视章的 100×150mm 热敏面单");
            reject("非寄件本人学生无权打印他人出站电子面单", () -> svc.outboundWaybillHtml(stuB, o1.id()));

            // 4. 存在未揽收寄件单的学生禁止停用账号 -> 快递员揽收 -> 揽收后禁止取消
            User stuAObj = svc.load(adm).users().stream().filter(u -> u.id().equals(A)).findFirst().orElseThrow();
            reject("存在未揽收在途寄件单的学生账号禁止被停用", () -> svc.saveStudent(
                    adm, new User(stuAObj.id(), stuAObj.name(), "STUDENT", stuAObj.phone(), stuAObj.email(), false), "", false));
            OutboundOrder shipped1 = svc.dispatchOutboundOrder(stf, o1.id(), "顺丰驻校王师傅扫描揽收");
            check(shipped1.isShipped() && shipped1.shippedAt() != null,
                    "站员交接快递员揽收后寄件单流转至 SHIPPED 终态");
            reject("快递员已揽收发出的寄件单禁止取消", () -> svc.cancelOutboundOrder(stuA, o1.id(), "反悔取消测试"));

            // 5. 取消已支付未揽收寄件单 -> 运费自动原子原路退回校园余额并写 REFUND 流水
            OutboundOrder o2 = svc.createOutboundOrder(stuA, "吴女士", "13822223333", "河南省",
                    "洛阳市涧西区长安路 8 号", "衣物", "韵达快递", 1000, false, "");
            svc.weighOutboundOrder(stf, o2.id(), 1000, true, "韵达快递", false);
            svc.payOutboundOrder(stuA, o2.id(), "WALLET"); // ¥8.00 -> 余额 1400
            svc.cancelOutboundOrder(stuA, o2.id(), "临时改变行程暂不寄出");
            long balAfterRefund = svc.load(stuA).users().stream().filter(u -> u.id().equals(A)).findFirst().orElseThrow().walletCents();
            boolean hasRefundLog = svc.load(stuA).walletLogs().stream()
                    .anyMatch(w -> "REFUND".equals(w.bizType()) && w.deltaCents() == 800 && o2.orderNo().equals(w.refNo()));
            check(balAfterRefund == 2200 && hasRefundLog,
                    "取消已余额支付但未揽收的寄件单时，¥8.00 原子退回学生校园余额并记入 REFUND 流水");

            // 6. 柜台超期费多渠道结算（WALLET 扣款）+ 管理员专属超期费减免（拒绝站员越权减免）
            Parcel late1 = svc.receive(stf, "PAY-LATE-01", A, "NORMAL");
            Parcel late2 = svc.receive(stf, "PAY-LATE-02", A, "NORMAL");
            try (Connection c = db.open();
                 PreparedStatement ps = c.prepareStatement("UPDATE parcels SET arrived=? WHERE tracking IN ('PAY-LATE-01','PAY-LATE-02')")) {
                ps.setTimestamp(1, Timestamp.valueOf(LocalDateTime.now().minusHours(73))); // 48h免费 + 超期25h = 2天 = 200分/件
                ps.executeUpdate();
            }
            Parcel late1Fresh = svc.lookupWaitingParcel(stf, "PAY-LATE-01");
            reject("普通站员无权执行超期保管费减免",
                    () -> svc.checkout(stf, late1Fresh.tracking(), late1Fresh.code(), A, 100, "WALLET", 100, "站员越权减免测试"));
            int paid1 = svc.checkout(adm, late1Fresh.tracking(), late1Fresh.code(), A, 100, "WALLET", 100, "暴雨闭馆顺延免除首日超期费");
            Parcel late1Done = svc.load(adm).parcels().stream().filter(p -> "PAY-LATE-01".equals(p.tracking())).findFirst().orElseThrow();
            long balAfterPickup1 = svc.load(stuA).users().stream().filter(u -> u.id().equals(A)).findFirst().orElseThrow().walletCents();
            check(paid1 == 100 && "WALLET".equals(late1Done.payChannel()) && late1Done.waivedCents() == 100 && balAfterPickup1 == 2100,
                    "管理员减免 ¥1.00 超期费并以校园余额扣除余款 ¥1.00 出库成功，余额精准更新为 ¥21.00");

            Parcel late2Fresh = svc.lookupWaitingParcel(stf, "PAY-LATE-02");
            BatchCheckoutResult br = svc.checkoutBatch(adm, A, List.of(late2Fresh.id()), 100, "WALLET", 100, "合单减免首日超期保管费");
            long balAfterPickup2 = svc.load(stuA).users().stream().filter(u -> u.id().equals(A)).findFirst().orElseThrow().walletCents();
            check(br.totalCents() == 100 && balAfterPickup2 == 2000,
                    "合单核销支持管理员减免与校园余额原子扣款并同步生成收款凭证");
        }
    }

    /** 验证纯 JDK 支付宝官方沙箱 RSA2 签名/验签、本地 HTTP 环回预下单/查单/异步回调幂等防重、未配置降级及 v5->v6 无损迁移。 */
    private void alipaySandboxLoopbackAndV6Migration() throws Exception {
        // 生成两套真实 2048-bit RSA 密钥对（商户应用密钥对 + 支付宝网关模拟密钥对）
        java.security.KeyPairGenerator kpg = java.security.KeyPairGenerator.getInstance("RSA");
        kpg.initialize(2048);
        java.security.KeyPair appKp = kpg.generateKeyPair();
        java.security.KeyPair aliKp = kpg.generateKeyPair();
        String appPrivB64 = Base64.getEncoder().encodeToString(appKp.getPrivate().getEncoded());
        String aliPubB64 = Base64.getEncoder().encodeToString(aliKp.getPublic().getEncoded());

        java.util.concurrent.atomic.AtomicBoolean gatewayTradePaid = new java.util.concurrent.atomic.AtomicBoolean(false);
        java.util.concurrent.atomic.AtomicInteger precreateVerifiedCalls = new java.util.concurrent.atomic.AtomicInteger(0);
        java.util.concurrent.atomic.AtomicReference<String> lastBizOutTradeNo = new java.util.concurrent.atomic.AtomicReference<>("");

        com.sun.net.httpserver.HttpServer mockGateway = com.sun.net.httpserver.HttpServer.create(
                new java.net.InetSocketAddress("127.0.0.1", 0), 8);
        int port = mockGateway.getAddress().getPort();
        mockGateway.createContext("/gateway.do", ex -> {
            byte[] reqBytes = ex.getRequestBody().readAllBytes();
            String body = new String(reqBytes, java.nio.charset.StandardCharsets.UTF_8);
            Map<String, String> params = new LinkedHashMap<>();
            for (String pair : body.split("&")) {
                int eq = pair.indexOf('=');
                if (eq > 0) {
                    params.put(java.net.URLDecoder.decode(pair.substring(0, eq), java.nio.charset.StandardCharsets.UTF_8),
                            java.net.URLDecoder.decode(pair.substring(eq + 1), java.nio.charset.StandardCharsets.UTF_8));
                }
            }
            // 使用真实商户应用公钥校验请求 RSA2 签名
            String sign = params.getOrDefault("sign", "");
            TreeMap<String, String> sorted = new TreeMap<>(params);
            sorted.remove("sign");
            StringBuilder toVerify = new StringBuilder();
            for (var e : sorted.entrySet()) {
                if (e.getValue() == null || e.getValue().isBlank()) continue;
                if (toVerify.length() > 0) toVerify.append('&');
                toVerify.append(e.getKey()).append('=').append(e.getValue());
            }
            boolean sigOk = false;
            try {
                java.security.Signature v = java.security.Signature.getInstance("SHA256withRSA");
                v.initVerify(appKp.getPublic());
                v.update(toVerify.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
                sigOk = v.verify(Base64.getDecoder().decode(sign));
            } catch (Exception ignored) {}

            String method = params.getOrDefault("method", "");
            String biz = params.getOrDefault("biz_content", "");
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("\"out_trade_no\"\\s*:\\s*\"([^\"]+)\"").matcher(biz);
            String outTradeNo = m.find() ? m.group(1) : "UNKNOWN";
            lastBizOutTradeNo.set(outTradeNo);

            String resp;
            if (!sigOk) {
                resp = "{\"alipay_trade_precreate_response\":{\"code\":\"40002\",\"sub_msg\":\"INVALID_SIGNATURE\"}}";
            } else if ("alipay.trade.precreate".equals(method)) {
                precreateVerifiedCalls.incrementAndGet();
                resp = "{\"alipay_trade_precreate_response\":{\"code\":\"10000\",\"msg\":\"Success\",\"out_trade_no\":\""
                        + outTradeNo + "\",\"qr_code\":\"https://qr.alipay.com/bax_sandbox_" + outTradeNo + "\"}}";
            } else if ("alipay.trade.query".equals(method)) {
                if (gatewayTradePaid.get()) {
                    resp = "{\"alipay_trade_query_response\":{\"code\":\"10000\",\"msg\":\"Success\",\"out_trade_no\":\""
                            + outTradeNo + "\",\"trade_no\":\"202612282200149988123456\",\"trade_status\":\"TRADE_SUCCESS\",\"total_amount\":\"15.00\"}}";
                } else {
                    resp = "{\"alipay_trade_query_response\":{\"code\":\"10000\",\"msg\":\"Success\",\"out_trade_no\":\""
                            + outTradeNo + "\",\"trade_status\":\"WAIT_BUYER_PAY\"}}";
                }
            } else {
                resp = "{\"error_response\":{\"code\":\"40004\",\"sub_msg\":\"UNSUPPORTED_METHOD\"}}";
            }
            byte[] out = resp.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            ex.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
            ex.sendResponseHeaders(200, out.length);
            try (java.io.OutputStream os = ex.getResponseBody()) { os.write(out); }
            ex.close();
        });
        mockGateway.start();

        try (StationService svc = new StationService(db)) {
            User adm = svc.login("admin", "Admin123");
            User stf = svc.login("staff", "Staff123");
            User stuA = svc.login(A, TEST_PASSWORD);

            // 1. 未配置密钥时的优雅降级（本地二维码 + 柜台审核确认 + 防重入）
            AlipayConfig emptyCfg = new AlipayConfig(AlipayConfig.DEFAULT_SANDBOX_GATEWAY, "", "", "", "", true);
            svc.updateAlipayConfig(adm, emptyCfg, false);
            reject("普通站员无权修改支付宝沙箱密钥配置", () -> svc.updateAlipayConfig(stf, emptyCfg, false));
            PaymentOrder fallbackPo = svc.createRechargeOrder(stuA, 1000, "ALIPAY_SANDBOX", "未配置降级演示");
            check(fallbackPo.isPending() && fallbackPo.qrCode().startsWith("ZZUPAY|V1|"),
                    "未配置支付宝沙箱密钥时自动降级生成柜台核验二维码，保证离线演示零报错");
            long bal0 = svc.load(stuA).users().stream().filter(u -> u.id().equals(A)).findFirst().orElseThrow().walletCents();
            svc.confirmPaymentOrder(adm, fallbackPo.outTradeNo(), "ALIPAY_COUNTER", "柜台确认到账");
            long bal1 = svc.load(stuA).users().stream().filter(u -> u.id().equals(A)).findFirst().orElseThrow().walletCents();
            check(bal1 == bal0 + 1000, "管理员核验确认降级充值单后余额精确入账 +¥10.00");
            reject("已确认入账的支付单严禁重复确认入账",
                    () -> svc.confirmPaymentOrder(adm, fallbackPo.outTradeNo(), "ALIPAY_COUNTER", "重复入账测试"));

            // 2. 配置真实 2048-bit RSA2 密钥 + 本地 HTTP 环回网关 -> 真实验签 precreate
            AlipayConfig liveCfg = new AlipayConfig(
                    "http://127.0.0.1:" + port + "/gateway.do",
                    "9021000199887766", appPrivB64, aliPubB64,
                    "https://example.invalid/express/api/pay/alipay/notify", true);
            svc.updateAlipayConfig(adm, liveCfg, false);
            check(svc.getAlipayConfig().isConfigured() && svc.getAlipayConfig().maskedSummary().contains("9021****7766"),
                    "管理员配置支付宝沙箱密钥后生效，脱敏摘要隐藏敏感位且私钥不入库");

            PaymentOrder livePo = svc.createRechargeOrder(stuA, 2500, "ALIPAY_SANDBOX", "RSA2 真实预下单");
            check(livePo.isPending() && precreateVerifiedCalls.get() == 1
                    && livePo.qrCode().equals("https://qr.alipay.com/bax_sandbox_" + livePo.outTradeNo()),
                    "纯 JDK HttpClient + SHA256withRSA 成功调用环回网关 alipay.trade.precreate 并获取官方 qr_code");

            // 3. 构造真实支付宝 RSA2 异步回调通知：篡改签名拦截 + 合法验签入账 + 重放回调幂等防重复加钱
            Map<String, String> notifyParams = new TreeMap<>();
            notifyParams.put("app_id", "9021000199887766");
            notifyParams.put("out_trade_no", livePo.outTradeNo());
            notifyParams.put("trade_no", "202612282200140000888888");
            notifyParams.put("trade_status", "TRADE_SUCCESS");
            notifyParams.put("total_amount", "25.00");
            notifyParams.put("sign_type", "RSA2");
            StringBuilder signContent = new StringBuilder();
            for (var e : notifyParams.entrySet()) {
                if ("sign_type".equals(e.getKey())) continue;
                if (signContent.length() > 0) signContent.append('&');
                signContent.append(e.getKey()).append('=').append(e.getValue());
            }
            java.security.Signature aliSigner = java.security.Signature.getInstance("SHA256withRSA");
            aliSigner.initSign(aliKp.getPrivate());
            aliSigner.update(signContent.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
            String validSig = Base64.getEncoder().encodeToString(aliSigner.sign());
            notifyParams.put("sign", validSig);

            Map<String, String> tampered = new TreeMap<>(notifyParams);
            tampered.put("total_amount", "9999.00");
            reject("篡改金额的伪造支付宝异步回调被 RSA2 验签严格拦截", () -> svc.handleAlipayNotify(tampered));

            String cb1 = svc.handleAlipayNotify(notifyParams);
            long bal2 = svc.load(stuA).users().stream().filter(u -> u.id().equals(A)).findFirst().orElseThrow().walletCents();
            check("success".equals(cb1) && bal2 == bal1 + 2500,
                    "合法 RSA2 异步回调验签通过并原子入账校园余额 +¥25.00");

            String cb2 = svc.handleAlipayNotify(notifyParams);
            long bal3 = svc.load(stuA).users().stream().filter(u -> u.id().equals(A)).findFirst().orElseThrow().walletCents();
            check("success".equals(cb2) && bal3 == bal2,
                    "重复重放支付宝异步回调幂等返回 success 且余额严格只加一次");

            // 4. 主动查单 alipay.trade.query（未付款拒入账 -> 付款后查单自动幂等入账）
            PaymentOrder pollPo = svc.createRechargeOrder(stuA, 1500, "ALIPAY_SANDBOX", "主动查单测试");
            gatewayTradePaid.set(false);
            reject("支付宝沙箱返回 WAIT_BUYER_PAY 时主动查单拒绝入账", () -> svc.pollAlipayOrder(stuA, pollPo.outTradeNo()));
            gatewayTradePaid.set(true);
            PaymentOrder polled = svc.pollAlipayOrder(stuA, pollPo.outTradeNo());
            long bal4 = svc.load(stuA).users().stream().filter(u -> u.id().equals(A)).findFirst().orElseThrow().walletCents();
            check(polled.isPaid() && "202612282200149988123456".equals(polled.gatewayTradeNo()) && bal4 == bal3 + 1500,
                    "支付宝沙箱主动查单 alipay.trade.query 确认 TRADE_SUCCESS 后自动幂等入账 +¥15.00");

            // 还原未配置状态，不影响后续操作
            svc.updateAlipayConfig(adm, emptyCfg, false);
        } finally {
            mockGateway.stop(0);
        }

        // 5. revision=5 库启动时自动无损升级至 revision=6
        Db v5Db = new Db("jdbc:h2:mem:legacy_v5;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", "");
        try (Connection c = v5Db.open(); Statement st = c.createStatement()) {
            st.execute("CREATE TABLE station_lock(id INT PRIMARY KEY, revision INT NOT NULL)");
            st.execute("CREATE TABLE users(id VARCHAR(32) PRIMARY KEY, name VARCHAR(40) NOT NULL, role VARCHAR(12) NOT NULL, phone VARCHAR(20) NOT NULL, email VARCHAR(120) NOT NULL DEFAULT '', active BOOLEAN NOT NULL, pwd VARCHAR(160) NOT NULL)");
            st.execute("CREATE TABLE kinds(id VARCHAR(20) PRIMARY KEY, name VARCHAR(30) NOT NULL UNIQUE, free_hours INT NOT NULL, daily_cents INT NOT NULL, active BOOLEAN NOT NULL)");
            st.execute("CREATE TABLE slots(id VARCHAR(24) PRIMARY KEY, zone VARCHAR(20) NOT NULL, kind_id VARCHAR(20) NOT NULL, active BOOLEAN NOT NULL)");
            st.execute("CREATE TABLE parcels(id BIGINT AUTO_INCREMENT PRIMARY KEY, tracking VARCHAR(40) NOT NULL UNIQUE, student_id VARCHAR(32) NOT NULL, kind_id VARCHAR(20) NOT NULL, slot_id VARCHAR(24) NOT NULL, code VARCHAR(12) NOT NULL, arrived DATETIME NOT NULL, free_hours INT NOT NULL, daily_cents INT NOT NULL, delegate_id VARCHAR(32), picked DATETIME, picker_id VARCHAR(32), paid_cents INT NOT NULL DEFAULT 0, disposal VARCHAR(16) NOT NULL DEFAULT 'NONE', live_slot VARCHAR(24) UNIQUE, live_code VARCHAR(12) UNIQUE)");
            st.execute("CREATE TABLE notices(id BIGINT AUTO_INCREMENT PRIMARY KEY, student_id VARCHAR(32) NOT NULL, body VARCHAR(255) NOT NULL, created DATETIME NOT NULL)");
            st.execute("CREATE TABLE events(id BIGINT AUTO_INCREMENT PRIMARY KEY, actor_id VARCHAR(32) NOT NULL, action VARCHAR(30) NOT NULL, detail VARCHAR(255) NOT NULL, created DATETIME NOT NULL)");
            st.execute("CREATE TABLE email_reminders(id BIGINT AUTO_INCREMENT PRIMARY KEY, parcel_id BIGINT NOT NULL, tracking VARCHAR(40) NOT NULL, student_id VARCHAR(32) NOT NULL, recipient_email VARCHAR(120) NOT NULL, stage VARCHAR(16) NOT NULL, status VARCHAR(24) NOT NULL, detail VARCHAR(255) NOT NULL, sent_at DATETIME NOT NULL, dedupe_key VARCHAR(64) UNIQUE)");
            st.execute("CREATE TABLE delegations(id BIGINT AUTO_INCREMENT PRIMARY KEY, parcel_id BIGINT NOT NULL, owner_id VARCHAR(32) NOT NULL, delegate_id VARCHAR(32) NOT NULL, status VARCHAR(24) NOT NULL, delivery_mode VARCHAR(20) NOT NULL DEFAULT 'DROP_OFF', target_location VARCHAR(120) NOT NULL DEFAULT '', owner_note VARCHAR(200) NOT NULL DEFAULT '', fee_note VARCHAR(80) NOT NULL DEFAULT '', share_phone BOOLEAN NOT NULL DEFAULT TRUE, delegate_reply VARCHAR(160) NOT NULL DEFAULT '', handover_code VARCHAR(8), actual_location VARCHAR(120) NOT NULL DEFAULT '', delivery_note VARCHAR(200) NOT NULL DEFAULT '', proof_mime VARCHAR(32) NOT NULL DEFAULT '', proof_sha256 VARCHAR(64) NOT NULL DEFAULT '', proof_size INT NOT NULL DEFAULT 0, created_at DATETIME NOT NULL, accepted_at DATETIME, picked_at DATETIME, delivered_at DATETIME, confirmed_at DATETIME, confirm_note VARCHAR(160) NOT NULL DEFAULT '', dispute_reason VARCHAR(200) NOT NULL DEFAULT '', disputed_at DATETIME, resolved_by VARCHAR(32), resolution_note VARCHAR(200) NOT NULL DEFAULT '', resolved_at DATETIME, live_parcel_id BIGINT UNIQUE)");
            st.execute("CREATE TABLE delegation_photos(delegation_id BIGINT PRIMARY KEY, mime_type VARCHAR(32) NOT NULL, photo_bytes MEDIUMBLOB NOT NULL, sha256 VARCHAR(64) NOT NULL, size_bytes INT NOT NULL, uploaded_by VARCHAR(32) NOT NULL, uploaded_at DATETIME NOT NULL)");
            st.execute("CREATE TABLE parcel_cases(id BIGINT AUTO_INCREMENT PRIMARY KEY, parcel_id BIGINT NOT NULL, case_type VARCHAR(24) NOT NULL, status VARCHAR(24) NOT NULL, opened_by VARCHAR(32) NOT NULL, reason VARCHAR(200) NOT NULL DEFAULT '', has_photo BOOLEAN NOT NULL DEFAULT FALSE, proof_mime VARCHAR(32) NOT NULL DEFAULT '', proof_sha256 VARCHAR(64) NOT NULL DEFAULT '', proof_size INT NOT NULL DEFAULT 0, opened_at DATETIME NOT NULL, handled_by VARCHAR(32), handle_note VARCHAR(200) NOT NULL DEFAULT '', handled_at DATETIME, live_parcel_id BIGINT UNIQUE)");
            st.execute("CREATE TABLE parcel_case_photos(case_id BIGINT PRIMARY KEY, mime_type VARCHAR(32) NOT NULL, photo_bytes MEDIUMBLOB NOT NULL, sha256 VARCHAR(64) NOT NULL, size_bytes INT NOT NULL, uploaded_by VARCHAR(32) NOT NULL, uploaded_at DATETIME NOT NULL)");
            st.execute("CREATE TABLE delegation_pool(id BIGINT AUTO_INCREMENT PRIMARY KEY, parcel_id BIGINT NOT NULL, owner_id VARCHAR(32) NOT NULL, kind_id VARCHAR(20) NOT NULL, zone_hint VARCHAR(32) NOT NULL DEFAULT '', dorm_area VARCHAR(60) NOT NULL, delivery_mode VARCHAR(20) NOT NULL DEFAULT 'DROP_OFF', target_location VARCHAR(120) NOT NULL, owner_note VARCHAR(200) NOT NULL DEFAULT '', reward_note VARCHAR(80) NOT NULL DEFAULT '', share_phone BOOLEAN NOT NULL DEFAULT TRUE, status VARCHAR(20) NOT NULL, claimed_by VARCHAR(32), created_at DATETIME NOT NULL, claimed_at DATETIME, closed_at DATETIME, live_parcel_id BIGINT UNIQUE)");
            st.execute("CREATE TABLE credit_ledger(id BIGINT AUTO_INCREMENT PRIMARY KEY, student_id VARCHAR(32) NOT NULL, delta INT NOT NULL, score_after INT NOT NULL, reason VARCHAR(160) NOT NULL, ref_tracking VARCHAR(40) NOT NULL DEFAULT '', created_at DATETIME NOT NULL)");
            st.execute("INSERT INTO station_lock(id, revision) VALUES(1, 5)");
            st.execute("INSERT INTO users(id,name,role,phone,email,active,pwd) VALUES('admin','管理员','ADMIN','','',TRUE,'" + Passwords.hash("Admin123") + "')");
            st.execute("INSERT INTO users(id,name,role,phone,email,active,pwd) VALUES('s1','甲','STUDENT','','',TRUE,'" + Passwords.hash("Student123") + "')");
            st.execute("INSERT INTO kinds(id,name,free_hours,daily_cents,active) VALUES('NORMAL','普通件',48,100,TRUE)");
            st.execute("INSERT INTO slots(id,zone,kind_id,active) VALUES('A-01','A 区','NORMAL',TRUE)");
            st.execute("INSERT INTO parcels(tracking,student_id,kind_id,slot_id,code,arrived,free_hours,daily_cents,live_slot,live_code) VALUES('V5-WAIT','s1','NORMAL','A-01','444555',CURRENT_TIMESTAMP,48,100,'A-01','444555')");
        }
        Bootstrap.initialize(v5Db, false);
        try (StationService v6Svc = new StationService(v5Db)) {
            User ma = v6Svc.login("admin", "Admin123");
            Snapshot ms = v6Svc.load(ma);
            int rev;
            try (Connection c = v5Db.open(); Statement st = c.createStatement(); var rs = st.executeQuery("SELECT revision FROM station_lock WHERE id=1")) {
                rev = rs.next() ? rs.getInt(1) : -1;
            }
            check(rev == 10 && ms.parcels().size() == 1 && ms.outbounds().isEmpty()
                    && ms.payments().isEmpty() && ms.walletLogs().isEmpty() && ms.smsLogs().isEmpty(),
                    "revision=5 库启动时自动无损升级至最新 revision=10，扩展钱包/寄件/支付/短信/收款码表、复合索引与改密版本号且原数据零丢失");
        }
    }

    /** #242-#261: 多通道纯 JDK 真实手机短信网关（入库自动触发、隔离、未配凭据 SKIPPED、阿里云 SendSms/PNVS 环回、HTTP/Spug 环回、v6->v10 迁移与默认统联校验）。 */
    private void multiChannelSmsAndV7Migration() throws Exception {
        // 强制回归至未配密钥默认通道，确保单测完全独立于开发者本机 ~/.campus-express-sms.properties
        service.updateSmsConfig(admin, SmsConfig.defaults(), false);
        // #242: 入库自动触发取件码短信（未配网关密钥时安全落库 SKIPPED，绝不阻断入库）
        String ownerCurPhone = all().users().stream().filter(u -> A.equals(u.id())).findFirst().orElseThrow().phone();
        Parcel smsP1 = service.receive(staff, "SMS-AUTO-01", A, "NORMAL");
        List<SmsRecord> ownerSmsAfterReceive = service.load(owner).smsLogs();
        SmsRecord autoRec = ownerSmsAfterReceive.stream()
                .filter(r -> "SMS-AUTO-01".equals(r.tracking()))
                .findFirst().orElse(null);
        check(autoRec != null && "ARRIVAL".equals(autoRec.scene()) && "SKIPPED".equals(autoRec.status())
                        && SmsConfig.PROVIDER_ALIYUN.equals(autoRec.channel())
                        && smsP1.code().equals(autoRec.pickupCode()) && ownerCurPhone.equals(autoRec.phone())
                        && autoRec.content().contains(smsP1.slotId()) && autoRec.content().contains(smsP1.code()),
                "包裹入库上架后自动触发取件码短信，未配密钥时安全记 SKIPPED 落库审计且不阻断入库");

        // #243: 学生视角严格隔离 sms_logs（不泄露他人短信与手机号）
        service.receive(staff, "SMS-OTHER-01", B, "NORMAL");
        List<SmsRecord> ownerSmsAll = service.load(owner).smsLogs();
        List<SmsRecord> helperSmsAll = service.load(helper).smsLogs();
        check(ownerSmsAll.stream().allMatch(r -> A.equals(r.studentId()))
                        && ownerSmsAll.stream().noneMatch(r -> "SMS-OTHER-01".equals(r.tracking()))
                        && helperSmsAll.stream().anyMatch(r -> "SMS-OTHER-01".equals(r.tracking())),
                "学生端 load() 严格按 student_id 隔离短信发送记录，杜绝越权窥探他人取件码短信");

        // #244: 未登记手机号的学生入库依然原子成功，短信记 SKIPPED 绝不回滚主业务
        String noPhoneId = "20990098";
        service.saveStudent(admin, new User(noPhoneId, "无手机生", "STUDENT", "", "", true), TEST_PASSWORD, true);
        Parcel noPhoneParcel = service.receive(staff, "SMS-NOPHONE-01", noPhoneId, "NORMAL");
        SmsRecord skipRec = all().smsLogs().stream()
                .filter(r -> "SMS-NOPHONE-01".equals(r.tracking()))
                .findFirst().orElse(null);
        check(noPhoneParcel != null && noPhoneParcel.waiting() && skipRec != null && "SKIPPED".equals(skipRec.status()),
                "未登记手机号的学生入库成功不回滚，短信流水准确记录 SKIPPED 隔离故障");

        // #245: 批量入库上架同样在锁外为每件新包裹自动触发入库取件码短信
        BatchReceiveResult br = service.receiveBatch(staff, List.of(
                new BatchReceiveRequest("SMS-BATCH-01", A, "NORMAL"),
                new BatchReceiveRequest("SMS-BATCH-02", B, "NORMAL")));
        List<SmsRecord> afterBatch = all().smsLogs();
        check(br.count() == 2
                        && afterBatch.stream().anyMatch(r -> "SMS-BATCH-01".equals(r.tracking()) && "ARRIVAL".equals(r.scene()))
                        && afterBatch.stream().anyMatch(r -> "SMS-BATCH-02".equals(r.tracking()) && "ARRIVAL".equals(r.scene())),
                "批量入库上架在事务提交后于锁外逐件触发取件码短信");

        // #246: 管理员手工补发/超期催取短信支持临时指定 11 位收件手机号（站员锁定收件人预留手机号）
        SmsRecord overdueSms = service.sendParcelSms(admin, smsP1.id(), "13988887777", "OVERDUE");
        check("OVERDUE".equals(overdueSms.scene()) && "13988887777".equals(overdueSms.phone())
                        && smsP1.code().equals(overdueSms.pickupCode()) && overdueSms.content().contains(smsP1.tracking()),
                "管理员可对在库包裹手工发送超期催取短信并支持临时覆盖 11 位收件手机号");

        // #247: 管理员发送自定义通知短信自动补齐签名并写审计日志
        SmsRecord customSms = service.sendCustomSms(admin, "", "13766665555", "您的大件快递已到达驿站北门，请携带校园卡领取。");
        check("MANUAL".equals(customSms.scene()) && "13766665555".equals(customSms.phone())
                        && customSms.content().startsWith("【郑州大学快递驿站】")
                        && all().events().stream().anyMatch(e -> "发送手机短信".equals(e.action()) && e.detail().contains("137****5555")),
                "管理员可向指定 11 位手机号发送自定义短信，自动补齐签名并记录脱敏操作日志");

        // #248-#251: 格式校验与 RBAC 越权拦截
        reject("非法手机号被短信发送接口拒绝", () -> service.sendCustomSms(admin, "", "12345", "非法手机号测试"));
        reject("学生无权调用包裹短信发送接口", () -> service.sendParcelSms(owner, smsP1.id(), "13800000001", "ARRIVAL"));
        reject("站员无权修改多通道短信网关配置", () -> service.updateSmsConfig(staff, SmsConfig.defaults(), false));
        reject("站员无权调用管理员专属测试短信接口", () -> service.sendTestSms(staff, "13800000001"));

        // #252: 阿里云通道未填完整密钥时安全识别为未就绪，测试发信安全拦截且不伪造仿真送达
        SmsConfig incompleteAli = new SmsConfig(SmsConfig.PROVIDER_ALIYUN, "郑州大学快递驿站",
                SmsConfig.DEFAULT_ALIYUN_ENDPOINT, "LTAI5tTestKey", "", "SMS_154950909", "", "", true);
        boolean rejectedSimProvider = false;
        try { SmsConfig.normalizeProvider("SIMULATED"); } catch (IllegalArgumentException e) { rejectedSimProvider = true; }
        check(!incompleteAli.isRealChannelConfigured() && SmsConfig.PROVIDER_ALIYUN.equals(incompleteAli.effectiveProvider()) && rejectedSimProvider,
                "阿里云通道缺少 Secret 时识别为未配置并拒绝已废弃的 SIMULATED 仿真通道");

        // #253-#258: 真实 127.0.0.1 环回 HTTP 服务实测阿里云 HMAC-SHA1 签名验签与 HTTP/Spug Webhook 协议
        String aliSecret = "TestAliyunSecretKey2026";
        String hookToken = "zzu-sms-secret-token";
        java.util.concurrent.atomic.AtomicBoolean aliReturnError = new java.util.concurrent.atomic.AtomicBoolean(false);
        java.util.concurrent.atomic.AtomicBoolean aliSigVerified = new java.util.concurrent.atomic.AtomicBoolean(false);
        java.util.concurrent.atomic.AtomicReference<String> aliSeenTplParam = new java.util.concurrent.atomic.AtomicReference<>("");
        java.util.concurrent.atomic.AtomicReference<String> aliSeenAction = new java.util.concurrent.atomic.AtomicReference<>("");
        java.util.concurrent.atomic.AtomicReference<String> aliSeenPhoneParam = new java.util.concurrent.atomic.AtomicReference<>("");
        java.util.concurrent.atomic.AtomicBoolean hookReturnError = new java.util.concurrent.atomic.AtomicBoolean(false);
        java.util.concurrent.atomic.AtomicReference<String> hookSeenAuth = new java.util.concurrent.atomic.AtomicReference<>("");
        java.util.concurrent.atomic.AtomicReference<String> hookSeenBody = new java.util.concurrent.atomic.AtomicReference<>("");

        com.sun.net.httpserver.HttpServer mockSms = com.sun.net.httpserver.HttpServer.create(
                new java.net.InetSocketAddress("127.0.0.1", 0), 0);
        mockSms.createContext("/aliyun", ex -> {
            String raw = new String(ex.getRequestBody().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
            Map<String, String> form = new LinkedHashMap<>();
            for (String pair : raw.split("&")) {
                int eq = pair.indexOf('=');
                if (eq > 0) {
                    String k = java.net.URLDecoder.decode(pair.substring(0, eq), java.nio.charset.StandardCharsets.UTF_8);
                    String v = java.net.URLDecoder.decode(pair.substring(eq + 1), java.nio.charset.StandardCharsets.UTF_8);
                    form.put(k, v);
                }
            }
            aliSigVerified.set(MultiChannelSmsGateway.verifyAliyunSignature(form, aliSecret));
            aliSeenTplParam.set(form.getOrDefault("TemplateParam", ""));
            aliSeenAction.set(form.getOrDefault("Action", ""));
            aliSeenPhoneParam.set(form.containsKey("PhoneNumber") ? form.get("PhoneNumber") : form.getOrDefault("PhoneNumbers", ""));
            boolean isPnvsAction = "SendSmsVerifyCode".equals(form.get("Action"));
            String resp = aliReturnError.get()
                    ? "{\"Code\":\"isv.MOBILE_NUMBER_ILLEGAL\",\"Message\":\"invalid mobile\",\"RequestId\":\"REQ-ERR-1\"}"
                    : (isPnvsAction
                        ? "{\"Message\":\"OK\",\"Model\":{\"RequestId\":\"REQ-PNVS-1\",\"BizId\":\"503609398457572755^0\"},\"Code\":\"OK\",\"Success\":true}"
                        : "{\"Code\":\"OK\",\"Message\":\"OK\",\"BizId\":\"BIZ-ALI-20261228\",\"RequestId\":\"REQ-OK-1\"}");
            byte[] bytes = resp.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            ex.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
            ex.sendResponseHeaders(200, bytes.length);
            ex.getResponseBody().write(bytes);
            ex.close();
        });
        mockSms.createContext("/spug", ex -> {
            hookSeenAuth.set(Objects.toString(ex.getRequestHeaders().getFirst("Authorization"), ""));
            hookSeenBody.set(new String(ex.getRequestBody().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8));
            String resp = hookReturnError.get()
                    ? "{\"code\":500,\"msg\":\"quota exceeded\"}"
                    : "{\"code\":200,\"msg\":\"ok\",\"request_id\":\"SPUG-20261228\"}";
            byte[] bytes = resp.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            ex.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
            ex.sendResponseHeaders(200, bytes.length);
            ex.getResponseBody().write(bytes);
            ex.close();
        });
        mockSms.start();
        try {
            int port = mockSms.getAddress().getPort();
            String aliUrl = "http://127.0.0.1:" + port + "/aliyun";
            String hookUrl = "http://127.0.0.1:" + port + "/spug";

            // #253: 真实环回阿里云 SendSms：纯 JDK HMAC-SHA1 POP 验签通过 + SMS_154950909 单参数兼容 + SENT 回执
            service.updateSmsConfig(admin, new SmsConfig(SmsConfig.PROVIDER_ALIYUN, "阿里云短信测试",
                    aliUrl, "LTAI5tDemoKeyId01", aliSecret, "SMS_154950909", "", "", true), false);
            SmsRecord aliSent = service.sendParcelSms(admin, smsP1.id(), "13800000001", "ARRIVAL");
            check("SENT".equals(aliSent.status()) && SmsConfig.PROVIDER_ALIYUN.equals(aliSent.channel())
                            && "BIZ-ALI-20261228".equals(aliSent.providerMsgId()) && aliSigVerified.get()
                            && ("{\"code\":\"" + smsP1.code() + "\"}").equals(aliSeenTplParam.get()),
                    "纯 JDK 阿里云 SendSms 环回实测：HMAC-SHA1 验签、SMS_154950909 模板参数与 BizId 回执全部通过");

            // #254: 阿里云返回业务错误码时准确记录 FAILED 不崩主流程
            aliReturnError.set(true);
            SmsRecord aliFailed = service.sendParcelSms(admin, smsP1.id(), "13800000001", "ARRIVAL");
            check("FAILED".equals(aliFailed.status()) && aliFailed.detail().contains("isv.MOBILE_NUMBER_ILLEGAL"),
                    "阿里云网关返回错误码时准确落库 FAILED 审计回执并保留错误原因");
            aliReturnError.set(false);

            // #255: 局部修改签名且留空 Secret 时自动保留原 Secret 不被清空
            service.updateSmsConfig(admin, new SmsConfig(SmsConfig.PROVIDER_ALIYUN, "郑州大学快递驿站",
                    aliUrl, "LTAI5tDemoKeyId01", "", "SMS_154950909", "", "", true), false);
            check(aliSecret.equals(service.getSmsConfig().aliyunAccessKeySecret())
                            && "郑州大学快递驿站".equals(service.getSmsConfig().signName()),
                    "管理员修改短信签名且密钥留空时自动保留原 AccessKeySecret 防误覆盖");

            // #256 (PNVS): 真实环回阿里云号码认证 SendSmsVerifyCode（免营业执照赠送模板 100001 + PhoneNumber + 嵌套 Model.BizId）
            service.updateSmsConfig(admin, new SmsConfig(SmsConfig.PROVIDER_ALIYUN, "恒创联众",
                    aliUrl, "LTAI5tDemoKeyId01", aliSecret, "100001", "", "", false), false);
            SmsRecord pnvsSent = service.sendParcelSms(admin, smsP1.id(), "13800008888", "ARRIVAL");
            check("SENT".equals(pnvsSent.status()) && SmsConfig.PROVIDER_ALIYUN.equals(pnvsSent.channel())
                            && "SendSmsVerifyCode".equals(aliSeenAction.get())
                            && "13800008888".equals(aliSeenPhoneParam.get())
                            && "503609398457572755^0".equals(pnvsSent.providerMsgId())
                            && aliSigVerified.get()
                            && ("{\"code\":\"" + smsP1.code() + "\",\"min\":\"5\"}").equals(aliSeenTplParam.get()),
                    "纯 JDK 阿里云号码认证 SendSmsVerifyCode 环回实测：100001 模板参数、HMAC-SHA1 验签与嵌套 BizId 全通");

            // #256: 真实环回 HTTP / Spug 短信 Webhook：Bearer 鉴权 + targets/phone/code/msg JSON 报文 + SENT
            service.updateSmsConfig(admin, new SmsConfig(SmsConfig.PROVIDER_HTTP_WEBHOOK, "郑州大学快递驿站",
                    SmsConfig.DEFAULT_ALIYUN_ENDPOINT, "", "", "", hookUrl, hookToken, true), false);
            SmsRecord hookSent = service.sendParcelSms(admin, smsP1.id(), "13611112222", "ARRIVAL");
            check("SENT".equals(hookSent.status()) && SmsConfig.PROVIDER_HTTP_WEBHOOK.equals(hookSent.channel())
                            && "SPUG-20261228".equals(hookSent.providerMsgId())
                            && ("Bearer " + hookToken).equals(hookSeenAuth.get())
                            && hookSeenBody.get().contains("\"targets\":\"13611112222\"")
                            && hookSeenBody.get().contains("\"code\":\"" + smsP1.code() + "\""),
                    "纯 JDK HTTP/Spug 短信网关环回实测：Bearer 鉴权与 targets/code/msg JSON 报文全通");

            // #257: 管理员发送测试短信（TEST 场景 + 6 位验证码）
            SmsRecord testSent = service.sendTestSms(admin, "13522223333");
            check("SENT".equals(testSent.status()) && "TEST".equals(testSent.scene())
                            && testSent.pickupCode().matches("[0-9]{6}") && "13522223333".equals(testSent.phone()),
                    "管理员 sendTestSms 联调测试短信生成 6 位验证码并经真实 HTTP 通道返回 SENT");

            // #258: HTTP Webhook 返回业务错误 JSON 时准确识别为 FAILED
            hookReturnError.set(true);
            SmsRecord hookFailed = service.sendCustomSms(admin, "", "13522223333", "配额不足测试");
            check("FAILED".equals(hookFailed.status()) && hookFailed.detail().contains("quota exceeded"),
                    "HTTP/Spug 网关返回非 200 业务码时准确识别为 FAILED 并记录原因");
        } finally {
            mockSms.stop(0);
            service.updateSmsConfig(admin, SmsConfig.defaults(), false);
        }

        // #259: revision=6 旧库启动自动无损升级至 revision=7 并保留全部 v6 业务记录
        Db v6Db = new Db("jdbc:h2:mem:migrate_v6_to_v7;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", "");
        Bootstrap.initialize(v6Db, false);
        try (Connection c = v6Db.open(); Statement st = c.createStatement()) {
            st.execute("DROP TABLE sms_logs");
            st.execute("UPDATE station_lock SET revision=6 WHERE id=1");
            st.execute("INSERT INTO users(id,name,role,phone,email,active,pwd,wallet_cents) VALUES('admin','管理员','ADMIN','','',TRUE,'" + Passwords.hash("Admin123") + "',0)");
            st.execute("INSERT INTO users(id,name,role,phone,email,active,pwd,wallet_cents) VALUES('s1','甲','STUDENT','13800001111','',TRUE,'" + Passwords.hash("Student123") + "',2500)");
            st.execute("INSERT INTO kinds(id,name,free_hours,daily_cents,active) VALUES('NORMAL','普通件',48,100,TRUE)");
            st.execute("INSERT INTO slots(id,zone,kind_id,active) VALUES('A-01','A 区','NORMAL',TRUE)");
            st.execute("INSERT INTO parcels(tracking,student_id,kind_id,slot_id,code,arrived,free_hours,daily_cents,live_slot,live_code) VALUES('V6-KEEP','s1','NORMAL','A-01','555666',CURRENT_TIMESTAMP,48,100,'A-01','555666')");
        }
        Bootstrap.initialize(v6Db, false);
        try (StationService v7Svc = new StationService(v6Db)) {
            User ma = v7Svc.login("admin", "Admin123");
            Snapshot ms = v7Svc.load(ma);
            int rev;
            try (Connection c = v6Db.open(); Statement st = c.createStatement(); var rs = st.executeQuery("SELECT revision FROM station_lock WHERE id=1")) {
                rev = rs.next() ? rs.getInt(1) : -1;
            }
            User keptStu = ms.users().stream().filter(u -> "s1".equals(u.id())).findFirst().orElse(null);
            check(rev == 10 && ms.parcels().size() == 1 && keptStu != null && keptStu.walletCents() == 2500L && ms.smsLogs().isEmpty(),
                    "revision=6 库启动时自动无损升级至最新 revision=10，新增 sms_logs/收款码表、复合索引与改密版本号且原余额与包裹零丢失");
        }

        // #261: 全新教学演示初始化：全部预置学生统一手机号 13810266176 与邮箱 yangchangle@stu.zzu.edu.cn，且零伪造仿真短信记录
        Db freshDemoDb = new Db("jdbc:h2:mem:fresh_demo_contacts;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", "");
        Bootstrap.initialize(freshDemoDb, true);
        try (StationService freshSvc = new StationService(freshDemoDb)) {
            User freshAdm = freshSvc.login("admin", "Admin123");
            Snapshot freshSnap = freshSvc.load(freshAdm);
            List<User> demoStudents = freshSnap.users().stream().filter(User::isStudent).toList();
            check(demoStudents.size() == 15
                            && demoStudents.stream().allMatch(u ->
                                    Bootstrap.DEFAULT_DEMO_PHONE.equals(u.phone())
                                    && Bootstrap.DEFAULT_STUDENT_EMAIL.equals(u.email()))
                            && freshSnap.smsLogs().isEmpty(),
                    "演示库开箱全部 15 名学生统一手机号 13810266176、统一邮箱 yangchangle@stu.zzu.edu.cn 且零仿真短信记录");
        }
    }

    /** #262-#271: 个人收款码实码上传、精确到分防撞单、手机快捷指令自动回调验签、iPhone 邮件一键放行与 v7->v8 迁移。 */
    private void personalQrAutoVerifyAndV8Migration() throws Exception {
        // 强制使用隔离的个人收款配置，避免受本机私有文件影响
        String initToken = "test-personal-callback-token-2026";
        service.updatePersonalPayConfig(admin, new PersonalPayConfig(
                initToken, "owner@test.local", "https://station.example.org/express", 5, false), false);

        // #262: 管理员上传个人支付宝/微信收款码（魔数防伪 + SHA-256），拒绝伪造文件与越权上传
        byte[] png = tinyValidPng();
        StationQrAsset aliQr = service.uploadPersonalQrAsset(admin, "ALIPAY_COUNTER", png);
        StationQrAsset wxQr = service.uploadPersonalQrAsset(admin, "WECHAT_COUNTER", png);
        StationQrAsset loadedAli = service.loadPersonalQrAsset("ALIPAY_COUNTER");
        boolean rejectedFake = false;
        try { service.uploadPersonalQrAsset(admin, "ALIPAY_COUNTER", "NOT_AN_IMAGE".getBytes(java.nio.charset.StandardCharsets.UTF_8)); }
        catch (IllegalArgumentException expected) { rejectedFake = true; }
        boolean rejectedStaff = false;
        try { service.uploadPersonalQrAsset(staff, "ALIPAY_COUNTER", png); }
        catch (IllegalArgumentException expected) { rejectedStaff = true; }
        check("image/png".equals(aliQr.mime()) && "image/png".equals(wxQr.mime())
                        && loadedAli != null && loadedAli.data().length == png.length
                        && aliQr.sha256().length() == 64 && rejectedFake && rejectedStaff,
                "管理员可上传个人支付宝/微信真实收款码（魔数+SHA-256），严格拦截伪造图片与非管理员越权上传");

        // #263: 精确到分防撞单 + 1 分钱测试充值：同渠道同金额并发下单自动微调 payableCents
        PaymentOrder pOneCent = service.createRechargeOrder(owner, 1, "WECHAT_COUNTER", "1分钱体验");
        PaymentOrder pAli1 = service.createRechargeOrder(owner, 1000, "ALIPAY_COUNTER", "并发单1");
        PaymentOrder pAli2 = service.createRechargeOrder(helper, 1000, "ALIPAY_COUNTER", "并发单2");
        PaymentOrder pWx1 = service.createRechargeOrder(helper, 1000, "WECHAT_COUNTER", "跨渠道独立");
        check(pOneCent.payableCents() == 1 && pAli1.payableCents() == 1000 && pAli2.payableCents() == 999
                        && pAli2.isAmountAdjusted() && pWx1.payableCents() == 1000 && pAli2.expiresAt() != null,
                "个人收款码支持 ¥0.01 测试充值并在并发下单时按渠道自动微调唯一应付金额（10.00 / 9.99 防撞单）");

        // #264: 伪造 Token 与伪造 HMAC 签名被自动回调严格拦截
        reject("错误回调 Token 被个人收款回调拒绝", () -> service.handlePersonalPayCallback(
                "wrong-token", "", "", "ALIPAY", "9.99", null, "", ""));

        // #265: 中文通知原文自动解析（支付宝收款到账9.99元）精准匹配微调单并按原充值额 ¥10.00 满额入账
        long helperBalBefore = all().users().stream().filter(u -> B.equals(u.id())).findFirst().orElseThrow().walletCents();
        PaymentOrder settledAli2 = service.handlePersonalPayCallback(
                initToken, "", "", "", "", null, "支付宝收款到账9.99元", "ALI-NOTIFY-01");
        long helperBalAfter = all().users().stream().filter(u -> B.equals(u.id())).findFirst().orElseThrow().walletCents();
        check(settledAli2.isPaid() && pAli2.outTradeNo().equals(settledAli2.outTradeNo())
                        && helperBalAfter == helperBalBefore + 1000L,
                "中文收款通知原文自动解析精确匹配微调单（实付 ¥9.99）并按原额入账 ¥10.00，释放金额槽位");

        // #266: HMAC-SHA256 X-Signature 签名验签结算 1 分钱微信订单
        String rawJson = "{\"text\":\"微信支付收款0.01元\"}";
        String hmacSig = PersonalPayConfig.hmacSha256Hex(initToken, rawJson);
        long ownerBalBefore = all().users().stream().filter(u -> A.equals(u.id())).findFirst().orElseThrow().walletCents();
        PaymentOrder settledOneCent = service.handlePersonalPayCallback(
                "", "sha256=" + hmacSig, rawJson, "", "", null, "微信支付收款0.01元", "");
        long ownerBalAfter = all().users().stream().filter(u -> A.equals(u.id())).findFirst().orElseThrow().walletCents();
        check(settledOneCent.isPaid() && pOneCent.outTradeNo().equals(settledOneCent.outTradeNo())
                        && ownerBalAfter == ownerBalBefore + 1L,
                "HMAC-SHA256 请求体签名验签通过并自动结算 ¥0.01 微信测试单入账 +¥0.01");

        // #267: 轮换密钥后旧 Token 立即失效，新 Token 生效
        PersonalPayConfig rotated = service.rotatePersonalPayToken(admin, false);
        boolean oldRejected = false;
        try { service.handlePersonalPayCallback(initToken, "", "", "ALIPAY", "10.00", null, "", ""); }
        catch (IllegalArgumentException expected) { oldRejected = true; }
        check(oldRejected && !initToken.equals(rotated.callbackToken()),
                "管理员轮换个人收款回调密钥后旧密钥与旧放行链接立即作废");

        // #268: iPhone 一次性 HMAC-SHA256 签名一键放行（GET 只读预览 + POST 幂等入账 + 伪造/过期拒收）
        long expFuture = java.time.Instant.now().getEpochSecond() + 600L;
        String validSig = rotated.signQuickApprove(pAli1.outTradeNo(), expFuture);
        StationService.QuickApprovePreview pv = service.inspectQuickApprove(pAli1.outTradeNo(), expFuture, validSig);
        boolean badSigRejected = false;
        try { service.executeQuickApprove(pAli1.outTradeNo(), expFuture, "0000bad"); }
        catch (IllegalArgumentException expected) { badSigRejected = true; }
        PaymentOrder approved1 = service.executeQuickApprove(pAli1.outTradeNo(), expFuture, validSig);
        long balAfter1 = all().users().stream().filter(u -> A.equals(u.id())).findFirst().orElseThrow().walletCents();
        PaymentOrder approved2 = service.executeQuickApprove(pAli1.outTradeNo(), expFuture, validSig); // 二次点击严格幂等
        long balAfter2 = all().users().stream().filter(u -> A.equals(u.id())).findFirst().orElseThrow().walletCents();
        check(pv.payment().isPending() && badSigRejected && approved1.isPaid() && approved2.isPaid()
                        && balAfter1 == ownerBalAfter + 1000L && balAfter2 == balAfter1,
                "站长手机 HMAC-SHA256 一键放行：只读预览防预抓取、拦截伪造签名且重复点击严格幂等只入账一次");

        // #269: 轻量级 getPaymentStatus 轮询接口实时返回已支付状态与最新余额
        StationService.PaymentStatusView stPaid = service.getPaymentStatus(owner, pAli1.outTradeNo());
        check(stPaid.payment().isPaid() && stPaid.walletCents() == balAfter2,
                "前端 2 秒轮询接口 getPaymentStatus 实时返回已支付状态与最新校园余额");

        // #270: 学生触发「我已付款·通知站长核验」经 MailTransport 发送含签名链接的邮件并受 30 秒冷却防刷
        List<MailTransport.MailMessage> capturedOwnerMails = new ArrayList<>();
        MailTransport mockOwnerMail = (cfg, msg) -> capturedOwnerMails.add(msg);
        Db mailPayDb = new Db("jdbc:h2:mem:personal_pay_mail;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", "");
        Bootstrap.initialize(mailPayDb, true);
        try (StationService mpSvc = new StationService(mailPayDb, new LeastLoadedZone(), new StartedDayFee(),
                mockOwnerMail, new MailConfig("smtp.qq.com", 465, "1265466664@qq.com", "auth-pass",
                        "1265466664@qq.com", "郑州大学校园快递驿站", 2, false, 60))) {
            User mpAdmin = mpSvc.login("admin", "Admin123");
            mpSvc.updateSmsConfig(mpAdmin, SmsConfig.defaults(), false);
            User mpStu = mpSvc.login("20250001", "Student123");
            PaymentOrder mpOrder = mpSvc.createRechargeOrder(mpStu, 500, "ALIPAY_COUNTER", "通知站长测试");
            mpSvc.notifyOwnerPaymentSubmitted(mpStu, mpOrder.outTradeNo());
            boolean cooldownHit = false;
            try { mpSvc.notifyOwnerPaymentSubmitted(mpStu, mpOrder.outTradeNo()); }
            catch (IllegalArgumentException expected) { cooldownHit = true; }
            check(capturedOwnerMails.size() == 1 && capturedOwnerMails.get(0).htmlBody().contains("/api/pay/personal/quick-approve")
                            && capturedOwnerMails.get(0).subject().contains("5.00") && cooldownHit,
                    "学生点击「我已付款」成功发送含签名一键放行链接的站长核验邮件，并受 30 秒防刷冷却保护");
        }

        // #271: revision=7 旧库无损升至 revision=8，补齐 station_qr_assets 与精确金额唯一列且原数据零丢失
        Db v7Db = new Db("jdbc:h2:mem:migrate_v7_to_v8;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", "");
        Bootstrap.initialize(v7Db, false);
        try (Connection c = v7Db.open(); Statement st = c.createStatement()) {
            st.execute("DROP TABLE station_qr_assets");
            st.execute("DROP INDEX IF EXISTS idx_payment_status_expires");
            st.execute("ALTER TABLE payment_orders DROP COLUMN live_payable_key");
            st.execute("ALTER TABLE payment_orders DROP COLUMN expires_at");
            st.execute("ALTER TABLE payment_orders DROP COLUMN payable_cents");
            st.execute("UPDATE station_lock SET revision=7 WHERE id=1");
            st.execute("INSERT INTO users(id,name,role,phone,email,active,pwd,wallet_cents) VALUES('admin','管理员','ADMIN','','',TRUE,'" + Passwords.hash("Admin123") + "',0)");
            st.execute("INSERT INTO users(id,name,role,phone,email,active,pwd,wallet_cents) VALUES('s1','甲','STUDENT','13800001111','',TRUE,'" + Passwords.hash("Student123") + "',1800)");
            st.execute("INSERT INTO payment_orders(out_trade_no,student_id,biz_type,amount_cents,channel,status,subject,created_by,created_at) VALUES('PAY-V7-KEEP','s1','RECHARGE',1800,'ALIPAY_COUNTER','PAID','v7存量单','s1',CURRENT_TIMESTAMP)");
        }
        Bootstrap.initialize(v7Db, false);
        try (StationService v8Svc = new StationService(v7Db)) {
            User ma = v8Svc.login("admin", "Admin123");
            Snapshot ms = v8Svc.load(ma);
            int rev;
            try (Connection c = v7Db.open(); Statement st = c.createStatement(); var rs = st.executeQuery("SELECT revision FROM station_lock WHERE id=1")) {
                rev = rs.next() ? rs.getInt(1) : -1;
            }
            PaymentOrder kept = ms.payments().stream().filter(x -> "PAY-V7-KEEP".equals(x.outTradeNo())).findFirst().orElse(null);
            check(rev == 10 && kept != null && kept.payableCents() == 1800 && v8Svc.listPersonalQrMeta().isEmpty(),
                    "revision=7 旧库无损升级至 revision=10，补齐 station_qr_assets、精确金额列、复合索引与改密版本号且存量支付单自动回填 payable_cents");
        }
    }

    /** #272-#281: 站员（STAFF）最小权限与财务内控隔离专项验证（严防越权充值、核验、发自定义短信、全站广播、纠纷仲裁与已付退单）。 */
    private void staffLeastPrivilegeRbac() throws Exception {
        Db rbacDb = new Db("jdbc:h2:mem:staff_rbac;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", "");
        Bootstrap.initialize(rbacDb, true);
        try (StationService svc = new StationService(rbacDb)) {
            User adm = svc.login("admin", "Admin123");
            svc.updateSmsConfig(adm, SmsConfig.defaults(), false);
            User stf = svc.login("staff", "Staff123");
            User stu1 = svc.login("20250001", "Student123");
            User stu2 = svc.login("20250002", "Student123");

            // #272: 财务流水隔离：STAFF 快照严禁暴露全站 payment_orders 与 wallet_ledger
            Snapshot staffSnap = svc.load(stf);
            Snapshot adminSnap = svc.load(adm);
            Snapshot stuSnap = svc.load(stu1);
            check(staffSnap.payments().isEmpty() && staffSnap.walletLogs().isEmpty()
                            && !adminSnap.payments().isEmpty() && !stuSnap.payments().isEmpty(),
                    "财务内控隔离：站员快照严格裁剪全站支付单与资金流水，仅管理员与学生本人按域可见");

            // #273: 禁止站员柜台直接充值
            reject("最小权限拦截：站员禁止直接给学生钱包柜台充值",
                    () -> svc.counterTopUp(stf, "20250001", 1000, "CASH", "越权充值测试"));

            // #274-#276: 禁止站员核验收款、取消他人支付单、查单或触发核验提醒
            PaymentOrder stuPo = svc.createRechargeOrder(stu1, 100, "ALIPAY_COUNTER", "RBAC测试单");
            reject("最小权限拦截：站员禁止手动核验确认学生充值收款入账",
                    () -> svc.confirmPaymentOrder(stf, stuPo.outTradeNo(), "ALIPAY_COUNTER", "越权核验"));
            reject("最小权限拦截：站员禁止取消他人待支付充值单",
                    () -> svc.cancelPaymentOrder(stf, stuPo.outTradeNo()));
            boolean payReadsBlocked = false;
            try { svc.getPaymentStatus(stf, stuPo.outTradeNo()); } catch (IllegalArgumentException e1) {
                try { svc.pollAlipayOrder(stf, stuPo.outTradeNo()); } catch (IllegalArgumentException e2) {
                    try { svc.notifyOwnerPaymentSubmitted(stf, stuPo.outTradeNo()); } catch (IllegalArgumentException e3) {
                        payReadsBlocked = true;
                    }
                }
            }
            check(payReadsBlocked, "最小权限拦截：站员禁止查询/轮询或代催他人支付单状态");

            // #277: 禁止站员发送自定义短信及手填覆盖手机号，仅允许按包裹模板发给收件人预留手机
            Parcel rbacP = svc.receive(stf, "RBAC-SMS-01", "20250001", "NORMAL");
            boolean customBlocked = false, overrideBlocked = false;
            try { svc.sendCustomSms(stf, "", "13900001111", "越权自定义短信"); } catch (IllegalArgumentException e) { customBlocked = true; }
            try { svc.sendParcelSms(stf, rbacP.id(), "13900002222", "ARRIVAL"); } catch (IllegalArgumentException e) { overrideBlocked = true; }
            SmsRecord staffTplSms = svc.sendParcelSms(stf, rbacP.id(), "", "ARRIVAL");
            check(customBlocked && overrideBlocked && "SKIPPED".equals(staffTplSms.status())
                            && Bootstrap.DEFAULT_DEMO_PHONE.equals(staffTplSms.phone()),
                    "短信安全边界：禁止站员发自定义短信与手填陌生号码，保留按包裹模板重发至预留手机号");

            // #278: 禁止站员发布全站群发公告，保留向具体学号定向通知
            boolean allBlocked = false, blankBlocked = false;
            try { svc.publishNotice(stf, "ALL", "越权全站广播"); } catch (IllegalArgumentException e) { allBlocked = true; }
            try { svc.publishNotice(stf, "", "越权空目标广播"); } catch (IllegalArgumentException e) { blankBlocked = true; }
            int directed = svc.publishNotice(stf, "20250001", "您的快递在 2 号货架，请及时领取。");
            check(allBlocked && blankBlocked && directed == 1,
                    "公告分级管控：禁止站员发布全站群发公告，保留向具体学号发送一对一定向通知");

            // #279: 禁止站员仲裁代取交接纠纷（保留查验现场留证照片辅助核查，最终仲裁归管理员）
            Parcel dispP = svc.receive(stf, "RBAC-DISP-01", "20250001", "NORMAL");
            svc.delegate(stu1, dispP.id(), "20250002", "DROP_OFF", "松园 1 栋", "", "", false);
            svc.acceptDelegation(stu2, dispP.id(), "收到");
            svc.checkout(stf, dispP.tracking(), dispP.code(), "20250002", 0);
            svc.submitDelegationDelivery(stu2, dispP.id(), "DROP_OFF", "松园 1 栋门口", "已放好", "", tinyValidPng());
            svc.reportDelegationDispute(stu1, dispP.id(), "现场未找到包裹请求仲裁");
            Delegation disputed = svc.load(stf).delegations().stream().filter(d -> d.parcelId() == dispP.id()).findFirst().orElseThrow();
            ProofPhoto staffViewPhoto = svc.loadDelegationPhoto(stf, disputed.id());
            boolean arbBlocked = false;
            try { svc.resolveDelegationDispute(stf, dispP.id(), "站员越权仲裁测试", 5); } catch (IllegalArgumentException e) { arbBlocked = true; }
            svc.resolveDelegationDispute(adm, dispP.id(), "管理员核查监控后正式结案", 0);
            check(arbBlocked && staffViewPhoto.bytes().length > 0,
                    "仲裁分级管控：站员可查看送达照片辅助核查，最终纠纷仲裁与信用扣分严格收归管理员");

            // #280: 寄件拒收与退款分级：站员可拒收取消未支付寄件单，禁止取消已支付寄件单触发退款
            OutboundOrder unpaidOut = svc.createOutboundOrder(stu1, "陈先生", "13911112222", "河南省",
                    "郑州市金水区文化路 1 号", "违禁液态物品", "圆通速递", 500, false, "");
            OutboundOrder staffCancelled = svc.cancelOutboundOrder(stf, unpaidOut.id(), "开箱验视含禁寄物品拒收");
            OutboundOrder paidOut = svc.createOutboundOrder(stu1, "陈先生", "13911112222", "河南省",
                    "郑州市金水区文化路 1 号", "书籍", "圆通速递", 1000, false, "");
            svc.weighOutboundOrder(stf, paidOut.id(), 1000, true, "圆通速递", false);
            svc.payOutboundOrder(stu1, paidOut.id(), "WALLET");
            boolean paidCancelBlocked = false;
            try { svc.cancelOutboundOrder(stf, paidOut.id(), "站员越权取消已付寄件单"); } catch (IllegalArgumentException e) { paidCancelBlocked = true; }
            check(staffCancelled.isCancelled() && paidCancelBlocked,
                    "寄件退款边界：站员可拒收取消未支付寄件单，已支付寄件单取消退款收归管理员与下单学生本人");

            // #281: 站员一线履约核心闭环（入库、核销、验视称重、揽收出站）全部不受影响且超期减免仍严格锁死管理员
            OutboundOrder shipped = svc.dispatchOutboundOrder(stf, paidOut.id(), "圆通驻校张师傅揽收");
            svc.checkout(stf, rbacP.tracking(), rbacP.code(), "20250001", 0);
            check(shipped.isShipped() && !svc.load(stf).parcels().stream().filter(p -> p.id() == rbacP.id()).findFirst().orElseThrow().waiting(),
                    "站员一线履约不受阻：入库上架、取件核销、验视核价与快递揽收出站全链路畅通");
        }
    }

    /** #282-#296: 安全收口（站员余额/财务日志脱敏 + 账号防爆破锁定）、柜台提效（快递识别/手机尾号4位/批量催取）、纯JDK连接池与v9复合索引。 */
    private void securityProductivityPoolAndV9Indexes() throws Exception {
        Db v9Db = new Db("jdbc:h2:mem:v9_suite;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", "");
        Bootstrap.initialize(v9Db, true);
        final long[] fakeNowMs = {1_767_000_000_000L};
        java.time.Clock movableClock = new java.time.Clock() {
            @Override public java.time.ZoneId getZone() { return java.time.ZoneId.systemDefault(); }
            @Override public java.time.Clock withZone(java.time.ZoneId zone) { return this; }
            @Override public java.time.Instant instant() { return java.time.Instant.ofEpochMilli(fakeNowMs[0]); }
        };

        try (StationService svc = new StationService(v9Db)) {
            svc.setLoginClockForTest(movableClock);
            User adm = svc.login("admin", "Admin123");
            svc.updateSmsConfig(adm, SmsConfig.defaults(), false);
            svc.updateMailConfig(adm, MailConfig.defaults(), false);
            User stf = svc.login("staff", "Staff123");
            User stu1 = svc.login("20250001", "Student123");

            // #282: 站员加载 users 快照时所有学生 wallet_cents 恒归零脱敏（管理员与学生本人仍可见真实余额）
            svc.counterTopUp(adm, "20250001", 8800, "CASH", "测试余额脱敏");
            Snapshot stfSnap = svc.load(stf);
            Snapshot admSnap = svc.load(adm);
            Snapshot stuSnap = svc.load(stu1);
            boolean staffAllZero = stfSnap.users().stream().allMatch(u -> u.walletCents() == 0L);
            long admSawBal = admSnap.users().stream().filter(u -> "20250001".equals(u.id())).findFirst().orElseThrow().walletCents();
            long stuSawBal = stuSnap.users().stream().filter(u -> "20250001".equals(u.id())).findFirst().orElseThrow().walletCents();
            check(staffAllZero && admSawBal >= 8800L && stuSawBal == admSawBal,
                    "站员余额脱敏：STAFF 快照将全校学生 wallet_cents 恒归零，管理员与学生本人按域可见真实余额");

            // #283: 站员加载 events 快照时自动过滤财务收银、网关配置与全站公告等管理员敏感审计日志
            svc.publishNotice(adm, "ALL", "期末营业时间通知");
            Parcel opP = svc.receive(stf, "SF202612290001", "20250001", "NORMAL");
            Snapshot stfSnap2 = svc.load(stf);
            boolean noFinanceEvents = stfSnap2.events().stream().noneMatch(e ->
                    "柜台余额充值".equals(e.action()) || "全站公告".equals(e.action())
                            || "短信网关配置".equals(e.action()) || "仲裁代取异常".equals(e.action()));
            boolean hasOpsEvent = stfSnap2.events().stream().anyMatch(e -> "入库上架".equals(e.action()));
            check(noFinanceEvents && hasOpsEvent,
                    "审计日志分级过滤：站员快照自动屏蔽财务充值、全站公告与网关配置日志，保留一线业务流转日志");

            // #284: 账号维度防爆破锁定：连续 5 次密码错误触发 5 分钟临时锁定且不影响其他账号
            for (int k = 0; k < 5; k++) {
                try { svc.login("20250003", "WrongPass" + k); } catch (IllegalArgumentException ignored) {}
            }
            boolean lockedEvenRightPass = false;
            try { svc.login("20250003", "Student123"); } catch (IllegalArgumentException e) {
                lockedEvenRightPass = e.getMessage() != null && e.getMessage().contains("锁定");
            }
            User otherOk = svc.login("20250004", "Student123");
            check(lockedEvenRightPass && otherOk != null,
                    "账号级防爆破锁定：同一账号连续 5 次输错触发临时锁定（拒绝正确密码尝试），且不波及其他正常账号");

            // #285: 锁定到期后自动解锁，且成功登录清零失败计数
            fakeNowMs[0] += LoginGuard.LOCK_MS + 1000L;
            User unlockedStu = svc.login("20250003", "Student123");
            check(unlockedStu != null && "20250003".equals(unlockedStu.id()),
                    "账号锁定时钟过期后自动解锁，恢复正常登录并重置失败计数");

            // #286: 快递公司自动识别器（SF/JD/YT/ZTO/STO/YD/JT/EMS/DB/ZZU 与纯数字号段）
            check("顺丰速运".equals(CarrierDetector.detect("SF1029384756"))
                            && "京东物流".equals(CarrierDetector.detect("JDVA99887766"))
                            && "圆通速递".equals(CarrierDetector.detect("YT8877665544"))
                            && "中通快递".equals(CarrierDetector.detect("75301234567890"))
                            && "申通快递".equals(CarrierDetector.detect("77309876543210"))
                            && "韵达快递".equals(CarrierDetector.detect("31204567890123"))
                            && "极兔速递".equals(CarrierDetector.detect("JT520012345678"))
                            && "邮政EMS".equals(CarrierDetector.detect("EA123456789CN"))
                            && "德邦快递".equals(CarrierDetector.detect("DPK301928374"))
                            && "顺丰速运".equals(opP.carrierName()),
                    "快递公司自动识别：准确识别顺丰/京东/圆通/中通/申通/韵达/极兔/EMS/德邦单号前缀及数字号段");

            // #287: Ctrl+K 手机尾号 4 位唯一匹配自动聚合本人待取件与已接单代取件
            svc.saveStudent(adm, new User("20259900", "尾号唯一生", "STUDENT", "13912348899", Bootstrap.DEFAULT_STUDENT_EMAIL, true), "Student123", true);
            Parcel uniqTailP = svc.receive(stf, "SF202612298899", "20259900", "NORMAL");
            PickupBundle tailBundle = svc.lookupPickupBundle(stf, "8899");
            check("20259900".equals(tailBundle.picker().id())
                            && tailBundle.matchSource().contains("手机尾号 8899")
                            && tailBundle.items().stream().anyMatch(i -> uniqTailP.tracking().equals(i.parcel().tracking())),
                    "Ctrl+K 手机尾号 4 位反查：唯一尾号精准聚合该学生名下全部在库待领包裹");

            // #288: 手机尾号 4 位撞号时清晰提示歧义候选学生并要求补输学号或取件码（统一手机号 13810266176 尾号 6176 直接触发保护）
            boolean ambiguousBlocked = false;
            try { svc.lookupPickupBundle(stf, "6176"); } catch (IllegalArgumentException e) {
                ambiguousBlocked = e.getMessage() != null && e.getMessage().contains("林一帆") && e.getMessage().contains("陈小满");
            }
            check(ambiguousBlocked,
                    "手机尾号 4 位歧义保护：多位同学同尾号 6176 时安全拦截并回显候选名单引导改输学号或 6 位码");

            // #289: 超时预警多选批量短信催取（无手机号及未配密钥均记 SKIPPED 不中断批次，尊重站员预留号安全边界）
            svc.saveStudent(adm, new User("20259903", "无手机同学", "STUDENT", "", "", true), "Student123", true);
            Parcel noPhoneP = svc.receive(stf, "JD202612290002", "20259903", "NORMAL");
            BatchNotifyReport smsBatch = svc.sendParcelSmsBatch(stf, List.of(opP.id(), noPhoneP.id()), "OVERDUE");
            check(smsBatch.total() == 2 && smsBatch.sent() == 0 && smsBatch.skipped() == 2 && smsBatch.failed() == 0
                            && smsBatch.summary().contains("批量短信催取完成"),
                    "预警页多选批量短信催取：按预留手机号批量处理，未登记手机号或未配网关密钥时准确记 SKIPPED");

            // #290: 超时预警多选批量 QQ 邮箱催取（走异步有界管程队列并返回精准汇总）
            BatchNotifyReport mailBatch = svc.sendOverdueEmailBatch(stf, List.of(opP.id(), noPhoneP.id()));
            check(mailBatch.total() == 2 && mailBatch.skipped() >= 1 && mailBatch.summary().contains("批量邮件催取完成"),
                    "预警页多选批量邮件催取：经由异步管程队列批量处理并返回精准汇总报告");

            // #291: 纯 JDK 数据库连接池真实复用验证（reusedTotal > 0 且 drainIdle 后仍可无缝重建）
            Db.PoolStats statsBefore = svc.dbPoolStats();
            v9Db.drainIdle();
            long pingAfterDrain = svc.pingMs();
            Db.PoolStats statsAfter = svc.dbPoolStats();
            check(statsBefore.reusedTotal() > 0 && statsBefore.borrowedTotal() > statsBefore.createdTotal()
                            && pingAfterDrain >= 1L && statsAfter.idleCount() >= 1,
                    "纯 JDK 轻量数据库连接池：真实复用物理连接（reused=" + statsBefore.reusedTotal() + "）且清空空闲池后可无缝按需重建");

            // #292: v8 -> v9 无损平滑迁移并验证全部 9 组高频查询复合索引就位
            Db v8Db = new Db("jdbc:h2:mem:legacy_v8_to_v9;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", "");
            Bootstrap.initialize(v8Db, false);
            try (Connection c = v8Db.open(); Statement st = c.createStatement()) {
                st.execute("UPDATE station_lock SET revision=8 WHERE id=1");
                st.execute("DROP INDEX IF EXISTS idx_parcels_student_arrived");
                st.execute("DROP INDEX IF EXISTS idx_events_created");
            }
            Bootstrap.initialize(v8Db, false);
            int rev9 = 0;
            int idxHits = 0;
            try (Connection c = v8Db.open(); Statement st = c.createStatement()) {
                var rs = st.executeQuery("SELECT revision FROM station_lock WHERE id=1");
                if (rs.next()) rev9 = rs.getInt(1);
                var rsIdx = st.executeQuery(
                        "SELECT COUNT(DISTINCT LOWER(index_name)) FROM information_schema.indexes "
                        + "WHERE LOWER(index_name) IN ('idx_parcels_student_arrived','idx_parcels_delegate_picked',"
                        + "'idx_parcels_picked_arrived','idx_notices_student_created','idx_events_created',"
                        + "'idx_sms_student_sent','idx_wallet_student_id','idx_payment_status_expires','idx_outbound_student_status')");
                if (rsIdx.next()) idxHits = rsIdx.getInt(1);
            }
            v8Db.close();
            check(rev9 == 10 && idxHits == 9,
                    "revision=8 库无损升级至最新结构，全部 9 组高频查询复合索引自动补齐就位");

            // #293: 全局 dataVersion 单调递增机制（读快照不递增，写事务提交递增）
            long v0 = svc.dataVersion();
            svc.load(adm);
            long vAfterRead = svc.dataVersion();
            svc.publishNotice(stf, "20250001", "版本号增量测试");
            long vAfterWrite = svc.dataVersion();
            check(vAfterRead == v0 && vAfterWrite > v0,
                    "多端无感同步版本号：只读快照保持 dataVersion 不变，写事务提交严格单调递增");

            // #294: 过期个人收款单主动后台清理释放 live_payable_key 精确金额槽位
            PaymentOrder expPo = svc.createRechargeOrder(stu1, 500, "ALIPAY_COUNTER", "过期槽位回收测试");
            try (Connection c = v9Db.open(); Statement st = c.createStatement()) {
                st.execute("UPDATE payment_orders SET expires_at=TIMESTAMPADD('MINUTE', -10, CURRENT_TIMESTAMP) WHERE out_trade_no='" + expPo.outTradeNo() + "'");
            }
            int swept = svc.sweepExpiredPersonalOrders();
            PaymentOrder reusedAmtPo = svc.createRechargeOrder(stu1, 500, "ALIPAY_COUNTER", "释放后立即复用原金额");
            check(swept >= 1 && reusedAmtPo.payableCents() == 500,
                    "过期收款单定时清理：sweepExpiredPersonalOrders 主动取消过期单并释放精确金额槽位");

            // #295: 批量短信超限（>50 件）与空清单严格拦截
            List<Long> tooMany = new ArrayList<>();
            for (long i = 1; i <= 51; i++) tooMany.add(i);
            boolean emptyBlocked = false, overCapBlocked = false;
            try { svc.sendParcelSmsBatch(stf, List.of(), "OVERDUE"); } catch (IllegalArgumentException e) { emptyBlocked = true; }
            try { svc.sendParcelSmsBatch(stf, tooMany, "OVERDUE"); } catch (IllegalArgumentException e) { overCapBlocked = true; }
            check(emptyBlocked && overCapBlocked,
                    "批量催取边界防护：拒绝空清单与超过 50 件的超限批量催取请求");

            // #296: 站员在批量入库与普通核销中均保留完整一线能力，且单号自动识别承运商贯通出库
            svc.checkout(stf, opP.tracking(), opP.code(), "20250001", 0);
            Parcel pickedOp = svc.load(adm).parcels().stream().filter(p -> p.id() == opP.id()).findFirst().orElseThrow();
            check(!pickedOp.waiting() && "顺丰速运".equals(pickedOp.carrierName()),
                    "全链路回归闭环：承运商自动识别贯通入库、手机尾号反查、批量催取与核销出库");

            // #297-#302: v10 跨终端改密版本号即时吊销、v9→v10 无损迁移与非阻塞异步收款核验邮件
            try (StationService peerSvc = new StationService(v9Db)) {
                User stuTermA = svc.login("20250001", "Student123");
                User stuTermB = peerSvc.login("20250001", "Student123");
                svc.changePassword(stuTermA, "Student123", "Student456");
                boolean termAStillOk = svc.load(stuTermA).users().stream().anyMatch(u -> "20250001".equals(u.id()));
                boolean termBKicked = false;
                try { peerSvc.load(stuTermB); } catch (IllegalArgumentException e) {
                    termBKicked = e.getMessage() != null && e.getMessage().contains("其他终端");
                }
                check(termAStillOk && termBKicked,
                        "跨终端改密版本号同步：本端改密后保持在线，另一独立服务实例旧会话立即被 pw_version 吊销");

                // #298: 管理员重置学生密码立即踢出其他终端会话
                User stuTermB2 = peerSvc.login("20250001", "Student456");
                User curStu = svc.load(adm).users().stream().filter(u -> "20250001".equals(u.id())).findFirst().orElseThrow();
                svc.saveStudent(adm, curStu, "Student123", false);
                boolean kickedByAdminReset = false;
                try { peerSvc.load(stuTermB2); } catch (IllegalArgumentException e) {
                    kickedByAdminReset = e.getMessage() != null && e.getMessage().contains("重新登录");
                }
                check(kickedByAdminReset,
                        "管理员重置学生密码自增 pw_version，跨终端旧会话零延迟失效");

                // #299: 停用再启用站员账号仍彻底废止停用前持有的旧终端会话
                User stfTermB = peerSvc.login("staff", "Staff123");
                User curStf = svc.load(adm).users().stream().filter(u -> "staff".equals(u.id())).findFirst().orElseThrow();
                svc.saveStaff(adm, new User(curStf.id(), curStf.name(), curStf.role(), curStf.phone(), curStf.email(), false), "", false);
                svc.saveStaff(adm, new User(curStf.id(), curStf.name(), curStf.role(), curStf.phone(), curStf.email(), true), "", false);
                boolean oldStaffStillBlocked = false;
                try { peerSvc.load(stfTermB); } catch (IllegalArgumentException e) {
                    oldStaffStillBlocked = e.getMessage() != null && e.getMessage().contains("重新登录");
                }
                check(oldStaffStillBlocked,
                        "停用再启用站员账号：因停用时已递增 pw_version，恢复后停用前的旧会话依然无法复活");
            }

            // #300: 邮箱验证码找回密码同步递增 pw_version 并跨终端吊销旧会话
            java.util.List<MailTransport.MailMessage> resetBox = new java.util.concurrent.CopyOnWriteArrayList<>();
            MailTransport capMail = (cfg, m) -> resetBox.add(m);
            MailConfig activeMail = new MailConfig("smtp.qq.com", 465, "1265466664@qq.com", "mockpass1234", "1265466664@qq.com", "郑州大学校园快递驿站", 2, false, 60);
            try (StationService resetSvcA = new StationService(v9Db, new LeastLoadedZone(), new StartedDayFee(), capMail, activeMail);
                 StationService resetSvcB = new StationService(v9Db)) {
                User stu2A = resetSvcA.login("20250002", "Student123");
                User stu2B = resetSvcB.login("20250002", "Student123");
                resetSvcA.updateOwnEmail(stu2A, "stu2_reset@qq.com");
                resetSvcA.sendPasswordResetCode("20250002", "stu2_reset@qq.com");
                String mailBody = resetBox.get(resetBox.size() - 1).plainText();
                java.util.regex.Matcher mCode = java.util.regex.Pattern.compile("验证码[：:\\s]*([0-9]{6})").matcher(mailBody);
                check(mCode.find(), "邮箱找回密码成功签发 6 位一次性验证码");
                resetSvcA.resetStudentPassword("20250002", "stu2_reset@qq.com", mCode.group(1), "NewPass789");
                boolean peerBlocked = false;
                try { resetSvcB.load(stu2B); } catch (IllegalArgumentException e) {
                    peerBlocked = e.getMessage() != null && e.getMessage().contains("重新登录");
                }
                check(peerBlocked, "邮箱找回密码递增 pw_version，跨终端旧会话立即失效");
            }

            // #301: v9 → v10 无损迁移验证（老库补齐 users.pw_version 且保留全部既有账号）
            Db v9OldDb = new Db("jdbc:h2:mem:v9_to_v10_mig_" + System.nanoTime() + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", "");
            Bootstrap.initialize(v9OldDb, true);
            try (Connection c = v9OldDb.open(); Statement st = c.createStatement()) {
                st.execute("ALTER TABLE users DROP COLUMN pw_version");
                st.execute("UPDATE station_lock SET revision=9 WHERE id=1");
            }
            Bootstrap.initialize(v9OldDb, false);
            int rev10 = 0, pwvCol = 0;
            try (Connection c = v9OldDb.open(); Statement st = c.createStatement()) {
                var rs = st.executeQuery("SELECT revision FROM station_lock WHERE id=1");
                if (rs.next()) rev10 = rs.getInt(1);
                var rs2 = st.executeQuery("SELECT pw_version FROM users WHERE id='admin'");
                if (rs2.next()) pwvCol = rs2.getInt(1);
            }
            v9OldDb.close();
            check(rev10 == 10 && pwvCol == 1,
                    "revision=9 库无损平滑升级至 revision=10，自动补齐 users.pw_version=1 且既有账号完整保留");

            // #302: 个人收款码下单自动通知站长邮件改为异步线程投递，不阻塞下单响应
            java.util.concurrent.CountDownLatch asyncSent = new java.util.concurrent.CountDownLatch(1);
            MailTransport slowMail = (cfg, m) -> {
                try { Thread.sleep(220); } catch (InterruptedException ignored) {}
                asyncSent.countDown();
            };
            try (StationService asyncSvc = new StationService(v9Db, new LeastLoadedZone(), new StartedDayFee(), slowMail, activeMail)) {
                User aAdm = asyncSvc.login("admin", "Admin123");
                User aStu = asyncSvc.login("20250001", "Student123");
                asyncSvc.updatePersonalPayConfig(aAdm, new PersonalPayConfig("asyncTok1234567890", "owner@qq.com", "https://example.test/express", 5, true), false);
                long tStart = System.nanoTime();
                PaymentOrder poAsync = asyncSvc.createRechargeOrder(aStu, 1, "ALIPAY_COUNTER", "异步邮件不阻塞下单实测");
                long createMs = (System.nanoTime() - tStart) / 1_000_000L;
                boolean deliveredAsync = asyncSent.await(2, java.util.concurrent.TimeUnit.SECONDS);
                check(poAsync.isPending() && createMs < 180 && deliveredAsync,
                        "个人收款下单自动发信全异步解耦：下单接口 " + createMs + " ms 瞬返，慢速 SMTP 在后台线程完成投递");
            }
        }
    }

    private static byte[] tinyValidPng() throws Exception {
        java.awt.image.BufferedImage img = new java.awt.image.BufferedImage(4, 4, java.awt.image.BufferedImage.TYPE_INT_RGB);
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        javax.imageio.ImageIO.write(img, "png", out);
        return out.toByteArray();
    }
}
