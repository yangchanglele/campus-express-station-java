package station;

import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import station.Models.*;

import java.io.*;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.*;

/**
 * 轻量级 HTTP 服务：直接复用 StationService、Bootstrap、策略接口与数据库表结构，
 * 基于 JDK 内置 HttpServer 提供 REST JSON 接口与静态前端，不引入第三方 Web 框架。
 */
public final class WebServer {
    private static final DateTimeFormatter FULL = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final int MAX_BODY_BYTES = 64 * 1024;
    private static final int MAX_PHOTO_BODY_BYTES = 1024 * 1024;
    private static final int MAX_SESSIONS = 256;
    private static final long SESSION_TTL_MS = 8L * 3600 * 1000;
    private static final long RESET_COOLDOWN_MS = 8_000L;
    private static final int MAX_LOGIN_PER_MIN = 30;

    private static final Map<String, String> MIME = Map.ofEntries(
        Map.entry(".html", "text/html; charset=utf-8"),
        Map.entry(".css", "text/css; charset=utf-8"),
        Map.entry(".js", "application/javascript; charset=utf-8"),
        Map.entry(".json", "application/json; charset=utf-8"),
        Map.entry(".svg", "image/svg+xml; charset=utf-8"),
        Map.entry(".png", "image/png"),
        Map.entry(".webp", "image/webp"),
        Map.entry(".ico", "image/x-icon"),
        Map.entry(".ttf", "font/ttf"),
        Map.entry(".woff", "font/woff"),
        Map.entry(".woff2", "font/woff2"),
        Map.entry(".pdf", "application/pdf"),
        Map.entry(".txt", "text/plain; charset=utf-8")
    );

    private static final class Session {
        final String token;
        final User user;
        volatile long lastSeen;

        Session(String token, User user) {
            this.token = token;
            this.user = user;
            this.lastSeen = System.currentTimeMillis();
        }
    }

    private final Db db;
    private final Path webRoot;
    private final String modeLabel;
    private final String dbEngine;
    private final boolean canResetDemo;
    private final String bootId;
    private final SecureRandom random = new SecureRandom();
    private final ConcurrentHashMap<String, Session> sessions = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Deque<Long>> loginBuckets = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Deque<Long>> authMailBuckets = new ConcurrentHashMap<>();
    private final Object resetLock = new Object();
    private volatile StationService service;
    private volatile long lastResetMs = 0L;

    public WebServer(Db db, Path webRoot, String modeLabel, String dbEngine, boolean canResetDemo) {
        this.db = db;
        this.webRoot = webRoot.toAbsolutePath().normalize();
        this.modeLabel = modeLabel;
        this.dbEngine = dbEngine;
        this.canResetDemo = canResetDemo;
        this.service = new StationService(db);
        byte[] b = new byte[6];
        random.nextBytes(b);
        this.bootId = Base64.getUrlEncoder().withoutPadding().encodeToString(b);
    }

    private static String[] detectDbIdentity(Db db) throws SQLException {
        try (Connection c = db.open()) {
            var meta = c.getMetaData();
            String product = meta.getDatabaseProductName() == null ? "" : meta.getDatabaseProductName().strip();
            String ver = meta.getDatabaseProductVersion() == null ? "" : meta.getDatabaseProductVersion().strip();
            String lower = product.toLowerCase(Locale.ROOT);
            if (lower.contains("mysql") || lower.contains("mariadb")) {
                String majorMinor = "";
                String[] parts = ver.split("[^0-9]+");
                if (parts.length >= 2 && !parts[0].isEmpty() && !parts[1].isEmpty()) {
                    majorMinor = " " + parts[0] + "." + parts[1];
                }
                String provider = env("STATION_DB_PROVIDER", "");
                String prefix = provider.isEmpty() ? "" : (provider + " ");
                String label = prefix + (lower.contains("mariadb") ? "MariaDB" : "MySQL") + majorMinor;
                return new String[]{"mysql", label.strip()};
            }
            if (lower.contains("h2")) {
                return new String[]{"h2", "本地演示库 (H2)"};
            }
            return new String[]{lower.isEmpty() ? "unknown" : lower, product.isEmpty() ? "关系数据库" : product};
        }
    }

