package station;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import station.Models.Slot;

/** 分配算法只接收货位快照，不负责写数据库或显示提示框。 */
public interface SlotStrategy {
    Optional<Slot> choose(String kindId, List<Slot> slots, Set<String> occupied);
}
