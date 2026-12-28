package station;

import javax.imageio.ImageIO;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.security.MessageDigest;
import java.sql.*;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import static station.Sql.*;

/**
 * 只在新建的教学库中插入虚拟记录。结构定义同时用于 H2（MySQL 模式）和 MySQL 8。
 * 启动检查不清库、不重置密码，也不会反复将已取出的示例包裹放回货架；
 * 检测到旧版 revision=1/2 库时自动平滑补齐 users.email、email_reminders 与代取交接留证表。
 */
final class Bootstrap {
    private Bootstrap() {}
    private static final int CURRENT_REVISION = 10;

    /** 高频查询复合索引清单（兼容 H2 与 MySQL 8.0，由 v9 无损迁移与新库初始化共同保障）。 */
    private static final String[][] PERFORMANCE_INDEXES = {
        {"idx_parcels_student_arrived", "parcels", "student_id, arrived"},
        {"idx_parcels_delegate_picked", "parcels", "delegate_id, picked"},
        {"idx_parcels_picked_arrived", "parcels", "picked, arrived"},
        {"idx_notices_student_created", "notices", "student_id, created"},
        {"idx_events_created", "events", "created"},
        {"idx_sms_student_sent", "sms_logs", "student_id, sent_at"},
        {"idx_wallet_student_id", "wallet_ledger", "student_id, id"},
        {"idx_payment_status_expires", "payment_orders", "status, expires_at"},
        {"idx_outbound_student_status", "outbound_orders", "student_id, status"}
    };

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

    private static final String DELEGATIONS_DDL = """
        CREATE TABLE IF NOT EXISTS delegations(
            id BIGINT AUTO_INCREMENT PRIMARY KEY,
            parcel_id BIGINT NOT NULL,
            owner_id VARCHAR(32) NOT NULL,
            delegate_id VARCHAR(32) NOT NULL,
            status VARCHAR(24) NOT NULL,
            delivery_mode VARCHAR(20) NOT NULL DEFAULT 'DROP_OFF',
            target_location VARCHAR(120) NOT NULL DEFAULT '',
            owner_note VARCHAR(200) NOT NULL DEFAULT '',
            fee_note VARCHAR(80) NOT NULL DEFAULT '',
            share_phone BOOLEAN NOT NULL DEFAULT TRUE,
            delegate_reply VARCHAR(160) NOT NULL DEFAULT '',
            handover_code VARCHAR(8),
            actual_location VARCHAR(120) NOT NULL DEFAULT '',
            delivery_note VARCHAR(200) NOT NULL DEFAULT '',
            proof_mime VARCHAR(32) NOT NULL DEFAULT '',
            proof_sha256 VARCHAR(64) NOT NULL DEFAULT '',
            proof_size INT NOT NULL DEFAULT 0,
            created_at DATETIME NOT NULL,
            accepted_at DATETIME,
            picked_at DATETIME,
            delivered_at DATETIME,
            confirmed_at DATETIME,
            confirm_note VARCHAR(160) NOT NULL DEFAULT '',
            dispute_reason VARCHAR(200) NOT NULL DEFAULT '',
            disputed_at DATETIME,
            resolved_by VARCHAR(32),
            resolution_note VARCHAR(200) NOT NULL DEFAULT '',
            resolved_at DATETIME,
            live_parcel_id BIGINT UNIQUE,
            FOREIGN KEY(parcel_id) REFERENCES parcels(id),
            FOREIGN KEY(owner_id) REFERENCES users(id),
            FOREIGN KEY(delegate_id) REFERENCES users(id),
            FOREIGN KEY(resolved_by) REFERENCES users(id),
            CHECK(owner_id <> delegate_id),
            CHECK(delivery_mode IN ('DROP_OFF','FACE_TO_FACE')),
            CHECK(status IN ('PENDING_ACCEPT','ACCEPTED','PICKED','DELIVERED','CONFIRMED','DISPUTED','RESOLVED','DECLINED','CANCELLED','SELF_PICKED')),
            CHECK((status IN ('PENDING_ACCEPT','ACCEPTED','PICKED','DELIVERED','DISPUTED') AND live_parcel_id = parcel_id)
               OR (status IN ('CONFIRMED','RESOLVED','DECLINED','CANCELLED','SELF_PICKED') AND live_parcel_id IS NULL)))
        """;

    private static final String DELEGATION_PHOTOS_DDL = """
        CREATE TABLE IF NOT EXISTS delegation_photos(
            delegation_id BIGINT PRIMARY KEY,
            mime_type VARCHAR(32) NOT NULL,
            photo_bytes MEDIUMBLOB NOT NULL,
            sha256 VARCHAR(64) NOT NULL,
            size_bytes INT NOT NULL,
            uploaded_by VARCHAR(32) NOT NULL,
            uploaded_at DATETIME NOT NULL,
            FOREIGN KEY(delegation_id) REFERENCES delegations(id),
            FOREIGN KEY(uploaded_by) REFERENCES users(id),
            CHECK(size_bytes > 0 AND size_bytes <= 524288))
        """;

    private static final String PARCEL_CASES_DDL = """
        CREATE TABLE IF NOT EXISTS parcel_cases(
            id BIGINT AUTO_INCREMENT PRIMARY KEY,
            parcel_id BIGINT NOT NULL,
            case_type VARCHAR(24) NOT NULL,
            status VARCHAR(24) NOT NULL,
            opened_by VARCHAR(32) NOT NULL,
            reason VARCHAR(200) NOT NULL DEFAULT '',
            has_photo BOOLEAN NOT NULL DEFAULT FALSE,
            proof_mime VARCHAR(32) NOT NULL DEFAULT '',
            proof_sha256 VARCHAR(64) NOT NULL DEFAULT '',
            proof_size INT NOT NULL DEFAULT 0,
            opened_at DATETIME NOT NULL,
            handled_by VARCHAR(32),
            handle_note VARCHAR(200) NOT NULL DEFAULT '',
            handled_at DATETIME,
            live_parcel_id BIGINT UNIQUE,
            FOREIGN KEY(parcel_id) REFERENCES parcels(id),
            FOREIGN KEY(opened_by) REFERENCES users(id),
            FOREIGN KEY(handled_by) REFERENCES users(id),
            CHECK(case_type IN ('RETURN_REQUEST','DAMAGE_HOLD','STALE_CLEAR')),
            CHECK(status IN ('OPEN','APPROVED_RETURNED','RESOLVED_RELEASED','CLEARED','CANCELLED')),
            CHECK((status = 'OPEN' AND live_parcel_id = parcel_id)
               OR (status <> 'OPEN' AND live_parcel_id IS NULL)))
        """;

    private static final String PARCEL_CASE_PHOTOS_DDL = """
        CREATE TABLE IF NOT EXISTS parcel_case_photos(
            case_id BIGINT PRIMARY KEY,
            mime_type VARCHAR(32) NOT NULL,
            photo_bytes MEDIUMBLOB NOT NULL,
            sha256 VARCHAR(64) NOT NULL,
            size_bytes INT NOT NULL,
            uploaded_by VARCHAR(32) NOT NULL,
            uploaded_at DATETIME NOT NULL,
            FOREIGN KEY(case_id) REFERENCES parcel_cases(id),
            FOREIGN KEY(uploaded_by) REFERENCES users(id),
            CHECK(size_bytes > 0 AND size_bytes <= 524288))
        """;

