package station;

import java.math.BigDecimal;
import java.util.List;
import java.util.Locale;

/**
 * 默认阶梯首重/续重出站运费策略（全整型“分”精度计算，消除浮点舍入误差）：
 * - 省内（河南）：首重 1 kg 8 元，续重每 1 kg（不足按 1 kg 进位）2 元；
 * - 跨省常规：首重 1 kg 12 元，续重每 1 kg 4 元；
 * - 偏远地区（新疆/西藏/青海/内蒙古/宁夏/海南）：首重 1 kg 18 元，续重每 1 kg 6 元；
 * - 承运附加：顺丰速运 +6 元、邮政 EMS +2 元，通达系 0 元；可选保价 +2 元。
 */
public final class TieredWeightShippingFee implements ShippingFeePolicy {
    private static final List<String> REMOTE_PREFIXES = List.of("新疆", "西藏", "青海", "内蒙古", "宁夏", "海南");

    @Override
    public int calculate(String destProvince, int weightGrams, String carrier, boolean insured) {
        if (weightGrams <= 0 || weightGrams > 50_000) {
            throw new IllegalArgumentException("寄件重量须在 1g 至 50000g（50 kg）之间");
        }
        String prov = destProvince == null ? "" : destProvince.strip();
        if (prov.isEmpty()) throw new IllegalArgumentException("请填写目的省份");

        int[] rates = zoneRates(prov);
        int firstCents = rates[0];
        int extraPerKg = rates[1];
        int totalKg = (weightGrams + 999) / 1000;
        int extraKg = Math.max(0, totalKg - 1);
        int base = Math.addExact(firstCents, Math.multiplyExact(extraKg, extraPerKg));
        int carrierAdd = carrierSurcharge(carrier);
        int insureAdd = insured ? 200 : 0;
        return Math.addExact(Math.addExact(base, carrierAdd), insureAdd);
    }

    @Override
    public String describe(String destProvince, int weightGrams, String carrier, boolean insured) {
        int total = calculate(destProvince, weightGrams, carrier, insured);
        String prov = destProvince.strip();
        String zone = isLocal(prov) ? "省内件" : isRemote(prov) ? "偏远地区" : "跨省常规";
        int totalKg = (weightGrams + 999) / 1000;
        int carrierAdd = carrierSurcharge(carrier);
        StringBuilder sb = new StringBuilder();
        sb.append(zone).append(" · 计费重 ").append(totalKg).append(" kg");
        if (carrierAdd > 0) sb.append(" · 承运附加 ¥").append(yuan(carrierAdd));
        if (insured) sb.append(" · 保价 ¥2.00");
        sb.append(" → 合计 ¥").append(yuan(total));
        return sb.toString();
    }

    private static int[] zoneRates(String prov) {
        if (isLocal(prov)) return new int[]{800, 200};
        if (isRemote(prov)) return new int[]{1800, 600};
        return new int[]{1200, 400};
    }

    private static boolean isLocal(String prov) {
        return prov.startsWith("河南");
    }

    private static boolean isRemote(String prov) {
        for (String p : REMOTE_PREFIXES) {
            if (prov.startsWith(p)) return true;
        }
        return false;
    }

    private static int carrierSurcharge(String carrier) {
        String c = carrier == null ? "" : carrier.strip().toUpperCase(Locale.ROOT);
        if (c.contains("顺丰") || "SF".equals(c)) return 600;
        if (c.contains("EMS") || c.contains("邮政")) return 200;
        return 0;
    }

    private static String yuan(int cents) {
        return BigDecimal.valueOf(cents, 2).toPlainString();
    }
}
