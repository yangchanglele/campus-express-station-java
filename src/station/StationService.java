package station;

import java.lang.ref.WeakReference;
import java.math.BigDecimal;
import java.security.SecureRandom;
import java.sql.*;
import java.time.LocalDateTime;
import java.util.*;

import station.Models.*;
import static station.Sql.*;

/**
 * 窗口和测试共用的业务入口。权限校验、规则判断与写库在此完成，
 * 不依赖界面是否隐藏了按钮，也不相信界面上一次加载的库存和费用。
 */
public final class StationService {
    private final Db db;
    private final SlotStrategy allocation;
    private final FeePolicy fees;
    private final SecureRandom random = new SecureRandom();
    private final List<WeakReference<User>> sessions = new ArrayList<>();

    public StationService(Db db) {
        this(db, new LeastLoadedZone(), new StartedDayFee());
    }

    public StationService(Db db, SlotStrategy allocation, FeePolicy fees) {
        this.db = Objects.requireNonNull(db);
        this.allocation = Objects.requireNonNull(allocation);
        this.fees = Objects.requireNonNull(fees);
    }

    /** 界面预估与柜台结算共用同一策略实例，替换 FeePolicy 时无需改动界面代码。 */
    public int estimateFee(Parcel parcel, LocalDateTime now) {
        Objects.requireNonNull(parcel, "包裹记录不能为空");
        Objects.requireNonNull(now, "计算时刻不能为空");
        return parcel.fee(now, fees);
    }

    public SlotStrategy slotStrategy() { return allocation; }
    public FeePolicy feePolicy() { return fees; }

    /** 检测数据库连通性并返回实测往返耗时（毫秒）；不可达时返回 -1，保持界面层零 java.sql 导入。 */
    public long pingMs() {
        long t0 = System.nanoTime();
        try (Connection c = db.open(); Statement st = c.createStatement(); ResultSet rs = st.executeQuery("SELECT 1")) {
            rs.next();
            return Math.max(1L, Math.round((System.nanoTime() - t0) / 1_000_000.0));
        } catch (SQLException e) {
            return -1L;
        }
    }

    /** User 是值对象。必须用引用相等区分登录凭证和通讯录中内容相同的普通记录。 */
    public User login(String id, String password) {
        String loginId = text(id, "账号", 32);
        require(password != null && !password.isBlank(), "请输入密码");
        User user = transaction(false, c -> {
            User found = first(c, "SELECT id,name,role,phone,active,pwd FROM users WHERE LOWER(id)=LOWER(?)",
                r -> Passwords.verify(password, r.getString("pwd")) ? readUser(r) : null, loginId);
            require(found != null, "账号或密码不正确");
            require(found.active(), "账号已停用，请联系管理员");
            return found;
        });
        synchronized (sessions) {
            sessions.removeIf(ref -> ref.get() == null);
            sessions.add(new WeakReference<>(user));
        }
        return user;
    }

    public void logout(User actor) {
        synchronized (sessions) {
            sessions.removeIf(ref -> ref.get() == null || ref.get() == actor);
        }
    }

    private void invalidateOthers(String id, User keep) {
        synchronized (sessions) {
            sessions.removeIf(ref -> {
                User u = ref.get();
                return u == null || (u != keep && u.id().equalsIgnoreCase(id));
            });
        }
    }

    public void changePassword(User actor, String oldPassword, String newPassword) {
        validatePassword(newPassword);
        as(actor, true, c -> {
            String hash = first(c, "SELECT pwd FROM users WHERE id=?", r -> r.getString(1), actor.id());
            require(oldPassword != null && Passwords.verify(oldPassword, hash), "原密码不正确");
            require(!newPassword.equals(oldPassword), "新密码与原密码相同");
            update(c, "UPDATE users SET pwd=? WHERE id=?", Passwords.hash(newPassword), actor.id());
            log(c, actor, "修改密码", "本人修改登录密码");
            return null;
        });
        invalidateOthers(actor.id(), actor);
    }

