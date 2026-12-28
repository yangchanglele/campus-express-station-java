package station;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 纯 JDK 零依赖轻量数据库连接池与配置封装（无第三方连接池框架）。
 * <p>
 * 特性：
 * 1) 基于有界 {@link ArrayBlockingQueue} 缓存健康空闲连接（默认上限 16），消除云端 MySQL 短连接 TCP/TLS 建连握手开销；
 * 2) 空闲队列为空时即时直建连接，确保 32 线程高并发压测永不阻塞死锁；
 * 3) 动态代理拦截 {@link Connection#close()} 自动重置 autoCommit 并归还池中，双次 close 幂等防重入；
 * 4) 超时空闲（> 5 min）自动淘汰，复用间隔超 15 秒执行 {@code isValid(2)} 探活防断连。
 */
public final class Db implements AutoCloseable {
    private static final int MAX_IDLE = 16;
    private static final long MAX_IDLE_MS = 5L * 60_000L;
    private static final long VALIDATE_AFTER_MS = 15_000L;

    public record PoolStats(int idleCount, long borrowedTotal, long reusedTotal, long createdTotal) {}

    private record Pooled(Connection raw, long returnedAtMs) {}

    private final String url, user, password;
    private final boolean poolingEnabled;
    private final ArrayBlockingQueue<Pooled> idle = new ArrayBlockingQueue<>(MAX_IDLE);
    private final AtomicLong borrowedTotal = new AtomicLong();
    private final AtomicLong reusedTotal = new AtomicLong();
    private final AtomicLong createdTotal = new AtomicLong();

    Db(String url, String user, String password) {
        this(url, user, password, true);
    }

    Db(String url, String user, String password, boolean poolingEnabled) {
        this.url = url;
        this.user = user;
        this.password = password;
        this.poolingEnabled = poolingEnabled;
    }

    Connection open() throws SQLException {
        borrowedTotal.incrementAndGet();
        if (!poolingEnabled) {
            createdTotal.incrementAndGet();
            return DriverManager.getConnection(url, user, password);
        }
        long now = System.currentTimeMillis();
        Pooled candidate;
        while ((candidate = idle.poll()) != null) {
            if (isHealthy(candidate, now)) {
                reusedTotal.incrementAndGet();
                return wrap(candidate.raw());
            }
            closeQuietly(candidate.raw());
        }
        Connection fresh = DriverManager.getConnection(url, user, password);
        createdTotal.incrementAndGet();
        return wrap(fresh);
    }

    public PoolStats poolStats() {
        return new PoolStats(idle.size(), borrowedTotal.get(), reusedTotal.get(), createdTotal.get());
    }

    /** 清空当前空闲连接池并释放底层物理连接（后续若再调用 open() 仍可平滑按需重建）。 */
    public void drainIdle() {
        Pooled p;
        while ((p = idle.poll()) != null) {
            closeQuietly(p.raw());
        }
    }

    @Override
    public void close() {
        drainIdle();
    }

    private boolean isHealthy(Pooled p, long now) {
        Connection raw = p.raw();
        try {
            if (raw.isClosed()) return false;
            long age = now - p.returnedAtMs();
            if (age > MAX_IDLE_MS) return false;
            if (age > VALIDATE_AFTER_MS && !raw.isValid(2)) return false;
            return true;
        } catch (SQLException e) {
            return false;
        }
    }

    private Connection wrap(Connection raw) {
        AtomicBoolean released = new AtomicBoolean(false);
        return (Connection) Proxy.newProxyInstance(
                Connection.class.getClassLoader(),
                new Class<?>[]{Connection.class},
                (proxy, method, args) -> {
                    String name = method.getName();
                    if ("close".equals(name) && (args == null || args.length == 0)) {
                        if (released.compareAndSet(false, true)) {
                            recycle(raw);
                        }
                        return null;
                    }
                    if ("isClosed".equals(name) && (args == null || args.length == 0)) {
                        return released.get() || raw.isClosed();
                    }
                    if ("equals".equals(name) && args != null && args.length == 1) {
                        return proxy == args[0];
                    }
                    if ("hashCode".equals(name) && (args == null || args.length == 0)) {
                        return System.identityHashCode(proxy);
                    }
                    if ("toString".equals(name) && (args == null || args.length == 0)) {
                        return "PooledConnection(" + raw + ")";
                    }
                    if (released.get()) {
                        throw new SQLException("Connection already closed");
                    }
                    try {
                        return method.invoke(raw, args);
                    } catch (InvocationTargetException ite) {
                        throw ite.getCause();
                    }
                });
    }

    private void recycle(Connection raw) {
        try {
            if (raw.isClosed()) return;
            if (!raw.getAutoCommit()) {
                try { raw.rollback(); } catch (SQLException ignored) {}
                raw.setAutoCommit(true);
            }
            if (raw.isReadOnly()) {
                raw.setReadOnly(false);
            }
            if (!idle.offer(new Pooled(raw, System.currentTimeMillis()))) {
                closeQuietly(raw);
            }
        } catch (SQLException e) {
            closeQuietly(raw);
        }
    }

    private static void closeQuietly(Connection c) {
        try { if (c != null && !c.isClosed()) c.close(); } catch (SQLException ignored) {}
    }

    static Db local() {
        return new Db("jdbc:h2:file:./data/station;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=10;LOCK_TIMEOUT=10000", "sa", "");
    }
}
