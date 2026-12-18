package station;

import java.time.LocalDateTime;

/** 计费策略统一用整数分。免费截止点由包裹入库时保存的标准决定。 */
public interface FeePolicy {
    int calculate(LocalDateTime deadline, LocalDateTime now, int dailyCents);
}