    /** 同一读事务内获取页面快照，避免统计页与列表页来自两次不同的刷新。 */
    public Snapshot load(User actor) {
        return as(actor, false, c -> {
            boolean student = actor.isStudent();
            List<User> users = student
                ? list(c, """
                    SELECT id,name,role,CASE WHEN id=? THEN phone ELSE '' END AS phone,active
                    FROM users WHERE active=TRUE AND role='STUDENT' ORDER BY id
                    """, StationService::readUser, actor.id())
                : list(c, "SELECT id,name,role,phone,active FROM users ORDER BY id", StationService::readUser);
            List<Kind> kinds = list(c, "SELECT * FROM kinds ORDER BY id", StationService::readKind);
            List<Slot> slots = student ? List.of() :
                list(c, "SELECT * FROM slots ORDER BY zone,id", StationService::readSlot);
            List<Parcel> parcels = student
                ? list(c, "SELECT * FROM parcels WHERE student_id=? OR delegate_id=? ORDER BY arrived DESC,id DESC",
                       StationService::readParcel, actor.id(), actor.id())
                : list(c, "SELECT * FROM parcels ORDER BY arrived DESC,id DESC", StationService::readParcel);
            List<Notice> notices = student
                ? list(c, "SELECT * FROM notices WHERE student_id=? ORDER BY created DESC,id DESC",
                       StationService::readNotice, actor.id())
                : list(c, "SELECT * FROM notices ORDER BY created DESC,id DESC", StationService::readNotice);
            List<Event> events = student ? List.of() :
                list(c, "SELECT * FROM events ORDER BY created DESC,id DESC", r ->
                    new Event(r.getLong("id"), r.getString("actor_id"), r.getString("action"),
                              r.getString("detail"), time(r, "created")));
            return new Snapshot(users, kinds, slots, parcels, notices, events, now());
        }, "ADMIN", "STAFF", "STUDENT");
    }

    public void saveStudent(User actor, User student, String password, boolean create) {
        require(student != null && "STUDENT".equals(student.role()), "只能维护学生账号");
        String id = identifier(student.id(), "学号", 32);
        String name = text(student.name(), "姓名", 40);
        String phone = trim(student.phone());
        require(phone.isEmpty() || phone.matches("[0-9]{11}"), "手机号应为 11 位数字，未登记时可留空");
        boolean reset = password != null && !password.isBlank();
        if (create || reset) validatePassword(password);
        as(actor, true, c -> {
            User existing = findUser(c, id);
            if (create) {
                require(existing == null, "该学号或账号已存在");
                update(c, "INSERT INTO users(id,name,role,phone,active,pwd) VALUES(?,?,'STUDENT',?,?,?)",
                       id, name, phone, student.active(), Passwords.hash(password));
            } else {
                require(existing != null && existing.role().equals("STUDENT"), "找不到要修改的学生");
                require(existing.id().equals(id), "编辑时请保持原学号");
                if (!student.active()) {
                    require(!exists(c, "SELECT 1 FROM parcels WHERE picked IS NULL AND (student_id=? OR delegate_id=?)",
                                    id, id), "该生尚有待取包裹或代取委托，请先取件或撤销委托");
                }
                update(c, "UPDATE users SET name=?,phone=?,active=? WHERE id=?", name, phone, student.active(), id);
                if (reset) update(c, "UPDATE users SET pwd=? WHERE id=?", Passwords.hash(password), id);
            }
            log(c, actor, create ? "新增学生" : "修改学生",
                id + " · " + name + status(student.active()) + (!create && reset ? " · 已重置密码" : ""));
            return null;
        }, "ADMIN");
        if (!create && (!student.active() || reset)) invalidateOthers(id, null);
    }

