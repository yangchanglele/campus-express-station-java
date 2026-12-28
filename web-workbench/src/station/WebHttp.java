package station;

import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpExchange;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.Map;
import java.util.zip.GZIPOutputStream;
import station.Models.PaymentOrder;

import static station.WebJson.*;

/**
 * 纯 JDK HTTP 响应封装、安全头（CSP / Referrer-Policy / nosniff）与透明 GZIP 压缩模块（从 WebServer.java 拆分）。
 */
final class WebHttp {
    private static final int GZIP_MIN_BYTES = 1024;
    private static final DateTimeFormatter FULL = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    /** 静态 Web 工作台页面安全策略：严格禁止内联 script XSS，放行自源脚本、data/blob 图像与打印 iframe。 */
    static final String STATIC_CSP =
            "default-src 'self'; script-src 'self'; style-src 'self' 'unsafe-inline'; "
            + "img-src 'self' data: blob:; font-src 'self' data:; connect-src 'self'; "
            + "media-src 'self' blob:; frame-src 'self' blob:; object-src 'none'; "
            + "base-uri 'self'; frame-ancestors 'self'";

    /** 站长手机免登录放行页安全策略：完全禁用任何脚本，严防 Referer 泄露一次性 HMAC 签名。 */
    static final String QUICK_APPROVE_CSP =
            "default-src 'none'; style-src 'unsafe-inline'; form-action 'self'; base-uri 'none'; frame-ancestors 'none'";

    /** 纯 API JSON 响应安全策略。 */
    static final String API_CSP = "default-src 'none'; frame-ancestors 'none'";

    private WebHttp() {}

    static void addApiSecurityHeaders(Headers h) {
        h.set("X-Content-Type-Options", "nosniff");
        h.set("X-Frame-Options", "DENY");
        h.set("Referrer-Policy", "no-referrer");
        h.set("Content-Security-Policy", API_CSP);
    }

    static void addStaticSecurityHeaders(Headers h) {
        h.set("X-Content-Type-Options", "nosniff");
        h.set("X-Frame-Options", "SAMEORIGIN");
        h.set("Referrer-Policy", "no-referrer");
        h.set("Content-Security-Policy", STATIC_CSP);
    }

    static boolean acceptsGzip(HttpExchange ex) {
        String ae = ex.getRequestHeaders().getFirst("Accept-Encoding");
        return ae != null && ae.toLowerCase(Locale.ROOT).contains("gzip");
    }

    static byte[] gzip(byte[] raw) throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream(Math.max(256, raw.length / 3));
        try (GZIPOutputStream gz = new GZIPOutputStream(baos)) {
            gz.write(raw);
        }
        return baos.toByteArray();
    }

    static void sendBytes(HttpExchange ex, int status, byte[] raw, boolean compressible) throws IOException {
        Headers h = ex.getResponseHeaders();
        byte[] payload = raw;
        if (compressible && raw.length >= GZIP_MIN_BYTES && acceptsGzip(ex)) {
            byte[] compressed = gzip(raw);
            if (compressed.length < raw.length) {
                payload = compressed;
                h.set("Content-Encoding", "gzip");
                h.set("Vary", "Accept-Encoding");
            }
        }
        ex.sendResponseHeaders(status, payload.length);
        try (OutputStream out = ex.getResponseBody()) {
            out.write(payload);
        }
    }

    static void sendJson(HttpExchange ex, int status, String json) throws IOException {
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        Headers h = ex.getResponseHeaders();
        h.set("Content-Type", "application/json; charset=utf-8");
        addApiSecurityHeaders(h);
        sendBytes(ex, status, bytes, true);
    }

    static void sendPlain(HttpExchange ex, int status, String text) throws IOException {
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        Headers h = ex.getResponseHeaders();
        h.set("Content-Type", "text/plain; charset=utf-8");
        addApiSecurityHeaders(h);
        sendBytes(ex, status, bytes, false);
    }

    static void sendHtml(HttpExchange ex, int status, String html) throws IOException {
        byte[] bytes = html.getBytes(StandardCharsets.UTF_8);
        Headers h = ex.getResponseHeaders();
        h.set("Content-Type", "text/html; charset=utf-8");
        h.set("Cache-Control", "no-store");
        h.set("X-Content-Type-Options", "nosniff");
        h.set("X-Frame-Options", "DENY");
        h.set("Referrer-Policy", "no-referrer");
        h.set("Content-Security-Policy", QUICK_APPROVE_CSP);
        sendBytes(ex, status, bytes, true);
    }

    static String readRawBody(HttpExchange ex, int maxBytes) throws IOException {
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

    static Map<String, Object> readJsonObject(HttpExchange ex, int maxBytes) throws IOException {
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
        return parseObject(buf.toString(StandardCharsets.UTF_8));
    }

    static String renderQuickApproveHtml(StationService.QuickApprovePreview pv, long exp, String sig,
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

    static String renderQuickApproveErrorHtml(String msg) {
        return "<!doctype html><html lang=\"zh-CN\"><head><meta charset=\"utf-8\">"
                + "<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">"
                + "<title>核验链接无效</title></head>"
                + "<body style=\"margin:0;padding:20px;background:#F7F5EF;font-family:-apple-system,sans-serif;color:#000;\">"
                + "<div style=\"max-width:440px;margin:0 auto;background:#fff;border:1.5px solid #000;padding:18px;\">"
                + "<h3 style=\"margin:0 0 10px;color:#880000;\">放行链接校验未通过</h3>"
                + "<p style=\"margin:0;font-size:14px;\">" + escHtml(msg) + "</p>"
                + "</div></body></html>";
    }
}
