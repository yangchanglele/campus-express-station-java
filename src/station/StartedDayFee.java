package station;

import java.time.Duration;
import java.time.LocalDateTime;

/** 以连续 24 小时为一个计费周期，超过免费时限的零头按一天计算。 */
public final class StartedDayFee implements FeePolicy {
    private static final int SECONDS_PER_DAY = 24 * 60 * 60;

    @Override
    public int calculate(LocalDateTime deadline, LocalDateTime now, int dailyCents) {
        if (dailyCents < 0) throw new IllegalArgumentException("每日保管费不能为负数");
        if (!now.isAfter(deadline) || dailyCents == 0) return 0;
        Duration late = Duration.between(deadline, now);
        long days = late.getSeconds() / SECONDS_PER_DAY;
        if (late.getSeconds() % SECONDS_PER_DAY != 0 || late.getNano() > 0) days++;
        if (days > Integer.MAX_VALUE / dailyCents)
            throw new IllegalArgumentException("应收金额超出计费范围，请核对入库时间与收费标准");
        return (int) (days * dailyCents);
    }
}