    public void saveKind(User actor, Kind kind, boolean create) {
        require(kind != null, "请填写快递类型");
        String id = identifier(kind.id(), "类型编号", 20).toUpperCase(Locale.ROOT);
        String name = text(kind.name(), "类型名称", 30);
        require(kind.freeHours() >= 0 && kind.freeHours() <= 8760, "免费时长应为 0 至 8760 小时");
        require(kind.dailyCents() >= 0 && kind.dailyCents() <= 100000, "日费用应在 0 至 1000 元之间");
        as(actor, true, c -> {
            require(create != exists(c, "SELECT 1 FROM kinds WHERE id=?", id), create ? "类型编号已存在" : "快递类型不存在");
            require(!exists(c, "SELECT 1 FROM kinds WHERE LOWER(name)=LOWER(?) AND id<>?", name, id), "类型名称已存在");
            if (create) {
                update(c, "INSERT INTO kinds(id,name,free_hours,daily_cents,active) VALUES(?,?,?,?,?)",
                       id, name, kind.freeHours(), kind.dailyCents(), kind.active());
            } else {
                if (!kind.active()) require(!exists(c, "SELECT 1 FROM parcels WHERE picked IS NULL AND kind_id=?", id),
                                            "该类型仍有待取包裹，暂不能停用");
                update(c, "UPDATE kinds SET name=?,free_hours=?,daily_cents=?,active=? WHERE id=?",
                       name, kind.freeHours(), kind.dailyCents(), kind.active(), id);
            }
            log(c, actor, create ? "新增类型" : "修改类型", id + " · " + name + " · 免费 " + kind.freeHours()
                + " 小时 · " + yuan(kind.dailyCents()) + " 元/天" + status(kind.active()));
            return null;
        }, "ADMIN");
    }

    public void saveSlot(User actor, Slot slot, boolean create) {
        require(slot != null, "请填写货位信息");
        String id = text(slot.id(), "货位编号", 24).toUpperCase(Locale.ROOT);
        require(id.matches("[\\p{IsHan}A-Z0-9_-]{1,24}"), "货位编号仅支持汉字、字母、数字、下划线和短横线");
        String zone = text(slot.zone(), "分区", 20);
        String type = identifier(slot.kindId(), "类型编号", 20).toUpperCase(Locale.ROOT);
        as(actor, true, c -> {
            Kind kind = findKind(c, type);
            require(kind != null && (kind.active() || !slot.active()), "请为启用的货位选择有效的快递类型");
            if (create) {
                require(!exists(c, "SELECT 1 FROM slots WHERE id=?", id), "货位编号已存在");
                update(c, "INSERT INTO slots(id,zone,kind_id,active) VALUES(?,?,?,?)", id, zone, type, slot.active());
            } else {
                require(exists(c, "SELECT 1 FROM slots WHERE id=?", id), "货位不存在");
                require(!exists(c, "SELECT 1 FROM parcels WHERE live_slot=?", id), "该货位正在使用，出库后才能调整");
                update(c, "UPDATE slots SET zone=?,kind_id=?,active=? WHERE id=?", zone, type, slot.active(), id);
            }
            log(c, actor, create ? "新增货位" : "修改货位", id + " · " + zone + " · " + kind.name() + status(slot.active()));
            return null;
        }, "ADMIN");
    }

