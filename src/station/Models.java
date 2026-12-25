package station;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;

/** 业务对象用 record 表达不可变数据。窗口只能读取快照，写操作交由业务服务校验。 */
final class Models {
    private Models() {}

    public record User(String id, String name, String role, String phone, String email, boolean active) {
        public User {
            phone = phone == null ? "" : phone;
            email = email == null ? "" : email;
        }

        /** 兼容旧版五参数构造（未登记邮箱时默认为空字符串）。 */
        public User(String id, String name, String role, String phone, boolean active) {
            this(id, name, role, phone, "", active);
        }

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

        public boolean dueWithin(LocalDateTime now, int leadHours) {
            int window = Math.max(1, leadHours);
            return waiting() && !overdue(now) && !deadline().isAfter(now.plusHours(window));
        }

        public boolean dueSoon(LocalDateTime now) {
            return dueWithin(now, 2);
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

    /** QQ 邮箱到期提醒投递审计记录（与可空唯一去重键 dedupe_key 配合防止重复骚扰）。 */
    public record EmailReminder(long id, long parcelId, String tracking, String studentId,
                                String recipientEmail, String stage, String status,
                                String detail, LocalDateTime sentAt) {
        public String stageLabel() {
            return switch (stage) {
                case "DUE_SOON" -> "即将超时";
                case "OVERDUE" -> "已超时催取";
                case "MANUAL" -> "人工催取";
                default -> stage;
            };
        }

        public String statusLabel() {
            return switch (status) {
                case "SENT" -> "已送达";
                case "FAILED" -> "发送失败";
                case "SKIPPED" -> "已跳过";
                default -> status;
            };
        }
    }

    /** 拷贝集合，防止外部列表修改影响已显示的查询结果和统计图。 */
    public record Snapshot(List<User> users, List<Kind> kinds, List<Slot> slots, List<Parcel> parcels,
                           List<Notice> notices, List<Event> events, List<EmailReminder> reminders,
                           LocalDateTime now) {
        public Snapshot {
            users = List.copyOf(users);
            kinds = List.copyOf(kinds);
            slots = List.copyOf(slots);
            parcels = List.copyOf(parcels);
            notices = List.copyOf(notices);
            events = List.copyOf(events);
            reminders = reminders == null ? List.of() : List.copyOf(reminders);
        }

        /** 兼容旧版七参数构造。 */
        public Snapshot(List<User> users, List<Kind> kinds, List<Slot> slots, List<Parcel> parcels,
                        List<Notice> notices, List<Event> events, LocalDateTime now) {
            this(users, kinds, slots, parcels, notices, events, List.of(), now);
        }
    }
}
