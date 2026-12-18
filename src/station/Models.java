package station;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;

/** 业务对象用 record 表达不可变数据。窗口只能读取快照，写操作交由业务服务校验。 */
final class Models {
    private Models() {}

    public record User(String id, String name, String role, String phone, boolean active) {
        public boolean isAdmin() { return "ADMIN".equals(role); }
        public boolean isStaff() { return "STAFF".equals(role); }
        public boolean isStudent() { return "STUDENT".equals(role); }

        public String roleLabel() {
            return switch (role) {
                case "ADMIN" -> "管理员";
                case "STAFF" -> "站员";
                case "STUDENT" -> "学生";
                default -> role;
            };
        }
    }

    public record Kind(String id, String name, int freeHours, int dailyCents, boolean active) {}

    public record Slot(String id, String zone, String kindId, boolean active) {}

    public record Parcel(long id, String tracking, String studentId, String kindId, String slotId,
                         String code, LocalDateTime arrived, int freeHours, int dailyCents,
                         String delegateId, LocalDateTime picked, String pickerId, int paidCents) {
        private static final FeePolicy DEFAULT_POLICY = new StartedDayFee();

        public boolean waiting() { return picked == null; }

        public boolean delegated() { return waiting() && delegateId != null; }

        public LocalDateTime deadline() { return arrived.plusHours(freeHours); }

        public boolean overdue(LocalDateTime now) {
            return waiting() && now.isAfter(deadline());
        }

        public boolean dueSoon(LocalDateTime now) {
            return waiting() && !overdue(now) && !deadline().isAfter(now.plusHours(2));
        }

        public String statusLabel(LocalDateTime now) {
            return !waiting() ? "已出库" : overdue(now) ? "已超时" : dueSoon(now) ? "即将超时" : "待取件";
        }

        public boolean canPickup(String userId) {
            return waiting() && userId != null && (userId.equalsIgnoreCase(studentId)
                    || (delegateId != null && userId.equalsIgnoreCase(delegateId)));
        }

        /** 按默认策略试算保管费；业务服务与界面统一走带策略重载以保持多态一致。 */
        public int fee(LocalDateTime now) {
            return fee(now, DEFAULT_POLICY);
        }

        /** 在库时按传入策略和入库当日费率快照试算；出库后固定返回实收金额。 */
        public int fee(LocalDateTime now, FeePolicy policy) {
            Objects.requireNonNull(policy, "计费策略不能为空");
            return waiting() ? policy.calculate(deadline(), now, dailyCents) : paidCents;
        }
    }

    public record Notice(long id, String studentId, String body, LocalDateTime created) {}

    public record Event(long id, String actorId, String action, String detail, LocalDateTime created) {}

    /** 拷贝集合，防止外部列表修改影响已显示的查询结果和统计图。 */
    public record Snapshot(List<User> users, List<Kind> kinds, List<Slot> slots, List<Parcel> parcels,
                           List<Notice> notices, List<Event> events, LocalDateTime now) {
        public Snapshot {
            users = List.copyOf(users);
            kinds = List.copyOf(kinds);
            slots = List.copyOf(slots);
            parcels = List.copyOf(parcels);
            notices = List.copyOf(notices);
            events = List.copyOf(events);
        }
    }
}