    /** 入库和通知必须同成同败。费率存入包裹，后续调价不会追溯到这次入库。 */
    public Parcel receive(User actor, String tracking, String studentId, String kindId) {
        String waybill = trackingId(tracking);
        String recipient = identifier(studentId, "收件人学号", 32);
        String type = identifier(kindId, "类型编号", 20).toUpperCase(Locale.ROOT);
        return as(actor, true, c -> {
            require(!exists(c, "SELECT 1 FROM parcels WHERE tracking=?", waybill), "该运单已登记，不能重复入库");
            User student = activeStudent(c, recipient);
            Kind kind = findKind(c, type);
            require(kind != null && kind.active(), "快递类型不存在或已停用");

            List<Slot> slots = list(c, "SELECT * FROM slots WHERE kind_id=? AND active=TRUE", StationService::readSlot, type);
            Set<String> occupied = new HashSet<>(list(c,
                "SELECT live_slot FROM parcels WHERE live_slot IS NOT NULL AND kind_id=?", r -> r.getString(1), type));
            Slot slot = allocation.choose(type, List.copyOf(slots), Set.copyOf(occupied))
                .orElseThrow(() -> new IllegalArgumentException("没有空闲的" + kind.name() + "货位，请先出库或增加货位"));
            require(slots.contains(slot) && !occupied.contains(slot.id()), "策略返回的货位不可用");
            String code = newCode(c);
            LocalDateTime arrived = now();
            update(c, """
                INSERT INTO parcels(tracking,student_id,kind_id,slot_id,code,arrived,free_hours,daily_cents,live_slot,live_code)
                VALUES(?,?,?,?,?,?,?,?,?,?)
                """, waybill, student.id(), type, slot.id(), code, Timestamp.valueOf(arrived),
                kind.freeHours(), kind.dailyCents(), slot.id(), code);
            notifyStudent(c, student.id(), "包裹 " + waybill + " 已到站，货位 " + slot.id() + "，取件码 " + code
                + "。免费保管 " + kind.freeHours() + " 小时，逾期每天 " + yuan(kind.dailyCents()) + " 元。");
            log(c, actor, "入库上架", waybill + " · 收件人 " + student.id() + " · 货位 " + slot.id());
            return byTracking(c, waybill);
        }, "ADMIN", "STAFF");
    }

    /** 仅收件人可委托或撤销。撤销或改派时立即轮换取件码，旧通知不能继续用于出库。 */
    public void delegate(User actor, long parcelId, String delegateId) {
        as(actor, true, c -> {
            Parcel parcel = first(c, "SELECT * FROM parcels WHERE id=? AND student_id=?",
                                  StationService::readParcel, parcelId, actor.id());
            require(parcel != null, "只能管理本人收件的包裹");
            require(parcel.waiting(), "该包裹已出库，不能变更委托");
            String oldId = parcel.delegateId();
            String nextId = delegateId == null ? null : activeStudent(c, identifier(delegateId, "代取人学号", 32)).id();
            require(!actor.id().equals(nextId), "不能委托本人代取");
            require(!Objects.equals(nextId, oldId), nextId == null ? "当前没有委托" : "该生已是当前代取人");
            String code = oldId == null ? parcel.code() : newCode(c);
            int changed = update(c, "UPDATE parcels SET delegate_id=?,code=?,live_code=? WHERE id=? AND picked IS NULL",
                                 nextId, code, code, parcelId);
            require(changed == 1, "包裹状态已变化，请刷新");
            String label = "包裹 " + parcel.tracking();
            if (oldId != null) notifyStudent(c, oldId, label + " 的代取委托已撤销，原取件码已失效。");
            if (nextId != null) notifyStudent(c, nextId, actor.id() + " 委托你领取" + label
                + "，货位 " + parcel.slotId() + "，取件码 " + code + "。请携带本人学生证。");
            notifyStudent(c, actor.id(), label + (nextId == null ? " 已撤销委托" : " 已委托 " + nextId + " 代取")
                + "，当前取件码 " + code + "。");
            String action = nextId == null ? "撤销委托" : oldId == null ? "委托代取" : "变更代取人";
            log(c, actor, action, parcel.tracking() + " · " + (oldId == null ? "无" : oldId)
                    + " → " + (nextId == null ? "无" : nextId));
            return null;
        }, "STUDENT");
    }

