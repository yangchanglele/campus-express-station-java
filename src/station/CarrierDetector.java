package station;

import java.util.Locale;

/**
 * 快递运单承运商自动识别器（纯内存领域工具，零数据库/界面依赖）。
 * 依据主流快递单号前缀与数字号段自动标注承运公司，供入库、台账、电子凭证卡与短信模板复用。
 */
public final class CarrierDetector {
    private CarrierDetector() {}

    public static String detect(String rawTracking) {
        if (rawTracking == null || rawTracking.isBlank()) return "其他快递";
        String t = rawTracking.trim().toUpperCase(Locale.ROOT);
        if (t.startsWith("SF")) return "顺丰速运";
        if (t.startsWith("JD")) return "京东物流";
        if (t.startsWith("YT")) return "圆通速递";
        if (t.startsWith("ZTO") || t.startsWith("ZT")) return "中通快递";
        if (t.startsWith("STO") || t.startsWith("ST")) return "申通快递";
        if (t.startsWith("YD")) return "韵达快递";
        if (t.startsWith("JT")) return "极兔速递";
        if (t.startsWith("EMS") || t.startsWith("EA") || t.startsWith("EB") || t.startsWith("EE")) return "邮政EMS";
        if (t.startsWith("DB") || t.startsWith("DPK")) return "德邦快递";
        if (t.startsWith("ZZU") || t.startsWith("DEMO") || t.startsWith("HIST")) return "校内驿站";
        // 纯数字常见号段兜底识别
        if (t.matches("[0-9]{10,16}")) {
            if (t.startsWith("73") || t.startsWith("75") || t.startsWith("78")) return "中通快递";
            if (t.startsWith("77")) return "申通快递";
            if (t.startsWith("31") || t.startsWith("43") || t.startsWith("46")) return "韵达快递";
            if (t.startsWith("10") || t.startsWith("11") || t.startsWith("98")) return "邮政EMS";
        }
        return "其他快递";
    }
}
