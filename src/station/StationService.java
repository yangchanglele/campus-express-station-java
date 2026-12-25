package station;

import java.io.IOException;
import java.lang.ref.WeakReference;
import java.math.BigDecimal;
import java.security.SecureRandom;
import java.sql.*;
import java.time.LocalDateTime;
import java.util.*;

import station.Models.*;
import static station.Sql.*;

/**
 * 窗口、Web 端和测试共用的业务入口。权限校验、规则判断、写库事务与异步 QQ 邮箱提醒在此收口，
 * 不依赖界面是否隐藏了按钮，也不相信界面上一次加载的库存和费用。
 */
public final class StationService implements AutoCloseable {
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

    private final Db db;
    private final SlotStrategy allocation;
    private final FeePolicy fees;
    private final MailTransport mailTransport;
    private volatile MailConfig mailConfig;
    private final ExpiryReminderEngine reminderEngine;
    private final EmailVerificationService verification;
    private final SecureRandom random = new SecureRandom();
    private final List<WeakReference<User>> sessions = new ArrayList<>();

    public StationService(Db db) {
        this(db, new LeastLoadedZone(), new StartedDayFee(), new QqSmtpTransport(), MailConfig.fromEnvironment(), new EmailVerificationService());
    }

    public StationService(Db db, SlotStrategy allocation, FeePolicy fees) {
        this(db, allocation, fees, new QqSmtpTransport(), MailConfig.fromEnvironment(), new EmailVerificationService());
    }

    public StationService(Db db, SlotStrategy allocation, FeePolicy fees,
                          MailTransport mailTransport, MailConfig mailConfig) {
        this(db, allocation, fees, mailTransport, mailConfig, new EmailVerificationService());
    }

    StationService(Db db, SlotStrategy allocation, FeePolicy fees,
                   MailTransport mailTransport, MailConfig mailConfig,
                   EmailVerificationService verification) {
        this.db = Objects.requireNonNull(db);
        this.allocation = Objects.requireNonNull(allocation);
        this.fees = Objects.requireNonNull(fees);
        this.mailTransport = Objects.requireNonNull(mailTransport);
        this.mailConfig = Objects.requireNonNull(mailConfig);
        this.verification = Objects.requireNonNull(verification);
        this.reminderEngine = new ExpiryReminderEngine(this, this.mailTransport);
        if (this.mailConfig.autoEnabled() && this.mailConfig.isConfigured()) {
            this.reminderEngine.start();
        }
    }

    /** 界面预估与柜台结算共用同一策略实例，替换 FeePolicy 时无需改动界面代码。 */
    public int estimateFee(Parcel parcel, LocalDateTime now) {
        Objects.requireNonNull(parcel, "包裹记录不能为空");
        Objects.requireNonNull(now, "计算时刻不能为空");
        return parcel.fee(now, fees);
    }

    public SlotStrategy slotStrategy() { return allocation; }
    public FeePolicy feePolicy() { return fees; }
    public MailConfig getMailConfig() { return mailConfig; }
    public ExpiryReminderEngine.EngineStatus reminderEngineStatus() { return reminderEngine.status(); }

    public void startReminderDaemon() { reminderEngine.start(); }

