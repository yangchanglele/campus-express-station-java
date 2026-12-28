package station;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.Map;
import station.Models.*;

/**
 * 集中管理 JDBC ResultSet 到不可变领域 record 的行映射逻辑（从 StationService 拆分以降低单体复杂度）。
 */
final class StationMappers {
    static final int BASE_CREDIT_SCORE = 100;
    static final int MAX_CREDIT_SCORE = 200;

    private StationMappers() {}

    static LocalDateTime time(ResultSet r, String col) throws SQLException {
        Timestamp t = r.getTimestamp(col);
        return t == null ? null : t.toLocalDateTime();
    }

    static User readUser(ResultSet r) throws SQLException {
        long wallet = 0L;
        try { wallet = r.getLong("wallet_cents"); } catch (SQLException ignored) {}
        return new User(r.getString("id"), r.getString("name"), r.getString("role"),
                r.getString("phone"), r.getString("email"), r.getBoolean("active"), wallet);
    }

    static Slot readSlot(ResultSet r) throws SQLException {
        return new Slot(r.getString("id"), r.getString("zone"), r.getString("kind_id"), r.getBoolean("active"));
    }

    static Kind readKind(ResultSet r) throws SQLException {
        return new Kind(r.getString("id"), r.getString("name"), r.getInt("free_hours"),
                r.getInt("daily_cents"), r.getBoolean("active"));
    }

    static Parcel readParcel(ResultSet r) throws SQLException {
        String disposal = "NONE";
        String payChannel = "CASH";
        int waivedCents = 0;
        String waiveReason = "";
        try { disposal = r.getString("disposal"); } catch (SQLException ignored) {}
        try { payChannel = r.getString("pay_channel"); } catch (SQLException ignored) {}
        try { waivedCents = r.getInt("waived_cents"); } catch (SQLException ignored) {}
        try { waiveReason = r.getString("waive_reason"); } catch (SQLException ignored) {}
        return new Parcel(r.getLong("id"), r.getString("tracking"), r.getString("student_id"),
                r.getString("kind_id"), r.getString("slot_id"), r.getString("code"), time(r, "arrived"),
                r.getInt("free_hours"), r.getInt("daily_cents"), r.getString("delegate_id"), time(r, "picked"),
                r.getString("picker_id"), r.getInt("paid_cents"), disposal, payChannel, waivedCents, waiveReason);
    }

    static Notice readNotice(ResultSet r) throws SQLException {
        return new Notice(r.getLong("id"), r.getString("student_id"), r.getString("body"), time(r, "created"));
    }

    static EmailReminder readEmailReminder(ResultSet r) throws SQLException {
        return new EmailReminder(r.getLong("id"), r.getLong("parcel_id"), r.getString("tracking"),
                r.getString("student_id"), r.getString("recipient_email"),
                r.getString("stage"), r.getString("status"),
                r.getString("detail"), time(r, "sent_at"));
    }

    static CreditRecord readCreditRecord(ResultSet r) throws SQLException {
        return new CreditRecord(
                r.getLong("id"), r.getString("student_id"), r.getInt("delta"), r.getInt("score_after"),
                r.getString("reason"), r.getString("ref_tracking"), time(r, "created_at"));
    }

    static PoolOrder readPoolOrderFor(ResultSet r, User viewer, Map<String, int[]> creditStats) throws SQLException {
        long id = r.getLong("id");
        long parcelId = r.getLong("parcel_id");
        String tracking = r.getString("tracking");
        String ownerId = r.getString("owner_id");
        String ownerName = r.getString("owner_name");
        String kindId = r.getString("kind_id");
        String kindName = r.getString("kind_name");
        String zoneHint = r.getString("zone_hint");
        String dormArea = r.getString("dorm_area");
        String deliveryMode = r.getString("delivery_mode");
        String targetLocation = r.getString("target_location");
        String ownerNote = r.getString("owner_note");
        String rewardNote = r.getString("reward_note");
        boolean sharePhone = r.getBoolean("share_phone");
        String status = r.getString("status");
        String claimedBy = trim(r.getString("claimed_by"));
        int[] ownerSt = creditStats.get(ownerId);
        int ownerScore = Math.max(0, Math.min(MAX_CREDIT_SCORE, BASE_CREDIT_SCORE + (ownerSt == null ? 0 : ownerSt[0])));

        boolean isStudent = viewer != null && viewer.isStudent();
        boolean mine = viewer != null && viewer.id().equals(ownerId);
        boolean isClaimer = viewer != null && !claimedBy.isEmpty() && viewer.id().equals(claimedBy);
        boolean masked = isStudent && !mine && !isClaimer;

        return new PoolOrder(
                id,
                masked ? 0L : parcelId,
                masked ? "" : tracking,
                masked ? "" : ownerId,
                masked ? "校内同学（匿名）" : ownerName,
                ownerScore,
                kindId, kindName, zoneHint, dormArea, deliveryMode,
                masked ? "" : targetLocation,
                ownerNote, rewardNote, sharePhone, status,
                masked ? "" : claimedBy,
                time(r, "created_at"), time(r, "claimed_at"), time(r, "closed_at"),
                mine);
    }

    static WalletRecord readWalletRecord(ResultSet r) throws SQLException {
        return new WalletRecord(
                r.getLong("id"), r.getString("student_id"), r.getInt("delta_cents"), r.getLong("balance_after"),
                r.getString("biz_type"), r.getString("channel"), r.getString("ref_no"),
                r.getString("actor_id"), r.getString("note"), time(r, "created_at"));
    }

