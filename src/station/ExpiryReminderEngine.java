package station;

import station.Models.EmailReminder;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 到期包裹 QQ 邮箱异步提醒引擎（Java Core 多线程 + wait/notifyAll 生产者-消费者模型）。
 *
 * 架构要点：
 * 1. 慢速 SMTPS 网络 I/O 与数据库写事务、Swing EDT、HTTP 工作线程彻底解耦；
 * 2. 内部有界缓冲区 ReminderQueue 显式采用 synchronized + while + wait() + notifyAll()
 *    经典管程通信机制，防范虚假唤醒并实现背压控制；
 * 3. ScannerThread（定时/按需生产者）与 DispatcherThread（异步 I/O 消费者）均继承 Java 原生 Thread，
 *    通过 JVM Thread.State 可实时观测 NEW / RUNNABLE / WAITING / TIMED_WAITING / TERMINATED 状态转换。
 */
public final class ExpiryReminderEngine implements AutoCloseable {

    /** 单条邮件投递任务，支持通过可选 CountDownLatch 将异步投递结果回传给触发方。 */
    public record ReminderTask(
            String actorId,
            StationService.ReminderCandidate candidate,
            String recipientEmail,
            boolean dedupe,
            CountDownLatch completion,
            List<EmailReminder> sink) {}

    /** 运行期线程与队列可观测快照（用于桌面/Web 监控与答辩演示）。 */
    public record EngineStatus(
            boolean running,
            String scannerState,
            String dispatcherState,
            int queuedNow,
            int capacity,
            int totalEnqueued,
            int totalSent,
            int totalFailed,
            int totalSkipped) {}

    /**
     * 基于 Java 内置对象监视器（Monitor）的有界生产者-消费者队列。
     * 展示 wait() / notifyAll() 线程间协作与循环条件检查（Guarded Suspension）。
     */
    public static final class ReminderQueue {
        private final ArrayDeque<ReminderTask> buffer = new ArrayDeque<>();
        private final int capacity;
        private boolean closed;

        public ReminderQueue(int capacity) {
            if (capacity <= 0) throw new IllegalArgumentException("队列容量必须为正整数");
            this.capacity = capacity;
        }

        public synchronized boolean put(ReminderTask task) throws InterruptedException {
            Objects.requireNonNull(task, "提醒任务不能为空");
            while (buffer.size() >= capacity && !closed) {
                wait(); // 缓冲区满：生产者进入 WAITING 状态并释放监视器锁
            }
            if (closed) return false;
            buffer.addLast(task);
            notifyAll(); // 唤醒正在等待消费的投递线程
            return true;
        }

        public synchronized ReminderTask take() throws InterruptedException {
            while (buffer.isEmpty() && !closed) {
                wait(); // 缓冲区空：消费者进入 WAITING 状态并释放监视器锁
            }
            if (buffer.isEmpty()) return null;
            ReminderTask item = buffer.removeFirst();
            notifyAll(); // 唤醒可能因满队阻塞的生产者线程
            return item;
        }

        public synchronized void close() {
            closed = true;
            notifyAll();
        }

        public synchronized int size() { return buffer.size(); }
        public int capacity() { return capacity; }
        public synchronized boolean isClosed() { return closed; }
    }

    private final StationService service;
    private final MailTransport transport;
    private final ReminderQueue queue;
    private final Object scanLock = new Object();
    private boolean scanRequested;
    private volatile boolean stopped;

    private final AtomicInteger totalEnqueued = new AtomicInteger();
    private final AtomicInteger totalSent = new AtomicInteger();
    private final AtomicInteger totalFailed = new AtomicInteger();
    private final AtomicInteger totalSkipped = new AtomicInteger();

    private final ScannerThread scannerThread;
    private final DispatcherThread dispatcherThread;

    public ExpiryReminderEngine(StationService service, MailTransport transport) {
        this(service, transport, 64);
    }

    public ExpiryReminderEngine(StationService service, MailTransport transport, int queueCapacity) {
        this.service = Objects.requireNonNull(service);
        this.transport = Objects.requireNonNull(transport);
        this.queue = new ReminderQueue(queueCapacity);
        this.scannerThread = new ScannerThread();
        this.dispatcherThread = new DispatcherThread();
    }

