package station;

import java.sql.*;
import java.time.LocalDateTime;
import java.util.*;
import static station.Sql.*;

/**
 * 只在新建的教学库中插入虚拟记录。结构定义同时用于 H2（MySQL 模式）和 MySQL 8。
 * 启动检查不清库、不重置密码，也不会反复将已取出的示例包裹放回货架；
 * 检测到旧版 revision=1 库时自动平滑补齐 users.email 列与 email_reminders 审计表。
 */
final class Bootstrap {
    private Bootstrap() {}
    private static final int CURRENT_REVISION = 2;

    private static final String EMAIL_REMINDERS_DDL = """
        CREATE TABLE IF NOT EXISTS email_reminders(
            id BIGINT AUTO_INCREMENT PRIMARY KEY,
            parcel_id BIGINT NOT NULL,
            tracking VARCHAR(40) NOT NULL,
            student_id VARCHAR(32) NOT NULL,
            recipient_email VARCHAR(120) NOT NULL,
            stage VARCHAR(16) NOT NULL,
            status VARCHAR(24) NOT NULL,
            detail VARCHAR(255) NOT NULL,
            sent_at DATETIME NOT NULL,
            dedupe_key VARCHAR(64) UNIQUE,
            FOREIGN KEY(parcel_id) REFERENCES parcels(id),
            FOREIGN KEY(student_id) REFERENCES users(id),
            CHECK(stage IN ('DUE_SOON','OVERDUE','MANUAL')),
            CHECK(status IN ('SENT','FAILED','SKIPPED')))
        """;

    private static final String[] SCHEMA = {
        """
        CREATE TABLE IF NOT EXISTS station_lock(
            id INT PRIMARY KEY, revision INT NOT NULL)
        """,
        """
        CREATE TABLE IF NOT EXISTS users(
            id VARCHAR(32) PRIMARY KEY, name VARCHAR(40) NOT NULL, role VARCHAR(12) NOT NULL,
            phone VARCHAR(20) NOT NULL, email VARCHAR(120) NOT NULL DEFAULT '',
            active BOOLEAN NOT NULL, pwd VARCHAR(160) NOT NULL,
            CHECK(role IN ('ADMIN','STAFF','STUDENT')))
        """,
        """
        CREATE TABLE IF NOT EXISTS kinds(
            id VARCHAR(20) PRIMARY KEY, name VARCHAR(30) NOT NULL UNIQUE,
            free_hours INT NOT NULL, daily_cents INT NOT NULL, active BOOLEAN NOT NULL,
            CHECK(free_hours >= 0 AND daily_cents >= 0))
        """,
        """
        CREATE TABLE IF NOT EXISTS slots(
            id VARCHAR(24) PRIMARY KEY, zone VARCHAR(20) NOT NULL, kind_id VARCHAR(20) NOT NULL,
            active BOOLEAN NOT NULL, FOREIGN KEY(kind_id) REFERENCES kinds(id))
        """,
        """
        CREATE TABLE IF NOT EXISTS parcels(
            id BIGINT AUTO_INCREMENT PRIMARY KEY, tracking VARCHAR(40) NOT NULL UNIQUE,
            student_id VARCHAR(32) NOT NULL, kind_id VARCHAR(20) NOT NULL, slot_id VARCHAR(24) NOT NULL,
            code VARCHAR(12) NOT NULL, arrived DATETIME NOT NULL, free_hours INT NOT NULL,
            daily_cents INT NOT NULL, delegate_id VARCHAR(32), picked DATETIME, picker_id VARCHAR(32),
            paid_cents INT NOT NULL DEFAULT 0, live_slot VARCHAR(24) UNIQUE, live_code VARCHAR(12) UNIQUE,
            FOREIGN KEY(student_id) REFERENCES users(id), FOREIGN KEY(delegate_id) REFERENCES users(id),
            FOREIGN KEY(picker_id) REFERENCES users(id), FOREIGN KEY(kind_id) REFERENCES kinds(id),
            FOREIGN KEY(slot_id) REFERENCES slots(id),
            CHECK(free_hours >= 0 AND daily_cents >= 0 AND paid_cents >= 0),
            CHECK(delegate_id IS NULL OR delegate_id <> student_id),
            CHECK((picked IS NULL AND picker_id IS NULL AND live_slot IS NOT NULL AND live_code IS NOT NULL
                     AND live_slot=slot_id AND live_code=code AND paid_cents=0)
               OR (picked IS NOT NULL AND picker_id IS NOT NULL AND picked>=arrived AND live_slot IS NULL
                     AND live_code IS NULL AND (picker_id=student_id OR (delegate_id IS NOT NULL AND picker_id=delegate_id)))))
        """,
        """
        CREATE TABLE IF NOT EXISTS notices(
            id BIGINT AUTO_INCREMENT PRIMARY KEY, student_id VARCHAR(32) NOT NULL,
            body VARCHAR(255) NOT NULL, created DATETIME NOT NULL, FOREIGN KEY(student_id) REFERENCES users(id))
        """,
        """
        CREATE TABLE IF NOT EXISTS events(
            id BIGINT AUTO_INCREMENT PRIMARY KEY, actor_id VARCHAR(32) NOT NULL,
            action VARCHAR(30) NOT NULL, detail VARCHAR(255) NOT NULL, created DATETIME NOT NULL,
            FOREIGN KEY(actor_id) REFERENCES users(id))
        """,
        EMAIL_REMINDERS_DDL
    };

