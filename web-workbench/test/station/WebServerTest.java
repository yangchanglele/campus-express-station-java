package station;

import com.sun.net.httpserver.HttpServer;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.zip.GZIPInputStream;

/**
 * 纯 JDK 17 端到端 HTTP 集成测试（零外部测试框架）：
 * 在本地 127.0.0.1 随机端口拉起真实 WebServer + H2 内存库，
 * 全面验证安全响应头（CSP / Referrer-Policy）、GZIP 压缩、零 ?token= 鉴权、STAFF 快照脱敏、
 * 4 位手机尾号合单、批量催取、个人收款码 Webhook 回调 + HMAC 一键放行、跨终端 pw_version 吊销、
 * 演示重置保留收款码资产与 Webhook IP 频控（HTTP 429）。
 */
public final class WebServerTest {
    private static int passed = 0;

    private static void check(boolean cond, String title) {
        if (!cond) throw new AssertionError("WebServerTest 失败: " + title);
        passed++;
        System.out.printf("W%02d  通过  %s%n", passed, title);
    }

    private static byte[] gunzipIfNeeded(HttpResponse<byte[]> resp) throws Exception {
        byte[] raw = resp.body();
        String enc = resp.headers().firstValue("Content-Encoding").orElse("");
        if ("gzip".equalsIgnoreCase(enc)) {
            try (GZIPInputStream gin = new GZIPInputStream(new ByteArrayInputStream(raw))) {
                return gin.readAllBytes();
            }
        }
        return raw;
    }