    /** 工作人员现场核验学生证后录入学号。金额须与确认弹窗一致，跨计费边界时退回重试。 */
    public int checkout(User actor, String tracking, String code, String pickerId, int expectedCents) {
        String waybill = trackingId(tracking);
        String picker = identifier(pickerId, "取件人学号", 32);
        String submittedCode = text(code, "取件码", 12);
        return as(actor, true, c -> {
            Parcel parcel = byTracking(c, waybill);
            require(parcel != null, "未找到该运单");
            require(parcel.waiting(), "该包裹已出库，请勿重复操作");
            require(parcel.code().equals(submittedCode), "取件码不正确或已失效");
            String actual = activeStudent(c, picker).id();
            boolean self = actual.equals(parcel.studentId());
            require(parcel.canPickup(actual), "取件人不是收件人，也没有有效委托");
            LocalDateTime picked = now();
            int amount = fees.calculate(parcel.deadline(), picked, parcel.dailyCents());
            require(amount >= 0 && amount == expectedCents, "当前应收 " + yuan(amount) + " 元，请刷新后重新确认");
            int changed = update(c, """
                UPDATE parcels SET picked=?,picker_id=?,paid_cents=?,live_slot=NULL,live_code=NULL
                WHERE id=? AND picked IS NULL
                """, Timestamp.valueOf(picked), actual, amount, parcel.id());
            require(changed == 1, "包裹状态已变化，请刷新");
            String message = "包裹 " + waybill + (self ? " 已由本人领取" : " 已由 " + actual + " 代取")
                + "，实收 " + yuan(amount) + " 元。";
            notifyStudent(c, parcel.studentId(), message);
            if (parcel.delegateId() != null) notifyStudent(c, parcel.delegateId(),
                self ? "包裹 " + waybill + " 已由收件人本人领取，委托结束。" : message);
            log(c, actor, self ? "本人取件" : "代取出库", waybill + " · 取件人 " + actual
                + " · 实收 " + yuan(amount) + " 元 · 释放货位 " + parcel.slotId());
            return amount;
        }, "ADMIN", "STAFF");
    }

    private String newCode(Connection c) throws SQLException {
        for (int trial = 0; trial < 32; trial++) {
            String code = Integer.toString(100000 + random.nextInt(900000));
            if (!exists(c, "SELECT 1 FROM parcels WHERE live_code=?", code)) return code;
        }
        throw new IllegalStateException("暂时无法生成可用取件码，请稍后重试");
    }

    private static void notifyStudent(Connection c, String studentId, String body) throws SQLException {
        update(c, "INSERT INTO notices(student_id,body,created) VALUES(?,?,?)",
               studentId, body, Timestamp.valueOf(now()));
    }

    private static void log(Connection c, User actor, String action, String detail) throws SQLException {
        update(c, "INSERT INTO events(actor_id,action,detail,created) VALUES(?,?,?,?)",
               actor.id(), action, detail, Timestamp.valueOf(now()));
    }

    @FunctionalInterface
    private interface Work<T> { T perform(Connection connection) throws SQLException; }

    private <T> T as(User actor, boolean write, Work<T> work, String... roles) {
        synchronized (sessions) {
            require(actor != null && sessions.stream().anyMatch(ref -> ref.get() == actor), "请先登录");
        }
        return transaction(write, c -> {
            User current = findUser(c, actor.id());
            require(current != null && current.active() && current.role().equals(actor.role()), "账号状态已变化，请重新登录");
            require(roles.length == 0 || Arrays.asList(roles).contains(current.role()), "当前账号无权执行此操作");
            return work.perform(c);
        });
    }

    /**
     * 单站点写事务先锁住同一条记录，使两台终端不能同时分配同一货位或重复出库。
     * 唯一键 live_slot、live_code 和条件更新再提供数据库级保障。读取快照不占用写锁。
     */
    private <T> T transaction(boolean write, Work<T> work) {
        try (Connection c = db.open()) {
            c.setTransactionIsolation(write ? Connection.TRANSACTION_READ_COMMITTED : Connection.TRANSACTION_REPEATABLE_READ);
            c.setAutoCommit(false);
            try {
                if (write && !exists(c, "SELECT id FROM station_lock WHERE id=1 FOR UPDATE"))
                    throw new IllegalStateException("驿站未初始化，请检查数据库");
                T result = work.perform(c);
                c.commit();
                return result;
            } catch (SQLException | RuntimeException e) {
                try { c.rollback(); } catch (SQLException failure) { e.addSuppressed(failure); }
                throw e;
            }
        } catch (SQLException e) {
            String state = Objects.toString(e.getSQLState(), "");
            String hint;
            if (state.startsWith("23")) hint = "数据重复或存在关联限制，请检查编号和名称";
            else if (state.startsWith("40") || e.getErrorCode() == 1205) hint = "驿站繁忙，请刷新后再试";
            else if (state.startsWith("08")) hint = "数据库连接中断，请检查网络并刷新后核对结果";
            else hint = "数据库操作失败，请检查数据库状态并刷新";
            throw new IllegalStateException(hint, e);
        }
    }