    static void initialize(Db db, boolean demo) throws SQLException {
        try (Connection c = db.open(); Statement st = c.createStatement()) {
            String scope = c.getMetaData().getDatabaseProductName().equals("H2") ? "CURRENT_SCHEMA" : "DATABASE()";
            Integer hasMarker = first(c, "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema="
                    + scope + " AND LOWER(table_name)='station_lock'", r -> r.getInt(1));
            if (hasMarker != null && hasMarker > 0) {
                Integer version = first(c, "SELECT revision FROM station_lock WHERE id=1", r -> r.getInt(1));
                if (version != null && version == CURRENT_REVISION) return;
                if (version != null && version == 1) {
                    migrateV1ToV2(c, st, scope);
                    return;
                }
                if (version != null) throw new SQLException("不支持的驿站库版本：" + version);
            }
            for (String ddl : SCHEMA) st.execute(ddl);
            c.setAutoCommit(false);
            try {
                // 版本行与示例一起提交，示例写入失败不会留下半套数据。
                update(c, "INSERT INTO station_lock(id,revision) VALUES(1,?)", CURRENT_REVISION);
                if (demo) seed(c);
                c.commit();
            } catch (SQLException | RuntimeException e) {
                c.rollback();
                throw e;
            }
        }
    }

    /** 兼容已有 revision=1 教学/云端库：无损补齐 users.email 列与 email_reminders 审计表。 */
    private static void migrateV1ToV2(Connection c, Statement st, String scope) throws SQLException {
        Integer hasEmail = first(c, "SELECT COUNT(*) FROM information_schema.columns WHERE table_schema="
                + scope + " AND LOWER(table_name)='users' AND LOWER(column_name)='email'", r -> r.getInt(1));
        if (hasEmail == null || hasEmail == 0) {
            st.execute("ALTER TABLE users ADD COLUMN email VARCHAR(120) NOT NULL DEFAULT ''");
        }
        st.execute(EMAIL_REMINDERS_DDL);
        c.setAutoCommit(false);
        try {
            update(c, "UPDATE station_lock SET revision=? WHERE id=1", CURRENT_REVISION);
            c.commit();
        } catch (SQLException | RuntimeException e) {
            c.rollback();
            throw e;
        }
    }

    private static void account(Connection c, String id, String name, String role, String email, String pass) throws SQLException {
        update(c, "INSERT INTO users(id,name,role,phone,email,active,pwd) VALUES(?,?,?,'',?,TRUE,?)",
                id, name, role, email == null ? "" : email, Passwords.hash(pass));
    }

    private static String student(int i) { return Integer.toString(20250001 + i % 15); }
    private static final String[] TYPES = {"NORMAL", "FRESH", "LARGE"};
    private static final int[] HOURS = {48, 12, 24}, CENTS = {100, 200, 300};
    private static String slot(String zone, int n) { return zone + "-" + (n < 10 ? "0" : "") + n; }

