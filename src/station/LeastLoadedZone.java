package station;

import java.util.*;
import station.Models.Slot;

/** 先按类型和启用状态筛选，再比较各区同类货位的占用率。 */
public final class LeastLoadedZone implements SlotStrategy {
    @Override
    public Optional<Slot> choose(String kindId, List<Slot> slots, Set<String> occupied) {
        Map<String, Long> capacity = new HashMap<>(), used = new HashMap<>();
        List<Slot> free = new ArrayList<>();
        for (Slot slot : slots) {
            if (!slot.active() || !slot.kindId().equals(kindId)) continue;
            capacity.merge(slot.zone(), 1L, Long::sum);
            if (occupied.contains(slot.id())) used.merge(slot.zone(), 1L, Long::sum);
            else free.add(slot);
        }
        // 交叉相乘避免浮点舍入。相同占用率时，货位编号小者优先，重复运行可复现。
        return free.stream().min((left, right) -> {
            String a = left.zone(), b = right.zone();
            int order = Long.compare(used.getOrDefault(a, 0L) * capacity.get(b),
                                     used.getOrDefault(b, 0L) * capacity.get(a));
            return order != 0 ? order : left.id().compareTo(right.id());
        });
    }
}
