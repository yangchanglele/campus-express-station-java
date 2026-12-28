# 系统架构与面向对象设计

本文档梳理系统的分层边界、双端共享核心机制、领域与策略建模、数据库不变量以及并发控制流程。

---

## 1. 分层职责与双端共享核心

系统按“表现层 → 应用服务层 → 领域策略层 → 数据持久层”组织单向依赖：

- `StationService`、`Bootstrap`、领域模型与策略类不导入任何 `javax.swing.*` 类型；
- Swing 客户端（`StationFrame`、`StationDialogs`、`StationTable`、`AnalyticsPanel`）不导入任何 `java.sql.*` 类型；
- Web 端通过 JDK 内置 `HttpServer`（`web-workbench/src/station/WebServer.java`）直接调用同一套 `StationService`，与桌面端共享全部业务校验与事务逻辑。

| 系统整体分层与双引擎架构 | Swing 与 Web 双端共享核心及回调解耦 |
| :---: | :---: |
| ![系统整体架构](images/arch_system.png) | ![双端共享核心](images/arch_dual_client.png) |

---

## 2. 领域模型与设计模式

### 2.1 不可变领域模型（`src/station/Models.java`）

核心领域实体使用 10 个 Java 17 `record` 表示：基础 7 类（`User`、`Kind`、`Slot`、`Parcel`、`Notice`、`Event`、`Snapshot`）及随邮箱提醒与安全代取演进扩展的 `EmailReminder`、`Delegation`、`ProofPhoto`。

- `Snapshot` 在紧凑构造器中对全部集合执行 `List.copyOf()` 冻结，`ProofPhoto` 对原始图片字节执行防御性拷贝，避免表现层意外修改共享数据；
- `Parcel` 通过收件人、代取人与实取人三个学号字段关联 `User`，`Delegation` 独立承载两阶段接单状态、交付约定、4 位当面交接码、SHA-256 照片指纹与站方仲裁记录，按查看角色执行最小化字段脱敏；
- 包裹入库时将当前快件类型的 `freeHours` 与 `dailyCents` 固化为快照字段，后续调价不影响已在库包裹的计费口径。

### 2.2 策略模式与装饰器模式

- **货位分配策略（`SlotStrategy`）**：默认实现 `LeastLoadedZone` 仅筛选匹配快件类型且启用的货位，使用 `long` 型交叉相乘（`occA * capB` 与 `occB * capA`）比较各区负载率，消除浮点误差，同负载率按货位编号字典序取最小。
- **超期计费策略（`FeePolicy`）**：`StartedDayFee` 按免费截止时间起每连续 24 小时向上取整一天，并在乘法前做上界防溢出校验；`CappedDayFee` 作为装饰器包装任意基础 `FeePolicy`，在不改动 `StationService` 调用点的前提下增加封顶天数约束。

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

底层在 `revision=3` 下共包含 9 张业务表（`users`、`kinds`、`slots`、`parcels`、`notices`、`events`、`email_reminders`、`delegations`、`delegation_photos`）与 1 张单行协调锁表（`station_lock`），H2（MySQL 兼容模式）与 MySQL 8.0 共用同一套建表、平滑迁移（`v1 → v2 → v3`）与查询 SQL。

### 3.1 可空唯一列与双向 `CHECK` 约束

为了在释放活跃资源的同时完整留存历史台账，系统在三处核心表复用了“可空唯一列”技法：

- **`parcels(live_slot, live_code)`**：在库状态（`picked IS NULL`）时分别等于 `slot_id` 与当前有效 6 位取件码，由 `UNIQUE` 索引守住“一格一单、在库取件码唯一”；出库后置为 `NULL` 立刻释放货位与取件码空间，同时保留历史归档；
- **`email_reminders(dedupe_key)`**：同包裹同阶段提醒发送成功（`SENT`）时写入 `<parcel_id>:<stage>` 根绝重复骚扰；发送失败（`FAILED`）置为 `NULL`，既留存失败流水又允许下轮自动补发；
- **`delegations(live_parcel_id)`**：活跃代取阶段（`PENDING_ACCEPT / ACCEPTED / PICKED / DELIVERED / DISPUTED`）写入 `parcel_id` 确保同包裹至多存在一条进行中的代取交接单；撤销、退回、自取、确认收货或仲裁结案后置为 `NULL`，完整保留历史委托轨迹。

### 3.2 两阶段安全代取、拍照存证与排他行锁串行化

- **两阶段接单与动态换码**：发起代取后进入 `PENDING_ACCEPT`，受托人确认接单前服务端严格隐藏 6 位取件码（包括移库通知防泄码）并禁止柜台代取核销；撤销、改派或退回委托时，同一写事务内生成全新 6 位取件码并更新 `live_code`，旧码立即失效；
- **“最后一公里”留证与四方隔离**：代取出库后进入 `PICKED` 并签发仅收件人可见的 4 位当面交接码（支持一步验码直签）；放置指定地点强制要求上传现场照片，后端执行 JPG/PNG/WebP 二进制魔数防伪、`≤ 512 KB` 限流与 SHA-256 存证，读图接口严格限定仅管理员、站员、收件人、受托人访问；若收件人提交异常申诉（`DISPUTED`），站方可调阅证据链仲裁结案（`RESOLVED`）；
- **读写分离隔离**：所有修改状态的写事务在 `READ COMMITTED` 下锁定 `station_lock(id=1) FOR UPDATE` 串行化选位、换码、核销与代取状态迁移，提交后立即可见最新状态；快照查询在 `REPEATABLE READ` 下免协调锁并发执行，不阻塞柜台读写。

| 委托代取与动态换码跨角色泳道图 | 并发入库与排他行锁串行化时序图 |
| :---: | :---: |
| ![代取核验泳道图](images/swimlane_delegation.png) | ![并发入库时序图](images/seq_concurrency.png) |

---

## 延伸阅读

- [性能基准与实证分析](benchmarks.md)
- [完整系统设计文档（PDF）](system-design-report.pdf)
- [返回项目首页](../README.md)