    public synchronized void start() {
        if (stopped) return;
        if (dispatcherThread.getState() == Thread.State.NEW) {
            dispatcherThread.start();
        }
        if (scannerThread.getState() == Thread.State.NEW) {
            scannerThread.start();
        }
    }

    /** 立即唤醒扫描线程（TIMED_WAITING -> RUNNABLE）执行一次后台到期巡检。 */
    public void triggerBackgroundScan() {
        start();
        synchronized (scanLock) {
            scanRequested = true;
            scanLock.notifyAll();
        }
    }

    /** 将一批任务投递至有界 wait/notify 队列，由消费者线程异步执行 SMTPS 发送并等待本批汇总返回。 */
    public StationService.ReminderBatchReport dispatchCandidatesAndWait(
            String actorId, List<StationService.ReminderCandidate> candidates, boolean dedupe, long timeoutSec) {
        start();
        int scanned = candidates.size();
        int skippedNoEmail = 0;
        List<StationService.ReminderCandidate> valid = new ArrayList<>();
        for (var c : candidates) {
            String mail = c.student() == null ? "" : c.student().email();
            if (mail == null || mail.isBlank()) {
                skippedNoEmail++;
                totalSkipped.incrementAndGet();
            } else {
                valid.add(c);
            }
        }
        if (valid.isEmpty()) {
            String msg = scanned == 0
                    ? "当前没有待提醒的即将超时或已超时包裹。"
                    : "扫描到 " + scanned + " 件到期/超期包裹，但对应收件学生均未登记提醒邮箱。";
            return new StationService.ReminderBatchReport(scanned, 0, 0, 0, skippedNoEmail, 0, msg);
        }

        CountDownLatch latch = new CountDownLatch(valid.size());
        List<EmailReminder> outcomes = java.util.Collections.synchronizedList(new ArrayList<>());
        int queued = 0;
        for (var c : valid) {
            try {
                boolean ok = queue.put(new ReminderTask(actorId, c, c.student().email(), dedupe, latch, outcomes));
                if (ok) {
                    queued++;
                    totalEnqueued.incrementAndGet();
                } else {
                    latch.countDown();
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                latch.countDown();
                break;
            }
        }

        try {
            latch.await(Math.max(5L, timeoutSec), TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }

        int sent = 0, failed = 0, skippedNoSmtp = 0;
        synchronized (outcomes) {
            for (EmailReminder r : outcomes) {
                switch (r.status()) {
                    case "SENT" -> sent++;
                    case "SKIPPED" -> skippedNoSmtp++;
                    default -> failed++;
                }
            }
        }
        String summary = String.format(
                "到期扫描完成：发现 %d 件，入队 %d 件，成功送达 %d 封，失败 %d 封，未填邮箱 %d 件，未配授权码跳过 %d 件。",
                scanned, queued, sent, failed, skippedNoEmail, skippedNoSmtp);
        return new StationService.ReminderBatchReport(scanned, queued, sent, failed, skippedNoEmail, skippedNoSmtp, summary);
    }

    /** 投递单件包裹的即时提醒（走同一异步消费者管程队列，隔离主线程与 I/O）。 */
    public EmailReminder dispatchSingleAndWait(
            String actorId, StationService.ReminderCandidate candidate, String recipientEmail, boolean dedupe, long timeoutSec) {
        start();
        CountDownLatch latch = new CountDownLatch(1);
        List<EmailReminder> outcomes = java.util.Collections.synchronizedList(new ArrayList<>());
        try {
            if (queue.put(new ReminderTask(actorId, candidate, recipientEmail, dedupe, latch, outcomes))) {
                totalEnqueued.incrementAndGet();
                latch.await(Math.max(5L, timeoutSec), TimeUnit.SECONDS);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        synchronized (outcomes) {
            if (!outcomes.isEmpty()) return outcomes.get(0);
        }
        throw new IllegalStateException("邮件投递线程响应超时，请稍后在邮件记录中核对状态");
    }

    public EngineStatus status() {
        return new EngineStatus(
                !stopped && dispatcherThread.isAlive(),
                scannerThread.getState().name(),
                dispatcherThread.getState().name(),
                queue.size(),
                queue.capacity(),
                totalEnqueued.get(),
                totalSent.get(),
                totalFailed.get(),
                totalSkipped.get());
    }

    @Override
    public void close() {
        stopped = true;
        queue.close();
        synchronized (scanLock) {
            scanLock.notifyAll();
        }
        scannerThread.interrupt();
        dispatcherThread.interrupt();
        try {
            scannerThread.join(1500);
            dispatcherThread.join(1500);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** 生产者线程：周期性或按需扫描到期包裹并压入有界阻塞队列。 */
    private final class ScannerThread extends Thread {
        ScannerThread() {
            super("station-reminder-scanner");
            setDaemon(true);
        }

        @Override
        public void run() {
            while (!stopped) {
                MailConfig cfg = service.getMailConfig();
                long waitMs = Math.max(10, cfg.scanIntervalSec()) * 1000L;
                boolean runNow;
                synchronized (scanLock) {
                    if (!scanRequested) {
                        try {
                            scanLock.wait(waitMs);
                        } catch (InterruptedException e) {
                            if (stopped) break;
                        }
                    }
                    runNow = scanRequested || service.getMailConfig().autoEnabled();
                    scanRequested = false;
                }
                if (stopped || !runNow) continue;
                MailConfig latest = service.getMailConfig();
                if (!latest.isConfigured()) continue;
                try {
                    List<StationService.ReminderCandidate> due = service.scanReminderCandidates(latest.leadHours());
                    for (var c : due) {
                        if (stopped) break;
                        if (c.student() == null || c.student().email().isBlank()) continue;
                        if (queue.put(new ReminderTask("admin", c, c.student().email(), true, null, null))) {
                            totalEnqueued.incrementAndGet();
                        }
                    }
                } catch (InterruptedException e) {
                    if (stopped) break;
                } catch (RuntimeException ignored) {
                    // 单轮扫描失败不终止后台守护线程，下一周期自动重试。
                }
            }
        }
    }

    /** 消费者线程：从 wait/notify 队列取任务并执行慢速 QQ 邮箱 SMTPS 网络 I/O。 */
    private final class DispatcherThread extends Thread {
        DispatcherThread() {
            super("station-reminder-dispatcher");
            setDaemon(true);
        }

        @Override
        public void run() {
            while (!stopped || queue.size() > 0) {
                ReminderTask task;
                try {
                    task = queue.take();
                } catch (InterruptedException e) {
                    if (stopped) break;
                    continue;
                }
                if (task == null) break;
                processTask(task);
            }
        }

        private void processTask(ReminderTask task) {
            EmailReminder record = null;
            try {
                MailConfig cfg = service.getMailConfig();
                var cand = task.candidate();
                if (!cfg.isConfigured()) {
                    totalSkipped.incrementAndGet();
                    record = service.recordReminderResult(
                            task.actorId(), cand.parcel().id(), cand.parcel().tracking(),
                            cand.parcel().studentId(), task.recipientEmail(), cand.stage(),
                            "SKIPPED", "未配置 QQ 邮箱 SMTP 授权码（发件箱 " + cfg.fromAddress() + "）", false);
                } else {
                    MailTransport.MailMessage msg = QqSmtpTransport.buildExpiryMessage(
                            cand.parcel(), cand.student(), cand.delegate(), cand.kind(),
                            cand.now(), cand.feeCents(), cand.stage(), task.recipientEmail());
                    try {
                        transport.send(cfg, msg);
                        totalSent.incrementAndGet();
                        record = service.recordReminderResult(
                                task.actorId(), cand.parcel().id(), cand.parcel().tracking(),
                                cand.parcel().studentId(), task.recipientEmail(), cand.stage(),
                                "SENT", "已由 " + cfg.fromAddress() + " 经 " + cfg.host() + ":" + cfg.port() + " 送达",
                                task.dedupe());
                    } catch (Exception sendErr) {
                        totalFailed.incrementAndGet();
                        String errText = sendErr.getMessage() == null ? sendErr.getClass().getSimpleName() : sendErr.getMessage();
                        if (errText.length() > 210) errText = errText.substring(0, 210);
                        record = service.recordReminderResult(
                                task.actorId(), cand.parcel().id(), cand.parcel().tracking(),
                                cand.parcel().studentId(), task.recipientEmail(), cand.stage(),
                                "FAILED", "投递失败：" + errText, false);
                    }
                }
            } finally {
                if (task.sink() != null && record != null) {
                    task.sink().add(record);
                }
                if (task.completion() != null) {
                    task.completion().countDown();
                }
            }
        }
    }
}