    private static User findUser(Connection c, String id) throws SQLException {
        return first(c, "SELECT id,name,role,phone,active FROM users WHERE LOWER(id)=LOWER(?)",
                     StationService::readUser, id);
    }

    private static User activeStudent(Connection c, String id) throws SQLException {
        User user = findUser(c, id);
        require(user != null && user.active() && user.role().equals("STUDENT"), "学号不存在或学生账号已停用");
        return user;
    }

    private static Kind findKind(Connection c, String type) throws SQLException {
        return first(c, "SELECT * FROM kinds WHERE id=?", StationService::readKind, type);
    }

    private static Parcel byTracking(Connection c, String tracking) throws SQLException {
        return first(c, "SELECT * FROM parcels WHERE tracking=?", StationService::readParcel, tracking);
    }

    private static boolean exists(Connection c, String sql, Object... args) throws SQLException {
        return first(c, sql, r -> true, args) != null;
    }

    private static User readUser(ResultSet r) throws SQLException {
        return new User(r.getString("id"), r.getString("name"), r.getString("role"),
                        r.getString("phone"), r.getBoolean("active"));
    }

    private static Slot readSlot(ResultSet r) throws SQLException {
        return new Slot(r.getString("id"), r.getString("zone"), r.getString("kind_id"), r.getBoolean("active"));
    }

    private static Kind readKind(ResultSet r) throws SQLException {
        return new Kind(r.getString("id"), r.getString("name"), r.getInt("free_hours"),
                        r.getInt("daily_cents"), r.getBoolean("active"));
    }

    private static Parcel readParcel(ResultSet r) throws SQLException {
        return new Parcel(r.getLong("id"), r.getString("tracking"), r.getString("student_id"),
                          r.getString("kind_id"), r.getString("slot_id"), r.getString("code"), time(r, "arrived"),
                          r.getInt("free_hours"), r.getInt("daily_cents"), r.getString("delegate_id"), time(r, "picked"),
                          r.getString("picker_id"), r.getInt("paid_cents"));
    }

    private static Notice readNotice(ResultSet r) throws SQLException {
        return new Notice(r.getLong("id"), r.getString("student_id"), r.getString("body"), time(r, "created"));
    }

    private static LocalDateTime time(ResultSet r, String column) throws SQLException {
        Timestamp value = r.getTimestamp(column);
        return value == null ? null : value.toLocalDateTime();
    }

    // 与表中 DATETIME 的秒精度对齐，同一秒内入库、确认和结算按同一标准判断边界。
    private static LocalDateTime now() { return LocalDateTime.now().withNano(0); }

    private static String status(boolean active) { return active ? " · 启用" : " · 停用"; }
    private static String yuan(int cents) { return BigDecimal.valueOf(cents, 2).toPlainString(); }
    private static String trim(String value) { return value == null ? "" : value.strip(); }

    private static String text(String input, String field, int max) {
        String value = trim(input);
        require(!value.isEmpty(), "请填写" + field);
        require(value.length() <= max, field + "不能超过 " + max + " 个字符");
        require(value.codePoints().noneMatch(Character::isISOControl), field + "不能包含控制字符");
        return value;
    }

    private static String identifier(String input, String field, int max) {
        String value = text(input, field, max);
        require(value.matches("[A-Za-z0-9_-]+"), field + "仅支持字母、数字、下划线和短横线");
        return value;
    }

    private static String trackingId(String tracking) {
        return identifier(tracking, "运单号", 40).toUpperCase(Locale.ROOT);
    }

    private static void validatePassword(String password) {
        require(password != null && !password.isBlank() && password.length() >= 6 && password.length() <= 64,
                "密码应为 6 至 64 个字符，不能全为空格");
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new IllegalArgumentException(message);
    }
}
