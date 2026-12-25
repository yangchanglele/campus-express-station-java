package station;

import station.Models.*;

import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;
import java.io.*;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Base64;
import java.util.Locale;
import java.util.UUID;

/**
 * 纯 JDK 标准库实现的 QQ 邮箱 SMTPS 传输器（零外部邮件依赖）。
 * 统一复用与 Hub 站一致的发件通道：smtp.qq.com:465（隐式 TLS）或 587（STARTTLS），
 * 采用 RFC 5321 / RFC 4954 (AUTH LOGIN) 与 RFC 2045 (UTF-8 Base64 multipart/alternative)。
 */
public final class QqSmtpTransport implements MailTransport {
    private static final DateTimeFormatter FULL = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final int CONNECT_TIMEOUT_MS = 10_000;
    private static final int READ_TIMEOUT_MS = 20_000;

    private final boolean plaintextLoopback;

    public QqSmtpTransport() {
        this(false);
    }

    /** 仅供本机 127.0.0.1 自动化协议回环测试使用；生产实例强制走 TLS。 */
    QqSmtpTransport(boolean plaintextLoopback) {
        this.plaintextLoopback = plaintextLoopback;
    }

    @Override
    public void send(MailConfig config, MailMessage message) throws IOException {
        if (config == null || !config.isConfigured()) {
            throw new IOException("QQ 邮箱 SMTP 授权码尚未配置");
        }
        if (message == null || message.to() == null || message.to().isBlank()) {
            throw new IOException("收件人邮箱为空");
        }
        String to = sanitizeAddr(message.to());
        String from = sanitizeAddr(config.fromAddress());

        try (Socket socket = openSocket(config)) {
            socket.setSoTimeout(READ_TIMEOUT_MS);
            BufferedReader in = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.ISO_8859_1));
            BufferedWriter out = new BufferedWriter(new OutputStreamWriter(socket.getOutputStream(), StandardCharsets.ISO_8859_1));

            expect(in, 220, "连接欢迎报文");
            command(out, in, "EHLO campus-express.local", 250, "EHLO");

            if (!plaintextLoopback && config.port() != 465) {
                command(out, in, "STARTTLS", 220, "STARTTLS");
                SSLSocket tls = upgradeToTls(socket, config.host(), config.port());
                in = new BufferedReader(new InputStreamReader(tls.getInputStream(), StandardCharsets.ISO_8859_1));
                out = new BufferedWriter(new OutputStreamWriter(tls.getOutputStream(), StandardCharsets.ISO_8859_1));
                command(out, in, "EHLO campus-express.local", 250, "TLS-EHLO");
            }

            command(out, in, "AUTH LOGIN", 334, "AUTH LOGIN");
            command(out, in, b64(config.username()), 334, "SMTP 账号认证");
            command(out, in, b64(config.password()), 235, "SMTP 授权码认证");

            command(out, in, "MAIL FROM:<" + from + ">", 250, "MAIL FROM");
            command(out, in, "RCPT TO:<" + to + ">", new int[]{250, 251}, "RCPT TO");
            command(out, in, "DATA", 354, "DATA");

            String mime = buildMimePayload(config, from, to, message);
            out.write(mime);
            out.write("\r\n.\r\n");
            out.flush();
            expect(in, 250, "邮件数据投递");

