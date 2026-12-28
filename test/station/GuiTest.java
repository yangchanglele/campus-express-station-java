package station;

import javax.swing.*;
import java.awt.*;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;

/**
 * Swing 操作链测试。需要桌面图形环境，但不显示窗口、不接管鼠标键盘。
 * 走真实按钮、表单、SwingWorker 与内存 H2。只替换最外层 JDialog 的展示方式。
 */
public final class GuiTest {
    private static final String TRACKING = "GUI-1024";
    private static final String OWNER = "20250001", PICKER = "20250002";
    private StationFrame frame;
    private String code, result;

    public static void main(String[] args) throws Exception {
        if (GraphicsEnvironment.isHeadless()) throw new IllegalStateException("请在具有图形桌面的环境中运行 GUI 测试");
        new GuiTest().run();
    }

    private void run() throws Exception {
        Db db = new Db("jdbc:h2:mem:gui;MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE", "sa", "");
        Bootstrap.initialize(db, true);
        try {
            edt(() -> {
                StationFrame.installTheme();
                frame = new StationFrame(new StationService(db), "本地演示库 (H2)", this::dialog);
                frame.addNotify();
                frame.validate();
                return null;
            });

            login("管理员", "admin");
            for (String page : List.of("寄件出站", "钱包收银", "代取广场", "账号管理", "货架管理", "类型费率", "通知短信", "操作日志", "超时预警", "数据统计", "包裹台账"))
                click(page);
            click("刷新");
            operation("新件入库上架", "已入库");
            logout();

            login("学生 01", OWNER);
            click("我的通知");
            check(edt(() -> widgets(frame, JTable.class).get(0).getValueAt(0, 2).toString().contains(TRACKING)), "未收到入库通知");
            click("我的包裹");
            selectParcel();
            rowOperation("委托代取", "发起代取委托");
            logout();

            login("学生 02", PICKER);
            click("代取任务");
            String maskedCode = selectParcel();
            check("待接单".equals(maskedCode), "受托学生接单前应隐藏 6 位取件码，实际显示：" + maskedCode);
            rowOperation("接受委托", "已解锁");
            code = selectParcel();
            check(code.matches("[0-9]{6}"), "受托学生确认接单后未取得 6 位取件码");
            logout();

            login("站员", "staff");
            check(edt(() -> widgets(frame, AbstractButton.class).stream().noneMatch(b -> "收银".equals(b.getText()) || "钱包收银".equals(b.getText()))),
                    "站员工作台左侧导航栏应彻底隐藏「收银 / 钱包收银」财务入口");
            selectParcel();
            rowOperation("核验出库", "已出库");
            selectParcel();
            check(edt(() -> {
                JTable t = widgets(frame, JTable.class).get(0);
                return "已出库".equals(t.getValueAt(t.getSelectedRow(), 5)) && frame.data.parcels().stream().anyMatch(
                        p -> p.tracking().equals(TRACKING) && PICKER.equals(p.pickerId()) && !p.waiting());
            }), "出库后表格状态或实际取件人不符");
            logout();

            login("学生 01", OWNER);
            click("我的包裹");
            selectParcel();
            rowOperation("确认收货", "圆满完结");
            check(edt(() -> frame.data.delegations().stream().anyMatch(
                    d -> TRACKING.equals(d.tracking()) && d.isConfirmed())), "收件人确认收货后代取单未进入 CONFIRMED 状态");
            logout();
            System.out.println("PASS Swing + H2: admin intake -> owner delegation -> delegate accept -> staff checkout -> owner confirm receipt");
        } finally {
            edt(() -> { if (frame != null) frame.dispose(); return null; });
        }
    }

