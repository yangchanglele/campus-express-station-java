# 系统架构与面向对象设计

本文档梳理系统的分层边界、双端共享核心机制、领域与策略建模、数据库不变量以及并发控制流程。

---

## 1. 分层职责与双端共享核心

系统按“表现层 → 应用服务层 → 领域策略层 → 数据持久层”组织单向依赖：

- `StationService`、`Bootstrap`、领域模型、策略类、模块化协作器（`CarrierDetector`、`LoginGuard`、`StationEventFilter`、`StationMappers`）与纯 JDK 连接池（`Db`）不导入任何 `javax.swing.*` 类型；
- Swing 客户端（`StationFrame`、`StationDialogs`、`StationTable`、`AnalyticsPanel`）不导入任何 `java.sql.*` 类型；
- Web 端通过 JDK 内置 `HttpServer`（`web-workbench/src/station/` 拆分 `WebServer.java`、`WebJson.java`、`WebHttp.java`，前端原生拆分 `js/core.js`、`js/charts.js` 与 `app.js`）直接调用同一套 `StationService`，与桌面端共享全部业务校验与事务逻辑。

| 系统整体分层与双引擎架构 | Swing 与 Web 双端共享核心及回调解耦 |
| :---: | :---: |
| ![系统整体架构](images/arch_system.png) | ![双端共享核心](images/arch_dual_client.png) |

---

## 2. 领域模型与设计模式

### 2.1 不可变领域模型（`src/station/Models.java`）

核心领域实体使用 26 个 Java 17 `record` 表示：基础 7 类（`User`、`Kind`、`Slot`、`Parcel`、`Notice`、`Event`、`Snapshot`）、邮箱与代取扩展 3 类（`EmailReminder`、`Delegation`、`ProofPhoto`）、扫码合单与逆向异常件扩展 5 类（`ParcelCase`、`CasePhoto`、`BundleItem`、`PickupBundle`、`BatchCheckoutResult`）、批量入库与公开代取广场信用体系扩展 5 类（`BatchReceiveRequest`、`BatchReceiveResult`、`PoolOrder`、`CreditSummary`、`CreditRecord`），以及在线寄件、校园钱包、支付网关、多通道手机短信、个人收款码资产与超期批量催取回执扩展 6 类（`WalletRecord`、`PaymentOrder`、`OutboundOrder`、`SmsRecord`、`StationQrAsset`、`BatchNotifyReport`）。

- `Snapshot` 在紧凑构造器中对全部集合执行 `List.copyOf()` 冻结，`ProofPhoto` 与 `CasePhoto` 对原始图片字节执行防御性拷贝，避免表现层意外修改共享数据；
- `Parcel` 通过收件人、代取人与实取人三个学号字段关联 `User`，并新增 `disposal` 枚举列区分正常出库（`PICKED`）、拒收退回（`RETURNED`）与滞留清架（`CLEARED`）；`Delegation` 与 `ParcelCase` 分别独立承载代取交接与逆向/异常件处置生命周期；
- 包裹入库时将当前快件类型的 `freeHours` 与 `dailyCents` 固化为快照字段，后续调价不影响已在库包裹的计费口径。

### 2.2 策略模式与装饰器模式