    public static void main(String[] args) throws Exception {
        TimeZone.setDefault(TimeZone.getTimeZone("Asia/Shanghai"));
        String host = env("STATION_HTTP_HOST", "127.0.0.1");
        int port = Integer.parseInt(env("STATION_HTTP_PORT", "18960"));
        Path webRoot = Path.of(env("STATION_WEB_ROOT", "web"));
        Path dataDir = Path.of(env("STATION_DATA_DIR", "data")).toAbsolutePath().normalize();

        boolean useCloud = Arrays.asList(args).contains("--cloud")
                || !env("STATION_DB_URL", "").isEmpty()
                || !env("STATION_DB_HOST", "").isEmpty();

        final Db db;
        if (useCloud) {
            String url = env("STATION_DB_URL", "");
            if (url.isEmpty()) {
                String dbHost = env("STATION_DB_HOST", "");
                String dbPort = env("STATION_DB_PORT", "3306");
                String dbName = env("STATION_DB_NAME", "campus_station_oo");
                String sslMode = env("STATION_DB_SSL_MODE", "PREFERRED");
                if (dbHost.isEmpty()) {
                    throw new IllegalStateException("启用云数据库模式时须配置 STATION_DB_HOST 或 STATION_DB_URL");
                }
                url = "jdbc:mysql://" + dbHost + ":" + dbPort + "/" + dbName
                        + "?characterEncoding=UTF-8&connectionTimeZone=Asia%2FShanghai"
                        + "&connectTimeout=5000&socketTimeout=10000&sslMode=" + sslMode;
            }
            String dbUser = env("STATION_DB_USER", "root");
            String dbPass = env("STATION_DB_PASS", "");
            db = new Db(url, dbUser, dbPass);
        } else {
            Files.createDirectories(dataDir);
            String jdbcUrl = "jdbc:h2:file:" + dataDir.resolve("station").toString().replace('\\', '/')
                    + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=10000";
            db = new Db(jdbcUrl, "sa", "");
        }
        boolean seedDemo = !useCloud || "true".equalsIgnoreCase(env("STATION_SEED_DEMO", "false"));
        Bootstrap.initialize(db, seedDemo);
        String[] identity = detectDbIdentity(db);
        String dbEngine = identity[0];
        String modeLabel = identity[1];
        boolean canResetDemo = "h2".equals(dbEngine);

        WebServer app = new WebServer(db, webRoot, modeLabel, dbEngine, canResetDemo);
        HttpServer server = HttpServer.create(new InetSocketAddress(host, port), 64);
        server.createContext("/", app::dispatch);
        server.setExecutor(Executors.newFixedThreadPool(8, r -> {
            Thread t = new Thread(r, "station-http");
            t.setDaemon(false);
            return t;
        }));
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            server.stop(1);
            app.service.close();
            if ("h2".equals(dbEngine)) {
                try (Connection c = db.open(); Statement st = c.createStatement()) {
                    st.execute("SHUTDOWN");
                } catch (Exception ignored) {}
            }
        }));
        server.start();
        System.out.println("Campus Express WebServer started on http://" + host + ":" + port
                + " (" + modeLabel + ", engine=" + dbEngine + ")");
    }

    private static String env(String name, String fallback) {
        String v = System.getenv(name);
        return v == null || v.isBlank() ? fallback : v.strip();
    }

    private static boolean hasNonEmptyQueryParam(String rawQuery, String key) {
        if (rawQuery == null || rawQuery.isEmpty()) return false;
        String prefix = key + "=";
        for (String pair : rawQuery.split("&")) {
            if (pair.startsWith(prefix) && pair.length() > prefix.length()) {
                return true;
            }
        }
        return false;
    }

    private void dispatch(HttpExchange ex) throws IOException {
        try {
            addSecurityHeaders(ex.getResponseHeaders());
            String method = ex.getRequestMethod().toUpperCase(Locale.ROOT);
            String path = ex.getRequestURI().getPath();
            if (path == null || path.isEmpty()) path = "/";

            if (path.startsWith("/api/")) {
                handleApi(ex, method, path);
            } else if ("GET".equals(method) || "HEAD".equals(method)) {
                handleStatic(ex, method, path);
            } else {
                sendJson(ex, 405, "{\"error\":\"不支持的请求方法\"}");
            }
        } catch (IllegalArgumentException e) {
            String msg = e.getMessage() == null ? "请求参数无效" : e.getMessage();
            int status = ("请先登录".equals(msg) || msg.contains("重新登录")) ? 401
                    : msg.contains("无权") ? 403 : 400;
            sendJson(ex, status, errorJson(msg));
        } catch (IllegalStateException e) {
            String msg = e.getMessage() == null ? "服务状态异常" : e.getMessage();
            sendJson(ex, 409, errorJson(msg));
        } catch (Exception e) {
            System.err.println("[WebServer] Unexpected error on " + ex.getRequestURI() + ": " + e);
            e.printStackTrace(System.err);
            sendJson(ex, 500, errorJson("服务器处理异常，请刷新后重试"));
        } finally {
            ex.close();
        }
    }

    private void handleApi(HttpExchange ex, String method, String path) throws Exception {
        ex.getResponseHeaders().set("Cache-Control", "no-store");
        switch (path) {
            case "/api/health" -> {
                if (!"GET".equals(method)) { sendJson(ex, 405, errorJson("仅支持 GET")); return; }
                long t0 = System.nanoTime();
                try (Connection c = db.open(); Statement st = c.createStatement();
                     var rs = st.executeQuery("SELECT COUNT(*) FROM parcels")) {
                    int count = rs.next() ? rs.getInt(1) : 0;
                    long ms = Math.max(1L, (System.nanoTime() - t0) / 1_000_000L);
                    StringBuilder sb = new StringBuilder();
                    sb.append("{\"ok\":true,\"mode\":").append(q(modeLabel))
                      .append(",\"engine\":").append(q(dbEngine))
                      .append(",\"canResetDemo\":").append(canResetDemo)
                      .append(",\"parcels\":").append(count)
                      .append(",\"latencyMs\":").append(ms)
                      .append(",\"bootId\":").append(q(bootId)).append('}');
                    sendJson(ex, 200, sb.toString());
                } catch (Exception dbErr) {
                    StringBuilder sb = new StringBuilder();
                    sb.append("{\"ok\":false,\"mode\":").append(q(modeLabel))
                      .append(",\"engine\":").append(q(dbEngine))
                      .append(",\"canResetDemo\":").append(canResetDemo)
                      .append(",\"error\":").append(q("数据库连接不可达")).append('}');
                    sendJson(ex, 503, sb.toString());
                }
            }
            case "/api/meta" -> {
                if (!"GET".equals(method)) { sendJson(ex, 405, errorJson("仅支持 GET")); return; }
                MailConfig mc = this.service.getMailConfig();
                AlipayConfig ac = this.service.getAlipayConfig();
                SmsConfig sc = this.service.getSmsConfig();
                StringBuilder sb = new StringBuilder();
                sb.append("{\"mode\":").append(q(modeLabel))
                  .append(",\"engine\":").append(q(dbEngine))
                  .append(",\"canResetDemo\":").append(canResetDemo)
                  .append(",\"mailConfigured\":").append(mc.isConfigured())
                  .append(",\"mailFrom\":").append(q(mc.fromAddress()))
                  .append(",\"alipayConfigured\":").append(ac.isConfigured())
                  .append(",\"smsConfigured\":").append(sc.isRealChannelConfigured())
                  .append(",\"smsProvider\":").append(q(sc.provider()))
                  .append(",\"smsEffectiveProvider\":").append(q(sc.effectiveProvider()))
                  .append(",\"smsAutoOnReceive\":").append(sc.autoOnReceive())
                  .append(",\"smsSummary\":").append(q(sc.maskedSummary()))
                  .append(",\"shippingRule\":").append(q(this.service.describeShippingFee()))
                  .append(",\"title\":\"校园快递驿站管理系统\"")
                  .append(",\"subtitle\":\"包裹入库、代取寄件、余额支付与核验出库\"")
                  .append(",\"bootId\":").append(q(bootId)).append('}');
                sendJson(ex, 200, sb.toString());
            }
            case "/api/auth/register/code" -> {
                if (!"POST".equals(method)) { sendJson(ex, 405, errorJson("仅支持 POST")); return; }
                enforceAuthMailRateLimit(clientIp(ex));
                Map<String, Object> body = readJsonObject(ex);
                StationService.VerificationDispatch res = this.service.sendRegistrationCode(
                        str(body.get("id")), str(body.get("email")));
                StringBuilder sb = new StringBuilder();
                sb.append("{\"ok\":true,\"email\":").append(q(res.email()))
                  .append(",\"ttlMinutes\":").append(res.ttlMinutes())
                  .append(",\"cooldownSeconds\":").append(res.cooldownSeconds())
                  .append(",\"message\":").append(q(res.message())).append('}');
                sendJson(ex, 200, sb.toString());
            }
            case "/api/auth/register" -> {
                if (!"POST".equals(method)) { sendJson(ex, 405, errorJson("仅支持 POST")); return; }
                enforceLoginRateLimit(clientIp(ex));
                Map<String, Object> body = readJsonObject(ex);
                String id = str(body.get("id"));
                String name = str(body.get("name"));
                String phone = str(body.get("phone"));
                String email = str(body.get("email"));
                String code = str(body.get("code"));
                String password = str(body.get("password"));
                StationService svc = this.service;
                User created = svc.registerStudent(id, name, phone, email, code, password);
                User user = svc.login(created.id(), password);
                Snapshot snap;
                try {
                    snap = svc.load(user);
                } catch (RuntimeException e) {
                    svc.logout(user);
                    throw e;
                }
                String token = newToken();
                registerSession(new Session(token, user));
                StringBuilder sb = new StringBuilder();
                sb.append("{\"ok\":true,\"token\":").append(q(token))
                  .append(",\"message\":").append(q("注册成功！欢迎 " + created.name() + "（" + created.id() + "），已自动绑定提醒邮箱 " + created.email() + "。"))
                  .append(",\"snapshot\":");
                appendSnapshot(sb, user, snap, svc);
                sb.append('}');
                sendJson(ex, 200, sb.toString());
            }
            case "/api/auth/reset/code" -> {
                if (!"POST".equals(method)) { sendJson(ex, 405, errorJson("仅支持 POST")); return; }
                enforceAuthMailRateLimit(clientIp(ex));
                Map<String, Object> body = readJsonObject(ex);
                StationService.VerificationDispatch res = this.service.sendPasswordResetCode(
                        str(body.get("id")), str(body.get("email")));
                StringBuilder sb = new StringBuilder();
                sb.append("{\"ok\":true,\"email\":").append(q(res.email()))
                  .append(",\"ttlMinutes\":").append(res.ttlMinutes())
                  .append(",\"cooldownSeconds\":").append(res.cooldownSeconds())
                  .append(",\"message\":").append(q(res.message())).append('}');
                sendJson(ex, 200, sb.toString());
            }
            case "/api/auth/reset" -> {
                if (!"POST".equals(method)) { sendJson(ex, 405, errorJson("仅支持 POST")); return; }
                enforceLoginRateLimit(clientIp(ex));
                Map<String, Object> body = readJsonObject(ex);
                String id = str(body.get("id")).strip();
                String email = str(body.get("email")).strip();
                String code = str(body.get("code")).strip();
                String newPassword = str(body.get("newPassword"));
                StationService svc = this.service;
                svc.resetStudentPassword(id, email, code, newPassword);
                sessions.entrySet().removeIf(e -> e.getValue().user.id().equalsIgnoreCase(id));
                sendJson(ex, 200, "{\"ok\":true,\"message\":" + q("学号 " + id + " 口令已重置，请使用新口令登录。") + "}");
            }
            case "/api/login" -> {
                if (!"POST".equals(method)) { sendJson(ex, 405, errorJson("仅支持 POST")); return; }
                enforceLoginRateLimit(clientIp(ex));
                Map<String, Object> body = readJsonObject(ex);
                String id = str(body.get("id"));
                String password = str(body.get("password"));
                StationService svc = this.service;
                User user = svc.login(id, password);
                Snapshot snap;
                try {
                    snap = svc.load(user);
                } catch (RuntimeException e) {
                    svc.logout(user);
                    throw e;
                }
                String token = newToken();
                registerSession(new Session(token, user));
                StringBuilder sb = new StringBuilder();
                sb.append("{\"token\":").append(q(token))
                  .append(",\"snapshot\":");
                appendSnapshot(sb, user, snap, svc);
                sb.append('}');
                sendJson(ex, 200, sb.toString());
            }
            case "/api/logout" -> {
                if (!"POST".equals(method)) { sendJson(ex, 405, errorJson("仅支持 POST")); return; }
                String token = extractToken(ex);
                if (token != null) {
                    Session s = sessions.remove(token);
                    if (s != null) this.service.logout(s.user);
                }
                sendJson(ex, 200, "{\"ok\":true}");
            }
            case "/api/snapshot" -> {
                if (!"GET".equals(method)) { sendJson(ex, 405, errorJson("仅支持 GET")); return; }
                Session s = requireSession(ex);
                StationService svc = this.service;
                Snapshot snap = svc.load(s.user);
                StringBuilder sb = new StringBuilder();
                appendSnapshot(sb, s.user, snap, svc);
                sendJson(ex, 200, sb.toString());
            }
            case "/api/password" -> {
                if (!"POST".equals(method)) { sendJson(ex, 405, errorJson("仅支持 POST")); return; }
                Session s = requireSession(ex);
                Map<String, Object> body = readJsonObject(ex);
                StationService svc = this.service;
                svc.changePassword(s.user, str(body.get("oldPassword")), str(body.get("newPassword")));
                Snapshot snap = svc.load(s.user);
                sendMutationOk(ex, "密码已更新，请使用新密码登录。", s.user, snap, svc);
            }
            case "/api/parcels/receive" -> {
                if (!"POST".equals(method)) { sendJson(ex, 405, errorJson("仅支持 POST")); return; }
                Session s = requireSession(ex);
                Map<String, Object> body = readJsonObject(ex);
                StationService svc = this.service;
                Parcel saved = svc.receive(s.user, str(body.get("tracking")), str(body.get("studentId")), str(body.get("kindId")));
                Snapshot snap = svc.load(s.user);
                String msg = "运单 " + saved.tracking() + " 已入库\n货位 " + saved.slotId()
                        + "    取件码 " + saved.code()
                        + "\n免费截止 " + FULL.format(saved.deadline())
                        + "\n已向 " + saved.studentId() + " 发送站内通知。";
                StringBuilder sb = new StringBuilder();
                sb.append("{\"ok\":true,\"message\":").append(q(msg))
                  .append(",\"received\":{\"id\":").append(saved.id())
                  .append(",\"tracking\":").append(q(saved.tracking()))
                  .append(",\"slotId\":").append(q(saved.slotId()))
                  .append(",\"code\":").append(q(saved.code()))
                  .append(",\"deadline\":").append(q(FULL.format(saved.deadline())))
                  .append("},\"snapshot\":");
                appendSnapshot(sb, s.user, snap, svc);
                sb.append('}');
                sendJson(ex, 200, sb.toString());
            }
            case "/api/parcels/checkout" -> {
                if (!"POST".equals(method)) { sendJson(ex, 405, errorJson("仅支持 POST")); return; }
                Session s = requireSession(ex);
                Map<String, Object> body = readJsonObject(ex);
                String tracking = str(body.get("tracking"));
                String code = str(body.get("code"));
                String pickerId = str(body.get("pickerId"));
                int expectedCents = intVal(body.get("expectedCents"), "应收金额");
                String payChannel = body.containsKey("payChannel") && !str(body.get("payChannel")).isBlank()
                        ? str(body.get("payChannel")) : "CASH";
                int waiveCents = body.containsKey("waiveCents") && body.get("waiveCents") != null
                        ? intVal(body.get("waiveCents"), "减免金额") : 0;
                String waiveReason = str(body.get("waiveReason"));
                StationService svc = this.service;
                int collected = svc.checkout(s.user, tracking, code, pickerId, expectedCents, payChannel, waiveCents, waiveReason);
                Snapshot snap = svc.load(s.user);
                String slotId = snap.parcels().stream()
                        .filter(p -> p.tracking().equalsIgnoreCase(tracking.strip()))
                        .map(Parcel::slotId).findFirst().orElse("");
                String chTip = collected > 0 ? "（" + Models.channelLabel(payChannel) + "）"
                        : (waiveCents > 0 ? "（管理员减免 ¥" + yuanPlain(waiveCents) + "）" : "");
                String msg = "运单 " + tracking.strip().toUpperCase(Locale.ROOT) + " 已出库，实收 ¥"
                        + yuanPlain(collected) + chTip + "。" + (slotId.isEmpty() ? "" : "\n货位 " + slotId + " 已释放。");
                sendMutationOk(ex, msg, s.user, snap, svc);
            }
            case "/api/parcels/delegate" -> {
                if (!"POST".equals(method)) { sendJson(ex, 405, errorJson("仅支持 POST")); return; }
                Session s = requireSession(ex);
                Map<String, Object> body = readJsonObject(ex);
                long parcelId = longVal(body.get("parcelId"), "包裹编号");
                String rawDelegate = body.get("delegateId") == null ? null : str(body.get("delegateId")).strip();
                String delegateId = (rawDelegate == null || rawDelegate.isEmpty()) ? null : rawDelegate;
                StationService svc = this.service;
                if (delegateId == null) {
                    svc.delegate(s.user, parcelId, null);
                } else {
                    String deliveryMode = str(body.get("deliveryMode")).strip();
                    String targetLocation = str(body.get("targetLocation")).strip();
                    String ownerNote = str(body.get("ownerNote")).strip();
                    String feeNote = str(body.get("feeNote")).strip();
                    boolean sharePhone = boolVal(body.get("sharePhone"), true);
                    if (targetLocation.isEmpty() && !body.containsKey("targetLocation")) {
                        svc.delegate(s.user, parcelId, delegateId);
                    } else {
                        svc.delegate(s.user, parcelId, delegateId, deliveryMode, targetLocation, ownerNote, feeNote, sharePhone);
                    }
                }
                Snapshot snap = svc.load(s.user);
                String msg;
                if (delegateId == null) {
                    msg = "委托已撤销，取件码已更新。";
                } else {
                    String targetName = snap.users().stream()
                            .filter(u -> u.id().equalsIgnoreCase(delegateId))
                            .map(User::name).findFirst().orElse(delegateId);
                    msg = "已向 " + targetName + " 发起代取委托，待对方在「代取任务」确认接单后系统将自动发放取件码。";
                }
                sendMutationOk(ex, msg, s.user, snap, svc);
            }
            case "/api/parcels/accept-delegation" -> {
                if (!"POST".equals(method)) { sendJson(ex, 405, errorJson("仅支持 POST")); return; }
                Session s = requireSession(ex);
                Map<String, Object> body = readJsonObject(ex);
                long parcelId = longVal(body.get("parcelId"), "包裹编号");
                String replyNote = str(body.get("replyNote"));
                StationService svc = this.service;
                svc.acceptDelegation(s.user, parcelId, replyNote);
                Snapshot snap = svc.load(s.user);
                sendMutationOk(ex, "已接受代取委托，6 位有效取件码已解锁，请按约定地点领取并交接。", s.user, snap, svc);
            }
            case "/api/parcels/decline-delegation" -> {
                if (!"POST".equals(method)) { sendJson(ex, 405, errorJson("仅支持 POST")); return; }
                Session s = requireSession(ex);
                Map<String, Object> body = readJsonObject(ex);
                long parcelId = longVal(body.get("parcelId"), "包裹编号");
                String reason = str(body.get("reason"));
                StationService svc = this.service;
                svc.declineDelegation(s.user, parcelId, reason);
                Snapshot snap = svc.load(s.user);
                sendMutationOk(ex, "已退回代取委托，原取件码已失效并已通知收件同学。", s.user, snap, svc);
            }
            case "/api/delegations/instruction" -> {
                if (!"POST".equals(method)) { sendJson(ex, 405, errorJson("仅支持 POST")); return; }
                Session s = requireSession(ex);
                Map<String, Object> body = readJsonObject(ex);
                long parcelId = longVal(body.get("parcelId"), "包裹编号");
                String deliveryMode = str(body.get("deliveryMode"));
                String targetLocation = str(body.get("targetLocation"));
                String ownerNote = str(body.get("ownerNote"));
                String feeNote = str(body.get("feeNote"));
                boolean sharePhone = boolVal(body.get("sharePhone"), true);
                StationService svc = this.service;
                svc.updateDelegationInstruction(s.user, parcelId, deliveryMode, targetLocation, ownerNote, feeNote, sharePhone);
                Snapshot snap = svc.load(s.user);
                sendMutationOk(ex, "交付地点与备注已更新，已实时通知代取同学。", s.user, snap, svc);
            }
            case "/api/delegations/deliver" -> {
                if (!"POST".equals(method)) { sendJson(ex, 405, errorJson("仅支持 POST")); return; }
                Session s = requireSession(ex);
                Map<String, Object> body = readJsonObject(ex, MAX_PHOTO_BODY_BYTES);
                long parcelId = longVal(body.get("parcelId"), "包裹编号");
                String actualMode = str(body.get("actualMode"));
                String actualLocation = str(body.get("actualLocation"));
                String deliveryNote = str(body.get("deliveryNote"));
                String handoverCode = str(body.get("handoverCode"));
                byte[] photoBytes = decodeBase64Photo(str(body.get("photoBase64")));
                StationService svc = this.service;
                Delegation updated = svc.submitDelegationDelivery(s.user, parcelId, actualMode,
                        actualLocation, deliveryNote, handoverCode, photoBytes);
                Snapshot snap = svc.load(s.user);
                String msg = updated.isConfirmed()
                        ? "当面交接码核验通过，包裹 " + updated.tracking() + " 已自动签收结单！"
                        : "送达凭证与现场照片已提交（" + updated.actualLocation() + "），已通知收件同学查验并确认收货。";
                sendMutationOk(ex, msg, s.user, snap, svc);
            }
            case "/api/delegations/confirm" -> {
                if (!"POST".equals(method)) { sendJson(ex, 405, errorJson("仅支持 POST")); return; }
                Session s = requireSession(ex);
                Map<String, Object> body = readJsonObject(ex);
                long parcelId = longVal(body.get("parcelId"), "包裹编号");
                String confirmNote = str(body.get("confirmNote"));
                StationService svc = this.service;
                svc.confirmDelegationReceipt(s.user, parcelId, confirmNote);
                Snapshot snap = svc.load(s.user);
                sendMutationOk(ex, "已确认收到包裹，本次代取交接圆满完成。", s.user, snap, svc);
            }
            case "/api/delegations/dispute" -> {
                if (!"POST".equals(method)) { sendJson(ex, 405, errorJson("仅支持 POST")); return; }
                Session s = requireSession(ex);
                Map<String, Object> body = readJsonObject(ex);
                long parcelId = longVal(body.get("parcelId"), "包裹编号");
                String reason = str(body.get("reason"));
                StationService svc = this.service;
                svc.reportDelegationDispute(s.user, parcelId, reason);
                Snapshot snap = svc.load(s.user);
                sendMutationOk(ex, "交接异常申诉已登记，已通知代取人并流转至驿站工作台核查处理。", s.user, snap, svc);
            }
            case "/api/delegations/remind" -> {
                if (!"POST".equals(method)) { sendJson(ex, 405, errorJson("仅支持 POST")); return; }
                Session s = requireSession(ex);
                Map<String, Object> body = readJsonObject(ex);
                long parcelId = longVal(body.get("parcelId"), "包裹编号");
                StationService svc = this.service;
                String tip = svc.remindDelegationHandover(s.user, parcelId);
                Snapshot snap = svc.load(s.user);
                sendMutationOk(ex, tip, s.user, snap, svc);
            }
            case "/api/delegations/resolve" -> {
                if (!"POST".equals(method)) { sendJson(ex, 405, errorJson("仅支持 POST")); return; }
                Session s = requireSession(ex);
                Map<String, Object> body = readJsonObject(ex);
                long parcelId = longVal(body.get("parcelId"), "包裹编号");
                String resolutionNote = str(body.get("resolutionNote"));
                int delegatePenalty = body.containsKey("delegatePenalty") && body.get("delegatePenalty") != null
                        ? intVal(body.get("delegatePenalty"), "责任扣分") : 0;
                StationService svc = this.service;
                svc.resolveDelegationDispute(s.user, parcelId, resolutionNote, delegatePenalty);
                Snapshot snap = svc.load(s.user);
                String penTip = delegatePenalty > 0 ? "（已按责扣减代取人信用分 -" + delegatePenalty + "）" : "";
                sendMutationOk(ex, "交接异常已核查结案" + penTip + "，处理结论已双向通知收件人与代取人。", s.user, snap, svc);
            }
            case "/api/delegations/photo" -> {
                if (!"GET".equals(method)) { sendJson(ex, 405, errorJson("仅支持 GET")); return; }
                Session s = requireSession(ex);
                String idParam = queryParam(ex.getRequestURI().getRawQuery(), "id");
                long delegationId = longVal(idParam, "代取单编号");
                StationService svc = this.service;
                ProofPhoto photo = svc.loadDelegationPhoto(s.user, delegationId);
                byte[] img = photo.bytes();
                Headers h = ex.getResponseHeaders();
                h.set("Content-Type", photo.mimeType());
                h.set("Cache-Control", "private, no-store");
                h.set("ETag", "\"" + photo.sha256() + "\"");
                ex.sendResponseHeaders(200, img.length);
                try (OutputStream out = ex.getResponseBody()) {
                    out.write(img);
                }
            }
            case "/api/parcels/lookup" -> {
                if (!"POST".equals(method)) { sendJson(ex, 405, errorJson("仅支持 POST")); return; }
                Session s = requireSession(ex);
                Map<String, Object> body = readJsonObject(ex);
                StationService svc = this.service;
                Parcel found = svc.lookupWaitingParcel(s.user, str(body.get("query")));
                Snapshot snap = svc.load(s.user);
                StringBuilder sb = new StringBuilder();
                sb.append("{\"ok\":true,\"parcelId\":").append(found.id())
                  .append(",\"tracking\":").append(q(found.tracking()))
                  .append(",\"snapshot\":");
                appendSnapshot(sb, s.user, snap, svc);
                sb.append('}');
                sendJson(ex, 200, sb.toString());
            }
            case "/api/parcels/qr" -> {
                if (!"GET".equals(method)) { sendJson(ex, 405, errorJson("仅支持 GET")); return; }
                Session s = requireSession(ex);
                long parcelId = longVal(queryParam(ex.getRequestURI().getRawQuery(), "id"), "包裹编号");
                StationService svc = this.service;
                String payload = svc.pickupQrPayload(s.user, parcelId);
                String svg = QrCode.toSvg(payload, 6, 3);
                StringBuilder sb = new StringBuilder(svg.length() + 128);
                sb.append("{\"ok\":true,\"payload\":").append(q(payload))
                  .append(",\"svg\":").append(q(svg)).append('}');
                sendJson(ex, 200, sb.toString());
            }
            case "/api/parcels/bundle" -> {
                if (!"POST".equals(method)) { sendJson(ex, 405, errorJson("仅支持 POST")); return; }
                Session s = requireSession(ex);
                Map<String, Object> body = readJsonObject(ex);
                String query = str(body.get("query"));
                String pickerOverride = str(body.get("pickerId"));
                StationService svc = this.service;
                PickupBundle bundle = svc.lookupPickupBundle(s.user, query, pickerOverride);
                StringBuilder sb = new StringBuilder(2048);
                sb.append("{\"ok\":true,\"bundle\":{");
                sb.append("\"picker\":");
                appendUser(sb, bundle.picker());
                sb.append(",\"triggerParcelId\":").append(bundle.triggerParcelId() == null ? "null" : bundle.triggerParcelId())
                  .append(",\"matchSource\":").append(q(bundle.matchSource()))
                  .append(",\"pickableCount\":").append(bundle.pickableCount())
                  .append(",\"totalPickableCents\":").append(bundle.totalPickableCents())
                  .append(",\"asOf\":").append(q(FULL.format(bundle.asOf())))
                  .append(",\"items\":[");
                for (int i = 0; i < bundle.items().size(); i++) {
                    if (i > 0) sb.append(',');
                    BundleItem it = bundle.items().get(i);
                    Parcel p = it.parcel();
                    sb.append("{\"parcelId\":").append(p.id())
                      .append(",\"tracking\":").append(q(p.tracking()))
                      .append(",\"slotId\":").append(q(p.slotId()))
                      .append(",\"studentId\":").append(q(p.studentId()))
                      .append(",\"ownerName\":").append(q(it.ownerName()))
                      .append(",\"kindId\":").append(q(p.kindId()))
                      .append(",\"kindName\":").append(q(it.kindName()))
                      .append(",\"deadline\":").append(q(FULL.format(p.deadline())))
                      .append(",\"overdue\":").append(p.overdue(bundle.asOf()))
                      .append(",\"delegated\":").append(it.delegated())
                      .append(",\"feeCents\":").append(it.feeCents())
                      .append(",\"pickable\":").append(it.pickable())
                      .append(",\"blockReason\":").append(q(it.blockReason()))
                      .append('}');
                }
                sb.append("]}}");
                sendJson(ex, 200, sb.toString());
            }
            case "/api/parcels/checkout-batch" -> {
                if (!"POST".equals(method)) { sendJson(ex, 405, errorJson("仅支持 POST")); return; }
                Session s = requireSession(ex);
                Map<String, Object> body = readJsonObject(ex);
                String pickerId = str(body.get("pickerId"));
                List<Long> parcelIds = longListVal(body.get("parcelIds"), "包裹清单");
                int expectedTotalCents = intVal(body.get("expectedTotalCents"), "合计应收金额");
                String payChannel = body.containsKey("payChannel") && !str(body.get("payChannel")).isBlank()
                        ? str(body.get("payChannel")) : "CASH";
                int waiveCents = body.containsKey("waiveCents") && body.get("waiveCents") != null
                        ? intVal(body.get("waiveCents"), "减免金额") : 0;
                String waiveReason = str(body.get("waiveReason"));
                StationService svc = this.service;
                BatchCheckoutResult r = svc.checkoutBatch(s.user, pickerId, parcelIds, expectedTotalCents,
                        payChannel, waiveCents, waiveReason);
                Snapshot snap = svc.load(s.user);
                String chTip = r.totalCents() > 0 ? "（" + Models.channelLabel(payChannel) + "）"
                        : (waiveCents > 0 ? "（管理员减免 ¥" + yuanPlain(waiveCents) + "）" : "");
                String msg = "合单核销成功：共出库 " + r.trackings().size() + " 件（自取 "
                        + r.selfCount() + " 件，代取 " + r.delegateCount() + " 件），合计实收 ¥"
                        + BigDecimal.valueOf(r.totalCents(), 2).toPlainString() + chTip + "。";
                sendMutationOk(ex, msg, s.user, snap, svc);
            }
            case "/api/cases/return-request" -> {
                if (!"POST".equals(method)) { sendJson(ex, 405, errorJson("仅支持 POST")); return; }
                Session s = requireSession(ex);
                Map<String, Object> body = readJsonObject(ex);
                long parcelId = longVal(body.get("parcelId"), "包裹编号");
                String reason = str(body.get("reason"));
                StationService svc = this.service;
                svc.requestParcelReturn(s.user, parcelId, reason);
                Snapshot snap = svc.load(s.user);
                sendMutationOk(ex, "已提交拒收退件申请，待驿站核验交接快递员后将自动释放货位。", s.user, snap, svc);
            }
            case "/api/cases/return-cancel" -> {
                if (!"POST".equals(method)) { sendJson(ex, 405, errorJson("仅支持 POST")); return; }
                Session s = requireSession(ex);
                Map<String, Object> body = readJsonObject(ex);
                long parcelId = longVal(body.get("parcelId"), "包裹编号");
                StationService svc = this.service;
                svc.cancelParcelReturn(s.user, parcelId);
                Snapshot snap = svc.load(s.user);
                sendMutationOk(ex, "已撤回拒收退件申请，包裹已恢复正常待取状态。", s.user, snap, svc);
            }
            case "/api/cases/return-confirm" -> {
                if (!"POST".equals(method)) { sendJson(ex, 405, errorJson("仅支持 POST")); return; }
                Session s = requireSession(ex);
                Map<String, Object> body = readJsonObject(ex);
                long parcelId = longVal(body.get("parcelId"), "包裹编号");
                String handleNote = str(body.get("handleNote"));
                StationService svc = this.service;
                svc.confirmParcelReturn(s.user, parcelId, handleNote);
                Snapshot snap = svc.load(s.user);
                sendMutationOk(ex, "已完成拒收核验并退回快递员，原货位与取件码已释放。", s.user, snap, svc);
            }
            case "/api/cases/exception" -> {
                if (!"POST".equals(method)) { sendJson(ex, 405, errorJson("仅支持 POST")); return; }
                Session s = requireSession(ex);
                Map<String, Object> body = readJsonObject(ex, MAX_PHOTO_BODY_BYTES);
                long parcelId = longVal(body.get("parcelId"), "包裹编号");
                String reason = str(body.get("reason"));
                byte[] photoBytes = decodeBase64Photo(str(body.get("photoBase64")));
                StationService svc = this.service;
                svc.reportParcelException(s.user, parcelId, reason, photoBytes);
                Snapshot snap = svc.load(s.user);
                sendMutationOk(ex, "异常件拍照存证已挂起并通知收件人，解除挂起前禁止直接出库。", s.user, snap, svc);
            }
            case "/api/cases/exception-resolve" -> {
                if (!"POST".equals(method)) { sendJson(ex, 405, errorJson("仅支持 POST")); return; }
                Session s = requireSession(ex);
                Map<String, Object> body = readJsonObject(ex);
                long parcelId = longVal(body.get("parcelId"), "包裹编号");
                boolean returnToCourier = boolVal(body.get("returnToCourier"), false);
                String handleNote = str(body.get("handleNote"));
                StationService svc = this.service;
                svc.resolveParcelException(s.user, parcelId, returnToCourier, handleNote);
                Snapshot snap = svc.load(s.user);
                String msg = returnToCourier
                        ? "异常件已确认破损并退回快递员，货位已释放并免除超期费。"
                        : "已解除异常挂起，包裹恢复正常待取状态并已通知收件人。";
                sendMutationOk(ex, msg, s.user, snap, svc);
            }
            case "/api/cases/stale-clear" -> {
                if (!"POST".equals(method)) { sendJson(ex, 405, errorJson("仅支持 POST")); return; }
                Session s = requireSession(ex);
                Map<String, Object> body = readJsonObject(ex);
                long parcelId = longVal(body.get("parcelId"), "包裹编号");
                String handleNote = str(body.get("handleNote"));
                StationService svc = this.service;
                svc.clearStaleParcel(s.user, parcelId, handleNote);
                Snapshot snap = svc.load(s.user);
                sendMutationOk(ex, "长期滞留包裹已清架归档，原货位已释放供新件上架。", s.user, snap, svc);
            }
            case "/api/cases/photo" -> {
                if (!"GET".equals(method)) { sendJson(ex, 405, errorJson("仅支持 GET")); return; }
                Session s = requireSession(ex);
                long caseId = longVal(queryParam(ex.getRequestURI().getRawQuery(), "id"), "异常工单编号");
                StationService svc = this.service;
                CasePhoto photo = svc.loadCasePhoto(s.user, caseId);
                byte[] img = photo.bytes();
                Headers h = ex.getResponseHeaders();
                h.set("Content-Type", photo.mimeType());
                h.set("Cache-Control", "private, no-store");
                h.set("ETag", "\"" + photo.sha256() + "\"");
                ex.sendResponseHeaders(200, img.length);
                try (OutputStream out = ex.getResponseBody()) {
                    out.write(img);
                }
            }
            case "/api/parcels/receive-batch" -> {
                if (!"POST".equals(method)) { sendJson(ex, 405, errorJson("仅支持 POST")); return; }
                Session s = requireSession(ex);
                Map<String, Object> body = readJsonObject(ex);
                String rawText = str(body.get("rawText"));
                String defaultKindId = str(body.get("defaultKindId"));
                List<BatchReceiveRequest> reqs;
                if (!rawText.isBlank()) {
                    reqs = StationService.parseBatchReceiveLines(rawText, defaultKindId);
                } else if (body.get("items") instanceof List<?> arr) {
                    reqs = new ArrayList<>(arr.size());
                    for (Object o : arr) {
                        if (o instanceof Map<?, ?> m) {
                            reqs.add(new BatchReceiveRequest(str(m.get("tracking")), str(m.get("studentId")), str(m.get("kindId"))));
                        }
                    }
                } else {
                    throw new IllegalArgumentException("请粘贴或录入待批量入库的包裹清单");
                }
                StationService svc = this.service;
                BatchReceiveResult res = svc.receiveBatch(s.user, reqs);
                Snapshot snap = svc.load(s.user);
                String msg = "批量入库上架成功：共入库 " + res.count() + " 件，已自动按货区均衡分位并发送入库通知。";
                StringBuilder sb = new StringBuilder(2048);
                sb.append("{\"ok\":true,\"message\":").append(q(msg))
                  .append(",\"count\":").append(res.count())
                  .append(",\"parcelIds\":[");
                for (int i = 0; i < res.parcels().size(); i++) {
                    if (i > 0) sb.append(',');
                    sb.append(res.parcels().get(i).id());
                }
                sb.append("],\"received\":[");
                for (int i = 0; i < res.parcels().size(); i++) {
                    if (i > 0) sb.append(',');
                    Parcel p = res.parcels().get(i);
                    sb.append("{\"id\":").append(p.id())
                      .append(",\"tracking\":").append(q(p.tracking()))
                      .append(",\"studentId\":").append(q(p.studentId()))
                      .append(",\"slotId\":").append(q(p.slotId()))
                      .append(",\"code\":").append(q(p.code()))
                      .append(",\"deadline\":").append(q(FULL.format(p.deadline()))).append('}');
                }
                sb.append("],\"snapshot\":");
                appendSnapshot(sb, s.user, snap, svc);
                sb.append('}');
                sendJson(ex, 200, sb.toString());
            }
            case "/api/parcels/shelf-labels" -> {
                if (!"POST".equals(method)) { sendJson(ex, 405, errorJson("仅支持 POST")); return; }
                Session s = requireSession(ex);
                Map<String, Object> body = readJsonObject(ex);
                List<Long> parcelIds = longListVal(body.get("parcelIds"), "包裹清单");
                String title = str(body.get("title"));
                StationService svc = this.service;
                String html = svc.shelfLabelsHtml(s.user, parcelIds, title);
                StringBuilder sb = new StringBuilder(html.length() + 96);
                sb.append("{\"ok\":true,\"count\":").append(parcelIds.size())
                  .append(",\"html\":").append(q(html)).append('}');
                sendJson(ex, 200, sb.toString());
            }
            case "/api/pool/publish" -> {
                if (!"POST".equals(method)) { sendJson(ex, 405, errorJson("仅支持 POST")); return; }
                Session s = requireSession(ex);
                Map<String, Object> body = readJsonObject(ex);
                long parcelId = longVal(body.get("parcelId"), "包裹编号");
                String dormArea = str(body.get("dormArea"));
                String deliveryMode = str(body.get("deliveryMode"));
                String targetLocation = str(body.get("targetLocation"));
                String ownerNote = str(body.get("ownerNote"));
                String rewardNote = str(body.get("rewardNote"));
                boolean sharePhone = boolVal(body.get("sharePhone"), true);
                StationService svc = this.service;
                PoolOrder created = svc.publishPoolOrder(s.user, parcelId, dormArea, deliveryMode,
                        targetLocation, ownerNote, rewardNote, sharePhone);
                Snapshot snap = svc.load(s.user);
                sendMutationOk(ex, "已发布至校内公开代取广场（" + created.dormArea() + " · " + created.rewardNote() + "），抢单前已自动隐藏您的学号、门牌与取件码。", s.user, snap, svc);
            }
            case "/api/pool/cancel" -> {
                if (!"POST".equals(method)) { sendJson(ex, 405, errorJson("仅支持 POST")); return; }
                Session s = requireSession(ex);
                Map<String, Object> body = readJsonObject(ex);
                long poolOrderId = longVal(body.get("poolOrderId"), "广场挂单编号");
                StationService svc = this.service;
                svc.cancelPoolOrder(s.user, poolOrderId);
                Snapshot snap = svc.load(s.user);
                sendMutationOk(ex, "公开代取挂单已撤回。", s.user, snap, svc);
            }
            case "/api/pool/claim" -> {
                if (!"POST".equals(method)) { sendJson(ex, 405, errorJson("仅支持 POST")); return; }
                Session s = requireSession(ex);
                Map<String, Object> body = readJsonObject(ex);
                long poolOrderId = longVal(body.get("poolOrderId"), "广场挂单编号");
                String replyNote = str(body.get("replyNote"));
                StationService svc = this.service;
                Delegation del = svc.claimPoolOrder(s.user, poolOrderId, replyNote);
                Snapshot snap = svc.load(s.user);
                sendMutationOk(ex, "抢单成功！运单 " + del.tracking() + " 已转入您的「代取任务」，6 位取件码与详细送达地点【" + del.targetLocation() + "】已解锁。", s.user, snap, svc);
            }
            case "/api/credits/adjust" -> {
                if (!"POST".equals(method)) { sendJson(ex, 405, errorJson("仅支持 POST")); return; }
                Session s = requireSession(ex);
                Map<String, Object> body = readJsonObject(ex);
                String studentId = str(body.get("studentId"));
                int delta = intVal(body.get("delta"), "调整分值");
                String reason = str(body.get("reason"));
                StationService svc = this.service;
                CreditSummary cs = svc.adjustStudentCredit(s.user, studentId, delta, reason);
                Snapshot snap = svc.load(s.user);
                sendMutationOk(ex, "已调整 " + cs.studentName() + "（" + cs.studentId() + "）代取信用分，当前 " + cs.score() + " 分（" + cs.tier() + "）。", s.user, snap, svc);
            }
            case "/api/outbound/estimate" -> {
                if (!"POST".equals(method)) { sendJson(ex, 405, errorJson("仅支持 POST")); return; }
                requireSession(ex);
                Map<String, Object> body = readJsonObject(ex);
                String prov = str(body.get("destProvince"));
                int weightGrams = intVal(body.get("weightGrams"), "重量（克）");
                String carrier = str(body.get("carrier"));
                boolean insured = boolVal(body.get("insured"), false);
                StationService svc = this.service;
                int feeCents = svc.estimateShippingFee(prov, weightGrams, carrier, insured);
                StringBuilder sb = new StringBuilder();
                sb.append("{\"ok\":true,\"feeCents\":").append(feeCents)
                  .append(",\"rule\":").append(q(svc.describeShippingFee())).append('}');
                sendJson(ex, 200, sb.toString());
            }
            case "/api/outbound/create" -> {
                if (!"POST".equals(method)) { sendJson(ex, 405, errorJson("仅支持 POST")); return; }
                Session s = requireSession(ex);
                Map<String, Object> body = readJsonObject(ex);
                StationService svc = this.service;
                OutboundOrder created = svc.createOutboundOrder(s.user,
                        str(body.get("recipientName")),
                        str(body.get("recipientPhone")),
                        str(body.get("destProvince")),
                        str(body.get("destAddress")),
                        str(body.get("itemCategory")),
                        str(body.get("carrier")),
                        intVal(body.get("estWeightGrams"), "预估重量（克）"),
                        boolVal(body.get("insured"), false),
                        str(body.get("studentNote")));
                Snapshot snap = svc.load(s.user);
                String msg = "寄件预约单 " + created.orderNo() + " 已提交（" + created.carrier() + " → "
                        + created.destProvince() + "，预估运费 ¥" + yuanPlain(created.feeCents()) + "），请带件到柜台验视称重。";
                sendMutationOk(ex, msg, s.user, snap, svc);
            }
            case "/api/outbound/weigh" -> {
                if (!"POST".equals(method)) { sendJson(ex, 405, errorJson("仅支持 POST")); return; }
                Session s = requireSession(ex);
                Map<String, Object> body = readJsonObject(ex);
                long orderId = longVal(body.get("orderId"), "寄件单编号");
                int actualWeightGrams = intVal(body.get("actualWeightGrams"), "实称重量（克）");
                boolean inspected = boolVal(body.get("inspected"), false);
                String carrier = str(body.get("carrier"));
                boolean insured = boolVal(body.get("insured"), false);
                StationService svc = this.service;
                OutboundOrder updated = svc.weighOutboundOrder(s.user, orderId, actualWeightGrams, inspected, carrier, insured);
                Snapshot snap = svc.load(s.user);
                String msg = "寄件单 " + updated.orderNo() + " 已通过违禁品验视并核价（实称 "
                        + updated.actualWeightGrams() + "g · 核定运费 ¥" + yuanPlain(updated.feeCents()) + "），待支付出单。";
                sendMutationOk(ex, msg, s.user, snap, svc);
            }
            case "/api/outbound/pay" -> {
                if (!"POST".equals(method)) { sendJson(ex, 405, errorJson("仅支持 POST")); return; }
                Session s = requireSession(ex);
                Map<String, Object> body = readJsonObject(ex);
                long orderId = longVal(body.get("orderId"), "寄件单编号");
                String channel = str(body.get("channel"));
                StationService svc = this.service;
                PaymentOrder po = svc.payOutboundOrder(s.user, orderId, channel);
                Snapshot snap = svc.load(s.user);
                String msg = po.isPaid()
                        ? "寄件运费 ¥" + yuanPlain(po.amountCents()) + " 已通过【" + po.channelLabel() + "】支付成功，出站运单号与离线二维码面单已签发。"
                        : "寄件支付单 " + po.outTradeNo() + "（¥" + yuanPlain(po.amountCents()) + "）已生成，请使用沙箱版支付宝扫码或由柜台核验入账。";
                StringBuilder sb = new StringBuilder(2048);
                sb.append("{\"ok\":true,\"message\":").append(q(msg))
                  .append(",\"payment\":");
                appendPaymentOrder(sb, po, true);
                sb.append(",\"snapshot\":");
                appendSnapshot(sb, s.user, snap, svc);
                sb.append('}');
                sendJson(ex, 200, sb.toString());
            }
            case "/api/outbound/dispatch" -> {
                if (!"POST".equals(method)) { sendJson(ex, 405, errorJson("仅支持 POST")); return; }
                Session s = requireSession(ex);
                Map<String, Object> body = readJsonObject(ex);
                long orderId = longVal(body.get("orderId"), "寄件单编号");
                String courierNote = str(body.get("courierNote"));
                StationService svc = this.service;
                OutboundOrder shipped = svc.dispatchOutboundOrder(s.user, orderId, courierNote);
                Snapshot snap = svc.load(s.user);
                sendMutationOk(ex, "寄件 " + shipped.orderNo() + "（" + shipped.trackingNo() + "）已交接快递员揽收出站。", s.user, snap, svc);
            }
            case "/api/outbound/cancel" -> {
                if (!"POST".equals(method)) { sendJson(ex, 405, errorJson("仅支持 POST")); return; }
                Session s = requireSession(ex);
                Map<String, Object> body = readJsonObject(ex);
                long orderId = longVal(body.get("orderId"), "寄件单编号");
                String reason = str(body.get("reason"));
                StationService svc = this.service;
                OutboundOrder cancelled = svc.cancelOutboundOrder(s.user, orderId, reason);
                Snapshot snap = svc.load(s.user);
                sendMutationOk(ex, "寄件单 " + cancelled.orderNo() + " 已取消；若已通过余额或沙箱支付，运费已自动退回校园余额。", s.user, snap, svc);
            }
            case "/api/outbound/waybill" -> {
                if (!"GET".equals(method)) { sendJson(ex, 405, errorJson("仅支持 GET")); return; }
                Session s = requireSession(ex);
                long orderId = longVal(queryParam(ex.getRequestURI().getRawQuery(), "id"), "寄件单编号");
                StationService svc = this.service;
                String html = svc.outboundWaybillHtml(s.user, orderId);
                StringBuilder sb = new StringBuilder(html.length() + 64);
                sb.append("{\"ok\":true,\"html\":").append(q(html)).append('}');
                sendJson(ex, 200, sb.toString());
            }
            case "/api/wallet/topup" -> {
                if (!"POST".equals(method)) { sendJson(ex, 405, errorJson("仅支持 POST")); return; }
                Session s = requireSession(ex);
                Map<String, Object> body = readJsonObject(ex);
                String studentId = str(body.get("studentId"));
                int amountCents = intVal(body.get("amountCents"), "充值金额");
                String channel = str(body.get("channel"));
                String note = str(body.get("note"));
                StationService svc = this.service;
                WalletRecord wr = svc.counterTopUp(s.user, studentId, amountCents, channel, note);
                Snapshot snap = svc.load(s.user);
                sendMutationOk(ex, "已为 " + wr.studentId() + " 柜台充值 ¥" + yuanPlain(wr.deltaCents())
                        + "（" + wr.channelLabel() + "），当前校园余额 ¥" + BigDecimal.valueOf(wr.balanceAfter(), 2).toPlainString() + "。",
                        s.user, snap, svc);
            }
            case "/api/wallet/recharge" -> {
                if (!"POST".equals(method)) { sendJson(ex, 405, errorJson("仅支持 POST")); return; }
                Session s = requireSession(ex);
                Map<String, Object> body = readJsonObject(ex);
                int amountCents = intVal(body.get("amountCents"), "充值金额");
                String channel = str(body.get("channel"));
                String note = str(body.get("note"));
                StationService svc = this.service;
                PaymentOrder po = svc.createRechargeOrder(s.user, amountCents, channel, note);
                Snapshot snap = svc.load(s.user);
                String msg = "充值订单 " + po.outTradeNo() + "（¥" + yuanPlain(po.amountCents()) + " · "
                        + po.channelLabel() + "）已生成，请扫码支付或出示给柜台站员确认入账。";
                StringBuilder sb = new StringBuilder(2048);
                sb.append("{\"ok\":true,\"message\":").append(q(msg))
                  .append(",\"payment\":");
                appendPaymentOrder(sb, po, true);
                sb.append(",\"snapshot\":");
                appendSnapshot(sb, s.user, snap, svc);
                sb.append('}');
                sendJson(ex, 200, sb.toString());
            }
            case "/api/pay/confirm" -> {
                if (!"POST".equals(method)) { sendJson(ex, 405, errorJson("仅支持 POST")); return; }
                Session s = requireSession(ex);
                Map<String, Object> body = readJsonObject(ex);
                String outTradeNo = str(body.get("outTradeNo"));
                String channel = str(body.get("channel"));
                String note = str(body.get("note"));
                StationService svc = this.service;
                PaymentOrder po = svc.confirmPaymentOrder(s.user, outTradeNo, channel, note);
                Snapshot snap = svc.load(s.user);
                sendMutationOk(ex, "支付单 " + po.outTradeNo() + "（¥" + yuanPlain(po.amountCents())
                        + " · " + po.channelLabel() + "）已柜台核验确认入账。", s.user, snap, svc);
            }
            case "/api/pay/cancel" -> {
                if (!"POST".equals(method)) { sendJson(ex, 405, errorJson("仅支持 POST")); return; }
                Session s = requireSession(ex);
                Map<String, Object> body = readJsonObject(ex);
                String outTradeNo = str(body.get("outTradeNo"));
                StationService svc = this.service;
                svc.cancelPaymentOrder(s.user, outTradeNo);
                Snapshot snap = svc.load(s.user);
                sendMutationOk(ex, "支付单 " + outTradeNo.strip().toUpperCase(Locale.ROOT) + " 已取消。", s.user, snap, svc);
            }
            case "/api/pay/poll" -> {
                if (!"POST".equals(method)) { sendJson(ex, 405, errorJson("仅支持 POST")); return; }
                Session s = requireSession(ex);
                Map<String, Object> body = readJsonObject(ex);
                String outTradeNo = str(body.get("outTradeNo"));
                StationService svc = this.service;
                PaymentOrder po = svc.pollAlipayOrder(s.user, outTradeNo);
                Snapshot snap = svc.load(s.user);
                sendMutationOk(ex, "支付宝沙箱查单成功！支付单 " + po.outTradeNo() + "（¥" + yuanPlain(po.amountCents())
                        + "）已幂等入账生效。", s.user, snap, svc);
            }
            case "/api/pay/alipay-config" -> {
                Session s = requireSession(ex);
                StationService svc = this.service;
                if ("GET".equals(method)) {
                    if (!s.user.isAdmin()) {
                        throw new IllegalArgumentException("仅管理员有权查看支付宝沙箱配置");
                    }
                    StringBuilder sb = new StringBuilder();
                    appendAlipayStatus(sb, svc);
                    sendJson(ex, 200, sb.toString());
                    return;
                }
                if (!"POST".equals(method)) { sendJson(ex, 405, errorJson("仅支持 GET 或 POST")); return; }
                Map<String, Object> body = readJsonObject(ex);
                AlipayConfig cur = svc.getAlipayConfig();
                String gatewayUrl = str(body.get("gatewayUrl")).isBlank() ? cur.gatewayUrl() : str(body.get("gatewayUrl")).strip();
                String appId = str(body.get("appId")).isBlank() ? cur.appId() : str(body.get("appId")).strip();
                String appPrivateKey = str(body.get("appPrivateKey")).strip();
                String alipayPublicKey = str(body.get("alipayPublicKey")).strip();
                String notifyUrl = body.containsKey("notifyUrl") ? str(body.get("notifyUrl")).strip() : cur.notifyUrl();
                boolean sandbox = boolVal(body.get("sandbox"), cur.sandbox());
                boolean persist = boolVal(body.get("persistLocal"), false);
                AlipayConfig next = new AlipayConfig(gatewayUrl, appId, appPrivateKey, alipayPublicKey, notifyUrl, sandbox);
                svc.updateAlipayConfig(s.user, next, persist);
                Snapshot snap = svc.load(s.user);
                sendMutationOk(ex, "支付宝官方沙箱配置已更新（" + svc.getAlipayConfig().maskedSummary() + "）。", s.user, snap, svc);
            }
            case "/api/pay/alipay/notify" -> {
                if (!"POST".equals(method)) { sendPlain(ex, 405, "failure"); return; }
                String rawBody = readRawBody(ex, MAX_BODY_BYTES);
                Map<String, String> params = parseFormUrlEncoded(rawBody);
                try {
                    String res = this.service.handleAlipayNotify(params);
                    sendPlain(ex, 200, "success".equals(res) || "ignored".equals(res) ? "success" : "failure");
                } catch (RuntimeException err) {
                    System.err.println("[AlipayNotify] Rejected callback: " + err.getMessage());
                    sendPlain(ex, 400, "failure");
                }
            }
            case "/api/pay/status" -> {
                if (!"GET".equals(method)) { sendJson(ex, 405, errorJson("仅支持 GET")); return; }
                Session s = requireSession(ex);
                Map<String, String> qm = parseFormUrlEncoded(ex.getRequestURI().getRawQuery());
                String outTradeNo = str(qm.get("outTradeNo"));
                StationService svc = this.service;
                StationService.PaymentStatusView st = svc.getPaymentStatus(s.user, outTradeNo);
                StringBuilder sb = new StringBuilder(1024);
                sb.append("{\"ok\":true,\"status\":").append(q(st.payment().status()))
                  .append(",\"paid\":").append(st.payment().isPaid())
                  .append(",\"expired\":").append(st.expired())
                  .append(",\"remainingSeconds\":").append(st.remainingSeconds())
                  .append(",\"walletCents\":").append(st.walletCents())
                  .append(",\"payment\":");
                appendPaymentOrder(sb, st.payment(), false);
                sb.append('}');
                sendJson(ex, 200, sb.toString());
            }
            case "/api/pay/personal/qr" -> {
                if (!"GET".equals(method)) { sendPlain(ex, 405, "Method Not Allowed"); return; }
                Map<String, String> qm = parseFormUrlEncoded(ex.getRequestURI().getRawQuery());
                String qTok = str(qm.get("token"));
                if (!qTok.isEmpty()) {
                    Session qs = sessions.get(qTok);
                    if (qs == null || System.currentTimeMillis() - qs.lastSeen > SESSION_TTL_MS) {
                        sendPlain(ex, 401, "Unauthorized");
                        return;
                    }
                    qs.lastSeen = System.currentTimeMillis();
                } else {
                    requireSession(ex);
                }
                String ch = str(qm.get("channel"));
                StationQrAsset asset = this.service.loadPersonalQrAsset(ch);
                if (asset == null || asset.data().length == 0) {
                    sendJson(ex, 404, errorJson("管理员尚未上传该渠道的个人收款码"));
                    return;
                }
                byte[] img = asset.dataCopy();
                ex.getResponseHeaders().set("Content-Type", asset.mime());
                ex.getResponseHeaders().set("Cache-Control", "no-cache, no-store");
                ex.getResponseHeaders().set("ETag", "\"" + asset.sha256().substring(0, Math.min(16, asset.sha256().length())) + "\"");
                ex.sendResponseHeaders(200, img.length);
                try (OutputStream out = ex.getResponseBody()) {
                    out.write(img);
                }
            }
            case "/api/pay/personal/config" -> {
                Session s = requireSession(ex);
                StationService svc = this.service;
                if ("GET".equals(method)) {
                    if (!s.user.isAdmin()) throw new IllegalArgumentException("仅管理员有权查看个人收款码与自动回调配置");
                    StringBuilder sb = new StringBuilder(1024);
                    appendPersonalPayStatus(sb, svc, true);
                    sendJson(ex, 200, sb.toString());
                    return;
                }
                if (!"POST".equals(method)) { sendJson(ex, 405, errorJson("仅支持 GET 或 POST")); return; }
                Map<String, Object> body = readJsonObject(ex, 2 * 1024 * 1024);
                String action = str(body.get("action")).strip().toLowerCase(Locale.ROOT);
                String msg;
                if ("upload_qr".equals(action)) {
                    String ch = str(body.get("channel"));
                    byte[] imgBytes = decodeBase64Photo(str(body.get("qrBase64")));
                    StationQrAsset saved = svc.uploadPersonalQrAsset(s.user, ch, imgBytes);
                    msg = saved.channelLabel() + "个人收款码已上传生效（" + (saved.sizeBytes() / 1024) + " KB）。";
                } else if ("delete_qr".equals(action)) {
                    String ch = str(body.get("channel"));
                    svc.deletePersonalQrAsset(s.user, ch);
                    msg = "已清除该渠道个人收款码。";
                } else if ("rotate_token".equals(action)) {
                    boolean persist = boolVal(body.get("persistLocal"), false);
                    PersonalPayConfig next = svc.rotatePersonalPayToken(s.user, persist);
                    msg = "回调密钥已轮换（新摘要 " + next.maskedToken() + "），请同步更新手机快捷指令。";
                } else {
                    PersonalPayConfig cur = svc.getPersonalPayConfig();
                    String tok = str(body.get("callbackToken")).strip();
                    String email = body.containsKey("ownerEmail") ? str(body.get("ownerEmail")).strip() : cur.ownerEmail();
                    String baseUrl = body.containsKey("publicBaseUrl") ? str(body.get("publicBaseUrl")).strip() : cur.publicBaseUrl();
                    int expMin = body.containsKey("expireMinutes") ? intVal(body.get("expireMinutes"), "订单有效期") : cur.expireMinutes();
                    boolean autoEmail = boolVal(body.get("autoEmailOnOrder"), cur.autoEmailOnOrder());
                    boolean persist = boolVal(body.get("persistLocal"), false);
                    svc.updatePersonalPayConfig(s.user, new PersonalPayConfig(tok, email, baseUrl, expMin, autoEmail), persist);
                    msg = "个人收款码自动核验配置已保存生效。";
                }
                Snapshot snap = svc.load(s.user);
                sendMutationOk(ex, msg, s.user, snap, svc);
            }
            case "/api/pay/personal/callback" -> {
                if (!"POST".equals(method)) { sendJson(ex, 405, errorJson("仅支持 POST")); return; }
                String rawBody = readRawBody(ex, MAX_BODY_BYTES);
                String headerTok = ex.getRequestHeaders().getFirst("X-Callback-Token");
                if (headerTok == null || headerTok.isBlank()) {
                    String auth = ex.getRequestHeaders().getFirst("Authorization");
                    if (auth != null && auth.regionMatches(true, 0, "Bearer ", 0, 7)) {
                        headerTok = auth.substring(7).strip();
                    }
                }
                String headerSig = ex.getRequestHeaders().getFirst("X-Signature");
                Map<String, Object> body;
                String ct = Objects.toString(ex.getRequestHeaders().getFirst("Content-Type"), "").toLowerCase(Locale.ROOT);
                if (ct.contains("application/x-www-form-urlencoded")) {
                    body = new LinkedHashMap<>(parseFormUrlEncoded(rawBody));
                } else if (rawBody.strip().startsWith("{")) {
                    Object parsed = new MiniJsonParser(rawBody.strip()).parseValue();
                    if (!(parsed instanceof Map<?, ?> m)) throw new IllegalArgumentException("回调 JSON 必须是对象");
                    @SuppressWarnings("unchecked")
                    Map<String, Object> casted = (Map<String, Object>) m;
                    body = casted;
                } else {
                    body = new LinkedHashMap<>();
                    body.put("text", rawBody);
                }
                String tok = (headerTok != null && !headerTok.isBlank()) ? headerTok : str(body.get("token"));
                String ch = str(body.get("channel"));
                String amt = str(body.get("amount"));
                Integer centsObj = body.get("amountCents") == null ? null : intVal(body.get("amountCents"), "金额(分)");
                String text = str(body.get("text"));
                if (text.isEmpty()) text = str(body.get("msg"));
                if (text.isEmpty()) text = str(body.get("content"));
                String gwNo = str(body.get("tradeNo"));
                PaymentOrder settled = this.service.handlePersonalPayCallback(tok, headerSig, rawBody, ch, amt, centsObj, text, gwNo);
                StringBuilder sb = new StringBuilder(512);
                sb.append("{\"ok\":true,\"settled\":true,\"outTradeNo\":").append(q(settled.outTradeNo()))
                  .append(",\"amountCents\":").append(settled.amountCents())
                  .append(",\"payableCents\":").append(settled.payableCents())
                  .append(",\"channel\":").append(q(settled.channel()))
                  .append(",\"message\":").append(q("收款自动核验成功！订单 " + settled.outTradeNo() + "（¥" + yuanPlain(settled.amountCents()) + "）已入账"))
                  .append('}');
                sendJson(ex, 200, sb.toString());
            }
            case "/api/pay/personal/test-callback" -> {
                if (!"POST".equals(method)) { sendJson(ex, 405, errorJson("仅支持 POST")); return; }
                Session s = requireSession(ex);
                Map<String, Object> body = readJsonObject(ex);
                String ch = str(body.get("channel"));
                String amt = str(body.get("amount"));
                String text = str(body.get("text"));
                StationService svc = this.service;
                PaymentOrder settled = svc.testPersonalPayCallback(s.user, ch, amt, text);
                Snapshot snap = svc.load(s.user);
                sendMutationOk(ex, "自动回调模拟成功！已精确匹配并入账订单 " + settled.outTradeNo()
                        + "（实付 ¥" + yuanPlain(settled.payableCents()) + " → 到账 ¥" + yuanPlain(settled.amountCents()) + "）。",
                        s.user, snap, svc);
            }
            case "/api/pay/personal/notify-owner" -> {
                if (!"POST".equals(method)) { sendJson(ex, 405, errorJson("仅支持 POST")); return; }
                Session s = requireSession(ex);
                Map<String, Object> body = readJsonObject(ex);
                String outTradeNo = str(body.get("outTradeNo"));
                StationService svc = this.service;
                String msg = svc.notifyOwnerPaymentSubmitted(s.user, outTradeNo);
                sendJson(ex, 200, "{\"ok\":true,\"message\":" + q(msg) + "}");
            }
            case "/api/pay/personal/quick-approve" -> {
                if ("GET".equals(method)) {
                    Map<String, String> qm = parseFormUrlEncoded(ex.getRequestURI().getRawQuery());
                    String payNo = str(qm.get("payNo"));
                    long exp = parseLongSafe(qm.get("exp"));
                    String sig = str(qm.get("sig"));
                    try {
                        StationService.QuickApprovePreview pv = this.service.inspectQuickApprove(payNo, exp, sig);
                        sendHtml(ex, 200, renderQuickApproveHtml(pv, exp, sig, false, null));
                    } catch (RuntimeException err) {
                        sendHtml(ex, 400, renderQuickApproveErrorHtml(err.getMessage()));
                    }
                } else if ("POST".equals(method)) {
                    String rawBody = readRawBody(ex, MAX_BODY_BYTES);
                    Map<String, String> fm = parseFormUrlEncoded(rawBody);
                    String payNo = str(fm.get("payNo"));
                    long exp = parseLongSafe(fm.get("exp"));
                    String sig = str(fm.get("sig"));
                    try {
                        PaymentOrder done = this.service.executeQuickApprove(payNo, exp, sig);
                        StationService.QuickApprovePreview pv = new StationService.QuickApprovePreview(done, done.studentId(), 0L, false);
                        sendHtml(ex, 200, renderQuickApproveHtml(pv, exp, sig, true,
                                "已确认收到 ¥" + yuanPlain(done.payableCents()) + " 并自动入账学生钱包 ¥" + yuanPlain(done.amountCents()) + "！学生端页面 2 秒内自动显示支付成功。"));
                    } catch (RuntimeException err) {
                        sendHtml(ex, 400, renderQuickApproveErrorHtml(err.getMessage()));
                    }
                } else {
                    sendPlain(ex, 405, "Method Not Allowed");
                }
            }
            case "/api/parcels/relocate" -> {
                if (!"POST".equals(method)) { sendJson(ex, 405, errorJson("仅支持 POST")); return; }
                Session s = requireSession(ex);
                Map<String, Object> body = readJsonObject(ex);
                long parcelId = longVal(body.get("parcelId"), "包裹编号");
                String targetSlotId = str(body.get("targetSlotId"));
                String reason = str(body.get("reason"));
                StationService svc = this.service;
                Parcel moved = svc.relocateParcel(s.user, parcelId, targetSlotId, reason);
                Snapshot snap = svc.load(s.user);
                sendMutationOk(ex, "运单 " + moved.tracking() + " 已移库至货位 " + moved.slotId() + "，已通知收件人。", s.user, snap, svc);
            }
            case "/api/students" -> {
                if (!"POST".equals(method)) { sendJson(ex, 405, errorJson("仅支持 POST")); return; }
                Session s = requireSession(ex);
                Map<String, Object> body = readJsonObject(ex);
                boolean create = boolVal(body.get("create"), false);
                User student = new User(
                    str(body.get("id")),
                    str(body.get("name")),
                    "STUDENT",
                    str(body.get("phone")),
                    str(body.get("email")),
                    boolVal(body.get("active"), true)
                );
                String password = str(body.get("password"));
                StationService svc = this.service;
                svc.saveStudent(s.user, student, password, create);
                Snapshot snap = svc.load(s.user);
                sendMutationOk(ex, "学生信息已保存。", s.user, snap, svc);
            }
            case "/api/staff" -> {
                if (!"POST".equals(method)) { sendJson(ex, 405, errorJson("仅支持 POST")); return; }
                Session s = requireSession(ex);
                Map<String, Object> body = readJsonObject(ex);
                boolean create = boolVal(body.get("create"), false);
                String id = str(body.get("id"));
                boolean active = boolVal(body.get("active"), true);
                User staffUser = new User(id, str(body.get("name")), "STAFF",
                        str(body.get("phone")), str(body.get("email")), active);
                String password = str(body.get("password"));
                StationService svc = this.service;
                svc.saveStaff(s.user, staffUser, password, create);
                if (!create && (!active || !password.isBlank())) {
                    sessions.entrySet().removeIf(e -> e.getValue().user.id().equalsIgnoreCase(id.strip()));
                }
                Snapshot snap = svc.load(s.user);
                sendMutationOk(ex, "站员账号已保存。", s.user, snap, svc);
            }
            case "/api/slots" -> {
                if (!"POST".equals(method)) { sendJson(ex, 405, errorJson("仅支持 POST")); return; }
                Session s = requireSession(ex);
                Map<String, Object> body = readJsonObject(ex);
                boolean create = boolVal(body.get("create"), false);
                Slot slot = new Slot(
                    str(body.get("id")),
                    str(body.get("zone")),
                    str(body.get("kindId")),
                    boolVal(body.get("active"), true)
                );
                StationService svc = this.service;
                svc.saveSlot(s.user, slot, create);
                Snapshot snap = svc.load(s.user);
                sendMutationOk(ex, "货位信息已保存。", s.user, snap, svc);
            }
            case "/api/slots/batch" -> {
                if (!"POST".equals(method)) { sendJson(ex, 405, errorJson("仅支持 POST")); return; }
                Session s = requireSession(ex);
                Map<String, Object> body = readJsonObject(ex);
                String prefix = str(body.get("prefix"));
                String zone = str(body.get("zone"));
                String kindId = str(body.get("kindId"));
                int startNo = intVal(body.get("startNo"), "起始编号");
                int count = intVal(body.get("count"), "新增数量");
                StationService svc = this.service;
                int created = svc.batchCreateSlots(s.user, prefix, zone, kindId, startNo, count);
                Snapshot snap = svc.load(s.user);
                sendMutationOk(ex, "已成功在 " + zone.strip() + " 批量新增 " + created + " 个货位。", s.user, snap, svc);
            }
            case "/api/notices" -> {
                if (!"POST".equals(method)) { sendJson(ex, 405, errorJson("仅支持 POST")); return; }
                Session s = requireSession(ex);
                Map<String, Object> body = readJsonObject(ex);
                String target = str(body.get("targetStudentId")).strip();
                String content = str(body.get("body"));
                StationService svc = this.service;
                int sentCount = svc.publishNotice(s.user, target, content);
                Snapshot snap = svc.load(s.user);
                String msg = (target.isEmpty() || "ALL".equalsIgnoreCase(target))
                        ? "全站公告已送达 " + sentCount + " 名活跃学生。"
                        : "定向站内通知已发送至 " + target + "。";
                sendMutationOk(ex, msg, s.user, snap, svc);
            }
            case "/api/kinds" -> {
                if (!"POST".equals(method)) { sendJson(ex, 405, errorJson("仅支持 POST")); return; }
                Session s = requireSession(ex);
                Map<String, Object> body = readJsonObject(ex);
                boolean create = boolVal(body.get("create"), false);
                Kind kind = new Kind(
                    str(body.get("id")),
                    str(body.get("name")),
                    intVal(body.get("freeHours"), "免费时长"),
                    intVal(body.get("dailyCents"), "日费用"),
                    boolVal(body.get("active"), true)
                );
                StationService svc = this.service;
                svc.saveKind(s.user, kind, create);
                Snapshot snap = svc.load(s.user);
                sendMutationOk(ex, "快递类型与收费标准已保存。", s.user, snap, svc);
            }
            case "/api/me/email" -> {
                if (!"POST".equals(method)) { sendJson(ex, 405, errorJson("仅支持 POST")); return; }
                Session s = requireSession(ex);
                Map<String, Object> body = readJsonObject(ex);
                String email = str(body.get("email")).strip();
                StationService svc = this.service;
                svc.updateOwnEmail(s.user, email);
                Snapshot snap = svc.load(s.user);
                String msg = email.isEmpty() ? "已清空提醒邮箱。" : "提醒邮箱已更新为：" + email;
                sendMutationOk(ex, msg, s.user, snap, svc);
            }
            case "/api/me/profile" -> {
                if (!"POST".equals(method)) { sendJson(ex, 405, errorJson("仅支持 POST")); return; }
                Session s = requireSession(ex);
                Map<String, Object> body = readJsonObject(ex);
                String phone = str(body.get("phone")).strip();
                String email = str(body.get("email")).strip();
                StationService svc = this.service;
                svc.updateOwnProfile(s.user, phone, email);
                Snapshot snap = svc.load(s.user);
                sendMutationOk(ex, "个人资料与提醒设置已保存。", s.user, snap, svc);
            }
            case "/api/mail/config" -> {
                Session s = requireSession(ex);
                StationService svc = this.service;
                if ("GET".equals(method)) {
                    if (!s.user.isAdmin()) {
                        throw new IllegalArgumentException("仅管理员有权查看 QQ 邮箱通道配置");
                    }
                    StringBuilder sb = new StringBuilder();
                    appendMailStatus(sb, svc);
                    sendJson(ex, 200, sb.toString());
                    return;
                }
                if (!"POST".equals(method)) { sendJson(ex, 405, errorJson("仅支持 GET 或 POST")); return; }
                Map<String, Object> body = readJsonObject(ex);
                MailConfig cur = svc.getMailConfig();
                String host = str(body.get("host")).isBlank() ? cur.host() : str(body.get("host")).strip();
                int port = body.containsKey("port") ? intVal(body.get("port"), "SMTP 端口") : cur.port();
                String from = str(body.get("fromAddress")).isBlank() ? cur.fromAddress() : str(body.get("fromAddress")).strip();
                String user = str(body.get("username")).isBlank() ? from : str(body.get("username")).strip();
                String pass = str(body.get("password")).strip();
                int lead = body.containsKey("leadHours") ? intVal(body.get("leadHours"), "提前提醒窗口") : cur.leadHours();
                boolean auto = boolVal(body.get("autoEnabled"), cur.autoEnabled());
                int interval = body.containsKey("scanIntervalSec") ? intVal(body.get("scanIntervalSec"), "巡检周期") : cur.scanIntervalSec();
                boolean persist = boolVal(body.get("persistLocal"), false);
                boolean sendTest = boolVal(body.get("sendTest"), false);
                String testEmail = str(body.get("testEmail")).strip();

                MailConfig next = new MailConfig(host, port, user, pass, from, MailConfig.DEFAULT_FROM_NAME, lead, auto, interval);
                svc.updateMailConfig(s.user, next, persist);
                String msg = "QQ 邮箱提醒配置已更新（" + svc.getMailConfig().maskedSummary() + "）。";
                if (sendTest) {
                    msg = svc.sendTestEmail(s.user, testEmail.isEmpty() ? from : testEmail);
                }
                Snapshot snap = svc.load(s.user);
                sendMutationOk(ex, msg, s.user, snap, svc);
            }
            case "/api/reminders/scan" -> {
                if (!"POST".equals(method)) { sendJson(ex, 405, errorJson("仅支持 POST")); return; }
                Session s = requireSession(ex);
                StationService svc = this.service;
                StationService.ReminderBatchReport report = svc.triggerExpiryReminders(s.user);
                Snapshot snap = svc.load(s.user);
                StringBuilder sb = new StringBuilder();
                sb.append("{\"ok\":true,\"message\":").append(q(report.summary()))
                  .append(",\"report\":{\"scanned\":").append(report.scanned())
                  .append(",\"queued\":").append(report.queued())
                  .append(",\"sent\":").append(report.sent())
                  .append(",\"failed\":").append(report.failed())
                  .append(",\"skippedNoEmail\":").append(report.skippedNoEmail())
                  .append(",\"skippedNoSmtp\":").append(report.skippedNoSmtp())
                  .append("},\"snapshot\":");
                appendSnapshot(sb, s.user, snap, svc);
                sb.append('}');
                sendJson(ex, 200, sb.toString());
            }
            case "/api/reminders/send" -> {
                if (!"POST".equals(method)) { sendJson(ex, 405, errorJson("仅支持 POST")); return; }
                Session s = requireSession(ex);
                Map<String, Object> body = readJsonObject(ex);
                long parcelId = longVal(body.get("parcelId"), "包裹编号");
                String overrideEmail = str(body.get("email")).strip();
                StationService svc = this.service;
                EmailReminder res = svc.sendManualParcelReminder(s.user, parcelId, overrideEmail);
                Snapshot snap = svc.load(s.user);
                String msg = "运单 " + res.tracking() + " 邮件提醒状态：" + res.statusLabel()
                        + "\n收件邮箱：" + res.recipientEmail() + "\n" + res.detail();
                sendMutationOk(ex, msg, s.user, snap, svc);
            }
            case "/api/sms/parcel" -> {
                if (!"POST".equals(method)) { sendJson(ex, 405, errorJson("仅支持 POST")); return; }
                Session s = requireSession(ex);
                Map<String, Object> body = readJsonObject(ex);
                long parcelId = longVal(body.get("parcelId"), "包裹编号");
                String overridePhone = str(body.get("phone")).strip();
                String scene = str(body.get("scene")).strip();
                StationService svc = this.service;
                SmsRecord rec = svc.sendParcelSms(s.user, parcelId, overridePhone, scene);
                Snapshot snap = svc.load(s.user);
                String msg = "包裹 " + rec.tracking() + " 短信处理完成：" + rec.statusLabel()
                        + "（" + rec.channelLabel() + "）\n收件手机号：" + rec.phone()
                        + "\n短信正文：" + rec.content();
                sendMutationOk(ex, msg, s.user, snap, svc);
            }
            case "/api/sms/custom" -> {
                if (!"POST".equals(method)) { sendJson(ex, 405, errorJson("仅支持 POST")); return; }
                Session s = requireSession(ex);
                Map<String, Object> body = readJsonObject(ex);
                String studentId = str(body.get("studentId")).strip();
                String phone = str(body.get("phone")).strip();
                String content = str(body.get("content")).strip();
                StationService svc = this.service;
                SmsRecord rec = svc.sendCustomSms(s.user, studentId, phone, content);
                Snapshot snap = svc.load(s.user);
                String msg = "自定义手机短信处理完成：" + rec.statusLabel() + "（" + rec.channelLabel()
                        + "）\n收件手机号：" + rec.phone() + "\n短信正文：" + rec.content();
                sendMutationOk(ex, msg, s.user, snap, svc);
            }
            case "/api/sms/config" -> {
                Session s = requireSession(ex);
                StationService svc = this.service;
                if ("GET".equals(method)) {
                    if (!s.user.isAdmin()) {
                        throw new IllegalArgumentException("仅管理员有权查看多通道短信网关配置");
                    }
                    StringBuilder sb = new StringBuilder();
                    appendSmsStatus(sb, svc);
                    sendJson(ex, 200, sb.toString());
                    return;
                }
                if (!"POST".equals(method)) { sendJson(ex, 405, errorJson("仅支持 GET 或 POST")); return; }
                Map<String, Object> body = readJsonObject(ex);
                SmsConfig cur = svc.getSmsConfig();
                String provider = body.containsKey("provider") ? str(body.get("provider")).strip() : cur.provider();
                String signName = body.containsKey("signName") ? str(body.get("signName")).strip() : cur.signName();
                String aliEp = body.containsKey("aliyunEndpoint") ? str(body.get("aliyunEndpoint")).strip() : cur.aliyunEndpoint();
                String aliKey = body.containsKey("aliyunAccessKeyId") ? str(body.get("aliyunAccessKeyId")).strip() : cur.aliyunAccessKeyId();
                String aliSec = str(body.get("aliyunAccessKeySecret")).strip();
                String aliTpl = body.containsKey("aliyunTemplateCode") ? str(body.get("aliyunTemplateCode")).strip() : cur.aliyunTemplateCode();
                String hookUrl = body.containsKey("webhookUrl") ? str(body.get("webhookUrl")).strip() : cur.webhookUrl();
                String hookTok = str(body.get("webhookToken")).strip();
                boolean autoOnReceive = boolVal(body.get("autoOnReceive"), cur.autoOnReceive());
                boolean persist = boolVal(body.get("persistLocal"), false);
                boolean sendTest = boolVal(body.get("sendTest"), false);
                String testPhone = str(body.get("testPhone")).strip();

                SmsConfig next = new SmsConfig(provider, signName, aliEp, aliKey, aliSec, aliTpl, hookUrl, hookTok, autoOnReceive);
                svc.updateSmsConfig(s.user, next, persist);
                String msg = "多通道短信网关配置已更新（" + svc.getSmsConfig().maskedSummary() + "）。";
                if (sendTest) {
                    SmsRecord testRec = svc.sendTestSms(s.user, testPhone);
                    msg = "短信配置已保存，测试短信结果：" + testRec.statusLabel() + "（" + testRec.channelLabel()
                            + "）\n收件手机号：" + testRec.phone() + "\n" + testRec.content();
                }
                Snapshot snap = svc.load(s.user);
                sendMutationOk(ex, msg, s.user, snap, svc);
            }
            case "/api/sms/test" -> {
                if (!"POST".equals(method)) { sendJson(ex, 405, errorJson("仅支持 POST")); return; }
                Session s = requireSession(ex);
                Map<String, Object> body = readJsonObject(ex);
                String phone = str(body.get("phone")).strip();
                StationService svc = this.service;
                SmsRecord rec = svc.sendTestSms(s.user, phone);
                Snapshot snap = svc.load(s.user);
                String msg = "测试短信已触发：" + rec.statusLabel() + "（" + rec.channelLabel()
                        + "）\n收件手机号：" + rec.phone() + "\n" + rec.content();
                sendMutationOk(ex, msg, s.user, snap, svc);
            }
            case "/api/reset-demo" -> {
                if (!"POST".equals(method)) { sendJson(ex, 405, errorJson("仅支持 POST")); return; }
                Session s = requireSession(ex);
                if (!s.user.isAdmin()) {
                    throw new IllegalArgumentException("仅管理员有权重置演示数据库");
                }
                if (!canResetDemo) {
                    sendJson(ex, 400, errorJson("当前数据库模式不支持一键重置演示库"));
                    return;
                }
                synchronized (resetLock) {
                    long nowMs = System.currentTimeMillis();
                    if (nowMs - lastResetMs < RESET_COOLDOWN_MS) {
                        throw new IllegalStateException("刚刚已完成重置，请稍候几秒再试");
                    }
                    StationService prevService = this.service;
                    // 验证当前账号在数据库内仍有效（先验证再重置，重置成功后再清理会话）
                    prevService.load(s.user);
                    try (Connection c = db.open(); Statement st = c.createStatement()) {
                        st.execute("DROP ALL OBJECTS");
                        st.execute("CHECKPOINT SYNC");
                    }
                    Bootstrap.initialize(db, true);
                    this.service = new StationService(db);
                    for (Session existing : sessions.values()) {
                        prevService.logout(existing.user);
                    }
                    prevService.close();
                    sessions.clear();
                    lastResetMs = System.currentTimeMillis();
                }
                sendJson(ex, 200, "{\"ok\":true,\"relogin\":true,\"message\":\"演示数据库已恢复为初始 196 条台账，请重新登录。\"}");
            }
            default -> sendJson(ex, 404, errorJson("未找到接口路径"));
        }
    }

    private void sendMutationOk(HttpExchange ex, String message, User actor, Snapshot snap, StationService svc) throws IOException {
        StringBuilder sb = new StringBuilder();
        sb.append("{\"ok\":true,\"message\":").append(q(message)).append(",\"snapshot\":");
        appendSnapshot(sb, actor, snap, svc);
        sb.append('}');
        sendJson(ex, 200, sb.toString());
    }

    private void handleStatic(HttpExchange ex, String method, String path) throws IOException {
        String rel = "/".equals(path) ? "index.html" : path.replaceFirst("^/+", "");
        if (rel.contains("..") || rel.contains("\\")) {
            sendJson(ex, 403, errorJson("非法路径"));
            return;
        }
        Path file = webRoot.resolve(rel).normalize();
        if (!file.startsWith(webRoot) || !Files.isRegularFile(file)) {
            sendJson(ex, 404, errorJson("文件不存在"));
            return;
        }
        byte[] content = Files.readAllBytes(file);
        String etag = "\"" + shortSha(content) + "\"";
        String inm = ex.getRequestHeaders().getFirst("If-None-Match");
        String fileName = file.getFileName().toString();
        int dot = fileName.lastIndexOf('.');
        String ext = dot >= 0 ? fileName.substring(dot).toLowerCase(Locale.ROOT) : "";
        String mime = MIME.getOrDefault(ext, "application/octet-stream");

        Headers h = ex.getResponseHeaders();
        h.set("Content-Type", mime);
        h.set("ETag", etag);
        h.set("X-Content-Type-Options", "nosniff");
        h.set("Referrer-Policy", "same-origin");
        h.set("X-Frame-Options", "SAMEORIGIN");
        boolean versioned = hasNonEmptyQueryParam(ex.getRequestURI().getRawQuery(), "v");
        boolean cacheableAsset = versioned && (".woff".equals(ext) || ".woff2".equals(ext) || ".png".equals(ext) || ".svg".equals(ext) || ".webp".equals(ext) || ".ico".equals(ext));
        h.set("Cache-Control", cacheableAsset ? "public, max-age=604800" : "no-cache");

        if (etag.equals(inm)) {
            ex.sendResponseHeaders(304, -1);
            return;
        }
        if ("HEAD".equals(method)) {
            ex.sendResponseHeaders(200, -1);
            return;
        }
        ex.sendResponseHeaders(200, content.length);
        try (OutputStream out = ex.getResponseBody()) {
            out.write(content);
        }
    }

    private void registerSession(Session next) {
        long now = System.currentTimeMillis();
        sessions.entrySet().removeIf(e -> {
            if (now - e.getValue().lastSeen > SESSION_TTL_MS) {
                this.service.logout(e.getValue().user);
                return true;
            }
            return false;
        });
        while (sessions.size() >= MAX_SESSIONS) {
            String oldestKey = null;
            long oldestTs = Long.MAX_VALUE;
            for (var e : sessions.entrySet()) {
                if (e.getValue().lastSeen < oldestTs) {
                    oldestTs = e.getValue().lastSeen;
                    oldestKey = e.getKey();
                }
            }
            if (oldestKey == null) break;
            Session evicted = sessions.remove(oldestKey);
            if (evicted != null) this.service.logout(evicted.user);
        }
        sessions.put(next.token, next);
    }

    private Session requireSession(HttpExchange ex) {
        String token = extractToken(ex);
        if (token == null || token.isEmpty()) throw new IllegalArgumentException("请先登录");
        Session s = sessions.get(token);
        if (s == null) throw new IllegalArgumentException("请先登录");
        long now = System.currentTimeMillis();
        if (now - s.lastSeen > SESSION_TTL_MS) {
            sessions.remove(token);
            this.service.logout(s.user);
            throw new IllegalArgumentException("请先登录");
        }
        s.lastSeen = now;
        return s;
    }

    private String extractToken(HttpExchange ex) {
        String auth = ex.getRequestHeaders().getFirst("Authorization");
        if (auth != null && auth.startsWith("Bearer ")) {
            return auth.substring(7).strip();
        }
        String custom = ex.getRequestHeaders().getFirst("X-Station-Token");
        return custom == null ? null : custom.strip();
    }

    private String newToken() {
        byte[] raw = new byte[24];
        random.nextBytes(raw);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
    }

    private String clientIp(HttpExchange ex) {
        String forwarded = ex.getRequestHeaders().getFirst("X-Real-IP");
        if (forwarded != null && !forwarded.isBlank()) return forwarded.strip();
        return ex.getRemoteAddress().getAddress().getHostAddress();
    }

    private void enforceLoginRateLimit(String ip) {
        long now = System.currentTimeMillis();
        Deque<Long> bucket = loginBuckets.computeIfAbsent(ip, k -> new ArrayDeque<>());
        synchronized (bucket) {
            while (!bucket.isEmpty() && now - bucket.peekFirst() > 60_000L) {
                bucket.pollFirst();
            }
            if (bucket.size() >= MAX_LOGIN_PER_MIN) {
                throw new IllegalStateException("登录尝试过于频繁，请一分钟后再试");
            }
            bucket.addLast(now);
        }
        if (loginBuckets.size() > 512) {
            loginBuckets.entrySet().removeIf(e -> {
                synchronized (e.getValue()) {
                    return e.getValue().isEmpty() || now - e.getValue().peekLast() > 60_000L;
                }
            });
        }
    }

    private void enforceAuthMailRateLimit(String ip) {
        long now = System.currentTimeMillis();
        Deque<Long> bucket = authMailBuckets.computeIfAbsent(ip, k -> new ArrayDeque<>());
        synchronized (bucket) {
            while (!bucket.isEmpty() && now - bucket.peekFirst() > 600_000L) {
                bucket.pollFirst();
            }
            if (bucket.size() >= 15) {
                throw new IllegalStateException("验证码请求过于频繁，请稍后再试");
            }
            bucket.addLast(now);
        }
        if (authMailBuckets.size() > 512) {
            authMailBuckets.entrySet().removeIf(e -> {
                synchronized (e.getValue()) {
                    return e.getValue().isEmpty() || now - e.getValue().peekLast() > 600_000L;
                }
            });
        }
    }

    private void appendSnapshot(StringBuilder sb, User actor, Snapshot data, StationService svc) {
        LocalDateTime now = data.now();
        boolean isStudent = actor.isStudent();
        User liveActor = data.users().stream().filter(u -> u.id().equals(actor.id())).findFirst().orElse(actor);
        sb.append("{\"mode\":").append(q(modeLabel))
          .append(",\"now\":").append(q(FULL.format(now)))
          .append(",\"actor\":");
        appendUser(sb, liveActor);

        sb.append(",\"users\":[");
        for (int i = 0; i < data.users().size(); i++) {
            if (i > 0) sb.append(',');
            appendUser(sb, data.users().get(i));
        }
        sb.append("],\"kinds\":[");
        for (int i = 0; i < data.kinds().size(); i++) {
            if (i > 0) sb.append(',');
            Kind k = data.kinds().get(i);
            sb.append("{\"id\":").append(q(k.id()))
              .append(",\"name\":").append(q(k.name()))
              .append(",\"freeHours\":").append(k.freeHours())
              .append(",\"dailyCents\":").append(k.dailyCents())
              .append(",\"active\":").append(k.active()).append('}');
        }
        sb.append("],\"slots\":[");
        for (int i = 0; i < data.slots().size(); i++) {
            if (i > 0) sb.append(',');
            Slot s = data.slots().get(i);
            sb.append("{\"id\":").append(q(s.id()))
              .append(",\"zone\":").append(q(s.zone()))
              .append(",\"kindId\":").append(q(s.kindId()))
              .append(",\"active\":").append(s.active()).append('}');
        }
        sb.append("],\"parcels\":[");
        for (int i = 0; i < data.parcels().size(); i++) {
            if (i > 0) sb.append(',');
            Parcel p = data.parcels().get(i);
            long ageMin = Math.max(0, Duration.between(p.arrived(), now).toMinutes());
            sb.append("{\"id\":").append(p.id())
              .append(",\"tracking\":").append(q(p.tracking()))
              .append(",\"studentId\":").append(q(p.studentId()))
              .append(",\"kindId\":").append(q(p.kindId()))
              .append(",\"slotId\":").append(q(p.slotId()))
              .append(",\"code\":").append(isStudent && p.waiting() && p.code() != null && !p.code().isEmpty() ? q(p.code()) : "null")
              .append(",\"arrived\":").append(q(FULL.format(p.arrived())))
              .append(",\"deadline\":").append(q(FULL.format(p.deadline())))
              .append(",\"freeHours\":").append(p.freeHours())
              .append(",\"dailyCents\":").append(p.dailyCents())
              .append(",\"delegateId\":").append(qNullable(p.delegateId()))
              .append(",\"picked\":").append(p.picked() == null ? "null" : q(FULL.format(p.picked())))
              .append(",\"pickerId\":").append(qNullable(p.pickerId()))
              .append(",\"paidCents\":").append(p.paidCents())
              .append(",\"payChannel\":").append(q(p.payChannel()))
              .append(",\"payChannelLabel\":").append(q(Models.channelLabel(p.payChannel())))
              .append(",\"waivedCents\":").append(p.waivedCents())
              .append(",\"waiveReason\":").append(q(p.waiveReason()))
              .append(",\"disposal\":").append(q(p.disposal()))
              .append(",\"returned\":").append(p.isReturned())
              .append(",\"cleared\":").append(p.isCleared())
              .append(",\"waiting\":").append(p.waiting())
              .append(",\"delegated\":").append(p.delegated())
              .append(",\"overdue\":").append(p.overdue(now))
              .append(",\"dueSoon\":").append(p.dueSoon(now))
              .append(",\"statusLabel\":").append(q(p.statusLabel(now)))
              .append(",\"feeCents\":").append(svc.estimateFee(p, now))
              .append(",\"ageMinutes\":").append(ageMin).append('}');
        }
        sb.append("],\"notices\":[");
        for (int i = 0; i < data.notices().size(); i++) {
            if (i > 0) sb.append(',');
            Notice n = data.notices().get(i);
            sb.append("{\"id\":").append(n.id())
              .append(",\"studentId\":").append(q(n.studentId()))
              .append(",\"body\":").append(q(n.body()))
              .append(",\"created\":").append(q(FULL.format(n.created()))).append('}');
        }
        sb.append("],\"events\":[");
        for (int i = 0; i < data.events().size(); i++) {
            if (i > 0) sb.append(',');
            Event e = data.events().get(i);
            sb.append("{\"id\":").append(e.id())
              .append(",\"actorId\":").append(q(e.actorId()))
              .append(",\"action\":").append(q(e.action()))
              .append(",\"detail\":").append(q(e.detail()))
              .append(",\"created\":").append(q(FULL.format(e.created()))).append('}');
        }
        sb.append("],\"reminders\":[");
        for (int i = 0; i < data.reminders().size(); i++) {
            if (i > 0) sb.append(',');
            EmailReminder r = data.reminders().get(i);
            sb.append("{\"id\":").append(r.id())
              .append(",\"parcelId\":").append(r.parcelId())
              .append(",\"tracking\":").append(q(r.tracking()))
              .append(",\"studentId\":").append(q(r.studentId()))
              .append(",\"recipientEmail\":").append(q(r.recipientEmail()))
              .append(",\"stage\":").append(q(r.stage()))
              .append(",\"stageLabel\":").append(q(r.stageLabel()))
              .append(",\"status\":").append(q(r.status()))
              .append(",\"statusLabel\":").append(q(r.statusLabel()))
              .append(",\"detail\":").append(q(r.detail()))
              .append(",\"sentAt\":").append(q(FULL.format(r.sentAt()))).append('}');
        }
        sb.append("],\"delegations\":[");
        for (int i = 0; i < data.delegations().size(); i++) {
            if (i > 0) sb.append(',');
            Delegation d = data.delegations().get(i);
            sb.append("{\"id\":").append(d.id())
              .append(",\"parcelId\":").append(d.parcelId())
              .append(",\"tracking\":").append(q(d.tracking()))
              .append(",\"ownerId\":").append(q(d.ownerId()))
              .append(",\"delegateId\":").append(q(d.delegateId()))
              .append(",\"status\":").append(q(d.status()))
              .append(",\"statusLabel\":").append(q(d.statusLabel()))
              .append(",\"deliveryMode\":").append(q(d.deliveryMode()))
              .append(",\"deliveryModeLabel\":").append(q(d.deliveryModeLabel()))
              .append(",\"targetLocation\":").append(q(d.targetLocation()))
              .append(",\"ownerNote\":").append(q(d.ownerNote()))
              .append(",\"feeNote\":").append(q(d.feeNote()))
              .append(",\"sharePhone\":").append(d.sharePhone())
              .append(",\"ownerPhone\":").append(q(d.ownerPhone()))
              .append(",\"delegatePhone\":").append(q(d.delegatePhone()))
              .append(",\"delegateReply\":").append(q(d.delegateReply()))
              .append(",\"handoverCode\":").append(d.handoverCode().isEmpty() ? "null" : q(d.handoverCode()))
              .append(",\"actualLocation\":").append(q(d.actualLocation()))
              .append(",\"deliveryNote\":").append(q(d.deliveryNote()))
              .append(",\"hasPhoto\":").append(d.hasPhoto())
              .append(",\"proofMime\":").append(q(d.proofMime()))
              .append(",\"proofSha256\":").append(q(d.proofSha256()))
              .append(",\"proofSize\":").append(d.proofSize())
              .append(",\"createdAt\":").append(d.createdAt() == null ? "null" : q(FULL.format(d.createdAt())))
              .append(",\"acceptedAt\":").append(d.acceptedAt() == null ? "null" : q(FULL.format(d.acceptedAt())))
              .append(",\"pickedAt\":").append(d.pickedAt() == null ? "null" : q(FULL.format(d.pickedAt())))
              .append(",\"deliveredAt\":").append(d.deliveredAt() == null ? "null" : q(FULL.format(d.deliveredAt())))
              .append(",\"confirmedAt\":").append(d.confirmedAt() == null ? "null" : q(FULL.format(d.confirmedAt())))
              .append(",\"confirmNote\":").append(q(d.confirmNote()))
              .append(",\"disputeReason\":").append(q(d.disputeReason()))
              .append(",\"disputedAt\":").append(d.disputedAt() == null ? "null" : q(FULL.format(d.disputedAt())))
              .append(",\"resolvedBy\":").append(qNullable(d.resolvedBy()))
              .append(",\"resolutionNote\":").append(q(d.resolutionNote()))
              .append(",\"resolvedAt\":").append(d.resolvedAt() == null ? "null" : q(FULL.format(d.resolvedAt())))
              .append(",\"active\":").append(d.isActive())
              .append(",\"needsOwnerAction\":").append(d.needsOwnerAction())
              .append(",\"needsDelegateAction\":").append(d.needsDelegateAction())
              .append('}');
        }
        sb.append("],\"cases\":[");
        for (int i = 0; i < data.cases().size(); i++) {
            if (i > 0) sb.append(',');
            ParcelCase pc = data.cases().get(i);
            sb.append("{\"id\":").append(pc.id())
              .append(",\"parcelId\":").append(pc.parcelId())
              .append(",\"tracking\":").append(q(pc.tracking()))
              .append(",\"studentId\":").append(q(pc.studentId()))
              .append(",\"caseType\":").append(q(pc.caseType()))
              .append(",\"caseTypeLabel\":").append(q(pc.caseTypeLabel()))
              .append(",\"status\":").append(q(pc.status()))
              .append(",\"statusLabel\":").append(q(pc.statusLabel()))
              .append(",\"open\":").append(pc.isOpen())
              .append(",\"openedBy\":").append(q(pc.openedBy()))
              .append(",\"reason\":").append(q(pc.reason()))
              .append(",\"hasPhoto\":").append(pc.hasPhoto())
              .append(",\"proofMime\":").append(q(pc.proofMime()))
              .append(",\"proofSha256\":").append(q(pc.proofSha256()))
              .append(",\"proofSize\":").append(pc.proofSize())
              .append(",\"openedAt\":").append(pc.openedAt() == null ? "null" : q(FULL.format(pc.openedAt())))
              .append(",\"handledBy\":").append(qNullable(pc.handledBy()))
              .append(",\"handleNote\":").append(q(pc.handleNote()))
              .append(",\"handledAt\":").append(pc.handledAt() == null ? "null" : q(FULL.format(pc.handledAt())))
              .append('}');
        }
        sb.append("],\"poolOrders\":[");
        for (int i = 0; i < data.poolOrders().size(); i++) {
            if (i > 0) sb.append(',');
            PoolOrder po = data.poolOrders().get(i);
            sb.append("{\"id\":").append(po.id())
              .append(",\"parcelId\":").append(po.parcelId())
              .append(",\"tracking\":").append(q(po.tracking()))
              .append(",\"ownerId\":").append(q(po.ownerId()))
              .append(",\"ownerName\":").append(q(po.ownerName()))
              .append(",\"ownerCreditScore\":").append(po.ownerCreditScore())
              .append(",\"kindId\":").append(q(po.kindId()))
              .append(",\"kindName\":").append(q(po.kindName()))
              .append(",\"zoneHint\":").append(q(po.zoneHint()))
              .append(",\"dormArea\":").append(q(po.dormArea()))
              .append(",\"deliveryMode\":").append(q(po.deliveryMode()))
              .append(",\"deliveryModeLabel\":").append(q(po.deliveryModeLabel()))
              .append(",\"targetLocation\":").append(q(po.targetLocation()))
              .append(",\"ownerNote\":").append(q(po.ownerNote()))
              .append(",\"rewardNote\":").append(q(po.rewardNote()))
              .append(",\"sharePhone\":").append(po.sharePhone())
              .append(",\"status\":").append(q(po.status()))
              .append(",\"statusLabel\":").append(q(po.statusLabel()))
              .append(",\"open\":").append(po.isOpen())
              .append(",\"claimedBy\":").append(q(po.claimedBy()))
              .append(",\"createdAt\":").append(po.createdAt() == null ? "null" : q(FULL.format(po.createdAt())))
              .append(",\"claimedAt\":").append(po.claimedAt() == null ? "null" : q(FULL.format(po.claimedAt())))
              .append(",\"closedAt\":").append(po.closedAt() == null ? "null" : q(FULL.format(po.closedAt())))
              .append(",\"mine\":").append(po.mine())
              .append('}');
        }
        sb.append("],\"credits\":[");
        for (int i = 0; i < data.credits().size(); i++) {
            if (i > 0) sb.append(',');
            CreditSummary cs = data.credits().get(i);
            sb.append("{\"studentId\":").append(q(cs.studentId()))
              .append(",\"studentName\":").append(q(cs.studentName()))
              .append(",\"score\":").append(cs.score())
              .append(",\"completedCount\":").append(cs.completedCount())
              .append(",\"cancelledCount\":").append(cs.cancelledCount())
              .append(",\"penaltyCount\":").append(cs.penaltyCount())
              .append(",\"tier\":").append(q(cs.tier()))
              .append(",\"canClaimPool\":").append(cs.canClaimPool())
              .append('}');
        }
        sb.append("],\"creditLogs\":[");
        for (int i = 0; i < data.creditLogs().size(); i++) {
            if (i > 0) sb.append(',');
            CreditRecord cr = data.creditLogs().get(i);
            sb.append("{\"id\":").append(cr.id())
              .append(",\"studentId\":").append(q(cr.studentId()))
              .append(",\"delta\":").append(cr.delta())
              .append(",\"scoreAfter\":").append(cr.scoreAfter())
              .append(",\"reason\":").append(q(cr.reason()))
              .append(",\"refTracking\":").append(q(cr.refTracking()))
              .append(",\"createdAt\":").append(cr.createdAt() == null ? "null" : q(FULL.format(cr.createdAt())))
              .append('}');
        }
        sb.append("],\"outbounds\":[");
        for (int i = 0; i < data.outbounds().size(); i++) {
            if (i > 0) sb.append(',');
            OutboundOrder o = data.outbounds().get(i);
            sb.append("{\"id\":").append(o.id())
              .append(",\"orderNo\":").append(q(o.orderNo()))
              .append(",\"trackingNo\":").append(q(o.trackingNo()))
              .append(",\"studentId\":").append(q(o.studentId()))
              .append(",\"recipientName\":").append(q(o.recipientName()))
              .append(",\"recipientPhone\":").append(q(o.recipientPhone()))
              .append(",\"destProvince\":").append(q(o.destProvince()))
              .append(",\"destAddress\":").append(q(o.destAddress()))
              .append(",\"itemCategory\":").append(q(o.itemCategory()))
              .append(",\"carrier\":").append(q(o.carrier()))
              .append(",\"insured\":").append(o.insured())
              .append(",\"estWeightGrams\":").append(o.estWeightGrams())
              .append(",\"actualWeightGrams\":").append(o.actualWeightGrams())
              .append(",\"inspected\":").append(o.inspected())
              .append(",\"feeCents\":").append(o.feeCents())
              .append(",\"payChannel\":").append(q(o.payChannel()))
              .append(",\"payChannelLabel\":").append(q(o.payChannelLabel()))
              .append(",\"status\":").append(q(o.status()))
              .append(",\"statusLabel\":").append(q(o.statusLabel()))
              .append(",\"studentNote\":").append(q(o.studentNote()))
              .append(",\"staffId\":").append(q(o.staffId()))
              .append(",\"courierNote\":").append(q(o.courierNote()))
              .append(",\"createdAt\":").append(o.createdAt() == null ? "null" : q(FULL.format(o.createdAt())))
              .append(",\"weighedAt\":").append(o.weighedAt() == null ? "null" : q(FULL.format(o.weighedAt())))
              .append(",\"paidAt\":").append(o.paidAt() == null ? "null" : q(FULL.format(o.paidAt())))
              .append(",\"shippedAt\":").append(o.shippedAt() == null ? "null" : q(FULL.format(o.shippedAt())))
              .append(",\"cancelledAt\":").append(o.cancelledAt() == null ? "null" : q(FULL.format(o.cancelledAt())))
              .append('}');
        }
        sb.append("],\"payments\":[");
        for (int i = 0; i < data.payments().size(); i++) {
            if (i > 0) sb.append(',');
            PaymentOrder po = data.payments().get(i);
            appendPaymentOrder(sb, po, po.isPending());
        }
        sb.append("],\"walletLogs\":[");
        for (int i = 0; i < data.walletLogs().size(); i++) {
            if (i > 0) sb.append(',');
            WalletRecord wr = data.walletLogs().get(i);
            sb.append("{\"id\":").append(wr.id())
              .append(",\"studentId\":").append(q(wr.studentId()))
              .append(",\"deltaCents\":").append(wr.deltaCents())
              .append(",\"balanceAfter\":").append(wr.balanceAfter())
              .append(",\"bizType\":").append(q(wr.bizType()))
              .append(",\"bizTypeLabel\":").append(q(wr.bizTypeLabel()))
              .append(",\"channel\":").append(q(wr.channel()))
              .append(",\"channelLabel\":").append(q(wr.channelLabel()))
              .append(",\"refNo\":").append(q(wr.refNo()))
              .append(",\"actorId\":").append(q(wr.actorId()))
              .append(",\"note\":").append(q(wr.note()))
              .append(",\"createdAt\":").append(wr.createdAt() == null ? "null" : q(FULL.format(wr.createdAt())))
              .append('}');
        }
        sb.append("],\"smsLogs\":[");
        for (int i = 0; i < data.smsLogs().size(); i++) {
            if (i > 0) sb.append(',');
            SmsRecord sr = data.smsLogs().get(i);
            sb.append("{\"id\":").append(sr.id())
              .append(",\"parcelId\":").append(sr.parcelId() == null ? "null" : sr.parcelId())
              .append(",\"tracking\":").append(q(sr.tracking()))
              .append(",\"studentId\":").append(q(sr.studentId()))
              .append(",\"phone\":").append(q(sr.phone()))
              .append(",\"maskedPhone\":").append(q(sr.maskedPhone()))
              .append(",\"scene\":").append(q(sr.scene()))
              .append(",\"sceneLabel\":").append(q(sr.sceneLabel()))
              .append(",\"channel\":").append(q(sr.channel()))
              .append(",\"channelLabel\":").append(q(sr.channelLabel()))
              .append(",\"status\":").append(q(sr.status()))
              .append(",\"statusLabel\":").append(q(sr.statusLabel()))
              .append(",\"pickupCode\":").append(q(sr.pickupCode()))
              .append(",\"content\":").append(q(sr.content()))
              .append(",\"providerMsgId\":").append(q(sr.providerMsgId()))
              .append(",\"detail\":").append(q(sr.detail()))
              .append(",\"actorId\":").append(q(sr.actorId()))
              .append(",\"sentAt\":").append(sr.sentAt() == null ? "null" : q(FULL.format(sr.sentAt())))
              .append('}');
        }
        sb.append("],\"smsStatus\":");
        if (!actor.isAdmin()) {
            SmsConfig sc = svc.getSmsConfig();
            sb.append("{\"configured\":").append(sc.isRealChannelConfigured())
              .append(",\"effectiveProvider\":").append(q(sc.effectiveProvider()))
              .append(",\"effectiveProviderLabel\":").append(q(sc.effectiveProviderLabel()))
              .append(",\"signName\":").append(q(sc.signName()))
              .append(",\"autoOnReceive\":").append(sc.autoOnReceive())
              .append(",\"summary\":").append(q(sc.effectiveProviderLabel())).append('}');
        } else {
            appendSmsStatus(sb, svc);
        }
        sb.append(",\"alipayStatus\":");
        if (!actor.isAdmin()) {
            AlipayConfig ac = svc.getAlipayConfig();
            sb.append("{\"configured\":").append(ac.isConfigured())
              .append(",\"sandbox\":").append(ac.sandbox())
              .append(",\"summary\":").append(q(ac.isConfigured() ? "已对接官方沙箱" : "未配沙箱（站长核验模式）")).append('}');
        } else {
            appendAlipayStatus(sb, svc);
        }
        sb.append(",\"personalPayStatus\":");
        appendPersonalPayStatus(sb, svc, actor.isAdmin());
        sb.append(",\"shippingRule\":").append(q(svc.describeShippingFee()));
        sb.append(",\"mailStatus\":");
        if (!actor.isAdmin()) {
            MailConfig mc = svc.getMailConfig();
            sb.append("{\"configured\":").append(mc.isConfigured())
              .append(",\"fromAddress\":").append(q(mc.fromAddress()))
              .append(",\"leadHours\":").append(mc.leadHours()).append('}');
        } else {
            appendMailStatus(sb, svc);
        }
        sb.append(",\"analytics\":");
        appendAnalytics(sb, data, isStudent);
        sb.append('}');
    }

    private static void appendSmsStatus(StringBuilder sb, StationService svc) {
        SmsConfig sc = svc.getSmsConfig();
        sb.append("{\"configured\":").append(sc.isRealChannelConfigured())
          .append(",\"provider\":").append(q(sc.provider()))
          .append(",\"providerLabel\":").append(q(sc.providerLabel()))
          .append(",\"effectiveProvider\":").append(q(sc.effectiveProvider()))
          .append(",\"effectiveProviderLabel\":").append(q(sc.effectiveProviderLabel()))
          .append(",\"signName\":").append(q(sc.signName()))
          .append(",\"aliyunEndpoint\":").append(q(sc.aliyunEndpoint()))
          .append(",\"aliyunAccessKeyId\":").append(q(sc.aliyunAccessKeyId()))
          .append(",\"hasAliyunSecret\":").append(!sc.aliyunAccessKeySecret().isEmpty())
          .append(",\"aliyunTemplateCode\":").append(q(sc.aliyunTemplateCode()))
          .append(",\"webhookUrl\":").append(q(sc.webhookUrl()))
          .append(",\"hasWebhookToken\":").append(!sc.webhookToken().isEmpty())
          .append(",\"autoOnReceive\":").append(sc.autoOnReceive())
          .append(",\"summary\":").append(q(sc.maskedSummary())).append('}');
    }

    private static void appendMailStatus(StringBuilder sb, StationService svc) {
        MailConfig cfg = svc.getMailConfig();
        ExpiryReminderEngine.EngineStatus st = svc.reminderEngineStatus();
        sb.append("{\"configured\":").append(cfg.isConfigured())
          .append(",\"host\":").append(q(cfg.host()))
          .append(",\"port\":").append(cfg.port())
          .append(",\"username\":").append(q(cfg.username()))
          .append(",\"fromAddress\":").append(q(cfg.fromAddress()))
          .append(",\"leadHours\":").append(cfg.leadHours())
          .append(",\"autoEnabled\":").append(cfg.autoEnabled())
          .append(",\"scanIntervalSec\":").append(cfg.scanIntervalSec())
          .append(",\"summary\":").append(q(cfg.maskedSummary()))
          .append(",\"engine\":{\"running\":").append(st.running())
          .append(",\"scannerState\":").append(q(st.scannerState()))
          .append(",\"dispatcherState\":").append(q(st.dispatcherState()))
          .append(",\"queuedNow\":").append(st.queuedNow())
          .append(",\"capacity\":").append(st.capacity())
          .append(",\"totalEnqueued\":").append(st.totalEnqueued())
          .append(",\"totalSent\":").append(st.totalSent())
          .append(",\"totalFailed\":").append(st.totalFailed())
          .append(",\"totalSkipped\":").append(st.totalSkipped())
          .append("}}");
    }

    private void appendAnalytics(StringBuilder sb, Snapshot data, boolean isStudent) {
        if (isStudent) {
            sb.append("null");
            return;
        }
        LocalDate first = data.now().toLocalDate().minusDays(29);
        int[] days = new int[30];
        Set<String> occupied = new HashSet<>();
        List<Parcel> waiting = new ArrayList<>();
        for (Parcel p : data.parcels()) {
            long day = p.arrived().toLocalDate().toEpochDay() - first.toEpochDay();
            if (day >= 0 && day < days.length) days[(int) day]++;
            if (p.waiting()) {
                occupied.add(p.slotId());
                waiting.add(p);
            }
        }
        waiting.sort(Comparator.comparing(Parcel::arrived).thenComparingLong(Parcel::id));
        Map<String, int[]> areas = new TreeMap<>();
        for (Slot slot : data.slots()) {
            if (!slot.active()) continue;
            int[] pair = areas.computeIfAbsent(slot.zone(), k -> new int[2]);
            if (occupied.contains(slot.id())) pair[0]++;
            pair[1]++;
        }

        int total30 = Arrays.stream(days).sum();
        sb.append("{\"firstDate\":").append(q(first.toString()))
          .append(",\"total30Days\":").append(total30)
          .append(",\"todayCount\":").append(days[29])
          .append(",\"waitingCount\":").append(waiting.size())
          .append(",\"days\":[");
        for (int i = 0; i < days.length; i++) {
            if (i > 0) sb.append(',');
            sb.append(days[i]);
        }
        sb.append("],\"top\":[");
        int topN = Math.min(10, waiting.size());
        for (int i = 0; i < topN; i++) {
            if (i > 0) sb.append(',');
            Parcel p = waiting.get(i);
            long ageMin = Math.max(0, Duration.between(p.arrived(), data.now()).toMinutes());
            sb.append("{\"id\":").append(p.id())
              .append(",\"tracking\":").append(q(p.tracking()))
              .append(",\"slotId\":").append(q(p.slotId()))
              .append(",\"ageMinutes\":").append(ageMin)
              .append(",\"overdue\":").append(p.overdue(data.now())).append('}');
        }
        sb.append("],\"zones\":[");
        int zi = 0;
        for (var entry : areas.entrySet()) {
            if (zi++ > 0) sb.append(',');
            int occ = entry.getValue()[0];
            int cap = entry.getValue()[1];
            double ratio = cap == 0 ? 0.0 : (double) occ / cap;
            sb.append("{\"name\":").append(q(entry.getKey()))
              .append(",\"occupied\":").append(occ)
              .append(",\"capacity\":").append(cap)
              .append(",\"ratio\":").append(String.format(Locale.ROOT, "%.6f", ratio)).append('}');
        }
        sb.append("]}");
    }

    private static void appendAlipayStatus(StringBuilder sb, StationService svc) {
        AlipayConfig ac = svc.getAlipayConfig();
        sb.append("{\"configured\":").append(ac.isConfigured())
          .append(",\"sandbox\":").append(ac.sandbox())
          .append(",\"gatewayUrl\":").append(q(ac.gatewayUrl()))
          .append(",\"appId\":").append(q(ac.appId()))
          .append(",\"notifyUrl\":").append(q(ac.notifyUrl()))
          .append(",\"hasPrivateKey\":").append(!ac.appPrivateKey().isEmpty())
          .append(",\"hasPublicKey\":").append(!ac.alipayPublicKey().isEmpty())
          .append(",\"summary\":").append(q(ac.maskedSummary())).append('}');
    }

    private static void appendPersonalPayStatus(StringBuilder sb, StationService svc, boolean includeAdminSecrets) {
        PersonalPayConfig cfg = svc.getPersonalPayConfig();
        Map<String, StationQrAsset> qrs = svc.listPersonalQrMeta();
        StationQrAsset ali = qrs.get("ALIPAY_COUNTER");
        StationQrAsset wx = qrs.get("WECHAT_COUNTER");
        sb.append("{\"hasAlipayQr\":").append(ali != null)
          .append(",\"hasWechatQr\":").append(wx != null)
          .append(",\"alipayUpdatedAt\":").append(ali == null || ali.updatedAt() == null ? "null" : q(FULL.format(ali.updatedAt())))
          .append(",\"wechatUpdatedAt\":").append(wx == null || wx.updatedAt() == null ? "null" : q(FULL.format(wx.updatedAt())))
          .append(",\"alipaySha\":").append(q(ali == null ? "" : ali.sha256()))
          .append(",\"wechatSha\":").append(q(wx == null ? "" : wx.sha256()))
          .append(",\"expireMinutes\":").append(cfg.expireMinutes())
          .append(",\"mailReady\":").append(svc.getMailConfig().isConfigured());
        if (includeAdminSecrets) {
            sb.append(",\"callbackUrl\":").append(q(cfg.callbackEndpointUrl()))
              .append(",\"callbackToken\":").append(q(cfg.callbackToken()))
              .append(",\"maskedToken\":").append(q(cfg.maskedToken()))
              .append(",\"ownerEmail\":").append(q(cfg.effectiveOwnerEmail(svc.getMailConfig())))
              .append(",\"publicBaseUrl\":").append(q(cfg.publicBaseUrl()))
              .append(",\"autoEmailOnOrder\":").append(cfg.autoEmailOnOrder());
        }
        sb.append('}');
    }

    private static void appendPaymentOrder(StringBuilder sb, PaymentOrder po, boolean includeQrSvg) {
        String svg = "";
        if (includeQrSvg && !po.qrCode().isEmpty()) {
            try {
                svg = QrCode.toSvg(po.qrCode(), 5, 2);
            } catch (RuntimeException ignored) {}
        }
        long remSec = 0L;
        if (po.isPending() && po.expiresAt() != null) {
            remSec = Math.max(0L, Duration.between(LocalDateTime.now(), po.expiresAt()).getSeconds());
        }
        sb.append("{\"id\":").append(po.id())
          .append(",\"outTradeNo\":").append(q(po.outTradeNo()))
          .append(",\"studentId\":").append(q(po.studentId()))
          .append(",\"bizType\":").append(q(po.bizType()))
          .append(",\"bizTypeLabel\":").append(q(po.bizTypeLabel()))
          .append(",\"bizRefId\":").append(po.bizRefId() == null ? "null" : po.bizRefId())
          .append(",\"amountCents\":").append(po.amountCents())
          .append(",\"payableCents\":").append(po.payableCents())
          .append(",\"amountAdjusted\":").append(po.isAmountAdjusted())
          .append(",\"personalQr\":").append(po.isPersonalQr())
          .append(",\"channel\":").append(q(po.channel()))
          .append(",\"channelLabel\":").append(q(po.channelLabel()))
          .append(",\"status\":").append(q(po.status()))
          .append(",\"statusLabel\":").append(q(po.statusLabel()))
          .append(",\"qrCode\":").append(q(po.qrCode()))
          .append(",\"qrSvg\":").append(q(svg))
          .append(",\"gatewayTradeNo\":").append(q(po.gatewayTradeNo()))
          .append(",\"subject\":").append(q(po.subject()))
          .append(",\"note\":").append(q(po.note()))
          .append(",\"createdBy\":").append(q(po.createdBy()))
          .append(",\"confirmedBy\":").append(q(po.confirmedBy()))
          .append(",\"createdAt\":").append(po.createdAt() == null ? "null" : q(FULL.format(po.createdAt())))
          .append(",\"paidAt\":").append(po.paidAt() == null ? "null" : q(FULL.format(po.paidAt())))
          .append(",\"expiresAt\":").append(po.expiresAt() == null ? "null" : q(FULL.format(po.expiresAt())))
          .append(",\"remainingSeconds\":").append(remSec)
          .append(",\"pending\":").append(po.isPending())
          .append(",\"paid\":").append(po.isPaid())
          .append('}');
    }

    private static void appendUser(StringBuilder sb, User u) {
        sb.append("{\"id\":").append(q(u.id()))
          .append(",\"name\":").append(q(u.name()))
          .append(",\"role\":").append(q(u.role()))
          .append(",\"roleLabel\":").append(q(u.roleLabel()))
          .append(",\"phone\":").append(q(u.phone()))
          .append(",\"email\":").append(q(u.email()))
          .append(",\"active\":").append(u.active())
          .append(",\"walletCents\":").append(u.walletCents()).append('}');
    }

    private static void addSecurityHeaders(Headers h) {
        h.set("X-Content-Type-Options", "nosniff");
        h.set("X-Frame-Options", "SAMEORIGIN");
        h.set("Referrer-Policy", "same-origin");
    }

    private static void sendPlain(HttpExchange ex, int status, String text) throws IOException {
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "text/plain; charset=utf-8");
        ex.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = ex.getResponseBody()) {
            out.write(bytes);
        }
    }

    private static void sendHtml(HttpExchange ex, int status, String html) throws IOException {
        byte[] bytes = html.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "text/html; charset=utf-8");
        ex.getResponseHeaders().set("Cache-Control", "no-store");
        ex.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = ex.getResponseBody()) {
            out.write(bytes);
        }
    }

    private static long parseLongSafe(String raw) {
        if (raw == null || raw.isBlank()) return 0L;
        try { return Long.parseLong(raw.strip()); } catch (NumberFormatException e) { return 0L; }
    }

    private static String escHtml(String s) {
        if (s == null) return "";
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }

    private static String renderQuickApproveHtml(StationService.QuickApprovePreview pv, long exp, String sig,
                                                 boolean settledNow, String successMsg) {
        PaymentOrder po = pv.payment();
        String payYuan = yuanPlain(po.payableCents());
        String creditYuan = yuanPlain(po.amountCents());
        boolean done = settledNow || po.isPaid();
        String badge = done ? "<span style=\"background:#E4F2E8;border:1px solid #000;padding:3px 8px;font-weight:700;\">✓ 已确认入账</span>"
                : (po.isPending() ? "<span style=\"background:#FFF7D6;border:1px solid #000;padding:3px 8px;font-weight:700;\">待确认收款</span>"
                : "<span style=\"background:#FDE8E8;border:1px solid #000;padding:3px 8px;font-weight:700;\">" + escHtml(po.statusLabel()) + "</span>");
        String actionBlock;
        if (done) {
            actionBlock = "<div style=\"background:#E4F2E8;border:1.5px solid #000;padding:14px;font-weight:700;margin-top:16px;\">"
                    + escHtml(successMsg != null ? successMsg : ("该充值单（¥" + creditYuan + "）已完成入账，幂等防重保护已生效。"))
                    + "</div>";
        } else if (po.isPending()) {
            actionBlock = "<form method=\"POST\" style=\"margin-top:18px;\">"
                    + "<input type=\"hidden\" name=\"payNo\" value=\"" + escHtml(po.outTradeNo()) + "\">"
                    + "<input type=\"hidden\" name=\"exp\" value=\"" + exp + "\">"
                    + "<input type=\"hidden\" name=\"sig\" value=\"" + escHtml(sig) + "\">"
                    + "<button type=\"submit\" style=\"width:100%;padding:14px;background:#880000;color:#fff;border:1.5px solid #000;font-size:16px;font-weight:800;cursor:pointer;\">"
                    + "确认手机已收到 ¥" + payYuan + " · 立即入账</button>"
                    + "</form>";
        } else {
            actionBlock = "<div style=\"background:#FDE8E8;border:1px solid #000;padding:12px;margin-top:16px;\">当前订单状态为【"
                    + escHtml(po.statusLabel()) + "】，无需操作。</div>";
        }
        return "<!doctype html><html lang=\"zh-CN\"><head><meta charset=\"utf-8\">"
                + "<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">"
                + "<title>站长手机一键核验放行</title></head>"
                + "<body style=\"margin:0;padding:18px;background:#F7F5EF;font-family:-apple-system,BlinkMacSystemFont,'PingFang SC',sans-serif;color:#000;\">"
                + "<div style=\"max-width:440px;margin:0 auto;background:#fff;border:1.5px solid #000;\">"
                + "<div style=\"background:#0E2F56;color:#fff;padding:14px 16px;font-size:16px;font-weight:800;\">校园快递驿站 · 个人收款放行核验</div>"
                + "<div style=\"padding:16px;line-height:1.65;font-size:14px;\">"
                + "<div style=\"display:flex;justify-content:space-between;align-items:center;margin-bottom:12px;\">"
                + "<strong>" + escHtml(po.outTradeNo()) + "</strong>" + badge + "</div>"
                + "<div style=\"background:#FFF7D6;border:1px solid #000;padding:12px;text-align:center;margin-bottom:12px;\">"
                + "<div style=\"font-size:12px;\">" + escHtml(po.channelLabel()) + " · 请核对手机实收金额</div>"
                + "<div style=\"font-size:32px;font-weight:800;color:#880000;\">¥" + payYuan + "</div>"
                + (po.isAmountAdjusted() ? "<div style=\"font-size:12px;\">微调防撞单 · 入账学生钱包 <strong>¥" + creditYuan + "</strong></div>" : "")
                + "</div>"
                + "<div>学生账号：<strong>" + escHtml(pv.studentName()) + "（" + escHtml(po.studentId()) + "）</strong></div>"
                + "<div>下单时间：" + (po.createdAt() == null ? "—" : FULL.format(po.createdAt())) + "</div>"
                + actionBlock
                + "</div></div></body></html>";
    }

    private static String renderQuickApproveErrorHtml(String msg) {
        return "<!doctype html><html lang=\"zh-CN\"><head><meta charset=\"utf-8\">"
                + "<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">"
                + "<title>核验链接无效</title></head>"
                + "<body style=\"margin:0;padding:20px;background:#F7F5EF;font-family:-apple-system,sans-serif;color:#000;\">"
                + "<div style=\"max-width:440px;margin:0 auto;background:#fff;border:1.5px solid #000;padding:18px;\">"
                + "<h3 style=\"margin:0 0 10px;color:#880000;\">放行链接校验未通过</h3>"
                + "<p style=\"margin:0;font-size:14px;\">" + escHtml(msg) + "</p>"
                + "</div></body></html>";
    }

    private static String readRawBody(HttpExchange ex, int maxBytes) throws IOException {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        try (InputStream in = ex.getRequestBody()) {
            byte[] chunk = new byte[4096];
            int n;
            while ((n = in.read(chunk)) >= 0) {
                if (buf.size() + n > maxBytes) throw new IllegalArgumentException("请求体过大");
                buf.write(chunk, 0, n);
            }
        }
        return buf.toString(StandardCharsets.UTF_8);
    }

    private static Map<String, String> parseFormUrlEncoded(String raw) {
        Map<String, String> out = new LinkedHashMap<>();
        if (raw == null || raw.isBlank()) return out;
        for (String pair : raw.split("&")) {
            if (pair.isEmpty()) continue;
            int eq = pair.indexOf('=');
            String k = eq >= 0 ? pair.substring(0, eq) : pair;
            String v = eq >= 0 ? pair.substring(eq + 1) : "";
            out.put(java.net.URLDecoder.decode(k, StandardCharsets.UTF_8),
                    java.net.URLDecoder.decode(v, StandardCharsets.UTF_8));
        }
        return out;
    }

    private static void sendJson(HttpExchange ex, int status, String json) throws IOException {
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        ex.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = ex.getResponseBody()) {
            out.write(bytes);
        }
    }

    private static String errorJson(String message) {
        return "{\"error\":" + q(message) + "}";
    }

    private static String yuanPlain(int cents) {
        return BigDecimal.valueOf(cents, 2).toPlainString();
    }

    private static String shortSha(byte[] data) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(data);
            StringBuilder sb = new StringBuilder(16);
            for (int i = 0; i < 8; i++) sb.append(String.format("%02x", digest[i]));
            return sb.toString();
        } catch (Exception e) {
            return Long.toHexString(data.length);
        }
    }

    private static Map<String, Object> readJsonObject(HttpExchange ex) throws IOException {
        return readJsonObject(ex, MAX_BODY_BYTES);
    }

    private static Map<String, Object> readJsonObject(HttpExchange ex, int maxBytes) throws IOException {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        try (InputStream in = ex.getRequestBody()) {
            byte[] chunk = new byte[4096];
            int n;
            while ((n = in.read(chunk)) >= 0) {
                if (buf.size() + n > maxBytes) {
                    throw new IllegalArgumentException("请求体过大，请压缩照片后重试");
                }
                buf.write(chunk, 0, n);
            }
        }
        String raw = buf.toString(StandardCharsets.UTF_8).strip();
        if (raw.isEmpty()) return Map.of();
        Object parsed = new MiniJsonParser(raw).parseValue();
        if (!(parsed instanceof Map<?, ?> map)) {
            throw new IllegalArgumentException("请求数据必须是 JSON 对象");
        }
        @SuppressWarnings("unchecked")
        Map<String, Object> result = (Map<String, Object>) map;
        return result;
    }

    private static byte[] decodeBase64Photo(String raw) {
        if (raw == null || raw.isBlank()) return null;
        String clean = raw.strip();
        int comma = clean.indexOf(',');
        if (clean.startsWith("data:") && comma >= 0) {
            clean = clean.substring(comma + 1).strip();
        }
        if (clean.isEmpty()) return null;
        try {
            return Base64.getDecoder().decode(clean);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("照片数据编码格式无效，请重新选择图片");
        }
    }

    private static String queryParam(String rawQuery, String key) {
        if (rawQuery == null || rawQuery.isEmpty()) return "";
        String prefix = key + "=";
        for (String pair : rawQuery.split("&")) {
            if (pair.startsWith(prefix)) {
                return pair.substring(prefix.length());
            }
        }
        return "";
    }

    private static String str(Object v) {
        return v == null ? "" : String.valueOf(v);
    }

    private static int intVal(Object v, String field) {
        if (v instanceof Number n) return n.intValue();
        if (v instanceof String s && !s.isBlank()) {
            try { return Integer.parseInt(s.strip()); } catch (NumberFormatException ignored) {}
        }
        throw new IllegalArgumentException(field + "格式不正确");
    }

    private static long longVal(Object v, String field) {
        if (v instanceof Number n) return n.longValue();
        if (v instanceof String s && !s.isBlank()) {
            try { return Long.parseLong(s.strip()); } catch (NumberFormatException ignored) {}
        }
        throw new IllegalArgumentException(field + "格式不正确");
    }

    private static List<Long> longListVal(Object v, String field) {
        if (!(v instanceof List<?> list)) throw new IllegalArgumentException(field + "须为数组格式");
        List<Long> out = new ArrayList<>(list.size());
        for (Object item : list) out.add(longVal(item, field));
        return out;
    }

    private static boolean boolVal(Object v, boolean fallback) {
        if (v instanceof Boolean b) return b;
        if (v instanceof String s) return Boolean.parseBoolean(s);
        return fallback;
    }

    private static String qNullable(String value) {
        return value == null ? "null" : q(value);
    }

    private static String q(String value) {
        if (value == null) return "\"\"";
        StringBuilder sb = new StringBuilder(value.length() + 4);
        sb.append('"');
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\b' -> sb.append("\\b");
                case '\f' -> sb.append("\\f");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (c < 0x20) sb.append(String.format("\\u%04x", (int) c));
                    else sb.append(c);
                }
            }
        }
        sb.append('"');
        return sb.toString();
    }

    /** 极简 RFC-8259 JSON 解析器，避免引入额外第三方依赖。 */
    private static final class MiniJsonParser {
        private final String s;
        private int i;

        MiniJsonParser(String s) { this.s = s; }

        Object parseValue() {
            skipWs();
            if (i >= s.length()) throw new IllegalArgumentException("JSON 内容不完整");
            char c = s.charAt(i);
            return switch (c) {
                case '{' -> parseObject();
                case '[' -> parseArray();
                case '"' -> parseString();
                case 't' -> expect("true", Boolean.TRUE);
                case 'f' -> expect("false", Boolean.FALSE);
                case 'n' -> expect("null", null);
                default -> {
                    if (c == '-' || (c >= '0' && c <= '9')) yield parseNumber();
                    throw new IllegalArgumentException("JSON 语法错误");
                }
            };
        }

        private Map<String, Object> parseObject() {
            i++; // '{'
            Map<String, Object> map = new LinkedHashMap<>();
            skipWs();
            if (peek('}')) { i++; return map; }
            while (true) {
                skipWs();
                if (!peek('"')) throw new IllegalArgumentException("JSON 键必须为字符串");
                String key = parseString();
                skipWs();
                if (!peek(':')) throw new IllegalArgumentException("JSON 缺少冒号");
                i++;
                Object val = parseValue();
                map.put(key, val);
                skipWs();
                if (peek(',')) { i++; continue; }
                if (peek('}')) { i++; return map; }
                throw new IllegalArgumentException("JSON 对象未正确闭合");
            }
        }

        private List<Object> parseArray() {
            i++; // '['
            List<Object> list = new ArrayList<>();
            skipWs();
            if (peek(']')) { i++; return list; }
            while (true) {
                list.add(parseValue());
                skipWs();
                if (peek(',')) { i++; continue; }
                if (peek(']')) { i++; return list; }
                throw new IllegalArgumentException("JSON 数组未正确闭合");
            }
        }

        private String parseString() {
            i++; // '"'
            StringBuilder sb = new StringBuilder();
            while (i < s.length()) {
                char c = s.charAt(i++);
                if (c == '"') return sb.toString();
                if (c == '\\') {
                    if (i >= s.length()) throw new IllegalArgumentException("JSON 转义不完整");
                    char esc = s.charAt(i++);
                    switch (esc) {
                        case '"', '\\', '/' -> sb.append(esc);
                        case 'b' -> sb.append('\b');
                        case 'f' -> sb.append('\f');
                        case 'n' -> sb.append('\n');
                        case 'r' -> sb.append('\r');
                        case 't' -> sb.append('\t');
                        case 'u' -> {
                            if (i + 4 > s.length()) throw new IllegalArgumentException("JSON Unicode 转义无效");
                            sb.append((char) Integer.parseInt(s.substring(i, i + 4), 16));
                            i += 4;
                        }
                        default -> throw new IllegalArgumentException("未知的 JSON 转义字符");
                    }
                } else {
                    sb.append(c);
                }
            }
            throw new IllegalArgumentException("JSON 字符串未闭合");
        }

        private Number parseNumber() {
            int start = i;
            if (peek('-')) i++;
            while (i < s.length() && Character.isDigit(s.charAt(i))) i++;
            boolean floating = false;
            if (peek('.')) {
                floating = true;
                i++;
                while (i < s.length() && Character.isDigit(s.charAt(i))) i++;
            }
            if (peek('e') || peek('E')) {
                floating = true;
                i++;
                if (peek('+') || peek('-')) i++;
                while (i < s.length() && Character.isDigit(s.charAt(i))) i++;
            }
            String token = s.substring(start, i);
            try {
                return floating ? Double.parseDouble(token) : Long.parseLong(token);
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException("JSON 数值格式错误");
            }
        }

        private Object expect(String lit, Object val) {
            if (s.startsWith(lit, i)) { i += lit.length(); return val; }
            throw new IllegalArgumentException("JSON 字面量错误");
        }

        private boolean peek(char c) { return i < s.length() && s.charAt(i) == c; }

        private void skipWs() {
            while (i < s.length() && Character.isWhitespace(s.charAt(i))) i++;
        }
    }
}
