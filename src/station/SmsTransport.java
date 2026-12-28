package station;

import java.io.IOException;
import java.util.Map;

/**
 * 手机短信发送策略接口（与 MailTransport、PaymentGateway 保持一致的依赖倒置抽象）。
 * 业务层仅依赖该接口，默认注入纯 JDK 17 实现的多通道网关 MultiChannelSmsGateway，
 * 自动化测试既可注入本地内存桩，也可对接 127.0.0.1 环回 HTTP 服务验证真实阿里云 HMAC-SHA1 与 Webhook 报文。
 */
public interface SmsTransport {

    /** 短信投递请求载体。 */
    record SmsRequest(
            String phone,
            String scene,
            String tracking,
            String slotId,
            String pickupCode,
            String content,
            Map<String, String> templateParams) {
        public SmsRequest {
            phone = phone == null ? "" : phone.strip();
            scene = scene == null ? "MANUAL" : scene.strip();
            tracking = tracking == null ? "" : tracking.strip();
            slotId = slotId == null ? "" : slotId.strip();
            pickupCode = pickupCode == null ? "" : pickupCode.strip();
            content = content == null ? "" : content.strip();
            templateParams = templateParams == null ? Map.of() : Map.copyOf(templateParams);
        }
    }

    /** 短信投递回执：status 为 SENT / SIMULATED / FAILED / SKIPPED。 */
    record SmsDispatchResult(
            String status,
            String channel,
            String providerMessageId,
            String detail) {
        public SmsDispatchResult {
            status = status == null ? "FAILED" : status.strip();
            channel = channel == null ? SmsConfig.PROVIDER_SIMULATED : channel.strip();
            providerMessageId = providerMessageId == null ? "" : providerMessageId.strip();
            detail = detail == null ? "" : detail.strip();
        }
    }

    SmsDispatchResult send(SmsConfig config, SmsRequest request) throws IOException;
}