    private static final String DELEGATION_POOL_DDL = """
        CREATE TABLE IF NOT EXISTS delegation_pool(
            id BIGINT AUTO_INCREMENT PRIMARY KEY,
            parcel_id BIGINT NOT NULL,
            owner_id VARCHAR(32) NOT NULL,
            zone_hint VARCHAR(40) NOT NULL DEFAULT '',
            dorm_area VARCHAR(60) NOT NULL,
            delivery_mode VARCHAR(20) NOT NULL DEFAULT 'DROP_OFF',
            target_location VARCHAR(120) NOT NULL,
            owner_note VARCHAR(200) NOT NULL DEFAULT '',
            reward_note VARCHAR(80) NOT NULL DEFAULT '',
            share_phone BOOLEAN NOT NULL DEFAULT TRUE,
            status VARCHAR(20) NOT NULL,
            claimed_by VARCHAR(32),
            created_at DATETIME NOT NULL,
            claimed_at DATETIME,
            closed_at DATETIME,
            live_parcel_id BIGINT UNIQUE,
            FOREIGN KEY(parcel_id) REFERENCES parcels(id),
            FOREIGN KEY(owner_id) REFERENCES users(id),
            FOREIGN KEY(claimed_by) REFERENCES users(id),
            CHECK(delivery_mode IN ('DROP_OFF','FACE_TO_FACE')),
            CHECK(status IN ('OPEN','CLAIMED','CANCELLED','EXPIRED')),
            CHECK(claimed_by IS NULL OR claimed_by <> owner_id),
            CHECK((status = 'OPEN' AND live_parcel_id = parcel_id AND claimed_by IS NULL)
               OR (status <> 'OPEN' AND live_parcel_id IS NULL)))
        """;

    private static final String CREDIT_LEDGER_DDL = """
        CREATE TABLE IF NOT EXISTS credit_ledger(
            id BIGINT AUTO_INCREMENT PRIMARY KEY,
            student_id VARCHAR(32) NOT NULL,
            delta INT NOT NULL,
            score_after INT NOT NULL,
            reason VARCHAR(160) NOT NULL,
            ref_tracking VARCHAR(40) NOT NULL DEFAULT '',
            created_at DATETIME NOT NULL,
            FOREIGN KEY(student_id) REFERENCES users(id),
            CHECK(score_after >= 0 AND score_after <= 200))
        """;

    private static final String WALLET_LEDGER_DDL = """
        CREATE TABLE IF NOT EXISTS wallet_ledger(
            id BIGINT AUTO_INCREMENT PRIMARY KEY,
            student_id VARCHAR(32) NOT NULL,
            delta_cents INT NOT NULL,
            balance_after BIGINT NOT NULL,
            biz_type VARCHAR(24) NOT NULL,
            channel VARCHAR(24) NOT NULL,
            ref_no VARCHAR(64) NOT NULL DEFAULT '',
            actor_id VARCHAR(32) NOT NULL,
            note VARCHAR(180) NOT NULL DEFAULT '',
            created_at DATETIME NOT NULL,
            FOREIGN KEY(student_id) REFERENCES users(id),
            FOREIGN KEY(actor_id) REFERENCES users(id),
            CHECK(balance_after >= 0),
            CHECK(biz_type IN ('RECHARGE','PICKUP_FEE','SHIPPING_FEE','REFUND','ADMIN_ADJUST')))
        """;

    private static final String PAYMENT_ORDERS_DDL = """
        CREATE TABLE IF NOT EXISTS payment_orders(
            id BIGINT AUTO_INCREMENT PRIMARY KEY,
            out_trade_no VARCHAR(64) NOT NULL UNIQUE,
            student_id VARCHAR(32) NOT NULL,
            biz_type VARCHAR(24) NOT NULL,
            biz_ref_id BIGINT,
            amount_cents INT NOT NULL,
            payable_cents INT NOT NULL DEFAULT 0,
            channel VARCHAR(24) NOT NULL,
            status VARCHAR(24) NOT NULL,
            qr_code VARCHAR(255) NOT NULL DEFAULT '',
            gateway_trade_no VARCHAR(80) NOT NULL DEFAULT '',
            subject VARCHAR(120) NOT NULL DEFAULT '',
            note VARCHAR(180) NOT NULL DEFAULT '',
            created_by VARCHAR(32) NOT NULL,
            confirmed_by VARCHAR(32),
            created_at DATETIME NOT NULL,
            paid_at DATETIME,
            expires_at DATETIME,
            live_payable_key VARCHAR(40) UNIQUE,
            FOREIGN KEY(student_id) REFERENCES users(id),
            FOREIGN KEY(created_by) REFERENCES users(id),
            FOREIGN KEY(confirmed_by) REFERENCES users(id),
            CHECK(amount_cents > 0),
            CHECK(biz_type IN ('RECHARGE','SHIPPING','PICKUP')),
            CHECK(channel IN ('WALLET','ALIPAY_SANDBOX','WECHAT_COUNTER','ALIPAY_COUNTER','CAMPUS_CARD','CASH')),
            CHECK(status IN ('PENDING','PAID','CANCELLED','REFUNDED')))
        """;

    private static final String OUTBOUND_ORDERS_DDL = """
        CREATE TABLE IF NOT EXISTS outbound_orders(
            id BIGINT AUTO_INCREMENT PRIMARY KEY,
            order_no VARCHAR(40) NOT NULL UNIQUE,
            tracking_no VARCHAR(40) UNIQUE,
            student_id VARCHAR(32) NOT NULL,
            recipient_name VARCHAR(40) NOT NULL,
            recipient_phone VARCHAR(24) NOT NULL,
            dest_province VARCHAR(32) NOT NULL,
            dest_address VARCHAR(180) NOT NULL,
            item_category VARCHAR(40) NOT NULL,
            carrier VARCHAR(32) NOT NULL,
            insured BOOLEAN NOT NULL DEFAULT FALSE,
            est_weight_g INT NOT NULL,
            actual_weight_g INT NOT NULL DEFAULT 0,
            inspected BOOLEAN NOT NULL DEFAULT FALSE,
            fee_cents INT NOT NULL DEFAULT 0,
            pay_channel VARCHAR(24) NOT NULL DEFAULT '',
            status VARCHAR(24) NOT NULL,
            student_note VARCHAR(160) NOT NULL DEFAULT '',
            staff_id VARCHAR(32),
            courier_note VARCHAR(160) NOT NULL DEFAULT '',
            created_at DATETIME NOT NULL,
            weighed_at DATETIME,
            paid_at DATETIME,
            shipped_at DATETIME,
            cancelled_at DATETIME,
            FOREIGN KEY(student_id) REFERENCES users(id),
            FOREIGN KEY(staff_id) REFERENCES users(id),
            CHECK(est_weight_g > 0 AND est_weight_g <= 50000),
            CHECK(actual_weight_g >= 0 AND actual_weight_g <= 50000),
            CHECK(fee_cents >= 0),
            CHECK(status IN ('CREATED','WEIGHED','PAID','SHIPPED','CANCELLED')))
        """;

