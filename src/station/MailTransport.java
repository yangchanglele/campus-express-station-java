package station;

import java.io.IOException;

/**
 * 邮件传输策略接口。
 * 业务层与后台投递线程只依赖此接口，默认注入纯 JDK SSLSocket 的 QQ 邮箱 SMTPS 实现，
 * 自动化测试可注入本地环回桩或模拟传输器以实现零外网依赖验证。
 */
public interface MailTransport {
    record MailMessage(String to, String subject, String plainText, String htmlBody) {}

    void send(MailConfig config, MailMessage message) throws IOException;
}