- **货位分配策略（`SlotStrategy`）**：默认实现 `LeastLoadedZone` 仅筛选匹配快件类型且启用的货位，使用 `long` 型交叉相乘（`occA * capB` 与 `occB * capA`）比较各区负载率，消除浮点误差，同负载率按货位编号字典序取最小。
- **超期计费策略（`FeePolicy`）**：`StartedDayFee` 按免费截止时间起每连续 24 小时向上取整一天，并在乘法前做上界防溢出校验；`CappedDayFee` 作为装饰器包装任意基础 `FeePolicy`，在不改动 `StationService` 调用点的前提下增加封顶天数约束。
- **出站寄件运费策略、支付网关与多通道短信网关策略（`ShippingFeePolicy` / `PaymentGateway` / `SmsTransport`）**：`TieredWeightShippingFee` 以全整型“分”精度执行省内/跨省/偏远首续重 + 顺丰/EMS 附加 + 可选保价计算；`AlipaySandboxGateway` 以纯 JDK 17 `SHA256withRSA` + `HttpClient` 实现 `precreate` / `query` / `verifyCallbackSignature`；`MultiChannelSmsGateway` 以纯 JDK 17 `HMAC-SHA1` + `HttpClient` 同时支持阿里云号码认证短信（`dypnsapi.aliyuncs.com` `SendSmsVerifyCode`）、阿里云普通 SMS（`dysmsapi` `SendSms`）与通用 HTTP/Spug 推送助手 Webhook 无缝切换，未配密钥安全记 `SKIPPED` 不阻断主流程，全程零第三方 SDK。

### 2.3 泛型表格与模板方法图表

- `StationTable<T>` 统一承载 7 类台账的模糊检索、列排序、视图行到模型行映射、行内滞留进度条、快捷按钮与 RFC-4180 UTF-8 CSV 导出；
- `AnalyticsPanel.Chart` 通过 `final paintComponent()` 模板方法统一外框、标题、悬停/点击命中与键盘导航，三个统计子图仅覆写 `plot()` 绘制各自图形。

| 领域模型 UML 类图 | 业务层策略与装饰器 UML 类图 |
| :---: | :---: |
| ![领域模型 UML](images/uml_domain.png) | ![策略模式 UML](images/uml_strategy.png) |

| 表现层组件 UML 类图 | 数据库 Crow's Foot 实体关系图 |
| :---: | :---: |
| ![表现层 UML](images/uml_gui.png) | ![数据库 ER 图](images/db_er.png) |

---

## 3. 数据库不变量与并发控制

底层在 `revision=10` 下共包含 18 张业务表（`users`、`kinds`、`slots`、`parcels`、`notices`、`events`、`email_reminders`、`delegations`、`delegation_photos`、`parcel_cases`、`parcel_case_photos`、`delegation_pool`、`credit_ledger`、`wallet_ledger`、`payment_orders`、`outbound_orders`、`sms_logs`、`station_qr_assets`）、9 组跨库高频复合索引与 1 张单行协调锁表（`station_lock`），H2（MySQL 兼容模式，初始化与迁移自动执行 `CHECKPOINT SYNC` 落盘）与 MySQL 8.0 共用同一套建表、平滑迁移（`v1 → v2 → v3 → v4 → v5 → v6 → v7 → v8 → v9 → v10`）与查询 SQL，并由纯 JDK 轻量数据库连接池（`Db.java`，基于 `ArrayBlockingQueue` + 动态代理归还复用与 15 秒空闲探活）复用长连接。

### 3.1 可空唯一列与双向 `CHECK` 约束

为了在释放活跃资源的同时完整留存历史台账，系统在六处核心表复用了“可空唯一列”技法：

- **`parcels(live_slot, live_code)`**：在库状态（`picked IS NULL`）时分别等于 `slot_id` 与当前有效 6 位取件码，由 `UNIQUE` 索引守住“一格一单、在库取件码唯一”；出库、退回或清架后置为 `NULL` 立刻释放货位与取件码空间，同时保留历史归档；
- **`email_reminders(dedupe_key)`**：同包裹同阶段提醒发送成功（`SENT`）时写入 `<parcel_id>:<stage>` 根绝重复骚扰；发送失败（`FAILED`）置为 `NULL`，既留存失败流水又允许下轮自动补发；
- **`delegations(live_parcel_id)`**：活跃代取阶段（`PENDING_ACCEPT / ACCEPTED / PICKED / DELIVERED / DISPUTED`）写入 `parcel_id` 确保同包裹至多存在一条进行中的代取交接单；完结、撤改、退回或自取后置为 `NULL`；
- **`parcel_cases(live_parcel_id)`**：待处理逆向/异常件工单（`status='OPEN'`：`RETURN_REQUEST` 或 `DAMAGE_HOLD`）写入 `parcel_id` 确保单件至多存在一条活跃处置单；退回快递、解除挂起、滞留清架或撤回后置为 `NULL`；
- **`delegation_pool(live_parcel_id)`**：公开代取广场待抢阶段（`status='OPEN'`）写入 `parcel_id` 且约束 `claimed_by IS NULL`，防止同包裹重复挂单；一旦被抢单（`CLAIMED`）、撤回（`CANCELLED`）或因自取/异常下架（`EXPIRED`）即置为 `NULL`。
- **`payment_orders(live_payable_key)`**：个人支付宝/微信收款码充值在 5 分钟有效窗口内写入 `<channel>:<payable_cents>`，确保并发待付单的精确应付金额全局唯一（同金额并发下单自动按分微调防撞单）；一旦自动回调入账、站长一键放行、取消或超时关闭即置为 `NULL` 释放金额槽位。

