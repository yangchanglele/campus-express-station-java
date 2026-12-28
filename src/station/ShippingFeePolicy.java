package station;

/**
 * 出站寄件运费计费策略接口（与入库超期计费 FeePolicy 形成对称的双策略架构）。
 * 纯内存计算，不依赖数据库或界面，可按活动折扣、首重阶梯或快递公司协议自由替换或装饰扩展。
 */
public interface ShippingFeePolicy {
    /** 根据目的省份、实称克重、承运快递与是否保价，返回精确到“分”的应付运费。 */
    int calculate(String destProvince, int weightGrams, String carrier, boolean insured);

    /** 返回面向柜台核价与学生预览的可读计费明细说明。 */
    String describe(String destProvince, int weightGrams, String carrier, boolean insured);
}
