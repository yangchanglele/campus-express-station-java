# 从一张运单读懂系统

[首页](../README.md) · [架构总图](flows/architecture.pdf) · [图纸目录](flows/README.md) · [表结构](flows/storage.pdf) · [运行配置](operations.md)

## 两个入口

| 环节 | Swing | Web |
| --- | --- | --- |
| 引导 | [Main](../src/station/Main.java) 选择本地或云库并启动窗口 | [WebServer](../web-workbench/src/station/WebServer.java#L123-L163) 选择静态目录、监听地址和数据源 |
| 身份 | [StationLogin](../src/station/StationLogin.java) 提交账号，主窗体持有当前会话 | [WebHttp](../web-workbench/src/station/WebHttp.java) 与 [路由](../web-workbench/src/station/WebServer.java) 处理 HTTP 请求 |
| 业务 | [StationDialogs](../src/station/StationDialogs.java) 校验后交给后台任务 | [app.js](../web-workbench/web/app.js) 提交请求，服务将结果交由 [WebJson](../web-workbench/src/station/WebJson.java) 序列化 |
| 回显 | [StationTable](../src/station/StationTable.java) 在本地检索、排序和导出 | 取回快照，建立前端索引，重绘当前角色的页面 |

[![双端调用关系](images/arch_dual_client.png)](flows/clients.pdf)

[Models](../src/station/Models.java) 定义 26 种记录，其中 `Snapshot` 包含 16 个列表和一次取样时间。`List.copyOf` 限制列表的结构变更，不能据此推断所有元素都经过深拷贝。界面可以维护自己的筛选、排序与选中状态。

[![客户端与服务的依赖方向](images/arch_system.png)](images/arch_system.png)

## 入库与选位

[单件入库](../src/station/StationService.java#L994-L1025) 读取同类货位与在库占用。`LeastLoadedZone` 第一轮统计各区容量和已占数，第二轮寻找空位。比较 A 区的 6/12 和 B 区的 5/12 时，用交叉相乘比较 72 和 60，B 区优先。换成不同容量时仍可直接用整数比较。

[![领域对象、包裹与费率关系](images/uml_domain.png)](images/uml_domain.png)

同一事务写入到站时刻、免费时长与日费率。管理员调价只影响后续入库。出库前按锁内取件时刻复算原价，扣除允许的减免，再与柜台已确认金额比较。跨过计费边界时，金额变化会要求重新确认。

[![选位、计费与封顶装饰器](images/uml_strategy.png)](images/uml_strategy.png)

[选位策略](../src/station/LeastLoadedZone.java) · [起算日计费](../src/station/StartedDayFee.java) · [封顶装饰器](../src/station/CappedDayFee.java) · [寄件运费](../src/station/TieredWeightShippingFee.java)

## 代取为何有两次确认

第一次是受托人接受委托。邀请仅说明包裹、货位和约定，未接单的受托人不能凭邀请出库。第一次委托沿用原取件码，改派、撤回或退回都会使旧码失效。第二次是出库后的交接确认。当面交接使用四位交接码，放至指定地点时由受托人拍照、收件人查看后确认。

[![代取参与者和柜台之间的顺序](images/swimlane_delegation.png)](flows/delegation.pdf)

[柜台核销](../src/station/StationService.java#L1212-L1299) 在锁内再次检查人员、委托状态、金额和异常件标志。读图时要区分 `PICKED` 与 `CONFIRMED`。前者说明物品已离开货架，后者说明交接结束。签收前有争议时保留凭证并转入申诉。文件头筛查只能排除明显错误的类型，不能证明照片中的时间和地点。

## 并发与持久化

写操作使用读已提交，并在读取业务状态前取得 `station_lock` 第 1 行的排他锁。两个客户端同时争最后一个空位，先提交的请求占用该位置，后一个在锁内重读时会发现没有空位。先行事务回滚则允许后一个继续。这个保证依赖写操作都遵循同一协议，不承诺按先来后到分配锁。

[![两个终端争抢同一业务资源的时序](images/seq_concurrency.png)](images/seq_concurrency.png)

| 约束 | 活动时 | 结束时 |
| --- | --- | --- |
| `parcels.live_slot` 与 `live_code` | 分别保证在库货位和取件码唯一 | 出库或处置时清空占位，保留历史字段 |
| `delegations.live_parcel_id` | 同一包裹只保留一个活动委托 | 结束、撤销或裁决时释放 |
| `payment_orders.live_payable_key` | 个人收款码在同一渠道下区分应付金额 | 结算、取消或过期清理时释放 |

[![数据库实体关系与在库字段](images/db_er.png)](images/db_er.png)

[Bootstrap](../src/station/Bootstrap.java) 的结构版本为 10，包含 19 张表。额外的 9 个查询索引中有 8 个复合索引，`idx_events_created` 为单列。`Db` 复用空闲连接，连接归还前需恢复可复用状态。超过 15 秒的空闲连接借出时探活，超过 5 分钟的空闲连接丢弃。

## 界面响应与权限

[![Swing 表格、表单和统计图组件](images/uml_gui.png)](images/uml_gui.png)

桌面工作区收窄时切换导航入口，不重建表格。表单在本地检查输入，写入时由服务重读数据库。口令版本保存在数据库，其他终端的旧会话在下一次受保护的请求中被重新核对。隐藏某个按钮只改变界面，能否操作取决于服务端的角色及资源归属检查。

若提交成功而刷新失败，先按 F5。若提交时连接中断，先按运单号或订单号检查台账，再决定是否重试。通知投递与付款确认的失败处理见[运行说明](operations.md)。
