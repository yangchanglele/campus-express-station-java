package station;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Locale;
import java.util.Properties;

/**
 * 多通道手机短信网关配置（与 MailConfig、AlipayConfig 同级零密钥泄露设计）：
 * - 支持三种运行通道：
 *   1. SIMULATED：离线仿真手机收件箱（默认零门槛模式，所有取件码/催取短信写入 sms_logs 并实时展示于学生手机短信盒）；
 *   2. ALIYUN：阿里云短信服务纯 JDK HMAC-SHA1 协议直连（dysmsapi.aliyuncs.com，支持免费测试签名/模板或企业模板）；
 *   3. HTTP_WEBHOOK：通用 HTTP JSON 短信网关（兼容 Spug 推送助手、短信宝代理及自定义校园短信接口）。
 * - 密钥与令牌仅从环境变量或用户主目录私有配置文件 ~/.campus-express-sms.properties 加载，严禁入库或写入代码仓库。
 */
public record SmsConfig(
        String provider,
        String signName,
        String aliyunEndpoint,
        String aliyunAccessKeyId,
        String aliyunAccessKeySecret,
        String aliyunTemplateCode,
        String webhookUrl,
        String webhookToken,
        boolean autoOnReceive) {

    public static final String PROVIDER_SIMULATED = "SIMULATED";
    public static final String PROVIDER_ALIYUN = "ALIYUN";
    public static final String PROVIDER_HTTP_WEBHOOK = "HTTP_WEBHOOK";
    public static final String DEFAULT_SIGN_NAME = "郑州大学快递驿站";
    public static final String DEFAULT_ALIYUN_ENDPOINT = "https://dysmsapi.aliyuncs.com";
    public static final String DEFAULT_ALIYUN_PNVS_ENDPOINT = "https://dypnsapi.aliyuncs.com";

    public SmsConfig {
        provider = normalizeProvider(provider);
        signName = clean(signName, DEFAULT_SIGN_NAME);
        if (signName.length() > 32) throw new IllegalArgumentException("短信签名不能超过 32 个字符");
        aliyunEndpoint = clean(aliyunEndpoint, DEFAULT_ALIYUN_ENDPOINT);
        aliyunAccessKeyId = clean(aliyunAccessKeyId, "");
        aliyunAccessKeySecret = clean(aliyunAccessKeySecret, "");
        aliyunTemplateCode = clean(aliyunTemplateCode, "");
        webhookUrl = clean(webhookUrl, "");
        webhookToken = clean(webhookToken, "");
    }

    public static SmsConfig defaults() {
        return new SmsConfig(PROVIDER_SIMULATED, DEFAULT_SIGN_NAME, DEFAULT_ALIYUN_ENDPOINT,
                "", "", "", "", "", true);
    }

    public static String normalizeProvider(String raw) {
        if (raw == null || raw.isBlank()) return PROVIDER_SIMULATED;
        String up = raw.strip().toUpperCase(Locale.ROOT);
        return switch (up) {
            case PROVIDER_ALIYUN, PROVIDER_HTTP_WEBHOOK, PROVIDER_SIMULATED -> up;
            default -> throw new IllegalArgumentException("不支持的短信通道类型：" + raw + "（可选 SIMULATED / ALIYUN / HTTP_WEBHOOK）");
        };
    }

    /** 当前是否已完整配置所选真实外发短信通道的凭据。 */
    public boolean isRealChannelConfigured() {
        if (PROVIDER_ALIYUN.equals(provider)) {
            return !aliyunAccessKeyId.isEmpty() && !aliyunAccessKeySecret.isEmpty() && !aliyunTemplateCode.isEmpty();
        }
        if (PROVIDER_HTTP_WEBHOOK.equals(provider)) {
            return !webhookUrl.isEmpty() && (webhookUrl.startsWith("http://") || webhookUrl.startsWith("https://"));
        }
        return false;
    }

    /** 当前是否为阿里云号码认证短信认证（PNVS SendSmsVerifyCode，个人实名免企业营业执照即可向任意手机号发码）。 */
    public boolean isAliyunPnvs() {
        return PROVIDER_ALIYUN.equals(provider)
                && (aliyunEndpoint.toLowerCase(Locale.ROOT).contains("dypnsapi")
                || aliyunTemplateCode.matches("[0-9]{6}"));
    }

    /** 实际生效的投递通道：若所选外部通道未配置凭据，则安全降级为 SIMULATED 仿真手机收件箱。 */
    public String effectiveProvider() {
        return isRealChannelConfigured() ? provider : PROVIDER_SIMULATED;
    }

    public String providerLabel() {
        return switch (provider) {
            case PROVIDER_ALIYUN -> isAliyunPnvs() ? "阿里云号码认证 SMS (PNVS)" : "阿里云 SMS (HMAC-SHA1)";
            case PROVIDER_HTTP_WEBHOOK -> "通用 HTTP / Spug 短信网关";
            default -> "离线仿真手机收件箱";
        };
    }

    public String effectiveProviderLabel() {
        return switch (effectiveProvider()) {
            case PROVIDER_ALIYUN -> isAliyunPnvs() ? "阿里云号码认证 SMS 真发通道" : "阿里云 SMS 真发通道";
            case PROVIDER_HTTP_WEBHOOK -> "HTTP / Spug 短信真发通道";
            default -> "离线仿真手机收件箱";
        };
    }

    /** 管理员局部修改配置时保留原内存中的密钥/令牌，避免空字段覆盖。 */
    public SmsConfig withSecretsPreserved(SmsConfig previous) {
        if (previous == null) return this;
        String sec = aliyunAccessKeySecret.isEmpty() ? previous.aliyunAccessKeySecret() : aliyunAccessKeySecret;
        String tok = webhookToken.isEmpty() ? previous.webhookToken() : webhookToken;
        return new SmsConfig(provider, signName, aliyunEndpoint, aliyunAccessKeyId, sec,
                aliyunTemplateCode, webhookUrl, tok, autoOnReceive);
    }

    /** 对外脱敏展示摘要（永不暴露 AccessKeySecret 或 Webhook Token）。 */
    public String maskedSummary() {
        if (PROVIDER_ALIYUN.equals(provider)) {
            if (!isRealChannelConfigured()) {
                return "阿里云 SMS 凭据未补齐（自动降级为仿真手机收件箱）";
            }
            String maskedId = aliyunAccessKeyId.length() > 8
                    ? aliyunAccessKeyId.substring(0, 4) + "****" + aliyunAccessKeyId.substring(aliyunAccessKeyId.length() - 4)
                    : "****";
            String prefix = isAliyunPnvs() ? "阿里云号码认证 SMS 已就绪" : "阿里云 SMS 已就绪";
            return prefix + " · Key " + maskedId + " · 模板 " + aliyunTemplateCode + " · 签名【" + signName + "】"
                    + (autoOnReceive ? " · 入库自动触发" : " · 手动/点选真发");
        }
        if (PROVIDER_HTTP_WEBHOOK.equals(provider)) {
            if (!isRealChannelConfigured()) {
                return "HTTP / Spug 网关地址未配置（自动降级为仿真手机收件箱）";
            }
            String shortUrl = webhookUrl.length() > 42 ? webhookUrl.substring(0, 39) + "…" : webhookUrl;
            return "HTTP / Spug 短信通道已就绪 · " + shortUrl + " · 签名【" + signName + "】";
        }
        return "离线仿真手机收件箱 · 签名【" + signName + "】" + (autoOnReceive ? " · 入库自动触发" : " · 手动发送");
    }

    public static Path localConfigPath() {
        return Paths.get(System.getProperty("user.home", "."), ".campus-express-sms.properties");
    }

    public static SmsConfig fromEnvironment() {
        Properties fileProps = new Properties();
        Path local = localConfigPath();
        if (Files.isRegularFile(local)) {
            try (InputStream in = Files.newInputStream(local)) {
                fileProps.load(in);
            } catch (IOException ignored) {
                // 私有配置读取失败时自动回退至安全默认值，不阻断服务启动。
            }
        }
        String provider = pick("STATION_SMS_PROVIDER", fileProps, "provider", PROVIDER_SIMULATED);
        String signName = pick("STATION_SMS_SIGN_NAME", fileProps, "signName", DEFAULT_SIGN_NAME);
        String aliEndpoint = pick("STATION_SMS_ALIYUN_ENDPOINT", fileProps, "aliyunEndpoint", DEFAULT_ALIYUN_ENDPOINT);
        String aliKeyId = pick("STATION_SMS_ALIYUN_KEY_ID", fileProps, "aliyunAccessKeyId", "");
        String aliSecret = pick("STATION_SMS_ALIYUN_KEY_SECRET", fileProps, "aliyunAccessKeySecret", "");
        String aliTpl = pick("STATION_SMS_ALIYUN_TEMPLATE", fileProps, "aliyunTemplateCode", "");
        String hookUrl = pick("STATION_SMS_WEBHOOK_URL", fileProps, "webhookUrl", "");
        String hookTok = pick("STATION_SMS_WEBHOOK_TOKEN", fileProps, "webhookToken", "");
        boolean autoOnReceive = !"false".equalsIgnoreCase(pick("STATION_SMS_AUTO_ON_RECEIVE", fileProps, "autoOnReceive", "true"));
        try {
            return new SmsConfig(provider, signName, aliEndpoint, aliKeyId, aliSecret, aliTpl, hookUrl, hookTok, autoOnReceive);
        } catch (IllegalArgumentException e) {
            return defaults();
        }
    }

    public static void saveLocal(SmsConfig cfg) throws IOException {
        Properties p = new Properties();
        p.setProperty("provider", cfg.provider());
        p.setProperty("signName", cfg.signName());
        p.setProperty("aliyunEndpoint", cfg.aliyunEndpoint());
        p.setProperty("aliyunAccessKeyId", cfg.aliyunAccessKeyId());
        p.setProperty("aliyunAccessKeySecret", cfg.aliyunAccessKeySecret());
        p.setProperty("aliyunTemplateCode", cfg.aliyunTemplateCode());
        p.setProperty("webhookUrl", cfg.webhookUrl());
        p.setProperty("webhookToken", cfg.webhookToken());
        p.setProperty("autoOnReceive", Boolean.toString(cfg.autoOnReceive()));
        Path target = localConfigPath();
        try (OutputStream out = Files.newOutputStream(target)) {
            p.store(out, "Campus Express Multi-Channel SMS Private Config (DO NOT COMMIT)");
        }
    }

    private static String pick(String envKey, Properties p, String propKey, String fallback) {
        String env = System.getenv(envKey);
        if (env != null && !env.isBlank()) return env.strip();
        String v = p.getProperty(propKey);
        if (v != null && !v.isBlank()) return v.strip();
        return fallback;
    }

    private static String clean(String v, String fallback) {
        return v == null || v.isBlank() ? fallback : v.strip();
    }
}
