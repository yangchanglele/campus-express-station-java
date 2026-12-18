# 校园快递驿站包裹管理与代取系统

郑州大学计算机与人工智能学院 · 软件工程（卓越工程师）1班 · 《面向对象原理与语言》课程设计  
作者：**杨常乐**（学号 `202515040128`） · 指导教师：**李伦**

基于 **Java 17**、**Swing（FlatLaf）** 与 **MySQL 8.0 / H2（本地复现模式）** 构建的桌面端校园快递驿站管理系统，覆盖基础数据维护、智能选位入库、委托代取换码、柜台核验算费、超时预警及 Java 2D 三联统计图表。

---

## 运行界面预览

| 站务包裹台账（主工作台） | Java 2D 三联数据统计 |
| :---: | :---: |
| ![主工作台](screenshots/workbench.png) | ![数据统计](screenshots/analytics.png) |

| 柜台核验出库与算费弹窗 | 学生端「我的包裹」隔离视图 |
| :---: | :---: |
| ![核验出库](screenshots/checkout.png) | ![学生端视图](screenshots/student_parcels.png) |

---

## 核心面向对象设计

- **不可变领域模型（`src/station/Models.java`）**：7 个 Java 17 `record`（`User`、`Kind`、`Slot`、`Parcel`、`Notice`、`Event`、`Snapshot`），`Snapshot` 构造器通过 `List.copyOf()` 冻结全部跨层集合；`Parcel` 使用收件、代取、实取三个学号关联替代用户子类继承，并在入库时固化费率快照。
- **策略模式 + 装饰器模式**：
  - `SlotStrategy` → `LeastLoadedZone`：64 位整数交叉相乘比较各区占用率，消除浮点舍入误差，同率按编号字典序决胜。
  - `FeePolicy` → `StartedDayFee` + `CappedDayFee`：连续 24 小时向上取整防整型溢出，通过装饰器叠加封顶天数且调用点零修改。
- **泛型表格与模板方法图表**：
  - `StationTable<T>` 统一封装 7 张台账页的模糊检索、列排序、视图行到模型行映射与 RFC-4180 CSV（UTF-8 BOM）导出。
  - `AnalyticsPanel.Chart` 使用 `final paintComponent()` 模板方法统一边框、标题、悬停提示与键盘导航，三个子类（`Trend`、`Ranking`、`Usage`）各自覆写 `plot()`。
- **事务一致性与并发防线**：
  - 数据库层利用可空唯一列（`live_slot`、`live_code`）与双向 `CHECK` 约束保障在库独占与历史留存；
  - 写事务在 `READ COMMITTED` 下锁定 `station_lock(id=1) FOR UPDATE` 串行化选位与核销，读快照在 `REPEATABLE READ` 下无锁拉齐；
  - Swing 端通过两步 `SwingWorker` + 玻璃窗格遮罩 + `epoch` 会话代际令牌防止界面假死与切号串屏。

---

## 目录结构

```text
campus-express-station-java/
├── src/station/          # 19 个核心 Java 17 源文件（17 个顶层类 + 2 个策略接口）
├── test/station/         # 88 项业务与并发断言（StationTest）+ Swing 界面回归（GuiTest）
├── lib/                  # FlatLaf 3.5.4、H2 2.3.232、MySQL Connector/J 8.4.0
├── docs/diagrams/        # 27 幅矢量 UML 类图、架构图、时序图与流程图（SVG）
├── screenshots/          # 3× 高清界面实拍截图
├── Build.cmd             # Windows 一键编译（JDK 17+）
├── Test.cmd              # Windows 一键运行全部 88 项断言与 Swing 回归测试
├── Run.cmd               # Windows 一键启动桌面程序（本地免配置复现模式）
└── Cloud.cmd             # Windows 连接云端 MySQL 8.0 启动脚本
```

---

## 一键复现与运行（需 JDK 17+）

### 1. 克隆仓库

```bash
git clone https://github.com/yangchanglele/campus-express-station-java.git
cd campus-express-station-java
```

### 2. 编译与运行（Windows）

```bat
Build.cmd
Test.cmd
Run.cmd
```

### 3. 编译与运行（macOS / Linux 或任意命令行）

```bash
mkdir -p classes test-classes
javac --release 17 -encoding UTF-8 -cp "lib/*" -d classes src/station/*.java
javac --release 17 -encoding UTF-8 -cp "classes:lib/*" -d test-classes test/station/*.java

# 运行 88 项自动化业务/并发断言 + Swing 界面回归
java -Djava.awt.headless=true -cp "test-classes:classes:lib/*" station.StationTest
java -cp "test-classes:classes:lib/*" station.GuiTest

# 启动桌面系统（默认本地持久化库，首次启动自动建表并写入演示台账）
java -cp "classes:lib/*" station.Main

# 如需连接云端 MySQL 8.0（弹窗或环境变量输入连接信息，支持 1049 自动建库与 TLS 校验）
java -cp "classes:lib/*" station.Main --cloud
```

---

## 预置演示账号

| 角色 | 登录账号 | 初始密码 | 权限范围 |
| :--- | :--- | :--- | :--- |
| 管理员 | `admin` | `Admin123` | 全部站务台账、三联统计、日志与基础资料维护 |
| 站员 | `staff` | `Staff123` | 包裹入库、核验出库、超时预警、统计与通知 |
| 学生（收件人） | `20250001` | `Student123` | 仅查看本人收件/代取包裹、发起或撤销代取委托 |
| 学生（代取人） | `20250002` | `Student123` | 查看受托代取任务与有效 6 位取件码 |
