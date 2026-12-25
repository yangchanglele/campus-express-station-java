package station;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.function.LongSupplier;

/**
 * 基于内存 TTL 与常量时间比对的邮箱 6 位一次性验证码服务（纯 JDK 17，零外部依赖）。
 * 同时服务「新同学注册」与「学生邮箱找回密码」，提供重发冷却、每小时频控、试错上限销毁与有界容量回收。
 */
final class EmailVerificationService {
    enum Purpose {
        REGISTER("新同学注册"),
        RESET_PASSWORD("找回登录口令");

        private final String label;
        Purpose(String label) { this.label = label; }
        String label() { return label; }
    }

    static final int DEFAULT_TTL_SECONDS = 300;
    static final int DEFAULT_COOLDOWN_SECONDS = 60;
    static final int DEFAULT_MAX_ATTEMPTS = 5;
    static final int DEFAULT_MAX_PER_HOUR = 10;
    private static final int MAX_ACTIVE_ENTRIES = 512;
    private static final long ONE_HOUR_MS = 3_600_000L;

    record IssuedCode(String key, String emailKey, String code, long issuedAtMs, int ttlSeconds, int cooldownSeconds) {}

    private static final class Challenge {
        final String code;
        final long issuedAtMs;
        final long expiresAtMs;
        int remainingAttempts;

        Challenge(String code, long issuedAtMs, long expiresAtMs, int maxAttempts) {
            this.code = code;
            this.issuedAtMs = issuedAtMs;
            this.expiresAtMs = expiresAtMs;
            this.remainingAttempts = maxAttempts;
        }
    }

    private final SecureRandom random = new SecureRandom();
    private final LongSupplier clockMs;
    private final int ttlSeconds;
    private final int cooldownSeconds;
    private final int maxAttempts;
    private final int maxPerHour;

    private final Map<String, Challenge> challenges = new HashMap<>();
    private final Map<String, Deque<Long>> hourlySends = new HashMap<>();

    EmailVerificationService() {
        this(System::currentTimeMillis, DEFAULT_TTL_SECONDS, DEFAULT_COOLDOWN_SECONDS, DEFAULT_MAX_ATTEMPTS, DEFAULT_MAX_PER_HOUR);
    }

    EmailVerificationService(LongSupplier clockMs, int ttlSeconds, int cooldownSeconds, int maxAttempts, int maxPerHour) {
        this.clockMs = Objects.requireNonNull(clockMs);
        this.ttlSeconds = Math.max(10, ttlSeconds);
        this.cooldownSeconds = Math.max(0, cooldownSeconds);
        this.maxAttempts = Math.max(1, maxAttempts);
        this.maxPerHour = Math.max(1, maxPerHour);
    }

    synchronized IssuedCode issue(Purpose purpose, String accountId, String email) {
        long now = clockMs.getAsLong();
        pruneLocked(now);

        String key = buildKey(purpose, accountId, email);
        String emailKey = normalize(email);

        Challenge existing = challenges.get(key);
        if (existing != null && cooldownSeconds > 0) {
            long elapsedSec = (now - existing.issuedAtMs) / 1000L;
            if (elapsedSec < cooldownSeconds) {
                long remain = cooldownSeconds - elapsedSec;
                throw new IllegalStateException("验证码发送过于频繁，请 " + remain + " 秒后再试");
            }
        }

        Deque<Long> history = hourlySends.computeIfAbsent(emailKey, k -> new ArrayDeque<>());
        while (!history.isEmpty() && now - history.peekFirst() >= ONE_HOUR_MS) {
            history.removeFirst();
        }
        if (history.size() >= maxPerHour) {
            throw new IllegalStateException("该邮箱近 1 小时发送验证码次数已达上限，请稍后再试");
        }

        if (challenges.size() >= MAX_ACTIVE_ENTRIES && !challenges.containsKey(key)) {
            evictOldestLocked();
        }

        String code = Integer.toString(100000 + random.nextInt(900000));
        challenges.put(key, new Challenge(code, now, now + ttlSeconds * 1000L, maxAttempts));
        history.addLast(now);
        return new IssuedCode(key, emailKey, code, now, ttlSeconds, cooldownSeconds);
    }

    /** 若外部 SMTP 投递失败，回滚刚刚占用的验证码与冷却配额，避免用户因瞬时网络抖动被迫空等 60 秒。 */
    synchronized void rollback(IssuedCode issued) {
        if (issued == null) return;
        Challenge cur = challenges.get(issued.key());
        if (cur != null && cur.issuedAtMs == issued.issuedAtMs) {
            challenges.remove(issued.key());
        }
        Deque<Long> history = hourlySends.get(issued.emailKey());
        if (history != null && !history.isEmpty() && history.peekLast() == issued.issuedAtMs) {
            history.removeLast();
            if (history.isEmpty()) hourlySends.remove(issued.emailKey());
        }
    }

    /** 校验一次性 6 位验证码：通过即刻销毁，输错累计达上限立即作废防爆破。 */
    synchronized void verifyAndConsume(Purpose purpose, String accountId, String email, String submittedCode) {
        String clean = submittedCode == null ? "" : submittedCode.strip();
        if (!clean.matches("[0-9]{6}")) {
            throw new IllegalArgumentException("请输入 6 位数字邮箱验证码");
        }
        long now = clockMs.getAsLong();
        pruneLocked(now);

        String key = buildKey(purpose, accountId, email);
        Challenge challenge = challenges.get(key);
        if (challenge == null || now > challenge.expiresAtMs) {
            challenges.remove(key);
            throw new IllegalArgumentException("邮箱验证码不存在或已过期，请重新获取");
        }
        boolean matched = MessageDigest.isEqual(
                challenge.code.getBytes(StandardCharsets.UTF_8),
                clean.getBytes(StandardCharsets.UTF_8));
        if (!matched) {
            challenge.remainingAttempts--;
            if (challenge.remainingAttempts <= 0) {
                challenges.remove(key);
                throw new IllegalArgumentException("验证码连续输错次数过多，已失效，请重新获取");
            }
            throw new IllegalArgumentException("邮箱验证码不正确，还可尝试 " + challenge.remainingAttempts + " 次");
        }
        challenges.remove(key);
    }

    private static String buildKey(Purpose purpose, String accountId, String email) {
        return purpose.name() + "|" + normalize(accountId) + "|" + normalize(email);
    }

    private static String normalize(String s) {
        return s == null ? "" : s.strip().toLowerCase(Locale.ROOT);
    }

    private void pruneLocked(long now) {
        challenges.entrySet().removeIf(e -> now > e.getValue().expiresAtMs);
        Iterator<Map.Entry<String, Deque<Long>>> it = hourlySends.entrySet().iterator();
        while (it.hasNext()) {
            Deque<Long> q = it.next().getValue();
            while (!q.isEmpty() && now - q.peekFirst() >= ONE_HOUR_MS) {
                q.removeFirst();
            }
            if (q.isEmpty()) it.remove();
        }
    }

    private void evictOldestLocked() {
        String oldestKey = null;
        long oldestTs = Long.MAX_VALUE;
        for (Map.Entry<String, Challenge> e : challenges.entrySet()) {
            if (e.getValue().issuedAtMs < oldestTs) {
                oldestTs = e.getValue().issuedAtMs;
                oldestKey = e.getKey();
            }
        }
        if (oldestKey != null) challenges.remove(oldestKey);
    }
}
