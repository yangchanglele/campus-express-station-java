package station;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

/**
 * QQ 邮箱 SMTPS 发件配置（默认发件人 1265466664@qq.com，主机 smtp.qq.com，端口 465）。
 * 授权码仅从环境变量、用户主目录私有配置文件或运行期配置窗读取，严禁硬编码或写入项目仓库。
 */
public record MailConfig(
        String host,
        int port,
        String username,
        String password,
        String fromAddress,
        String fromName,
        int leadHours,
        boolean autoEnabled,
        int scanIntervalSec) {

    public static final String DEFAULT_HOST = "smtp.qq.com";
    public static final int DEFAULT_PORT = 465;
    public static final String DEFAULT_SENDER = "1265466664@qq.com";
    public static final String DEFAULT_FROM_NAME = "郑州大学校园快递驿站";
    public static final int DEFAULT_LEAD_HOURS = 2;
    public static final int DEFAULT_SCAN_INTERVAL_SEC = 60;

    public MailConfig {
        host = clean(host, DEFAULT_HOST);
        if (port < 1 || port > 65535) throw new IllegalArgumentException("SMTP 端口必须在 1 至 65535 之间");
        username = clean(username, DEFAULT_SENDER);
        password = password == null ? "" : password.strip();
        fromAddress = clean(fromAddress, username);
        fromName = clean(fromName, DEFAULT_FROM_NAME);
        if (leadHours < 1 || leadHours > 72) throw new IllegalArgumentException("提前提醒窗口应为 1 至 72 小时");
        if (scanIntervalSec < 10 || scanIntervalSec > 3600) throw new IllegalArgumentException("自动扫描周期应为 10 至 3600 秒");
    }

    public static MailConfig defaults() {
        return new MailConfig(DEFAULT_HOST, DEFAULT_PORT, DEFAULT_SENDER, "",
                DEFAULT_SENDER, DEFAULT_FROM_NAME, DEFAULT_LEAD_HOURS, false, DEFAULT_SCAN_INTERVAL_SEC);
    }

    public static MailConfig fromEnvironment() {
        Properties local = loadUserLocalProperties();
        String host = pick("STATION_SMTP_HOST", local.getProperty("smtp.host"), DEFAULT_HOST);
        int port = parseInt(pick("STATION_SMTP_PORT", local.getProperty("smtp.port"), String.valueOf(DEFAULT_PORT)), DEFAULT_PORT);
        String user = pick("STATION_SMTP_USER", local.getProperty("smtp.user"), DEFAULT_SENDER);
        String pass = pick("STATION_SMTP_PASS", local.getProperty("smtp.pass"), "");
        String from = pick("STATION_SMTP_FROM", local.getProperty("smtp.from"), user);
        String name = pick("STATION_SMTP_FROM_NAME", local.getProperty("smtp.fromName"), DEFAULT_FROM_NAME);
        int lead = clamp(parseInt(pick("STATION_SMTP_LEAD_HOURS", local.getProperty("smtp.leadHours"), String.valueOf(DEFAULT_LEAD_HOURS)), DEFAULT_LEAD_HOURS), 1, 72);
        boolean auto = Boolean.parseBoolean(pick("STATION_SMTP_AUTO", local.getProperty("smtp.auto"), "false"));
        int interval = clamp(parseInt(pick("STATION_SMTP_INTERVAL_SEC", local.getProperty("smtp.intervalSec"), String.valueOf(DEFAULT_SCAN_INTERVAL_SEC)), DEFAULT_SCAN_INTERVAL_SEC), 10, 3600);
        return new MailConfig(host, port, user, pass, from, name, lead, auto, interval);
    }

    public boolean isConfigured() {
        return !host.isBlank() && !username.isBlank() && !password.isBlank() && !fromAddress.isBlank();
    }

    public String maskedSummary() {
        String state = isConfigured() ? "已配置授权码" : "未配置授权码";
        return fromAddress + " (" + host + ":" + port + " · " + state + ")";
    }

    public MailConfig withPasswordPreserved(MailConfig previous) {
        if (!password.isEmpty() || previous == null) return this;
        return new MailConfig(host, port, username, previous.password(), fromAddress, fromName, leadHours, autoEnabled, scanIntervalSec);
    }

    public static Path userLocalConfigPath() {
        String home = System.getProperty("user.home", ".");
        return Path.of(home, ".campus-express-smtp.properties");
    }

    public static void saveUserLocalConfig(MailConfig cfg) throws IOException {
        Properties p = new Properties();
        p.setProperty("smtp.host", cfg.host());
        p.setProperty("smtp.port", String.valueOf(cfg.port()));
        p.setProperty("smtp.user", cfg.username());
        p.setProperty("smtp.pass", cfg.password());
        p.setProperty("smtp.from", cfg.fromAddress());
        p.setProperty("smtp.fromName", cfg.fromName());
        p.setProperty("smtp.leadHours", String.valueOf(cfg.leadHours()));
        p.setProperty("smtp.auto", String.valueOf(cfg.autoEnabled()));
        p.setProperty("smtp.intervalSec", String.valueOf(cfg.scanIntervalSec()));
        Path path = userLocalConfigPath();
        try (OutputStream out = Files.newOutputStream(path)) {
            p.store(out, "Campus Express Station Local QQ SMTP Config (Private - Do Not Commit)");
        }
    }

    private static Properties loadUserLocalProperties() {
        Properties p = new Properties();
        Path path = userLocalConfigPath();
        if (Files.isRegularFile(path)) {
            try (InputStream in = Files.newInputStream(path)) {
                p.load(in);
            } catch (IOException ignored) {
                // 私有配置读取失败时回退到默认值，不阻塞主程序启动。
            }
        }
        return p;
    }

    private static String pick(String envKey, String propVal, String fallback) {
        String env = System.getenv(envKey);
        if (env != null && !env.isBlank()) return env.strip();
        if (propVal != null && !propVal.isBlank()) return propVal.strip();
        return fallback;
    }

    private static String clean(String v, String fallback) {
        return v == null || v.isBlank() ? fallback : v.strip();
    }

    private static int parseInt(String s, int fallback) {
        try { return Integer.parseInt(s.strip()); } catch (Exception e) { return fallback; }
    }

    private static int clamp(int v, int min, int max) {
        return Math.max(min, Math.min(max, v));
    }
}