    @Override
    public void close() {
        reminderEngine.close();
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

    /** User 是值对象。必须用引用相等区分登录凭证和通讯录中内容相同的普通记录。 */
    public User login(String id, String password) {
        String loginId = text(id, "账号", 32);
        require(password != null && !password.isBlank(), "请输入密码");
        User user = transaction(false, c -> {
            User found = first(c, "SELECT id,name,role,phone,email,active,pwd FROM users WHERE LOWER(id)=LOWER(?)",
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
            update(c, "UPDATE users SET pwd=? WHERE id=?", hash, target.id());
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
            List<User> users = student
                ? list(c, """
                    SELECT id,name,role,
                           CASE WHEN id=? THEN phone ELSE '' END AS phone,
                           CASE WHEN id=? THEN email ELSE '' END AS email,
                           active
                    FROM users WHERE active=TRUE AND role='STUDENT' ORDER BY id
                    """, StationService::readUser, actor.id(), actor.id())
                : list(c, "SELECT id,name,role,phone,email,active FROM users ORDER BY id", StationService::readUser);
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
            List<EmailReminder> reminders = student
                ? list(c, "SELECT * FROM email_reminders WHERE student_id=? ORDER BY sent_at DESC,id DESC",
                       StationService::readEmailReminder, actor.id())
                : list(c, "SELECT * FROM email_reminders ORDER BY sent_at DESC,id DESC",
                       StationService::readEmailReminder);
            return new Snapshot(users, kinds, slots, parcels, notices, events, reminders, now());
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
                }
                update(c, "UPDATE users SET name=?,phone=?,email=?,active=? WHERE id=?",
                       name, phone, email, student.active(), id);
                if (reset) update(c, "UPDATE users SET pwd=? WHERE id=?", Passwords.hash(password), id);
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
                if (reset) update(c, "UPDATE users SET pwd=? WHERE id=?", Passwords.hash(password), id);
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
                    StationService::readParcel);
            if (waiting.isEmpty()) return List.of();

            Map<String, User> userMap = new HashMap<>();
            for (User u : list(c, "SELECT id,name,role,phone,email,active FROM users", StationService::readUser)) {
                userMap.put(u.id(), u);
            }
            Map<String, Kind> kindMap = new HashMap<>();
            for (Kind k : list(c, "SELECT * FROM kinds", StationService::readKind)) {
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
            Parcel p = first(c, "SELECT * FROM parcels WHERE id=?", StationService::readParcel, parcelId);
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
                    StationService::readEmailReminder, parcelId);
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

    /** 柜台快捷核销检索：按 6 位有效取件码或运单号秒级定位待取包裹（命中 live_code / tracking 唯一索引）。 */
    public Parcel lookupWaitingParcel(User actor, String rawQuery) {
        String q = text(rawQuery, "取件码或运单号", 40);
        return as(actor, false, c -> {
            Parcel found = null;
            if (q.matches("[0-9]{6}")) {
                found = first(c, "SELECT * FROM parcels WHERE live_code=?", StationService::readParcel, q);
            }
            if (found == null) {
                found = first(c, "SELECT * FROM parcels WHERE UPPER(tracking)=? AND picked IS NULL",
                        StationService::readParcel, q.toUpperCase(Locale.ROOT));
            }
            require(found != null && found.waiting(), "未找到匹配的在库包裹，请核对 6 位取件码或运单号");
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
            Parcel parcel = first(c, "SELECT * FROM parcels WHERE id=?", StationService::readParcel, parcelId);
            require(parcel != null, "未找到对应包裹记录");
            require(parcel.waiting(), "该包裹已出库，无法移库换位");
            require(!parcel.slotId().equalsIgnoreCase(targetId), "包裹已在该货位上，无需重复移库");
            Slot target = first(c, "SELECT * FROM slots WHERE id=?", StationService::readSlot, targetId);
            require(target != null && target.active(), "目标货位不存在或已停用");
            Kind parcelKind = findKind(c, parcel.kindId());
            require(target.kindId().equals(parcel.kindId()),
                    "目标货位适用类型与包裹类型不一致（该包裹须存放于" + (parcelKind == null ? parcel.kindId() : parcelKind.name()) + "货位）");
            require(!exists(c, "SELECT 1 FROM parcels WHERE live_slot=?", target.id()), "目标货位当前已被占用，请选择空闲货位");

            int changed = update(c, "UPDATE parcels SET slot_id=?,live_slot=? WHERE id=? AND picked IS NULL",
                    target.id(), target.id(), parcel.id());
            require(changed == 1, "包裹状态已变化，请刷新");
            String body = "包裹 " + parcel.tracking() + " 已由货位 " + parcel.slotId() + " 移库至 " + target.id()
                    + "（" + finalReason + "），原取件码 " + parcel.code() + " 不变。";
            notifyStudent(c, parcel.studentId(), body);
            if (parcel.delegateId() != null) notifyStudent(c, parcel.delegateId(), body);
            log(c, actor, "移库换位", parcel.tracking() + " · " + parcel.slotId() + " → " + target.id() + " · " + finalReason);
            return first(c, "SELECT * FROM parcels WHERE id=?", StationService::readParcel, parcel.id());
        }, "ADMIN", "STAFF");
    }

    /** 管理员/站员主动发布站内通知（支持 ALL 全员广播或指定学号定向提醒）。 */
    public int publishNotice(User actor, String rawTargetStudentId, String rawBody) {
        String body = text(rawBody, "通知内容", 240);
        String target = trim(rawTargetStudentId);
        boolean broadcast = target.isEmpty() || "ALL".equalsIgnoreCase(target);
        String snippet = body.length() > 48 ? body.substring(0, 48) + "…" : body;
        return as(actor, true, c -> {
            if (broadcast) {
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

    /** 受托人主动退回代取委托：解除代取关系并立即轮换 6 位取件码，防旧凭证继续使用。 */
    public void declineDelegation(User actor, long parcelId) {
        as(actor, true, c -> {
            Parcel parcel = first(c, "SELECT * FROM parcels WHERE id=? AND delegate_id=?",
                                  StationService::readParcel, parcelId, actor.id());
            require(parcel != null, "只能退回委托给本人的待取包裹");
            require(parcel.waiting(), "该包裹已出库，无法退回委托");
            String nextCode = newCode(c);
            int changed = update(c, "UPDATE parcels SET delegate_id=NULL,code=?,live_code=? WHERE id=? AND picked IS NULL",
                                 nextCode, nextCode, parcelId);
            require(changed == 1, "包裹状态已变化，请刷新");
            notifyStudent(c, parcel.studentId(),
                    "受托人 " + actor.id() + " 已退回包裹 " + parcel.tracking()
                    + " 的代取委托，取件码已自动更新为 " + nextCode + "，请本人领取或改派他人。");
            notifyStudent(c, actor.id(),
                    "您已退回 " + parcel.studentId() + " 委托的包裹 " + parcel.tracking() + "，原取件码已失效。");
            log(c, actor, "退回委托", parcel.tracking() + " · " + actor.id() + " → 本人领取");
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

    private void verifySessionAndRole(User actor, String... roles) {
        as(actor, false, c -> null, roles);
    }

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
        return first(c, "SELECT id,name,role,phone,email,active FROM users WHERE LOWER(id)=LOWER(?)",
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
                        r.getString("phone"), r.getString("email"), r.getBoolean("active"));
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

    private static EmailReminder readEmailReminder(ResultSet r) throws SQLException {
        return new EmailReminder(r.getLong("id"), r.getLong("parcel_id"), r.getString("tracking"),
                                 r.getString("student_id"), r.getString("recipient_email"),
                                 r.getString("stage"), r.getString("status"),
                                 r.getString("detail"), time(r, "sent_at"));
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
