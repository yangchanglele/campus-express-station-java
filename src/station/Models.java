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
                         String delegateId, LocalDateTime picked, String pickerId, int paidCents,
                         String disposal) {
        private static final FeePolicy DEFAULT_POLICY = new StartedDayFee();

        public Parcel {
            disposal = (disposal == null || disposal.isBlank())
                    ? (picked == null ? "NONE" : "PICKED")
                    : disposal;
        }

        /** 兼容旧版十三参数构造（在库默认 NONE，已出库默认 PICKED）。 */
        public Parcel(long id, String tracking, String studentId, String kindId, String slotId,
                      String code, LocalDateTime arrived, int freeHours, int dailyCents,
                      String delegateId, LocalDateTime picked, String pickerId, int paidCents) {
            this(id, tracking, studentId, kindId, slotId, code, arrived, freeHours, dailyCents,
                    delegateId, picked, pickerId, paidCents, picked == null ? "NONE" : "PICKED");
        }

        public boolean waiting() { return picked == null; }

        public boolean delegated() { return waiting() && delegateId != null; }

        public boolean isReturned() { return "RETURNED".equals(disposal); }

        public boolean isCleared() { return "CLEARED".equals(disposal); }

        public boolean isNormallyPicked() { return !waiting() && !isReturned() && !isCleared(); }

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
            if (isReturned()) return "已拒收退回";
            if (isCleared()) return "已滞留清架";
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

    /** 代取委托与“最后一公里”交接留证单（支持两阶段接单确认、放置地点约定、现场拍照存证、交接码签收与异常仲裁）。 */
    public record Delegation(
            long id, long parcelId, String tracking,
            String ownerId, String delegateId,
            String status, String deliveryMode,
            String targetLocation, String ownerNote, String feeNote,
            boolean sharePhone, String ownerPhone, String delegatePhone,
            String delegateReply, String handoverCode,
            String actualLocation, String deliveryNote,
            boolean hasPhoto, String proofMime, String proofSha256, int proofSize,
            LocalDateTime createdAt, LocalDateTime acceptedAt, LocalDateTime pickedAt,
            LocalDateTime deliveredAt, LocalDateTime confirmedAt, String confirmNote,
            String disputeReason, LocalDateTime disputedAt,
            String resolvedBy, String resolutionNote, LocalDateTime resolvedAt) {
        public Delegation {
            tracking = tracking == null ? "" : tracking;
            deliveryMode = (deliveryMode == null || deliveryMode.isBlank()) ? "DROP_OFF" : deliveryMode;
            targetLocation = targetLocation == null ? "" : targetLocation;
            ownerNote = ownerNote == null ? "" : ownerNote;
            feeNote = feeNote == null ? "" : feeNote;
            ownerPhone = ownerPhone == null ? "" : ownerPhone;
            delegatePhone = delegatePhone == null ? "" : delegatePhone;
            delegateReply = delegateReply == null ? "" : delegateReply;
            handoverCode = handoverCode == null ? "" : handoverCode;
            actualLocation = actualLocation == null ? "" : actualLocation;
            deliveryNote = deliveryNote == null ? "" : deliveryNote;
            proofMime = proofMime == null ? "" : proofMime;
            proofSha256 = proofSha256 == null ? "" : proofSha256;
            confirmNote = confirmNote == null ? "" : confirmNote;
            disputeReason = disputeReason == null ? "" : disputeReason;
            resolutionNote = resolutionNote == null ? "" : resolutionNote;
        }

        public boolean isActive() {
            return switch (status) {
                case "PENDING_ACCEPT", "ACCEPTED", "PICKED", "DELIVERED", "DISPUTED" -> true;
                default -> false;
            };
        }

        public boolean isPendingAccept() { return "PENDING_ACCEPT".equals(status); }
        public boolean isAccepted() { return "ACCEPTED".equals(status); }
        public boolean isPicked() { return "PICKED".equals(status); }
        public boolean isDelivered() { return "DELIVERED".equals(status); }
        public boolean isConfirmed() { return "CONFIRMED".equals(status); }
        public boolean isDisputed() { return "DISPUTED".equals(status); }
        public boolean isResolved() { return "RESOLVED".equals(status); }

        public boolean needsOwnerAction() { return isDelivered(); }
        public boolean needsDelegateAction() { return isPendingAccept() || isPicked(); }

        public String statusLabel() {
            return switch (status) {
                case "PENDING_ACCEPT" -> "待受托人接单";
                case "ACCEPTED" -> "已接单·待取件";
                case "PICKED" -> "已代取·待转交";
                case "DELIVERED" -> "已送达·待确认";
                case "CONFIRMED" -> "收件人已签收";
                case "DISPUTED" -> "交接异常申诉中";
                case "RESOLVED" -> "站方已仲裁结案";
                case "DECLINED" -> "受托人已退回";
                case "CANCELLED" -> "收件人已撤销";
                case "SELF_PICKED" -> "收件人已自取";
                default -> status;
            };
        }

        public String deliveryModeLabel() {
            return "FACE_TO_FACE".equals(deliveryMode)
                    ? "当面交接（交接码/确认）"
                    : "放至指定地点（拍照留证）";
        }
    }

    /** 代取送达现场照片二进制存证（按需加载，不随列表快照批量传输）。 */
    public record ProofPhoto(long delegationId, String mimeType, byte[] bytes,
                             String sha256, int sizeBytes, String uploadedBy, LocalDateTime uploadedAt) {
        public ProofPhoto {
            bytes = bytes == null ? new byte[0] : java.util.Arrays.copyOf(bytes, bytes.length);
            mimeType = mimeType == null ? "image/jpeg" : mimeType;
            sha256 = sha256 == null ? "" : sha256;
            uploadedBy = uploadedBy == null ? "" : uploadedBy;
        }

        @Override
        public byte[] bytes() {
            return java.util.Arrays.copyOf(bytes, bytes.length);
        }
    }

    /** 逆向与异常件工单（学生拒收退件 / 破损件拍照挂起 / 长期滞留清架归档）。 */
    public record ParcelCase(
            long id, long parcelId, String tracking, String studentId,
            String caseType, String status, String openedBy, String reason,
            boolean hasPhoto, String proofMime, String proofSha256, int proofSize,
            LocalDateTime openedAt, String handledBy, String handleNote, LocalDateTime handledAt) {
        public ParcelCase {
            tracking = tracking == null ? "" : tracking;
            studentId = studentId == null ? "" : studentId;
            caseType = caseType == null ? "" : caseType;
            status = status == null ? "" : status;
            openedBy = openedBy == null ? "" : openedBy;
            reason = reason == null ? "" : reason;
            proofMime = proofMime == null ? "" : proofMime;
            proofSha256 = proofSha256 == null ? "" : proofSha256;
            handleNote = handleNote == null ? "" : handleNote;
        }

        public boolean isOpen() { return "OPEN".equals(status); }
        public boolean isReturnRequest() { return "RETURN_REQUEST".equals(caseType); }
        public boolean isDamageHold() { return "DAMAGE_HOLD".equals(caseType); }
        public boolean isStaleClear() { return "STALE_CLEAR".equals(caseType); }

        public String caseTypeLabel() {
            return switch (caseType) {
                case "RETURN_REQUEST" -> "学生拒收退件";
                case "DAMAGE_HOLD" -> "破损/异常挂起";
                case "STALE_CLEAR" -> "长期滞留清架";
                default -> caseType;
            };
        }

        public String statusLabel() {
            return switch (status) {
                case "OPEN" -> isDamageHold() ? "异常挂起·禁直接出库" : "待站方核验退回";
                case "APPROVED_RETURNED" -> "已核验退回快递员";
                case "RESOLVED_RELEASED" -> "已验货解除挂起";
                case "CLEARED" -> "已滞留清架归档";
                case "CANCELLED" -> "学生已撤回申请";
                default -> status;
            };
        }
    }

    /** 破损/异常件现场照片存证（与代取照片同级安全隔离，按需加载）。 */
    public record CasePhoto(long caseId, String mimeType, byte[] bytes,
                            String sha256, int sizeBytes, String uploadedBy, LocalDateTime uploadedAt) {
        public CasePhoto {
            bytes = bytes == null ? new byte[0] : java.util.Arrays.copyOf(bytes, bytes.length);
            mimeType = mimeType == null ? "image/jpeg" : mimeType;
            sha256 = sha256 == null ? "" : sha256;
            uploadedBy = uploadedBy == null ? "" : uploadedBy;
        }

        @Override
        public byte[] bytes() {
            return java.util.Arrays.copyOf(bytes, bytes.length);
        }
    }

    /** 柜台扫码/合单反查候选条目（附单件预估费用与阻断原因）。 */
    public record BundleItem(Parcel parcel, boolean delegated, String ownerName, String kindName,
                             int feeCents, boolean pickable, String blockReason) {
        public BundleItem {
            ownerName = ownerName == null ? "" : ownerName;
            kindName = kindName == null ? "" : kindName;
            blockReason = blockReason == null ? "" : blockReason;
        }
    }

    /** 柜台扫码/学号反查后的同人多件打包核销清单（本人件 + 已接单代取件 + 暂不可领阻断件）。 */
    public record PickupBundle(User picker, Long triggerParcelId, String matchSource,
                               List<BundleItem> items, int pickableCount, int totalPickableCents,
                               LocalDateTime asOf) {
        public PickupBundle {
            items = items == null ? List.of() : List.copyOf(items);
            matchSource = matchSource == null ? "" : matchSource;
        }
    }

    /** 单事务合单批量核销结果摘要。 */
    public record BatchCheckoutResult(String pickerId, List<String> trackings,
                                      int selfCount, int delegateCount, int totalCents) {
        public BatchCheckoutResult {
            trackings = trackings == null ? List.of() : List.copyOf(trackings);
        }
    }

    /** 拷贝集合，防止外部列表修改影响已显示的查询结果和统计图。 */
    public record Snapshot(List<User> users, List<Kind> kinds, List<Slot> slots, List<Parcel> parcels,
                           List<Notice> notices, List<Event> events, List<EmailReminder> reminders,
                           List<Delegation> delegations, List<ParcelCase> cases, LocalDateTime now) {
        public Snapshot {
            users = List.copyOf(users);
            kinds = List.copyOf(kinds);
            slots = List.copyOf(slots);
            parcels = List.copyOf(parcels);
            notices = List.copyOf(notices);
            events = List.copyOf(events);
            reminders = reminders == null ? List.of() : List.copyOf(reminders);
            delegations = delegations == null ? List.of() : List.copyOf(delegations);
            cases = cases == null ? List.of() : List.copyOf(cases);
        }

        /** 兼容旧版九参数构造（不含逆向/异常件工单列表）。 */
        public Snapshot(List<User> users, List<Kind> kinds, List<Slot> slots, List<Parcel> parcels,
                        List<Notice> notices, List<Event> events, List<EmailReminder> reminders,
                        List<Delegation> delegations, LocalDateTime now) {
            this(users, kinds, slots, parcels, notices, events, reminders, delegations, List.of(), now);
        }

        /** 兼容旧版八参数构造（不含代取交接明细列表）。 */
        public Snapshot(List<User> users, List<Kind> kinds, List<Slot> slots, List<Parcel> parcels,
                        List<Notice> notices, List<Event> events, List<EmailReminder> reminders,
                        LocalDateTime now) {
            this(users, kinds, slots, parcels, notices, events, reminders, List.of(), List.of(), now);
        }

        /** 兼容旧版七参数构造。 */
        public Snapshot(List<User> users, List<Kind> kinds, List<Slot> slots, List<Parcel> parcels,
                        List<Notice> notices, List<Event> events, LocalDateTime now) {
            this(users, kinds, slots, parcels, notices, events, List.of(), List.of(), List.of(), now);
        }
    }
}