    private static final String SMS_LOGS_DDL = """
        CREATE TABLE IF NOT EXISTS sms_logs(
            id BIGINT AUTO_INCREMENT PRIMARY KEY,
            parcel_id BIGINT,
            tracking VARCHAR(40) NOT NULL DEFAULT '',
            student_id VARCHAR(32) NOT NULL DEFAULT '',
            phone VARCHAR(24) NOT NULL,
            scene VARCHAR(24) NOT NULL,
            channel VARCHAR(24) NOT NULL,
            status VARCHAR(24) NOT NULL,
            pickup_code VARCHAR(12) NOT NULL DEFAULT '',
            content VARCHAR(255) NOT NULL,
            provider_msg_id VARCHAR(80) NOT NULL DEFAULT '',
            detail VARCHAR(255) NOT NULL DEFAULT '',
            actor_id VARCHAR(32) NOT NULL,
            sent_at DATETIME NOT NULL,
            FOREIGN KEY(parcel_id) REFERENCES parcels(id),
            FOREIGN KEY(actor_id) REFERENCES users(id),
            CHECK(scene IN ('ARRIVAL','OVERDUE','MANUAL','DELEGATION','OUTBOUND','TEST')),
            CHECK(channel IN ('SIMULATED','ALIYUN','HTTP_WEBHOOK')),
            CHECK(status IN ('SENT','SIMULATED','FAILED','SKIPPED')))
        """;

