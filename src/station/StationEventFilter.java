package station;

import java.util.List;
import java.util.Set;
import station.Models.Event;

/**
 * 审计操作日志与站员最小权限视图过滤器。
 * 集中维护财务收银、三方网关配置、仲裁调分与管理类审计事件的可见性边界，避免站员经由操作日志旁路窥探财务明细。
 */
final class StationEventFilter {
    private StationEventFilter() {}

    /** 仅限管理员可见的财务收银、三方网关配置、纠纷仲裁与高权限管理审计动作集合。 */
    private static final Set<String> ADMIN_ONLY_ACTIONS = Set.of(
            "柜台余额充值",
            "确认余额充值",
            "发起余额充值",
            "取消支付单",
            "发起寄件扫码付",
            "寄件收款出单",
            "上传个人收款码",
            "清除个人收款码",
            "更新个人收款配置",
            "轮换个人收款密钥",
            "更新支付宝配置",
            "短信网关配置",
            "测试短信",
            "邮箱配置",
            "测试邮件",
            "全站公告",
            "仲裁代取异常",
            "调整代取信用",
            "滞留清架归档",
            "新增站员",
            "修改站员"
    );

    static boolean isVisibleToStaff(Event event) {
        if (event == null) return false;
        String action = event.action();
        if (action == null) return false;
        if (ADMIN_ONLY_ACTIONS.contains(action)) return false;
        String detail = event.detail();
        if (detail != null && (detail.contains("减免 ¥") || detail.contains("原路退回校园余额"))) {
            return false;
        }
        return true;
    }

    static List<Event> filterForStaff(List<Event> rawEvents) {
        if (rawEvents == null || rawEvents.isEmpty()) return List.of();
        return rawEvents.stream().filter(StationEventFilter::isVisibleToStaff).toList();
    }
}