    /** 由 Swing 事件线程接管弹窗，在同一份表单填写并点击实际按钮。 */
    private void dialog(String title, JOptionPane pane) {
        List<JTextField> fields = widgets(pane, JTextField.class);
        switch (title) {
            case "入库上架" -> {
                fields.get(0).setText(TRACKING);
                fields.get(1).setText(OWNER);
                button(pane, "确认入库").doClick(0);
            }
            case "委托代取" -> {
                fields.get(0).setText(PICKER);
                fields.get(1).setText("菊园 3 号楼 412 门口鞋柜");
                button(pane, "核对姓名").doClick(0);
            }
            case "核对代取人" -> {
                check(widgets(pane, JTextArea.class).stream().anyMatch(t -> t.getText().contains(PICKER)), "代取人学号未确认");
                button(pane, "确认委托").doClick(0);
            }
            case "接受代取委托" -> {
                fields.get(0).setText("已接单，放学帮你带过去");
                button(pane, "确认接单").doClick(0);
            }
            case "核验出库" -> {
                fields.get(0).setText(PICKER);
                fields.get(1).setText(code);
                button(pane, "确认出库").doClick(0);
            }
            case "查验凭证并确认收货" -> {
                fields.get(0).setText("已收到，包裹完好！");
                button(pane, "确认已收到包裹").doClick(0);
            }
            case "操作成功", "操作提示" -> result = title + " " + pane.getMessage();
            default -> throw new AssertionError("未预期弹窗 " + title);
        }
    }

    private static <T> T edt(Callable<T> task) throws Exception {
        FutureTask<T> work = new FutureTask<>(task);
        SwingUtilities.invokeAndWait(work);
        return work.get();
    }

    private static <T> List<T> widgets(Container root, Class<T> type) {
        List<T> matches = new ArrayList<>();
        for (Component child : root.getComponents()) {
            if (type.isInstance(child)) matches.add(type.cast(child));
            if (child instanceof Container c) matches.addAll(widgets(c, type));
        }
        return matches;
    }

    private static JButton button(Container root, String label) {
        return widgets(root, JButton.class).stream()
                .filter(b -> b.isEnabled() && (label.equals(b.getText())
                        || label.equals(b.getAccessibleContext().getAccessibleName())))
                .findFirst().orElseThrow(() -> new AssertionError("无可用按钮 " + label));
    }

    private void waitIdle(String label) throws Exception {
        for (int i = 0; i < 500; i++) {
            if (edt(() -> !frame.getGlassPane().isVisible())) return;
            Thread.sleep(30);
        }
        throw new AssertionError("等待后台任务超时 " + label);
    }

    private void click(String label) throws Exception {
        edt(() -> { button(frame.getContentPane(), label).doClick(0); return null; });
        waitIdle(label);
    }

    private void operation(String label, String expected) throws Exception {
        edt(() -> { result = null; return null; });
        click(label);
        String output = edt(() -> result);
        check(output != null && output.startsWith("操作成功") && output.contains(expected), label + " 失败 " + output);
    }

    private void rowOperation(String label, String expected) throws Exception {
        edt(() -> {
            result = null;
            if (!frame.triggerRowAction(label)) throw new AssertionError("未找到行内操作 " + label);
            return null;
        });
        waitIdle(label);
        String output = edt(() -> result);
        check(output != null && output.startsWith("操作成功") && output.contains(expected), label + " 失败 " + output);
    }

    private void login(String preset, String id) throws Exception {
        click(preset); click("登录");
        check(edt(() -> frame.actor != null && id.equals(frame.actor.id())), "登录失败 " + preset);
    }

    private void logout() throws Exception {
        click("退出登录");
        check(edt(() -> frame.actor == null && frame.data == null), "退出时未清空用户快照");
    }

    private String selectParcel() throws Exception {
        return edt(() -> {
            JTable table = widgets(frame, JTable.class).get(0);
            for (int i = 0; i < table.getRowCount(); i++) if (TRACKING.equals(table.getValueAt(i, 0))) {
                table.setRowSelectionInterval(i, i);
                return table.getValueAt(i, 1).toString();
            }
            throw new AssertionError("表格未找到测试单号");
        });
    }

    private static void check(boolean ok, String reason) {
        if (!ok) throw new AssertionError(reason);
    }
}
