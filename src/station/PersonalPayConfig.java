package station;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Locale;
import java.util.Properties;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 个人收款码自动核验与 iPhone 快捷指令 / 邮件一键放行配置（零密钥泄露、纯 JDK 17）：
 * - callbackToken：用于校验手机端（iPhone 快捷指令 / Android SmsForwarder）回调鉴权，
 *   同时作为 HMAC-SHA256 密钥签发 10 分钟一次性「站长手机免登录一键放行」链接；
 * - 密钥仅加载自环境变量 STATION_PERSONAL_PAY_* 或私有文件 ~/.campus-express-personal-pay.properties，严禁入库。
 */
public record PersonalPayConfig(
        String callbackToken,
        String ownerEmail,
        String publicBaseUrl,
        int expireMinutes,
        boolean autoEmailOnOrder) {

    public static final String DEFAULT_PUBLIC_BASE_URL = "https://39.107.82.193/express";
    public static final int DEFAULT_EXPIRE_MINUTES = 5;
    private static final SecureRandom RNG = new SecureRandom();
    private static final Pattern AMOUNT_ZH = Pattern.compile(
            "(?:收款|入账|到账|付款|转账|支付|向你付款|人民币|¥|￥|RMB)\\s*([0-9]{1,5}(?:\\.[0-9]{1,2})?)\\s*元?");
    private static final Pattern AMOUNT_PLAIN = Pattern.compile("(?<![0-9.])([0-9]{1,5}(?:\\.[0-9]{1,2})?)\\s*元?");

    public PersonalPayConfig {
        callbackToken = callbackToken == null ? "" : callbackToken.strip();
        ownerEmail = ownerEmail == null ? "" : ownerEmail.strip();
        publicBaseUrl = normalizeBaseUrl(publicBaseUrl);
        if (expireMinutes < 2 || expireMinutes > 30) expireMinutes = DEFAULT_EXPIRE_MINUTES;
    }

    public static PersonalPayConfig defaults() {
        return new PersonalPayConfig(generateToken(), "", DEFAULT_PUBLIC_BASE_URL, DEFAULT_EXPIRE_MINUTES, false);
    }

    public static String generateToken() {
        byte[] raw = new byte[18];
        RNG.nextBytes(raw);
        StringBuilder sb = new StringBuilder(36);
        for (byte b : raw) sb.append(String.format(Locale.ROOT, "%02x", b));
        return sb.toString();
    }

    public boolean hasToken() {
        return !callbackToken.isEmpty();
    }

    public String effectiveOwnerEmail(MailConfig mailConfig) {
        if (!ownerEmail.isEmpty()) return ownerEmail;
        if (mailConfig != null && mailConfig.fromAddress() != null && !mailConfig.fromAddress().isBlank()) {
            return mailConfig.fromAddress().strip();
        }
        return "";
    }

    public String callbackEndpointUrl() {
        return publicBaseUrl + "/api/pay/personal/callback";
    }

    public String maskedToken() {
        if (callbackToken.isEmpty()) return "未生成";
        if (callbackToken.length() <= 10) return "****";
        return callbackToken.substring(0, 6) + "****" + callbackToken.substring(callbackToken.length() - 4);
    }

    public PersonalPayConfig withSecretPreserved(PersonalPayConfig prev) {
        if (prev == null) return this;
        String tok = callbackToken.isEmpty() ? prev.callbackToken() : callbackToken;
        if (tok.isEmpty()) tok = generateToken();
        return new PersonalPayConfig(tok, ownerEmail, publicBaseUrl, expireMinutes, autoEmailOnOrder);
    }

    /** 校验手机端自动回调鉴权（支持 X-Callback-Token / JSON token 或 X-Signature HMAC-SHA256 常量时间比对）。 */
    public boolean verifyWebhookAuth(String providedToken, String rawBody, String providedHmac) {
        if (callbackToken.isEmpty()) return false;
        if (providedToken != null && !providedToken.isBlank()) {
            if (MessageDigest.isEqual(
                    callbackToken.getBytes(StandardCharsets.UTF_8),
                    providedToken.strip().getBytes(StandardCharsets.UTF_8))) {
                return true;
            }
        }
        if (providedHmac != null && !providedHmac.isBlank() && rawBody != null) {
            String expected = hmacSha256Hex(callbackToken, rawBody);
            String clean = providedHmac.strip().toLowerCase(Locale.ROOT);
            if (clean.startsWith("sha256=")) clean = clean.substring(7);
            return MessageDigest.isEqual(
                    expected.getBytes(StandardCharsets.UTF_8),
                    clean.getBytes(StandardCharsets.UTF_8));
        }
        return false;
    }

    /** 签发一次性站长手机免登录放行链接的 HMAC-SHA256 签名。 */
    public String signQuickApprove(String outTradeNo, long expEpochSec) {
        if (callbackToken.isEmpty()) throw new IllegalStateException("个人收款回调密钥未就绪");
        return hmacSha256Hex(callbackToken, "QUICK_APPROVE|" + outTradeNo + "|" + expEpochSec);
    }

    /** 校验站长手机放行链接签名与有效期（防伪造、防过期重放）。 */
    public boolean verifyQuickApprove(String outTradeNo, long expEpochSec, String sig) {
        if (callbackToken.isEmpty() || outTradeNo == null || outTradeNo.isBlank() || sig == null || sig.isBlank()) {
            return false;
        }
        if (Instant.now().getEpochSecond() > expEpochSec) return false;
        String expected = signQuickApprove(outTradeNo, expEpochSec);
        return MessageDigest.isEqual(
                expected.getBytes(StandardCharsets.UTF_8),
                sig.strip().toLowerCase(Locale.ROOT).getBytes(StandardCharsets.UTF_8));
    }

    public String buildQuickApproveUrl(String outTradeNo, long expEpochSec) {
        String sig = signQuickApprove(outTradeNo, expEpochSec);
        return publicBaseUrl + "/api/pay/personal/quick-approve?payNo=" + outTradeNo
                + "&exp=" + expEpochSec + "&sig=" + sig;
    }

    /** 解析手机收款通知回调载荷（同时支持结构化 channel/amount 与原生中文收款通知原文，如「支付宝收款到账0.01元」）。 */
    public record ParsedPaymentNotice(String channel, int cents) {}

    public static ParsedPaymentNotice parseNotification(String rawChannel, String rawAmount, Integer rawCents, String rawText) {
        String text = rawText == null ? "" : rawText.strip();
        String ch = detectChannel(rawChannel, text);
        int cents = 0;
        if (rawCents != null && rawCents > 0) {
            cents = rawCents;
        } else if (rawAmount != null && !rawAmount.isBlank()) {
            cents = parseYuanToCents(rawAmount.strip());
        } else if (!text.isEmpty()) {
            cents = extractAmountCentsFromText(text);
        }
        if (cents <= 0 || cents > 200_000) {
            throw new IllegalArgumentException("无法从收款通知中识别有效金额（支持 ¥0.01 至 ¥2000.00）");
        }
        return new ParsedPaymentNotice(ch, cents);
    }

    static String detectChannel(String rawChannel, String text) {
        String c = rawChannel == null ? "" : rawChannel.strip().toUpperCase(Locale.ROOT);
        if ("ALIPAY".equals(c) || "ALIPAY_COUNTER".equals(c) || c.contains("支付宝")) return "ALIPAY_COUNTER";
        if ("WECHAT".equals(c) || "WECHAT_COUNTER".equals(c) || "WX".equals(c) || c.contains("微信")) return "WECHAT_COUNTER";
        String t = text == null ? "" : text;
        if (t.contains("支付宝") || t.toLowerCase(Locale.ROOT).contains("alipay")) return "ALIPAY_COUNTER";
        if (t.contains("微信") || t.toLowerCase(Locale.ROOT).contains("wechat")) return "WECHAT_COUNTER";
        return "";
    }

    static int extractAmountCentsFromText(String text) {
        if (text == null || text.isBlank()) return 0;
        Matcher m1 = AMOUNT_ZH.matcher(text);
        if (m1.find()) return parseYuanToCents(m1.group(1));
        Matcher m2 = AMOUNT_PLAIN.matcher(text);
        if (m2.find()) return parseYuanToCents(m2.group(1));
        return 0;
    }

    static int parseYuanToCents(String raw) {
        if (raw == null || raw.isBlank()) return 0;
        String cleaned = raw.strip().replace("¥", "").replace("￥", "").replace("元", "").replace(",", "").strip();
        try {
            BigDecimal bd = new BigDecimal(cleaned).movePointRight(2).setScale(0, RoundingMode.UNNECESSARY);
            return bd.intValueExact();
        } catch (RuntimeException e) {
            return 0;
        }
    }

    static String hmacSha256Hex(String secret, String message) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            byte[] digest = mac.doFinal(message.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(digest.length * 2);
            for (byte b : digest) sb.append(String.format(Locale.ROOT, "%02x", b));
            return sb.toString();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("JDK HmacSHA256 不可用", e);
        }
    }

    public static Path localConfigPath() {
        return Paths.get(System.getProperty("user.home", "."), ".campus-express-personal-pay.properties");
    }

    public static PersonalPayConfig fromEnvironment() {
        Properties props = new Properties();
        Path local = localConfigPath();
        if (Files.isRegularFile(local)) {
            try (InputStream in = Files.newInputStream(local)) {
                props.load(in);
            } catch (IOException ignored) {}
        }
        String token = pick("STATION_PERSONAL_PAY_TOKEN", props, "callbackToken", "");
        if (token.isEmpty()) token = generateToken();
        String ownerEmail = pick("STATION_PERSONAL_PAY_OWNER_EMAIL", props, "ownerEmail", "");
        String baseUrl = pick("STATION_PERSONAL_PAY_BASE_URL", props, "publicBaseUrl", DEFAULT_PUBLIC_BASE_URL);
        int expMin = DEFAULT_EXPIRE_MINUTES;
        try {
            expMin = Integer.parseInt(pick("STATION_PERSONAL_PAY_EXPIRE_MIN", props, "expireMinutes", "5"));
        } catch (NumberFormatException ignored) {}
        boolean autoEmail = "true".equalsIgnoreCase(pick("STATION_PERSONAL_PAY_AUTO_EMAIL", props, "autoEmailOnOrder", "false"));
        return new PersonalPayConfig(token, ownerEmail, baseUrl, expMin, autoEmail);
    }

    public static void saveLocal(PersonalPayConfig cfg) throws IOException {
        Properties p = new Properties();
        p.setProperty("callbackToken", cfg.callbackToken());
        p.setProperty("ownerEmail", cfg.ownerEmail());
        p.setProperty("publicBaseUrl", cfg.publicBaseUrl());
        p.setProperty("expireMinutes", Integer.toString(cfg.expireMinutes()));
        p.setProperty("autoEmailOnOrder", Boolean.toString(cfg.autoEmailOnOrder()));
        Path target = localConfigPath();
        try (OutputStream out = Files.newOutputStream(target)) {
            p.store(out, "Campus Express Personal QR Auto-Verify Private Config (DO NOT COMMIT)");
        }
    }

    private static String normalizeBaseUrl(String raw) {
        if (raw == null || raw.isBlank()) return DEFAULT_PUBLIC_BASE_URL;
        String s = raw.strip();
        while (s.endsWith("/")) s = s.substring(0, s.length() - 1);
        return s.isEmpty() ? DEFAULT_PUBLIC_BASE_URL : s;
    }

    private static String pick(String envKey, Properties p, String propKey, String fallback) {
        String env = System.getenv(envKey);
        if (env != null && !env.isBlank()) return env.strip();
        String v = p.getProperty(propKey);
        if (v != null && !v.isBlank()) return v.strip();
        return fallback;
    }
}
