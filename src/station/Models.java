package station;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;

/** 业务对象用 record 表达不可变数据。窗口只能读取快照，写操作交由业务服务校验。 */
final class Models {
    private Models() {}

    public record User(String id, String name, String role, String phone, String email, boolean active, long walletCents) {
        public User {
            phone = phone == null ? "" : phone;
            email = email == null ? "" : email;
            if (walletCents < 0) walletCents = 0L;
        }

        /** 兼容六参数构造（未传入余额时默认为 0 分）。 */
        public User(String id, String name, String role, String phone, String email, boolean active) {
            this(id, name, role, phone, email, active, 0L);
        }

        /** 兼容旧版五参数构造（未登记邮箱时默认为空字符串）。 */
        public User(String id, String name, String role, String phone, boolean active) {
            this(id, name, role, phone, "", active, 0L);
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
                         String disposal, String payChannel, int waivedCents, String waiveReason) {
        private static final FeePolicy DEFAULT_POLICY = new StartedDayFee();

        public Parcel {
            disposal = (disposal == null || disposal.isBlank())
                    ? (picked == null ? "NONE" : "PICKED")
                    : disposal;
            payChannel = (payChannel == null || payChannel.isBlank()) ? "CASH" : payChannel;
            waivedCents = Math.max(0, waivedCents);
            waiveReason = waiveReason == null ? "" : waiveReason;
        }

        /** 兼容十四参数构造（不含收款渠道与管理员减免字段）。 */
        public Parcel(long id, String tracking, String studentId, String kindId, String slotId,
                      String code, LocalDateTime arrived, int freeHours, int dailyCents,
                      String delegateId, LocalDateTime picked, String pickerId, int paidCents,
                      String disposal) {
            this(id, tracking, studentId, kindId, slotId, code, arrived, freeHours, dailyCents,
                    delegateId, picked, pickerId, paidCents, disposal, "CASH", 0, "");
        }

        /** 兼容旧版十三参数构造（在库默认 NONE，已出库默认 PICKED）。 */
        public Parcel(long id, String tracking, String studentId, String kindId, String slotId,
                      String code, LocalDateTime arrived, int freeHours, int dailyCents,
                      String delegateId, LocalDateTime picked, String pickerId, int paidCents) {
            this(id, tracking, studentId, kindId, slotId, code, arrived, freeHours, dailyCents,
                    delegateId, picked, pickerId, paidCents, picked == null ? "NONE" : "PICKED", "CASH", 0, "");
        }

        public boolean waiting() { return picked == null; }

        public String carrierName() { return CarrierDetector.detect(tracking); }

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

    /** 批量入库上架单条输入行（支持粘贴/CSV 批量导入与扫码连扫）。 */
    public record BatchReceiveRequest(String tracking, String studentId, String kindId) {
        public BatchReceiveRequest {
            tracking = tracking == null ? "" : tracking;
            studentId = studentId == null ? "" : studentId;
            kindId = kindId == null ? "" : kindId;
        }
    }

    /** 单事务批量入库上架结果（附带全部新入库包裹，供双端直接打印离线二维码货架贴纸）。 */
    public record BatchReceiveResult(List<Parcel> parcels, int count) {
        public BatchReceiveResult {
            parcels = parcels == null ? List.of() : List.copyOf(parcels);
        }
    }

    /**
     * 校内公开代取广场挂单（隐私最小化：公开待抢阶段对非发单学生严格隐藏学号、姓名、运单号、手机号与精确门牌，仅公开片区与酬劳）。
     */
    public record PoolOrder(
            long id, long parcelId, String tracking,
            String ownerId, String ownerName, int ownerCreditScore,
            String kindId, String kindName, String zoneHint, String dormArea,
            String deliveryMode, String targetLocation, String ownerNote, String rewardNote,
            boolean sharePhone, String status, String claimedBy,
            LocalDateTime createdAt, LocalDateTime claimedAt, LocalDateTime closedAt,
            boolean mine) {
        public PoolOrder {
            tracking = tracking == null ? "" : tracking;
            ownerId = ownerId == null ? "" : ownerId;
            ownerName = ownerName == null ? "" : ownerName;
            kindId = kindId == null ? "" : kindId;
            kindName = kindName == null ? "" : kindName;
            zoneHint = zoneHint == null ? "" : zoneHint;
            dormArea = dormArea == null ? "" : dormArea;
            deliveryMode = (deliveryMode == null || deliveryMode.isBlank()) ? "DROP_OFF" : deliveryMode;
            targetLocation = targetLocation == null ? "" : targetLocation;
            ownerNote = ownerNote == null ? "" : ownerNote;
            rewardNote = rewardNote == null ? "" : rewardNote;
            status = status == null ? "" : status;
            claimedBy = claimedBy == null ? "" : claimedBy;
        }

        public boolean isOpen() { return "OPEN".equals(status); }
        public boolean isClaimed() { return "CLAIMED".equals(status); }

        public String statusLabel() {
            return switch (status) {
                case "OPEN" -> "待抢单";
                case "CLAIMED" -> "已被抢单接取";
                case "CANCELLED" -> "发单人已撤单";
                case "EXPIRED" -> "包裹已取/已结束";
                default -> status;
            };
        }

        public String deliveryModeLabel() {
            return "FACE_TO_FACE".equals(deliveryMode)
                    ? "当面交接（交接码）"
                    : "放至指定地点（拍照留证）";
        }
    }

    /** 学生代取信用画像汇总（初始 100 分，按时完单 +3、接单反悔 -2、仲裁定责扣分；低于 60 分限制公开抢单）。 */
    public record CreditSummary(String studentId, String studentName, int score,
                                int completedCount, int cancelledCount, int penaltyCount,
                                String tier, boolean canClaimPool) {
        public CreditSummary {
            studentId = studentId == null ? "" : studentId;
            studentName = studentName == null ? "" : studentName;
            tier = tier == null ? "" : tier;
        }
    }

    /** 学生代取信用分变动审计流水。 */
    public record CreditRecord(long id, String studentId, int delta, int scoreAfter,
                               String reason, String refTracking, LocalDateTime createdAt) {
        public CreditRecord {
            studentId = studentId == null ? "" : studentId;
            reason = reason == null ? "" : reason;
            refTracking = refTracking == null ? "" : refTracking;
        }
    }

    /** 校园余额钱包不可篡改资金流水记录（充值 / 取件扣费 / 寄件扣费 / 退单退款 / 管理员调整）。 */
    public record WalletRecord(long id, String studentId, int deltaCents, long balanceAfter,
                               String bizType, String channel, String refNo, String actorId,
                               String note, LocalDateTime createdAt) {
        public WalletRecord {
            studentId = studentId == null ? "" : studentId;
            bizType = bizType == null ? "" : bizType;
            channel = channel == null ? "" : channel;
            refNo = refNo == null ? "" : refNo;
            actorId = actorId == null ? "" : actorId;
            note = note == null ? "" : note;
        }

        public String bizTypeLabel() {
            return switch (bizType) {
                case "RECHARGE" -> "余额充值";
                case "PICKUP_FEE" -> "取件超期费";
                case "SHIPPING_FEE" -> "寄件运费";
                case "REFUND" -> "取消寄件退款";
                case "ADMIN_ADJUST" -> "管理员调账";
                default -> bizType;
            };
        }

        public String channelLabel() { return Models.channelLabel(channel); }
    }

    /** 统一收款与充值支付单（支持个人收款码唯一金额微调自动核验、支付宝官方沙箱与柜台审核）。 */
    public record PaymentOrder(long id, String outTradeNo, String studentId, String bizType, Long bizRefId,
                               int amountCents, int payableCents, String channel, String status, String qrCode,
                               String gatewayTradeNo, String subject, String note, String createdBy,
                               String confirmedBy, LocalDateTime createdAt, LocalDateTime paidAt,
                               LocalDateTime expiresAt) {
        public PaymentOrder {
            outTradeNo = outTradeNo == null ? "" : outTradeNo;
            studentId = studentId == null ? "" : studentId;
            bizType = bizType == null ? "" : bizType;
            payableCents = payableCents > 0 ? payableCents : amountCents;
            channel = channel == null ? "" : channel;
            status = status == null ? "" : status;
            qrCode = qrCode == null ? "" : qrCode;
            gatewayTradeNo = gatewayTradeNo == null ? "" : gatewayTradeNo;
            subject = subject == null ? "" : subject;
            note = note == null ? "" : note;
            createdBy = createdBy == null ? "" : createdBy;
            confirmedBy = confirmedBy == null ? "" : confirmedBy;
        }

        public boolean isPending() { return "PENDING".equals(status); }
        public boolean isPaid() { return "PAID".equals(status); }
        public boolean isPersonalQr() { return "ALIPAY_COUNTER".equals(channel) || "WECHAT_COUNTER".equals(channel); }
        public boolean isAmountAdjusted() { return payableCents > 0 && payableCents != amountCents; }
        public boolean isExpired(LocalDateTime at) { return expiresAt != null && at != null && !at.isBefore(expiresAt); }

        public String bizTypeLabel() {
            return switch (bizType) {
                case "RECHARGE" -> "余额充值";
                case "SHIPPING" -> "寄件运费";
                case "PICKUP" -> "超期保管费";
                default -> bizType;
            };
        }

        public String statusLabel() {
            return switch (status) {
                case "PENDING" -> "待支付/待确认";
                case "PAID" -> "已支付入账";
                case "CANCELLED" -> "已取消";
                case "REFUNDED" -> "已原路退款";
                default -> status;
            };
        }

        public String channelLabel() { return Models.channelLabel(channel); }
    }

    /** 站长上传的个人收款码二进制图片资产（支付宝 / 微信收款码，魔数防伪 + SHA-256 校验）。 */
    public record StationQrAsset(String channel, String mime, int sizeBytes, String sha256,
                                 byte[] data, String updatedBy, LocalDateTime updatedAt) {
        public StationQrAsset {
            channel = channel == null ? "" : channel;
            mime = mime == null ? "image/png" : mime;
            sha256 = sha256 == null ? "" : sha256;
            data = data == null ? new byte[0] : data.clone();
            updatedBy = updatedBy == null ? "" : updatedBy;
        }

        public byte[] dataCopy() { return data.clone(); }
        public String channelLabel() { return Models.channelLabel(channel); }
    }

    /** 学生在线寄件 / 出站物流订单（预约下单 → 柜台开箱验视称重核价 → 余额/沙箱/柜台收款出单号 → 快递员揽收）。 */
    public record OutboundOrder(
            long id, String orderNo, String trackingNo, String studentId,
            String recipientName, String recipientPhone, String destProvince, String destAddress,
            String itemCategory, String carrier, boolean insured,
            int estWeightGrams, int actualWeightGrams, boolean inspected,
            int feeCents, String payChannel, String status,
            String studentNote, String staffId, String courierNote,
            LocalDateTime createdAt, LocalDateTime weighedAt, LocalDateTime paidAt,
            LocalDateTime shippedAt, LocalDateTime cancelledAt) {
        public OutboundOrder {
            orderNo = orderNo == null ? "" : orderNo;
            trackingNo = trackingNo == null ? "" : trackingNo;
            studentId = studentId == null ? "" : studentId;
            recipientName = recipientName == null ? "" : recipientName;
            recipientPhone = recipientPhone == null ? "" : recipientPhone;
            destProvince = destProvince == null ? "" : destProvince;
            destAddress = destAddress == null ? "" : destAddress;
            itemCategory = itemCategory == null ? "" : itemCategory;
            carrier = carrier == null ? "" : carrier;
            payChannel = payChannel == null ? "" : payChannel;
            status = status == null ? "" : status;
            studentNote = studentNote == null ? "" : studentNote;
            staffId = staffId == null ? "" : staffId;
            courierNote = courierNote == null ? "" : courierNote;
        }

        public boolean isCreated() { return "CREATED".equals(status); }
        public boolean isWeighed() { return "WEIGHED".equals(status); }
        public boolean isPaid() { return "PAID".equals(status); }
        public boolean isShipped() { return "SHIPPED".equals(status); }
        public boolean isCancelled() { return "CANCELLED".equals(status); }

        public String statusLabel() {
            return switch (status) {
                case "CREATED" -> "待验视称重";
                case "WEIGHED" -> "已核价·待支付";
                case "PAID" -> "已支付·待揽收";
                case "SHIPPED" -> "快递员已揽收";
                case "CANCELLED" -> "已取消";
                default -> status;
            };
        }

        public String payChannelLabel() {
            return payChannel.isEmpty() ? "—" : Models.channelLabel(payChannel);
        }
    }

    public static String channelLabel(String channel) {
        if (channel == null || channel.isBlank()) return "—";
        return switch (channel) {
            case "WALLET" -> "校园余额";
            case "ALIPAY_SANDBOX" -> "支付宝沙箱扫码";
            case "WECHAT_COUNTER" -> "微信扫码收款";
            case "ALIPAY_COUNTER" -> "支付宝扫码收款";
            case "CAMPUS_CARD" -> "校园一卡通";
            case "CASH" -> "现金";
            case "WAIVED" -> "管理员免单";
            default -> channel;
        };
    }

    /** 收件人手机短信发送与仿真手机收件箱记录（支持阿里云 SMS、HTTP/Spug 网关与离线仿真收件箱三通道审计）。 */
    public record SmsRecord(
            long id, Long parcelId, String tracking, String studentId, String phone,
            String scene, String channel, String status, String pickupCode,
            String content, String providerMsgId, String detail, String actorId, LocalDateTime sentAt) {
        public SmsRecord {
            tracking = tracking == null ? "" : tracking;
            studentId = studentId == null ? "" : studentId;
            phone = phone == null ? "" : phone;
            scene = scene == null ? "MANUAL" : scene;
            channel = channel == null ? SmsConfig.PROVIDER_SIMULATED : channel;
            status = status == null ? "SIMULATED" : status;
            pickupCode = pickupCode == null ? "" : pickupCode;
            content = content == null ? "" : content;
            providerMsgId = providerMsgId == null ? "" : providerMsgId;
            detail = detail == null ? "" : detail;
            actorId = actorId == null ? "" : actorId;
        }

        public String sceneLabel() {
            return switch (scene) {
                case "ARRIVAL" -> "入库取件码";
                case "OVERDUE" -> "到期/超期催取";
                case "DELEGATION" -> "代取交接提醒";
                case "OUTBOUND" -> "出站寄件通知";
                case "TEST" -> "通道联调测试";
                default -> "站方通知短信";
            };
        }

        public String channelLabel() {
            return switch (channel) {
                case SmsConfig.PROVIDER_ALIYUN -> "阿里云 SMS";
                case SmsConfig.PROVIDER_HTTP_WEBHOOK -> "HTTP / Spug 网关";
                default -> "仿真手机收件箱";
            };
        }

        public String statusLabel() {
            return switch (status) {
                case "SENT" -> "已真发送达";
                case "SIMULATED" -> "仿真收件箱";
                case "FAILED" -> "发送失败";
                case "SKIPPED" -> "无手机号跳过";
                default -> status;
            };
        }

        public String maskedPhone() {
            if (phone.length() == 11) {
                return phone.substring(0, 3) + "****" + phone.substring(7);
            }
            return phone.isEmpty() ? "未登记手机号" : phone;
        }
    }

    /** 预警页批量催取（短信/邮件）汇总回报。 */
    public record BatchNotifyReport(
            int total,
            int sent,
            int simulated,
            int skipped,
            int failed,
            String summary) {}

    /** 拷贝集合，防止外部列表修改影响已显示的查询结果和统计图。 */
    public record Snapshot(List<User> users, List<Kind> kinds, List<Slot> slots, List<Parcel> parcels,
                           List<Notice> notices, List<Event> events, List<EmailReminder> reminders,
                           List<Delegation> delegations, List<ParcelCase> cases,
                           List<PoolOrder> poolOrders, List<CreditSummary> credits, List<CreditRecord> creditLogs,
                           List<OutboundOrder> outbounds, List<PaymentOrder> payments, List<WalletRecord> walletLogs,
                           List<SmsRecord> smsLogs, LocalDateTime now) {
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
            poolOrders = poolOrders == null ? List.of() : List.copyOf(poolOrders);
            credits = credits == null ? List.of() : List.copyOf(credits);
            creditLogs = creditLogs == null ? List.of() : List.copyOf(creditLogs);
            outbounds = outbounds == null ? List.of() : List.copyOf(outbounds);
            payments = payments == null ? List.of() : List.copyOf(payments);
            walletLogs = walletLogs == null ? List.of() : List.copyOf(walletLogs);
            smsLogs = smsLogs == null ? List.of() : List.copyOf(smsLogs);
        }

        /** 兼容十六参数构造（不含手机短信审计日志）。 */
        public Snapshot(List<User> users, List<Kind> kinds, List<Slot> slots, List<Parcel> parcels,
                        List<Notice> notices, List<Event> events, List<EmailReminder> reminders,
                        List<Delegation> delegations, List<ParcelCase> cases,
                        List<PoolOrder> poolOrders, List<CreditSummary> credits, List<CreditRecord> creditLogs,
                        List<OutboundOrder> outbounds, List<PaymentOrder> payments, List<WalletRecord> walletLogs,
                        LocalDateTime now) {
            this(users, kinds, slots, parcels, notices, events, reminders, delegations, cases,
                    poolOrders, credits, creditLogs, outbounds, payments, walletLogs, List.of(), now);
        }

        /** 兼容十三参数构造（不含寄件出站与校园余额支付流水）。 */
        public Snapshot(List<User> users, List<Kind> kinds, List<Slot> slots, List<Parcel> parcels,
                        List<Notice> notices, List<Event> events, List<EmailReminder> reminders,
                        List<Delegation> delegations, List<ParcelCase> cases,
                        List<PoolOrder> poolOrders, List<CreditSummary> credits, List<CreditRecord> creditLogs,
                        LocalDateTime now) {
            this(users, kinds, slots, parcels, notices, events, reminders, delegations, cases,
                    poolOrders, credits, creditLogs, List.of(), List.of(), List.of(), List.of(), now);
        }

        /** 兼容旧版十参数构造（不含公开代取广场与信用分）。 */
        public Snapshot(List<User> users, List<Kind> kinds, List<Slot> slots, List<Parcel> parcels,
                        List<Notice> notices, List<Event> events, List<EmailReminder> reminders,
                        List<Delegation> delegations, List<ParcelCase> cases, LocalDateTime now) {
            this(users, kinds, slots, parcels, notices, events, reminders, delegations, cases,
                    List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), now);
        }

        /** 兼容旧版九参数构造（不含逆向/异常件工单列表）。 */
        public Snapshot(List<User> users, List<Kind> kinds, List<Slot> slots, List<Parcel> parcels,
                        List<Notice> notices, List<Event> events, List<EmailReminder> reminders,
                        List<Delegation> delegations, LocalDateTime now) {
            this(users, kinds, slots, parcels, notices, events, reminders, delegations, List.of(),
                    List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), now);
        }

        /** 兼容旧版八参数构造（不含代取交接明细列表）。 */
        public Snapshot(List<User> users, List<Kind> kinds, List<Slot> slots, List<Parcel> parcels,
                        List<Notice> notices, List<Event> events, List<EmailReminder> reminders,
                        LocalDateTime now) {
            this(users, kinds, slots, parcels, notices, events, reminders, List.of(), List.of(),
                    List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), now);
        }

        /** 兼容旧版七参数构造。 */
        public Snapshot(List<User> users, List<Kind> kinds, List<Slot> slots, List<Parcel> parcels,
                        List<Notice> notices, List<Event> events, LocalDateTime now) {
            this(users, kinds, slots, parcels, notices, events, List.of(), List.of(), List.of(),
                    List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), now);
        }
    }
}