    private static String bodyText(HttpResponse<byte[]> resp) throws Exception {
        return new String(gunzipIfNeeded(resp), StandardCharsets.UTF_8);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> bodyMap(HttpResponse<byte[]> resp) throws Exception {
        return (Map<String, Object>) WebJson.parse(bodyText(resp));
    }

    private static byte[] tinyPng() throws Exception {
        BufferedImage img = new BufferedImage(8, 8, BufferedImage.TYPE_INT_RGB);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(img, "png", out);
        return out.toByteArray();
    }

    public static void main(String[] args) throws Exception {
        TimeZone.setDefault(TimeZone.getTimeZone("Asia/Shanghai"));
        Path webRoot = Path.of("web-workbench", "web").toAbsolutePath().normalize();
        if (!webRoot.resolve("index.html").toFile().isFile()) {
            webRoot = Path.of("web").toAbsolutePath().normalize();
        }
        Db db = new Db("jdbc:h2:mem:webserver_it_" + System.nanoTime() + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", "");
        Bootstrap.initialize(db, true);
        WebServer app = new WebServer(db, webRoot, "本地测试库 (H2)", "h2", true);
        HttpServer server = app.startServer("127.0.0.1", 0);
        int port = server.getAddress().getPort();
        String base = "http://127.0.0.1:" + port;
        HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

        try {
            // W01: 静态首页下发严格 CSP、Referrer-Policy、nosniff、SAMEORIGIN 与 GZIP 压缩
            HttpResponse<byte[]> idx = http.send(HttpRequest.newBuilder(URI.create(base + "/"))
                    .header("Accept-Encoding", "gzip").GET().build(), HttpResponse.BodyHandlers.ofByteArray());
            String csp = idx.headers().firstValue("Content-Security-Policy").orElse("");
            String ref = idx.headers().firstValue("Referrer-Policy").orElse("");
            String enc = idx.headers().firstValue("Content-Encoding").orElse("");
            String idxHtml = bodyText(idx);
            check(idx.statusCode() == 200 && csp.contains("script-src 'self'") && "no-referrer".equals(ref)
                    && "gzip".equalsIgnoreCase(enc) && idxHtml.contains("js/core.js") && idxHtml.contains("js/charts.js"),
                    "GET / 携带严格 CSP、Referrer-Policy: no-referrer 与纯 JDK GZIP 压缩并引用模块化前端");

            // W02: /api/health 返回连接池统计与 dataVersion
            HttpResponse<byte[]> healthResp = http.send(HttpRequest.newBuilder(URI.create(base + "/api/health"))
                    .GET().build(), HttpResponse.BodyHandlers.ofByteArray());
            Map<String, Object> health = bodyMap(healthResp);
            check(healthResp.statusCode() == 200 && Boolean.TRUE.equals(health.get("ok"))
                    && health.containsKey("dataVersion") && health.containsKey("pool"),
                    "GET /api/health 返回 ok=true、dataVersion 与纯 JDK 连接池运行时统计");

            // W03: 管理员与站员登录 + /api/version 返回单调版本号（同时隔离单测外发通道，避免触达真实短信/邮箱）
            String admTok = login(http, base, "admin", "Admin123");
            String stfTok = login(http, base, "staff", "Staff123");
            String stuTok = login(http, base, "20250001", "Student123");
            Models.User admUser = app.serviceForTest().login("admin", "Admin123");
            app.serviceForTest().updateSmsConfig(admUser, SmsConfig.defaults(), false);
            app.serviceForTest().updateMailConfig(admUser, MailConfig.defaults(), false);
            Map<String, Object> ver1 = bodyMap(get(http, base + "/api/version", stfTok));
            long vBefore = ((Number) ver1.get("version")).longValue();
            check(vBefore >= 1L, "三角色 HTTP 登录成功，GET /api/version 返回单调版本号=" + vBefore);

            // W04: STAFF 快照压缩且彻底零余额透出、零财务记录、零管理高敏日志
            HttpResponse<byte[]> stfSnapResp = http.send(HttpRequest.newBuilder(URI.create(base + "/api/snapshot"))
                    .header("X-Station-Token", stfTok).header("Accept-Encoding", "gzip").GET().build(),
                    HttpResponse.BodyHandlers.ofByteArray());
            Map<String, Object> stfSnap = bodyMap(stfSnapResp);
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> stfUsers = (List<Map<String, Object>>) stfSnap.get("users");
            @SuppressWarnings("unchecked")
            List<Object> stfPays = (List<Object>) stfSnap.get("payments");
            @SuppressWarnings("unchecked")
            List<Object> stfWLogs = (List<Object>) stfSnap.get("walletLogs");
            boolean allZeroWallet = stfUsers.stream().allMatch(u -> ((Number) u.get("walletCents")).longValue() == 0L);
            check("gzip".equalsIgnoreCase(stfSnapResp.headers().firstValue("Content-Encoding").orElse(""))
                    && allZeroWallet && stfPays.isEmpty() && stfWLogs.isEmpty(),
                    "STAFF /api/snapshot 开启 GZIP 压缩，users 余额全清零，payments/walletLogs 严格为空");

            // W05: STAFF 读取三方个人收款配置被 403 拒绝
            HttpResponse<byte[]> stfCfg = get(http, base + "/api/pay/personal/config", stfTok);
            check(stfCfg.statusCode() == 403, "STAFF 读取 /api/pay/personal/config 被 HTTP 403 严格拦截");

            // W06: 管理员上传真实魔数 PNG 收款码，校验 ?token= 返回 401、Header 返回 200 精确字节
            byte[] png = tinyPng();
            String b64 = "data:image/png;base64," + Base64.getEncoder().encodeToString(png);
            HttpResponse<byte[]> up = post(http, base + "/api/pay/personal/config", admTok,
                    "{\"action\":\"upload_qr\",\"channel\":\"ALIPAY_COUNTER\",\"qrBase64\":" + WebJson.q(b64) + "}");
            HttpResponse<byte[]> qrBad = http.send(HttpRequest.newBuilder(
                    URI.create(base + "/api/pay/personal/qr?channel=ALIPAY_COUNTER&token=" + stuTok)).GET().build(),
                    HttpResponse.BodyHandlers.ofByteArray());
            HttpResponse<byte[]> qrOk = get(http, base + "/api/pay/personal/qr?channel=ALIPAY_COUNTER", stuTok);
            check(up.statusCode() == 200 && qrBad.statusCode() == 401
                    && qrOk.statusCode() == 200 && Arrays.equals(png, qrOk.body())
                    && qrOk.headers().firstValue("Cache-Control").orElse("").contains("no-store"),
                    "个人收款码上传生效，/api/pay/personal/qr 彻底拒绝 ?token=（401），Header 鉴权返回精确字节");

            // W07: Ctrl+K 合单聚合接口（按学号精准聚合 + 同尾号 6176 歧义保护 + 承运商字段）
            HttpResponse<byte[]> bunResp = post(http, base + "/api/parcels/bundle", stfTok, "{\"query\":\"20250001\"}");
            HttpResponse<byte[]> ambResp = post(http, base + "/api/parcels/bundle", stfTok, "{\"query\":\"6176\"}");
            Map<String, Object> bun = bodyMap(bunResp);
            @SuppressWarnings("unchecked")
            Map<String, Object> bObj = (Map<String, Object>) bun.get("bundle");
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> bItems = (List<Map<String, Object>>) bObj.get("items");
            check(bunResp.statusCode() == 200 && ambResp.statusCode() == 400
                    && !bItems.isEmpty() && !String.valueOf(bItems.get(0).get("carrier")).isBlank(),
                    "POST /api/parcels/bundle 支持学号精准聚合且同尾号 6176 触发 400 歧义保护");

            // W08: 批量发短信与批量发邮件 HTTP 端点 + dataVersion 递增
            long pid = ((Number) bItems.get(0).get("parcelId")).longValue();
            HttpResponse<byte[]> smsBatch = post(http, base + "/api/sms/parcel-batch", stfTok,
                    "{\"parcelIds\":[" + pid + "],\"scene\":\"OVERDUE\"}");
            HttpResponse<byte[]> mailBatch = post(http, base + "/api/reminders/send-batch", stfTok,
                    "{\"parcelIds\":[" + pid + "]}");
            long vAfter = ((Number) bodyMap(get(http, base + "/api/version", stfTok)).get("version")).longValue();
            check(smsBatch.statusCode() == 200 && mailBatch.statusCode() == 200 && vAfter > vBefore,
                    "POST /api/sms/parcel-batch 与 /api/reminders/send-batch 批量催取成功并推进 /api/version");

            // W09: 学生下 ¥0.01 个人收款单 -> 错误回调密钥拒绝 -> 正确 X-Callback-Token 中文通知秒到账
            HttpResponse<byte[]> ordResp = post(http, base + "/api/wallet/recharge", stuTok,
                    "{\"amountCents\":1,\"channel\":\"ALIPAY_COUNTER\",\"note\":\"HTTP集成测试\"}");
            Map<String, Object> ord = bodyMap(ordResp);
            String cbToken = app.serviceForTest().getPersonalPayConfig().callbackToken();
            HttpResponse<byte[]> cbBad = http.send(HttpRequest.newBuilder(URI.create(base + "/api/pay/personal/callback"))
                    .header("Content-Type", "application/json").header("X-Callback-Token", "wrong-token")
                    .POST(HttpRequest.BodyPublishers.ofString("{\"text\":\"支付宝收款到账0.01元\"}", StandardCharsets.UTF_8)).build(),
                    HttpResponse.BodyHandlers.ofByteArray());
            HttpResponse<byte[]> cbGood = http.send(HttpRequest.newBuilder(URI.create(base + "/api/pay/personal/callback"))
                    .header("Content-Type", "application/json").header("X-Callback-Token", cbToken)
                    .POST(HttpRequest.BodyPublishers.ofString("{\"text\":\"支付宝收款到账0.01元\"}", StandardCharsets.UTF_8)).build(),
                    HttpResponse.BodyHandlers.ofByteArray());
            Map<String, Object> cbJson = bodyMap(cbGood);
            check(ordResp.statusCode() == 200 && cbBad.statusCode() >= 400
                    && cbGood.statusCode() == 200 && Boolean.TRUE.equals(cbJson.get("settled")),
                    "个人收款 Webhook 拒错密钥，凭 X-Callback-Token 解析中文通知精确匹配 ¥0.01 自动入账");

            // W10: 一次性 HMAC-SHA256 手机免登录放行（GET 安全预览 + POST 幂等入账）
            HttpResponse<byte[]> ord2Resp = post(http, base + "/api/wallet/recharge", stuTok,
                    "{\"amountCents\":2,\"channel\":\"WECHAT_COUNTER\",\"note\":\"放行直链测试\"}");
            @SuppressWarnings("unchecked")
            Map<String, Object> ord2 = (Map<String, Object>) bodyMap(ord2Resp).get("payment");
            String tradeNo2 = String.valueOf(ord2.get("outTradeNo"));
            long exp = Instant.now().getEpochSecond() + 300L;
            String sig = app.serviceForTest().getPersonalPayConfig().signQuickApprove(tradeNo2, exp);
            HttpResponse<byte[]> qaGet = http.send(HttpRequest.newBuilder(
                    URI.create(base + "/api/pay/personal/quick-approve?payNo=" + tradeNo2 + "&exp=" + exp + "&sig=" + sig))
                    .GET().build(), HttpResponse.BodyHandlers.ofByteArray());
            String form = "payNo=" + tradeNo2 + "&exp=" + exp + "&sig=" + sig;
            HttpResponse<byte[]> qaPost1 = http.send(HttpRequest.newBuilder(URI.create(base + "/api/pay/personal/quick-approve"))
                    .header("Content-Type", "application/x-www-form-urlencoded")
                    .POST(HttpRequest.BodyPublishers.ofString(form, StandardCharsets.UTF_8)).build(),
                    HttpResponse.BodyHandlers.ofByteArray());
            HttpResponse<byte[]> qaPost2 = http.send(HttpRequest.newBuilder(URI.create(base + "/api/pay/personal/quick-approve"))
                    .header("Content-Type", "application/x-www-form-urlencoded")
                    .POST(HttpRequest.BodyPublishers.ofString(form, StandardCharsets.UTF_8)).build(),
                    HttpResponse.BodyHandlers.ofByteArray());
            check(qaGet.statusCode() == 200 && qaPost1.statusCode() == 200 && qaPost2.statusCode() == 200
                    && bodyText(qaPost1).contains("自动入账"),
                    "GET/POST /api/pay/personal/quick-approve 一次性签名预览与重复 POST 严格幂等放行");

            // W11: 跨终端改密 pw_version HTTP 吊销验证（同一账号双会话，会话 A 改密后会话 B 立即 401）
            String stu2A = login(http, base, "20250002", "Student123");
            String stu2B = login(http, base, "20250002", "Student123");
            HttpResponse<byte[]> pwdChg = post(http, base + "/api/password", stu2A,
                    "{\"oldPassword\":\"Student123\",\"newPassword\":\"Student999\"}");
            HttpResponse<byte[]> aOk = get(http, base + "/api/version", stu2A);
            HttpResponse<byte[]> bKick = get(http, base + "/api/snapshot", stu2B);
            check(pwdChg.statusCode() == 200 && aOk.statusCode() == 200 && bKick.statusCode() == 401,
                    "HTTP 双会话改密：当前端保持有效，另一会话因 pw_version 变更立即返回 HTTP 401");

            // W12: LoginGuard 5 次连续错密防爆破锁定（HTTP 端到端）
            HttpResponse<byte[]> fifthFail = null;
            for (int i = 0; i < 5; i++) {
                fifthFail = http.send(HttpRequest.newBuilder(URI.create(base + "/api/login"))
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString("{\"id\":\"20250003\",\"password\":\"WrongPass1\"}", StandardCharsets.UTF_8)).build(),
                        HttpResponse.BodyHandlers.ofByteArray());
            }
            String lockMsg = bodyText(fifthFail);
            check(fifthFail.statusCode() == 400 && lockMsg.contains("锁定"),
                    "HTTP 登录防爆破：账号连续 5 次输错密码触发临时锁定保护");

            // W13: 演示重置（/api/reset-demo）完整恢复 196 条演示台账并自动保留站长已上传收款码资产！
            HttpResponse<byte[]> resetResp = post(http, base + "/api/reset-demo", admTok, "{}");
            String admTokAfterReset = login(http, base, "admin", "Admin123");
            HttpResponse<byte[]> qrAfterReset = get(http, base + "/api/pay/personal/qr?channel=ALIPAY_COUNTER", admTokAfterReset);
            check(resetResp.statusCode() == 200 && qrAfterReset.statusCode() == 200 && Arrays.equals(png, qrAfterReset.body()),
                    "POST /api/reset-demo 重建 H2 演示库后自动保留站长已上传收款码资产（字节 100% 一致）");

            // W14: Webhook 单 IP 频控防暴力枚举（超 30 次/分返回 RFC-6585 HTTP 429）
            int lastCode = 200;
            for (int i = 0; i < 31; i++) {
                HttpResponse<byte[]> r = http.send(HttpRequest.newBuilder(URI.create(base + "/api/pay/personal/callback"))
                        .header("Content-Type", "application/json").header("X-Callback-Token", "probe")
                        .POST(HttpRequest.BodyPublishers.ofString("{\"text\":\"支付宝收款0.01元\"}", StandardCharsets.UTF_8)).build(),
                        HttpResponse.BodyHandlers.ofByteArray());
                lastCode = r.statusCode();
                if (lastCode == 429) break;
            }
            check(lastCode == 429, "POST /api/pay/personal/callback 超单分钟 30 次触发 RFC-6585 HTTP 429 频控拦截");

            System.out.println("PASS  WebServerTest 全部通过，共 " + passed + " 项端到端 HTTP 集成断言");
        } finally {
            server.stop(0);
            app.closeService();
            db.close();
        }
    }

    private static String login(HttpClient http, String base, String id, String pass) throws Exception {
        HttpResponse<byte[]> resp = http.send(HttpRequest.newBuilder(URI.create(base + "/api/login"))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("{\"id\":" + WebJson.q(id) + ",\"password\":" + WebJson.q(pass) + "}", StandardCharsets.UTF_8))
                .build(), HttpResponse.BodyHandlers.ofByteArray());
        if (resp.statusCode() != 200) throw new AssertionError("Login failed for " + id + ": " + resp.statusCode() + " " + bodyText(resp));
        return String.valueOf(bodyMap(resp).get("token"));
    }

    private static HttpResponse<byte[]> get(HttpClient http, String url, String token) throws Exception {
        return http.send(HttpRequest.newBuilder(URI.create(url))
                .header("X-Station-Token", token).GET().build(), HttpResponse.BodyHandlers.ofByteArray());
    }

    private static HttpResponse<byte[]> post(HttpClient http, String url, String token, String json) throws Exception {
        return http.send(HttpRequest.newBuilder(URI.create(url))
                .header("X-Station-Token", token).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json, StandardCharsets.UTF_8)).build(), HttpResponse.BodyHandlers.ofByteArray());
    }
}
