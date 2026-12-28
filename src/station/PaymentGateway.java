package station;

import java.io.IOException;
import java.util.Map;

/**
 * 外部支付网关策略接口（纯 JDK 抽象，当前默认实现为支付宝官方开放平台沙箱 RSA2 网关，
 * 未来具备企业资质时亦可直接插拔微信支付 APIv3 或校园一卡通网关）。
 */
public interface PaymentGateway {
    record PrecreateResult(boolean liveGateway, String outTradeNo, String qrCode, String message) {}

    record QueryResult(String tradeStatus, String gatewayTradeNo, int totalCents, String message) {
        public boolean isPaid() {
            return "TRADE_SUCCESS".equals(tradeStatus) || "TRADE_FINISHED".equals(tradeStatus);
        }
    }

    /** 调用当面付预下单接口（alipay.trade.precreate），获取可渲染为二维码的付款串。 */
    PrecreateResult precreate(AlipayConfig cfg, String outTradeNo, int amountCents, String subject) throws IOException;

    /** 主动查询支付订单状态（alipay.trade.query），用于前台轮询与掉单补单。 */
    QueryResult query(AlipayConfig cfg, String outTradeNo) throws IOException;

    /** 核验支付宝异步回调表单的 RSA2（SHA256withRSA）数字签名，防伪造入账请求。 */
    boolean verifyCallbackSignature(AlipayConfig cfg, Map<String, String> params);
}
