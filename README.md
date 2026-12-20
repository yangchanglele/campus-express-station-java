# 校园快递驿站包裹管理与代取系统

郑州大学计算机与人工智能学院 · 软件工程（卓越工程师）1班 · 《面向对象原理与语言》课程设计  
作者：**杨常乐**（学号 `202515040128`） · 指导教师：**李伦**

基于 **Java 17**、**Swing（FlatLaf）**、**内置 `HttpServer` 纯白工程 Web 工作台** 与 **MySQL 8.0 / H2（本地复现模式）** 构建的双端共享核心校园快递驿站系统，覆盖基础数据维护、智能选位入库、委托代取换码、柜台核验算费、超时预警及 Java 2D / Web 三联统计图表。

---

## 在线演示与答辩入口

- **在线 Web 工作台（v6 郑大工程视觉定稿）**：https://39.107.82.193/express/
- **TwinSlide 双端同步汇报大屏（15 页，手机同链自动遥控）**：https://39.107.82.193/station/

---

## 在线 Web 工作台预览（v6 郑大工程视觉定稿）

复用同一套 Java 17 `StationService`、`Bootstrap` 与策略实现，零第三方 Web 框架直连 JDK `com.sun.net.httpserver.HttpServer`，采用纯白画布、纯黑霞鹜文楷、无斜杠 `0` Times New Roman 等宽数字与郑大绛红（`#880000`）/ 计智院深海蓝（`#0E2F56`）官标配色：

| 零遮挡钟楼登录页（含 JDBC 实时在线探针） | 纯白工程包裹台账工作台 |
| :---: | :---: |
| ![Web 登录页](screenshots/web/login.png) | ![Web 工作台](screenshots/web/workbench.png) |

| 双栏防错核验出库弹窗 | 四边封闭轴框三联统计图 |
| :---: | :---: |
| ![Web 核验出库](screenshots/web/checkout.png) | ![Web 数据统计](screenshots/web/analytics.png) |

| 学生端「我的包裹」隔离视图 | 超期预警台账 |
| :---: | :---: |
| ![Web 学生端](screenshots/web/student_delegate.png) | ![Web 超期预警](screenshots/web/overdue.png) |

---

## Swing 桌面端运行界面预览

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

## 五组实测性能与自动化核验

- **功能与并发回归**：`StationTest` **88/88** 项断言全部通过，`GuiTest` 无人工点击全链路桌面回归通过。
- **梯度并发压测（1–32 线程）**：32 线程纯读免锁吞吐达 **2,662.2 ops/s**，纯写自 8 线程受单行协调锁串行度封顶于均值 **2,379.2 ops/s**（18 组 3,734 笔事务 0 错误）；2–32 线程共 **100 轮** 单余位抢位与同单并发核销全部唯一胜出、0 双分配。
- **云端行锁甘特追踪（`TraceJdbcDriver`）**：腾讯云 MySQL 8.0 上 6 条写事务排队交棒间隙仅 **0.06–0.09 ms**，冲突核销 `167.3 ms` 快速回滚让锁，2 条只读快照穿透写锁期并发读完。
- **界面异步响应（60 Hz EDT 探针）**：`SwingWorker` 异步模式将 EDT 峰值阻塞由同步直调的 **2,081.6 ms** 压降至 **3.16 ms**（降幅 **659 倍**），全部 716 帧落在 `16.67 ms` 预算内，重入点击拦截率 **100%**（4/4）。
- **云地双库延迟拆解**：跨网 RTT 使操作延迟放大 278–535 倍，短连接握手占总耗时 `25.7%–46.5%`；单连接复用消除 **99.99%** 空建连握手，`login()` / `checkout()` / `load()` 分别提速 `37.9%` / `33.6%` / `27.5%`。

---

## 目录结构

```text
campus-express-station-java/
├── src/station/          # 19 个核心 Java 17 源文件（17 个顶层类 + 2 个策略接口）
├── test/station/         # 88 项业务与并发断言（StationTest）+ Swing 界面回归（GuiTest）
├── web-workbench/        # 共享核心服务的轻量在线 Web 工作台（WebServer.java + v6 前端 + WOFF 字体 + RunWeb.cmd）
├── lib/                  # FlatLaf 3.5.4、H2 2.3.232、MySQL Connector/J 8.4.0
├── docs/diagrams/        # 全套 45 幅 3+1 语义矢量架构/UML/DFD/ER 及 MATLAB 定量图（SVG + 图号索引.md）
├── screenshots/          # Swing 桌面端 3× 高清截图 + screenshots/web/ 新版在线工作台截图
├── Build.cmd             # Windows 一键编译桌面端（JDK 17+）
├── Test.cmd              # Windows 一键运行全部 88 项断言与 Swing 回归测试
├── Run.cmd               # Windows 一键启动桌面程序（本地免配置复现模式）
└── Cloud.cmd             # Windows 连接云端 MySQL 8.0 启动脚本
```

详见全部 45 幅矢量图目录：[docs/diagrams/图号索引.md](docs/diagrams/图号索引.md)。

---

## 一键复现与运行（需 JDK 17+）

### 1. 克隆仓库

```bash
git clone https://github.com/yangchanglele/campus-express-station-java.git
cd campus-express-station-java
```

### 2. 编译与运行桌面端（Windows）

```bat
Build.cmd
Test.cmd
Run.cmd
```

### 3. 启动在线 Web 工作台（Windows / Linux / macOS）

Windows 双击或命令行执行：

```bat
web-workbench\RunWeb.cmd
```

Linux / macOS 命令行执行：

```bash
mkdir -p classes-web
javac --release 17 -encoding UTF-8 -cp "lib/*" -d classes-web \
  src/station/Models.java src/station/Db.java src/station/Sql.java src/station/Passwords.java \
  src/station/SlotStrategy.java src/station/LeastLoadedZone.java src/station/FeePolicy.java \
  src/station/StartedDayFee.java src/station/CappedDayFee.java src/station/Bootstrap.java \
  src/station/StationService.java web-workbench/src/station/WebServer.java

STATION_WEB_ROOT=web-workbench/web STATION_DATA_DIR=web-workbench/data \
  java -Dfile.encoding=UTF-8 -cp "classes-web:lib/*" station.WebServer
# 浏览器访问 http://127.0.0.1:18960/
```

### 4. 编译与运行桌面端（macOS / Linux）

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