            try {
                out.write("QUIT\r\n");
                out.flush();
            } catch (IOException ignored) {
                // 服务器已确认 250 接收，关闭阶段异常不影响送达判定。
            }
        }
    }

    private Socket openSocket(MailConfig config) throws IOException {
        if (plaintextLoopback) {
            if (!"127.0.0.1".equals(config.host()) && !"localhost".equalsIgnoreCase(config.host())) {
                throw new IOException("非环回地址禁止使用明文 SMTP");
            }
            Socket raw = new Socket();
            raw.connect(new InetSocketAddress(config.host(), config.port()), CONNECT_TIMEOUT_MS);
            return raw;
        }
        if (config.port() == 465) {
            SSLSocketFactory factory = (SSLSocketFactory) SSLSocketFactory.getDefault();
            SSLSocket ssl = (SSLSocket) factory.createSocket();
            ssl.connect(new InetSocketAddress(config.host(), config.port()), CONNECT_TIMEOUT_MS);
            configureTlsHostname(ssl);
            ssl.startHandshake();
            return ssl;
        }
        Socket raw = new Socket();
        raw.connect(new InetSocketAddress(config.host(), config.port()), CONNECT_TIMEOUT_MS);
        return raw;
    }

    private static SSLSocket upgradeToTls(Socket raw, String host, int port) throws IOException {
        SSLSocketFactory factory = (SSLSocketFactory) SSLSocketFactory.getDefault();
        SSLSocket tls = (SSLSocket) factory.createSocket(raw, host, port, true);
        tls.setSoTimeout(READ_TIMEOUT_MS);
        configureTlsHostname(tls);
        tls.startHandshake();
        return tls;
    }

    private static void configureTlsHostname(SSLSocket ssl) {
        SSLParameters params = ssl.getSSLParameters();
        params.setEndpointIdentificationAlgorithm("HTTPS");
        ssl.setSSLParameters(params);
    }

    private static void command(BufferedWriter out, BufferedReader in, String line, int expected, String stage) throws IOException {
        command(out, in, line, new int[]{expected}, stage);
    }

    private static void command(BufferedWriter out, BufferedReader in, String line, int[] expected, String stage) throws IOException {
        out.write(line);
        out.write("\r\n");
        out.flush();
        expect(in, expected, stage);
    }

    private static void expect(BufferedReader in, int expected, String stage) throws IOException {
        expect(in, new int[]{expected}, stage);
    }

    private static void expect(BufferedReader in, int[] expected, String stage) throws IOException {
        StringBuilder full = new StringBuilder();
        int code = -1;
        String line;
        while ((line = in.readLine()) != null) {
            if (!full.isEmpty()) full.append(" | ");
            full.append(line);
            if (line.length() >= 3 && Character.isDigit(line.charAt(0))
                    && Character.isDigit(line.charAt(1)) && Character.isDigit(line.charAt(2))) {
                code = Integer.parseInt(line.substring(0, 3));
                if (line.length() == 3 || line.charAt(3) != '-') break;
            } else {
                break;
            }
        }
        for (int ok : expected) {
            if (code == ok) return;
        }
        throw new IOException("SMTP " + stage + " 失败（返回码 " + code + "）：" + full);
    }

    private static String buildMimePayload(MailConfig cfg, String from, String to, MailMessage msg) {
        String boundary = "=_CampusExpress_" + UUID.randomUUID().toString().replace("-", "");
        String dateHeader = DateTimeFormatter.RFC_1123_DATE_TIME.format(ZonedDateTime.now(ZoneId.of("Asia/Shanghai")));
        String encodedFrom = "=?UTF-8?B?" + b64(cfg.fromName()) + "?= <" + from + ">";
        String encodedSubject = "=?UTF-8?B?" + b64(msg.subject()) + "?=";

        StringBuilder sb = new StringBuilder(2048);
        sb.append("From: ").append(encodedFrom).append("\r\n");
        sb.append("To: <").append(to).append(">\r\n");
        sb.append("Subject: ").append(encodedSubject).append("\r\n");
        sb.append("Date: ").append(dateHeader).append("\r\n");
        sb.append("Message-ID: <").append(UUID.randomUUID()).append("@campus-express.zzu>\r\n");
        sb.append("MIME-Version: 1.0\r\n");
        sb.append("Content-Type: multipart/alternative; boundary=\"").append(boundary).append("\"\r\n");
        sb.append("\r\n");

        sb.append("--").append(boundary).append("\r\n");
        sb.append("Content-Type: text/plain; charset=UTF-8\r\n");
        sb.append("Content-Transfer-Encoding: base64\r\n\r\n");
        sb.append(b64Mime(msg.plainText())).append("\r\n");

        sb.append("--").append(boundary).append("\r\n");
        sb.append("Content-Type: text/html; charset=UTF-8\r\n");
        sb.append("Content-Transfer-Encoding: base64\r\n\r\n");
        sb.append(b64Mime(msg.htmlBody())).append("\r\n");

        sb.append("--").append(boundary).append("--");
        return sb.toString();
    }

    private static String sanitizeAddr(String addr) throws IOException {
        String s = addr.strip();
        if (s.contains("\r") || s.contains("\n") || s.contains("<") || s.contains(">") || !s.contains("@")) {
            throw new IOException("邮箱地址格式非法：" + s);
        }
        return s;
    }

    private static String b64(String text) {
        return Base64.getEncoder().encodeToString(text.getBytes(StandardCharsets.UTF_8));
    }

    private static String b64Mime(String text) {
        return Base64.getMimeEncoder(76, new byte[]{'\r', '\n'})
                .encodeToString(text.getBytes(StandardCharsets.UTF_8));
    }

    private static String escHtml(String s) {
        if (s == null) return "";
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }

    private static String yuan(int cents) {
        return "¥" + BigDecimal.valueOf(cents, 2).toPlainString();
    }

    /** 构建快件即将超时 / 已超时 QQ 邮箱提醒内容（HTML 卡片 + 纯文本双轨，风格与 Hub 一致）。 */
    public static MailMessage buildExpiryMessage(
            Parcel parcel, User student, User delegate, Kind kind,
            LocalDateTime now, int feeCents, String stage, String recipientEmail) {

        boolean overdue = parcel.overdue(now) || "OVERDUE".equals(stage);
        String badgeText = overdue ? "已超时滞留催取" : "即将到期提醒";
        String badgeBg = overdue ? "#fee2e2" : "#fff3a1";
        String badgeFg = overdue ? "#991b1b" : "#000000";

        long diffMin = Math.abs(Duration.between(now, parcel.deadline()).toMinutes());
        long hrs = diffMin / 60;
        long mins = diffMin % 60;
        String timeDesc = overdue
                ? String.format(Locale.ROOT, "已超过免费保管期 %d 小时 %d 分钟", hrs, mins)
                : String.format(Locale.ROOT, "距离免费截止仅剩 %d 小时 %d 分钟", hrs, mins);

        String kindName = kind == null ? parcel.kindId() : kind.name();
        String studentLabel = student == null ? parcel.studentId() : (student.name() + "（" + student.id() + "）");
        String delegateLabel = delegate == null ? "无（本人领取）" : (delegate.name() + "（" + delegate.id() + "）");

        String subject = String.format("[校园快递驿站 · %s] 运单 %s（货位 %s，取件码 %s）",
                badgeText, parcel.tracking(), parcel.slotId(), parcel.code());

        String plain = "郑州大学校园快递驿站 · 包裹到期提醒\n"
                + "========================================\n"
                + "提醒类型：" + badgeText + "\n"
                + "收件同学：" + studentLabel + "\n"
                + "运单编号：" + parcel.tracking() + "\n"
                + "快件类型：" + kindName + "\n"
                + "所在货位：" + parcel.slotId() + "\n"
                + "有效取件码：" + parcel.code() + "\n"
                + "免费截止：" + FULL.format(parcel.deadline()) + "\n"
                + "当前状态：" + timeDesc + "\n"
                + "当前预估保管费：" + yuan(feeCents) + "（超期按每 24 小时 " + yuan(parcel.dailyCents()) + " 计费）\n"
                + "代取委托：" + delegateLabel + "\n"
                + "========================================\n"
                + "请尽快携带本人学生证前往驿站柜台核验领取；如暂时不便，可登录校园快递驿站系统发起委托代取。\n"
                + "（本邮件由校园快递驿站异步提醒线程经 QQ 邮箱 SMTPS 自动发送）\n";

        String html = "<!DOCTYPE html><html><body style=\"margin:0;padding:16px;background:#f8fafc;"
                + "font-family:-apple-system,BlinkMacSystemFont,'Segoe UI','PingFang SC','Microsoft YaHei',sans-serif;color:#000000;\">"
                + "<div style=\"max-width:620px;margin:0 auto;background:#ffffff;border:1.5px solid #000000;\">"
                + "<div style=\"padding:16px 20px;background:#0E2F56;color:#ffffff;\">"
                + "<span style=\"display:inline-block;padding:3px 10px;background:" + badgeBg + ";color:" + badgeFg
                + ";font-size:12px;font-weight:700;border:1px solid #000000;\">" + escHtml(badgeText) + "</span>"
                + "<div style=\"margin-top:10px;font-size:18px;font-weight:700;\">郑州大学校园快递驿站 · 取件到期提醒</div>"
                + "<div style=\"margin-top:4px;font-size:12px;color:#e2e8f0;\">系统自动检测时间：" + FULL.format(now) + "</div>"
                + "</div>"
                + "<div style=\"padding:18px 20px;\">"
                + "<p style=\"margin:0 0 12px 0;font-size:14px;line-height:1.6;\">" + escHtml(studentLabel) + "，您好：您在驿站有一件在库包裹<strong>" + escHtml(timeDesc) + "</strong>，请尽快前往领取，避免产生额外滞留保管费。</p>"
                + "<div style=\"padding:12px 14px;background:#FFF3A1;border:1px solid #000000;margin-bottom:14px;\">"
                + "<span style=\"font-size:13px;font-weight:700;\">所在货位：" + escHtml(parcel.slotId()) + "</span>"
                + "<span style=\"float:right;font-size:18px;font-weight:700;font-family:'Times New Roman',serif;color:#880000;\">取件码：" + escHtml(parcel.code()) + "</span>"
                + "<div style=\"clear:both;\"></div></div>"
                + "<table style=\"width:100%;border-collapse:collapse;font-size:13px;border-top:1.5px solid #000000;border-bottom:1.5px solid #000000;\">"
                + rowHtml("运单编号", parcel.tracking())
                + rowHtml("快件类型", kindName)
                + rowHtml("入库时间", FULL.format(parcel.arrived()))
                + rowHtml("免费截止", FULL.format(parcel.deadline()))
                + rowHtml("代取委托", delegateLabel)
                + rowHtml("当前预估费用", yuan(feeCents) + "（超期 " + yuan(parcel.dailyCents()) + "/天）")
                + "</table>"
                + "<p style=\"margin:14px 0 0 0;font-size:12px;line-height:1.6;color:#000000;\">"
                + "温馨提示：请携带本人学生证至驿站柜台核验领取；若不便亲自前往，可登录系统在线委托同学代取（撤销或改派后系统将自动轮换取件码）。</p>"
                + "</div>"
                + "<div style=\"padding:10px 20px;background:#f8fafc;border-top:1px solid #000000;font-size:11px;color:#000000;\">"
                + "郑州大学计算机与人工智能学院 · 校园快递驿站管理系统（发件通道：1265466664@qq.com SMTPS）"
                + "</div></div></body></html>";

        return new MailMessage(recipientEmail, subject, plain, html);
    }

    public static MailMessage buildTestMessage(String recipientEmail, MailConfig cfg, LocalDateTime now) {
        String subject = "[校园快递驿站 · QQ邮箱通道测试] SMTPS 连通性验证成功";
        String plain = "校园快递驿站 QQ 邮箱提醒通道测试成功。\n"
                + "发件账号：" + cfg.fromAddress() + "\n"
                + "SMTP 服务器：" + cfg.host() + ":" + cfg.port() + "\n"
                + "提前提醒窗口：" + cfg.leadHours() + " 小时\n"
                + "发送时间：" + FULL.format(now) + "\n";
        String html = "<!DOCTYPE html><html><body style=\"margin:0;padding:16px;background:#f8fafc;font-family:'PingFang SC','Microsoft YaHei',sans-serif;color:#000000;\">"
                + "<div style=\"max-width:580px;margin:0 auto;background:#ffffff;border:1.5px solid #000000;\">"
                + "<div style=\"padding:14px 18px;background:#0E2F56;color:#ffffff;font-weight:700;font-size:16px;\">校园快递驿站 · QQ 邮箱到期提醒测试</div>"
                + "<div style=\"padding:16px 18px;font-size:13.5px;line-height:1.7;\">"
                + "<p style=\"margin:0 0 10px 0;\">您的校园快递驿站已成功接通 <strong>QQ 邮箱 SMTPS</strong> 通道，与 Hub 站统一从 <code>" + escHtml(cfg.fromAddress()) + "</code> 向即将超期或已超期的同学发送取件提醒。</p>"
                + "<table style=\"width:100%;border-collapse:collapse;font-size:13px;border-top:1.5px solid #000000;border-bottom:1.5px solid #000000;\">"
                + rowHtml("发件服务器", cfg.host() + ":" + cfg.port() + " (TLS)")
                + rowHtml("发件账号", cfg.fromAddress())
                + rowHtml("提前提醒窗口", cfg.leadHours() + " 小时内到期自动预警")
                + rowHtml("测试发送时间", FULL.format(now))
                + "</table></div></div></body></html>";
        return new MailMessage(recipientEmail, subject, plain, html);
    }

    /** 构建注册 / 找回密码 6 位邮箱验证码邮件（HTML 卡片 + 纯文本双轨，风格与到期提醒一致）。 */
    public static MailMessage buildVerificationMessage(
            String purposeLabel, String accountId, String recipientEmail,
            String code, int ttlMinutes, MailConfig cfg, LocalDateTime now) {

        String subject = String.format("[校园快递驿站 · %s] 邮箱验证码 %s（%d 分钟内有效）",
                purposeLabel, code, ttlMinutes);

        String plain = "郑州大学校园快递驿站 · 邮箱身份核验\n"
                + "========================================\n"
                + "业务类型：" + purposeLabel + "\n"
                + "关联学号：" + accountId + "\n"
                + "核验邮箱：" + recipientEmail + "\n"
                + "一次性验证码：" + code + "\n"
                + "有效时长：" + ttlMinutes + " 分钟（单次有效，请勿泄露给他人）\n"
                + "发送时间：" + FULL.format(now) + "\n"
                + "========================================\n"
                + "如非本人操作，请直接忽略此邮件。\n"
                + "（本邮件由校园快递驿站经 " + cfg.fromAddress() + " SMTPS 通道自动发送）\n";

        String html = "<!DOCTYPE html><html><body style=\"margin:0;padding:16px;background:#f8fafc;"
                + "font-family:-apple-system,BlinkMacSystemFont,'Segoe UI','PingFang SC','Microsoft YaHei',sans-serif;color:#000000;\">"
                + "<div style=\"max-width:580px;margin:0 auto;background:#ffffff;border:1.5px solid #000000;\">"
                + "<div style=\"padding:16px 20px;background:#0E2F56;color:#ffffff;\">"
                + "<span style=\"display:inline-block;padding:3px 10px;background:#FFF3A1;color:#000000;font-size:12px;font-weight:700;border:1px solid #000000;\">"
                + escHtml(purposeLabel) + "</span>"
                + "<div style=\"margin-top:10px;font-size:18px;font-weight:700;\">郑州大学校园快递驿站 · 邮箱验证码</div>"
                + "<div style=\"margin-top:4px;font-size:12px;color:#e2e8f0;\">发送时间：" + FULL.format(now) + "</div>"
                + "</div>"
                + "<div style=\"padding:18px 20px;\">"
                + "<p style=\"margin:0 0 12px 0;font-size:14px;line-height:1.6;\">您好，您正在为学号 <strong>"
                + escHtml(accountId) + "</strong> 办理<strong>" + escHtml(purposeLabel)
                + "</strong>业务，请在 <strong>" + ttlMinutes + " 分钟内</strong>输入下方 6 位验证码完成核验：</p>"
                + "<div style=\"padding:14px 16px;background:#FFF3A1;border:1.5px solid #000000;text-align:center;margin-bottom:14px;\">"
                + "<div style=\"font-size:12px;font-weight:700;margin-bottom:4px;\">一次性邮箱验证码</div>"
                + "<div style=\"font-size:28px;font-weight:700;letter-spacing:6px;font-family:'Times New Roman',serif;color:#880000;\">"
                + escHtml(code) + "</div></div>"
                + "<table style=\"width:100%;border-collapse:collapse;font-size:13px;border-top:1.5px solid #000000;border-bottom:1.5px solid #000000;\">"
                + rowHtml("业务类型", purposeLabel)
                + rowHtml("关联学号", accountId)
                + rowHtml("绑定邮箱", recipientEmail)
                + rowHtml("有效期限", ttlMinutes + " 分钟（输错 5 次自动失效）")
                + "</table>"
                + "<p style=\"margin:14px 0 0 0;font-size:12px;line-height:1.6;color:#000000;\">"
                + "安全提示：验证码仅限本次操作使用，切勿转发他人。如非本人发起，请忽略此邮件。</p>"
                + "</div>"
                + "<div style=\"padding:10px 20px;background:#f8fafc;border-top:1px solid #000000;font-size:11px;color:#000000;\">"
                + "郑州大学计算机与人工智能学院 · 校园快递驿站管理系统（发件通道：" + escHtml(cfg.fromAddress()) + " SMTPS）"
                + "</div></div></body></html>";

        return new MailMessage(recipientEmail, subject, plain, html);
    }

    private static String rowHtml(String key, String value) {
        return "<tr><td style=\"padding:7px 8px;border-bottom:1px dashed #94a3b8;font-weight:700;width:32%;\">"
                + escHtml(key) + "</td><td style=\"padding:7px 8px;border-bottom:1px dashed #94a3b8;\">"
                + escHtml(value) + "</td></tr>";
    }
}
