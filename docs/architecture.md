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

核心领域实体使用 7 个 Java 17 `record` 表示：`User`、`Kind`、`Slot`、`Parcel`、`Notice`、`Event` 与跨层快照 `Snapshot`。

- `Snapshot` 在紧凑构造器中对列表执行 `List.copyOf()` 冻结，避免表现层意外修改共享数据；
- `Parcel` 通过收件人、代取人与实取人三个学号字段关联 `User`，避免用继承拆分用户子类；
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

底层共包含 6 张业务表（`users`、`kinds`、`slots`、`parcels`、`notices`、`events`）与 1 张单行协调锁表（`station_lock`），H2（MySQL 兼容模式）与 MySQL 8.0 共用同一套建表与查询 SQL。

### 3.1 可空唯一列与双向 `CHECK` 约束

为了在包裹出库释放货位的同时完整留存历史台账，`parcels` 表在 `slot_id` 之外维护了可空唯一列 `live_slot` 与 `live_code`：

- 在库状态（`picked_at IS NULL`）时，`live_slot` 等于 `slot_id`、`live_code` 等于当前有效 6 位取件码，由 `UNIQUE` 索引守住“一格一单、在库取件码唯一”；
- 出库后将 `live_slot` 与 `live_code` 置为 `NULL`（SQL 唯一索引允许多个 `NULL`），立刻释放货位与取件码空间，同时 `slot_id` 保留历史归档。

### 3.2 委托换码与排他行锁串行化

- **代取换码**：收件人撤销或改派代取人时，同一写事务内生成全新 6 位取件码并更新 `live_code`，旧码立即失效，即使原代取人或收件人持旧码核销也会被拒绝；
- **读写分离隔离**：所有修改状态的写事务在 `READ COMMITTED` 下锁定 `station_lock(id=1) FOR UPDATE` 串行化选位、换码与核销，提交后立即可见最新状态；快照查询在 `REPEATABLE READ` 下免协调锁并发执行，不阻塞柜台读写。

| 委托代取与动态换码跨角色泳道图 | 并发入库与排他行锁串行化时序图 |
| :---: | :---: |
| ![代取核验泳道图](images/swimlane_delegation.png) | ![并发入库时序图](images/seq_concurrency.png) |

---

## 延伸阅读

- [性能基准与实证分析](benchmarks.md)
- [完整系统设计文档（PDF）](system-design-report.pdf)
- [返回项目首页](../README.md)
