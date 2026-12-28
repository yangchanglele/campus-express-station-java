package station;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 纯 JDK 17 零第三方 SDK 多通道手机短信网关：
 * 1. ALIYUN：完整实现阿里云 OpenAPI 2017-05-25 SendSms 的 POP 百分比编码与 HMAC-SHA1 签名直连；
 * 2. HTTP_WEBHOOK：发送 UTF-8 JSON 报文（内置 phone/targets/code/content/msg 字段，原生兼容 Spug 推送助手与常见 HTTP 短信接口）；
 * 3. SIMULATED：未配置真实通道密钥或主动选择仿真模式时，零报错优雅降级至站内仿真手机收件箱。
 */
public final class MultiChannelSmsGateway implements SmsTransport {
    private static final DateTimeFormatter ALIYUN_UTC = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss'Z'")
            .withZone(ZoneOffset.UTC);
    private static final Pattern JSON_STR_CODE = Pattern.compile("\"Code\"\\s*:\\s*\"([^\"]+)\"");
    private static final Pattern JSON_LOW_CODE_STR = Pattern.compile("\"code\"\\s*:\\s*\"([^\"]+)\"");
    private static final Pattern JSON_LOW_CODE_NUM = Pattern.compile("\"code\"\\s*:\\s*(-?[0-9]+)");
    private static final Pattern JSON_MSG = Pattern.compile("\"(?:Message|message|msg|error)\"\\s*:\\s*\"([^\"]+)\"");
    private static final Pattern JSON_BIZ_ID = Pattern.compile("\"BizId\"\\s*:\\s*\"([^\"]+)\"");
    private static final Pattern JSON_ID = Pattern.compile("\"(?:RequestId|request_id|msgId|id)\"\\s*:\\s*\"([^\"]+)\"");
    private static final Pattern SIX_DIGIT_CODE = Pattern.compile("(?<![0-9])([0-9]{6})(?![0-9])");

    private final HttpClient http;