    private static final String STATION_QR_ASSETS_DDL = """
        CREATE TABLE IF NOT EXISTS station_qr_assets(
            channel VARCHAR(24) PRIMARY KEY,
            mime VARCHAR(32) NOT NULL,
            size_bytes INT NOT NULL,
            sha256 VARCHAR(64) NOT NULL,
            data BLOB NOT NULL,
            updated_by VARCHAR(32) NOT NULL,
            updated_at DATETIME NOT NULL,
            CHECK(channel IN ('ALIPAY_COUNTER','WECHAT_COUNTER')),
            CHECK(size_bytes > 0 AND size_bytes <= 1048576))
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
            wallet_cents BIGINT NOT NULL DEFAULT 0,
            pw_version INT NOT NULL DEFAULT 1,
            CHECK(role IN ('ADMIN','STAFF','STUDENT')),
            CHECK(wallet_cents >= 0))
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
            paid_cents INT NOT NULL DEFAULT 0, disposal VARCHAR(16) NOT NULL DEFAULT 'NONE',
            pay_channel VARCHAR(24) NOT NULL DEFAULT 'CASH', waived_cents INT NOT NULL DEFAULT 0,
            waive_reason VARCHAR(160) NOT NULL DEFAULT '',
            live_slot VARCHAR(24) UNIQUE, live_code VARCHAR(12) UNIQUE,
            FOREIGN KEY(student_id) REFERENCES users(id), FOREIGN KEY(delegate_id) REFERENCES users(id),
            FOREIGN KEY(picker_id) REFERENCES users(id), FOREIGN KEY(kind_id) REFERENCES kinds(id),
            FOREIGN KEY(slot_id) REFERENCES slots(id),
            CHECK(free_hours >= 0 AND daily_cents >= 0 AND paid_cents >= 0 AND waived_cents >= 0),
            CHECK(disposal IN ('NONE','PICKED','RETURNED','CLEARED')),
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
        EMAIL_REMINDERS_DDL,
        DELEGATIONS_DDL,
        DELEGATION_PHOTOS_DDL,
        PARCEL_CASES_DDL,
        PARCEL_CASE_PHOTOS_DDL,
        DELEGATION_POOL_DDL,
        CREDIT_LEDGER_DDL,
        WALLET_LEDGER_DDL,
        PAYMENT_ORDERS_DDL,
        OUTBOUND_ORDERS_DDL,
        SMS_LOGS_DDL,
        STATION_QR_ASSETS_DDL
    };

    static void initialize(Db db, boolean demo) throws SQLException {
        try (Connection c = db.open(); Statement st = c.createStatement()) {
            boolean isH2 = c.getMetaData().getDatabaseProductName().equals("H2");
            String scope = isH2 ? "CURRENT_SCHEMA" : "DATABASE()";
            Integer hasMarker = first(c, "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema="
                    + scope + " AND LOWER(table_name)='station_lock'", r -> r.getInt(1));
            if (hasMarker != null && hasMarker > 0) {
                Integer version = first(c, "SELECT revision FROM station_lock WHERE id=1", r -> r.getInt(1));
                if (version != null && version == CURRENT_REVISION) return;
                if (version != null && version >= 1 && version < CURRENT_REVISION) {
                    if (version <= 1) migrateV1ToV2(c, st, scope);
                    if (version <= 2) migrateV2ToV3(c, st);
                    if (version <= 3) migrateV3ToV4(c, st, scope);
                    if (version <= 4) migrateV4ToV5(c, st);
                    if (version <= 5) migrateV5ToV6(c, st, scope);
                    if (version <= 6) migrateV6ToV7(c, st);
                    if (version <= 7) migrateV7ToV8(c, st, scope);
                    if (version <= 8) migrateV8ToV9(c, st, isH2);
                    if (version <= 9) migrateV9ToV10(c, st, scope);
                    checkpointIfH2(isH2, st);
                    return;
                }
                if (version != null) throw new SQLException("不支持的驿站库版本：" + version);
            }
            for (String ddl : SCHEMA) st.execute(ddl);
            ensurePerformanceIndexes(c, st, isH2);
            c.setAutoCommit(false);
            try {
                // 版本行与示例一起提交，示例写入失败不会留下半套数据。
                update(c, "INSERT INTO station_lock(id,revision) VALUES(1,?)", CURRENT_REVISION);
                if (demo) seed(c);
                c.commit();
            } catch (SQLException | RuntimeException e) {
                c.rollback();
                throw e;
            } finally {
                c.setAutoCommit(true);
            }
            checkpointIfH2(isH2, st);
        }
    }

    private static void checkpointIfH2(boolean isH2, Statement st) {
        if (!isH2) return;
        try {
            st.execute("CHECKPOINT SYNC");
        } catch (SQLException ignored) {
            // 内存库无需落盘检查点，忽略即可。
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
            update(c, "UPDATE station_lock SET revision=2 WHERE id=1");
            c.commit();
        } catch (SQLException | RuntimeException e) {
            c.rollback();
            throw e;
        } finally {
            c.setAutoCommit(true);
        }
    }

    /** 兼容已有 revision=2 教学/云端库：无损补齐 delegations / delegation_photos 表并回填已有在库委托。 */
    private static void migrateV2ToV3(Connection c, Statement st) throws SQLException {
        st.execute(DELEGATIONS_DDL);
        st.execute(DELEGATION_PHOTOS_DDL);
        c.setAutoCommit(false);
        try {
            var legacyWaiting = list(c,
                    "SELECT id,student_id,delegate_id,arrived FROM parcels WHERE picked IS NULL AND delegate_id IS NOT NULL",
                    r -> new Object[]{r.getLong("id"), r.getString("student_id"),
                            r.getString("delegate_id"), r.getTimestamp("arrived")});
            for (Object[] row : legacyWaiting) {
                long parcelId = (Long) row[0];
                Integer exists = first(c, "SELECT COUNT(*) FROM delegations WHERE live_parcel_id=?",
                        r -> r.getInt(1), parcelId);
                if (exists != null && exists > 0) continue;
                update(c, """
                    INSERT INTO delegations(parcel_id,owner_id,delegate_id,status,delivery_mode,
                        target_location,owner_note,fee_note,share_phone,created_at,accepted_at,live_parcel_id)
                    VALUES(?,?,?,'ACCEPTED','DROP_OFF','（升级前已建立委托，请双方确认放置位置）','',
                        '',TRUE,?,?,?)
                    """, parcelId, row[1], row[2], row[3], row[3], parcelId);
            }
            update(c, "UPDATE station_lock SET revision=3 WHERE id=1");
            c.commit();
        } catch (SQLException | RuntimeException e) {
            c.rollback();
            throw e;
        } finally {
            c.setAutoCommit(true);
        }
    }

    /** 兼容已有 revision=3 教学/云端库：无损补齐 parcels.disposal 列与 parcel_cases / parcel_case_photos 表。 */
    private static void migrateV3ToV4(Connection c, Statement st, String scope) throws SQLException {
        Integer hasDisposal = first(c, "SELECT COUNT(*) FROM information_schema.columns WHERE table_schema="
                + scope + " AND LOWER(table_name)='parcels' AND LOWER(column_name)='disposal'", r -> r.getInt(1));
        if (hasDisposal == null || hasDisposal == 0) {
            st.execute("ALTER TABLE parcels ADD COLUMN disposal VARCHAR(16) NOT NULL DEFAULT 'NONE'");
        }
        st.execute(PARCEL_CASES_DDL);
        st.execute(PARCEL_CASE_PHOTOS_DDL);
        c.setAutoCommit(false);
        try {
            update(c, "UPDATE parcels SET disposal='PICKED' WHERE picked IS NOT NULL AND disposal='NONE'");
            update(c, "UPDATE station_lock SET revision=4 WHERE id=1");
            c.commit();
        } catch (SQLException | RuntimeException e) {
            c.rollback();
            throw e;
        } finally {
            c.setAutoCommit(true);
        }
    }

    /** 兼容已有 revision=4 教学/云端库：无损补齐 delegation_pool 公开代取广场表与 credit_ledger 代取信用分流水表。 */
    private static void migrateV4ToV5(Connection c, Statement st) throws SQLException {
        st.execute(DELEGATION_POOL_DDL);
        st.execute(CREDIT_LEDGER_DDL);
        c.setAutoCommit(false);
        try {
            update(c, "UPDATE station_lock SET revision=5 WHERE id=1");
            c.commit();
        } catch (SQLException | RuntimeException e) {
            c.rollback();
            throw e;
        } finally {
            c.setAutoCommit(true);
        }
    }

    /** 兼容已有 revision=5 教学/云端库：无损补齐校园钱包余额列、收款渠道/减免列以及寄件出站与支付流水表。 */
    private static void migrateV5ToV6(Connection c, Statement st, String scope) throws SQLException {
        if (columnMissing(c, scope, "users", "wallet_cents")) {
            st.execute("ALTER TABLE users ADD COLUMN wallet_cents BIGINT NOT NULL DEFAULT 0");
        }
        if (columnMissing(c, scope, "parcels", "pay_channel")) {
            st.execute("ALTER TABLE parcels ADD COLUMN pay_channel VARCHAR(24) NOT NULL DEFAULT 'CASH'");
        }
        if (columnMissing(c, scope, "parcels", "waived_cents")) {
            st.execute("ALTER TABLE parcels ADD COLUMN waived_cents INT NOT NULL DEFAULT 0");
        }
        if (columnMissing(c, scope, "parcels", "waive_reason")) {
            st.execute("ALTER TABLE parcels ADD COLUMN waive_reason VARCHAR(160) NOT NULL DEFAULT ''");
        }
        st.execute(WALLET_LEDGER_DDL);
        st.execute(PAYMENT_ORDERS_DDL);
        st.execute(OUTBOUND_ORDERS_DDL);
        c.setAutoCommit(false);
        try {
            update(c, "UPDATE station_lock SET revision=6 WHERE id=1");
            c.commit();
        } catch (SQLException | RuntimeException e) {
            c.rollback();
            throw e;
        } finally {
            c.setAutoCommit(true);
        }
    }

    /** 兼容已有 revision=6 教学/云端库：无损补齐 sms_logs 多通道手机短信审计与仿真收件箱表。 */
    private static void migrateV6ToV7(Connection c, Statement st) throws SQLException {
        st.execute(SMS_LOGS_DDL);
        c.setAutoCommit(false);
        try {
            update(c, "UPDATE station_lock SET revision=7 WHERE id=1");
            c.commit();
        } catch (SQLException | RuntimeException e) {
            c.rollback();
            throw e;
        } finally {
            c.setAutoCommit(true);
        }
    }

    /** 兼容已有 revision=7 教学/云端库：无损补齐个人收款码资产表 station_qr_assets 与精确金额唯一微调列。 */
    private static void migrateV7ToV8(Connection c, Statement st, String scope) throws SQLException {
        if (columnMissing(c, scope, "payment_orders", "payable_cents")) {
            st.execute("ALTER TABLE payment_orders ADD COLUMN payable_cents INT NOT NULL DEFAULT 0");
        }
        if (columnMissing(c, scope, "payment_orders", "expires_at")) {
            st.execute("ALTER TABLE payment_orders ADD COLUMN expires_at DATETIME");
        }
        if (columnMissing(c, scope, "payment_orders", "live_payable_key")) {
            st.execute("ALTER TABLE payment_orders ADD COLUMN live_payable_key VARCHAR(40) UNIQUE");
        }
        st.execute(STATION_QR_ASSETS_DDL);
        c.setAutoCommit(false);
        try {
            update(c, "UPDATE payment_orders SET payable_cents=amount_cents WHERE payable_cents=0");
            update(c, "UPDATE station_lock SET revision=8 WHERE id=1");
            c.commit();
        } catch (SQLException | RuntimeException e) {
            c.rollback();
            throw e;
        } finally {
            c.setAutoCommit(true);
        }
    }

    /** 兼容已有 revision=8 库：无损补齐 9 组高频查询复合索引，覆盖学生查件、在库筛选、日志与短信排序及支付过期回收。 */
    private static void migrateV8ToV9(Connection c, Statement st, boolean isH2) throws SQLException {
        ensurePerformanceIndexes(c, st, isH2);
        c.setAutoCommit(false);
        try {
            update(c, "UPDATE station_lock SET revision=9 WHERE id=1");
            c.commit();
        } catch (SQLException | RuntimeException e) {
            c.rollback();
            throw e;
        } finally {
            c.setAutoCommit(true);
        }
    }

    /** 兼容已有 revision=9 库：无损补齐跨终端改密/停用即时吊销版本号列 users.pw_version（v10）。 */
    private static void migrateV9ToV10(Connection c, Statement st, String scope) throws SQLException {
        if (columnMissing(c, scope, "users", "pw_version")) {
            st.execute("ALTER TABLE users ADD COLUMN pw_version INT NOT NULL DEFAULT 1");
        }
        c.setAutoCommit(false);
        try {
            update(c, "UPDATE station_lock SET revision=? WHERE id=1", CURRENT_REVISION);
            c.commit();
        } catch (SQLException | RuntimeException e) {
            c.rollback();
            throw e;
        } finally {
            c.setAutoCommit(true);
        }
    }

    private static void ensurePerformanceIndexes(Connection c, Statement st, boolean isH2) throws SQLException {
        for (String[] spec : PERFORMANCE_INDEXES) {
            String idxName = spec[0], table = spec[1], cols = spec[2];
            if (isH2) {
                st.execute("CREATE INDEX IF NOT EXISTS " + idxName + " ON " + table + "(" + cols + ")");
            } else {
                Integer exists = first(c,
                        "SELECT COUNT(*) FROM information_schema.statistics WHERE table_schema=DATABASE() AND LOWER(table_name)=? AND LOWER(index_name)=?",
                        r -> r.getInt(1), table, idxName);
                if (exists == null || exists == 0) {
                    st.execute("CREATE INDEX " + idxName + " ON " + table + "(" + cols + ")");
                }
            }
        }
    }

    private static boolean columnMissing(Connection c, String scope, String table, String col) throws SQLException {
        Integer n = first(c, "SELECT COUNT(*) FROM information_schema.columns WHERE table_schema="
                + scope + " AND LOWER(table_name)=? AND LOWER(column_name)=?", r -> r.getInt(1), table, col);
        return n == null || n == 0;
    }

    private static void account(Connection c, String id, String name, String role, String phone, String email, String pass) throws SQLException {
        update(c, "INSERT INTO users(id,name,role,phone,email,active,pwd) VALUES(?,?,?,?,?,TRUE,?)",
                id, name, role, phone == null ? "" : phone, email == null ? "" : email, Passwords.hash(pass));
    }

    private static String student(int i) { return Integer.toString(20250001 + i % 15); }
    private static final String[] TYPES = {"NORMAL", "FRESH", "LARGE"};
    private static final int[] HOURS = {48, 12, 24}, CENTS = {100, 200, 300};
    private static String slot(String zone, int n) { return zone + "-" + (n < 10 ? "0" : "") + n; }

    private static void seed(Connection c) throws SQLException {
        account(c, "admin", "驿站管理员", "ADMIN", "", MailConfig.DEFAULT_SENDER, "Admin123");
        account(c, "staff", "值班员", "STAFF", "", "", "Staff123");
        String[] names = {"林一帆", "陈小满", "周望", "李书宁", "方桐", "郑时雨", "何沐", "王明远", "赵思齐", "许佳", "张秋月", "叶青", "谭晓星", "孙晨", "齐悦"};
        for (int i = 0; i < names.length; i++) {
            String sid = student(i);
            String phone = "1380371" + String.format(Locale.ROOT, "%04d", i + 1);
            account(c, sid, names[i], "STUDENT", phone, sid + "@stu.zzu.edu.cn", "Student123");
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
        String deliveredDemoTracking = null;
        LocalDateTime deliveredDemoIn = null;
        try (PreparedStatement ps = c.prepareStatement("""
                INSERT INTO parcels(tracking,student_id,kind_id,slot_id,code,arrived,free_hours,
                                    daily_cents,delegate_id,picked,picker_id,disposal) VALUES(?,?,?,?,?,?,?,?,?,?,?,'PICKED')
                """)) {
            for (int d = 29; d >= 1; d--) {
                int count = d == 16 ? 0 : 2 + rng.nextInt(10);
                for (int j = 0; j < count; j++) {
                    int z = j % 4, t = Math.max(0, z - 1);
                    String tracking = "HIST" + (80001 + history);
                    String owner = student(history);
                    String delId = null;
                    String picker = owner;
                    LocalDateTime in = now.toLocalDate().minusDays(d).atTime(8 + j, rng.nextInt(30));
                    // 挑选最近一天的一条历史记录作为「已代取·拍照送达待收件人确认」示例件（20250001 委托 20250002）
                    if (d == 1 && j == 0) {
                        owner = student(0);
                        delId = student(1);
                        picker = student(1);
                        in = now.minusHours(4);
                        deliveredDemoTracking = tracking;
                        deliveredDemoIn = in;
                    }
                    Object[] row = {tracking, owner, TYPES[t], slot(zones[z], capacities[z]),
                            String.valueOf(300001 + history), in, HOURS[t], CENTS[t], delId, in.plusMinutes(70), picker};
                    for (int i = 0; i < row.length; i++) ps.setObject(i + 1, row[i]);
                    ps.addBatch();
                    history++;
                }
            }
            ps.executeBatch();
        }
        if (deliveredDemoTracking != null) {
            Long demoParcelId = first(c, "SELECT id FROM parcels WHERE tracking=?", r -> r.getLong(1), deliveredDemoTracking);
            if (demoParcelId != null) {
                LocalDateTime createdAt = deliveredDemoIn.plusMinutes(15);
                LocalDateTime acceptedAt = deliveredDemoIn.plusMinutes(25);
                LocalDateTime pickedAt = deliveredDemoIn.plusMinutes(70);
                LocalDateTime deliveredAt = deliveredDemoIn.plusMinutes(95);
                String actualLoc = "菊园 3 号楼 412 门口右侧收纳箱上层";
                byte[] samplePng = renderSampleProofPng(deliveredDemoTracking, actualLoc, deliveredAt);
                String sha = sha256Hex(samplePng);
                update(c, """
                    INSERT INTO delegations(parcel_id,owner_id,delegate_id,status,delivery_mode,
                        target_location,owner_note,fee_note,share_phone,delegate_reply,handover_code,
                        actual_location,delivery_note,proof_mime,proof_sha256,proof_size,
                        created_at,accepted_at,picked_at,delivered_at,live_parcel_id)
                    VALUES(?,?,?,'DELIVERED','DROP_OFF',?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
                    """, demoParcelId, student(0), student(1),
                        "菊园 3 号楼 412 门口", "我下午在实验室，放门口鞋柜或收纳箱拍张照就行，谢谢！", "免费期内无超期费",
                        true, "下课顺路帮你带回宿舍楼", "4829",
                        actualLoc, "已放置妥当并套好防尘袋，现场已拍照留证，回宿舍直接取即可。",
                        "image/png", sha, samplePng.length,
                        Timestamp.valueOf(createdAt), Timestamp.valueOf(acceptedAt),
                        Timestamp.valueOf(pickedAt), Timestamp.valueOf(deliveredAt), demoParcelId);
                Long delRowId = first(c, "SELECT id FROM delegations WHERE live_parcel_id=?", r -> r.getLong(1), demoParcelId);
                if (delRowId != null) {
                    update(c, """
                        INSERT INTO delegation_photos(delegation_id,mime_type,photo_bytes,sha256,size_bytes,uploaded_by,uploaded_at)
                        VALUES(?,?,?,?,?,?,?)
                        """, delRowId, "image/png", samplePng, sha, samplePng.length, student(1), Timestamp.valueOf(deliveredAt));
                }
                update(c, "INSERT INTO notices(student_id,body,created) VALUES(?,?,?)", student(0),
                        "代取人 " + student(1) + " 已将包裹 " + deliveredDemoTracking + " 放置于【" + actualLoc + "】并上传现场照片，请查看凭证并确认收货。",
                        Timestamp.valueOf(deliveredAt));
                update(c, "INSERT INTO events(actor_id,action,detail,created) VALUES(?,?,?,?)", student(1),
                        "提交送达凭证", deliveredDemoTracking + " · 放置于 " + actualLoc + " · 已上传照片存证", Timestamp.valueOf(deliveredAt));
            }
        }

        int[] ages = {1, 3, 6, 8, 10, 15, 19, 23, 28, 32, 39, 42, 47, 56, 65, 79, 92, 114, 127, 153};
        int[] zone = {0, 2, 1, 3, 0, 2, 1, 0, 3, 1, 2, 0, 3, 1, 2, 0, 1, 2, 0, 3};
        int[] used = new int[4];
        for (int i = 0; i < ages.length; i++) {
            int z = zone[i], t = Math.max(0, z - 1);
            String owner = student(i);
            String helper = i == 1 ? student(0) : (i == 2 ? student(1) : null);
            String tracking = "DEMO" + (1001 + i);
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
            if (i < 4 || i == 15) {
                Long smsPid = first(c, "SELECT id FROM parcels WHERE tracking=?", r -> r.getLong(1), tracking);
                String ownerPhone = first(c, "SELECT phone FROM users WHERE id=?", r -> r.getString(1), owner);
                if (smsPid != null && ownerPhone != null && !ownerPhone.isBlank()) {
                    String smsBody = "【" + SmsConfig.DEFAULT_SIGN_NAME + "】您的包裹 " + tracking
                            + " 已到站上架，货位 " + pos + "，取件码 " + code
                            + "。免费保管 " + HOURS[t] + " 小时，请凭取件码或扫码领取。";
                    update(c, """
                        INSERT INTO sms_logs(parcel_id,tracking,student_id,phone,scene,channel,status,pickup_code,content,provider_msg_id,detail,actor_id,sent_at)
                        VALUES(?,?,?,?,'ARRIVAL','SIMULATED','SIMULATED',?,?,?,'演示初始化：入库自动触发取件码短信（仿真手机收件箱）','staff',?)
                        """, smsPid, tracking, owner, ownerPhone, code, smsBody, "SIM-INIT-" + (1001 + i), in);
                    if (i == 15) {
                        String overdueSms = "【" + SmsConfig.DEFAULT_SIGN_NAME + "】超期提醒：您的包裹 " + tracking
                                + "（货位 " + pos + "，取件码 " + code + "）已超出免费保管期，请尽快到站领取以免继续产生保管费。";
                        update(c, """
                            INSERT INTO sms_logs(parcel_id,tracking,student_id,phone,scene,channel,status,pickup_code,content,provider_msg_id,detail,actor_id,sent_at)
                            VALUES(?,?,?,?,'OVERDUE','SIMULATED','SIMULATED',?,?,?,'演示初始化：超期包裹短信催取记录','staff',?)
                            """, smsPid, tracking, owner, ownerPhone, code, overdueSms, "SIM-OVERDUE-" + (1001 + i), now.minusMinutes(45));
                    }
                }
            }
            if (helper != null) {
                Long pid = first(c, "SELECT id FROM parcels WHERE tracking=?", r -> r.getLong(1), tracking);
                if (i == 1 && pid != null) {
                    // DEMO1002：已接单待取件（20250002 委托 20250001）
                    LocalDateTime reqAt = in.plusMinutes(10);
                    LocalDateTime accAt = in.plusMinutes(18);
                    update(c, """
                        INSERT INTO delegations(parcel_id,owner_id,delegate_id,status,delivery_mode,
                            target_location,owner_note,fee_note,share_phone,delegate_reply,created_at,accepted_at,live_parcel_id)
                        VALUES(?,?,?,'ACCEPTED','DROP_OFF','松园 5 号楼 308 门口','生鲜件请放门边阴凉处并拍照留证',
                            '如有超期费由收件人事后结清',TRUE,'已接单，今天下午下课去驿站帮你取',?,?,?)
                        """, pid, owner, helper, Timestamp.valueOf(reqAt), Timestamp.valueOf(accAt), pid);
                    update(c, "INSERT INTO notices(student_id,body,created) VALUES(?,?,?)", helper,
                            owner + " 委托你领取包裹 " + tracking + "（已接单），货位 " + pos + "，取件码 " + code + "，约定放置：松园 5 号楼 308 门口。", accAt);
                    update(c, "INSERT INTO notices(student_id,body,created) VALUES(?,?,?)", owner,
                            "受托人 " + helper + " 已接受包裹 " + tracking + " 的代取委托。", accAt);
                    update(c, "INSERT INTO events(actor_id,action,detail,created) VALUES(?,?,?,?)",
                            owner, "委托代取", tracking + " · 委托 " + helper + " · 约定放至松园 5 号楼 308 门口", reqAt);
                } else if (i == 2 && pid != null) {
                    // DEMO1003：待受托人接单（20250003 委托 20250002，接单前隐藏取件码）
                    LocalDateTime reqAt = in.plusMinutes(20);
                    update(c, """
                        INSERT INTO delegations(parcel_id,owner_id,delegate_id,status,delivery_mode,
                            target_location,owner_note,fee_note,share_phone,created_at,live_parcel_id)
                        VALUES(?,?,?,'PENDING_ACCEPT','DROP_OFF','柳园 2 号楼 1 层宿管值班桌','大件纸箱，放到值班桌左侧后拍张照片即可',
                            '免费期内无费用',TRUE,?,?)
                        """, pid, owner, helper, Timestamp.valueOf(reqAt), pid);
                    update(c, "INSERT INTO notices(student_id,body,created) VALUES(?,?,?)", helper,
                            owner + " 邀请你代取包裹 " + tracking + "（货位 " + pos + "），约定地点：柳园 2 号楼 1 层宿管值班桌。请在「代取任务」确认接单后获取取件码。", reqAt);
                    update(c, "INSERT INTO notices(student_id,body,created) VALUES(?,?,?)", owner,
                            "包裹 " + tracking + " 已向 " + helper + " 发起代取邀请，待对方确认接单后将发放取件码。", reqAt);
                    update(c, "INSERT INTO events(actor_id,action,detail,created) VALUES(?,?,?,?)",
                            owner, "委托代取", tracking + " · 邀请 " + helper + " · 待接单", reqAt);
                }
            }
            if (i == 3) {
                // DEMO1004：示例破损件拍照挂起（到站发现外箱受潮破损，站员拍照留证挂起待学生验货/拒收）
                Long pid = first(c, "SELECT id FROM parcels WHERE tracking=?", r -> r.getLong(1), tracking);
                if (pid != null) {
                    LocalDateTime dmgAt = in.plusMinutes(12);
                    byte[] dmgPng = renderSampleDamagePng(tracking, pos, dmgAt);
                    String sha = sha256Hex(dmgPng);
                    update(c, """
                        INSERT INTO parcel_cases(parcel_id,case_type,status,opened_by,reason,
                            has_photo,proof_mime,proof_sha256,proof_size,opened_at,live_parcel_id)
                        VALUES(?,'DAMAGE_HOLD','OPEN','staff','到站分拣发现纸箱右下角挤压破损，已现场拍照留证并暂挂，请到站核验或在线申请拒收退回',
                            TRUE,'image/png',?,?,?,?)
                        """, pid, sha, dmgPng.length, Timestamp.valueOf(dmgAt), pid);
                    Long cid = first(c, "SELECT id FROM parcel_cases WHERE live_parcel_id=?", r -> r.getLong(1), pid);
                    if (cid != null) {
                        update(c, """
                            INSERT INTO parcel_case_photos(case_id,mime_type,photo_bytes,sha256,size_bytes,uploaded_by,uploaded_at)
                            VALUES(?,'image/png',?,?,?,'staff',?)
                            """, cid, dmgPng, sha, dmgPng.length, Timestamp.valueOf(dmgAt));
                    }
                    update(c, "INSERT INTO notices(student_id,body,created) VALUES(?,?,?)", owner,
                            "【异常件提醒】包裹 " + tracking + "（货位 " + pos + "）入库发现外箱挤压破损已拍照挂起，请查看现场照片后到站验货或在线申请拒收退回。",
                            Timestamp.valueOf(dmgAt));
                    update(c, "INSERT INTO events(actor_id,action,detail,created) VALUES('staff','异常件挂起',?,?)",
                            tracking + " · 外箱挤压破损 · 已拍照存证", Timestamp.valueOf(dmgAt));
                }
            } else if (i == 4) {
                // DEMO1005：示例学生在线申请拒收退件（待站方核验退回快递员）
                Long pid = first(c, "SELECT id FROM parcels WHERE tracking=?", r -> r.getLong(1), tracking);
                if (pid != null) {
                    LocalDateTime retAt = in.plusMinutes(25);
                    update(c, """
                        INSERT INTO parcel_cases(parcel_id,case_type,status,opened_by,reason,
                            has_photo,opened_at,live_parcel_id)
                        VALUES(?,'RETURN_REQUEST','OPEN',?,'与商家协商重拍，申请原路拒收退回快递员',FALSE,?,?)
                        """, pid, owner, Timestamp.valueOf(retAt), pid);
                    update(c, "INSERT INTO notices(student_id,body,created) VALUES(?,?,?)", owner,
                            "您已对包裹 " + tracking + " 提交拒收退回申请，待驿站核验交接快递员后将自动释放货位。",
                            Timestamp.valueOf(retAt));
                    update(c, "INSERT INTO events(actor_id,action,detail,created) VALUES(?,'申请拒收退件',?,?)",
                            owner, tracking + " · 与商家协商重拍，申请原路拒收退回快递员", Timestamp.valueOf(retAt));
                }
            } else if (i == 5 || i == 6) {
                // DEMO1006 / DEMO1007：示例公开代取广场待抢单（公开片区与酬劳，对非发单学生隐藏运单号、姓名与精确门牌）
                Long pid = first(c, "SELECT id FROM parcels WHERE tracking=?", r -> r.getLong(1), tracking);
                if (pid != null) {
                    LocalDateTime pubAt = in.plusMinutes(30);
                    String zoneLabel = zones[z] + " 区";
                    String dormArea = i == 5 ? "松园片区" : "菊园片区";
                    String targetLoc = i == 5 ? "松园 4 号楼 215 门口鞋架" : "菊园 6 号楼 509 门口";
                    String ownerNote = i == 5 ? "生鲜水果较轻，麻烦放到门边阴凉处拍张照即可" : "普通小箱，下课顺路帮忙带回宿舍楼";
                    String reward = i == 5 ? "酬谢 3 元 / 冰红茶一瓶" : "顺路酬谢 2 元";
                    update(c, """
                        INSERT INTO delegation_pool(parcel_id,owner_id,zone_hint,dorm_area,delivery_mode,
                            target_location,owner_note,reward_note,share_phone,status,created_at,live_parcel_id)
                        VALUES(?,?,?,?,'DROP_OFF',?,?,?,TRUE,'OPEN',?,?)
                        """, pid, owner, zoneLabel, dormArea, targetLoc, ownerNote, reward, Timestamp.valueOf(pubAt), pid);
                    update(c, "INSERT INTO events(actor_id,action,detail,created) VALUES(?,'发布公开代取',?,?)",
                            owner, tracking + " · " + dormArea + " · " + reward, Timestamp.valueOf(pubAt));
                }
            }
        }
        // 预置若干学生历史代取信用分流水，直观展示金牌代取与信用成长体系
        update(c, "INSERT INTO credit_ledger(student_id,delta,score_after,reason,ref_tracking,created_at) VALUES(?,3,103,'按时完成代取交接签收','HIST80012',?)",
                student(0), Timestamp.valueOf(now.minusDays(5)));
        update(c, "INSERT INTO credit_ledger(student_id,delta,score_after,reason,ref_tracking,created_at) VALUES(?,3,106,'按时完成代取交接签收','HIST80045',?)",
                student(0), Timestamp.valueOf(now.minusDays(2)));
        update(c, "INSERT INTO credit_ledger(student_id,delta,score_after,reason,ref_tracking,created_at) VALUES(?,3,103,'按时完成代取交接签收','HIST80008',?)",
                student(1), Timestamp.valueOf(now.minusDays(10)));
        update(c, "INSERT INTO credit_ledger(student_id,delta,score_after,reason,ref_tracking,created_at) VALUES(?,3,106,'按时完成代取交接签收','HIST80021',?)",
                student(1), Timestamp.valueOf(now.minusDays(7)));
        update(c, "INSERT INTO credit_ledger(student_id,delta,score_after,reason,ref_tracking,created_at) VALUES(?,3,109,'按时完成代取交接签收','HIST80039',?)",
                student(1), Timestamp.valueOf(now.minusDays(4)));
        update(c, "INSERT INTO credit_ledger(student_id,delta,score_after,reason,ref_tracking,created_at) VALUES(?,3,112,'按时完成代取交接签收','HIST80060',?)",
                student(1), Timestamp.valueOf(now.minusDays(1)));

        // 预置校园钱包初始余额、待审核充值单及 3 笔不同阶段的学生在线寄件示例单
        long[] initWallets = {3500L, 5000L, 2000L};
        for (int i = 0; i < names.length; i++) {
            long bal = i < initWallets.length ? initWallets[i] : 1500L;
            String sid = student(i);
            update(c, "UPDATE users SET wallet_cents=? WHERE id=?", bal, sid);
            update(c, """
                INSERT INTO wallet_ledger(student_id,delta_cents,balance_after,biz_type,channel,ref_no,actor_id,note,created_at)
                VALUES(?,?,?,'RECHARGE','CAMPUS_CARD',?,'staff','校园一卡通柜台预充',?)
                """, sid, (int) bal, bal, "INIT" + sid, Timestamp.valueOf(now.minusDays(6)));
        }
        // 1 笔待柜台确认/沙箱支付的学生充值单（20250001 发起 ¥20.00）
        update(c, """
            INSERT INTO payment_orders(out_trade_no,student_id,biz_type,amount_cents,channel,status,qr_code,subject,note,created_by,created_at)
            VALUES('PAY2026122801',?,'RECHARGE',2000,'ALIPAY_SANDBOX','PENDING','ZZUPAY|V1|PAY2026122801|2000',
                '校园快递驿站余额充值 ¥20.00','待支付宝沙箱扫码或柜台核验入账',?,?)
            """, student(0), student(0), Timestamp.valueOf(now.minusMinutes(35)));
        // 3 笔学生在线寄件示例单：WEIGHED(待支付)、CREATED(待验视称重)、PAID(已支付待快递员揽收)
        update(c, """
            INSERT INTO outbound_orders(order_no,student_id,recipient_name,recipient_phone,dest_province,dest_address,
                item_category,carrier,insured,est_weight_g,actual_weight_g,inspected,fee_cents,status,student_note,staff_id,created_at,weighed_at)
            VALUES('OUT2026122801',?,'张明远','13910008801','北京市','海淀区中关村南大街 28 号院 3 号楼',
                '教材书籍','顺丰速运',FALSE,1500,1600,TRUE,2200,'WEIGHED','考研复习资料，请套防水袋','staff',?,?)
            """, student(0), Timestamp.valueOf(now.minusHours(3)), Timestamp.valueOf(now.minusHours(1)));
        update(c, """
            INSERT INTO outbound_orders(order_no,student_id,recipient_name,recipient_phone,dest_province,dest_address,
                item_category,carrier,insured,est_weight_g,actual_weight_g,inspected,fee_cents,status,student_note,created_at)
            VALUES('OUT2026122802',?,'陈建国','13703796602','河南省','洛阳市涧西区南昌路 16 号小区',
                '衣物日用','中通快递',FALSE,2200,0,FALSE,0,'CREATED','换季衣物寄回家，到站再称重',?)
            """, student(1), Timestamp.valueOf(now.minusHours(2)));
        update(c, """
            INSERT INTO outbound_orders(order_no,tracking_no,student_id,recipient_name,recipient_phone,dest_province,dest_address,
                item_category,carrier,insured,est_weight_g,actual_weight_g,inspected,fee_cents,pay_channel,status,student_note,staff_id,created_at,weighed_at,paid_at)
            VALUES('OUT2026122803','ZZUS26122803',?,'李晓峰','13601887703','上海市','浦东新区张江高科技园区科苑路 88 号',
                '数码配件','圆通快递',TRUE,850,900,TRUE,1400,'WALLET','PAID','退换机械键盘，已买保价','staff',?,?,?)
            """, student(2), Timestamp.valueOf(now.minusHours(5)), Timestamp.valueOf(now.minusHours(4)), Timestamp.valueOf(now.minusHours(3)));
        update(c, """
            INSERT INTO payment_orders(out_trade_no,student_id,biz_type,biz_ref_id,amount_cents,channel,status,subject,note,created_by,confirmed_by,created_at,paid_at)
            VALUES('PAY2026122800',?,'SHIPPING',3,1400,'WALLET','PAID','寄件运费 OUT2026122803（圆通快递）','校园余额实时扣款',?,'staff',?,?)
            """, student(2), student(2), Timestamp.valueOf(now.minusHours(3)), Timestamp.valueOf(now.minusHours(3)));
        update(c, "INSERT INTO events(actor_id,action,detail,created) VALUES('admin','示例初始化',?,?)",
                "虚构记录 · 历史出库 " + history + " 件，在库 " + ages.length + " 件", now);
    }

    /** 为内置演示破损异常件绘制清晰的箱角破损现场存证示意 PNG（纯内存生成，跨平台零乱码）。 */
    private static byte[] renderSampleDamagePng(String tracking, String slotId, LocalDateTime at) {
        int w = 640, h = 400;
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            g.setColor(new Color(0xF8FAFC));
            g.fillRect(0, 0, w, 290);
            g.setColor(new Color(0xE2E8F0));
            g.fillRect(0, 290, w, 110);
            g.setColor(new Color(0x94A3B8));
            g.drawLine(0, 290, w, 290);

            // 快递纸箱与受压破损角示意
            g.setColor(new Color(0xD9A86C));
            g.fillRect(150, 72, 340, 218);
            g.setColor(new Color(0x78350F));
            g.setStroke(new BasicStroke(2.5f));
            g.drawRect(150, 72, 340, 218);
            // 封箱胶带
            g.setColor(new Color(0xC28D50));
            g.fillRect(300, 72, 40, 218);
            // 白色面单
            g.setColor(Color.WHITE);
            g.fillRect(180, 102, 140, 68);
            g.setColor(Color.BLACK);
            g.drawRect(180, 102, 140, 68);
            g.setFont(new Font(Font.MONOSPACED, Font.BOLD, 14));
            g.drawString(tracking, 192, 128);
            g.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));
            g.drawString("SLOT " + slotId, 192, 152);
            // 破损折痕与红色标注框
            g.setColor(new Color(0x7F1D1D));
            int[] px = {430, 490, 490, 452, 416};
            int[] py = {225, 210, 290, 290, 258};
            g.fillPolygon(px, py, px.length);
            g.setColor(new Color(0xDC2626));
            g.setStroke(new BasicStroke(3f));
            g.drawOval(398, 196, 108, 106);
            g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 13));
            g.drawString("CORNER CRUSH", 398, 186);

            // 底部防伪水印条
            g.setColor(new Color(136, 0, 0, 232));
            g.fillRect(0, h - 64, w, 64);
            g.setColor(Color.WHITE);
            g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 14));
            g.drawString("DAMAGE HOLD · " + tracking + " · " + DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").format(at), 18, h - 38);
            g.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 13));
            g.drawString("STATION INTAKE INSPECTION · SLOT " + slotId + " · SHA-256 VERIFIED", 18, h - 16);
        } finally {
            g.dispose();
        }
        try (ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            ImageIO.write(img, "png", out);
            return out.toByteArray();
        } catch (Exception e) {
            return new byte[0];
        }
    }

    /** 为内置演示代取记录绘制一张清晰、可读的校园送达现场留证示意 PNG（纯内存生成，零外部文件依赖）。 */
    private static byte[] renderSampleProofPng(String tracking, String location, LocalDateTime at) {
        int w = 640, h = 400;
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            // 墙面与地面背景（模拟宿舍楼道/门口真实光感）
            g.setColor(new Color(0xF1F5F9));
            g.fillRect(0, 0, w, 270);
            g.setColor(new Color(0xCBD5E1));
            g.fillRect(0, 270, w, 130);
            g.setColor(new Color(0x94A3B8));
            g.drawLine(0, 270, w, 270);

            // 宿舍门框与门牌
            g.setColor(new Color(0xE2E8F0));
            g.fillRect(48, 28, 220, 242);
            g.setColor(new Color(0x1E293B));
            g.setStroke(new BasicStroke(2f));
            g.drawRect(48, 28, 220, 242);
            g.setColor(new Color(0x0E2F56));
            g.fillRect(108, 62, 100, 42);
            g.setColor(Color.WHITE);
            g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 22));
            g.drawString("412", 138, 91);

            // 右侧收纳箱/鞋柜与快递纸箱
            g.setColor(new Color(0xFFFFFF));
            g.fillRect(320, 175, 250, 125);
            g.setColor(new Color(0x334155));
            g.drawRect(320, 175, 250, 125);
            g.drawLine(320, 238, 570, 238);

            // 快递纸箱主体
            g.setColor(new Color(0xD9A86C));
            g.fillRect(365, 105, 165, 70);
            g.setColor(new Color(0x8B5A2B));
            g.drawRect(365, 105, 165, 70);
            g.setColor(new Color(0xC28D50));
            g.fillRect(435, 105, 26, 70);
            // 白色面单贴纸
            g.setColor(Color.WHITE);
            g.fillRect(378, 120, 96, 42);
            g.setColor(Color.BLACK);
            g.drawRect(378, 120, 96, 42);
            g.setFont(new Font(Font.MONOSPACED, Font.BOLD, 12));
            g.drawString(tracking, 385, 138);
            g.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 10));
            g.drawString("ZZU EXPRESS", 385, 154);

            // 底部时间戳防伪水印条（自动检测无中文字体的精简 Linux 运行环境，杜绝方块乱码）
            g.setColor(new Color(14, 47, 86, 225));
            g.fillRect(0, h - 64, w, 64);
            g.setColor(Color.WHITE);
            g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 14));
            g.drawString("PROOF · " + tracking + " · " + DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").format(at), 18, h - 38);
            Font locFont = loadWatermarkFont(location);
            g.setFont(locFont);
            String locLine = locFont.canDisplayUpTo(location) == -1
                    ? "DROP-OFF: " + location
                    : "DROP-OFF: Juyuan Bldg 3 · Rm 412 · Storage Rack (Upper)";
            g.drawString(locLine, 18, h - 16);
        } finally {
            g.dispose();
        }
        try (ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            ImageIO.write(img, "png", out);
            return out.toByteArray();
        } catch (Exception e) {
            return new byte[0];
        }
    }

    private static Font loadWatermarkFont(String sampleText) {
        try (var in = Bootstrap.class.getResourceAsStream("/station/assets/LXGWWenKai-Regular.ttf")) {
            if (in != null) {
                Font f = Font.createFont(Font.TRUETYPE_FONT, in).deriveFont(Font.PLAIN, 13.5f);
                if (f.canDisplayUpTo(sampleText) == -1) return f;
            }
        } catch (Exception ignored) {
        }
        return new Font(Font.SANS_SERIF, Font.PLAIN, 13);
    }

    private static String sha256Hex(byte[] data) {
        try {
            byte[] d = MessageDigest.getInstance("SHA-256").digest(data);
            StringBuilder sb = new StringBuilder(d.length * 2);
            for (byte b : d) sb.append(String.format(Locale.ROOT, "%02x", b));
            return sb.toString();
        } catch (Exception e) {
            return "";
        }
    }
}
