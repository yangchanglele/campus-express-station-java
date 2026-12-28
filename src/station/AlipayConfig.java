package station;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Properties;

/**
 * 支付宝开放平台官方沙箱配置（与 MailConfig 同级零密钥泄露设计）：
 * - 默认网关指向官方沙箱 https://openapi-sandbox.dl.alipaydev.com/gateway.do；
 * - 应用私钥与支付宝公钥仅从环境变量或用户主目录私有配置文件加载，严禁入库或写入代码仓库。
 */
public record AlipayConfig(
        String gatewayUrl,
        String appId,
        String appPrivateKey,
        String alipayPublicKey,
        String notifyUrl,
        boolean sandbox) {

    public static final String DEFAULT_SANDBOX_GATEWAY = "https://openapi-sandbox.dl.alipaydev.com/gateway.do";

    public AlipayConfig {
        gatewayUrl = (gatewayUrl == null || gatewayUrl.isBlank()) ? DEFAULT_SANDBOX_GATEWAY : gatewayUrl.strip();
        appId = appId == null ? "" : appId.strip();
        appPrivateKey = stripPemNoise(appPrivateKey);
        alipayPublicKey = stripPemNoise(alipayPublicKey);
        notifyUrl = notifyUrl == null ? "" : notifyUrl.strip();
    }

    public static AlipayConfig defaults() {
        return new AlipayConfig(DEFAULT_SANDBOX_GATEWAY, "", "", "", "", true);
    }

    public boolean isConfigured() {
        return !appId.isEmpty() && !appPrivateKey.isEmpty() && !alipayPublicKey.isEmpty();
    }

    /** 对外脱敏展示摘要（永不输出应用私钥）。 */
    public String maskedSummary() {
        if (!isConfigured()) {
            return "未配置支付宝沙箱密钥（在线支付自动降级为柜台审核入账）";
        }
        String maskedApp = appId.length() > 8
                ? appId.substring(0, 4) + "****" + appId.substring(appId.length() - 4)
                : appId;
        return (sandbox ? "支付宝官方沙箱" : "支付宝开放平台") + " · AppID " + maskedApp + " · RSA2 已就绪";
    }

    public static Path localConfigPath() {
        return Paths.get(System.getProperty("user.home", "."), ".campus-express-alipay.properties");
    }

    public static AlipayConfig fromEnvironment() {
        Properties fileProps = new Properties();
        Path local = localConfigPath();
        if (Files.isRegularFile(local)) {
            try (InputStream in = Files.newInputStream(local)) {
                fileProps.load(in);
            } catch (IOException ignored) {}
        }
        String gw = pick("STATION_ALIPAY_GATEWAY", fileProps, "gateway", DEFAULT_SANDBOX_GATEWAY);
        String appId = pick("STATION_ALIPAY_APP_ID", fileProps, "appId", "");
        String priv = pick("STATION_ALIPAY_PRIVATE_KEY", fileProps, "appPrivateKey", "");
        String pub = pick("STATION_ALIPAY_PUBLIC_KEY", fileProps, "alipayPublicKey", "");
        String notify = pick("STATION_ALIPAY_NOTIFY_URL", fileProps, "notifyUrl", "");
        boolean sandbox = !"false".equalsIgnoreCase(pick("STATION_ALIPAY_SANDBOX", fileProps, "sandbox", "true"));
        return new AlipayConfig(gw, appId, priv, pub, notify, sandbox);
    }

    public static void saveLocal(AlipayConfig cfg) throws IOException {
        Properties p = new Properties();
        p.setProperty("gateway", cfg.gatewayUrl());
        p.setProperty("appId", cfg.appId());
        p.setProperty("appPrivateKey", cfg.appPrivateKey());
        p.setProperty("alipayPublicKey", cfg.alipayPublicKey());
        p.setProperty("notifyUrl", cfg.notifyUrl());
        p.setProperty("sandbox", Boolean.toString(cfg.sandbox()));
        Path target = localConfigPath();
        try (OutputStream out = Files.newOutputStream(target)) {
            p.store(out, "Campus Express Alipay Sandbox Private Config (DO NOT COMMIT)");
        }
    }

    private static String pick(String envKey, Properties p, String propKey, String fallback) {
        String env = System.getenv(envKey);
        if (env != null && !env.isBlank()) return env.strip();
        String v = p.getProperty(propKey);
        if (v != null && !v.isBlank()) return v.strip();
        return fallback;
    }

    static String stripPemNoise(String raw) {
        if (raw == null || raw.isBlank()) return "";
        String cleaned = raw.replace("\r", "")
                .replaceAll("-----BEGIN [A-Z0-9 ]+-----", "")
                .replaceAll("-----END [A-Z0-9 ]+-----", "")
                .replaceAll("\\s+", "");
        return cleaned;
    }
}
