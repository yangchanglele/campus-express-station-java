package station;

import java.time.LocalDateTime;
import java.util.Objects;

/**
 * 封顶计费策略装饰器：复用基础计费策略的周期规则，同时将应收总额限制在最高计费天数内，
 * 用于演示策略接口（FeePolicy）通过对象组合在不修改业务服务与界面的前提下完成规则扩展。
 */
public final class CappedDayFee implements FeePolicy {
    private final FeePolicy base;
    private final int maxDays;

    public CappedDayFee(int maxDays) {
        this(new StartedDayFee(), maxDays);
    }

    public CappedDayFee(FeePolicy base, int maxDays) {
        this.base = Objects.requireNonNull(base, "基础计费策略不能为空");
        if (maxDays < 0) throw new IllegalArgumentException("封顶天数不能为负数");
        this.maxDays = maxDays;
    }

    @Override
    public int calculate(LocalDateTime deadline, LocalDateTime now, int dailyCents) {
        int raw = base.calculate(deadline, now, dailyCents);
        if (raw == 0 || maxDays == 0) return 0;
        long cap = (long) maxDays * dailyCents;
        return cap >= Integer.MAX_VALUE ? raw : Math.min(raw, (int) cap);
    }
}