### 3.2 安全代取、离线二维码合单核销、批量入库与公开代取广场

- **两阶段接单与动态换码**：发起代取后进入 `PENDING_ACCEPT`，受托人确认接单前服务端严格隐藏 6 位取件码（包括移库通知防泄码）、禁止签发取件二维码并禁止柜台代取核销；撤销、改派或退回委托时，同一写事务内生成全新 6 位取件码并更新 `live_code`，旧码与旧二维码立即失效；
- **“最后一公里”留证与四方隔离**：代取出库后进入 `PICKED` 并签发仅收件人可见的 4 位当面交接码（支持一步验码直签）；放置指定地点强制要求上传现场照片，后端执行 JPG/PNG/WebP 二进制魔数防伪、`≤ 512 KB` 限流与 SHA-256 存证，读图接口严格限定仅管理员、站员、收件人、受托人访问；若收件人提交异常申诉（`DISPUTED`），站员可调阅原图辅助核查，最终由管理员仲裁结案（`RESOLVED`）并按责扣减代取人信用分；
- **离线二维码与单事务多件合单核销**：`QrCode.java` 以纯 Java 实现 ISO/IEC 18004（GF(256) Reed-Solomon 纠错 + 8 掩模评分）离线生成黑白矢量二维码（`ZZUEXP|V1|<tracking>|<code>`）；柜台 `lookupPickupBundle` 扫码后聚合取件人名下全部本人件与已接单代取件并标出未接单/破损挂起阻断项，`checkoutBatch` 在单笔 `station_lock` 写事务内统一核算总金额，任一包裹冲突或跨计费边界时整批原子回滚；
- **逆向退件、破损拍照挂起与滞留清架**：学生可在线申请或撤回拒收退件，站员核验退回快递员后标记 `disposal='RETURNED'` 并释位免责；站员登记破损件须拍照存证（魔数校验 + SHA-256 + 4 方 RBAC）并阻断直接/合单出库，支持学生看图转拒收或站方解挂；管理员专属支持清架超期满 72 小时的长期滞留件（`disposal='CLEARED'`）；
- **早高峰批量入库与离线二维码货架贴纸**：`receiveBatch` 在单次 `station_lock` 写事务内支持最多 50 件多类型包裹原子导入，预检全部运单唯一性、学号有效性及货位余量并动态刷新内存占用集合驱动 `LeastLoadedZone` 均衡分流，任一行不合法整批零残留回滚；`QrCode.buildShelfLabelSheetHtml` 离线输出纯黑白 `@media print` A4/热敏贴纸，Swing 端同步支持 `PrinterJob` 原生打印；
- **校内公开代取广场与代取信用体系**：`delegation_pool` 在 `OPEN` 阶段对非发单学生严格隐去 `parcelId`、运单号、发单学号/姓名与精确门牌，仅展示宿舍片区、货区、快件类型与酬谢；`claimPoolOrder` 在 `station_lock` 行锁内校验抢单人信用分 `≥ 60` 并以条件更新防并发超卖（10 线程实测严格 1 人胜出），胜出即无缝创建 `ACCEPTED` 代取单并向胜出者解锁 6 位取件码与详细门牌；`credit_ledger` 记录不可篡改信用流水（基准 100 分，按时签收 +3、已接单反悔 -2、仲裁按责扣分、管理员受控调分）；
- **学生在线寄件、校园余额钱包与纯 JDK 支付宝官方沙箱直连（`v6`）**：`outbound_orders` 建立 `CREATED → WEIGHED → PAID → SHIPPED / CANCELLED` 单向状态机，强制开箱违禁品验视后按 `ShippingFeePolicy` 核价，收款即签发 `ZZUS...` 出站单号与离线 100×150mm 热敏二维码面单（`ZZUOUT|V1|...`），未揽收取消自动原路退回校园余额；`users.wallet_cents` 与 `wallet_ledger` / `payment_orders` 支撑全整型分精度钱包充值、超期费余额扣款与管理员超期费减免（严格拦截站员越权）；`AlipaySandboxGateway` 在数据库写锁外调用官方沙箱 `precreate`/`query`，`handleAlipayNotify` 通过 RSA2 验签与 `WHERE status='PENDING'` 实现回调重放严格幂等，未配置密钥时自动降级为柜台核验二维码；
- **纯 JDK 多通道真实手机短信网关（`v7`）**：`sms_logs` 持久化全站手机短信审计回执（`SENT`/`FAILED`/`SKIPPED`）；单件与批量入库提交后在写锁外自动触发取件码短信，收件人无手机号、未配置密钥或网关超时严格故障隔离不回滚入库；`MultiChannelSmsGateway` 纯 JDK 实现阿里云 `HMAC-SHA1` 签名直连与 Spug/HTTP JSON Webhook 推送；演示库统一默认手机号 `13810266176` 与学生邮箱 `yangchangle@stu.zzu.edu.cn`，学生端按 `student_id` 严格隔离短信发送记录，凭据仅存于环境变量或本机私有文件，严禁落库；
- **站员（`STAFF`）最小权限与财务内控隔离（`v8 · RBAC`）**：围绕“业务履约与财务收银职责分离”原则收紧服务端与双端边界——`StationService.load()` 对站员严格裁剪全站 `payment_orders` 与 `wallet_ledger`，Swing/Web 侧栏彻底隐藏「收银」页与待审收银 KPI；将柜台余额充值（`counterTopUp`）、待支付单手动核验（`confirmPaymentOrder`）、支付单查询/取消/催审、全站三方网关配置读取（邮箱/短信/支付宝/个人收款码）、自定义自由短信、覆盖陌生手机号、全站群发公告（`ALL`）、代取纠纷最终仲裁与已支付寄件单取消退款全部收归管理员（及下单学生本人）；站员保留完整一线履约闭环（入出库核销、移库换位、寄件开箱验视称重与未付拒收、快递揽收、破损挂起/退件确认、一对一定向站内通知及向预留手机号按模板重发短信），全链路经 `StationTest` `#272–#281` 与 `GuiTest` 回归锁死；
- **安全内控收口、柜台高频提效、性能基建与模块化重构（`v9`）**：
  - **安全内控收口**：`StationService.load()` 对站员返回的 `users` 快照统一清零 `wallet_cents`、经 `StationEventFilter` 过滤全部财务/配置/仲裁/广播类审计日志；Web 端彻底消灭 `/api/pay/personal/qr?token=...` URL 令牌，统一改为 `X-Station-Token` 请求头配合 `fetch` → Blob URL 渲染；`WebHttp` 全局下发严格 `Content-Security-Policy` 与 `Referrer-Policy: no-referrer`；新增线程安全 `LoginGuard` 实现单账号 5 分钟内连续 5 次错密自动锁定 5 分钟（登录成功自动清零）；
  - **柜台高频提效**：新增 `CarrierDetector` 从运单号前缀自动识别顺丰/京东/圆通/中通/申通/韵达/极兔/EMS/德邦/校内驿站；`Ctrl+K`（`lookupPickupBundle`）新增 4 位手机尾号直查聚合（撞尾号时给出脱敏候选姓名引导，零误领）；超期预警页（`OVERDUE`）在 Swing 与 Web 同步支持多选勾选批量发短信（`sendParcelSmsBatch`）与批量发邮件（`sendOverdueEmailBatch`）；
  - **性能与多端同步基建**：`Db.java` 升级为纯 JDK `ArrayBlockingQueue` + 动态代理连接池（`MAX_IDLE=16`，支持 `PoolStats` 监控）；`Bootstrap.migrateV8ToV9()` 无损新建 9 组高频复合索引（跨 H2 与 MySQL 8.0 自动幂等建索引），并对 6 张日志/流水表加 `LIMIT 1000` 上限；`StationService` 内置 30 秒后台守护清道夫 `sweepExpiredPersonalOrders()` 主动释放超时个人收款单金额槽位；`WebHttp` 支持纯 JDK `GZIPOutputStream` 透明压缩；新增 `GET /api/version`（与单调递增 `dataVersion`），Web 前端每 15 秒轻量比对实现多终端自动刷新；
  - **模块化拆分**：后端拆出 `StationMappers`、`CarrierDetector`、`LoginGuard`、`StationEventFilter` 与 `WebJson`/`WebHttp`，Web 前端零构建拆出 `js/core.js`（`StationCore`）与 `js/charts.js`（`StationCharts`）；
