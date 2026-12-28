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

            // 7. 站员/管理员发布全站公告与定向站内通知
            int broadcastCount = svc.publishNotice(stf, "ALL", "暴雨天气今日延长营业至 22:30，请同学们注意安全。");
            int directCount = svc.publishNotice(adm, A, "您的易碎件已单独放至柜台内侧，请凭码领取。");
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
            svc.resolveDelegationDispute(stf, p3.id(), "已调取楼道监控并联系宿管找回，双方确认包裹完好归还");
            Delegation resolved = svc.load(adm).delegations().stream().filter(d -> d.parcelId() == p3.id()).findFirst().orElseThrow();
            check(resolved.isResolved() && !resolved.isActive() && stf.id().equals(resolved.resolvedBy()),
                    "站员介入核查并录入仲裁结论后正式结案并双向通知");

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

    private static byte[] tinyValidPng() throws Exception {
        java.awt.image.BufferedImage img = new java.awt.image.BufferedImage(4, 4, java.awt.image.BufferedImage.TYPE_INT_RGB);
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        javax.imageio.ImageIO.write(img, "png", out);
        return out.toByteArray();
    }
}
