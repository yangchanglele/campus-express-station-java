package station;

import java.io.IOException;
import java.lang.ref.WeakReference;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.sql.*;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import station.Models.*;
import static station.Sql.*;
import static station.StationMappers.*;

/**
 * 窗口、Web 端和测试共用的业务入口。权限校验、规则判断、写库事务与异步 QQ 邮箱提醒在此收口，
 * 不依赖界面是否隐藏了按钮，也不相信界面上一次加载的库存和费用。
 */
public final class StationService implements AutoCloseable {
    /** 单张现场照片存证上限（512 KB，客户端压缩后约 60–180 KB）。 */
    public static final int MAX_PROOF_PHOTO_BYTES = 512 * 1024;
    /** 长期滞留清架最低超期阈值（超过免费截止时刻至少 72 小时，防止误清正常件）。 */
    public static final long STALE_CLEAR_MIN_OVERDUE_HOURS = 72L;
    /** 单次批量入库上架最大件数。 */
    public static final int MAX_BATCH_RECEIVE = 50;
    /** 学生代取信用基准分、最高分与公开代取广场抢单最低信用门槛。 */
    public static final int BASE_CREDIT_SCORE = 100;
    public static final int MAX_CREDIT_SCORE = 200;
    public static final int MIN_CLAIM_CREDIT_SCORE = 60;
    public static final int CREDIT_BONUS_COMPLETE = 3;
    public static final int CREDIT_PENALTY_REVOKE_AFTER_ACCEPT = -2;
    /** 到期邮件扫描候选条目（只读快照数据，跨线程安全传递至异步投递队列）。 */
    public record ReminderCandidate(
            Parcel parcel, User student, User delegate, Kind kind,
            String stage, int feeCents, LocalDateTime now) {}

    /** 批量扫描并投递 QQ 邮箱提醒的汇总报告。 */
    public record ReminderBatchReport(
            int scanned, int queued, int sent, int failed,
            int skippedNoEmail, int skippedNoSmtp, String summary) {}

    /** 注册或找回密码验证码的投递回执（不回传明文验证码，确保信道安全）。 */
    public record VerificationDispatch(
            String email, int ttlMinutes, int cooldownSeconds, String message) {}

    public record PaymentStatusView(
            PaymentOrder payment, long walletCents, long remainingSeconds, boolean expired) {}

    public record QuickApprovePreview(
            PaymentOrder payment, String studentName, long remainingSeconds, boolean expired) {}

    private final Db db;
    private final SlotStrategy allocation;
    private final FeePolicy fees;
    private final ShippingFeePolicy shippingFees;
    private final MailTransport mailTransport;
    private volatile MailConfig mailConfig;
    private final PaymentGateway paymentGateway;
    private volatile AlipayConfig alipayConfig;
    private final SmsTransport smsTransport;
    private volatile SmsConfig smsConfig;
    private volatile PersonalPayConfig personalPayConfig;
    /** 高频历史日志单次快照上限，避免数据增长至数万条时全量拖垮内存与网络带宽。 */
    private static final int SNAPSHOT_LOG_LIMIT = 1000;
    private final java.util.concurrent.ConcurrentHashMap<String, Long> ownerNotifyCooldowns = new java.util.concurrent.ConcurrentHashMap<>();
    private final ExpiryReminderEngine reminderEngine;
    private final EmailVerificationService verification;
    private volatile LoginGuard loginGuard = new LoginGuard(Clock.systemDefaultZone());
    private final AtomicLong dataVersion = new AtomicLong(1L);
    private final ScheduledExecutorService maintenanceScheduler;
    private final ExecutorService asyncNotifyExecutor;
    private final SecureRandom random = new SecureRandom();
    private static final class SessionEntry {
        final WeakReference<User> ref;
        volatile int pwVersion;
        SessionEntry(User user, int pwVersion) {
            this.ref = new WeakReference<>(user);
            this.pwVersion = pwVersion;
        }
    }
    private record UserWithVersion(User user, int pwVersion) {}
    private final List<SessionEntry> sessions = new ArrayList<>();

    public StationService(Db db) {
        this(db, new LeastLoadedZone(), new StartedDayFee(), new TieredWeightShippingFee(),
                new QqSmtpTransport(), MailConfig.fromEnvironment(),
                new AlipaySandboxGateway(), AlipayConfig.fromEnvironment(),
                new MultiChannelSmsGateway(), SmsConfig.fromEnvironment(), new EmailVerificationService());
    }

    public StationService(Db db, SlotStrategy allocation, FeePolicy fees) {
        this(db, allocation, fees, new TieredWeightShippingFee(),
                new QqSmtpTransport(), MailConfig.fromEnvironment(),
                new AlipaySandboxGateway(), AlipayConfig.fromEnvironment(),
                new MultiChannelSmsGateway(), SmsConfig.fromEnvironment(), new EmailVerificationService());
    }

    public StationService(Db db, SlotStrategy allocation, FeePolicy fees,
                          MailTransport mailTransport, MailConfig mailConfig) {
        this(db, allocation, fees, new TieredWeightShippingFee(),
                mailTransport, mailConfig,
                new AlipaySandboxGateway(), AlipayConfig.fromEnvironment(),
                new MultiChannelSmsGateway(), SmsConfig.fromEnvironment(), new EmailVerificationService());
    }

    StationService(Db db, SlotStrategy allocation, FeePolicy fees,
                   MailTransport mailTransport, MailConfig mailConfig,
                   EmailVerificationService verification) {
        this(db, allocation, fees, new TieredWeightShippingFee(),
                mailTransport, mailConfig,
                new AlipaySandboxGateway(), AlipayConfig.fromEnvironment(),
                new MultiChannelSmsGateway(), SmsConfig.fromEnvironment(), verification);
    }

    StationService(Db db, SlotStrategy allocation, FeePolicy fees, ShippingFeePolicy shippingFees,
                   MailTransport mailTransport, MailConfig mailConfig,
                   PaymentGateway paymentGateway, AlipayConfig alipayConfig,
                   EmailVerificationService verification) {
        this(db, allocation, fees, shippingFees, mailTransport, mailConfig,
                paymentGateway, alipayConfig, new MultiChannelSmsGateway(), SmsConfig.fromEnvironment(), verification);
    }