    public MultiChannelSmsGateway() {
        this.http = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(8))
                .build();
    }

    @Override
    public SmsDispatchResult send(SmsConfig config, SmsRequest request) throws IOException {
        Objects.requireNonNull(config, "短信配置不能为空");
        Objects.requireNonNull(request, "短信请求不能为空");
        String effective = config.effectiveProvider();
        if (SmsConfig.PROVIDER_SIMULATED.equals(effective)) {
            String simId = "SIM-" + Long.toString(System.currentTimeMillis(), 36).toUpperCase(Locale.ROOT)
                    + "-" + String.format(Locale.ROOT, "%04d", Math.abs(Objects.hash(request.phone(), request.content())) % 10000);
            String note = SmsConfig.PROVIDER_SIMULATED.equals(config.provider())
                    ? "已送达站内仿真手机收件箱（可在管理员「短信网关配置」切换阿里云 SMS 或 HTTP/Spug 真发）"
                    : "所选外部通道密钥未完整配置，已安全降级至站内仿真手机收件箱";
            return new SmsDispatchResult("SIMULATED", SmsConfig.PROVIDER_SIMULATED, simId, note);
        }
        if (SmsConfig.PROVIDER_ALIYUN.equals(effective)) {
            return sendViaAliyun(config, request);
        }
        return sendViaWebhook(config, request);
    }

    private SmsDispatchResult sendViaAliyun(SmsConfig config, SmsRequest request) throws IOException {
        boolean pnvs = config.isAliyunPnvs();
        TreeMap<String, String> params = new TreeMap<>();
        params.put("AccessKeyId", config.aliyunAccessKeyId());
        params.put("Action", pnvs ? "SendSmsVerifyCode" : "SendSms");
        params.put("Format", "JSON");
        if (pnvs) {
            params.put("CodeLength", "6");
            params.put("CodeType", "1");
            params.put("PhoneNumber", request.phone());
            params.put("ReturnVerifyCode", "true");
            params.put("ValidTime", "300");
        } else {
            params.put("PhoneNumbers", request.phone());
        }
        params.put("RegionId", "cn-hangzhou");
        params.put("SignName", config.signName());
        params.put("SignatureMethod", "HMAC-SHA1");
        params.put("SignatureNonce", UUID.randomUUID().toString());
        params.put("SignatureVersion", "1.0");
        params.put("TemplateCode", config.aliyunTemplateCode());
        params.put("TemplateParam", pnvs
                ? buildAliyunPnvsTemplateParamJson(request)
                : buildAliyunTemplateParamJson(config.aliyunTemplateCode(), request));
        params.put("Timestamp", ALIYUN_UTC.format(Instant.now()));
        params.put("Version", "2017-05-25");

        String canonical = buildCanonicalQuery(params);
        String stringToSign = "POST&%2F&" + popEncode(canonical);
        String signature = hmacSha1Base64(config.aliyunAccessKeySecret() + "&", stringToSign);
        String body = "Signature=" + popEncode(signature) + "&" + canonical;

        HttpRequest httpReq = HttpRequest.newBuilder(URI.create(config.aliyunEndpoint()))
                .timeout(Duration.ofSeconds(10))
                .header("Content-Type", "application/x-www-form-urlencoded; charset=utf-8")
                .header("Accept", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
                .build();
        try {
            HttpResponse<String> resp = http.send(httpReq, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            String respBody = resp.body() == null ? "" : resp.body();
            String code = firstGroup(JSON_STR_CODE, respBody);
            String bizId = firstGroup(JSON_BIZ_ID, respBody);
            if (bizId.isEmpty()) bizId = firstGroup(JSON_ID, respBody);
            String msg = firstGroup(JSON_MSG, respBody);
            if (resp.statusCode() >= 200 && resp.statusCode() < 300 && "OK".equalsIgnoreCase(code)) {
                String okDesc = pnvs
                        ? "阿里云号码认证 SMS 已送达（模板 " + config.aliyunTemplateCode() + " · 签名【" + config.signName() + "】）"
                        : "阿里云 SMS 已受理（模板 " + config.aliyunTemplateCode() + "）";
                return new SmsDispatchResult("SENT", SmsConfig.PROVIDER_ALIYUN,
                        bizId.isEmpty() ? "ALI-" + System.currentTimeMillis() : bizId, okDesc);
            }
            String err = (pnvs ? "阿里云号码认证 SMS 拒收（HTTP " : "阿里云 SMS 拒收（HTTP ") + resp.statusCode()
                    + (code.isEmpty() ? "" : " · " + code)
                    + (msg.isEmpty() ? "" : " · " + msg) + "）";
            return new SmsDispatchResult("FAILED", SmsConfig.PROVIDER_ALIYUN, bizId, clip(err, 240));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("阿里云 SMS 请求被中断", e);
        }
    }

    private SmsDispatchResult sendViaWebhook(SmsConfig config, SmsRequest request) throws IOException {
        String targetUrl = config.webhookUrl()
                .replace("{phone}", urlEncode(request.phone()))
                .replace("{code}", urlEncode(request.pickupCode()))
                .replace("{tracking}", urlEncode(request.tracking()))
                .replace("{slot}", urlEncode(request.slotId()))
                .replace("{content}", urlEncode(request.content()));

        String json = buildWebhookJson(config, request);
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(targetUrl))
                .timeout(Duration.ofSeconds(10))
                .header("Content-Type", "application/json; charset=utf-8")
                .header("Accept", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json, StandardCharsets.UTF_8));
        if (!config.webhookToken().isEmpty()) {
            builder.header("Authorization", "Bearer " + config.webhookToken());
        }
        try {
            HttpResponse<String> resp = http.send(builder.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            String respBody = resp.body() == null ? "" : resp.body();
            String reqId = firstGroup(JSON_ID, respBody);
            String msg = firstGroup(JSON_MSG, respBody);
            if (resp.statusCode() >= 200 && resp.statusCode() < 300 && !isWebhookLogicalError(respBody)) {
                return new SmsDispatchResult("SENT", SmsConfig.PROVIDER_HTTP_WEBHOOK,
                        reqId.isEmpty() ? "HOOK-" + System.currentTimeMillis() : reqId,
                        "HTTP / Spug 短信网关已投递（HTTP " + resp.statusCode() + "）");
            }
            String err = "HTTP / Spug 短信网关返回异常（HTTP " + resp.statusCode()
                    + (msg.isEmpty() ? "" : " · " + msg) + "）";
            return new SmsDispatchResult("FAILED", SmsConfig.PROVIDER_HTTP_WEBHOOK, reqId, clip(err, 240));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("HTTP 短信网关请求被中断", e);
        }
    }

    /** 构造阿里云号码认证短信（dypnsapi SendSmsVerifyCode）模板参数 JSON：兼容系统赠送模板 100001–100005（code + min）。 */
    static String buildAliyunPnvsTemplateParamJson(SmsRequest req) {
        String code = req.pickupCode();
        if (!code.matches("[0-9]{4,6}")) {
            String fromBody = firstGroup(SIX_DIGIT_CODE, req.content());
            code = !fromBody.isEmpty()
                    ? fromBody
                    : String.format(Locale.ROOT, "%06d", Math.abs(Objects.hash(req.phone(), req.content())) % 900000 + 100000);
        }
        return "{\"code\":" + jsonStr(code) + ",\"min\":\"5\"}";
    }

    /** 构造阿里云 TemplateParam JSON；兼容官方免费测试模板 SMS_154950909（仅允许 code 变量）。 */
    static String buildAliyunTemplateParamJson(String templateCode, SmsRequest req) {
        if ("SMS_154950909".equalsIgnoreCase(templateCode)) {
            String numericCode = req.pickupCode().matches("[0-9]{4,6}") ? req.pickupCode() : "884216";
            return "{\"code\":" + jsonStr(numericCode) + "}";
        }
        StringBuilder sb = new StringBuilder("{");
        boolean first = true;
        if (!req.templateParams().isEmpty()) {
            for (var e : req.templateParams().entrySet()) {
                if (!first) sb.append(',');
                sb.append(jsonStr(e.getKey())).append(':').append(jsonStr(e.getValue()));
                first = false;
            }
        } else {
            if (!req.pickupCode().isEmpty()) {
                sb.append("\"code\":").append(jsonStr(req.pickupCode()));
                first = false;
            }
            if (!req.tracking().isEmpty()) {
                if (!first) sb.append(',');
                sb.append("\"tracking\":").append(jsonStr(req.tracking()));
                first = false;
            }
            if (!req.slotId().isEmpty()) {
                if (!first) sb.append(',');
                sb.append("\"slot\":").append(jsonStr(req.slotId()));
                first = false;
            }
            if (first) {
                sb.append("\"code\":").append(jsonStr("000000"));
            }
        }
        return sb.append('}').toString();
    }

    /** 构造同时兼容 Spug 推送助手（targets/code/msg）与通用 REST 短信网关（phone/content/signName）的 JSON。 */
    static String buildWebhookJson(SmsConfig cfg, SmsRequest req) {
        StringBuilder sb = new StringBuilder();
        sb.append("{\"phone\":").append(jsonStr(req.phone()))
          .append(",\"targets\":").append(jsonStr(req.phone()))
          .append(",\"signName\":").append(jsonStr(cfg.signName()))
          .append(",\"scene\":").append(jsonStr(req.scene()))
          .append(",\"tracking\":").append(jsonStr(req.tracking()))
          .append(",\"slot\":").append(jsonStr(req.slotId()))
          .append(",\"code\":").append(jsonStr(req.pickupCode()))
          .append(",\"content\":").append(jsonStr(req.content()))
          .append(",\"msg\":").append(jsonStr(req.content()))
          .append('}');
        return sb.toString();
    }

    /** 阿里云 POP 规范签名校验辅助（同步供自动化环回测试验签使用）。 */
    static boolean verifyAliyunSignature(Map<String, String> params, String accessKeySecret) {
        if (params == null || accessKeySecret == null) return false;
        String sig = params.get("Signature");
        if (sig == null || sig.isBlank()) return false;
        TreeMap<String, String> sorted = new TreeMap<>(params);
        sorted.remove("Signature");
        String canonical = buildCanonicalQuery(sorted);
        String expected = hmacSha1Base64(accessKeySecret + "&", "POST&%2F&" + popEncode(canonical));
        return expected.equals(sig);
    }

    static String buildCanonicalQuery(TreeMap<String, String> sortedParams) {
        StringBuilder sb = new StringBuilder();
        boolean first = true;
        for (var e : sortedParams.entrySet()) {
            if (!first) sb.append('&');
            sb.append(popEncode(e.getKey())).append('=').append(popEncode(e.getValue()));
            first = false;
        }
        return sb.toString();
    }

    static String popEncode(String raw) {
        if (raw == null) return "";
        return URLEncoder.encode(raw, StandardCharsets.UTF_8)
                .replace("+", "%20")
                .replace("*", "%2A")
                .replace("%7E", "~");
    }

    private static String hmacSha1Base64(String key, String data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA1");
            mac.init(new SecretKeySpec(key.getBytes(StandardCharsets.UTF_8), "HmacSHA1"));
            return Base64.getEncoder().encodeToString(mac.doFinal(data.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("JDK HMAC-SHA1 算法不可用", e);
        }
    }

    private static boolean isWebhookLogicalError(String body) {
        if (body == null || body.isBlank()) return false;
        String numCode = firstGroup(JSON_LOW_CODE_NUM, body);
        if (!numCode.isEmpty() && !"0".equals(numCode) && !"200".equals(numCode)) return true;
        String strCode = firstGroup(JSON_LOW_CODE_STR, body);
        if (!strCode.isEmpty() && !"OK".equalsIgnoreCase(strCode) && !"0".equals(strCode) && !"200".equals(strCode)) return true;
        return body.contains("\"ok\":false") || body.contains("\"success\":false");
    }

    private static String firstGroup(Pattern p, String text) {
        if (text == null || text.isEmpty()) return "";
        Matcher m = p.matcher(text);
        return m.find() ? m.group(1) : "";
    }

    private static String urlEncode(String s) {
        return URLEncoder.encode(s == null ? "" : s, StandardCharsets.UTF_8);
    }

    private static String jsonStr(String s) {
        if (s == null) return "\"\"";
        StringBuilder sb = new StringBuilder(s.length() + 2).append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (c < 0x20) sb.append(String.format(Locale.ROOT, "\\u%04x", (int) c));
                    else sb.append(c);
                }
            }
        }
        return sb.append('"').toString();
    }

    private static String clip(String s, int max) {
        if (s == null) return "";
        return s.length() <= max ? s : s.substring(0, Math.max(0, max - 1)) + "…";
    }
}