- **跨终端改密版本号同步、生产级韧性与移动端深度打磨（`v10`）**：
  - **跨终端即时吊销（`users.pw_version`）**：`Bootstrap.migrateV9ToV10()` 无损新增 `users.pw_version INT NOT NULL DEFAULT 1`；用户自主改密、邮箱验证码找回密码、管理员重置口令或停用账号时均自增版本号，服务层 `as()` 鉴权实时核对数据库版本号，即便在双终端 / 双 JVM 共享数据库（如 Swing + Web 共用 MySQL）场景下，其他终端旧会话也在毫秒内失效且停用后再启用无法复活旧会话；
  - **生产韧性与 HTTP 契约闭环**：`/api/reset-demo` 重建演示库前自动暂存并回填站长上传的支付宝/微信个人收款码资产；`autoEmailOnOrder` 改由独立守护线程 `asyncNotifyExecutor` 异步投递（下单响应 `< 1 ms`，不阻塞前端生成二维码）；`POST /api/pay/personal/callback` 增加单 IP 滑动窗口防爆破频控（超 30 次/分返回 RFC-6585 HTTP `429`），权限拒绝统一规范为 HTTP `403`；新增纯 JDK `WebServerTest`（14 项端到端 HTTP 集成断言，连同 `StationTest` 303 项总计 **317 项自动化断言**）与 Swing 超期页「批量发邮件」及 `Ctrl+N` 快捷入库；
  - **iPhone / 移动端无截断体验**：针对 `≤ 640px` 手机视口取消表格右侧操作列吸顶截断，优化全宽收银台弹窗、二维码缩放、大触控区按钮与底部安全区留白；
- **读写分离隔离**：所有修改状态的写事务在 `READ COMMITTED` 下锁定 `station_lock(id=1) FOR UPDATE` 串行化选位、换码、单件/合单核销及逆向状态迁移，提交后立即可见最新状态；快照查询在 `REPEATABLE READ` 下免协调锁并发执行，不阻塞柜台读写。

| 委托代取与动态换码跨角色泳道图 | 并发入库与排他行锁串行化时序图 |
| :---: | :---: |
| ![代取核验泳道图](images/swimlane_delegation.png) | ![并发入库时序图](images/seq_concurrency.png) |

---

## 延伸阅读

- [性能基准与实证分析](benchmarks.md)
- [完整系统设计文档（PDF）](system-design-report.pdf)
- [返回项目首页](../README.md)