    StationService(Db db, SlotStrategy allocation, FeePolicy fees, ShippingFeePolicy shippingFees,
                   MailTransport mailTransport, MailConfig mailConfig,
                   PaymentGateway paymentGateway, AlipayConfig alipayConfig,
                   SmsTransport smsTransport, SmsConfig smsConfig,
                   EmailVerificationService verification) {
        this.db = Objects.requireNonNull(db);
        this.allocation = Objects.requireNonNull(allocation);
        this.fees = Objects.requireNonNull(fees);
        this.shippingFees = Objects.requireNonNull(shippingFees);
        this.mailTransport = Objects.requireNonNull(mailTransport);
        this.mailConfig = Objects.requireNonNull(mailConfig);
        this.paymentGateway = Objects.requireNonNull(paymentGateway);
        this.alipayConfig = Objects.requireNonNull(alipayConfig);
        this.smsTransport = Objects.requireNonNull(smsTransport);
        this.smsConfig = Objects.requireNonNull(smsConfig);
        this.personalPayConfig = PersonalPayConfig.fromEnvironment();
        this.verification = Objects.requireNonNull(verification);
        this.reminderEngine = new ExpiryReminderEngine(this, this.mailTransport);
        if (this.mailConfig.autoEnabled() && this.mailConfig.isConfigured()) {
            this.reminderEngine.start();
        }
        this.maintenanceScheduler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "station-maintenance");
            t.setDaemon(true);
            return t;
        });
        this.asyncNotifyExecutor = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "station-async-notify");
            t.setDaemon(true);
            return t;
        });
        this.maintenanceScheduler.scheduleWithFixedDelay(() -> {
            try {
                sweepExpiredPersonalOrders();
            } catch (RuntimeException ignored) {
                // 演示库重置或短暂断开时静默跳过，下个周期自动恢复
            }
        }, 30L, 30L, TimeUnit.SECONDS);
    }

    /** 界面预估与柜台结算共用同一策略实例，替换 FeePolicy 时无需改动界面代码。 */
    public int estimateFee(Parcel parcel, LocalDateTime now) {
        Objects.requireNonNull(parcel, "包裹记录不能为空");
        Objects.requireNonNull(now, "计算时刻不能为空");
        return parcel.fee(now, fees);
    }

    /** 出站寄件运费实时试算（与入库计费对称，支持自定义 ShippingFeePolicy 替换）。 */
    public int estimateShippingFee(String destProvince, int weightGrams, String carrier, boolean insured) {
        return shippingFees.calculate(destProvince, weightGrams, carrier, insured);
    }

    public String describeShippingFee() {
        return "省内首重 ¥8+¥2/kg · 跨省首重 ¥12+¥4/kg · 偏远首重 ¥18+¥6/kg · 顺丰 +¥6 / EMS +¥2 · 可选保价 +¥2";
    }

    public String describeShippingFee(String destProvince, int weightGrams, String carrier, boolean insured) {
        return shippingFees.describe(destProvince, weightGrams, carrier, insured);
    }

    public SlotStrategy slotStrategy() { return allocation; }
    public FeePolicy feePolicy() { return fees; }
    public ShippingFeePolicy shippingFeePolicy() { return shippingFees; }
    public MailConfig getMailConfig() { return mailConfig; }
    public AlipayConfig getAlipayConfig() { return alipayConfig; }
    public SmsConfig getSmsConfig() { return smsConfig; }
    public PersonalPayConfig getPersonalPayConfig() { return personalPayConfig; }
    public ExpiryReminderEngine.EngineStatus reminderEngineStatus() { return reminderEngine.status(); }
    /** 全局单调递增数据版本号：每次写事务提交成功即自增，供多端轻量轮询无感刷新。 */
    public long dataVersion() { return dataVersion.get(); }
    /** 纯 JDK 数据库连接池运行时指标（复用次数、空闲连接数与总借用次数）。 */
    public Db.PoolStats dbPoolStats() { return db.poolStats(); }

    /** 后台与测试通用：主动清理超过有效期的个人收款码待付单并释放精确金额槽位 live_payable_key。 */
    public int sweepExpiredPersonalOrders() {
        return transaction(true, c -> {
            LocalDateTime ts = now();
            return update(c, """
                UPDATE payment_orders
                SET status='CANCELLED', live_payable_key=NULL
                WHERE status='PENDING' AND expires_at IS NOT NULL AND expires_at <= ?
                """, Timestamp.valueOf(ts));
        });
    }

    /** 供自动化测试注入可控时钟以确定性验证账号防爆破锁定与自动解锁。 */
    void setLoginClockForTest(Clock clock) {
        this.loginGuard = new LoginGuard(clock);
    }

    public void startReminderDaemon() { reminderEngine.start(); }

    @Override
    public void close() {
        maintenanceScheduler.shutdownNow();
        asyncNotifyExecutor.shutdownNow();
        reminderEngine.close();
        db.drainIdle();
    }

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

    /** User 是值对象。必须用引用相等区分登录凭证和通讯录中内容相同的普通记录；内置账号级连续输错临时锁定防爆破与跨终端改密版本号校验。 */
    public User login(String id, String password) {
        String loginId = text(id, "账号", 32);
        require(password != null && !password.isBlank(), "请输入密码");
        LoginGuard guard = this.loginGuard;
        guard.checkAllowed(loginId);
        UserWithVersion verified = transaction(false, c -> {
            UserWithVersion found = first(c,
                "SELECT id,name,role,phone,email,active,pwd,wallet_cents,pw_version FROM users WHERE LOWER(id)=LOWER(?)",
                r -> Passwords.verify(password, r.getString("pwd"))
                        ? new UserWithVersion(readUser(r), r.getInt("pw_version")) : null, loginId);
            if (found == null) {
                guard.recordFailure(loginId);
                long rem = guard.lockedRemainingSeconds(loginId);
                if (rem > 0L) {
                    throw new IllegalArgumentException("连续密码错误次数过多，该账号已临时锁定 " + ((rem + 59L) / 60L) + " 分钟");
                }
                throw new IllegalArgumentException("账号或密码不正确");
            }
            require(found.user().active(), "账号已停用，请联系管理员");
            return found;
        });
        guard.recordSuccess(loginId);
        User user = verified.user();
        synchronized (sessions) {
            sessions.removeIf(entry -> entry.ref.get() == null);
            sessions.add(new SessionEntry(user, verified.pwVersion()));
        }
        return user;
    }

    public void logout(User actor) {
        synchronized (sessions) {
            sessions.removeIf(entry -> entry.ref.get() == null || entry.ref.get() == actor);
        }
    }

    private void invalidateOthers(String id, User keep) {
        synchronized (sessions) {
            sessions.removeIf(entry -> {
                User u = entry.ref.get();
                return u == null || (u != keep && u.id().equalsIgnoreCase(id));
            });
        }
    }

    public void changePassword(User actor, String oldPassword, String newPassword) {
        validatePassword(newPassword);
        int nextVersion = as(actor, true, c -> {
            String hash = first(c, "SELECT pwd FROM users WHERE id=?", r -> r.getString(1), actor.id());
            require(oldPassword != null && Passwords.verify(oldPassword, hash), "原密码不正确");
            require(!newPassword.equals(oldPassword), "新密码与原密码相同");
            update(c, "UPDATE users SET pwd=?, pw_version=pw_version+1 WHERE id=?", Passwords.hash(newPassword), actor.id());
            Integer pv = first(c, "SELECT pw_version FROM users WHERE id=?", r -> r.getInt(1), actor.id());
            log(c, actor, "修改密码", "本人修改登录密码（跨终端版本号升至 v" + (pv == null ? 1 : pv) + "）");
            return pv == null ? 1 : pv;
        });
        synchronized (sessions) {
            for (SessionEntry entry : sessions) {
                if (entry.ref.get() == actor) {
                    entry.pwVersion = nextVersion;
                }
            }
        }
        invalidateOthers(actor.id(), actor);
    }

    /** 允许已登录用户绑定或更新本人用于接收到期提醒的 QQ/校园邮箱。 */
    public void updateOwnEmail(User actor, String rawEmail) {
        String email = validateEmail(rawEmail);
        as(actor, true, c -> {
            update(c, "UPDATE users SET email=? WHERE id=?", email, actor.id());
            log(c, actor, "更新邮箱", actor.id() + " · " + (email.isEmpty() ? "清空提醒邮箱" : email));
            return null;
        }, "ADMIN", "STAFF", "STUDENT");
    }

    /** 允许已登录用户自助维护本人手机号与提醒邮箱（不涉及角色与密码变更）。 */
    public void updateOwnProfile(User actor, String rawPhone, String rawEmail) {
        String phone = trim(rawPhone);
        require(phone.isEmpty() || phone.matches("[0-9]{11}"), "手机号应为 11 位数字，未登记时可留空");
        String email = validateEmail(rawEmail);
        as(actor, true, c -> {
            update(c, "UPDATE users SET phone=?,email=? WHERE id=?", phone, email, actor.id());
            log(c, actor, "更新个人资料", actor.id()
                    + " · 手机 " + (phone.isEmpty() ? "未填" : phone)
                    + " · 邮箱 " + (email.isEmpty() ? "未填" : email));
            return null;
        }, "ADMIN", "STAFF", "STUDENT");
    }

    /** 新同学自助注册：发送 6 位 QQ 邮箱一次性验证码（慢速 SMTPS 严格在数据库事务外执行）。 */
    public VerificationDispatch sendRegistrationCode(String rawStudentId, String rawEmail) {
        String id = identifier(rawStudentId, "学号", 32);
        require(id.length() >= 3, "学号至少 3 位字符");
        String email = validateEmailRequired(rawEmail, "提醒邮箱");
        MailConfig cfg = this.mailConfig;
        require(cfg.isConfigured(), "当前尚未配置 QQ 邮箱 SMTP 授权码，请先由管理员完成发件通道配置后再发送验证码");

        boolean occupiedId = transaction(false, c -> findUser(c, id) != null);
        require(!occupiedId, "该学号或账号已存在，请直接登录或使用忘记密码找回");

        return dispatchVerificationCode(EmailVerificationService.Purpose.REGISTER, id, email, cfg);
    }

    /** 新同学自助注册：校验一次性邮箱验证码后，在写锁内以固定 STUDENT 角色落库并绑定提醒邮箱。 */
    public User registerStudent(String rawStudentId, String rawName, String rawPhone,
                                String rawEmail, String verifyCode, String password) {
        String id = identifier(rawStudentId, "学号", 32);
        require(id.length() >= 3, "学号至少 3 位字符");
        String name = text(rawName, "姓名", 40);
        String phone = trim(rawPhone);
        require(phone.isEmpty() || phone.matches("[0-9]{11}"), "手机号应为 11 位数字，未登记时可留空");
        String email = validateEmailRequired(rawEmail, "提醒邮箱");
        validatePassword(password);

        // 先在事务外完成常量时间一次性验证码校验与销毁，防重放与暴力猜测
        verification.verifyAndConsume(EmailVerificationService.Purpose.REGISTER, id, email, verifyCode);

        String hash = Passwords.hash(password);
        return transaction(true, c -> {
            require(findUser(c, id) == null, "该学号或账号已被注册，请直接登录");
            update(c, "INSERT INTO users(id,name,role,phone,email,active,pwd) VALUES(?,?,'STUDENT',?,?,TRUE,?)",
                    id, name, phone, email, hash);
            User created = findUser(c, id);
            notifyStudent(c, id, "欢迎注册校园快递驿站，您已绑定提醒邮箱 " + email + "，包裹临期时将自动发送 QQ 邮箱提醒。");
            log(c, created, "学生注册", id + " · " + name + " · " + email + " · 邮箱核验通过");
            return created;
        });
    }

    /** 学生自助找回密码：核对学号与已绑定提醒邮箱一致后，经 QQ 邮箱发送 6 位一次性验证码。 */
    public VerificationDispatch sendPasswordResetCode(String rawAccountId, String rawEmail) {
        String id = identifier(rawAccountId, "学生学号", 32);
        String email = validateEmailRequired(rawEmail, "已绑定邮箱");
        MailConfig cfg = this.mailConfig;
        require(cfg.isConfigured(), "当前尚未配置 QQ 邮箱 SMTP 授权码，请先由管理员完成发件通道配置后再发送验证码");

        User target = transaction(false, c -> findUser(c, id));
        require(target != null, "未找到该学号对应的账号");
        require(target.isStudent(), "工作账号（管理员/站员）口令请联系系统维护人员重置，暂不开放公开找回");
        require(target.active(), "该学生账号已停用，请联系管理员处理");
        require(!target.email().isEmpty(), "该学生账号尚未绑定提醒邮箱，请联系管理员在学生管理中重置口令");
        require(target.email().equalsIgnoreCase(email), "填写的邮箱与该学号绑定的提醒邮箱不一致");

        return dispatchVerificationCode(EmailVerificationService.Purpose.RESET_PASSWORD, target.id(), target.email(), cfg);
    }

    /** 学生自助找回密码：核验 6 位一次性验证码后在写锁内重置 PBKDF2 密码并强制踢出全部旧会话。 */
    public void resetStudentPassword(String rawAccountId, String rawEmail, String verifyCode, String newPassword) {
        String id = identifier(rawAccountId, "学生学号", 32);
        String email = validateEmailRequired(rawEmail, "已绑定邮箱");
        validatePassword(newPassword);

        // 先查目标规范学号与绑定邮箱，保证验证码键大小写一致
        User precheck = transaction(false, c -> findUser(c, id));
        require(precheck != null, "未找到该学号对应的账号");
        require(precheck.isStudent(), "工作账号（管理员/站员）口令请联系系统维护人员重置");
        require(precheck.active(), "该学生账号已停用，请联系管理员处理");
        require(!precheck.email().isEmpty() && precheck.email().equalsIgnoreCase(email),
                "填写的邮箱与该学号绑定的提醒邮箱不一致");

        verification.verifyAndConsume(EmailVerificationService.Purpose.RESET_PASSWORD,
                precheck.id(), precheck.email(), verifyCode);

        String hash = Passwords.hash(newPassword);
        String canonicalId = transaction(true, c -> {
            User target = findUser(c, precheck.id());
            require(target != null && target.isStudent() && target.active(), "账号状态已变更，请重试");
            require(!target.email().isEmpty() && target.email().equalsIgnoreCase(email), "绑定邮箱已变更，请重新获取验证码");
            update(c, "UPDATE users SET pwd=?, pw_version=pw_version+1 WHERE id=?", hash, target.id());
            notifyStudent(c, target.id(), "您的登录口令已于 " + now() + " 通过邮箱验证码重置，如非本人操作请及时联系管理员。");
            log(c, target, "邮箱重置密码", target.id() + " · " + target.email() + " · 验证码核验通过");
            return target.id();
        });
        invalidateOthers(canonicalId, null);
    }

    private VerificationDispatch dispatchVerificationCode(
            EmailVerificationService.Purpose purpose, String accountId, String email, MailConfig cfg) {
        EmailVerificationService.IssuedCode issued = verification.issue(purpose, accountId, email);
        int ttlMin = Math.max(1, (issued.ttlSeconds() + 59) / 60);
        MailTransport.MailMessage msg = QqSmtpTransport.buildVerificationMessage(
                purpose.label(), accountId, email, issued.code(), ttlMin, cfg, now());
        try {
            mailTransport.send(cfg, msg);
        } catch (IOException e) {
            verification.rollback(issued);
            throw new IllegalStateException("验证码邮件发送失败：" + e.getMessage(), e);
        }
        String tip = "6 位验证码已由 " + cfg.fromAddress() + " 发送至 " + email + "（" + ttlMin + " 分钟内有效），请查收邮箱。";
        return new VerificationDispatch(email, ttlMin, issued.cooldownSeconds(), tip);
    }

    /** 同一读事务内获取页面快照，避免统计页与列表页来自两次不同的刷新。 */
    public Snapshot load(User actor) {
        return as(actor, false, c -> {
            boolean student = actor.isStudent();
            boolean admin = actor.isAdmin();
            List<User> users = student
                ? list(c, """
                    SELECT id,name,role,
                           CASE WHEN id=? THEN phone ELSE '' END AS phone,
                           CASE WHEN id=? THEN email ELSE '' END AS email,
                           active,
                           CASE WHEN id=? THEN wallet_cents ELSE 0 END AS wallet_cents
                    FROM users WHERE active=TRUE AND role='STUDENT' ORDER BY id
                    """, StationMappers::readUser, actor.id(), actor.id(), actor.id())
                : admin
                    ? list(c, "SELECT id,name,role,phone,email,active,wallet_cents FROM users ORDER BY id", StationMappers::readUser)
                    // 站员（STAFF）最小权限：学生目录彻底脱敏余额字段（恒归零），严防旁路窥探全校学生资金余额
                    : list(c, "SELECT id,name,role,phone,email,active,0 AS wallet_cents FROM users ORDER BY id", StationMappers::readUser);
            List<Kind> kinds = list(c, "SELECT * FROM kinds ORDER BY id", StationMappers::readKind);
            List<Slot> slots = student ? List.of() :
                list(c, "SELECT * FROM slots ORDER BY zone,id", StationMappers::readSlot);
            List<Parcel> rawParcels = student
                ? list(c, "SELECT * FROM parcels WHERE student_id=? OR delegate_id=? ORDER BY arrived DESC,id DESC",
                       StationMappers::readParcel, actor.id(), actor.id())
                : list(c, "SELECT * FROM parcels ORDER BY arrived DESC,id DESC", StationMappers::readParcel);
            List<Notice> notices = student
                ? list(c, "SELECT * FROM notices WHERE student_id=? ORDER BY created DESC,id DESC LIMIT " + SNAPSHOT_LOG_LIMIT,
                       StationMappers::readNotice, actor.id())
                : list(c, "SELECT * FROM notices ORDER BY created DESC,id DESC LIMIT " + SNAPSHOT_LOG_LIMIT, StationMappers::readNotice);
            List<Event> rawEvents = student ? List.of() :
                list(c, "SELECT * FROM events ORDER BY created DESC,id DESC LIMIT " + SNAPSHOT_LOG_LIMIT, r ->
                    new Event(r.getLong("id"), r.getString("actor_id"), r.getString("action"),
                              r.getString("detail"), time(r, "created")));
            List<Event> events = admin ? rawEvents : (student ? List.of() : StationEventFilter.filterForStaff(rawEvents));
            List<EmailReminder> reminders = student
                ? list(c, "SELECT * FROM email_reminders WHERE student_id=? ORDER BY sent_at DESC,id DESC LIMIT " + SNAPSHOT_LOG_LIMIT,
                       StationMappers::readEmailReminder, actor.id())
                : list(c, "SELECT * FROM email_reminders ORDER BY sent_at DESC,id DESC LIMIT " + SNAPSHOT_LOG_LIMIT,
                       StationMappers::readEmailReminder);
            List<Delegation> delegations = student
                ? list(c, """
                    SELECT d.*, p.tracking, uo.phone AS owner_phone, ud.phone AS delegate_phone
                    FROM delegations d
                    JOIN parcels p ON p.id = d.parcel_id
                    JOIN users uo ON uo.id = d.owner_id
                    JOIN users ud ON ud.id = d.delegate_id
                    WHERE d.owner_id=? OR d.delegate_id=?
                    ORDER BY d.id DESC
                    """, r -> readDelegationFor(r, actor), actor.id(), actor.id())
                : list(c, """
                    SELECT d.*, p.tracking, uo.phone AS owner_phone, ud.phone AS delegate_phone
                    FROM delegations d
                    JOIN parcels p ON p.id = d.parcel_id
                    JOIN users uo ON uo.id = d.owner_id
                    JOIN users ud ON ud.id = d.delegate_id
                    ORDER BY d.id DESC
                    """, r -> readDelegationFor(r, actor));

            List<ParcelCase> cases = student
                ? list(c, """
                    SELECT pc.*, p.tracking, p.student_id
                    FROM parcel_cases pc
                    JOIN parcels p ON p.id = pc.parcel_id
                    WHERE p.student_id=? OR p.delegate_id=?
                    ORDER BY pc.id DESC
                    """, StationMappers::readParcelCase, actor.id(), actor.id())
                : list(c, """
                    SELECT pc.*, p.tracking, p.student_id
                    FROM parcel_cases pc
                    JOIN parcels p ON p.id = pc.parcel_id
                    ORDER BY pc.id DESC
                    """, StationMappers::readParcelCase);

            // 信用分汇总与流水（一次性聚合，避免 N+1 查询）
            Map<String, int[]> creditStats = loadCreditStatsMap(c);
            List<CreditSummary> credits = new ArrayList<>();
            for (User u : users) {
                if (!u.isStudent()) continue;
                if (student && !actor.id().equals(u.id())) continue;
                credits.add(buildCreditSummary(u.id(), u.name(), creditStats.get(u.id())));
            }
            credits.sort(Comparator.comparingInt(CreditSummary::score).reversed()
                    .thenComparing(CreditSummary::studentId));

            List<CreditRecord> creditLogs = student
                ? list(c, "SELECT * FROM credit_ledger WHERE student_id=? ORDER BY id DESC",
                       StationMappers::readCreditRecord, actor.id())
                : list(c, "SELECT * FROM credit_ledger ORDER BY id DESC",
                       StationMappers::readCreditRecord);

            // 公开代取广场挂单（学生端对非本人待抢单严格隐藏学号、姓名、运单号与精确门牌）
            List<PoolOrder> poolOrders = student
                ? list(c, """
                    SELECT dp.*, p.tracking, p.kind_id, k.name AS kind_name, u.name AS owner_name
                    FROM delegation_pool dp
                    JOIN parcels p ON p.id = dp.parcel_id
                    JOIN kinds k ON k.id = p.kind_id
                    JOIN users u ON u.id = dp.owner_id
                    WHERE dp.status='OPEN' OR dp.owner_id=? OR dp.claimed_by=?
                    ORDER BY CASE WHEN dp.status='OPEN' THEN 0 ELSE 1 END, dp.id DESC
                    """, r -> readPoolOrderFor(r, actor, creditStats), actor.id(), actor.id())
                : list(c, """
                    SELECT dp.*, p.tracking, p.kind_id, k.name AS kind_name, u.name AS owner_name
                    FROM delegation_pool dp
                    JOIN parcels p ON p.id = dp.parcel_id
                    JOIN kinds k ON k.id = p.kind_id
                    JOIN users u ON u.id = dp.owner_id
                    ORDER BY CASE WHEN dp.status='OPEN' THEN 0 ELSE 1 END, dp.id DESC
                    """, r -> readPoolOrderFor(r, actor, creditStats));

            // 安全脱敏：若学生作为受托人尚未点击“确认接单”（PENDING_ACCEPT），服务端严格隐藏 6 位取件码
            List<Parcel> parcels;
            if (student && !delegations.isEmpty()) {
                Set<Long> pendingAcceptParcelIds = new HashSet<>();
                for (Delegation d : delegations) {
                    if (d.isPendingAccept() && actor.id().equals(d.delegateId())) {
                        pendingAcceptParcelIds.add(d.parcelId());
                    }
                }
                if (pendingAcceptParcelIds.isEmpty()) {
                    parcels = rawParcels;
                } else {
                    List<Parcel> masked = new ArrayList<>(rawParcels.size());
                    for (Parcel p : rawParcels) {
                        if (p.waiting() && !actor.id().equals(p.studentId()) && pendingAcceptParcelIds.contains(p.id())) {
                            masked.add(new Parcel(p.id(), p.tracking(), p.studentId(), p.kindId(), p.slotId(),
                                    "", p.arrived(), p.freeHours(), p.dailyCents(), p.delegateId(),
                                    p.picked(), p.pickerId(), p.paidCents(), p.disposal()));
                        } else {
                            masked.add(p);
                        }
                    }
                    parcels = masked;
                }
            } else {
                parcels = rawParcels;
            }
            List<OutboundOrder> outbounds = student
                ? list(c, "SELECT * FROM outbound_orders WHERE student_id=? ORDER BY id DESC",
                       StationMappers::readOutboundOrder, actor.id())
                : list(c, "SELECT * FROM outbound_orders ORDER BY CASE WHEN status IN ('CREATED','WEIGHED','PAID') THEN 0 ELSE 1 END, id DESC",
                       StationMappers::readOutboundOrder);

            List<PaymentOrder> payments = admin
                ? list(c, "SELECT * FROM payment_orders ORDER BY CASE WHEN status='PENDING' THEN 0 ELSE 1 END, id DESC LIMIT " + SNAPSHOT_LOG_LIMIT,
                       StationMappers::readPaymentOrder)
                : student
                    ? list(c, "SELECT * FROM payment_orders WHERE student_id=? ORDER BY id DESC LIMIT " + SNAPSHOT_LOG_LIMIT,
                           StationMappers::readPaymentOrder, actor.id())
                    : List.of();

            List<WalletRecord> walletLogs = admin
                ? list(c, "SELECT * FROM wallet_ledger ORDER BY id DESC LIMIT " + SNAPSHOT_LOG_LIMIT, StationMappers::readWalletRecord)
                : student
                    ? list(c, "SELECT * FROM wallet_ledger WHERE student_id=? ORDER BY id DESC LIMIT " + SNAPSHOT_LOG_LIMIT,
                           StationMappers::readWalletRecord, actor.id())
                    : List.of();

            List<SmsRecord> smsLogs = student
                ? list(c, "SELECT * FROM sms_logs WHERE student_id=? ORDER BY sent_at DESC,id DESC LIMIT " + SNAPSHOT_LOG_LIMIT,
                       StationMappers::readSmsRecord, actor.id())
                : list(c, "SELECT * FROM sms_logs ORDER BY sent_at DESC,id DESC LIMIT " + SNAPSHOT_LOG_LIMIT,
                       StationMappers::readSmsRecord);

            return new Snapshot(users, kinds, slots, parcels, notices, events, reminders,
                    delegations, cases, poolOrders, credits, creditLogs,
                    outbounds, payments, walletLogs, smsLogs, now());
        }, "ADMIN", "STAFF", "STUDENT");
    }

    public void saveStudent(User actor, User student, String password, boolean create) {
        require(student != null && "STUDENT".equals(student.role()), "只能维护学生账号");
        String id = identifier(student.id(), "学号", 32);
        String name = text(student.name(), "姓名", 40);
        String phone = trim(student.phone());
        require(phone.isEmpty() || phone.matches("[0-9]{11}"), "手机号应为 11 位数字，未登记时可留空");
        String email = validateEmail(student.email());
        boolean reset = password != null && !password.isBlank();
        if (create || reset) validatePassword(password);
        as(actor, true, c -> {
            User existing = findUser(c, id);
            if (create) {
                require(existing == null, "该学号或账号已存在");
                update(c, "INSERT INTO users(id,name,role,phone,email,active,pwd) VALUES(?,?,'STUDENT',?,?,?,?)",
                       id, name, phone, email, student.active(), Passwords.hash(password));
            } else {
                require(existing != null && existing.role().equals("STUDENT"), "找不到要修改的学生");
                require(existing.id().equals(id), "编辑时请保持原学号");
                if (!student.active()) {
                    require(!exists(c, "SELECT 1 FROM parcels WHERE picked IS NULL AND (student_id=? OR delegate_id=?)",
                                    id, id), "该生尚有待取包裹或代取委托，请先取件或撤销委托");
                    require(!exists(c, "SELECT 1 FROM delegations WHERE live_parcel_id IS NOT NULL AND (owner_id=? OR delegate_id=?)",
                                    id, id), "该生尚有未完结的代取交接或异常申诉，请先结单后再停用");
                    require(!exists(c, "SELECT 1 FROM delegation_pool WHERE live_parcel_id IS NOT NULL AND owner_id=?",
                                    id), "该生尚有公开代取广场待抢挂单，请先撤单后再停用");
                    require(!exists(c, "SELECT 1 FROM outbound_orders WHERE student_id=? AND status IN ('CREATED','WEIGHED','PAID')",
                                    id), "该生尚有未揽收的在线寄件单，请先完成揽收或取消后再停用");
                }
                update(c, "UPDATE users SET name=?,phone=?,email=?,active=? WHERE id=?",
                       name, phone, email, student.active(), id);
                if (reset) {
                    update(c, "UPDATE users SET pwd=?, pw_version=pw_version+1 WHERE id=?", Passwords.hash(password), id);
                } else if (!student.active()) {
                    update(c, "UPDATE users SET pw_version=pw_version+1 WHERE id=?", id);
                }
            }
            log(c, actor, create ? "新增学生" : "修改学生",
                id + " · " + name + (email.isEmpty() ? "" : " · " + email)
                + status(student.active()) + (!create && reset ? " · 已重置密码" : ""));
            return null;
        }, "ADMIN");
        if (!create && (!student.active() || reset)) invalidateOthers(id, null);
    }

    /** 管理员专属：新增或维护驿站值班站员账号（启停离职站员或重置口令时即时踢出其在线会话）。 */
    public void saveStaff(User actor, User staffUser, String password, boolean create) {
        require(staffUser != null && "STAFF".equals(staffUser.role()), "只能维护站员账号");
        String id = identifier(staffUser.id(), "站员工号", 32);
        String name = text(staffUser.name(), "站员姓名", 40);
        String phone = trim(staffUser.phone());
        require(phone.isEmpty() || phone.matches("[0-9]{11}"), "手机号应为 11 位数字，未登记时可留空");
        String email = validateEmail(staffUser.email());
        boolean reset = password != null && !password.isBlank();
        if (create || reset) validatePassword(password);
        as(actor, true, c -> {
            User existing = findUser(c, id);
            if (create) {
                require(existing == null, "该工号或账号已存在");
                update(c, "INSERT INTO users(id,name,role,phone,email,active,pwd) VALUES(?,?,'STAFF',?,?,?,?)",
                       id, name, phone, email, staffUser.active(), Passwords.hash(password));
            } else {
                require(existing != null && "STAFF".equals(existing.role()), "找不到要修改的站员账号");
                require(existing.id().equals(id), "编辑时请保持原站员工号");
                update(c, "UPDATE users SET name=?,phone=?,email=?,active=? WHERE id=?",
                       name, phone, email, staffUser.active(), id);
                if (reset) {
                    update(c, "UPDATE users SET pwd=?, pw_version=pw_version+1 WHERE id=?", Passwords.hash(password), id);
                } else if (!staffUser.active()) {
                    update(c, "UPDATE users SET pw_version=pw_version+1 WHERE id=?", id);
                }
            }
            log(c, actor, create ? "新增站员" : "修改站员",
                id + " · " + name + (email.isEmpty() ? "" : " · " + email)
                + status(staffUser.active()) + (!create && reset ? " · 已重置密码" : ""));
            return null;
        }, "ADMIN");
        if (!create && (!staffUser.active() || reset)) invalidateOthers(id, null);
    }

    /** 管理员专属：更新 QQ 邮箱发件通道配置（默认从 1265466664@qq.com 经 smtp.qq.com:465 发送）。 */
    public void updateMailConfig(User actor, MailConfig incoming, boolean persistLocal) {
        Objects.requireNonNull(incoming, "邮箱配置不能为空");
        validateEmailRequired(incoming.fromAddress(), "发件人邮箱");
        MailConfig merged = incoming.withPasswordPreserved(this.mailConfig);
        as(actor, true, c -> {
            log(c, actor, "邮箱配置", merged.fromAddress() + " · " + merged.host() + ":" + merged.port()
                    + " · 提前 " + merged.leadHours() + " 小时 · " + (merged.autoEnabled() ? "自动巡检开启" : "手动触发"));
            return null;
        }, "ADMIN");
        this.mailConfig = merged;
        if (persistLocal) {
            try {
                MailConfig.saveUserLocalConfig(merged);
            } catch (IOException e) {
                throw new IllegalStateException("邮箱配置已在内存生效，但写入用户主目录私有配置失败：" + e.getMessage(), e);
            }
        }
        if (merged.autoEnabled() && merged.isConfigured()) {
            reminderEngine.triggerBackgroundScan();
        }
    }

    /** 管理员专属：发送测试邮件验证 1265466664@qq.com -> 目标邮箱 SMTPS 链路（在事务外执行慢速网络 I/O）。 */
    public String sendTestEmail(User actor, String targetEmail) {
        String to = validateEmailRequired(targetEmail, "测试收件邮箱");
        verifySessionAndRole(actor, "ADMIN");
        MailConfig cfg = this.mailConfig;
        require(cfg.isConfigured(), "请先填写 QQ 邮箱 16 位 SMTP 授权码后再发送测试邮件");
        MailTransport.MailMessage msg = QqSmtpTransport.buildTestMessage(to, cfg, now());
        try {
            mailTransport.send(cfg, msg);
        } catch (IOException e) {
            throw new IllegalStateException("测试邮件发送失败：" + e.getMessage(), e);
        }
        as(actor, true, c -> {
            log(c, actor, "测试邮件", cfg.fromAddress() + " → " + to + " · SMTPS 连通");
            return null;
        }, "ADMIN");
        return "测试邮件已由 " + cfg.fromAddress() + " 成功发往 " + to + "，请查收！";
    }

    /** 触发一轮到期/超时包裹扫描并经由 wait/notifyAll 异步生产者-消费者队列完成 QQ 邮箱投递。 */
    public ReminderBatchReport triggerExpiryReminders(User actor) {
        verifySessionAndRole(actor, "ADMIN", "STAFF");
        MailConfig cfg = this.mailConfig;
        List<ReminderCandidate> candidates = scanReminderCandidates(cfg.leadHours());
        return reminderEngine.dispatchCandidatesAndWait(actor.id(), candidates, true, 45);
    }

    /** 针对单件在库包裹即时发送 QQ 邮箱催取提醒（支持临时指定收件邮箱用于现场演示）。 */
    public EmailReminder sendManualParcelReminder(User actor, long parcelId, String overrideEmail) {
        verifySessionAndRole(actor, "ADMIN", "STAFF");
        String custom = validateEmail(overrideEmail);
        ReminderCandidate candidate = loadSingleCandidate(parcelId, "MANUAL");
        String recipient = !custom.isEmpty() ? custom : candidate.student().email();
        require(!recipient.isEmpty(), "该收件学生尚未登记提醒邮箱，请先在学生管理中补充邮箱或临时填写收件地址");
        return reminderEngine.dispatchSingleAndWait(actor.id(), candidate, recipient, false, 30);
    }

    /** 只读事务（REPEATABLE READ）扫描尚未发过同阶段邮件的即将超时或已超时在库包裹。 */
    List<ReminderCandidate> scanReminderCandidates(int leadHours) {
        return transaction(false, c -> {
            LocalDateTime current = now();
            List<Parcel> waiting = list(c, "SELECT * FROM parcels WHERE picked IS NULL ORDER BY arrived ASC,id ASC",
                    StationMappers::readParcel);
            if (waiting.isEmpty()) return List.of();

            Map<String, User> userMap = new HashMap<>();
            for (User u : list(c, "SELECT id,name,role,phone,email,active FROM users", StationMappers::readUser)) {
                userMap.put(u.id(), u);
            }
            Map<String, Kind> kindMap = new HashMap<>();
            for (Kind k : list(c, "SELECT * FROM kinds", StationMappers::readKind)) {
                kindMap.put(k.id(), k);
            }
            Set<String> sentKeys = new HashSet<>(list(c,
                    "SELECT dedupe_key FROM email_reminders WHERE dedupe_key IS NOT NULL",
                    r -> r.getString(1)));

            List<ReminderCandidate> result = new ArrayList<>();
            for (Parcel p : waiting) {
                String stage = null;
                if (p.overdue(current)) stage = "OVERDUE";
                else if (p.dueWithin(current, leadHours)) stage = "DUE_SOON";
                if (stage == null) continue;
                String dedupeKey = p.id() + ":" + stage;
                if (sentKeys.contains(dedupeKey)) continue;
                User student = userMap.get(p.studentId());
                User delegate = p.delegateId() == null ? null : userMap.get(p.delegateId());
                Kind kind = kindMap.get(p.kindId());
                int feeCents = estimateFee(p, current);
                result.add(new ReminderCandidate(p, student, delegate, kind, stage, feeCents, current));
            }
            return List.copyOf(result);
        });
    }

    private ReminderCandidate loadSingleCandidate(long parcelId, String stage) {
        return transaction(false, c -> {
            LocalDateTime current = now();
            Parcel p = first(c, "SELECT * FROM parcels WHERE id=?", StationMappers::readParcel, parcelId);
            require(p != null, "未找到对应包裹记录");
            require(p.waiting(), "该包裹已出库，无需发送到期提醒");
            User student = findUser(c, p.studentId());
            require(student != null, "未找到收件学生信息");
            User delegate = p.delegateId() == null ? null : findUser(c, p.delegateId());
            Kind kind = findKind(c, p.kindId());
            return new ReminderCandidate(p, student, delegate, kind, stage, estimateFee(p, current), current);
        });
    }

    /** 消费者线程完成慢速 SMTPS 网络 I/O 后，以极短写事务落盘邮件审计、站内通知与操作日志。 */
    EmailReminder recordReminderResult(String actorId, long parcelId, String tracking, String studentId,
                                       String recipientEmail, String stage, String status,
                                       String detail, boolean dedupe) {
        return transaction(true, c -> {
            LocalDateTime ts = now();
            String safeDetail = detail == null ? "" : (detail.length() > 240 ? detail.substring(0, 240) : detail);
            String dedupeKey = (dedupe && "SENT".equals(status)) ? (parcelId + ":" + stage) : null;
            if (dedupeKey != null && exists(c, "SELECT 1 FROM email_reminders WHERE dedupe_key=?", dedupeKey)) {
                dedupeKey = null;
            }
            String validActor = exists(c, "SELECT 1 FROM users WHERE id=?", actorId) ? actorId : "admin";
            update(c, """
                INSERT INTO email_reminders(parcel_id,tracking,student_id,recipient_email,stage,status,detail,sent_at,dedupe_key)
                VALUES(?,?,?,?,?,?,?,?,?)
                """, parcelId, tracking, studentId, recipientEmail, stage, status, safeDetail, Timestamp.valueOf(ts), dedupeKey);
            if ("SENT".equals(status)) {
                String stageText = "OVERDUE".equals(stage) ? "已超时催取" : "DUE_SOON".equals(stage) ? "即将到期提醒" : "人工催取提醒";
                notifyStudent(c, studentId, "已向您的邮箱 " + recipientEmail + " 发送包裹 " + tracking + " 的" + stageText + "，请及时领取。");
                update(c, "INSERT INTO events(actor_id,action,detail,created) VALUES(?,?,?,?)",
                        validActor, "邮箱提醒", tracking + " · " + recipientEmail + " · " + stageText, Timestamp.valueOf(ts));
            }
            return first(c, "SELECT * FROM email_reminders WHERE parcel_id=? ORDER BY id DESC LIMIT 1",
                    StationMappers::readEmailReminder, parcelId);
        });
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

    /** 管理员专属：按前缀与起止编号单事务原子批量开设整排货位，任一冲突自动整批回滚。 */
    public int batchCreateSlots(User actor, String rawPrefix, String rawZone, String rawKindId, int startNo, int count) {
        String prefix = text(rawPrefix, "货位前缀", 10).toUpperCase(Locale.ROOT);
        require(prefix.matches("[\\p{IsHan}A-Z0-9_]{1,10}"), "货位前缀仅支持汉字、字母、数字或下划线");
        String zone = text(rawZone, "分区", 20);
        String type = identifier(rawKindId, "类型编号", 20).toUpperCase(Locale.ROOT);
        require(startNo >= 1 && startNo <= 999, "起始编号应在 1 至 999 之间");
        require(count >= 1 && count <= 50, "单次批量新增数量应在 1 至 50 之间");
        return as(actor, true, c -> {
            Kind kind = findKind(c, type);
            require(kind != null && kind.active(), "请选择已启用的快递类型");
            List<String> ids = new ArrayList<>(count);
            for (int i = 0; i < count; i++) {
                int num = startNo + i;
                String id = prefix + "-" + (num < 10 ? "0" : "") + num;
                require(id.length() <= 24, "生成的货位编号超过 24 位：" + id);
                require(!exists(c, "SELECT 1 FROM slots WHERE id=?", id), "货位编号 " + id + " 已存在，请调整前缀或起始编号");
                ids.add(id);
            }
            for (String id : ids) {
                update(c, "INSERT INTO slots(id,zone,kind_id,active) VALUES(?,?,?,TRUE)", id, zone, type);
            }
            String range = ids.get(0) + (ids.size() > 1 ? " ~ " + ids.get(ids.size() - 1) : "");
            log(c, actor, "批量增位", zone + " · " + range + "（共 " + count + " 个 · " + kind.name() + "）");
            return count;
        }, "ADMIN");
    }

    /** 柜台快捷核销检索：支持电子取件二维码负载、6 位有效取件码或运单号秒级定位待取包裹。 */
    public Parcel lookupWaitingParcel(User actor, String rawQuery) {
        QrCode.ParsedScan scan = QrCode.parseScan(rawQuery);
        return as(actor, false, c -> {
            Parcel found = null;
            if (scan.isQrVoucher()) {
                Parcel p = byTracking(c, scan.tracking());
                require(p != null && p.waiting(), "该电子取件二维码对应的包裹已出库或不存在");
                require(MessageDigest.isEqual(
                        p.code().getBytes(StandardCharsets.UTF_8),
                        scan.code().getBytes(StandardCharsets.UTF_8)),
                        "该电子取件二维码已失效（取件码已轮换），请刷新电子凭证");
                return p;
            }
            String q = text(scan.raw(), "取件码或运单号", 40);
            if (q.matches("[0-9]{6}")) {
                found = first(c, "SELECT * FROM parcels WHERE live_code=?", StationMappers::readParcel, q);
            }
            if (found == null) {
                found = first(c, "SELECT * FROM parcels WHERE UPPER(tracking)=? AND picked IS NULL",
                        StationMappers::readParcel, q.toUpperCase(Locale.ROOT));
            }
            require(found != null && found.waiting(), "未找到匹配的在库包裹，请核对二维码、6 位取件码或运单号");
            return found;
        }, "ADMIN", "STAFF");
    }

    /** 站员/管理员柜台移库换位：在写锁下原子更换在库包裹货位并双向通知收件人与代取人。 */
    public Parcel relocateParcel(User actor, long parcelId, String rawTargetSlotId, String rawReason) {
        String targetId = text(rawTargetSlotId, "目标货位编号", 24).toUpperCase(Locale.ROOT);
        String reason = trim(rawReason);
        if (reason.isEmpty()) reason = "货架整理调位";
        require(reason.length() <= 80 && reason.codePoints().noneMatch(Character::isISOControl), "移库原因最多 80 字");
        final String finalReason = reason;
        return as(actor, true, c -> {
            Parcel parcel = first(c, "SELECT * FROM parcels WHERE id=?", StationMappers::readParcel, parcelId);
            require(parcel != null, "未找到对应包裹记录");
            require(parcel.waiting(), "该包裹已出库，无法移库换位");
            require(!parcel.slotId().equalsIgnoreCase(targetId), "包裹已在该货位上，无需重复移库");
            Slot target = first(c, "SELECT * FROM slots WHERE id=?", StationMappers::readSlot, targetId);
            require(target != null && target.active(), "目标货位不存在或已停用");
            Kind parcelKind = findKind(c, parcel.kindId());
            require(target.kindId().equals(parcel.kindId()),
                    "目标货位适用类型与包裹类型不一致（该包裹须存放于" + (parcelKind == null ? parcel.kindId() : parcelKind.name()) + "货位）");
            require(!exists(c, "SELECT 1 FROM parcels WHERE live_slot=?", target.id()), "目标货位当前已被占用，请选择空闲货位");

            int changed = update(c, "UPDATE parcels SET slot_id=?,live_slot=? WHERE id=? AND picked IS NULL",
                    target.id(), target.id(), parcel.id());
            require(changed == 1, "包裹状态已变化，请刷新");
            update(c, "UPDATE delegation_pool SET zone_hint=? WHERE live_parcel_id=?", target.zone(), parcel.id());
            String body = "包裹 " + parcel.tracking() + " 已由货位 " + parcel.slotId() + " 移库至 " + target.id()
                    + "（" + finalReason + "），原取件码 " + parcel.code() + " 不变。";
            notifyStudent(c, parcel.studentId(), body);
            if (parcel.delegateId() != null) {
                String delStatus = first(c, "SELECT status FROM delegations WHERE live_parcel_id=?",
                        r -> r.getString(1), parcel.id());
                if ("PENDING_ACCEPT".equals(delStatus)) {
                    notifyStudent(c, parcel.delegateId(), "受邀代取包裹 " + parcel.tracking()
                            + " 已由货位 " + parcel.slotId() + " 移库至 " + target.id()
                            + "（" + finalReason + "），请确认接单后获取取件码。");
                } else {
                    notifyStudent(c, parcel.delegateId(), body);
                }
            }
            log(c, actor, "移库换位", parcel.tracking() + " · " + parcel.slotId() + " → " + target.id() + " · " + finalReason);
            return first(c, "SELECT * FROM parcels WHERE id=?", StationMappers::readParcel, parcel.id());
        }, "ADMIN", "STAFF");
    }

    /** 发布站内通知（全站广播公告仅限管理员；站员可向具体学生学号发送定向提醒）。 */
    public int publishNotice(User actor, String rawTargetStudentId, String rawBody) {
        String body = text(rawBody, "通知内容", 240);
        String target = trim(rawTargetStudentId);
        boolean broadcast = target.isEmpty() || "ALL".equalsIgnoreCase(target);
        String snippet = body.length() > 48 ? body.substring(0, 48) + "…" : body;
        return as(actor, true, c -> {
            if (broadcast) {
                require(actor.isAdmin(), "仅管理员有权发布全站群发公告，站员请填写具体学号发送定向通知");
                List<String> ids = list(c, "SELECT id FROM users WHERE role='STUDENT' AND active=TRUE ORDER BY id",
                        r -> r.getString(1));
                require(!ids.isEmpty(), "当前没有活跃的学生账号可接收公告");
                for (String sid : ids) notifyStudent(c, sid, "【驿站公告】" + body);
                log(c, actor, "全站公告", "向 " + ids.size() + " 名活跃学生广播 · " + snippet);
                return ids.size();
            } else {
                User stu = activeStudent(c, identifier(target, "收件学生学号", 32));
                notifyStudent(c, stu.id(), "【驿站通知】" + body);
                log(c, actor, "定向通知", stu.id() + "（" + stu.name() + "）· " + snippet);
                return 1;
            }
        }, "ADMIN", "STAFF");
    }

    /** 入库和通知必须同成同败。费率存入包裹，后续调价不会追溯到这次入库；提交后在锁外自动触发取件码短信。 */
    public Parcel receive(User actor, String tracking, String studentId, String kindId) {
        String waybill = trackingId(tracking);
        String recipient = identifier(studentId, "收件人学号", 32);
        String type = identifier(kindId, "类型编号", 20).toUpperCase(Locale.ROOT);
        Parcel saved = as(actor, true, c -> {
            require(!exists(c, "SELECT 1 FROM parcels WHERE tracking=?", waybill), "该运单已登记，不能重复入库");
            User student = activeStudent(c, recipient);
            Kind kind = findKind(c, type);
            require(kind != null && kind.active(), "快递类型不存在或已停用");

            List<Slot> slots = list(c, "SELECT * FROM slots WHERE kind_id=? AND active=TRUE", StationMappers::readSlot, type);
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
        if (smsConfig.autoOnReceive() && saved != null) {
            dispatchParcelSmsBestEffort(actor, saved, "ARRIVAL");
        }
        return saved;
    }

    /** 兼容三参数重载：撤销委托或按默认约定发起待受托人确认的代取委托。 */
    public void delegate(User actor, long parcelId, String delegateId) {
        if (delegateId == null || delegateId.isBlank()) {
            delegate(actor, parcelId, null, "DROP_OFF", "", "", "", true);
        } else {
            delegate(actor, parcelId, delegateId, "DROP_OFF", "请与收件人确认具体放置位置", "", "", true);
        }
    }

    /**
     * 仅收件人可发起、改派或撤销代取委托。
     * 安全机制：发起委托后进入 PENDING_ACCEPT（待受托人确认），确认接单前不向受托人泄露 6 位取件码；
     * 撤销或改派时立即轮换取件码，确保原通知中的旧码即刻失效。
     */
    public void delegate(User actor, long parcelId, String delegateId,
                         String rawDeliveryMode, String rawTargetLocation,
                         String rawOwnerNote, String rawFeeNote, boolean sharePhone) {
        boolean revoke = delegateId == null || delegateId.isBlank();
        String deliveryMode = revoke ? "DROP_OFF" : normalizeDeliveryMode(rawDeliveryMode);
        String targetLocation = revoke ? "" : text(rawTargetLocation, "约定放置/送达地点", 120);
        String ownerNote = revoke ? "" : optionalText(rawOwnerNote, "交付备注", 200);
        String feeNote = revoke ? "" : optionalText(rawFeeNote, "费用与时间约定", 80);

        as(actor, true, c -> {
            Parcel parcel = first(c, "SELECT * FROM parcels WHERE id=? AND student_id=?",
                                  StationMappers::readParcel, parcelId, actor.id());
            require(parcel != null, "只能管理本人收件的包裹");
            require(parcel.waiting(), "该包裹已出库，不能变更委托");
            String oldId = parcel.delegateId();
            String nextId = revoke ? null : activeStudent(c, identifier(delegateId, "代取人学号", 32)).id();
            require(!actor.id().equals(nextId), "不能委托本人代取");
            require(!Objects.equals(nextId, oldId), nextId == null ? "当前没有委托" : "该生已是当前代取人");

            String code = oldId == null ? parcel.code() : newCode(c);
            LocalDateTime ts = now();

            // 终止原活跃代取单与公开广场挂单（如撤销或定向改派），释放唯一活跃键 live_parcel_id
            update(c, "UPDATE delegations SET status='CANCELLED', live_parcel_id=NULL WHERE live_parcel_id=?", parcelId);
            update(c, "UPDATE delegation_pool SET status='CANCELLED', closed_at=?, live_parcel_id=NULL WHERE live_parcel_id=?",
                   Timestamp.valueOf(ts), parcelId);

            if (nextId != null) {
                update(c, """
                    INSERT INTO delegations(parcel_id,owner_id,delegate_id,status,delivery_mode,
                        target_location,owner_note,fee_note,share_phone,created_at,live_parcel_id)
                    VALUES(?,?,?,'PENDING_ACCEPT',?,?,?,?,?,?,?)
                    """, parcelId, actor.id(), nextId, deliveryMode, targetLocation, ownerNote,
                        feeNote, sharePhone, Timestamp.valueOf(ts), parcelId);
            }

            int changed = update(c, "UPDATE parcels SET delegate_id=?,code=?,live_code=? WHERE id=? AND picked IS NULL",
                                 nextId, code, code, parcelId);
            require(changed == 1, "包裹状态已变化，请刷新");

            String label = "包裹 " + parcel.tracking();
            if (oldId != null) {
                notifyStudent(c, oldId, label + " 的代取委托已撤销或改派，原取件码已失效。");
            }
            if (nextId != null) {
                String modeTxt = "FACE_TO_FACE".equals(deliveryMode) ? "当面交接" : "放至指定地点（需拍照留证）";
                notifyStudent(c, nextId, actor.id() + " 邀请你代取" + label + "（货位 " + parcel.slotId()
                        + "），方式：" + modeTxt + "，约定地点：" + targetLocation
                        + "。请在「代取任务」点击确认接单后获取 6 位取件码。");
            }
            notifyStudent(c, actor.id(), label + (nextId == null
                    ? " 已撤销委托，当前取件码已更新为 " + code + "。"
                    : " 已向 " + nextId + " 发起代取委托（约定地点：" + targetLocation + "），待对方确认接单后系统将发放取件码。"));
            String action = nextId == null ? "撤销委托" : oldId == null ? "委托代取" : "变更代取人";
            log(c, actor, action, parcel.tracking() + " · " + (oldId == null ? "无" : oldId)
                    + " → " + (nextId == null ? "无" : nextId)
                    + (nextId == null ? "" : " · 地点：" + targetLocation));
            return null;
        }, "STUDENT");
    }

    /** 受托人确认接受代取委托：进入 ACCEPTED 状态并正式向受托人下发 6 位有效取件码。 */
    public void acceptDelegation(User actor, long parcelId, String rawReplyNote) {
        String replyNote = optionalText(rawReplyNote, "接单留言", 160);
        as(actor, true, c -> {
            Parcel parcel = first(c, "SELECT * FROM parcels WHERE id=? AND delegate_id=?",
                                  StationMappers::readParcel, parcelId, actor.id());
            require(parcel != null, "只能处理委托给本人的包裹");
            require(parcel.waiting(), "该包裹已出库，无法接单");
            Delegation active = findActiveDelegation(c, parcelId, actor);
            require(active != null && actor.id().equals(active.delegateId()), "未找到待您确认的代取委托");
            require(active.isPendingAccept(), "该代取委托已完成确认，无需重复接单");

            LocalDateTime ts = now();
            int changed = update(c, "UPDATE delegations SET status='ACCEPTED', delegate_reply=?, accepted_at=? WHERE id=? AND status='PENDING_ACCEPT'",
                                 replyNote, Timestamp.valueOf(ts), active.id());
            require(changed == 1, "代取委托状态已变化，请刷新");

            notifyStudent(c, actor.id(), "您已接受 " + parcel.studentId() + " 委托的包裹 " + parcel.tracking()
                    + "，货位 " + parcel.slotId() + "，有效取件码 " + parcel.code()
                    + "。请携带本人学生证领取，并按约定交付至：" + active.targetLocation());
            notifyStudent(c, parcel.studentId(), "受托人 " + actor.id() + " 已确认接受包裹 " + parcel.tracking()
                    + " 的代取委托" + (replyNote.isEmpty() ? "" : "（留言：" + replyNote + "）") + "。");
            log(c, actor, "接受代取", parcel.tracking() + " · " + actor.id() + " 确认接单"
                    + (replyNote.isEmpty() ? "" : " · " + replyNote));
            return null;
        }, "STUDENT");
    }

    /** 兼容两参数重载：受托人主动退回代取委托（无附加说明）。 */
    public void declineDelegation(User actor, long parcelId) {
        declineDelegation(actor, parcelId, "");
    }

    /** 受托人主动拒绝或退回代取委托：终止活跃代取单并立即轮换 6 位取件码，防旧凭证冒领。 */
    public void declineDelegation(User actor, long parcelId, String rawReason) {
        String reason = optionalText(rawReason, "退回原因", 160);
        as(actor, true, c -> {
            Parcel parcel = first(c, "SELECT * FROM parcels WHERE id=? AND delegate_id=?",
                                  StationMappers::readParcel, parcelId, actor.id());
            require(parcel != null, "只能退回委托给本人的待取包裹");
            require(parcel.waiting(), "该包裹已出库，无法退回委托");
            String nextCode = newCode(c);
            Delegation activeBefore = findActiveDelegationRaw(c, parcelId);
            boolean wasAccepted = activeBefore != null && activeBefore.isAccepted();
            LocalDateTime ts = now();
            update(c, "UPDATE delegations SET status='DECLINED', delegate_reply=?, live_parcel_id=NULL WHERE live_parcel_id=? AND delegate_id=?",
                   reason, parcelId, actor.id());
            int changed = update(c, "UPDATE parcels SET delegate_id=NULL,code=?,live_code=? WHERE id=? AND picked IS NULL",
                                 nextCode, nextCode, parcelId);
            require(changed == 1, "包裹状态已变化，请刷新");
            if (wasAccepted) {
                recordCreditDelta(c, actor.id(), CREDIT_PENALTY_REVOKE_AFTER_ACCEPT,
                        "已接单后主动退回代取任务", parcel.tracking(), ts);
            }
            notifyStudent(c, parcel.studentId(),
                    "受托人 " + actor.id() + " 已退回包裹 " + parcel.tracking() + " 的代取委托"
                    + (reason.isEmpty() ? "" : "（原因：" + reason + "）")
                    + "，取件码已自动更新为 " + nextCode + "，请本人领取或改派他人。");
            notifyStudent(c, actor.id(),
                    "您已退回 " + parcel.studentId() + " 委托的包裹 " + parcel.tracking() + "，原取件码已失效"
                    + (wasAccepted ? "（接单后退回信用分 -2）。" : "。"));
            log(c, actor, "退回委托", parcel.tracking() + " · " + actor.id() + " → 本人领取"
                    + (wasAccepted ? " · 信用 -2" : "")
                    + (reason.isEmpty() ? "" : " · " + reason));
            return null;
        }, "STUDENT");
    }

    /** 收件人在代取人尚未拍照送达前，实时更新约定放置地点、交付方式、备注与电话共享设置。 */
    public void updateDelegationInstruction(User actor, long parcelId,
                                            String rawDeliveryMode, String rawTargetLocation,
                                            String rawOwnerNote, String rawFeeNote, boolean sharePhone) {
        String deliveryMode = normalizeDeliveryMode(rawDeliveryMode);
        String targetLocation = text(rawTargetLocation, "约定放置/送达地点", 120);
        String ownerNote = optionalText(rawOwnerNote, "交付备注", 200);
        String feeNote = optionalText(rawFeeNote, "费用与时间约定", 80);

        as(actor, true, c -> {
            Delegation active = findActiveDelegation(c, parcelId, actor);
            require(active != null && actor.id().equals(active.ownerId()), "未找到本人名下的活跃代取委托");
            require(active.isPendingAccept() || active.isAccepted() || active.isPicked(),
                    "当前阶段已提交送达或结案，无法再修改交付地点");

            int changed = update(c, """
                UPDATE delegations SET delivery_mode=?, target_location=?, owner_note=?, fee_note=?, share_phone=?
                WHERE id=? AND live_parcel_id=?
                """, deliveryMode, targetLocation, ownerNote, feeNote, sharePhone, active.id(), parcelId);
            require(changed == 1, "代取委托状态已变化，请刷新");

            String modeTxt = "FACE_TO_FACE".equals(deliveryMode) ? "当面交接" : "放至指定地点";
            notifyStudent(c, active.delegateId(), "收件人 " + actor.id() + " 已更新包裹 " + active.tracking()
                    + " 的交付约定：方式【" + modeTxt + "】，地点【" + targetLocation + "】"
                    + (ownerNote.isEmpty() ? "" : "，备注：" + ownerNote));
            log(c, actor, "更新交付约定", active.tracking() + " · " + modeTxt + " · " + targetLocation);
            return null;
        }, "STUDENT");
    }

    /**
     * 工作人员现场核验学生证后录入学号（兼容五参数重载，默认现金收款且无减免）。
     */
    public int checkout(User actor, String tracking, String code, String pickerId, int expectedCents) {
        return checkout(actor, tracking, code, pickerId, expectedCents, "CASH", 0, "");
    }

    /**
     * 工作人员现场核验学生证后录入学号（支持校园余额扣款、微信/支付宝/一卡通/现金多渠道收款登记及管理员专属超期费减免）。
     * 安全防线：若为代取出库，强制要求受托人已确认接单（ACCEPTED），出库后自动进入 PICKED 待交接留证阶段并生成 4 位当面交接码。
     */
    public int checkout(User actor, String tracking, String code, String pickerId, int expectedCents,
                        String rawPayChannel, int waiveCents, String rawWaiveReason) {
        String waybill = trackingId(tracking);
        String picker = identifier(pickerId, "取件人学号", 32);
        String submittedCode = text(code, "取件码", 12);
        String channel = normalizeCounterPayChannel(rawPayChannel);
        require(waiveCents >= 0, "减免金额不能为负数");
        String waiveReason = optionalText(rawWaiveReason, "减免原因", 160);
        if (waiveCents > 0) {
            require(actor != null && actor.isAdmin(), "仅管理员有权执行超期保管费减免");
            require(waiveReason.length() >= 4, "执行超期费减免须填写至少 4 个字的原因");
        }
        return as(actor, true, c -> {
            Parcel parcel = byTracking(c, waybill);
            require(parcel != null, "未找到该运单");
            require(parcel.waiting(), "该包裹已出库，请勿重复操作");
            require(parcel.code().equals(submittedCode), "取件码不正确或已失效");
            String actual = activeStudent(c, picker).id();
            boolean self = actual.equals(parcel.studentId());
            require(parcel.canPickup(actual), "取件人不是收件人，也没有有效委托");

            Delegation activeDel = findActiveDelegation(c, parcel.id(), actor);
            if (!self) {
                require(activeDel != null && actual.equals(activeDel.delegateId()) && activeDel.isAccepted(),
                        "该代取委托尚待受托人确认接单，请受托人先在「代取任务」点击接受委托后再核验出库");
            }
            ParcelCase openCase = findOpenCase(c, parcel.id());
            require(openCase == null || !openCase.isDamageHold(),
                    "该包裹处于破损/异常挂起状态，请先现场验货解除挂起或办理拒收退件");

            LocalDateTime picked = now();
            int rawAmount = fees.calculate(parcel.deadline(), picked, parcel.dailyCents());
            require(rawAmount >= 0 && waiveCents <= rawAmount, "减免金额不能超过当前实时应收费用");
            int payable = rawAmount - waiveCents;
            require(payable == expectedCents, "当前应收 " + yuan(payable) + " 元，请刷新后重新确认");
            String finalChannel = payable == 0 ? (waiveCents > 0 ? "WAIVED" : channel) : channel;

            if (payable > 0 && "WALLET".equals(finalChannel)) {
                debitWallet(c, actual, payable, "PICKUP_FEE", waybill, actor.id(),
                        "包裹 " + waybill + " 超期保管费余额扣款", picked);
            }
            if (payable > 0) {
                recordPaidCounterOrder(c, actual, "PICKUP", parcel.id(), payable, finalChannel,
                        "包裹 " + waybill + " 超期保管费",
                        waiveCents > 0 ? ("管理员减免 " + yuan(waiveCents) + " 元：" + waiveReason) : "",
                        actor.id(), picked);
            }

            int changed = update(c, """
                UPDATE parcels SET picked=?,picker_id=?,paid_cents=?,disposal='PICKED',
                    pay_channel=?,waived_cents=?,waive_reason=?,live_slot=NULL,live_code=NULL
                WHERE id=? AND picked IS NULL
                """, Timestamp.valueOf(picked), actual, payable, finalChannel, waiveCents, waiveReason, parcel.id());
            require(changed == 1, "包裹状态已变化，请刷新");
            if (openCase != null && openCase.isReturnRequest()) {
                update(c, "UPDATE parcel_cases SET status='CANCELLED', handled_by=?, handle_note='收件人改为正常取件，拒收申请自动撤回', handled_at=?, live_parcel_id=NULL WHERE id=?",
                        actor.id(), Timestamp.valueOf(picked), openCase.id());
            }
            update(c, "UPDATE delegation_pool SET status='EXPIRED', closed_at=?, live_parcel_id=NULL WHERE live_parcel_id=?",
                    Timestamp.valueOf(picked), parcel.id());

            String payNote = payable > 0 ? ("（" + Models.channelLabel(finalChannel) + "）")
                    : (waiveCents > 0 ? ("（已减免 " + yuan(waiveCents) + " 元）") : "");
            if (self) {
                if (activeDel != null) {
                    update(c, "UPDATE delegations SET status='SELF_PICKED', live_parcel_id=NULL WHERE id=?", activeDel.id());
                }
                String message = "包裹 " + waybill + " 已由本人领取，实收 " + yuan(payable) + " 元" + payNote + "。";
                notifyStudent(c, parcel.studentId(), message);
                if (parcel.delegateId() != null) {
                    notifyStudent(c, parcel.delegateId(), "包裹 " + waybill + " 已由收件人本人领取，代取委托自动结束。");
                }
                log(c, actor, "本人取件", waybill + " · 取件人 " + actual
                    + " · 实收 " + yuan(payable) + " 元" + payNote + " · 释放货位 " + parcel.slotId());
            } else {
                String handoverCode = newHandoverCode();
                update(c, "UPDATE delegations SET status='PICKED', handover_code=?, picked_at=? WHERE id=?",
                       handoverCode, Timestamp.valueOf(picked), activeDel.id());
                notifyStudent(c, parcel.studentId(), "包裹 " + waybill + " 已由代取人 " + actual
                        + " 核验出库（实收 " + yuan(payable) + " 元" + payNote + "），正在转交途中。当面交接核验码：" + handoverCode
                        + "；如约定放置指定地点请等待对方拍照留证。");
                notifyStudent(c, actual, "您已代取包裹 " + waybill + "（实收 " + yuan(payable)
                        + " 元" + payNote + "），请按约定交付至【" + activeDel.targetLocation()
                        + "】，并在「代取任务」上传现场照片与放置位置（或核验收件人 4 位交接码）完成交接。");
                log(c, actor, "代取出库", waybill + " · 取件人 " + actual
                    + " · 实收 " + yuan(payable) + " 元" + payNote + " · 释放货位 " + parcel.slotId() + " · 待交接留证");
            }
            return payable;
        }, "ADMIN", "STAFF");
    }

    /**
     * 代取人提交“最后一公里”送达凭证：
     * - 放置指定地点（DROP_OFF）：必须上传真实 JPG/PNG/WebP 现场照片（经魔数校验 + SHA-256 存证）并写明实际放置位置；
     * - 当面交接（FACE_TO_FACE）：支持输入收件人 4 位当面交接码一步直签结单，或拍照/留言提交等待收件人确认。
     */
    public Delegation submitDelegationDelivery(User actor, long parcelId,
                                               String rawActualMode, String rawActualLocation,
                                               String rawDeliveryNote, String rawHandoverCode,
                                               byte[] photoBytes) {
        String actualMode = normalizeDeliveryMode(rawActualMode);
        String actualLocation = text(rawActualLocation, "实际放置/交接位置", 120);
        String deliveryNote = optionalText(rawDeliveryNote, "送达留言", 200);
        String codeInput = trim(rawHandoverCode);

        final byte[] cleanPhoto;
        final String detectedMime;
        final String photoSha;
        if (photoBytes != null && photoBytes.length > 0) {
            require(photoBytes.length <= MAX_PROOF_PHOTO_BYTES, "现场照片大小不能超过 512 KB，请压缩后重试");
            detectedMime = detectImageMime(photoBytes);
            require(detectedMime != null, "仅支持上传真实的 JPG、PNG 或 WebP 现场照片");
            cleanPhoto = Arrays.copyOf(photoBytes, photoBytes.length);
            photoSha = sha256Hex(cleanPhoto);
        } else {
            cleanPhoto = null;
            detectedMime = "";
            photoSha = "";
        }

        return as(actor, true, c -> {
            Delegation active = findActiveDelegationRaw(c, parcelId);
            require(active != null && actor.id().equals(active.delegateId()), "未找到待您交付的代取任务");
            require(active.isPicked() || active.isDelivered(),
                    "仅在已从驿站代取出库后、收件人确认收货前可提交送达凭证");

            boolean hasPhotoAfter = (cleanPhoto != null) || active.hasPhoto();
            LocalDateTime ts = now();

            if (cleanPhoto != null) {
                update(c, "DELETE FROM delegation_photos WHERE delegation_id=?", active.id());
                update(c, """
                    INSERT INTO delegation_photos(delegation_id,mime_type,photo_bytes,sha256,size_bytes,uploaded_by,uploaded_at)
                    VALUES(?,?,?,?,?,?,?)
                    """, active.id(), detectedMime, cleanPhoto, photoSha, cleanPhoto.length, actor.id(), Timestamp.valueOf(ts));
            }

            String finalMime = cleanPhoto != null ? detectedMime : active.proofMime();
            String finalSha = cleanPhoto != null ? photoSha : active.proofSha256();
            int finalSize = cleanPhoto != null ? cleanPhoto.length : active.proofSize();

            if ("FACE_TO_FACE".equals(actualMode) && !codeInput.isEmpty()) {
                require(codeInput.matches("[0-9]{4}"), "当面交接核验码应为 4 位数字");
                String expectedCode = active.handoverCode();
                require(!expectedCode.isEmpty() && MessageDigest.isEqual(
                        expectedCode.getBytes(StandardCharsets.UTF_8),
                        codeInput.getBytes(StandardCharsets.UTF_8)),
                        "4 位当面交接码不正确，请向收件人核对后重新输入");

                update(c, """
                    UPDATE delegations
                    SET status='CONFIRMED', delivery_mode=?, actual_location=?, delivery_note=?,
                        proof_mime=?, proof_sha256=?, proof_size=?,
                        delivered_at=?, confirmed_at=?, confirm_note='当面交接码核验通过', live_parcel_id=NULL
                    WHERE id=? AND live_parcel_id=?
                    """, actualMode, actualLocation, deliveryNote, finalMime, finalSha, finalSize,
                        Timestamp.valueOf(ts), Timestamp.valueOf(ts), active.id(), parcelId);
                recordCreditDelta(c, actor.id(), CREDIT_BONUS_COMPLETE, "当面验码按时完成代取签收", active.tracking(), ts);
                notifyStudent(c, active.ownerId(), "包裹 " + active.tracking() + " 已由代取人 " + actor.id()
                        + " 于【" + actualLocation + "】当面验码交接并自动签收。");
                notifyStudent(c, actor.id(), "包裹 " + active.tracking() + " 当面交接码核验通过，代取任务已完结（信用分 +" + CREDIT_BONUS_COMPLETE + "）！");
                log(c, actor, "当面验码签收", active.tracking() + " · 地点：" + actualLocation
                        + " · 信用 +" + CREDIT_BONUS_COMPLETE
                        + (hasPhotoAfter ? " · 附照片存证" : ""));
                return findDelegationById(c, active.id(), actor);
            }

            if ("DROP_OFF".equals(actualMode)) {
                require(hasPhotoAfter, "放置到指定地点时必须拍照上传现场放置照片，便于收件人查找与安全留证");
            } else {
                require(hasPhotoAfter || !deliveryNote.isEmpty(),
                        "当面交接未输入 4 位交接码时，请上传交接照片或填写交付说明供收件人确认");
            }

            update(c, """
                UPDATE delegations
                SET status='DELIVERED', delivery_mode=?, actual_location=?, delivery_note=?,
                    proof_mime=?, proof_sha256=?, proof_size=?, delivered_at=?
                WHERE id=? AND live_parcel_id=?
                """, actualMode, actualLocation, deliveryNote, finalMime, finalSha, finalSize,
                    Timestamp.valueOf(ts), active.id(), parcelId);
            String photoTip = hasPhotoAfter ? "并已上传现场照片" : "";
            notifyStudent(c, active.ownerId(), "代取人 " + actor.id() + " 已将包裹 " + active.tracking()
                    + " 交付至【" + actualLocation + "】" + photoTip + "，请前往「我的包裹」查看凭证并确认收货。");
            notifyStudent(c, actor.id(), "您已提交包裹 " + active.tracking() + " 的送达凭证（" + actualLocation + "），等待收件人确认收货。");
            log(c, actor, "提交送达凭证", active.tracking() + " · " + actualLocation
                    + (hasPhotoAfter ? " · 照片 " + (finalSize / 1024 + 1) + "KB" : " · 留言确认"));
            return findDelegationById(c, active.id(), actor);
        }, "STUDENT");
    }

    /** 收件人核验送达照片与实物后确认已收到包裹，彻底完结本次代取交接闭环。 */
    public void confirmDelegationReceipt(User actor, long parcelId, String rawConfirmNote) {
        String confirmNote = optionalText(rawConfirmNote, "签收留言", 160);
        as(actor, true, c -> {
            Delegation active = findActiveDelegation(c, parcelId, actor);
            require(active != null && actor.id().equals(active.ownerId()), "未找到待您确认收货的代取记录");
            require(active.isPicked() || active.isDelivered(), "仅在代取人已从驿站取件后才能确认收货");

            LocalDateTime ts = now();
            int changed = update(c, """
                UPDATE delegations
                SET status='CONFIRMED', confirmed_at=?, confirm_note=?, live_parcel_id=NULL
                WHERE id=? AND live_parcel_id=?
                """, Timestamp.valueOf(ts), confirmNote, active.id(), parcelId);
            require(changed == 1, "代取状态已变化，请刷新");
            recordCreditDelta(c, active.delegateId(), CREDIT_BONUS_COMPLETE, "按时完成代取并获收件人确认签收", active.tracking(), ts);

            notifyStudent(c, active.delegateId(), "收件人 " + actor.id() + " 已确认收到包裹 " + active.tracking()
                    + (confirmNote.isEmpty() ? "" : "（留言：" + confirmNote + "）")
                    + "，代取信用分 +" + CREDIT_BONUS_COMPLETE + "，感谢协助代取！");
            notifyStudent(c, actor.id(), "您已确认收到代取包裹 " + active.tracking() + "，本次代取交接已圆满完成。");
            log(c, actor, "确认代取收货", active.tracking() + " · 收件人确认签收 · 代取人信用 +" + CREDIT_BONUS_COMPLETE
                    + (confirmNote.isEmpty() ? "" : " · " + confirmNote));
            return null;
        }, "STUDENT");
    }

    /** 收件人发起交接异常申诉（如按照片位置未找到、破损或超时未交付），同步流转给驿站站员/管理员介入核查。 */
    public void reportDelegationDispute(User actor, long parcelId, String rawReason) {
        String reason = text(rawReason, "异常情况说明", 200);
        require(reason.length() >= 4, "请至少填写 4 个字的具体异常情况，方便驿站核查处理");
        as(actor, true, c -> {
            Delegation active = findActiveDelegation(c, parcelId, actor);
            require(active != null && actor.id().equals(active.ownerId()), "未找到本人名下可反馈异常的代取交接记录");
            require(active.isPicked() || active.isDelivered(), "仅在代取出库后、确认签收前可发起交接异常申诉");

            LocalDateTime ts = now();
            int changed = update(c, """
                UPDATE delegations SET status='DISPUTED', dispute_reason=?, disputed_at=?
                WHERE id=? AND live_parcel_id=?
                """, reason, Timestamp.valueOf(ts), active.id(), parcelId);
            require(changed == 1, "代取状态已变化，请刷新");

            notifyStudent(c, active.delegateId(), "【代取异常提醒】收件人 " + actor.id() + " 对包裹 " + active.tracking()
                    + " 发起了交接异常反馈：" + reason + "。请及时沟通并配合驿站核查。");
            notifyStudent(c, actor.id(), "您对包裹 " + active.tracking() + " 的代取异常申诉已登记，驿站值班人员将核查出库与照片凭证后介入处理。");
            log(c, actor, "代取异常申诉", active.tracking() + " · " + reason);
            return null;
        }, "STUDENT");
    }

    /** 双方轻量催办提醒：收件人提醒代取人尽快交付拍照，或代取人提醒收件人查看照片并确认收货。 */
    public String remindDelegationHandover(User actor, long parcelId) {
        return as(actor, true, c -> {
            Delegation active = findActiveDelegation(c, parcelId, actor);
            require(active != null, "未找到进行中的代取交接记录");
            if (actor.id().equals(active.ownerId())) {
                require(active.isPicked(), "仅在代取人已出库、尚未提交送达凭证时可发送交付提醒");
                notifyStudent(c, active.delegateId(), "【交付提醒】收件人 " + actor.id() + " 提醒您尽快将已代取的包裹 "
                        + active.tracking() + " 交付至【" + active.targetLocation() + "】并上传现场凭证。");
                log(c, actor, "催办代取交付", active.tracking() + " → " + active.delegateId());
                return "已向代取人 " + active.delegateId() + " 发送交付提醒。";
            }
            if (actor.id().equals(active.delegateId())) {
                require(active.isDelivered(), "仅在已上传送达凭证、等待收件人确认时可发送确认提醒");
                notifyStudent(c, active.ownerId(), "【收货提醒】代取人 " + actor.id() + " 已将包裹 " + active.tracking()
                        + " 放置于【" + active.actualLocation() + "】，请尽快领取并在「我的包裹」点击确认收货。");
                log(c, actor, "催办收货确认", active.tracking() + " → " + active.ownerId());
                return "已向收件人 " + active.ownerId() + " 发送查看照片并确认收货的提醒。";
            }
            throw new IllegalArgumentException("当前账号无权提醒该代取任务");
        }, "STUDENT");
    }

    /** 管理员专属：介入仲裁代取交接异常（兼容三参数重载，默认不扣分）。 */
    public void resolveDelegationDispute(User actor, long parcelId, String rawResolutionNote) {
        resolveDelegationDispute(actor, parcelId, rawResolutionNote, 0);
    }

    /** 管理员专属：介入仲裁代取交接异常，核查监控、出库与拍照证据后录入结论并可选按责扣减代取人信用分。 */
    public void resolveDelegationDispute(User actor, long parcelId, String rawResolutionNote, int delegatePenalty) {
        String note = text(rawResolutionNote, "仲裁处理结论", 200);
        require(note.length() >= 4, "请至少填写 4 个字的处理结论");
        require(delegatePenalty >= 0 && delegatePenalty <= 50, "责任扣分应在 0 至 50 分之间");
        as(actor, true, c -> {
            Delegation active = findActiveDelegation(c, parcelId, actor);
            require(active != null && active.isDisputed(), "该包裹当前没有待仲裁的交接异常申诉");

            LocalDateTime ts = now();
            int changed = update(c, """
                UPDATE delegations
                SET status='RESOLVED', resolved_by=?, resolution_note=?, resolved_at=?, live_parcel_id=NULL
                WHERE id=? AND status='DISPUTED'
                """, actor.id(), note, Timestamp.valueOf(ts), active.id());
            require(changed == 1, "异常单状态已变化，请刷新");

            if (delegatePenalty > 0) {
                recordCreditDelta(c, active.delegateId(), -delegatePenalty,
                        "站方仲裁判定代取责任：" + safeClip(note, 100), active.tracking(), ts);
            }

            String penaltyTip = delegatePenalty > 0 ? "（代取人责任扣分 -" + delegatePenalty + "）" : "";
            String noticeBody = "【驿站异常结案】包裹 " + active.tracking() + " 的代取交接异常已由驿站（" + actor.id()
                    + "）核查结案" + penaltyTip + "，结论：" + note;
            notifyStudent(c, active.ownerId(), noticeBody);
            notifyStudent(c, active.delegateId(), noticeBody);
            log(c, actor, "仲裁代取异常", active.tracking() + penaltyTip + " · " + note);
            return null;
        }, "ADMIN");
    }

    /** 受控读取送达现场照片存证：仅管理员、站员、该包裹收件人与该代取单受托人可访问，严防越权窥探他人照片。 */
    public ProofPhoto loadDelegationPhoto(User actor, long delegationId) {
        return as(actor, false, c -> {
            Delegation d = findDelegationById(c, delegationId, actor);
            require(d != null, "未找到对应的代取交接记录");
            boolean allowed = actor.isAdmin() || actor.isStaff()
                    || actor.id().equals(d.ownerId()) || actor.id().equals(d.delegateId());
            require(allowed, "当前账号无权查看该包裹的送达凭证照片");
            ProofPhoto photo = first(c, "SELECT * FROM delegation_photos WHERE delegation_id=?",
                    r -> new ProofPhoto(
                            r.getLong("delegation_id"),
                            r.getString("mime_type"),
                            r.getBytes("photo_bytes"),
                            r.getString("sha256"),
                            r.getInt("size_bytes"),
                            r.getString("uploaded_by"),
                            time(r, "uploaded_at")),
                    delegationId);
            require(photo != null && photo.bytes().length > 0, "该代取记录尚未上传现场照片");
            return photo;
        }, "ADMIN", "STAFF", "STUDENT");
    }

    // ==================== 电子取件二维码与同人多件原子打包核销 ====================

    /**
     * 受控签发单个在库包裹的电子取件二维码负载（ZZUEXP|V1|<tracking>|<code>）：
     * 仅管理员、站员、收件人本人及「已确认接单」的受托人可获取；未接单代取人严格拒绝。
     */
    public String pickupQrPayload(User actor, long parcelId) {
        return as(actor, false, c -> {
            Parcel p = first(c, "SELECT * FROM parcels WHERE id=?", StationMappers::readParcel, parcelId);
            require(p != null, "未找到该包裹记录");
            require(p.waiting(), "该包裹已出库或已退回，电子取件二维码已失效");
            if (actor.isStudent()) {
                boolean isOwner = actor.id().equals(p.studentId());
                boolean isDelegate = actor.id().equals(p.delegateId());
                require(isOwner || isDelegate, "当前账号无权生成该包裹的取件二维码");
                if (!isOwner) {
                    Delegation d = findActiveDelegation(c, p.id(), actor);
                    require(d != null && d.isAccepted(), "请先在「代取任务」点击确认接单后再获取取件二维码");
                }
            }
            return QrCode.voucherPayload(p.tracking(), p.code());
        }, "ADMIN", "STAFF", "STUDENT");
    }

    /** 受控生成纯黑白矢量取件二维码 SVG（离线零外链，供 Web 电子凭证卡与离线打印展示）。 */
    public String pickupQrSvg(User actor, long parcelId) {
        return QrCode.toSvg(pickupQrPayload(actor, parcelId), 6, 3);
    }

    /**
     * 柜台扫码/合单反查：支持扫描电子取件二维码、输入 6 位取件码、运单号、学生学号或姓名，
     * 自动聚合该取件人名下全部待领件（本人件 + 已接单受托件）及暂不可领的阻断件。
     */
    public PickupBundle lookupPickupBundle(User actor, String rawQuery) {
        return lookupPickupBundle(actor, rawQuery, null);
    }

    public PickupBundle lookupPickupBundle(User actor, String rawQuery, String pickerOverride) {
        QrCode.ParsedScan scan = QrCode.parseScan(rawQuery);
        String overrideId = trim(pickerOverride);
        return as(actor, false, c -> {
            Parcel trigger = null;
            User picker = null;
            String matchSource;

            if (scan.isQrVoucher()) {
                Parcel p = byTracking(c, scan.tracking());
                require(p != null && p.waiting(), "该电子取件二维码对应的包裹已出库、退回或不存在");
                require(MessageDigest.isEqual(
                        p.code().getBytes(StandardCharsets.UTF_8),
                        scan.code().getBytes(StandardCharsets.UTF_8)),
                        "该电子取件二维码已失效（取件码已轮换），请让学生刷新电子凭证后重扫");
                trigger = p;
                matchSource = "电子取件二维码核验命中：" + p.tracking();
            } else {
                String q = scan.raw();
                if (q.matches("[0-9]{6}")) {
                    trigger = first(c, "SELECT * FROM parcels WHERE live_code=?", StationMappers::readParcel, q);
                }
                if (trigger == null) {
                    trigger = first(c, "SELECT * FROM parcels WHERE UPPER(tracking)=? AND picked IS NULL",
                            StationMappers::readParcel, q.toUpperCase(Locale.ROOT));
                }
                if (trigger != null) {
                    matchSource = "运单/取件码反查命中：" + trigger.tracking();
                } else {
                    picker = first(c, "SELECT id,name,role,phone,email,active FROM users WHERE id=? AND role='STUDENT' AND active=TRUE",
                            StationMappers::readUser, q);
                    boolean matchedByPhoneTail = false;
                    if (picker == null && q.matches("[0-9]{4}")) {
                        List<User> byPhoneTail = list(c,
                                "SELECT id,name,role,phone,email,active FROM users WHERE role='STUDENT' AND active=TRUE AND LENGTH(phone)=11 AND phone LIKE ? ORDER BY id",
                                StationMappers::readUser, "%" + q);
                        if (byPhoneTail.size() > 1) {
                            String names = byPhoneTail.stream()
                                    .limit(4)
                                    .map(u -> u.name() + " " + u.id())
                                    .reduce((a, b) -> a + "、" + b).orElse("");
                            throw new IllegalArgumentException("手机尾号 " + q + " 匹配到 " + byPhoneTail.size()
                                    + " 位同学（" + names + "），请改输具体学号或 6 位取件码");
                        }
                        if (byPhoneTail.size() == 1) {
                            picker = byPhoneTail.get(0);
                            matchedByPhoneTail = true;
                        }
                    }
                    if (picker == null) {
                        List<User> byName = list(c, "SELECT id,name,role,phone,email,active FROM users WHERE name=? AND role='STUDENT' AND active=TRUE ORDER BY id",
                                StationMappers::readUser, q);
                        require(byName.size() <= 1, "存在多位同名学生，请输入具体学号或扫描取件二维码");
                        if (byName.size() == 1) picker = byName.get(0);
                    }
                    require(picker != null, "未匹配到在库包裹或活跃学生，请核对二维码、取件码、手机尾号 4 位、运单号或学号");
                    matchSource = matchedByPhoneTail
                            ? ("按手机尾号 " + q + " 聚合：" + picker.name() + "（" + picker.id() + "）")
                            : ("按取件学生学号聚合：" + picker.name() + "（" + picker.id() + "）");
                }
            }

            if (trigger != null) {
                if (!overrideId.isEmpty()) {
                    picker = activeStudent(c, identifier(overrideId, "取件人学号", 32));
                } else {
                    Delegation td = findActiveDelegation(c, trigger.id(), actor);
                    String resolvedId = (trigger.delegateId() != null && td != null && td.isAccepted())
                            ? trigger.delegateId() : trigger.studentId();
                    picker = activeStudent(c, resolvedId);
                }
            }

            final User finalPicker = picker;
            List<Parcel> allWaiting = list(c, """
                SELECT * FROM parcels
                WHERE picked IS NULL AND (student_id=? OR delegate_id=?)
                ORDER BY arrived ASC, id ASC
                """, StationMappers::readParcel, finalPicker.id(), finalPicker.id());

            Map<String, String> userNames = new HashMap<>();
            for (User u : list(c, "SELECT id,name,role,phone,email,active FROM users WHERE role='STUDENT'", StationMappers::readUser)) {
                userNames.put(u.id(), u.name());
            }
            Map<String, String> kindNames = new HashMap<>();
            for (Kind k : list(c, "SELECT * FROM kinds", StationMappers::readKind)) {
                kindNames.put(k.id(), k.name());
            }

            LocalDateTime ts = now();
            List<BundleItem> items = new ArrayList<>(allWaiting.size());
            int pickableCount = 0;
            int totalCents = 0;
            for (Parcel p : allWaiting) {
                boolean delegated = !finalPicker.id().equals(p.studentId());
                ParcelCase openCase = findOpenCase(c, p.id());
                Delegation activeDel = findActiveDelegation(c, p.id(), actor);
                boolean pickable = true;
                String blockReason = "";
                if (openCase != null && openCase.isDamageHold()) {
                    pickable = false;
                    blockReason = "破损/异常挂起，须先验货解挂或退回";
                } else if (delegated && (activeDel == null || !activeDel.isAccepted())) {
                    pickable = false;
                    blockReason = "受托人尚未在「代取任务」确认接单";
                }
                int fee = fees.calculate(p.deadline(), ts, p.dailyCents());
                if (pickable) {
                    pickableCount++;
                    totalCents += fee;
                }
                items.add(new BundleItem(
                        p, delegated,
                        userNames.getOrDefault(p.studentId(), p.studentId()),
                        kindNames.getOrDefault(p.kindId(), p.kindId()),
                        fee, pickable, blockReason));
            }
            return new PickupBundle(finalPicker, trigger == null ? null : trigger.id(),
                    matchSource, items, pickableCount, totalCents, ts);
        }, "ADMIN", "STAFF");
    }

    /** 同人多件单事务原子打包核销（兼容四参数重载，默认现金收款且无减免）。 */
    public BatchCheckoutResult checkoutBatch(User actor, String pickerId, List<Long> rawParcelIds, int expectedTotalCents) {
        return checkoutBatch(actor, pickerId, rawParcelIds, expectedTotalCents, "CASH", 0, "");
    }

    /**
     * 同人多件单事务原子打包核销（支持校园余额一键扣款、多渠道收款登记及管理员超期费减免）：
     * 在单行协调锁 station_lock 下按统一时刻重算每件应收并校验净应收总额 expectedTotalCents，
     * 任一包裹状态冲突、存在破损挂起、代取未接单、余额不足或跨计费边界导致总金额变动时，整批原子回滚。
     */
    public BatchCheckoutResult checkoutBatch(User actor, String pickerId, List<Long> rawParcelIds, int expectedTotalCents,
                                             String rawPayChannel, int waiveCents, String rawWaiveReason) {
        String picker = identifier(pickerId, "取件人学号", 32);
        String channel = normalizeCounterPayChannel(rawPayChannel);
        require(waiveCents >= 0, "减免金额不能为负数");
        String waiveReason = optionalText(rawWaiveReason, "减免原因", 160);
        if (waiveCents > 0) {
            require(actor != null && actor.isAdmin(), "仅管理员有权执行合单超期费减免");
            require(waiveReason.length() >= 4, "执行超期费减免须填写至少 4 个字的原因");
        }
        require(rawParcelIds != null && !rawParcelIds.isEmpty(), "请至少勾选 1 件待核销包裹");
        List<Long> uniqueIds = new ArrayList<>();
        Set<Long> seen = new HashSet<>();
        for (Long id : rawParcelIds) {
            require(id != null && id > 0, "包裹编号无效");
            if (seen.add(id)) uniqueIds.add(id);
        }
        require(uniqueIds.size() <= 20, "单次打包核销最多支持 20 件包裹，请分批办理");

        return as(actor, true, c -> {
            String actual = activeStudent(c, picker).id();
            LocalDateTime picked = now();
            List<Parcel> targets = new ArrayList<>(uniqueIds.size());
            Map<Long, Delegation> delMap = new HashMap<>();
            Map<Long, ParcelCase> caseMap = new HashMap<>();
            Map<Long, Integer> feeMap = new HashMap<>();
            int actualTotal = 0;

            for (long pid : uniqueIds) {
                Parcel p = first(c, "SELECT * FROM parcels WHERE id=?", StationMappers::readParcel, pid);
                require(p != null, "包裹编号 " + pid + " 不存在，请刷新清单");
                require(p.waiting(), "包裹 " + p.tracking() + " 已出库或已退回，整批核销已取消，请刷新后重试");
                require(p.canPickup(actual), "取件人 " + actual + " 无权领取包裹 " + p.tracking());
                ParcelCase openCase = findOpenCase(c, p.id());
                require(openCase == null || !openCase.isDamageHold(),
                        "包裹 " + p.tracking() + " 处于破损/异常挂起状态，请先解除挂起或办理退件");
                Delegation activeDel = findActiveDelegation(c, p.id(), actor);
                boolean self = actual.equals(p.studentId());
                if (!self) {
                    require(activeDel != null && actual.equals(activeDel.delegateId()) && activeDel.isAccepted(),
                            "代取包裹 " + p.tracking() + " 尚待受托人确认接单，禁止代取核销");
                }
                int fee = fees.calculate(p.deadline(), picked, p.dailyCents());
                require(fee >= 0, "包裹 " + p.tracking() + " 计费结果异常");
                actualTotal = Math.addExact(actualTotal, fee);
                targets.add(p);
                if (activeDel != null) delMap.put(p.id(), activeDel);
                if (openCase != null) caseMap.put(p.id(), openCase);
                feeMap.put(p.id(), fee);
            }

            require(waiveCents <= actualTotal, "减免金额不能超过合单实时应收总额");
            int netTotal = actualTotal - waiveCents;
            require(netTotal == expectedTotalCents,
                    "当前合单合计应收 " + yuan(netTotal) + " 元（原确认 " + yuan(expectedTotalCents) + " 元），请刷新后重新确认");
            String finalChannel = netTotal == 0 ? (waiveCents > 0 ? "WAIVED" : channel) : channel;

            if (netTotal > 0 && "WALLET".equals(finalChannel)) {
                debitWallet(c, actual, netTotal, "PICKUP_FEE",
                        targets.get(0).tracking() + (targets.size() > 1 ? "+" + (targets.size() - 1) : ""),
                        actor.id(), "合单 " + targets.size() + " 件超期费余额扣款", picked);
            }
            if (netTotal > 0) {
                recordPaidCounterOrder(c, actual, "PICKUP", targets.get(0).id(), netTotal, finalChannel,
                        "合单 " + targets.size() + " 件超期保管费",
                        waiveCents > 0 ? ("管理员减免 " + yuan(waiveCents) + " 元：" + waiveReason) : "",
                        actor.id(), picked);
            }

            int remainingWaive = waiveCents;
            List<String> trackings = new ArrayList<>(targets.size());
            int selfCount = 0, delegateCount = 0;
            for (Parcel p : targets) {
                int rawFee = feeMap.get(p.id());
                int itemWaive = Math.min(rawFee, remainingWaive);
                remainingWaive -= itemWaive;
                int amount = rawFee - itemWaive;
                String itemCh = amount == 0 && itemWaive > 0 ? "WAIVED" : finalChannel;
                boolean self = actual.equals(p.studentId());
                int changed = update(c, """
                    UPDATE parcels SET picked=?,picker_id=?,paid_cents=?,disposal='PICKED',
                        pay_channel=?,waived_cents=?,waive_reason=?,live_slot=NULL,live_code=NULL
                    WHERE id=? AND picked IS NULL
                    """, Timestamp.valueOf(picked), actual, amount, itemCh, itemWaive,
                        itemWaive > 0 ? waiveReason : "", p.id());
                require(changed == 1, "包裹 " + p.tracking() + " 状态已变化，整批核销已回滚");

                ParcelCase openCase = caseMap.get(p.id());
                if (openCase != null && openCase.isReturnRequest()) {
                    update(c, "UPDATE parcel_cases SET status='CANCELLED', handled_by=?, handle_note='合单正常核销，拒收申请自动撤回', handled_at=?, live_parcel_id=NULL WHERE id=?",
                            actor.id(), Timestamp.valueOf(picked), openCase.id());
                }
                update(c, "UPDATE delegation_pool SET status='EXPIRED', closed_at=?, live_parcel_id=NULL WHERE live_parcel_id=?",
                        Timestamp.valueOf(picked), p.id());

                Delegation activeDel = delMap.get(p.id());
                if (self) {
                    selfCount++;
                    if (activeDel != null) {
                        update(c, "UPDATE delegations SET status='SELF_PICKED', live_parcel_id=NULL WHERE id=?", activeDel.id());
                    }
                    notifyStudent(c, p.studentId(), "包裹 " + p.tracking() + " 已通过合单核销由本人领取，实收 " + yuan(amount) + " 元。");
                    if (p.delegateId() != null) {
                        notifyStudent(c, p.delegateId(), "包裹 " + p.tracking() + " 已由收件人本人领取，代取委托自动结束。");
                    }
                } else {
                    delegateCount++;
                    String handoverCode = newHandoverCode();
                    update(c, "UPDATE delegations SET status='PICKED', handover_code=?, picked_at=? WHERE id=?",
                            handoverCode, Timestamp.valueOf(picked), activeDel.id());
                    notifyStudent(c, p.studentId(), "包裹 " + p.tracking() + " 已由代取人 " + actual
                            + " 合单核验出库（实收 " + yuan(amount) + " 元），当面交接核验码：" + handoverCode + "。");
                    notifyStudent(c, actual, "您已合单代取包裹 " + p.tracking() + "（实收 " + yuan(amount)
                            + " 元），请按约定交付至【" + activeDel.targetLocation() + "】并提交送达凭证。");
                }
                trackings.add(p.tracking());
            }

            log(c, actor, "合单批量出库", "取件人 " + actual + " · 共 " + targets.size() + " 件（自取 "
                    + selfCount + " / 代取 " + delegateCount + "） · 实收 " + yuan(netTotal)
                    + " 元（" + Models.channelLabel(finalChannel) + "） · " + String.join(",", trackings));
            return new BatchCheckoutResult(actual, trackings, selfCount, delegateCount, netTotal);
        }, "ADMIN", "STAFF");
    }

    // ==================== 逆向物流与异常件闭环（拒收退件 / 破损挂起 / 滞留清架） ====================

    /** 收件学生对本人待取包裹提交拒收退件申请（若包裹已破损挂起则保留破损照片存证并转为待退回工单）。 */
    public ParcelCase requestParcelReturn(User actor, long parcelId, String rawReason) {
        String reason = text(rawReason, "拒收退件原因", 180);
        require(reason.length() >= 4, "请至少填写 4 个字的拒收原因，方便站员核验退回快递员");
        return as(actor, true, c -> {
            Parcel p = first(c, "SELECT * FROM parcels WHERE id=? AND student_id=?",
                    StationMappers::readParcel, parcelId, actor.id());
            require(p != null, "只能对本人收件的包裹申请拒收退回");
            require(p.waiting(), "该包裹已出库或已退回，无法申请拒收");
            ParcelCase open = findOpenCase(c, parcelId);
            LocalDateTime ts = now();
            if (open != null) {
                require(!open.isReturnRequest(), "该包裹已提交拒收申请，请等待驿站站员核验退回");
                // 破损挂起件由学生在线确认拒收：保留原破损照片存证，转为 RETURN_REQUEST
                String merged = safeClip(open.reason() + " 【收件人申请拒收】" + reason, 200);
                update(c, "UPDATE parcel_cases SET case_type='RETURN_REQUEST', reason=? WHERE id=?",
                        merged, open.id());
                notifyStudent(c, actor.id(), "您已针对破损异常件 " + p.tracking() + " 确认拒收退回，驿站将交接快递员原路退回。");
                log(c, actor, "破损件申退", p.tracking() + " · " + reason);
                return findCaseById(c, open.id());
            }
            update(c, """
                INSERT INTO parcel_cases(parcel_id,case_type,status,opened_by,reason,has_photo,opened_at,live_parcel_id)
                VALUES(?,'RETURN_REQUEST','OPEN',?,?,FALSE,?,?)
                """, parcelId, actor.id(), reason, Timestamp.valueOf(ts), parcelId);
            update(c, "UPDATE delegation_pool SET status='CANCELLED', closed_at=?, live_parcel_id=NULL WHERE live_parcel_id=?",
                    Timestamp.valueOf(ts), parcelId);
            notifyStudent(c, actor.id(), "包裹 " + p.tracking() + " 拒收退件申请已提交，待站员核验交接快递员后将自动释放货位。");
            log(c, actor, "申请拒收退件", p.tracking() + " · " + reason);
            return findOpenCase(c, parcelId);
        }, "STUDENT");
    }

    /** 收件学生撤回尚未被站方处理的拒收退件申请。 */
    public void cancelParcelReturn(User actor, long parcelId) {
        as(actor, true, c -> {
            Parcel p = first(c, "SELECT * FROM parcels WHERE id=? AND student_id=?",
                    StationMappers::readParcel, parcelId, actor.id());
            require(p != null && p.waiting(), "只能撤回本人待取包裹的拒收申请");
            ParcelCase open = findOpenCase(c, parcelId);
            require(open != null && open.isReturnRequest(), "该包裹当前没有可撤回的拒收申请");
            require(!open.hasPhoto(), "该件附带站方破损挂起存证，请联系站员现场验货后解除挂起");
            LocalDateTime ts = now();
            update(c, "UPDATE parcel_cases SET status='CANCELLED', handled_by=?, handle_note='收件人主动撤回拒收申请', handled_at=?, live_parcel_id=NULL WHERE id=?",
                    actor.id(), Timestamp.valueOf(ts), open.id());
            notifyStudent(c, actor.id(), "您已撤回包裹 " + p.tracking() + " 的拒收申请，包裹恢复正常待取状态。");
            log(c, actor, "撤回拒收申请", p.tracking() + " · 恢复待取");
            return null;
        }, "STUDENT");
    }

    /** 站员/管理员核验学生拒收申请并交接快递员退回：释放货位与取件码、免除超期费、终止关联代取单。 */
    public void confirmParcelReturn(User actor, long parcelId, String rawHandleNote) {
        String note = text(rawHandleNote, "退回交接备注", 180);
        require(note.length() >= 4, "请至少填写 4 个字的退回交接说明（如快递员姓名或原单退回回执）");
        as(actor, true, c -> {
            Parcel p = first(c, "SELECT * FROM parcels WHERE id=?", StationMappers::readParcel, parcelId);
            require(p != null && p.waiting(), "未找到待处理的在库包裹");
            ParcelCase open = findOpenCase(c, parcelId);
            require(open != null && open.isReturnRequest(), "该包裹尚未提交拒收退件申请");

            LocalDateTime ts = now();
            update(c, "UPDATE parcel_cases SET status='APPROVED_RETURNED', handled_by=?, handle_note=?, handled_at=?, live_parcel_id=NULL WHERE id=?",
                    actor.id(), note, Timestamp.valueOf(ts), open.id());
            closeParcelAsDisposal(c, p, "RETURNED", ts);

            notifyStudent(c, p.studentId(), "包裹 " + p.tracking() + " 已由驿站核验退回快递员（" + note + "），已释放货位并免除保管费。");
            if (p.delegateId() != null) {
                notifyStudent(c, p.delegateId(), "包裹 " + p.tracking() + " 已由收件人拒收退回快递员，原代取委托自动取消。");
            }
            log(c, actor, "核验退回快递", p.tracking() + " · 释放货位 " + p.slotId() + " · " + note);
            return null;
        }, "ADMIN", "STAFF");
    }

    /**
     * 站员/管理员登记到站破损或异常包裹（必须拍照上传现场存证）：
     * 强制执行 JPG/PNG/WebP 魔数校验、512 KB 限制与 SHA-256 摘要，挂起期间拦截直接出库。
     */
    public ParcelCase reportParcelException(User actor, long parcelId, String rawReason, byte[] photoBytes) {
        String reason = text(rawReason, "破损/异常情况说明", 180);
        require(reason.length() >= 4, "请至少填写 4 个字的破损或异常情况描述");
        require(photoBytes != null && photoBytes.length > 0, "登记破损或异常件必须上传现场照片存证");
        require(photoBytes.length <= MAX_PROOF_PHOTO_BYTES, "异常现场照片不能超过 512 KB，请压缩后重试");
        String detectedMime = detectImageMime(photoBytes);
        require(detectedMime != null, "仅支持上传真实的 JPG、PNG 或 WebP 异常现场照片");
        byte[] cleanPhoto = Arrays.copyOf(photoBytes, photoBytes.length);
        String sha = sha256Hex(cleanPhoto);

        return as(actor, true, c -> {
            Parcel p = first(c, "SELECT * FROM parcels WHERE id=?", StationMappers::readParcel, parcelId);
            require(p != null && p.waiting(), "只能对在库包裹登记破损/异常挂起");
            ParcelCase existing = findOpenCase(c, parcelId);
            require(existing == null || !existing.isDamageHold(), "该包裹已处于破损/异常挂起状态，请前往异常处置");
            LocalDateTime ts = now();
            if (existing != null) {
                // 若学生此前刚提交拒收申请，先关闭旧记录再建立带照片的异常挂起单
                update(c, "UPDATE parcel_cases SET status='CANCELLED', handled_by=?, handle_note='站方补充破损拍照转为异常挂起', handled_at=?, live_parcel_id=NULL WHERE id=?",
                        actor.id(), Timestamp.valueOf(ts), existing.id());
            }
            update(c, """
                INSERT INTO parcel_cases(parcel_id,case_type,status,opened_by,reason,
                    has_photo,proof_mime,proof_sha256,proof_size,opened_at,live_parcel_id)
                VALUES(?,'DAMAGE_HOLD','OPEN',?,?,TRUE,?,?,?,?,?)
                """, parcelId, actor.id(), reason, detectedMime, sha, cleanPhoto.length, Timestamp.valueOf(ts), parcelId);
            ParcelCase created = findOpenCase(c, parcelId);
            require(created != null, "异常挂起单创建失败");
            update(c, """
                INSERT INTO parcel_case_photos(case_id,mime_type,photo_bytes,sha256,size_bytes,uploaded_by,uploaded_at)
                VALUES(?,?,?,?,?,?,?)
                """, created.id(), detectedMime, cleanPhoto, sha, cleanPhoto.length, actor.id(), Timestamp.valueOf(ts));
            update(c, "UPDATE delegation_pool SET status='EXPIRED', closed_at=?, live_parcel_id=NULL WHERE live_parcel_id=?",
                    Timestamp.valueOf(ts), parcelId);

            notifyStudent(c, p.studentId(), "【异常件挂起】包裹 " + p.tracking() + "（货位 " + p.slotId()
                    + "）发现异常：" + reason + "。站方已拍照留证并暂停出库，请看图核验或申请拒收退回。");
            log(c, actor, "异常件挂起", p.tracking() + " · " + reason + " · 照片 " + (cleanPhoto.length / 1024 + 1) + "KB");
            return created;
        }, "ADMIN", "STAFF");
    }

    /** 站员/管理员处置破损/异常挂起件：可选择「验货无误·解除挂起」恢复正常领取，或「确认破损·退回快递员」释放货位。 */
    public void resolveParcelException(User actor, long parcelId, boolean returnToCourier, String rawHandleNote) {
        String note = text(rawHandleNote, "异常处置结论", 180);
        require(note.length() >= 4, "请至少填写 4 个字的异常处置结论");
        as(actor, true, c -> {
            Parcel p = first(c, "SELECT * FROM parcels WHERE id=?", StationMappers::readParcel, parcelId);
            require(p != null && p.waiting(), "未找到处于在库状态的异常包裹");
            ParcelCase open = findOpenCase(c, parcelId);
            require(open != null && open.isDamageHold(), "该包裹当前不处于破损/异常挂起状态");
            LocalDateTime ts = now();
            if (returnToCourier) {
                update(c, "UPDATE parcel_cases SET status='APPROVED_RETURNED', handled_by=?, handle_note=?, handled_at=?, live_parcel_id=NULL WHERE id=?",
                        actor.id(), note, Timestamp.valueOf(ts), open.id());
                closeParcelAsDisposal(c, p, "RETURNED", ts);
                notifyStudent(c, p.studentId(), "异常包裹 " + p.tracking() + " 经核验确认退回快递员（" + note + "），已释放货位并免除费用。");
                if (p.delegateId() != null) {
                    notifyStudent(c, p.delegateId(), "包裹 " + p.tracking() + " 因破损异常已退回快递员，原代取委托自动取消。");
                }
                log(c, actor, "破损件退回", p.tracking() + " · 释放货位 " + p.slotId() + " · " + note);
            } else {
                update(c, "UPDATE parcel_cases SET status='RESOLVED_RELEASED', handled_by=?, handle_note=?, handled_at=?, live_parcel_id=NULL WHERE id=?",
                        actor.id(), note, Timestamp.valueOf(ts), open.id());
                notifyStudent(c, p.studentId(), "包裹 " + p.tracking() + " 已解除异常挂起（" + note + "），您可凭原取件码正常到站领取。");
                log(c, actor, "解除异常挂起", p.tracking() + " · " + note);
            }
            return null;
        }, "ADMIN", "STAFF");
    }

    /**
     * 管理员专属：长期滞留僵尸件清架归档。
     * 安全防线：仅限管理员执行，且要求包裹已超期至少 72 小时（防止误清正常在库件）；清架后立刻释放货位并取消活跃委托。
     */
    public void clearStaleParcel(User actor, long parcelId, String rawHandleNote) {
        String note = text(rawHandleNote, "清架归档说明", 180);
        require(note.length() >= 4, "请至少填写 4 个字的清架归档说明（如退回网点批次或暂存仓库编号）");
        as(actor, true, c -> {
            Parcel p = first(c, "SELECT * FROM parcels WHERE id=?", StationMappers::readParcel, parcelId);
            require(p != null && p.waiting(), "只能对仍在库滞留的包裹执行清架归档");
            LocalDateTime ts = now();
            long overdueHours = p.overdue(ts) ? Duration.between(p.deadline(), ts).toHours() : -1;
            require(overdueHours >= STALE_CLEAR_MIN_OVERDUE_HOURS,
                    "仅允许清架超期满 " + STALE_CLEAR_MIN_OVERDUE_HOURS + " 小时的长期滞留件（当前超期 "
                    + Math.max(0, overdueHours) + " 小时）");

            ParcelCase open = findOpenCase(c, parcelId);
            if (open != null) {
                update(c, "UPDATE parcel_cases SET status='CLEARED', handled_by=?, handle_note=?, handled_at=?, live_parcel_id=NULL WHERE id=?",
                        actor.id(), note, Timestamp.valueOf(ts), open.id());
            } else {
                update(c, """
                    INSERT INTO parcel_cases(parcel_id,case_type,status,opened_by,reason,
                        has_photo,opened_at,handled_by,handle_note,handled_at,live_parcel_id)
                    VALUES(?,'STALE_CLEAR','CLEARED',?,?,FALSE,?,?,?,?,NULL)
                    """, parcelId, actor.id(), "超期满 " + overdueHours + " 小时无人认领，管理员执行清架归档",
                        Timestamp.valueOf(ts), actor.id(), note, Timestamp.valueOf(ts));
            }
            closeParcelAsDisposal(c, p, "CLEARED", ts);

            notifyStudent(c, p.studentId(), "【滞留清架通知】包裹 " + p.tracking() + " 因长期超期未取（超期 "
                    + overdueHours + " 小时）已由管理员清架归档（" + note + "），原货位与取件码已释放。");
            if (p.delegateId() != null) {
                notifyStudent(c, p.delegateId(), "包裹 " + p.tracking() + " 已因长期滞留清架归档，原代取委托自动结束。");
            }
            log(c, actor, "滞留清架归档", p.tracking() + " · 释放货位 " + p.slotId() + " · 超期 " + overdueHours + "h · " + note);
            return null;
        }, "ADMIN");
    }

    /** 受控读取破损/异常件现场照片：仅管理员、站员、包裹收件人与受托人可查看，无关学生严格拦截。 */
    public CasePhoto loadCasePhoto(User actor, long caseId) {
        return as(actor, false, c -> {
            ParcelCase pc = findCaseById(c, caseId);
            require(pc != null, "未找到对应的异常件工单");
            if (actor.isStudent()) {
                Parcel p = first(c, "SELECT * FROM parcels WHERE id=?", StationMappers::readParcel, pc.parcelId());
                boolean allowed = p != null && (actor.id().equals(p.studentId()) || actor.id().equals(p.delegateId()));
                require(allowed, "当前账号无权查看他人包裹的异常现场照片");
            }
            CasePhoto photo = first(c, "SELECT * FROM parcel_case_photos WHERE case_id=?",
                    r -> new CasePhoto(
                            r.getLong("case_id"),
                            r.getString("mime_type"),
                            r.getBytes("photo_bytes"),
                            r.getString("sha256"),
                            r.getInt("size_bytes"),
                            r.getString("uploaded_by"),
                            time(r, "uploaded_at")),
                    caseId);
            require(photo != null && photo.bytes().length > 0, "该工单尚未上传现场照片");
            return photo;
        }, "ADMIN", "STAFF", "STUDENT");
    }

    private void closeParcelAsDisposal(Connection c, Parcel p, String disposal, LocalDateTime ts) throws SQLException {
        int changed = update(c, """
            UPDATE parcels SET picked=?,picker_id=?,paid_cents=0,disposal=?,live_slot=NULL,live_code=NULL
            WHERE id=? AND picked IS NULL
            """, Timestamp.valueOf(ts), p.studentId(), disposal, p.id());
        require(changed == 1, "包裹状态已变化，请刷新");
        update(c, "UPDATE delegations SET status='CANCELLED', live_parcel_id=NULL WHERE live_parcel_id=?", p.id());
        update(c, "UPDATE delegation_pool SET status='EXPIRED', closed_at=?, live_parcel_id=NULL WHERE live_parcel_id=?",
                Timestamp.valueOf(ts), p.id());
    }

    // ==================== 批量入库上架与离线二维码货架贴纸 ====================

    /**
     * 解析批量入库文本（支持 CSV/TSV/中英文逗号/空格分隔；自动跳过空行与表头）。
     * 每行支持 2 列（运单号, 学号，默认使用 defaultKindId）或 3 列（运单号, 学号, 快递类型）。
     */
    public static List<BatchReceiveRequest> parseBatchReceiveLines(String rawText, String defaultKindId) {
        String defKind = trim(defaultKindId).isEmpty() ? "NORMAL" : trim(defaultKindId).toUpperCase(Locale.ROOT);
        require(rawText != null && !rawText.isBlank(), "请粘贴或导入至少一条待入库包裹记录");
        List<BatchReceiveRequest> out = new ArrayList<>();
        String[] lines = rawText.replace("\r\n", "\n").replace('\r', '\n').split("\n");
        int lineNo = 0;
        for (String line : lines) {
            lineNo++;
            String cleaned = line.strip();
            if (cleaned.isEmpty() || cleaned.startsWith("#")) continue;
            String[] parts = cleaned.split("[,，;；\\t\\s]+");
            if (out.isEmpty() && parts.length >= 2) {
                String h0 = parts[0].toLowerCase(Locale.ROOT);
                if (h0.contains("tracking") || h0.contains("运单") || h0.contains("单号")) continue;
            }
            require(parts.length >= 2 && parts.length <= 3,
                    "第 " + lineNo + " 行格式有误（需 2–3 列：运单号, 学号[, 类型]）：" + cleaned);
            String k = parts.length == 3 && !parts[2].isBlank() ? normalizeKindToken(parts[2]) : defKind;
            out.add(new BatchReceiveRequest(parts[0], parts[1], k));
        }
        require(!out.isEmpty(), "未解析到有效的入库记录，请按“运单号, 学号[, 类型]”逐行填写");
        return List.copyOf(out);
    }

    private static String normalizeKindToken(String raw) {
        String t = trim(raw);
        if ("普通件".equals(t) || "普通".equals(t)) return "NORMAL";
        if ("生鲜件".equals(t) || "生鲜".equals(t)) return "FRESH";
        if ("超大件".equals(t) || "大件".equals(t)) return "LARGE";
        return t.toUpperCase(Locale.ROOT);
    }

    /**
     * 早高峰单事务原子批量入库上架（单批最多 50 件）：
     * 在 station_lock 写锁内逐行校验运单唯一、学生有效与货位余量，并实时更新内存占用集合驱动 LeastLoadedZone 均衡分流；
     * 任一行不合法或货位不足时整批原子回滚，避免半套脏数据。
     */
    public BatchReceiveResult receiveBatch(User actor, List<BatchReceiveRequest> rawRequests) {
        require(rawRequests != null && !rawRequests.isEmpty(), "请至少提交 1 条批量入库记录");
        require(rawRequests.size() <= MAX_BATCH_RECEIVE, "单次批量入库最多支持 " + MAX_BATCH_RECEIVE + " 件，请分批上架");

        List<BatchReceiveRequest> normalized = new ArrayList<>(rawRequests.size());
        Set<String> seenTrackings = new HashSet<>();
        for (int i = 0; i < rawRequests.size(); i++) {
            int rowNo = i + 1;
            BatchReceiveRequest r = rawRequests.get(i);
            require(r != null, "第 " + rowNo + " 行入库记录为空");
            String waybill;
            String recipient;
            String type;
            try {
                waybill = trackingId(r.tracking());
                recipient = identifier(r.studentId(), "收件人学号", 32);
                String rawKind = trim(r.kindId()).isEmpty() ? "NORMAL" : normalizeKindToken(r.kindId());
                type = identifier(rawKind, "类型编号", 20).toUpperCase(Locale.ROOT);
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException("第 " + rowNo + " 行：" + e.getMessage());
            }
            require(seenTrackings.add(waybill), "第 " + rowNo + " 行运单号 " + waybill + " 在本批次中重复");
            normalized.add(new BatchReceiveRequest(waybill, recipient, type));
        }

        BatchReceiveResult result = as(actor, true, c -> {
            Map<String, Kind> kindMap = new HashMap<>();
            for (Kind k : list(c, "SELECT * FROM kinds", StationMappers::readKind)) {
                kindMap.put(k.id(), k);
            }
            Map<String, List<Slot>> slotsByKind = new HashMap<>();
            for (Slot s : list(c, "SELECT * FROM slots WHERE active=TRUE ORDER BY zone,id", StationMappers::readSlot)) {
                slotsByKind.computeIfAbsent(s.kindId(), k -> new ArrayList<>()).add(s);
            }
            Map<String, Set<String>> occupiedByKind = new HashMap<>();
            for (Object[] occ : list(c, "SELECT kind_id, live_slot FROM parcels WHERE live_slot IS NOT NULL",
                    r -> new Object[]{r.getString(1), r.getString(2)})) {
                occupiedByKind.computeIfAbsent((String) occ[0], k -> new HashSet<>()).add((String) occ[1]);
            }
            Set<String> usedCodes = new HashSet<>(list(c,
                    "SELECT live_code FROM parcels WHERE live_code IS NOT NULL", r -> r.getString(1)));

            record PlannedIntake(String waybill, User student, Kind kind, Slot slot, String code) {}
            List<PlannedIntake> plan = new ArrayList<>(normalized.size());

            for (int i = 0; i < normalized.size(); i++) {
                int rowNo = i + 1;
                BatchReceiveRequest item = normalized.get(i);
                require(!exists(c, "SELECT 1 FROM parcels WHERE tracking=?", item.tracking()),
                        "第 " + rowNo + " 行运单号 " + item.tracking() + " 已登记入库，整批已回滚");
                User stu = findUser(c, item.studentId());
                require(stu != null && stu.active() && stu.isStudent(),
                        "第 " + rowNo + " 行收件学号 " + item.studentId() + " 不存在或已停用，整批已回滚");
                Kind kind = kindMap.get(item.kindId());
                require(kind != null && kind.active(),
                        "第 " + rowNo + " 行快递类型 " + item.kindId() + " 不存在或已停用，整批已回滚");

                List<Slot> candidates = slotsByKind.getOrDefault(kind.id(), List.of());
                Set<String> occupied = occupiedByKind.computeIfAbsent(kind.id(), k -> new HashSet<>());
                Slot chosen = allocation.choose(kind.id(), List.copyOf(candidates), Set.copyOf(occupied))
                        .orElseThrow(() -> new IllegalArgumentException(
                                "第 " + rowNo + " 行（" + item.tracking() + "）没有空闲的" + kind.name() + "货位，整批已回滚"));
                require(candidates.contains(chosen) && occupied.add(chosen.id()),
                        "第 " + rowNo + " 行货位分配冲突，整批已回滚");

                String code = nextBatchCode(usedCodes);
                plan.add(new PlannedIntake(item.tracking(), stu, kind, chosen, code));
            }

            LocalDateTime arrived = now();
            List<Parcel> saved = new ArrayList<>(plan.size());
            Map<String, Integer> zoneCount = new TreeMap<>();
            for (PlannedIntake p : plan) {
                update(c, """
                    INSERT INTO parcels(tracking,student_id,kind_id,slot_id,code,arrived,free_hours,daily_cents,live_slot,live_code)
                    VALUES(?,?,?,?,?,?,?,?,?,?)
                    """, p.waybill(), p.student().id(), p.kind().id(), p.slot().id(), p.code(),
                        Timestamp.valueOf(arrived), p.kind().freeHours(), p.kind().dailyCents(), p.slot().id(), p.code());
                notifyStudent(c, p.student().id(), "包裹 " + p.waybill() + " 已到站，货位 " + p.slot().id()
                        + "，取件码 " + p.code() + "。免费保管 " + p.kind().freeHours()
                        + " 小时，逾期每天 " + yuan(p.kind().dailyCents()) + " 元。");
                saved.add(byTracking(c, p.waybill()));
                zoneCount.merge(p.slot().zone(), 1, Integer::sum);
            }

            StringBuilder dist = new StringBuilder();
            zoneCount.forEach((z, cnt) -> {
                if (!dist.isEmpty()) dist.append('/');
                dist.append(z).append(cnt).append("件");
            });
            String sample = saved.size() <= 3
                    ? String.join(",", saved.stream().map(Parcel::tracking).toList())
                    : saved.get(0).tracking() + "~" + saved.get(saved.size() - 1).tracking();
            log(c, actor, "批量入库", "共 " + saved.size() + " 件 · " + sample + " · 分区 " + dist);
            return new BatchReceiveResult(saved, saved.size());
        }, "ADMIN", "STAFF");
        if (smsConfig.autoOnReceive() && result != null) {
            for (Parcel p : result.parcels()) {
                dispatchParcelSmsBestEffort(actor, p, "ARRIVAL");
            }
        }
        return result;
    }

    /** 为指定在库包裹批量生成 100% 离线可打印的纯黑白二维码货架贴纸 HTML（仅管理员/站员）。 */
    public String shelfLabelsHtml(User actor, List<Long> rawParcelIds, String title) {
        require(rawParcelIds != null && !rawParcelIds.isEmpty(), "请至少选择 1 件在库包裹打印货架贴纸");
        List<Long> uniqueIds = new ArrayList<>();
        Set<Long> seen = new HashSet<>();
        for (Long id : rawParcelIds) {
            if (id != null && id > 0 && seen.add(id)) uniqueIds.add(id);
        }
        require(!uniqueIds.isEmpty() && uniqueIds.size() <= MAX_BATCH_RECEIVE,
                "单次最多打印 " + MAX_BATCH_RECEIVE + " 张货架二维码贴纸");
        return as(actor, false, c -> {
            List<Parcel> targets = new ArrayList<>(uniqueIds.size());
            for (long pid : uniqueIds) {
                Parcel p = first(c, "SELECT * FROM parcels WHERE id=?", StationMappers::readParcel, pid);
                require(p != null && p.waiting(), "包裹编号 " + pid + " 已出库或不存在，仅支持为在库件打印货架贴纸");
                targets.add(p);
            }
            Map<String, String> stuNames = new HashMap<>();
            for (User u : list(c, "SELECT id,name,role,phone,email,active FROM users WHERE role='STUDENT'", StationMappers::readUser)) {
                stuNames.put(u.id(), u.name());
            }
            Map<String, String> kindNames = new HashMap<>();
            for (Kind k : list(c, "SELECT * FROM kinds", StationMappers::readKind)) {
                kindNames.put(k.id(), k.name());
            }
            return QrCode.buildShelfLabelSheetHtml(targets, stuNames, kindNames, title);
        }, "ADMIN", "STAFF");
    }

    private String nextBatchCode(Set<String> usedCodes) {
        for (int trial = 0; trial < 64; trial++) {
            String code = Integer.toString(100000 + random.nextInt(900000));
            if (usedCodes.add(code)) return code;
        }
        throw new IllegalStateException("暂时无法生成唯一取件码，请稍后重试");
    }

    // ==================== 校内公开代取广场、并发抢单与代取信用分 ====================

    /** 收件学生将在库本人包裹发布到校内公开代取广场（隐私最小化：抢单前仅展示片区与酬劳，不暴露学号、运单号、门牌与取件码）。 */
    public PoolOrder publishPoolOrder(User actor, long parcelId, String rawDormArea,
                                      String rawDeliveryMode, String rawTargetLocation,
                                      String rawOwnerNote, String rawRewardNote, boolean sharePhone) {
        String dormArea = text(rawDormArea, "宿舍片区", 60);
        String deliveryMode = normalizeDeliveryMode(rawDeliveryMode);
        String targetLocation = text(rawTargetLocation, "抢单后可见的详细放置地点", 120);
        String ownerNote = optionalText(rawOwnerNote, "包裹特征/交付备注", 200);
        String rewardNote = optionalText(rawRewardNote, "顺路酬谢说明", 80);
        if (rewardNote.isEmpty()) rewardNote = "顺路互助 · 感谢帮忙";
        final String finalReward = rewardNote;

        return as(actor, true, c -> {
            Parcel parcel = first(c, "SELECT * FROM parcels WHERE id=? AND student_id=?",
                    StationMappers::readParcel, parcelId, actor.id());
            require(parcel != null, "只能将本人收件的在库包裹发布到公开代取广场");
            require(parcel.waiting(), "该包裹已出库或已退回，无法发布代取单");
            require(parcel.delegateId() == null && !exists(c, "SELECT 1 FROM delegations WHERE live_parcel_id=?", parcelId),
                    "该包裹已有定向代取委托，请先撤销后再发布至公开广场");
            require(!exists(c, "SELECT 1 FROM delegation_pool WHERE live_parcel_id=?", parcelId),
                    "该包裹已在公开代取广场挂单中，请勿重复发布");
            ParcelCase openCase = findOpenCase(c, parcelId);
            require(openCase == null, "该包裹当前存在破损挂起或拒收申请，暂不能发布公开代取");

            Slot slot = first(c, "SELECT * FROM slots WHERE id=?", StationMappers::readSlot, parcel.slotId());
            String zoneHint = slot == null ? "" : slot.zone();
            LocalDateTime ts = now();
            update(c, """
                INSERT INTO delegation_pool(parcel_id,owner_id,zone_hint,dorm_area,delivery_mode,
                    target_location,owner_note,reward_note,share_phone,status,created_at,live_parcel_id)
                VALUES(?,?,?,?,?,?,?,?,?,'OPEN',?,?)
                """, parcelId, actor.id(), zoneHint, dormArea, deliveryMode, targetLocation,
                    ownerNote, finalReward, sharePhone, Timestamp.valueOf(ts), parcelId);
            notifyStudent(c, actor.id(), "包裹 " + parcel.tracking() + " 已发布至校内公开代取广场（"
                    + dormArea + " · " + finalReward + "），抢单前已自动隐藏您的学号、门牌与取件码。");
            log(c, actor, "发布公开代取", parcel.tracking() + " · " + dormArea + " · " + finalReward);
            Map<String, int[]> stats = loadCreditStatsMap(c);
            return first(c, """
                SELECT dp.*, p.tracking, p.kind_id, k.name AS kind_name, u.name AS owner_name
                FROM delegation_pool dp
                JOIN parcels p ON p.id = dp.parcel_id
                JOIN kinds k ON k.id = p.kind_id
                JOIN users u ON u.id = dp.owner_id
                WHERE dp.live_parcel_id=?
                """, r -> readPoolOrderFor(r, actor, stats), parcelId);
        }, "STUDENT");
    }

    /** 撤回尚未被抢走的公开代取广场挂单（发单本人或站方均可撤回）。 */
    public void cancelPoolOrder(User actor, long poolOrderId) {
        as(actor, true, c -> {
            Object[] row = first(c, """
                SELECT dp.id, dp.parcel_id, dp.owner_id, dp.status, p.tracking
                FROM delegation_pool dp JOIN parcels p ON p.id = dp.parcel_id
                WHERE dp.id=?
                """, r -> new Object[]{r.getLong(1), r.getLong(2), r.getString(3), r.getString(4), r.getString(5)},
                    poolOrderId);
            require(row != null, "未找到对应的公开代取挂单");
            String ownerId = (String) row[2];
            String st = (String) row[3];
            String tracking = (String) row[4];
            if (actor.isStudent()) {
                require(actor.id().equals(ownerId), "只能撤回本人发布的公开代取挂单");
            }
            require("OPEN".equals(st), "该公开代取单已被抢走或已关闭，无法撤回");
            LocalDateTime ts = now();
            int changed = update(c, "UPDATE delegation_pool SET status='CANCELLED', closed_at=?, live_parcel_id=NULL WHERE id=? AND status='OPEN'",
                    Timestamp.valueOf(ts), poolOrderId);
            require(changed == 1, "挂单状态已变化，请刷新");
            notifyStudent(c, ownerId, "包裹 " + tracking + " 的公开代取挂单已撤回。");
            log(c, actor, "撤回公开代取", tracking + " · 挂单 #" + poolOrderId);
            return null;
        }, "ADMIN", "STAFF", "STUDENT");
    }

    /**
     * 校内同学在公开代取广场并发抢单：
     * - 校验抢单人代取信用分 >= 60 分；
     * - 在 station_lock 行锁下以条件更新保证并发抢单仅 1 人胜出；
     * - 抢单成功立即生成 ACCEPTED 代取单并仅向胜出者解锁 6 位取件码与详细宿舍门牌，无缝衔接后续代取出库、拍照留证与签收闭环。
     */
    public Delegation claimPoolOrder(User actor, long poolOrderId, String rawReplyNote) {
        String replyNote = optionalText(rawReplyNote, "抢单留言", 160);
        return as(actor, true, c -> {
            int myScore = currentCreditScore(c, actor.id());
            require(myScore >= MIN_CLAIM_CREDIT_SCORE,
                    "您的当前代取信用分为 " + myScore + " 分（低于 " + MIN_CLAIM_CREDIT_SCORE
                    + " 分门槛），暂限制在公开代取广场抢单");

            Object[] row = first(c, """
                SELECT dp.id, dp.parcel_id, dp.owner_id, dp.delivery_mode, dp.target_location,
                       dp.owner_note, dp.reward_note, dp.share_phone, dp.status, dp.dorm_area
                FROM delegation_pool dp
                WHERE dp.id=?
                """, r -> new Object[]{
                        r.getLong(1), r.getLong(2), r.getString(3), r.getString(4), r.getString(5),
                        r.getString(6), r.getString(7), r.getBoolean(8), r.getString(9), r.getString(10)
                }, poolOrderId);
            require(row != null && "OPEN".equals(row[8]), "手慢了！该公开代取单已被其他同学抢走或已撤回");
            long parcelId = (Long) row[1];
            String ownerId = (String) row[2];
            String deliveryMode = (String) row[3];
            String targetLocation = (String) row[4];
            String ownerNote = (String) row[5];
            String rewardNote = (String) row[6];
            boolean sharePhone = (Boolean) row[7];
            String dormArea = (String) row[9];

            require(!actor.id().equals(ownerId), "不能抢取自己发布的公开代取单");
            Parcel parcel = first(c, "SELECT * FROM parcels WHERE id=?", StationMappers::readParcel, parcelId);
            require(parcel != null && parcel.waiting() && parcel.delegateId() == null,
                    "该包裹状态已变化（已领走或已改派），无法抢单");
            ParcelCase openCase = findOpenCase(c, parcelId);
            require(openCase == null, "该包裹当前存在异常挂起或拒收申请，已自动下架");
            require(!exists(c, "SELECT 1 FROM delegations WHERE live_parcel_id=?", parcelId),
                    "手慢了！该包裹已被其他同学接单");

            LocalDateTime ts = now();
            int claimed = update(c, """
                UPDATE delegation_pool
                SET status='CLAIMED', claimed_by=?, claimed_at=?, closed_at=?, live_parcel_id=NULL
                WHERE id=? AND status='OPEN' AND live_parcel_id=?
                """, actor.id(), Timestamp.valueOf(ts), Timestamp.valueOf(ts), poolOrderId, parcelId);
            require(claimed == 1, "手慢了！该公开代取单已被其他同学抢走");

            int pUpdated = update(c, "UPDATE parcels SET delegate_id=? WHERE id=? AND picked IS NULL AND delegate_id IS NULL",
                    actor.id(), parcelId);
            require(pUpdated == 1, "包裹状态已变化，抢单已回滚");

            String finalReply = replyNote.isEmpty() ? "已在公开代取广场顺路抢单，马上前往驿站代取" : replyNote;
            update(c, """
                INSERT INTO delegations(parcel_id,owner_id,delegate_id,status,delivery_mode,
                    target_location,owner_note,fee_note,share_phone,delegate_reply,created_at,accepted_at,live_parcel_id)
                VALUES(?,?,?,'ACCEPTED',?,?,?,?,?,?,?,?,?)
                """, parcelId, ownerId, actor.id(), deliveryMode, targetLocation, ownerNote,
                    rewardNote, sharePhone, finalReply, Timestamp.valueOf(ts), Timestamp.valueOf(ts), parcelId);

            notifyStudent(c, actor.id(), "抢单成功！您已承接公开代取包裹 " + parcel.tracking()
                    + "，货位 " + parcel.slotId() + "，有效取件码 " + parcel.code()
                    + "，详细送达地点已解锁：【" + targetLocation + "】。请凭本人学生证领取并拍照留证。");
            notifyStudent(c, ownerId, "同学 " + actor.id() + "（" + actor.name() + " · 信用分 " + myScore
                    + "）已抢单承接您的包裹 " + parcel.tracking() + "（" + dormArea + "），留言：" + finalReply);
            log(c, actor, "广场抢单代取", parcel.tracking() + " · 挂单 #" + poolOrderId
                    + " · " + dormArea + " · 抢单人信用 " + myScore);
            return findActiveDelegation(c, parcelId, actor);
        }, "STUDENT");
    }

    /** 管理员专属：手工调整学生代取信用分（如申诉核实修复或表扬加分，范围 -50..+50，写入不可篡改流水）。 */
    public CreditSummary adjustStudentCredit(User actor, String rawStudentId, int delta, String rawReason) {
        String sid = identifier(rawStudentId, "学生学号", 32);
        require(delta != 0 && delta >= -50 && delta <= 50, "单次信用分调整范围应为 -50 至 +50 且不能为 0");
        String reason = text(rawReason, "信用调整原因", 140);
        require(reason.length() >= 4, "请至少填写 4 个字的信用调整原因");
        return as(actor, true, c -> {
            User stu = findUser(c, sid);
            require(stu != null && stu.isStudent(), "未找到对应学生账号");
            LocalDateTime ts = now();
            int after = recordCreditDelta(c, stu.id(), delta, "管理员调整：" + reason, "", ts);
            String sign = delta > 0 ? "+" + delta : Integer.toString(delta);
            notifyStudent(c, stu.id(), "【信用分变更通知】管理员已将您的代取信用分调整 " + sign
                    + "（当前 " + after + " 分），原因：" + reason);
            log(c, actor, "调整代取信用", stu.id() + "（" + stu.name() + "） " + sign + " → " + after + " 分 · " + reason);
            Map<String, int[]> stats = loadCreditStatsMap(c);
            return buildCreditSummary(stu.id(), stu.name(), stats.get(stu.id()));
        }, "ADMIN");
    }

    private static int currentCreditScore(Connection c, String studentId) throws SQLException {
        Integer sum = first(c, "SELECT COALESCE(SUM(delta), 0) FROM credit_ledger WHERE student_id=?",
                r -> r.getInt(1), studentId);
        int raw = BASE_CREDIT_SCORE + (sum == null ? 0 : sum);
        return Math.max(0, Math.min(MAX_CREDIT_SCORE, raw));
    }

    private static int recordCreditDelta(Connection c, String studentId, int delta,
                                         String reason, String tracking, LocalDateTime ts) throws SQLException {
        int before = currentCreditScore(c, studentId);
        int after = Math.max(0, Math.min(MAX_CREDIT_SCORE, before + delta));
        int applied = after - before;
        update(c, """
            INSERT INTO credit_ledger(student_id,delta,score_after,reason,ref_tracking,created_at)
            VALUES(?,?,?,?,?,?)
            """, studentId, applied, after, safeClip(reason, 160), safeClip(tracking, 40), Timestamp.valueOf(ts));
        return after;
    }

    private static Map<String, int[]> loadCreditStatsMap(Connection c) throws SQLException {
        Map<String, int[]> map = new HashMap<>();
        for (Object[] row : list(c, """
                SELECT student_id,
                       COALESCE(SUM(delta), 0) AS sum_delta,
                       SUM(CASE WHEN delta > 0 AND ref_tracking <> '' THEN 1 ELSE 0 END) AS ok_cnt,
                       SUM(CASE WHEN delta = -2 THEN 1 ELSE 0 END) AS cancel_cnt,
                       SUM(CASE WHEN delta <= -5 THEN 1 ELSE 0 END) AS pen_cnt
                FROM credit_ledger
                GROUP BY student_id
                """, r -> new Object[]{r.getString(1), r.getInt(2), r.getInt(3), r.getInt(4), r.getInt(5)})) {
            map.put((String) row[0], new int[]{(Integer) row[1], (Integer) row[2], (Integer) row[3], (Integer) row[4]});
        }
        return map;
    }

    private static CreditSummary buildCreditSummary(String studentId, String studentName, int[] stats) {
        int sumDelta = stats == null ? 0 : stats[0];
        int completed = stats == null ? 0 : stats[1];
        int cancelled = stats == null ? 0 : stats[2];
        int penalties = stats == null ? 0 : stats[3];
        int score = Math.max(0, Math.min(MAX_CREDIT_SCORE, BASE_CREDIT_SCORE + sumDelta));
        String tier = score >= 110 ? "金牌代取"
                : score >= 80 ? "信用良好"
                : score >= MIN_CLAIM_CREDIT_SCORE ? "信用一般"
                : "受限（禁广场抢单）";
        return new CreditSummary(studentId, studentName, score, completed, cancelled, penalties,
                tier, score >= MIN_CLAIM_CREDIT_SCORE);
    }

    // ==================== 校园钱包充值、支付宝官方沙箱直连与学生在线寄件（v6） ====================

    /** 管理员专属：更新支付宝官方沙箱配置（密钥仅保存在内存或本机私有文件，严禁入库或暴露私钥）。 */
    public void updateAlipayConfig(User actor, AlipayConfig next, boolean persistLocal) {
        require(next != null, "请填写支付宝沙箱配置");
        AlipayConfig merged = new AlipayConfig(
                next.gatewayUrl(),
                next.appId(),
                next.appPrivateKey().isEmpty() ? this.alipayConfig.appPrivateKey() : next.appPrivateKey(),
                next.alipayPublicKey().isEmpty() ? this.alipayConfig.alipayPublicKey() : next.alipayPublicKey(),
                next.notifyUrl(),
                next.sandbox());
        as(actor, true, c -> {
            this.alipayConfig = merged;
            if (persistLocal) {
                try {
                    AlipayConfig.saveLocal(merged);
                } catch (IOException e) {
                    throw new IllegalStateException("写入本机私有支付宝配置失败：" + e.getMessage(), e);
                }
            }
            log(c, actor, "更新支付宝配置", merged.maskedSummary());
            return null;
        }, "ADMIN");
    }

    /** 管理员专属：柜台收款直接为学生校园钱包充值（财务内控隔离，禁止站员直接操作余额入账）。 */
    public WalletRecord counterTopUp(User actor, String rawStudentId, int amountCents, String rawChannel, String rawNote) {
        String sid = identifier(rawStudentId, "学生学号", 32);
        require(amountCents >= 100 && amountCents <= 200_000, "单次充值金额须在 ¥1.00 至 ¥2000.00 之间");
        String channel = normalizeTopUpChannel(rawChannel);
        String note = optionalText(rawNote, "充值备注", 160);
        if (note.isEmpty()) note = Models.channelLabel(channel) + "柜台入账";
        final String finalNote = note;
        return as(actor, true, c -> {
            User stu = activeStudent(c, sid);
            LocalDateTime ts = now();
            String tradeNo = nextTradeNo("PAY");
            update(c, """
                INSERT INTO payment_orders(out_trade_no,student_id,biz_type,amount_cents,channel,status,subject,note,created_by,confirmed_by,created_at,paid_at)
                VALUES(?,?,'RECHARGE',?,?,'PAID',?,?,?,?,?,?)
                """, tradeNo, stu.id(), amountCents, channel,
                    "校园余额柜台充值 ¥" + yuan(amountCents), finalNote, actor.id(), actor.id(),
                    Timestamp.valueOf(ts), Timestamp.valueOf(ts));
            WalletRecord wr = creditWallet(c, stu.id(), amountCents, "RECHARGE", channel, tradeNo, actor.id(), finalNote, ts);
            notifyStudent(c, stu.id(), "您的校园驿站钱包已通过【" + Models.channelLabel(channel)
                    + "】充值 ¥" + yuan(amountCents) + "，当前可用余额 ¥" + yuan((int) wr.balanceAfter()) + "。");
            log(c, actor, "柜台余额充值", stu.id() + "（" + stu.name() + "） +" + yuan(amountCents)
                    + " 元 · " + Models.channelLabel(channel) + " · 余额 " + yuan((int) wr.balanceAfter()) + " 元");
            return wr;
        }, "ADMIN");
    }

    /**
     * 学生发起在线余额充值单：
     * - ALIPAY_COUNTER / WECHAT_COUNTER：走「个人收款码 + 精确到分唯一金额微调 + 5 分钟倒计时 + 自动回调/站长手机一键放行」；
     * - ALIPAY_SANDBOX：若配置了沙箱密钥则调用真实 alipay.trade.precreate，否则降级柜台凭证码；
     * - 支持最低 ¥0.01（1 分钱体验测试）至 ¥2000.00。
     */
    public PaymentOrder createRechargeOrder(User actor, int amountCents, String rawChannel, String rawNote) {
        verifySessionAndRole(actor, "STUDENT");
        require(amountCents >= 1 && amountCents <= 200_000, "单次充值金额须在 ¥0.01 至 ¥2000.00 之间");
        String channel = normalizeOnlineOrCounterChannel(rawChannel);
        String note = optionalText(rawNote, "充值备注", 160);
        String outTradeNo = nextTradeNo("PAY");
        String subject = "校园快递驿站余额充值 ¥" + yuan(amountCents);
        boolean isPersonal = "ALIPAY_COUNTER".equals(channel) || "WECHAT_COUNTER".equals(channel);

        String qrCode = "ZZUPAY|V1|" + outTradeNo + "|" + amountCents;
        String finalNote = note;
        AlipayConfig cfg = this.alipayConfig;
        if ("ALIPAY_SANDBOX".equals(channel) && cfg.isConfigured()) {
            try {
                PaymentGateway.PrecreateResult pr = paymentGateway.precreate(cfg, outTradeNo, amountCents, subject);
                if (pr.liveGateway() && !pr.qrCode().isEmpty()) {
                    qrCode = pr.qrCode();
                    finalNote = finalNote.isEmpty() ? pr.message() : finalNote;
                }
            } catch (IOException e) {
                throw new IllegalStateException(e.getMessage(), e);
            }
        } else if ("ALIPAY_SANDBOX".equals(channel)) {
            finalNote = finalNote.isEmpty()
                    ? "当前未配置支付宝沙箱密钥，已自动降级为柜台收款审核模式（出示二维码由站员核验入账）"
                    : finalNote;
        }

        final String initialQr = qrCode;
        final String initialNote = finalNote;
        PaymentOrder created = as(actor, true, c -> {
            LocalDateTime ts = now();
            expireStalePersonalOrdersInTx(c, ts);
            int payableCents = amountCents;
            LocalDateTime expiresAt = null;
            String livePayableKey = null;
            String savedQr = initialQr;
            String savedNote = initialNote;
            if (isPersonal) {
                PersonalPayConfig ppc = this.personalPayConfig;
                payableCents = allocateUniquePayableCents(c, channel, amountCents);
                expiresAt = ts.plusMinutes(ppc.expireMinutes());
                livePayableKey = channel + ":" + payableCents;
                savedQr = "ZZUPAY|V2|" + outTradeNo + "|" + channel + "|" + payableCents;
                if (savedNote.isEmpty()) {
                    savedNote = payableCents != amountCents
                            ? ("为自动核验您的转账，系统已为您锁定唯一应付金额 ¥" + yuan(payableCents) + "（到账 ¥" + yuan(amountCents) + "）")
                            : ("请使用" + Models.channelLabel(channel) + "精确支付 ¥" + yuan(payableCents) + "，系统将自动核验秒到账");
                }
            }
            update(c, """
                INSERT INTO payment_orders(out_trade_no,student_id,biz_type,amount_cents,payable_cents,channel,status,qr_code,subject,note,created_by,created_at,expires_at,live_payable_key)
                VALUES(?,?,'RECHARGE',?,?,?,'PENDING',?,?,?,?,?,?,?)
                """, outTradeNo, actor.id(), amountCents, payableCents, channel, savedQr, subject, savedNote,
                    actor.id(), Timestamp.valueOf(ts), expiresAt == null ? null : Timestamp.valueOf(expiresAt), livePayableKey);
            log(c, actor, "发起余额充值", outTradeNo + " · 充 ¥" + yuan(amountCents)
                    + (payableCents != amountCents ? "（实付 ¥" + yuan(payableCents) + "）" : "")
                    + " · " + Models.channelLabel(channel));
            return findPaymentByTradeNo(c, outTradeNo);
        }, "STUDENT");

        if (isPersonal && this.personalPayConfig.autoEmailOnOrder() && created != null && this.mailConfig.isConfigured()) {
            PaymentOrder createdCopy = created;
            String stuName = actor.name();
            try {
                asyncNotifyExecutor.execute(() -> {
                    try {
                        dispatchOwnerQuickApproveEmailBestEffort(createdCopy, stuName);
                    } catch (RuntimeException ignored) {}
                });
            } catch (RejectedExecutionException ignored) {}
        }
        return created;
    }

    /** 管理员专属：核验收款后确认待支付订单（充值单入账余额 / 寄件单转已支付并签发出站单号），严格幂等防重复入账。 */
    public PaymentOrder confirmPaymentOrder(User actor, String rawOutTradeNo, String rawChannel, String rawNote) {
        String tradeNo = identifier(rawOutTradeNo, "支付单号", 64).toUpperCase(Locale.ROOT);
        String channel = (rawChannel == null || rawChannel.isBlank()) ? "" : normalizeTopUpChannel(rawChannel);
        String note = optionalText(rawNote, "收款备注", 160);
        return as(actor, true, c -> {
            PaymentOrder po = findPaymentByTradeNo(c, tradeNo);
            require(po != null, "未找到对应的支付单");
            require(po.isPending(), "该支付单状态为【" + po.statusLabel() + "】，请勿重复入账");
            String finalChannel = channel.isEmpty() ? po.channel() : channel;
            return settlePendingPaymentInTx(c, po, finalChannel, "", actor.id(),
                    note.isEmpty() ? ("站长核验确认（" + Models.channelLabel(finalChannel) + "）") : note);
        }, "ADMIN");
    }

    /** 取消尚未支付的待处理支付单（仅限管理员或下单学生本人）。 */
    public void cancelPaymentOrder(User actor, String rawOutTradeNo) {
        String tradeNo = identifier(rawOutTradeNo, "支付单号", 64).toUpperCase(Locale.ROOT);
        as(actor, true, c -> {
            PaymentOrder po = findPaymentByTradeNo(c, tradeNo);
            require(po != null, "未找到对应的支付单");
            if (actor.isStudent()) require(actor.id().equals(po.studentId()), "只能取消本人的支付单");
            require(po.isPending(), "仅待支付订单可取消");
            int changed = update(c, "UPDATE payment_orders SET status='CANCELLED', live_payable_key=NULL WHERE out_trade_no=? AND status='PENDING'", tradeNo);
            require(changed == 1, "支付单状态已变化，请刷新");
            log(c, actor, "取消支付单", tradeNo + " · ¥" + yuan(po.amountCents()));
            return null;
        }, "ADMIN", "STUDENT");
    }

    /** 主动向支付宝官方沙箱查单（仅限管理员或下单学生本人，网络请求严格在写锁外执行），已付款则自动幂等入账。 */
    public PaymentOrder pollAlipayOrder(User actor, String rawOutTradeNo) {
        String tradeNo = identifier(rawOutTradeNo, "支付单号", 64).toUpperCase(Locale.ROOT);
        PaymentOrder pre = as(actor, false, c -> {
            PaymentOrder po = findPaymentByTradeNo(c, tradeNo);
            require(po != null, "未找到对应的支付单");
            if (actor.isStudent()) require(actor.id().equals(po.studentId()), "只能查询本人的支付单");
            return po;
        }, "ADMIN", "STUDENT");
        if (pre.isPaid()) return pre;
        require(pre.isPending(), "该支付单已取消或已退款，无需查单");
        AlipayConfig cfg = this.alipayConfig;
        require(cfg.isConfigured(), "当前尚未配置支付宝官方沙箱密钥；请由管理员配置沙箱参数，或由管理员核验确认入账");

        PaymentGateway.QueryResult qr;
        try {
            qr = paymentGateway.query(cfg, tradeNo);
        } catch (IOException e) {
            throw new IllegalStateException("查询支付宝沙箱订单失败：" + e.getMessage(), e);
        }
        if (!qr.isPaid()) {
            throw new IllegalArgumentException(qr.message() + "（尚未付款，请先用沙箱版支付宝完成扫码支付）");
        }
        if (qr.totalCents() > 0) {
            require(qr.totalCents() == pre.amountCents(), "支付宝实付金额与本系统订单金额不一致，已拦截入账");
        }
        return as(actor, true, c -> {
            PaymentOrder cur = findPaymentByTradeNo(c, tradeNo);
            require(cur != null, "支付单不存在");
            if (cur.isPaid()) return cur; // 幂等防重复入账
            require(cur.isPending(), "支付单状态已变更");
            return settlePendingPaymentInTx(c, cur, "ALIPAY_SANDBOX", qr.gatewayTradeNo(),
                    actor.id(), "支付宝沙箱主动查单确认入账");
        }, "ADMIN", "STUDENT");
    }

    /**
     * 支付宝官方异步回调验签与幂等入账入口（POST /api/pay/alipay/notify）：
     * 严格核验 RSA2 签名、app_id、trade_status 及 total_amount 精确一致，重复通知幂等返回不重复加钱。
     */
    public String handleAlipayNotify(Map<String, String> params) {
        AlipayConfig cfg = this.alipayConfig;
        require(cfg.isConfigured(), "支付宝沙箱通道未配置");
        require(paymentGateway.verifyCallbackSignature(cfg, params), "RSA2 回调签名校验失败");
        String appId = trim(params.get("app_id"));
        require(cfg.appId().equals(appId), "回调 app_id 不匹配");
        String tradeStatus = trim(params.get("trade_status"));
        if (!"TRADE_SUCCESS".equals(tradeStatus) && !"TRADE_FINISHED".equals(tradeStatus)) {
            return "ignored";
        }
        String outTradeNo = identifier(params.get("out_trade_no"), "商户订单号", 64).toUpperCase(Locale.ROOT);
        String gatewayTradeNo = optionalText(params.get("trade_no"), "支付宝交易号", 80);
        int notifyCents = AlipaySandboxGateway.parseYuanToCents(params.get("total_amount"));
        require(notifyCents > 0, "回调金额无效");

        return transaction(true, c -> {
            PaymentOrder po = findPaymentByTradeNo(c, outTradeNo);
            require(po != null, "未找到商户订单：" + outTradeNo);
            require(po.amountCents() == notifyCents, "回调实付金额与系统订单不一致");
            if (po.isPaid()) return "success"; // 幂等：重复回调直接返回 success，绝不重复入账
            require(po.isPending(), "订单状态不允许回调入账");
            settlePendingPaymentInTx(c, po, "ALIPAY_SANDBOX", gatewayTradeNo,
                    "admin", "支付宝官方沙箱 RSA2 异步回调验签入账");
            return "success";
        });
    }

    // ==================== 个人收款码自动核验与 iPhone 快捷指令 / 邮件一键放行（v8） ====================

    /** 管理员更新个人收款码自动核验配置（回调密钥、通知邮箱、公网回调基址与有效期）。 */
    public PersonalPayConfig updatePersonalPayConfig(User actor, PersonalPayConfig incoming, boolean persistLocal) {
        Objects.requireNonNull(incoming, "个人收款码配置不能为空");
        return as(actor, true, c -> {
            PersonalPayConfig merged = incoming.withSecretPreserved(this.personalPayConfig);
            if (!merged.ownerEmail().isEmpty()) {
                require(merged.ownerEmail().matches("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$"), "站长通知邮箱格式不正确");
            }
            this.personalPayConfig = merged;
            if (persistLocal) {
                try {
                    PersonalPayConfig.saveLocal(merged);
                } catch (IOException e) {
                    throw new IllegalStateException("写入本机私有个人收款码配置失败：" + e.getMessage(), e);
                }
            }
            log(c, actor, "更新个人收款配置", "有效期 " + merged.expireMinutes() + " 分钟 · 回调密钥 " + merged.maskedToken());
            return merged;
        }, "ADMIN");
    }

    /** 管理员轮换个人收款码回调密钥（旧密钥与旧放行链接立即失效）。 */
    public PersonalPayConfig rotatePersonalPayToken(User actor, boolean persistLocal) {
        return as(actor, true, c -> {
            PersonalPayConfig cur = this.personalPayConfig;
            PersonalPayConfig next = new PersonalPayConfig(PersonalPayConfig.generateToken(),
                    cur.ownerEmail(), cur.publicBaseUrl(), cur.expireMinutes(), cur.autoEmailOnOrder());
            this.personalPayConfig = next;
            if (persistLocal) {
                try {
                    PersonalPayConfig.saveLocal(next);
                } catch (IOException e) {
                    throw new IllegalStateException("写入本机私有个人收款码配置失败：" + e.getMessage(), e);
                }
            }
            log(c, actor, "轮换个人收款密钥", "新密钥摘要 " + next.maskedToken());
            return next;
        }, "ADMIN");
    }

    /** 管理员上传个人支付宝或个人微信真实收款码图片（魔数防伪 + ≤1MB + SHA-256 持久化）。 */
    public StationQrAsset uploadPersonalQrAsset(User actor, String rawChannel, byte[] photoBytes) {
        String channel = normalizePersonalQrChannel(rawChannel);
        require(photoBytes != null && photoBytes.length > 0, "请先选择有效的收款码图片文件");
        require(photoBytes.length <= 1_048_576, "收款码图片不能超过 1 MB，请压缩后重新上传");
        String mime = detectImageMime(photoBytes);
        require(mime != null, "仅支持 PNG / JPG / WebP 真实图片文件（已拦截伪造扩展名）");
        String sha = sha256Hex(photoBytes);
        byte[] cleanData = photoBytes.clone();
        return as(actor, true, c -> {
            LocalDateTime ts = now();
            update(c, "DELETE FROM station_qr_assets WHERE channel=?", channel);
            update(c, """
                INSERT INTO station_qr_assets(channel,mime,size_bytes,sha256,data,updated_by,updated_at)
                VALUES(?,?,?,?,?,?,?)
                """, channel, mime, cleanData.length, sha, cleanData, actor.id(), Timestamp.valueOf(ts));
            log(c, actor, "上传个人收款码", Models.channelLabel(channel) + " · " + mime + " · " + (cleanData.length / 1024) + " KB");
            return new StationQrAsset(channel, mime, cleanData.length, sha, cleanData, actor.id(), ts);
        }, "ADMIN");
    }

    /** 管理员清除已上传的个人收款码图片。 */
    public void deletePersonalQrAsset(User actor, String rawChannel) {
        String channel = normalizePersonalQrChannel(rawChannel);
        as(actor, true, c -> {
            update(c, "DELETE FROM station_qr_assets WHERE channel=?", channel);
            log(c, actor, "清除个人收款码", Models.channelLabel(channel));
            return null;
        }, "ADMIN");
    }

    /** 读取指定渠道已上传的个人收款码原图（供学生充值收银台与管理员预览展示）。 */
    public StationQrAsset loadPersonalQrAsset(String rawChannel) {
        String channel = normalizePersonalQrChannel(rawChannel);
        return transaction(false, c -> first(c, """
            SELECT channel,mime,size_bytes,sha256,data,updated_by,updated_at
            FROM station_qr_assets WHERE channel=?
            """, r -> new StationQrAsset(
                r.getString("channel"), r.getString("mime"), r.getInt("size_bytes"), r.getString("sha256"),
                r.getBytes("data"), r.getString("updated_by"), time(r, "updated_at")), channel));
    }

    /** 读取全部个人收款码元信息（不含二进制数据，供页面状态展示与快速切换）。 */
    public Map<String, StationQrAsset> listPersonalQrMeta() {
        return transaction(false, c -> {
            List<StationQrAsset> rows = list(c, """
                SELECT channel,mime,size_bytes,sha256,updated_by,updated_at
                FROM station_qr_assets
                """, r -> new StationQrAsset(
                    r.getString("channel"), r.getString("mime"), r.getInt("size_bytes"), r.getString("sha256"),
                    new byte[0], r.getString("updated_by"), time(r, "updated_at")));
            Map<String, StationQrAsset> map = new LinkedHashMap<>();
            for (StationQrAsset a : rows) map.put(a.channel(), a);
            return map;
        });
    }

    /** 轻量级支付状态查询（仅限管理员或下单学生本人，供学生收银台每 2 秒自动轮询；若个人收款单已过 5 分钟有效期自动释放金额槽位）。 */
    public PaymentStatusView getPaymentStatus(User actor, String rawOutTradeNo) {
        String tradeNo = identifier(rawOutTradeNo, "支付单号", 64).toUpperCase(Locale.ROOT);
        PaymentOrder pre = as(actor, false, c -> {
            PaymentOrder po = findPaymentByTradeNo(c, tradeNo);
            require(po != null, "未找到对应的支付单");
            if (actor.isStudent()) require(actor.id().equals(po.studentId()), "只能查询本人的支付单");
            return po;
        }, "ADMIN", "STUDENT");

        LocalDateTime nowTs = now();
        if (pre.isPending() && pre.isExpired(nowTs)) {
            pre = as(actor, true, c -> {
                expireStalePersonalOrdersInTx(c, now());
                return findPaymentByTradeNo(c, tradeNo);
            }, "ADMIN", "STUDENT");
        }
        final PaymentOrder cur = pre;
        long bal = as(actor, false, c -> {
            Long w = first(c, "SELECT wallet_cents FROM users WHERE id=?", r -> r.getLong(1), cur.studentId());
            return w == null ? 0L : w;
        }, "ADMIN", "STUDENT");
        long rem = 0L;
        if (cur.isPending() && cur.expiresAt() != null) {
            rem = Math.max(0L, Duration.between(now(), cur.expiresAt()).getSeconds());
        }
        boolean expired = !cur.isPaid() && cur.expiresAt() != null && (rem <= 0L || "CANCELLED".equals(cur.status()));
        return new PaymentStatusView(cur, bal, rem, expired);
    }

    /**
     * 个人收款码自动回调入账入口（支持 iPhone 快捷指令 / Android SmsForwarder 自动监听收款通知）：
     * - 校验 X-Callback-Token / JSON token 或 X-Signature HMAC-SHA256 常量时间验签；
     * - 支持结构化 channel/amount 或原始中文收款文本（如「支付宝收款到账0.01元」「微信支付收款19.99元」）；
     * - 在 station_lock 排他事务内通过 live_payable_key 精确命中唯一待付单并幂等入账。
     */
    public PaymentOrder handlePersonalPayCallback(String providedToken, String providedHmac, String rawBody,
                                                  String rawChannel, String rawAmount, Integer rawCents,
                                                  String rawText, String rawGatewayTradeNo) {
        PersonalPayConfig cfg = this.personalPayConfig;
        require(cfg.verifyWebhookAuth(providedToken, rawBody, providedHmac), "个人收款回调鉴权失败（Token 或 HMAC 签名无效）");
        PersonalPayConfig.ParsedPaymentNotice parsed = PersonalPayConfig.parseNotification(rawChannel, rawAmount, rawCents, rawText);
        String gwNo = optionalText(rawGatewayTradeNo, "外部收款流水号", 80);
        if (gwNo.isEmpty()) gwNo = "AUTO-CB-" + nextTradeNo("").substring(0, Math.min(14, nextTradeNo("").length()));
        final String finalGwNo = gwNo;

        return transaction(true, c -> {
            LocalDateTime ts = now();
            expireStalePersonalOrdersInTx(c, ts);
            PaymentOrder matched;
            if (!parsed.channel().isEmpty()) {
                String key = parsed.channel() + ":" + parsed.cents();
                matched = first(c, "SELECT * FROM payment_orders WHERE live_payable_key=? AND status='PENDING'",
                        StationMappers::readPaymentOrder, key);
                require(matched != null, "未找到 " + Models.channelLabel(parsed.channel())
                        + " 精确应付金额为 ¥" + yuan(parsed.cents()) + " 的有效待支付单（可能已过期或金额不符）");
            } else {
                List<PaymentOrder> candidates = list(c, """
                    SELECT * FROM payment_orders
                    WHERE status='PENDING' AND live_payable_key IS NOT NULL AND payable_cents=?
                    ORDER BY created_at DESC
                    """, StationMappers::readPaymentOrder, parsed.cents());
                require(!candidates.isEmpty(), "未找到精确应付金额为 ¥" + yuan(parsed.cents()) + " 的有效待支付单");
                require(candidates.size() == 1, "同时存在多渠道同金额待支付单，请在回调中注明支付宝或微信");
                matched = candidates.get(0);
            }
            String settleChannel = parsed.channel().isEmpty() ? matched.channel() : parsed.channel();
            String note = matched.isAmountAdjusted()
                    ? ("个人收款自动回调入账（实付 ¥" + yuan(matched.payableCents()) + " → 到账 ¥" + yuan(matched.amountCents()) + "）")
                    : ("个人收款自动回调入账（精确核验 ¥" + yuan(matched.payableCents()) + "）");
            return settlePendingPaymentInTx(c, matched, settleChannel, finalGwNo, "admin", note);
        });
    }

    /** 管理员在后台发起个人收款自动回调联调测试（真实走完鉴权、文本解析与精确金额入账闭环）。 */
    public PaymentOrder testPersonalPayCallback(User actor, String rawChannel, String rawAmount, String rawText) {
        verifySessionAndRole(actor, "ADMIN");
        PersonalPayConfig cfg = this.personalPayConfig;
        return handlePersonalPayCallback(cfg.callbackToken(), "", "", rawChannel, rawAmount, null, rawText,
                "SIM-CB-" + nextTradeNo(""));
    }

    /**
     * 学生点击「我已扫码付款，加速通知核验」后，向站长 iPhone 邮箱发送带 10 分钟 HMAC-SHA256 一次性签名的
     * 免登录一键放行卡片（30 秒单笔防刷冷却，网络发信严格在数据库锁外执行）。
     */
    public String notifyOwnerPaymentSubmitted(User actor, String rawOutTradeNo) {
        String tradeNo = identifier(rawOutTradeNo, "支付单号", 64).toUpperCase(Locale.ROOT);
        PaymentOrder po = as(actor, false, c -> {
            PaymentOrder found = findPaymentByTradeNo(c, tradeNo);
            require(found != null, "未找到对应的支付单");
            if (actor.isStudent()) require(actor.id().equals(found.studentId()), "只能为本人的充值单发送核验提醒");
            return found;
        }, "ADMIN", "STUDENT");
        if (po.isPaid()) return "该充值单已完成入账，无需重复提醒！";
        require(po.isPending(), "该支付单状态为【" + po.statusLabel() + "】，无法发送核验提醒");
        require(!po.isExpired(now()), "该支付单已超过支付有效期，请重新发起充值");

        long nowMs = System.currentTimeMillis();
        Long lastMs = ownerNotifyCooldowns.get(tradeNo);
        if (lastMs != null && nowMs - lastMs < 30_000L) {
            long waitSec = Math.max(1L, (30_000L - (nowMs - lastMs) + 999L) / 1000L);
            throw new IllegalArgumentException("已通知站长核验，请稍候 " + waitSec + " 秒后再重试提醒");
        }
        ownerNotifyCooldowns.put(tradeNo, nowMs);
        dispatchOwnerQuickApproveEmail(po, actor.name());
        return "已向站长手机发送免登录一键放行通知，站长确认收款后约 2 秒内将自动到账！";
    }

    private void dispatchOwnerQuickApproveEmailBestEffort(PaymentOrder po, String studentName) {
        try {
            dispatchOwnerQuickApproveEmail(po, studentName);
        } catch (RuntimeException ignored) {}
    }

    private void dispatchOwnerQuickApproveEmail(PaymentOrder po, String studentName) {
        MailConfig mcfg = this.mailConfig;
        require(mcfg.isConfigured(), "站长 QQ 邮箱提醒通道尚未配置；请等待手机快捷指令回调或由站员在「钱包收银」核验收款");
        PersonalPayConfig pcfg = this.personalPayConfig;
        String ownerTo = pcfg.effectiveOwnerEmail(mcfg);
        require(!ownerTo.isEmpty(), "未配置站长通知接收邮箱");

        long expEpoch = java.time.Instant.now().getEpochSecond() + 600L; // 10 分钟一次性有效
        String approveUrl = pcfg.buildQuickApproveUrl(po.outTradeNo(), expEpoch);
        String payYuan = yuan(po.payableCents());
        String creditYuan = yuan(po.amountCents());
        String subj = "【收款核验】" + studentName + " 提交 " + po.channelLabel() + " ¥" + payYuan + "（" + po.outTradeNo() + "）";
        String plain = "学生 " + studentName + "（" + po.studentId() + "）提交了个人扫码充值：\n"
                + "支付渠道：" + po.channelLabel() + "\n"
                + "精确应付金额：¥" + payYuan + (po.isAmountAdjusted() ? "（到账 ¥" + creditYuan + "）" : "") + "\n"
                + "商户单号：" + po.outTradeNo() + "\n\n"
                + "确认手机已收到 ¥" + payYuan + " 后，点此 1 秒免登录放行入账（10 分钟内有效）：\n"
                + approveUrl + "\n";
        String html = "<div style=\"font-family:-apple-system,BlinkMacSystemFont,'PingFang SC',sans-serif;max-width:520px;margin:0 auto;border:1px solid #111;background:#fff;color:#000;\">"
                + "<div style=\"background:#0E2F56;color:#fff;padding:14px 18px;font-size:16px;font-weight:700;\">校园快递驿站 · 个人收款一键核验放行</div>"
                + "<div style=\"padding:18px;line-height:1.7;font-size:14px;\">"
                + "<p style=\"margin:0 0 10px;\">学生 <strong>" + escHtml(studentName) + "（" + escHtml(po.studentId()) + "）</strong> 刚刚报告已完成扫码转账：</p>"
                + "<div style=\"background:#FFF7D6;border:1px solid #000;padding:12px 14px;margin:12px 0;\">"
                + "<div style=\"font-size:12px;\">请核对手机收款金额（" + escHtml(po.channelLabel()) + "）</div>"
                + "<div style=\"font-size:28px;font-weight:800;color:#880000;letter-spacing:0.5px;\">¥" + payYuan + "</div>"
                + (po.isAmountAdjusted() ? "<div style=\"font-size:12px;\">金额微调防撞单 · 确认后将给学生入账 <strong>¥" + creditYuan + "</strong></div>" : "")
                + "<div style=\"font-size:12px;margin-top:4px;\">支付单号：" + escHtml(po.outTradeNo()) + "</div>"
                + "</div>"
                + "<p style=\"margin:16px 0;\"><a href=\"" + escHtml(approveUrl) + "\" style=\"display:inline-block;background:#880000;color:#fff;text-decoration:none;padding:12px 22px;font-weight:700;font-size:15px;\">确认已收到 ¥" + payYuan + " · 立即自动入账 →</a></p>"
                + "<p style=\"font-size:12px;color:#000;margin:10px 0 0;\">安全说明：本链接带 HMAC-SHA256 一次性签名，10 分钟内有效且严格幂等防重；点开核对后点击确认，学生端页面将在 2 秒内自动弹出「支付成功」。</p>"
                + "</div></div>";
        try {
            mailTransport.send(mcfg, new MailTransport.MailMessage(ownerTo, subj, plain, html));
        } catch (IOException e) {
            throw new IllegalStateException("发送站长核验邮件失败：" + e.getMessage(), e);
        }
    }

    /** 只读预览站长手机免登录放行单（GET 安全，不修改数据库，防邮件客户端预抓取误入账）。 */
    public QuickApprovePreview inspectQuickApprove(String rawOutTradeNo, long expEpochSec, String sig) {
        String tradeNo = identifier(rawOutTradeNo, "支付单号", 64).toUpperCase(Locale.ROOT);
        require(this.personalPayConfig.verifyQuickApprove(tradeNo, expEpochSec, sig),
                "放行链接签名无效或已超过 10 分钟有效期，请登录「钱包收银」核验");
        return transaction(false, c -> {
            PaymentOrder po = findPaymentByTradeNo(c, tradeNo);
            require(po != null, "未找到对应的支付单：" + tradeNo);
            String stuName = first(c, "SELECT name FROM users WHERE id=?", r -> r.getString(1), po.studentId());
            long rem = po.expiresAt() == null ? 0L : Math.max(0L, Duration.between(now(), po.expiresAt()).getSeconds());
            boolean expired = po.isPending() && po.isExpired(now());
            return new QuickApprovePreview(po, stuName == null ? po.studentId() : stuName, rem, expired);
        });
    }

    /** 执行站长手机免登录一键放行入账（POST 触发，严格验证 HMAC-SHA256 且幂等防重复加钱）。 */
    public PaymentOrder executeQuickApprove(String rawOutTradeNo, long expEpochSec, String sig) {
        String tradeNo = identifier(rawOutTradeNo, "支付单号", 64).toUpperCase(Locale.ROOT);
        require(this.personalPayConfig.verifyQuickApprove(tradeNo, expEpochSec, sig),
                "放行链接签名无效或已超过 10 分钟有效期");
        return transaction(true, c -> {
            PaymentOrder po = findPaymentByTradeNo(c, tradeNo);
            require(po != null, "未找到对应的支付单：" + tradeNo);
            if (po.isPaid()) return po; // 幂等：重复点击放行绝不重复入账
            require(po.isPending(), "该支付单状态为【" + po.statusLabel() + "】，无法放行");
            String note = po.isAmountAdjusted()
                    ? ("站长手机一键放行入账（实收 ¥" + yuan(po.payableCents()) + " → 到账 ¥" + yuan(po.amountCents()) + "）")
                    : ("站长手机一键放行入账（实收 ¥" + yuan(po.payableCents()) + "）");
            return settlePendingPaymentInTx(c, po, po.channel(), "IPHONE-OK-" + tradeNo.substring(Math.max(0, tradeNo.length() - 8)),
                    "admin", note);
        });
    }

    private static void expireStalePersonalOrdersInTx(Connection c, LocalDateTime ts) throws SQLException {
        update(c, """
            UPDATE payment_orders
            SET status='CANCELLED', live_payable_key=NULL
            WHERE status='PENDING' AND expires_at IS NOT NULL AND expires_at <= ?
            """, Timestamp.valueOf(ts));
    }

    private static int allocateUniquePayableCents(Connection c, String channel, int requestedCents) throws SQLException {
        for (int delta = 0; delta <= 30; delta++) {
            int[] candidates = delta == 0 ? new int[]{requestedCents}
                    : new int[]{requestedCents - delta, requestedCents + delta};
            for (int cand : candidates) {
                if (cand < 1 || cand > 200_000) continue;
                if (!exists(c, "SELECT 1 FROM payment_orders WHERE live_payable_key=?", channel + ":" + cand)) {
                    return cand;
                }
            }
        }
        throw new IllegalStateException("当前该金额段并发待付订单较多，请稍候 1 分钟或更换充值金额重试");
    }

    private static String normalizePersonalQrChannel(String raw) {
        String s = trim(raw).toUpperCase(Locale.ROOT);
        if ("ALIPAY".equals(s) || "ALIPAY_COUNTER".equals(s)) return "ALIPAY_COUNTER";
        if ("WECHAT".equals(s) || "WECHAT_COUNTER".equals(s)) return "WECHAT_COUNTER";
        throw new IllegalArgumentException("个人收款码渠道仅支持 ALIPAY_COUNTER（个人支付宝）或 WECHAT_COUNTER（个人微信）");
    }

    private static String escHtml(String s) {
        if (s == null) return "";
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }

    /** 学生在线提交寄件预约单（创建 CREATED 订单，待到站开箱验视与称重核价）。 */
    public OutboundOrder createOutboundOrder(User actor, String rawRecipientName, String rawRecipientPhone,
                                             String rawDestProvince, String rawDestAddress,
                                             String rawItemCategory, String rawCarrier,
                                             int estWeightGrams, boolean insured, String rawNote) {
        String rName = text(rawRecipientName, "收件人姓名", 40);
        String rPhone = trim(rawRecipientPhone);
        require(rPhone.matches("[0-9-]{7,20}"), "请填写有效的收件人联系电话（7–20 位数字）");
        String prov = text(rawDestProvince, "目的省份", 32);
        String addr = text(rawDestAddress, "详细收件地址", 180);
        String cat = text(rawItemCategory, "寄递物品类别", 40);
        String carrier = normalizeCarrier(rawCarrier);
        require(estWeightGrams >= 1 && estWeightGrams <= 50_000, "预估重量须在 1g 至 50000g（50 kg）之间");
        String note = optionalText(rawNote, "寄件备注", 160);
        int estFee = shippingFees.calculate(prov, estWeightGrams, carrier, insured);

        return as(actor, true, c -> {
            LocalDateTime ts = now();
            String orderNo = nextTradeNo("OUT");
            update(c, """
                INSERT INTO outbound_orders(order_no,student_id,recipient_name,recipient_phone,dest_province,dest_address,
                    item_category,carrier,insured,est_weight_g,actual_weight_g,inspected,fee_cents,status,student_note,created_at)
                VALUES(?,?,?,?,?,?,?,?,?,?,0,FALSE,?,'CREATED',?,?)
                """, orderNo, actor.id(), rName, rPhone, prov, addr, cat, carrier, insured, estWeightGrams,
                    estFee, note, Timestamp.valueOf(ts));
            notifyStudent(c, actor.id(), "寄件预约单 " + orderNo + " 已提交（" + carrier + " → " + prov
                    + "，预估运费 ¥" + yuan(estFee) + "），请携带物品到驿站柜台完成开箱验视与称重核价。");
            log(c, actor, "在线寄件下单", orderNo + " · " + carrier + " → " + prov + " · 预估 " + estWeightGrams + "g");
            return findOutboundByNo(c, orderNo);
        }, "STUDENT");
    }

    /** 站员/管理员柜台开箱验视与实称核价：强制校验违禁品验视勾选，按 ShippingFeePolicy 固化精准运费并进入 WEIGHED 待支付。 */
    public OutboundOrder weighOutboundOrder(User actor, long orderId, int actualWeightGrams,
                                            boolean inspected, String rawCarrier, boolean insured) {
        require(inspected, "根据寄递安全规范，必须先完成违禁品开箱验视并勾选确认后方可称重核价");
        require(actualWeightGrams >= 1 && actualWeightGrams <= 50_000, "实称重量须在 1g 至 50000g（50 kg）之间");
        return as(actor, true, c -> {
            OutboundOrder o = findOutboundById(c, orderId);
            require(o != null, "未找到对应的寄件单");
            require(o.isCreated() || o.isWeighed(), "仅待验视或待支付的寄件单可称重核价");
            String carrier = (rawCarrier == null || rawCarrier.isBlank()) ? o.carrier() : normalizeCarrier(rawCarrier);
            int fee = shippingFees.calculate(o.destProvince(), actualWeightGrams, carrier, insured);
            LocalDateTime ts = now();
            update(c, """
                UPDATE outbound_orders
                SET actual_weight_g=?, inspected=TRUE, carrier=?, insured=?, fee_cents=?,
                    status='WEIGHED', staff_id=?, weighed_at=?
                WHERE id=? AND status IN ('CREATED','WEIGHED')
                """, actualWeightGrams, carrier, insured, fee, actor.id(), Timestamp.valueOf(ts), orderId);
            notifyStudent(c, o.studentId(), "寄件单 " + o.orderNo() + " 已完成开箱验视与称重（"
                    + actualWeightGrams + "g · " + carrier + "），核定运费 ¥" + yuan(fee)
                    + "，请使用校园余额或支付宝沙箱扫码支付。");
            log(c, actor, "寄件验视核价", o.orderNo() + " · " + actualWeightGrams + "g · " + carrier + " · ¥" + yuan(fee));
            return findOutboundById(c, orderId);
        }, "ADMIN", "STAFF");
    }

    /**
     * 支付寄件运费（返回生成的支付单）：
     * - WALLET（学生或站方）：在写锁内原子扣减寄件学生余额并立刻转 PAID + 签发出站运单号 ZZUS...；
     * - ALIPAY_SANDBOX（学生或站方）：在锁外调支付宝沙箱预下单（未配密钥自动降级柜台审核单），扫码/确认后自动转 PAID；
     * - 柜台渠道（WECHAT_COUNTER / ALIPAY_COUNTER / CAMPUS_CARD / CASH，仅管理员/站员）：直接收款转 PAID + 签发出站运单号。
     */
    public PaymentOrder payOutboundOrder(User actor, long orderId, String rawChannel) {
        String channel = normalizeOutboundPayChannel(rawChannel);
        OutboundOrder pre = as(actor, false, c -> {
            OutboundOrder o = findOutboundById(c, orderId);
            require(o != null, "未找到对应的寄件单");
            if (actor.isStudent()) {
                require(actor.id().equals(o.studentId()), "只能支付本人提交的寄件单");
                require("WALLET".equals(channel) || "ALIPAY_SANDBOX".equals(channel),
                        "学生在线支付仅支持「校园余额」或「支付宝沙箱扫码」；其他方式请在柜台由站员收款确认");
            }
            require(o.isWeighed() && o.inspected() && o.feeCents() > 0, "请先由站员完成开箱验视与称重核价后再支付运费");
            return o;
        }, "ADMIN", "STAFF", "STUDENT");

        if ("ALIPAY_SANDBOX".equals(channel)) {
            String outTradeNo = nextTradeNo("PAY");
            String subject = "校园驿站寄件运费 " + pre.orderNo() + "（" + pre.carrier() + "）";
            String qrCode = "ZZUPAY|V1|" + outTradeNo + "|" + pre.feeCents();
            String note = "当前未配置支付宝沙箱密钥，已自动降级为柜台审核支付单";
            AlipayConfig cfg = this.alipayConfig;
            if (cfg.isConfigured()) {
                try {
                    PaymentGateway.PrecreateResult pr = paymentGateway.precreate(cfg, outTradeNo, pre.feeCents(), subject);
                    if (pr.liveGateway() && !pr.qrCode().isEmpty()) {
                        qrCode = pr.qrCode();
                        note = pr.message();
                    }
                } catch (IOException e) {
                    throw new IllegalStateException(e.getMessage(), e);
                }
            }
            final String savedQr = qrCode;
            final String savedNote = note;
            return as(actor, true, c -> {
                OutboundOrder cur = findOutboundById(c, orderId);
                require(cur != null && cur.isWeighed(), "寄件单状态已变更，无需重复发起支付");
                LocalDateTime ts = now();
                update(c, """
                    INSERT INTO payment_orders(out_trade_no,student_id,biz_type,biz_ref_id,amount_cents,channel,status,qr_code,subject,note,created_by,created_at)
                    VALUES(?,?,'SHIPPING',?,?,?,'PENDING',?,?,?,?,?)
                    """, outTradeNo, cur.studentId(), cur.id(), cur.feeCents(), channel, savedQr,
                        subject, savedNote, actor.id(), Timestamp.valueOf(ts));
                log(c, actor, "发起寄件扫码付", cur.orderNo() + " · " + outTradeNo + " · ¥" + yuan(cur.feeCents()));
                return findPaymentByTradeNo(c, outTradeNo);
            }, "ADMIN", "STAFF", "STUDENT");
        }

        return as(actor, true, c -> {
            OutboundOrder cur = findOutboundById(c, orderId);
            require(cur != null && cur.isWeighed() && cur.inspected() && cur.feeCents() > 0,
                    "寄件单状态已变化，请刷新后再试");
            LocalDateTime ts = now();
            String tradeNo = nextTradeNo("PAY");
            if ("WALLET".equals(channel)) {
                debitWallet(c, cur.studentId(), cur.feeCents(), "SHIPPING_FEE", cur.orderNo(), actor.id(),
                        "寄件单 " + cur.orderNo() + "（" + cur.carrier() + "）运费余额扣款", ts);
            }
            String trackingNo = nextOutboundTracking(c);
            int changed = update(c, """
                UPDATE outbound_orders
                SET status='PAID', tracking_no=?, pay_channel=?, paid_at=?, staff_id=COALESCE(staff_id,?)
                WHERE id=? AND status='WEIGHED'
                """, trackingNo, channel, Timestamp.valueOf(ts), actor.id(), cur.id());
            require(changed == 1, "寄件单状态已变化，请刷新");
            update(c, """
                INSERT INTO payment_orders(out_trade_no,student_id,biz_type,biz_ref_id,amount_cents,channel,status,subject,note,created_by,confirmed_by,created_at,paid_at)
                VALUES(?,?,'SHIPPING',?,?,?,'PAID',?,?,?,?,?,?)
                """, tradeNo, cur.studentId(), cur.id(), cur.feeCents(), channel,
                    "寄件运费 " + cur.orderNo() + "（" + cur.carrier() + "）",
                    Models.channelLabel(channel) + "实时结算，出站单号 " + trackingNo,
                    actor.id(), actor.id(), Timestamp.valueOf(ts), Timestamp.valueOf(ts));
            update(c, "UPDATE payment_orders SET status='CANCELLED' WHERE biz_type='SHIPPING' AND biz_ref_id=? AND status='PENDING'", cur.id());
            notifyStudent(c, cur.studentId(), "寄件单 " + cur.orderNo() + " 已支付 ¥" + yuan(cur.feeCents())
                    + "（" + Models.channelLabel(channel) + "），出站运单号：" + trackingNo + "，等待快递员揽收。");
            log(c, actor, "寄件收款出单", cur.orderNo() + " → " + trackingNo + " · ¥" + yuan(cur.feeCents())
                    + "（" + Models.channelLabel(channel) + "）");
            return findPaymentByTradeNo(c, tradeNo);
        }, "ADMIN", "STAFF", "STUDENT");
    }

    /** 站员/管理员交接快递员揽收出站（PAID -> SHIPPED）。 */
    public OutboundOrder dispatchOutboundOrder(User actor, long orderId, String rawCourierNote) {
        String note = text(rawCourierNote, "揽收交接备注", 160);
        require(note.length() >= 2, "请填写快递员姓名或揽收批次备注");
        return as(actor, true, c -> {
            OutboundOrder cur = findOutboundById(c, orderId);
            require(cur != null, "未找到对应的寄件单");
            require(cur.isPaid(), "仅已支付待揽收的寄件单可执行快递员揽收交接");
            LocalDateTime ts = now();
            int changed = update(c, "UPDATE outbound_orders SET status='SHIPPED', courier_note=?, shipped_at=? WHERE id=? AND status='PAID'",
                    note, Timestamp.valueOf(ts), orderId);
            require(changed == 1, "寄件单状态已变化，请刷新");
            notifyStudent(c, cur.studentId(), "您的寄件 " + cur.orderNo() + "（" + cur.carrier() + " · 运单号 "
                    + cur.trackingNo() + "）已交接快递员揽收发出：" + note);
            log(c, actor, "寄件揽收出站", cur.orderNo() + " · " + cur.trackingNo() + " · " + note);
            return findOutboundById(c, orderId);
        }, "ADMIN", "STAFF");
    }

    /** 取消未揽收寄件单（若已通过校园余额或支付宝沙箱支付，原子原路退回至学生校园余额并写 REFUND 流水）。 */
    public OutboundOrder cancelOutboundOrder(User actor, long orderId, String rawReason) {
        String reason = optionalText(rawReason, "取消原因", 160);
        if (reason.isEmpty()) reason = "寄件人取消寄递";
        final String finalReason = reason;
        return as(actor, true, c -> {
            OutboundOrder cur = findOutboundById(c, orderId);
            require(cur != null, "未找到对应的寄件单");
            if (actor.isStudent()) require(actor.id().equals(cur.studentId()), "只能取消本人提交的寄件单");
            require(!cur.isShipped(), "该寄件已由快递员揽收发出，无法取消");
            require(!cur.isCancelled(), "该寄件单已取消，请勿重复操作");
            if (actor.isStaff()) {
                require(!cur.isPaid(), "已支付寄件单的取消退款仅限管理员或下单学生本人操作");
            }

            LocalDateTime ts = now();
            int changed = update(c, "UPDATE outbound_orders SET status='CANCELLED', courier_note=?, cancelled_at=? WHERE id=? AND status IN ('CREATED','WEIGHED','PAID')",
                    finalReason, Timestamp.valueOf(ts), orderId);
            require(changed == 1, "寄件单状态已变化，请刷新");
            update(c, "UPDATE payment_orders SET status='CANCELLED' WHERE biz_type='SHIPPING' AND biz_ref_id=? AND status='PENDING'", orderId);

            String refundTip = "";
            if (cur.isPaid() && cur.feeCents() > 0) {
                if ("WALLET".equals(cur.payChannel()) || "ALIPAY_SANDBOX".equals(cur.payChannel())) {
                    WalletRecord wr = creditWallet(c, cur.studentId(), cur.feeCents(), "REFUND", "WALLET",
                            cur.orderNo(), actor.id(), "取消已付寄件单 " + cur.orderNo() + " 自动原路退回校园余额", ts);
                    update(c, "UPDATE payment_orders SET status='REFUNDED' WHERE biz_type='SHIPPING' AND biz_ref_id=? AND status='PAID'", orderId);
                    refundTip = "，实付运费 ¥" + yuan(cur.feeCents()) + " 已自动退回校园余额（当前余额 ¥" + yuan((int) wr.balanceAfter()) + "）";
                } else {
                    refundTip = "，请于柜台办理原渠道（" + cur.payChannelLabel() + "）线下退款 ¥" + yuan(cur.feeCents());
                }
            }
            notifyStudent(c, cur.studentId(), "寄件单 " + cur.orderNo() + " 已取消（" + finalReason + "）" + refundTip + "。");
            log(c, actor, "取消寄件单", cur.orderNo() + " · " + finalReason + refundTip);
            return findOutboundById(c, orderId);
        }, "ADMIN", "STAFF", "STUDENT");
    }

    /** 为已支付寄件单生成离线可打印纯黑白热敏二维码面单 HTML。 */
    public String outboundWaybillHtml(User actor, long orderId) {
        return as(actor, false, c -> {
            OutboundOrder o = findOutboundById(c, orderId);
            require(o != null, "未找到对应的寄件单");
            if (actor.isStudent()) require(actor.id().equals(o.studentId()), "只能打印本人寄件面单");
            require(o.isPaid() || o.isShipped(), "寄件单完成支付并生成运单号后方可打印面单");
            User sender = findUser(c, o.studentId());
            return QrCode.buildOutboundWaybillHtml(o, sender == null ? o.studentId() : sender.name());
        }, "ADMIN", "STAFF", "STUDENT");
    }

    // ==================== 多通道收件人手机短信网关（阿里云 SMS / HTTP-Spug / 仿真收件箱） ====================

    /** 管理员专属：更新多通道手机短信网关配置（支持保存至 ~/.campus-express-sms.properties，严禁密钥入库）。 */
    public void updateSmsConfig(User actor, SmsConfig incoming, boolean persistLocal) {
        Objects.requireNonNull(incoming, "短信网关配置不能为空");
        SmsConfig merged = incoming.withSecretsPreserved(this.smsConfig);
        as(actor, true, c -> {
            log(c, actor, "短信网关配置", merged.providerLabel() + " · 签名【" + merged.signName()
                    + "】· " + (merged.autoOnReceive() ? "入库自动发短信" : "仅手动发送"));
            return null;
        }, "ADMIN");
        this.smsConfig = merged;
        if (persistLocal) {
            try {
                SmsConfig.saveLocal(merged);
            } catch (IOException e) {
                throw new IllegalStateException("短信配置已在内存生效，但写入用户主目录私有配置失败：" + e.getMessage(), e);
            }
        }
    }

    /** 管理员专属：向指定 11 位手机号发送测试短信，验证阿里云 HMAC-SHA1 / HTTP-Spug / 仿真手机收件箱链路。 */
    public SmsRecord sendTestSms(User actor, String rawPhone) {
        verifySessionAndRole(actor, "ADMIN");
        String phone = validateMobilePhoneRequired(rawPhone, "测试收件手机号");
        SmsConfig cfg = this.smsConfig;
        String code = String.format(Locale.ROOT, "%06d", 100000 + random.nextInt(900000));
        String content = "【" + cfg.signName() + "】短信通道测试成功，测试验证码 " + code
                + "（通道：" + cfg.effectiveProviderLabel() + "）。";
        SmsTransport.SmsRequest req = new SmsTransport.SmsRequest(
                phone, "TEST", "", "", code, content, Map.of("code", code));
        SmsRecord rec = dispatchSmsOutsideLock(actor.id(), null, "", "", req, true);
        if ("FAILED".equals(rec.status())) {
            throw new IllegalStateException("测试短信发送失败：" + rec.detail());
        }
        return rec;
    }

    /**
     * 站员/管理员：为在库包裹发送或重发取件码 / 超期催取手机短信。
     * 管理员可临时覆盖手机号便于真机演示；站员严禁手填或覆盖陌生手机号（仅向包裹收件人预留手机号按标准模板发送），网络请求严格在写锁外执行。
     */
    public SmsRecord sendParcelSms(User actor, long parcelId, String rawOverridePhone, String rawScene) {
        verifySessionAndRole(actor, "ADMIN", "STAFF");
        String customPhone = trim(rawOverridePhone);
        if (actor.isStaff() && !customPhone.isEmpty()) {
            throw new IllegalArgumentException("站员仅可向包裹收件人预留手机号发送模板短信，禁止手动指定或覆盖其他手机号");
        }
        if (!customPhone.isEmpty()) {
            validateMobilePhoneRequired(customPhone, "收件人手机号");
        }
        String scene = normalizeSmsScene(rawScene);
        record ParcelSmsCtx(Parcel parcel, User student, LocalDateTime now, int feeCents) {}
        ParcelSmsCtx ctx = as(actor, false, c -> {
            Parcel p = first(c, "SELECT * FROM parcels WHERE id=?", StationMappers::readParcel, parcelId);
            require(p != null && p.waiting(), "仅支持为仍在库待取的包裹发送取件或催取短信");
            User stu = findUser(c, p.studentId());
            require(stu != null, "未找到收件学生资料");
            LocalDateTime current = now();
            int fee = fees.calculate(p.deadline(), current, p.dailyCents());
            return new ParcelSmsCtx(p, stu, current, fee);
        }, "ADMIN", "STAFF");

        String targetPhone = !customPhone.isEmpty() ? customPhone : trim(ctx.student().phone());
        require(targetPhone.matches("1[3-9][0-9]{9}"),
                "该收件学生尚未登记有效的 11 位中国大陆手机号，请在学生管理补充手机号或在此临时填写");

        SmsConfig cfg = this.smsConfig;
        String content;
        if ("OVERDUE".equals(scene)) {
            String feePart = ctx.feeCents() > 0 ? ("当前预估保管费 ¥" + yuan(ctx.feeCents())) : "即将超出免费保管期";
            content = "【" + cfg.signName() + "】取件提醒：您的包裹 " + ctx.parcel().tracking()
                    + "（货位 " + ctx.parcel().slotId() + "，取件码 " + ctx.parcel().code() + "）"
                    + feePart + "，请尽快凭取件码或二维码到站领取。";
        } else {
            content = "【" + cfg.signName() + "】您的包裹 " + ctx.parcel().tracking()
                    + " 已到站上架，货位 " + ctx.parcel().slotId() + "，取件码 " + ctx.parcel().code()
                    + "。免费保管 " + ctx.parcel().freeHours() + " 小时，请凭取件码或扫码领取。";
        }
        Map<String, String> tplParams = Map.of(
                "code", ctx.parcel().code(),
                "tracking", ctx.parcel().tracking(),
                "slot", ctx.parcel().slotId());
        SmsTransport.SmsRequest req = new SmsTransport.SmsRequest(
                targetPhone, scene, ctx.parcel().tracking(), ctx.parcel().slotId(),
                ctx.parcel().code(), content, tplParams);
        return dispatchSmsOutsideLock(actor.id(), ctx.parcel().id(), ctx.parcel().tracking(),
                ctx.student().id(), req, true);
    }

    /**
     * 站员/管理员：在超时预警页批量勾选多件在库包裹，一键按收件人预留手机号发送模板催取短信（单次最多 50 件，严格在写锁外执行）。
     */
    public BatchNotifyReport sendParcelSmsBatch(User actor, List<Long> rawParcelIds, String rawScene) {
        verifySessionAndRole(actor, "ADMIN", "STAFF");
        require(rawParcelIds != null && !rawParcelIds.isEmpty(), "请先勾选至少 1 件需要催取的在库包裹");
        List<Long> uniqueIds = rawParcelIds.stream().filter(Objects::nonNull).distinct().toList();
        require(!uniqueIds.isEmpty() && uniqueIds.size() <= MAX_BATCH_RECEIVE,
                "单次批量催取最多支持 " + MAX_BATCH_RECEIVE + " 件包裹");
        String scene = normalizeSmsScene(rawScene == null || rawScene.isBlank() ? "OVERDUE" : rawScene);

        record BatchTarget(Parcel parcel, User student, int feeCents) {}
        List<BatchTarget> targets = as(actor, false, c -> {
            LocalDateTime current = now();
            List<BatchTarget> list = new ArrayList<>();
            for (Long pid : uniqueIds) {
                Parcel p = first(c, "SELECT * FROM parcels WHERE id=?", StationMappers::readParcel, pid);
                if (p == null || !p.waiting()) continue;
                User stu = findUser(c, p.studentId());
                if (stu == null) continue;
                list.add(new BatchTarget(p, stu, fees.calculate(p.deadline(), current, p.dailyCents())));
            }
            return list;
        }, "ADMIN", "STAFF");

        int sent = 0, simulated = 0, skipped = 0, failed = 0;
        SmsConfig cfg = this.smsConfig;
        for (BatchTarget t : targets) {
            String phone = trim(t.student().phone());
            if (!phone.matches("1[3-9][0-9]{9}")) {
                recordSmsLogInTx(actor.id(), t.parcel().id(), t.parcel().tracking(), t.student().id(),
                        phone.isEmpty() ? "未登记" : phone, scene, cfg.effectiveProvider(), "SKIPPED", t.parcel().code(),
                        "", "", "批量催取跳过：收件学生未登记有效 11 位手机号", false);
                skipped++;
                continue;
            }
            String feePart = t.feeCents() > 0 ? ("当前预估保管费 ¥" + yuan(t.feeCents())) : "即将超出免费保管期";
            String content = "OVERDUE".equals(scene)
                    ? ("【" + cfg.signName() + "】取件提醒：您的" + t.parcel().carrierName() + "包裹 " + t.parcel().tracking()
                        + "（货位 " + t.parcel().slotId() + "，取件码 " + t.parcel().code() + "）"
                        + feePart + "，请尽快凭取件码或二维码到站领取。")
                    : ("【" + cfg.signName() + "】您的" + t.parcel().carrierName() + "包裹 " + t.parcel().tracking()
                        + " 已到站上架，货位 " + t.parcel().slotId() + "，取件码 " + t.parcel().code()
                        + "。免费保管 " + t.parcel().freeHours() + " 小时，请凭取件码或扫码领取。");
            Map<String, String> tplParams = Map.of(
                    "code", t.parcel().code(),
                    "tracking", t.parcel().tracking(),
                    "slot", t.parcel().slotId());
            SmsRecord rec = dispatchSmsOutsideLock(actor.id(), t.parcel().id(), t.parcel().tracking(),
                    t.student().id(),
                    new SmsTransport.SmsRequest(phone, scene, t.parcel().tracking(), t.parcel().slotId(),
                            t.parcel().code(), content, tplParams),
                    false);
            switch (rec.status()) {
                case "SENT" -> sent++;
                case "SIMULATED" -> simulated++;
                case "SKIPPED" -> skipped++;
                default -> failed++;
            }
        }
        int ignoredNonWaiting = uniqueIds.size() - targets.size();
        skipped += Math.max(0, ignoredNonWaiting);

        final int fSent = sent, fSim = simulated, fSkip = skipped, fFail = failed;
        String summary = "批量短信催取完成（共 " + uniqueIds.size() + " 件）：真发送达 " + fSent
                + "，仿真收件箱 " + fSim + "，跳过 " + fSkip + "，失败 " + fFail;
        as(actor, true, c -> {
            log(c, actor, "批量短信催取", summary);
            return null;
        }, "ADMIN", "STAFF");
        return new BatchNotifyReport(uniqueIds.size(), fSent, fSim, fSkip, fFail, summary);
    }

    /**
     * 站员/管理员：在超时预警页批量勾选多件在库包裹，一键经由异步 QQ 邮箱队列投递催取邮件（单次最多 50 件）。
     */
    public BatchNotifyReport sendOverdueEmailBatch(User actor, List<Long> rawParcelIds) {
        verifySessionAndRole(actor, "ADMIN", "STAFF");
        require(rawParcelIds != null && !rawParcelIds.isEmpty(), "请先勾选至少 1 件需要催取的在库包裹");
        List<Long> uniqueIds = rawParcelIds.stream().filter(Objects::nonNull).distinct().toList();
        require(!uniqueIds.isEmpty() && uniqueIds.size() <= MAX_BATCH_RECEIVE,
                "单次批量邮件催取最多支持 " + MAX_BATCH_RECEIVE + " 件包裹");

        List<ReminderCandidate> candidates = as(actor, false, c -> {
            LocalDateTime current = now();
            Map<String, Kind> kindMap = new HashMap<>();
            for (Kind k : list(c, "SELECT * FROM kinds", StationMappers::readKind)) {
                kindMap.put(k.id(), k);
            }
            List<ReminderCandidate> list = new ArrayList<>();
            for (Long pid : uniqueIds) {
                Parcel p = first(c, "SELECT * FROM parcels WHERE id=?", StationMappers::readParcel, pid);
                if (p == null || !p.waiting()) continue;
                User stu = findUser(c, p.studentId());
                if (stu == null) continue;
                User del = p.delegateId() == null ? null : findUser(c, p.delegateId());
                String stage = p.overdue(current) ? "OVERDUE" : "DUE_SOON";
                list.add(new ReminderCandidate(p, stu, del, kindMap.get(p.kindId()),
                        stage, fees.calculate(p.deadline(), current, p.dailyCents()), current));
            }
            return list;
        }, "ADMIN", "STAFF");

        ReminderBatchReport rep = reminderEngine.dispatchCandidatesAndWait(actor.id(), candidates, false, 45);
        int skipped = rep.skippedNoEmail() + rep.skippedNoSmtp() + Math.max(0, uniqueIds.size() - candidates.size());
        String summary = "批量邮件催取完成（共 " + uniqueIds.size() + " 件）：送达 " + rep.sent()
                + "，跳过（无邮箱/未配通道） " + skipped + "，失败 " + rep.failed();
        as(actor, true, c -> {
            log(c, actor, "批量邮件催取", summary);
            return null;
        }, "ADMIN", "STAFF");
        return new BatchNotifyReport(uniqueIds.size(), rep.sent(), 0, skipped, rep.failed(), summary);
    }

    /** 管理员专属：向指定收件学生或任意 11 位手机号发送自定义通知短信（同步落库 sms_logs 并记录操作日志，防止站员消耗外部短信额度或误发）。 */
    public SmsRecord sendCustomSms(User actor, String rawStudentId, String rawPhoneOverride, String rawBody) {
        verifySessionAndRole(actor, "ADMIN");
        String body = text(rawBody, "短信正文", 180);
        String stuIdInput = trim(rawStudentId);
        String phoneOverride = trim(rawPhoneOverride);
        if (!phoneOverride.isEmpty()) {
            validateMobilePhoneRequired(phoneOverride, "收件手机号");
        }
        User targetStu = stuIdInput.isEmpty() ? null : as(actor, false, c ->
                activeStudent(c, identifier(stuIdInput, "收件学生学号", 32)), "ADMIN");
        String finalPhone = !phoneOverride.isEmpty()
                ? phoneOverride
                : (targetStu == null ? "" : trim(targetStu.phone()));
        require(finalPhone.matches("1[3-9][0-9]{9}"), "请填写有效的 11 位收件手机号，或选择已登记手机号的学生");

        SmsConfig cfg = this.smsConfig;
        String signPrefix = "【" + cfg.signName() + "】";
        String fullContent = body.startsWith("【") ? body : (signPrefix + body);
        SmsTransport.SmsRequest req = new SmsTransport.SmsRequest(
                finalPhone, "MANUAL", "", "", "", safeClip(fullContent, 250), Map.of());
        return dispatchSmsOutsideLock(actor.id(), null, "",
                targetStu == null ? "" : targetStu.id(), req, true);
    }

    /** 入库上架提交后的无阻塞取件码短信触发（网络失败或无手机号仅记录日志，绝不回滚已入库包裹）。 */
    private void dispatchParcelSmsBestEffort(User actor, Parcel parcel, String scene) {
        try {
            User stu = transaction(false, c -> findUser(c, parcel.studentId()));
            String phone = stu == null ? "" : trim(stu.phone());
            SmsConfig cfg = this.smsConfig;
            String content = "【" + cfg.signName() + "】您的包裹 " + parcel.tracking()
                    + " 已到站上架，货位 " + parcel.slotId() + "，取件码 " + parcel.code()
                    + "。免费保管 " + parcel.freeHours() + " 小时，请凭取件码或扫码领取。";
            if (!phone.matches("1[3-9][0-9]{9}")) {
                recordSmsLogInTx(actor.id(), parcel.id(), parcel.tracking(), parcel.studentId(),
                        phone.isEmpty() ? "未登记" : phone, scene, cfg.effectiveProvider(), "SKIPPED",
                        parcel.code(), content, "", "收件人未登记 11 位手机号，已跳过短信发送", false);
                return;
            }
            SmsTransport.SmsRequest req = new SmsTransport.SmsRequest(
                    phone, scene, parcel.tracking(), parcel.slotId(), parcel.code(), content,
                    Map.of("code", parcel.code(), "tracking", parcel.tracking(), "slot", parcel.slotId()));
            dispatchSmsOutsideLock(actor.id(), parcel.id(), parcel.tracking(), parcel.studentId(), req, false);
        } catch (RuntimeException ignored) {
            // 短信投递异常严格隔离，绝不影响已提交的包裹入库主流程。
        }
    }

    /** 核心防线：外部短信网关网络请求严格在写锁外执行，收到回执后再短事务落库 sms_logs。 */
    private SmsRecord dispatchSmsOutsideLock(String actorId, Long parcelId, String tracking, String studentId,
                                             SmsTransport.SmsRequest req, boolean writeAuditEvent) {
        SmsConfig cfg = this.smsConfig;
        SmsTransport.SmsDispatchResult res;
        try {
            res = smsTransport.send(cfg, req);
        } catch (IOException | RuntimeException e) {
            String err = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            res = new SmsTransport.SmsDispatchResult("FAILED", cfg.effectiveProvider(), "",
                    "短信网关网络异常：" + safeClip(err, 210));
        }
        return recordSmsLogInTx(actorId, parcelId, tracking, studentId, req.phone(), req.scene(),
                res.channel(), res.status(), req.pickupCode(), req.content(),
                res.providerMessageId(), res.detail(), writeAuditEvent);
    }

    private SmsRecord recordSmsLogInTx(String actorId, Long parcelId, String tracking, String studentId,
                                       String phone, String scene, String channel, String status,
                                       String pickupCode, String content, String providerMsgId,
                                       String detail, boolean writeAuditEvent) {
        return transaction(true, c -> {
            LocalDateTime ts = now();
            update(c, """
                INSERT INTO sms_logs(parcel_id,tracking,student_id,phone,scene,channel,status,pickup_code,content,provider_msg_id,detail,actor_id,sent_at)
                VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?)
                """, parcelId, safeClip(tracking, 40), safeClip(studentId, 32), safeClip(phone, 24),
                    scene, channel, status, safeClip(pickupCode, 12), safeClip(content, 255),
                    safeClip(providerMsgId, 80), safeClip(detail, 255), actorId, Timestamp.valueOf(ts));
            if (writeAuditEvent) {
                String action = "TEST".equals(scene) ? "测试短信" : "发送手机短信";
                String maskPhone = phone.length() == 11 ? phone.substring(0, 3) + "****" + phone.substring(7) : phone;
                String evDetail = (tracking.isEmpty() ? "" : tracking + " · ") + maskPhone
                        + " · " + channel + " · " + status;
                update(c, "INSERT INTO events(actor_id,action,detail,created) VALUES(?,?,?,?)",
                        actorId, action, safeClip(evDetail, 255), Timestamp.valueOf(ts));
            }
            return first(c, "SELECT * FROM sms_logs ORDER BY id DESC LIMIT 1", StationMappers::readSmsRecord);
        });
    }

    private static String normalizeSmsScene(String raw) {
        String s = trim(raw).toUpperCase(Locale.ROOT);
        if (s.isEmpty() || "ARRIVAL".equals(s)) return "ARRIVAL";
        if ("OVERDUE".equals(s) || "MANUAL".equals(s) || "DELEGATION".equals(s) || "OUTBOUND".equals(s)) return s;
        throw new IllegalArgumentException("不支持的短信场景：" + raw);
    }

    private static String validateMobilePhoneRequired(String raw, String field) {
        String v = trim(raw);
        require(v.matches("1[3-9][0-9]{9}"), field + "应为有效的 11 位中国大陆手机号（以 1 开头）");
        return v;
    }

    private PaymentOrder settlePendingPaymentInTx(Connection c, PaymentOrder po, String finalChannel,
                                                  String gatewayTradeNo, String actorId, String note) throws SQLException {
        LocalDateTime ts = now();
        int changed = update(c, """
            UPDATE payment_orders
            SET status='PAID', channel=?, gateway_trade_no=?, confirmed_by=?, note=?, paid_at=?, live_payable_key=NULL
            WHERE out_trade_no=? AND status='PENDING'
            """, finalChannel, safeClip(gatewayTradeNo, 80), actorId, safeClip(note, 180),
                Timestamp.valueOf(ts), po.outTradeNo());
        require(changed == 1, "该支付单已处理完成，请勿重复入账");

        if ("RECHARGE".equals(po.bizType())) {
            WalletRecord wr = creditWallet(c, po.studentId(), po.amountCents(), "RECHARGE", finalChannel,
                    po.outTradeNo(), actorId, note, ts);
            notifyStudent(c, po.studentId(), "充值单 " + po.outTradeNo() + "（¥" + yuan(po.amountCents())
                    + " · " + Models.channelLabel(finalChannel) + "）已确认入账，当前可用余额 ¥"
                    + yuan((int) wr.balanceAfter()) + "。");
            update(c, "INSERT INTO events(actor_id,action,detail,created) VALUES(?,?,?,?)",
                    actorId, "确认余额充值", safeClip(po.outTradeNo() + " · " + po.studentId() + " +¥"
                            + yuan(po.amountCents()) + " · " + Models.channelLabel(finalChannel), 255),
                    Timestamp.valueOf(ts));
        } else if ("SHIPPING".equals(po.bizType()) && po.bizRefId() != null) {
            OutboundOrder o = findOutboundById(c, po.bizRefId());
            require(o != null && o.isWeighed(), "关联寄件单状态已变更，无法结算");
            String trackingNo = nextOutboundTracking(c);
            int up = update(c, """
                UPDATE outbound_orders SET status='PAID', tracking_no=?, pay_channel=?, paid_at=?
                WHERE id=? AND status='WEIGHED'
                """, trackingNo, finalChannel, Timestamp.valueOf(ts), o.id());
            require(up == 1, "关联寄件单状态已变化");
            update(c, "UPDATE payment_orders SET status='CANCELLED', live_payable_key=NULL WHERE biz_type='SHIPPING' AND biz_ref_id=? AND status='PENDING' AND out_trade_no<>?",
                    o.id(), po.outTradeNo());
            notifyStudent(c, po.studentId(), "寄件单 " + o.orderNo() + " 已通过【" + Models.channelLabel(finalChannel)
                    + "】完成支付 ¥" + yuan(po.amountCents()) + "，出站运单号：" + trackingNo + "，等待快递员揽收。");
            update(c, "INSERT INTO events(actor_id,action,detail,created) VALUES(?,?,?,?)",
                    actorId, "寄件收款出单", safeClip(o.orderNo() + " → " + trackingNo + " · ¥"
                            + yuan(po.amountCents()) + " · " + Models.channelLabel(finalChannel), 255),
                    Timestamp.valueOf(ts));
        }
        return findPaymentByTradeNo(c, po.outTradeNo());
    }

    private WalletRecord creditWallet(Connection c, String studentId, int amountCents, String bizType,
                                      String channel, String refNo, String actorId, String note,
                                      LocalDateTime ts) throws SQLException {
        require(amountCents > 0, "入账金额须大于 0");
        Long cur = first(c, "SELECT wallet_cents FROM users WHERE id=?", r -> r.getLong(1), studentId);
        require(cur != null, "未找到学生账户");
        long after = Math.addExact(cur, amountCents);
        update(c, "UPDATE users SET wallet_cents=? WHERE id=?", after, studentId);
        update(c, """
            INSERT INTO wallet_ledger(student_id,delta_cents,balance_after,biz_type,channel,ref_no,actor_id,note,created_at)
            VALUES(?,?,?,?,?,?,?,?,?)
            """, studentId, amountCents, after, bizType, channel, safeClip(refNo, 64),
                actorId, safeClip(note, 180), Timestamp.valueOf(ts));
        return first(c, "SELECT * FROM wallet_ledger WHERE student_id=? ORDER BY id DESC LIMIT 1",
                StationMappers::readWalletRecord, studentId);
    }

    private WalletRecord debitWallet(Connection c, String studentId, int amountCents, String bizType,
                                     String refNo, String actorId, String note, LocalDateTime ts) throws SQLException {
        require(amountCents > 0, "扣款金额须大于 0");
        Long cur = first(c, "SELECT wallet_cents FROM users WHERE id=?", r -> r.getLong(1), studentId);
        require(cur != null, "未找到学生账户");
        require(cur >= amountCents, "校园余额不足（当前 ¥" + yuan(cur.intValue()) + "，需支付 ¥"
                + yuan(amountCents) + "），请先在线充值或选择柜台收款方式");
        long after = cur - amountCents;
        int changed = update(c, "UPDATE users SET wallet_cents=? WHERE id=? AND wallet_cents>=?",
                after, studentId, amountCents);
        require(changed == 1, "余额扣款冲突，请刷新重试");
        update(c, """
            INSERT INTO wallet_ledger(student_id,delta_cents,balance_after,biz_type,channel,ref_no,actor_id,note,created_at)
            VALUES(?,?,?,?,'WALLET',?,?,?,?)
            """, studentId, -amountCents, after, bizType, safeClip(refNo, 64),
                actorId, safeClip(note, 180), Timestamp.valueOf(ts));
        return first(c, "SELECT * FROM wallet_ledger WHERE student_id=? ORDER BY id DESC LIMIT 1",
                StationMappers::readWalletRecord, studentId);
    }

    private void recordPaidCounterOrder(Connection c, String studentId, String bizType, Long bizRefId,
                                        int amountCents, String channel, String subject, String note,
                                        String actorId, LocalDateTime ts) throws SQLException {
        String tradeNo = nextTradeNo("PAY");
        update(c, """
            INSERT INTO payment_orders(out_trade_no,student_id,biz_type,biz_ref_id,amount_cents,channel,status,subject,note,created_by,confirmed_by,created_at,paid_at)
            VALUES(?,?,?,?,?,?,'PAID',?,?,?,?,?,?)
            """, tradeNo, studentId, bizType, bizRefId, amountCents, channel,
                safeClip(subject, 120), safeClip(note, 180), actorId, actorId,
                Timestamp.valueOf(ts), Timestamp.valueOf(ts));
    }

    private String nextTradeNo(String prefix) {
        String stamp = java.time.format.DateTimeFormatter.ofPattern("yyMMddHHmmss").format(now());
        int rnd = 1000 + random.nextInt(9000);
        return prefix + stamp + rnd;
    }

    private String nextOutboundTracking(Connection c) throws SQLException {
        String stamp = java.time.format.DateTimeFormatter.ofPattern("yyMMdd").format(now());
        for (int trial = 0; trial < 32; trial++) {
            String trk = "ZZUS" + stamp + String.format(Locale.ROOT, "%04d", random.nextInt(10000));
            if (!exists(c, "SELECT 1 FROM outbound_orders WHERE tracking_no=?", trk)) return trk;
        }
        throw new IllegalStateException("暂时无法生成唯一出站运单号");
    }

    private static String normalizeCounterPayChannel(String raw) {
        String s = trim(raw).toUpperCase(Locale.ROOT);
        if (s.isEmpty()) return "CASH";
        return switch (s) {
            case "WALLET", "WECHAT_COUNTER", "ALIPAY_COUNTER", "CAMPUS_CARD", "CASH" -> s;
            default -> throw new IllegalArgumentException("不支持的柜台收款方式：" + raw);
        };
    }

    private static String normalizeTopUpChannel(String raw) {
        String s = trim(raw).toUpperCase(Locale.ROOT);
        if (s.isEmpty()) return "CASH";
        return switch (s) {
            case "WECHAT_COUNTER", "ALIPAY_COUNTER", "CAMPUS_CARD", "CASH" -> s;
            default -> throw new IllegalArgumentException("柜台充值仅支持现金、校园一卡通、柜台微信或柜台支付宝");
        };
    }

    private static String normalizeOnlineOrCounterChannel(String raw) {
        String s = trim(raw).toUpperCase(Locale.ROOT);
        if (s.isEmpty()) return "ALIPAY_SANDBOX";
        return switch (s) {
            case "ALIPAY_SANDBOX", "WECHAT_COUNTER", "ALIPAY_COUNTER", "CAMPUS_CARD", "CASH" -> s;
            default -> throw new IllegalArgumentException("不支持的充值渠道：" + raw);
        };
    }

    private static String normalizeOutboundPayChannel(String raw) {
        String s = trim(raw).toUpperCase(Locale.ROOT);
        if (s.isEmpty()) return "WALLET";
        return switch (s) {
            case "WALLET", "ALIPAY_SANDBOX", "WECHAT_COUNTER", "ALIPAY_COUNTER", "CAMPUS_CARD", "CASH" -> s;
            default -> throw new IllegalArgumentException("不支持的寄件支付渠道：" + raw);
        };
    }

    private static String normalizeCarrier(String raw) {
        String s = text(raw, "承运快递公司", 32);
        return switch (s.toUpperCase(Locale.ROOT)) {
            case "SF" -> "顺丰速运";
            case "EMS" -> "邮政EMS";
            case "ZTO" -> "中通快递";
            case "YTO" -> "圆通快递";
            case "YD" -> "韵达快递";
            case "STO" -> "申通快递";
            default -> s;
        };
    }

    private static PaymentOrder findPaymentByTradeNo(Connection c, String outTradeNo) throws SQLException {
        return first(c, "SELECT * FROM payment_orders WHERE out_trade_no=?", StationMappers::readPaymentOrder, outTradeNo);
    }

    private static OutboundOrder findOutboundById(Connection c, long id) throws SQLException {
        return first(c, "SELECT * FROM outbound_orders WHERE id=?", StationMappers::readOutboundOrder, id);
    }

    private static OutboundOrder findOutboundByNo(Connection c, String orderNo) throws SQLException {
        return first(c, "SELECT * FROM outbound_orders WHERE order_no=?", StationMappers::readOutboundOrder, orderNo);
    }

    private static ParcelCase findOpenCase(Connection c, long parcelId) throws SQLException {
        return first(c, """
            SELECT pc.*, p.tracking, p.student_id
            FROM parcel_cases pc
            JOIN parcels p ON p.id = pc.parcel_id
            WHERE pc.live_parcel_id=?
            """, StationMappers::readParcelCase, parcelId);
    }

    private static ParcelCase findCaseById(Connection c, long caseId) throws SQLException {
        return first(c, """
            SELECT pc.*, p.tracking, p.student_id
            FROM parcel_cases pc
            JOIN parcels p ON p.id = pc.parcel_id
            WHERE pc.id=?
            """, StationMappers::readParcelCase, caseId);
    }

    private String newCode(Connection c) throws SQLException {
        for (int trial = 0; trial < 32; trial++) {
            String code = Integer.toString(100000 + random.nextInt(900000));
            if (!exists(c, "SELECT 1 FROM parcels WHERE live_code=?", code)) return code;
        }
        throw new IllegalStateException("暂时无法生成可用取件码，请稍后重试");
    }

    private String newHandoverCode() {
        return Integer.toString(1000 + random.nextInt(9000));
    }

    private static void notifyStudent(Connection c, String studentId, String body) throws SQLException {
        update(c, "INSERT INTO notices(student_id,body,created) VALUES(?,?,?)",
               studentId, safeClip(body, 255), Timestamp.valueOf(now()));
    }

    private static void log(Connection c, User actor, String action, String detail) throws SQLException {
        update(c, "INSERT INTO events(actor_id,action,detail,created) VALUES(?,?,?,?)",
               actor.id(), safeClip(action, 30), safeClip(detail, 255), Timestamp.valueOf(now()));
    }

    private static String safeClip(String text, int max) {
        if (text == null) return "";
        return text.length() <= max ? text : text.substring(0, Math.max(0, max - 1)) + "…";
    }

    @FunctionalInterface
    private interface Work<T> { T perform(Connection connection) throws SQLException; }

    private void verifySessionAndRole(User actor, String... roles) {
        as(actor, false, c -> null, roles);
    }

    private <T> T as(User actor, boolean write, Work<T> work, String... roles) {
        int expectedPwVersion = -1;
        synchronized (sessions) {
            if (actor != null) {
                for (SessionEntry entry : sessions) {
                    if (entry.ref.get() == actor) {
                        expectedPwVersion = entry.pwVersion;
                        break;
                    }
                }
            }
        }
        require(expectedPwVersion >= 0, "请先登录");
        final int sessionPwVer = expectedPwVersion;
        return transaction(write, c -> {
            UserWithVersion current = findUserWithVersion(c, actor.id());
            require(current != null && current.user().active() && current.user().role().equals(actor.role()), "账号状态已变化，请重新登录");
            require(current.pwVersion() == sessionPwVer, "密码或账号安全状态已在其他终端变更，请重新登录");
            require(roles.length == 0 || Arrays.asList(roles).contains(current.user().role()), "当前账号无权执行此操作");
            return work.perform(c);
        });
    }

    /**
     * 单站点写事务先锁住同一条记录，使两台终端不能同时分配同一货位或重复出库。
     * 唯一键 live_slot、live_code、live_parcel_id 和条件更新再提供数据库级保障。读取快照不占用写锁。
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
                if (write) dataVersion.incrementAndGet();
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
        return first(c, "SELECT id,name,role,phone,email,active,wallet_cents FROM users WHERE LOWER(id)=LOWER(?)",
                     StationMappers::readUser, id);
    }

    private static UserWithVersion findUserWithVersion(Connection c, String id) throws SQLException {
        return first(c, "SELECT id,name,role,phone,email,active,wallet_cents,pw_version FROM users WHERE LOWER(id)=LOWER(?)",
                     r -> new UserWithVersion(readUser(r), r.getInt("pw_version")), id);
    }

    private static User activeStudent(Connection c, String id) throws SQLException {
        User user = findUser(c, id);
        require(user != null && user.active() && user.role().equals("STUDENT"), "学号不存在或学生账号已停用");
        return user;
    }

    private static Kind findKind(Connection c, String type) throws SQLException {
        return first(c, "SELECT * FROM kinds WHERE id=?", StationMappers::readKind, type);
    }

    private static Parcel byTracking(Connection c, String tracking) throws SQLException {
        return first(c, "SELECT * FROM parcels WHERE tracking=?", StationMappers::readParcel, tracking);
    }

    private static Delegation findActiveDelegation(Connection c, long parcelId, User viewer) throws SQLException {
        return first(c, """
            SELECT d.*, p.tracking, uo.phone AS owner_phone, ud.phone AS delegate_phone
            FROM delegations d
            JOIN parcels p ON p.id = d.parcel_id
            JOIN users uo ON uo.id = d.owner_id
            JOIN users ud ON ud.id = d.delegate_id
            WHERE d.live_parcel_id=?
            """, r -> readDelegationFor(r, viewer), parcelId);
    }

    /** 服务端内部校验用（读取含原始 handover_code 的未脱敏记录）。 */
    private static Delegation findActiveDelegationRaw(Connection c, long parcelId) throws SQLException {
        return first(c, """
            SELECT d.*, p.tracking, uo.phone AS owner_phone, ud.phone AS delegate_phone
            FROM delegations d
            JOIN parcels p ON p.id = d.parcel_id
            JOIN users uo ON uo.id = d.owner_id
            JOIN users ud ON ud.id = d.delegate_id
            WHERE d.live_parcel_id=?
            """, r -> readDelegationFor(r, null), parcelId);
    }

    private static Delegation findDelegationById(Connection c, long delegationId, User viewer) throws SQLException {
        return first(c, """
            SELECT d.*, p.tracking, uo.phone AS owner_phone, ud.phone AS delegate_phone
            FROM delegations d
            JOIN parcels p ON p.id = d.parcel_id
            JOIN users uo ON uo.id = d.owner_id
            JOIN users ud ON ud.id = d.delegate_id
            WHERE d.id=?
            """, r -> readDelegationFor(r, viewer), delegationId);
    }

    private static boolean exists(Connection c, String sql, Object... args) throws SQLException {
        return first(c, sql, r -> true, args) != null;
    }

    /** 通过二进制文件魔数校验真实图片类型（JPG / PNG / WebP），杜绝伪造后缀注入脚本。 */
    static String detectImageMime(byte[] data) {
        if (data == null || data.length < 12) return null;
        if ((data[0] & 0xFF) == 0xFF && (data[1] & 0xFF) == 0xD8 && (data[2] & 0xFF) == 0xFF) {
            return "image/jpeg";
        }
        if ((data[0] & 0xFF) == 0x89 && data[1] == 0x50 && data[2] == 0x4E && data[3] == 0x47
                && data[4] == 0x0D && data[5] == 0x0A && data[6] == 0x1A && data[7] == 0x0A) {
            return "image/png";
        }
        if (data[0] == 'R' && data[1] == 'I' && data[2] == 'F' && data[3] == 'F'
                && data[8] == 'W' && data[9] == 'E' && data[10] == 'B' && data[11] == 'P') {
            return "image/webp";
        }
        return null;
    }

    private static String sha256Hex(byte[] data) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(data);
            StringBuilder sb = new StringBuilder(digest.length * 2);
            for (byte b : digest) sb.append(String.format(Locale.ROOT, "%02x", b));
            return sb.toString();
        } catch (Exception e) {
            throw new IllegalStateException("无法计算照片存证指纹", e);
        }
    }

    private static String normalizeDeliveryMode(String raw) {
        String s = trim(raw).toUpperCase(Locale.ROOT);
        if (s.isEmpty() || "DROP_OFF".equals(s)) return "DROP_OFF";
        if ("FACE_TO_FACE".equals(s)) return "FACE_TO_FACE";
        throw new IllegalArgumentException("交付方式仅支持放至指定地点（DROP_OFF）或当面交接（FACE_TO_FACE）");
    }

    private static String optionalText(String input, String field, int max) {
        String value = trim(input);
        if (value.isEmpty()) return "";
        require(value.length() <= max, field + "不能超过 " + max + " 个字符");
        require(value.codePoints().noneMatch(Character::isISOControl), field + "不能包含控制字符");
        return value;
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

    private static String validateEmail(String raw) {
        String value = trim(raw);
        if (value.isEmpty()) return "";
        require(value.length() <= 120, "提醒邮箱不能超过 120 个字符");
        require(value.codePoints().noneMatch(Character::isISOControl), "提醒邮箱不能包含控制字符");
        require(value.matches("^[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}$"), "邮箱格式不正确，例如 1265466664@qq.com");
        return value;
    }

    private static String validateEmailRequired(String raw, String field) {
        String value = validateEmail(raw);
        require(!value.isEmpty(), "请填写" + field);
        return value;
    }

    private static void validatePassword(String password) {
        require(password != null && !password.isBlank() && password.length() >= 6 && password.length() <= 64,
                "密码应为 6 至 64 个字符，不能全为空格");
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new IllegalArgumentException(message);
    }
}
