package station;

import java.time.Clock;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Locale;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 按账号维度的登录防爆破守卫（纯内存并发安全，可注入 Clock 便于单元测试）。
 * 默认策略：5 分钟滑动窗口内连续密码错误达 5 次，锁定该账号 5 分钟；登录成功即清零。
 */
final class LoginGuard {
    static final int MAX_FAILURES = 5;
    static final long WINDOW_MS = 5L * 60_000L;
    static final long LOCK_MS = 5L * 60_000L;

    private static final class AccountState {
        final Deque<Long> failureTimes = new ArrayDeque<>();
        long lockedUntilMs = 0L;
    }

    private final Clock clock;
    private final ConcurrentHashMap<String, AccountState> states = new ConcurrentHashMap<>();

    LoginGuard(Clock clock) {
        this.clock = clock == null ? Clock.systemDefaultZone() : clock;
    }

    /** 校验该账号当前是否处于连续输错锁定状态，锁定中则抛出明确提示。 */
    void checkAllowed(String rawAccountId) {
        String key = normalize(rawAccountId);
        if (key.isEmpty()) return;
        AccountState st = states.get(key);
        if (st == null) return;
        long now = clock.millis();
        synchronized (st) {
            if (st.lockedUntilMs > now) {
                long remSec = Math.max(1L, (st.lockedUntilMs - now + 999L) / 1000L);
                long min = remSec / 60L;
                long sec = remSec % 60L;
                String span = min > 0 ? (min + " 分 " + sec + " 秒") : (sec + " 秒");
                throw new IllegalArgumentException("该账号连续密码错误过多，已临时锁定，请 " + span + " 后再试");
            }
            if (st.lockedUntilMs > 0L && st.lockedUntilMs <= now) {
                st.lockedUntilMs = 0L;
                st.failureTimes.clear();
            }
        }
    }

    /** 记录一次认证失败；达到阈值立即触发锁定并提示剩余锁定时间。 */
    void recordFailure(String rawAccountId) {
        String key = normalize(rawAccountId);
        if (key.isEmpty()) return;
        long now = clock.millis();
        AccountState st = states.computeIfAbsent(key, k -> new AccountState());
        synchronized (st) {
            while (!st.failureTimes.isEmpty() && now - st.failureTimes.peekFirst() > WINDOW_MS) {
                st.failureTimes.pollFirst();
            }
            st.failureTimes.addLast(now);
            if (st.failureTimes.size() >= MAX_FAILURES) {
                st.lockedUntilMs = now + LOCK_MS;
                st.failureTimes.clear();
            }
        }
        pruneIfNeeded(now);
    }

    /** 登录成功后立即清空该账号的失败计数与锁定状态。 */
    void recordSuccess(String rawAccountId) {
        String key = normalize(rawAccountId);
        if (!key.isEmpty()) {
            states.remove(key);
        }
    }

    /** 返回账号当前剩余锁定秒数（0 表示未锁定）。 */
    long lockedRemainingSeconds(String rawAccountId) {
        String key = normalize(rawAccountId);
        AccountState st = states.get(key);
        if (st == null) return 0L;
        long now = clock.millis();
        synchronized (st) {
            return st.lockedUntilMs > now ? Math.max(1L, (st.lockedUntilMs - now + 999L) / 1000L) : 0L;
        }
    }

    private void pruneIfNeeded(long now) {
        if (states.size() <= 512) return;
        states.entrySet().removeIf(e -> {
            AccountState st = e.getValue();
            synchronized (st) {
                if (st.lockedUntilMs > now) return false;
                while (!st.failureTimes.isEmpty() && now - st.failureTimes.peekFirst() > WINDOW_MS) {
                    st.failureTimes.pollFirst();
                }
                return st.failureTimes.isEmpty();
            }
        });
    }

    private static String normalize(String raw) {
        return raw == null ? "" : raw.strip().toLowerCase(Locale.ROOT);
    }
}