    private static void seed(Connection c) throws SQLException {
        account(c, "admin", "驿站管理员", "ADMIN", MailConfig.DEFAULT_SENDER, "Admin123");
        account(c, "staff", "值班员", "STAFF", "", "Staff123");
        String[] names = {"林一帆", "陈小满", "周望", "李书宁", "方桐", "郑时雨", "何沐", "王明远", "赵思齐", "许佳", "张秋月", "叶青", "谭晓星", "孙晨", "齐悦"};
        for (int i = 0; i < names.length; i++) {
            String sid = student(i);
            account(c, sid, names[i], "STUDENT", sid + "@stu.zzu.edu.cn", "Student123");
        }
        String[] titles = {"普通件", "生鲜件", "超大件"};
        for (int t = 0; t < 3; t++)
            update(c, "INSERT INTO kinds(id,name,free_hours,daily_cents,active) VALUES(?,?,?,?,TRUE)",
                    TYPES[t], titles[t], HOURS[t], CENTS[t]);
        String[] zones = {"A", "B", "C", "D"};
        int[] capacities = {12, 12, 8, 8};
        for (int z = 0; z < zones.length; z++)
            for (int n = 1; n <= capacities[z]; n++)
                update(c, "INSERT INTO slots(id,zone,kind_id,active) VALUES(?,?,?,TRUE)",
                        slot(zones[z], n), zones[z] + " 区", TYPES[Math.max(0, z - 1)]);

        LocalDateTime now = LocalDateTime.now().withNano(0);
        // 先生成互不重叠的历史记录。四区末尾货位留给这些已结束的短期存放。
        Random rng = new Random(812);
        int history = 0;
        try (PreparedStatement ps = c.prepareStatement("""
                INSERT INTO parcels(tracking,student_id,kind_id,slot_id,code,arrived,free_hours,
                                    daily_cents,picked,picker_id) VALUES(?,?,?,?,?,?,?,?,?,?)
                """)) {
            for (int d = 29; d >= 1; d--) {
                int count = d == 16 ? 0 : 2 + rng.nextInt(10);
                for (int j = 0; j < count; j++) {
                    int z = j % 4, t = Math.max(0, z - 1);
                    String owner = student(history);
                    LocalDateTime in = now.toLocalDate().minusDays(d).atTime(8 + j, rng.nextInt(30));
                    Object[] row = {"HIST" + (80001 + history), owner, TYPES[t], slot(zones[z], capacities[z]),
                            String.valueOf(300001 + history), in, HOURS[t], CENTS[t], in.plusMinutes(70), owner};
                    for (int i = 0; i < row.length; i++) ps.setObject(i + 1, row[i]);
                    ps.addBatch();
                    history++;
                }
            }
            ps.executeBatch();
        }
        int[] ages = {1, 3, 6, 8, 10, 15, 19, 23, 28, 32, 39, 42, 47, 56, 65, 79, 92, 114, 127, 153};
        int[] zone = {0, 2, 1, 3, 0, 2, 1, 0, 3, 1, 2, 0, 3, 1, 2, 0, 1, 2, 0, 3};
        int[] used = new int[4];
        for (int i = 0; i < ages.length; i++) {
            int z = zone[i], t = Math.max(0, z - 1);
            String owner = student(i), helper = i == 1 ? student(0) : null, tracking = "DEMO" + (1001 + i);
            String code = Integer.toString(100000 + rng.nextInt(899999));
            String pos = slot(zones[z], ++used[z]);
            LocalDateTime in = now.minusHours(ages[i]);
            update(c, """
                INSERT INTO parcels(tracking,student_id,kind_id,slot_id,code,arrived,free_hours,daily_cents,
                                    delegate_id,live_slot,live_code) VALUES(?,?,?,?,?,?,?,?,?,?,?)
                """, tracking, owner, TYPES[t], pos, code, in, HOURS[t], CENTS[t], helper, pos, code);
            update(c, "INSERT INTO notices(student_id,body,created) VALUES(?,?,?)", owner,
                    "包裹 " + tracking + " 已到站，货位 " + pos + "，取件码 " + code + "。免费保管 " + HOURS[t] + " 小时。", in);
            update(c, "INSERT INTO events(actor_id,action,detail,created) VALUES('staff','入库上架',?,?)",
                    tracking + " · 收件人 " + owner + " · 货位 " + pos, in);
            if (helper != null) {
                update(c, "INSERT INTO notices(student_id,body,created) VALUES(?,?,?)", helper,
                        owner + " 委托你领取包裹 " + tracking + "，货位 " + pos + "，取件码 " + code + "。", in.plusMinutes(10));
                update(c, "INSERT INTO notices(student_id,body,created) VALUES(?,?,?)", owner,
                        "包裹 " + tracking + " 已委托 " + helper + " 代取。", in.plusMinutes(10));
                update(c, "INSERT INTO events(actor_id,action,detail,created) VALUES(?,?,?,?)",
                        owner, "委托代取", tracking + " · 委托 " + helper, in.plusMinutes(10));
            }
        }
        update(c, "INSERT INTO events(actor_id,action,detail,created) VALUES('admin','示例初始化',?,?)",
                "虚构记录 · 历史出库 " + history + " 件，在库 " + ages.length + " 件", now);
    }
}