    static PaymentOrder readPaymentOrder(ResultSet r) throws SQLException {
        long refVal = r.getLong("biz_ref_id");
        Long bizRefId = r.wasNull() ? null : refVal;
        int amountCents = r.getInt("amount_cents");
        int payableCents = r.getInt("payable_cents");
        if (payableCents <= 0) payableCents = amountCents;
        return new PaymentOrder(
                r.getLong("id"), r.getString("out_trade_no"), r.getString("student_id"),
                r.getString("biz_type"), bizRefId, amountCents, payableCents,
                r.getString("channel"), r.getString("status"), r.getString("qr_code"),
                r.getString("gateway_trade_no"), r.getString("subject"), r.getString("note"),
                r.getString("created_by"), r.getString("confirmed_by"),
                time(r, "created_at"), time(r, "paid_at"), time(r, "expires_at"));
    }

    static OutboundOrder readOutboundOrder(ResultSet r) throws SQLException {
        return new OutboundOrder(
                r.getLong("id"), r.getString("order_no"), r.getString("tracking_no"), r.getString("student_id"),
                r.getString("recipient_name"), r.getString("recipient_phone"),
                r.getString("dest_province"), r.getString("dest_address"),
                r.getString("item_category"), r.getString("carrier"), r.getBoolean("insured"),
                r.getInt("est_weight_g"), r.getInt("actual_weight_g"), r.getBoolean("inspected"),
                r.getInt("fee_cents"), r.getString("pay_channel"), r.getString("status"),
                r.getString("student_note"), r.getString("staff_id"), r.getString("courier_note"),
                time(r, "created_at"), time(r, "weighed_at"), time(r, "paid_at"),
                time(r, "shipped_at"), time(r, "cancelled_at"));
    }

    static ParcelCase readParcelCase(ResultSet r) throws SQLException {
        return new ParcelCase(
                r.getLong("id"), r.getLong("parcel_id"), r.getString("tracking"), r.getString("student_id"),
                r.getString("case_type"), r.getString("status"), r.getString("opened_by"), r.getString("reason"),
                r.getBoolean("has_photo"), r.getString("proof_mime"), r.getString("proof_sha256"), r.getInt("proof_size"),
                time(r, "opened_at"), r.getString("handled_by"), r.getString("handle_note"), time(r, "handled_at"));
    }

    static SmsRecord readSmsRecord(ResultSet r) throws SQLException {
        long pidRaw = r.getLong("parcel_id");
        Long pid = r.wasNull() ? null : pidRaw;
        return new SmsRecord(
                r.getLong("id"), pid, r.getString("tracking"), r.getString("student_id"),
                r.getString("phone"), r.getString("scene"), r.getString("channel"),
                r.getString("status"), r.getString("pickup_code"), r.getString("content"),
                r.getString("provider_msg_id"), r.getString("detail"), r.getString("actor_id"),
                time(r, "sent_at"));
    }

    static Delegation readDelegationFor(ResultSet r, User viewer) throws SQLException {
        String ownerId = r.getString("owner_id");
        String delegateId = r.getString("delegate_id");
        String status = r.getString("status");
        boolean sharePhone = r.getBoolean("share_phone");
        String rawOwnerPhone = trim(r.getString("owner_phone"));
        String rawDelegatePhone = trim(r.getString("delegate_phone"));
        String rawTargetLoc = trim(r.getString("target_location"));
        String rawOwnerNote = trim(r.getString("owner_note"));
        String rawFeeNote = trim(r.getString("fee_note"));
        String rawHandover = trim(r.getString("handover_code"));
        int proofSize = r.getInt("proof_size");

        boolean active = switch (status) {
            case "PENDING_ACCEPT", "ACCEPTED", "PICKED", "DELIVERED", "DISPUTED" -> true;
            default -> false;
        };

        String visibleOwnerPhone = rawOwnerPhone;
        String visibleDelegatePhone = rawDelegatePhone;
        String visibleTargetLoc = rawTargetLoc;
        String visibleOwnerNote = rawOwnerNote;
        String visibleFeeNote = rawFeeNote;
        String visibleHandover = rawHandover;

        if (viewer != null && viewer.isStudent()) {
            boolean isOwner = viewer.id().equals(ownerId);
            boolean isDelegate = viewer.id().equals(delegateId);
            if (!isOwner) visibleHandover = "";
            if (!isOwner) {
                visibleOwnerPhone = (isDelegate && active && sharePhone) ? rawOwnerPhone : "";
            }
            if (!isDelegate) {
                visibleDelegatePhone = (isOwner && active && !"PENDING_ACCEPT".equals(status)) ? rawDelegatePhone : "";
            }
            if (isDelegate && ("CANCELLED".equals(status) || "DECLINED".equals(status))) {
                visibleTargetLoc = "";
                visibleOwnerNote = "";
                visibleFeeNote = "";
            }
        }

        return new Delegation(
                r.getLong("id"), r.getLong("parcel_id"), r.getString("tracking"),
                ownerId, delegateId, status, r.getString("delivery_mode"),
                visibleTargetLoc, visibleOwnerNote, visibleFeeNote,
                sharePhone, visibleOwnerPhone, visibleDelegatePhone,
                r.getString("delegate_reply"), visibleHandover,
                r.getString("actual_location"), r.getString("delivery_note"),
                proofSize > 0, r.getString("proof_mime"), r.getString("proof_sha256"), proofSize,
                time(r, "created_at"), time(r, "accepted_at"), time(r, "picked_at"),
                time(r, "delivered_at"), time(r, "confirmed_at"), r.getString("confirm_note"),
                r.getString("dispute_reason"), time(r, "disputed_at"),
                r.getString("resolved_by"), r.getString("resolution_note"), time(r, "resolved_at"));
    }

    private static String trim(String s) {
        return s == null ? "" : s.strip();
    }
}
