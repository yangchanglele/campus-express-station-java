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
        check(B.equals(first.delegateId()) && service.load(helper).parcels().size() == 1, "委托后代取人可见该包裹");
        reject("不可重复委托同一人", () -> service.delegate(owner, p.id(), B));
        check(service.load(helper).notices().stream().anyMatch(n -> n.body().contains(first.code())) &&
                service.load(other).notices().isEmpty(), "代取通知仅发送给有关学生");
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
    }
}
