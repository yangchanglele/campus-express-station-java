package station;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Base64;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 零第三方 SDK 依赖的纯 JDK 17 支付宝开放平台官方沙箱网关实现：
 * - 使用 java.security.Signature (SHA256withRSA / RSA2) 完成请求加签与回调验签；
 * - 使用 java.net.http.HttpClient 直连官方沙箱网关调用 alipay.trade.precreate 与 alipay.trade.query；
 * - 返回的 qr_code 由项目内置纯 JDK QrCode.java 离线渲染为黑白矢量二维码，全程免引入外部依赖。
 */
public final class AlipaySandboxGateway implements PaymentGateway {
    private static final DateTimeFormatter TS_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final HttpClient HTTP = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(6))
            .build();

    @Override
    public PrecreateResult precreate(AlipayConfig cfg, String outTradeNo, int amountCents, String subject) throws IOException {
        if (cfg == null || !cfg.isConfigured()) {
            return new PrecreateResult(false, outTradeNo, "", "未配置支付宝沙箱密钥");
        }
        String amountStr = BigDecimal.valueOf(amountCents, 2).toPlainString();
        String biz = "{\"out_trade_no\":\"" + jsonEsc(outTradeNo)
                + "\",\"total_amount\":\"" + amountStr
                + "\",\"subject\":\"" + jsonEsc(subject) + "\"}";
        String body = execute(cfg, "alipay.trade.precreate", biz, cfg.notifyUrl());
        String code = extractJsonString(body, "code");
        String qr = extractJsonString(body, "qr_code");
        if ("10000".equals(code) && !qr.isEmpty()) {
            return new PrecreateResult(true, outTradeNo, qr, "支付宝官方沙箱预下单成功，请使用沙箱版支付宝扫码支付");
        }
        String subMsg = extractJsonString(body, "sub_msg");
        String msg = extractJsonString(body, "msg");
        throw new IOException("支付宝沙箱预下单失败（" + (code.isEmpty() ? "ERR" : code) + "）："
                + (!subMsg.isEmpty() ? subMsg : !msg.isEmpty() ? msg : "请核对沙箱 AppID 与 RSA2 密钥配置"));
    }

    @Override
    public QueryResult query(AlipayConfig cfg, String outTradeNo) throws IOException {
        if (cfg == null || !cfg.isConfigured()) {
            return new QueryResult("UNCONFIGURED", "", 0, "尚未配置支付宝沙箱密钥");
        }
        String biz = "{\"out_trade_no\":\"" + jsonEsc(outTradeNo) + "\"}";
        String body = execute(cfg, "alipay.trade.query", biz, "");
        String code = extractJsonString(body, "code");
        if (!"10000".equals(code)) {
            String subCode = extractJsonString(body, "sub_code");
            if ("ACQ.TRADE_NOT_EXIST".equals(subCode)) {
                return new QueryResult("WAIT_BUYER_PAY", "", 0, "尚未扫码支付，等待买家付款");
            }
            String subMsg = extractJsonString(body, "sub_msg");
            return new QueryResult("WAIT_BUYER_PAY", "", 0,
                    !subMsg.isEmpty() ? subMsg : "订单查询中（" + code + "）");
        }
        String status = extractJsonString(body, "trade_status");
        String tradeNo = extractJsonString(body, "trade_no");
        String totalAmt = extractJsonString(body, "total_amount");
        int cents = parseYuanToCents(totalAmt);
        return new QueryResult(status, tradeNo, cents, "支付宝查单状态：" + status);
    }

    @Override
    public boolean verifyCallbackSignature(AlipayConfig cfg, Map<String, String> params) {
        if (cfg == null || !cfg.isConfigured() || params == null || params.isEmpty()) return false;
        String sign = params.get("sign");
        if (sign == null || sign.isBlank()) return false;
        TreeMap<String, String> sorted = new TreeMap<>();
        for (var e : params.entrySet()) {
            String k = e.getKey();
            String v = e.getValue();
            if (k == null || v == null || v.isEmpty()) continue;
            if ("sign".equals(k) || "sign_type".equals(k)) continue;
            sorted.put(k, v);
        }
        String content = canonicalString(sorted);
        try {
            return rsa2Verify(content, sign.strip(), cfg.alipayPublicKey());
        } catch (Exception e) {
            return false;
        }
    }

    private static String execute(AlipayConfig cfg, String method, String bizContent, String notifyUrl) throws IOException {
        TreeMap<String, String> params = new TreeMap<>();
        params.put("app_id", cfg.appId());
        params.put("method", method);
        params.put("format", "JSON");
        params.put("charset", "utf-8");
        params.put("sign_type", "RSA2");
        params.put("timestamp", TS_FMT.format(LocalDateTime.now()));
        params.put("version", "1.0");
        if (notifyUrl != null && !notifyUrl.isBlank()) {
            params.put("notify_url", notifyUrl.strip());
        }
        params.put("biz_content", bizContent);

        String sign;
        try {
            sign = rsa2Sign(canonicalString(params), cfg.appPrivateKey());
        } catch (Exception e) {
            throw new IOException("RSA2 请求加签失败，请确认应用私钥为标准 PKCS#8 Base64 格式：" + e.getMessage(), e);
        }
        params.put("sign", sign);

        StringBuilder form = new StringBuilder(512);
        for (var e : params.entrySet()) {
            if (!form.isEmpty()) form.append('&');
            form.append(URLEncoder.encode(e.getKey(), StandardCharsets.UTF_8))
                .append('=')
                .append(URLEncoder.encode(e.getValue(), StandardCharsets.UTF_8));
        }

        try {
            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create(cfg.gatewayUrl()))
                    .timeout(Duration.ofSeconds(10))
                    .header("Content-Type", "application/x-www-form-urlencoded; charset=utf-8")
                    .POST(HttpRequest.BodyPublishers.ofString(form.toString(), StandardCharsets.UTF_8))
                    .build();
            HttpResponse<String> resp = HTTP.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (resp.statusCode() < 200 || resp.statusCode() >= 300) {
                throw new IOException("支付宝网关 HTTP 状态异常：" + resp.statusCode());
            }
            return resp.body();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("请求支付宝网关被中断", e);
        }
    }

    static String canonicalString(TreeMap<String, String> sorted) {
        StringBuilder sb = new StringBuilder(256);
        for (var e : sorted.entrySet()) {
            if (e.getValue() == null || e.getValue().isEmpty()) continue;
            if (!sb.isEmpty()) sb.append('&');
            sb.append(e.getKey()).append('=').append(e.getValue());
        }
        return sb.toString();
    }

    static String rsa2Sign(String content, String privateKeyBase64) throws Exception {
        byte[] keyBytes = Base64.getDecoder().decode(AlipayConfig.stripPemNoise(privateKeyBase64));
        PrivateKey key = KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(keyBytes));
        Signature sig = Signature.getInstance("SHA256withRSA");
        sig.initSign(key);
        sig.update(content.getBytes(StandardCharsets.UTF_8));
        return Base64.getEncoder().encodeToString(sig.sign());
    }

    static boolean rsa2Verify(String content, String signBase64, String publicKeyBase64) throws Exception {
        byte[] keyBytes = Base64.getDecoder().decode(AlipayConfig.stripPemNoise(publicKeyBase64));
        PublicKey key = KeyFactory.getInstance("RSA").generatePublic(new X509EncodedKeySpec(keyBytes));
        Signature sig = Signature.getInstance("SHA256withRSA");
        sig.initVerify(key);
        sig.update(content.getBytes(StandardCharsets.UTF_8));
        return sig.verify(Base64.getDecoder().decode(signBase64));
    }

    static String extractJsonString(String json, String field) {
        if (json == null || json.isEmpty()) return "";
        Pattern p = Pattern.compile("\"" + Pattern.quote(field) + "\"\\s*:\\s*\"((?:\\\\.|[^\"\\\\])*)\"");
        Matcher m = p.matcher(json);
        if (!m.find()) return "";
        return m.group(1).replace("\\/", "/").replace("\\\"", "\"").replace("\\\\", "\\");
    }

    static int parseYuanToCents(String yuanStr) {
        if (yuanStr == null || yuanStr.isBlank()) return 0;
        try {
            return new BigDecimal(yuanStr.strip()).movePointRight(2).intValueExact();
        } catch (Exception e) {
            return 0;
        }
    }

    private static String jsonEsc(String s) {
        if (s == null) return "";
        return s.replace("\\", "\\\\").replace("\"", "\\\"");
    }
}
