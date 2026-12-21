# 校园快递驿站包裹管理与代取系统

> 郑州大学计算机与人工智能学院 · 软件工程（卓越工程师）1班 · 《面向对象原理与语言》课程设计  
> 作者：**杨常乐**（学号 `202515040128`） · 指导教师：**李伦**

[![Java 17](https://img.shields.io/badge/Java-17%20LTS-0E2F56?style=flat-square)](https://adoptium.net/)
[![GUI](https://img.shields.io/badge/Desktop-Swing%20%2B%20FlatLaf%203.5.4%20(%E9%9B%B6SVG)-880000?style=flat-square)](#swing-桌面工作台全功能实拍零-svg--2-hidpi-超高清)
[![Web](https://img.shields.io/badge/Web-JDK%20HttpServer%20v10-0E2F56?style=flat-square)](#在线-web-工作台预览v10-双端共享核心)
[![Database](https://img.shields.io/badge/DB-MySQL%208.0%20%2F%20H2%202.3-15803D?style=flat-square)](#系统架构面向对象-uml-与数据库可视化)
[![Tests](https://img.shields.io/badge/Tests-88%20Assertions%20%2B%20GuiTest%20PASS-15803D?style=flat-square)](#核心算法与五组实测性能定量分析)
[![PDF Report](https://img.shields.io/badge/Docs-77%E9%A1%B5%E7%B3%BB%E7%BB%9F%E8%AE%BE%E8%AE%A1%E6%80%BB%E7%BB%93PDF-880000?style=flat-square)](#课程期末系统设计总结文档77-页定稿-pdf-全文)

基于 **Java 17**、**Swing（FlatLaf · 纯栅格零 SVG 超高清渲染）**、**内置 `HttpServer` 纯白工程 Web 工作台** 与 **腾讯云 MySQL 8.0 / 嵌入式 H2 双引擎** 构建的双端共享核心校园快递驿站系统。桌面端与 Web 端共享同一套 `StationService` 领域服务、策略算法与数据库事务层，完整覆盖基础资料维护、最小负载智能选位入库、委托代取动态换码、柜台双栏防错核验算费、超时预警及 Java 2D / Web 三联 MATLAB 风格统计图表。

### 本轮重大更新（2026-12-21）

- **Swing 桌面端 UI 全面重构（零 SVG · 1:1 复刻在线端 · 2× HiDPI 超高清）**：彻底移除旧版几何线稿与 SVG 依赖，引入 `4032×1812` 4K 透明 PNG 郑大校园天际线、官方高清校徽/院徽/竖排白字院训及内置离线霞鹜文楷 Regular/Bold TTF；实现 72px 深海蓝细导览栏（`< 960px` 自动切换 `≡ 导航`）、三线表行内 `滞留进度` 微进度条与 `快捷操作` 直达按钮、Modal-3 双栏防错核验出库窗、Stat-2 MATLAB 学术三联图（支持点击钻取详情/货架）及 `StationService.pingMs()` 实时在线延迟绿方块徽标；同步更新 `Build.cmd` 自动打包资源与 `GuiTest` 四角色回归测试。
- **77 页课程设计总结文档 PDF 定稿入库**：完整上传最新 **[期末考试系统设计总结文档.pdf](docs/期末考试系统设计总结文档.pdf)**（封面 + 第 I 页目录 + 第 II 页摘要 + 正文 74 页，8.64 MB，`SHA-256: 6a3a9b691861fd3f`），全书 0 `Underfull \vbox`、五门自动化审计全部 PASS。
- **在线 Web 工作台 v10 与可视化资产全面同步**：同步移动端吸顶快捷操作列、三联图点击钻取与安全响应头；新增 11 幅 Swing 2× 超高清实拍图、15 幅高清文档/架构/UML/ER/五组性能定量预览图，并完整收录 45 幅矢量原图、五组实测原始数据集（`bench_data/`）与本地/云端核验记录（`verification/`）。

---

## 在线演示与答辩入口

| 入口 | 说明 | 地址 |
| :--- | :--- | :--- |
| **在线 Web 工作台（v10）** | 郑大纯白工程工作台，支持四角色演示、移动端吸顶快捷操作与图表点击钻取 | https://39.107.82.193/express/ |
| **TwinSlide 双端汇报大屏** | 15 页纯白机构级排印答辩大屏，手机打开同一网址自动进入遥控提词端 | https://39.107.82.193/station/ |
| **重点语句背诵抽卡站** | 六大主线答辩核心语句梳理与交互抽卡 | https://39.107.82.193/quotes/ |

---

## 双端同画面超高清对照（Swing 零 SVG 桌面端 vs 在线 Web 端）

Swing 桌面端完全弃用 SVG，内置 `4032×1812` 4K 透明 PNG 郑大校园天际线、官方高清校徽/院徽/竖排白字院训，以及离线霞鹜文楷（Regular + Bold）与 Times New Roman 混排，结合 HiDPI 多级双三次渐进缩放，实现与在线 Web 端 **1:1 像素级同画面体验**：

| Swing 桌面端登录页（零 SVG · 4K PNG 天际线） | 在线 Web 端登录页（v10） |
| :---: | :---: |
| ![Swing 登录页](screenshots/login.png) | ![Web 登录页](screenshots/web/login.png) |

| Swing 桌面端包裹台账主工作台（2× HiDPI） | 在线 Web 端包裹台账主工作台（v10） |
| :---: | :---: |
| ![Swing 工作台](screenshots/workbench.png) | ![Web 工作台](screenshots/web/workbench.png) |

---

## Swing 桌面工作台全功能实拍（零 SVG · 2× HiDPI 超高清）

所有界面截图均由真实 Java 17 Swing 窗体 + FlatLaf + 内存 H2 在 2× HiDPI（`2720×1640`）下直接离屏渲染输出：

### 1. 站务核心台账、预警与三联统计图

| 包裹台账（72px 深海蓝细导览栏 + 滞留进度条 + 行尾快捷按钮） | 超时预警台账（深红欠费高亮 + UTF-8 CSV 导出） |
| :---: | :---: |
| ![Swing 包裹台账](screenshots/workbench.png) | ![Swing 超时预警](screenshots/overdue.png) |

| Java 2D 三联学术统计图（MATLAB 四边封闭轴框 + 点击钻取） | Modal-3 双栏防错核验出库窗（核对凭证 + 荧光黄应收额） |
| :---: | :---: |
| ![Swing 数据统计](screenshots/analytics.png) | ![Swing 核验出库](screenshots/checkout.png) |

### 2. 学生端数据隔离与基础资料管理

| 学生端「我的包裹」（荧光黄有效取件码 + 行内委托代取） | 学生端「代取任务」（冰蓝 `已委托` 徽标与受托取件码） |
| :---: | :---: |
| ![Swing 学生包裹](screenshots/student_parcels.png) | ![Swing 代取任务](screenshots/delegate.png) |

| 货架管理台账（冰蓝 `使用中` 印章 + 底栏货区利用率汇总） | 快递类型与超期收费标准维护 |
| :---: | :---: |
| ![Swing 货架管理](screenshots/slots.png) | ![Swing 类型费率](screenshots/kinds.png) |

### 3. 全链路审计日志与窄屏响应式自适应

| 操作日志台账（全角色操作溯源 + RFC-4180 CSV 导出） | `< 960px` 窄屏响应式布局（侧栏自动收起为顶部 `≡ 导航`） |
| :---: | :---: |
| ![Swing 操作日志](screenshots/events.png) | ![Swing 窄屏布局](screenshots/narrow.png) |

---

## 在线 Web 工作台预览（v10 双端共享核心）

零第三方 Web 框架，直连 JDK `com.sun.net.httpserver.HttpServer` 复用同一套 `StationService` 与策略接口：

| 双栏防错核验出库弹窗（Web） | 四边封闭轴框三联统计图（Web） |
| :---: | :---: |
| ![Web 核验出库](screenshots/web/checkout.png) | ![Web 数据统计](screenshots/web/analytics.png) |

| 学生端代取任务隔离视图（Web） | 超期预警台账（Web） |
| :---: | :---: |
| ![Web 学生端](screenshots/web/student_delegate.png) | ![Web 超期预警](screenshots/web/overdue.png) |

---

## 课程期末系统设计总结文档（77 页定稿 PDF 全文）

- **在线阅读 / 下载**：[docs/期末考试系统设计总结文档.pdf](docs/期末考试系统设计总结文档.pdf)（**77 页** = 封面 + 第 I 页目录 + 第 II 页摘要 + 正文 74 页，体积 `8.64 MB`，`SHA-256: 6a3a9b691861fd3f`）
- **排印与审计**：纯黑 `#000000` 离线霞鹜文楷 + Times New Roman 混排，覆盖第 1–7 章 UML、9 组算法伪代码、4 组形式化命题证明、45 幅 3+1 语义矢量架构图与 MATLAB 定量图、88 项自动化测试与五组实测性能分析；全书 0 条 `Underfull \vbox`，五门自动化审计全部 PASS。

![77 页系统设计总结文档封面、摘要与正文首页预览](docs/previews/monograph_preview.png)

---

## 系统架构、面向对象 UML 与数据库可视化

以下为全套 45 幅 3+1 语义矢量图中的精选核心视图（均以 2.5× 高清 PNG 预渲染，确保 GitHub 跨平台完美呈现霞鹜文楷排版）；完整 45 幅 SVG 原图与图序索引见 [docs/diagrams/图号索引.md](docs/diagrams/图号索引.md)：

### 1. 系统分层架构与双端共享核心

| 系统整体三层职责架构 | Swing 与 Web 双端共享核心及回调解耦 |
| :---: | :---: |
| ![系统整体架构图](docs/previews/arch_system.png) | ![双端共享核心图](docs/previews/arch_dual_client.png) |

### 2. 领域模型、策略/装饰器与界面组件 UML 类图

| 领域模型 UML 类图（7 个不可变 `record`） | 业务层策略模式与装饰器 UML 类图 |
| :---: | :---: |
| ![领域模型 UML](docs/previews/uml_domain.png) | ![业务层策略 UML](docs/previews/uml_strategy.png) |

| 表现层组件与模板方法图表 UML 类图 | 数据库 Crow's Foot 实体关系图（含 `live_slot` / `live_code` 约束） |
| :---: | :---: |
| ![表现层 UML](docs/previews/uml_gui.png) | ![数据库 ER 图](docs/previews/db_er.png) |

### 3. 核心业务协同泳道与并发排他行锁时序

| 委托代取与动态换码跨角色泳道图 | 并发入库与排他行锁串行化时序图 |
| :---: | :---: |
| ![代取核验泳道图](docs/previews/swimlane_delegation.png) | ![并发入库行锁时序图](docs/previews/seq_concurrency.png) |

### 核心面向对象设计要点

- **严格单向依赖边界**：服务层与策略层零 `javax.swing.*` 导入，Swing 界面层零 `java.sql.*` 导入，确保业务逻辑可脱离桌面窗体与数据库独立完成白盒验证。
- **不可变领域模型（`src/station/Models.java`）**：7 个 Java 17 `record`（`User`、`Kind`、`Slot`、`Parcel`、`Notice`、`Event`、`Snapshot`），`Snapshot` 构造器使用 `List.copyOf()` 冻结跨层集合；`Parcel` 通过收件、代取、实取三个学号关联替代用户子类继承，并在入库时固化计费费率快照。
- **策略模式 + 装饰器模式**：
  - `SlotStrategy` → `LeastLoadedZone`：64 位整数交叉相乘比较各区占用率，彻底消除浮点舍入误差，同率按编号字典序决胜。
  - `FeePolicy` → `StartedDayFee` + `CappedDayFee`：连续 24 小时向上取整且防整型溢出，通过装饰器叠加封顶天数且调用点零修改。
- **泛型表格与模板方法图表**：
  - `StationTable<T>` 统一承载全部 7 类台账的模糊检索、列排序、视图行到模型行映射、行内进度条/快捷按钮与 RFC-4180 UTF-8 BOM CSV 导出。
  - `AnalyticsPanel.Chart` 通过 `final paintComponent()` 模板方法统一外框、标题、悬停提示、点击钻取与键盘导航，三类图表子类仅需覆写 `plot()`。
- **并发一致性防线**：可空唯一列（`live_slot`、`live_code`）与双向 `CHECK` 约束守住数据库底层不变量；写事务在 `READ COMMITTED` 下锁定 `station_lock(id=1) FOR UPDATE` 串行化选位与核销，读快照在 `REPEATABLE READ` 下免协调锁并发拉齐。

---

## 核心算法与五组实测性能定量分析

全部原始实验数据与校验清单已收录于 [bench_data/](bench_data/)，本地与云端核验摘要见 [verification/复核说明.md](verification/复核说明.md)：

| 选位策略负载均衡对照（最小负载区 vs 顺序分配） | 超期阶梯计费及封顶装饰器对比曲线 |
| :---: | :---: |
| ![选位均衡曲线](docs/previews/bench_slot_balance.png) | ![超期计费曲线](docs/previews/bench_fee_curve.png) |

| 1–32 线程梯度并发压测吞吐与尾延迟曲线 | 腾讯云 MySQL 8.0 排他行锁竞争甘特图 |
| :---: | :---: |
| ![并发压测曲线](docs/previews/bench_throughput.png) | ![排他行锁甘特图](docs/previews/bench_lock_gantt.png) |

| 60 Hz EDT 界面异步响应实测（阻塞降幅 659×） | 云地双库延迟拆解与单连接复用提速对比 |
| :---: | :---: |
| ![EDT 异步响应图](docs/previews/bench_edt_probe.png) | ![云地双库对比图](docs/previews/bench_cloud_local.png) |

- **自动化断言与桌面回归**：`StationTest` **88/88** 项业务/并发/回滚断言全部通过，`GuiTest` 无人工点击四角色全链路 Swing 回归通过。
- **梯度并发压测（1–32 线程）**：32 线程纯读免锁吞吐达 **2,662.2 ops/s**，纯写受单行协调锁串行化封顶于均值 **2,379.2 ops/s**（18 组 3,734 笔事务 0 错误）；2–32 线程共 **100 轮** 抢最后货位与同单并发核销全部唯一胜出、0 双分配。
- **云端行锁甘特追踪**：腾讯云 MySQL 8.0 上 6 条写事务排队交棒间隙仅 **0.06–0.09 ms**，冲突核销 `167.3 ms` 快速回滚让锁，2 条只读快照穿透写锁期并发读完。
- **界面异步响应（60 Hz EDT 探针）**：`SwingWorker` 异步模式将 EDT 峰值阻塞由同步直调的 **2,081.6 ms** 压降至 **3.16 ms**（降幅 **659 倍**），全部 716 帧落在 `16.67 ms` 预算内，重入点击拦截率 **100%**（4/4）。
- **云地双库延迟拆解**：跨网 RTT 使操作延迟放大 278–535 倍，短连接握手占总耗时 `25.7%–46.5%`；单连接复用消除 **99.99%** 空建连握手，`login()` / `checkout()` / `load()` 分别提速 `37.9%` / `33.6%` / `27.5%`。

---

## 目录结构

```text
campus-express-station-java/
├── src/station/
│   ├── *.java                # 19 个核心 Java 17 源文件（17 个顶层类 + 2 个策略接口）
│   └── assets/               # 零 SVG 纯栅格超高清 PNG（4K 天际线/校徽/院徽/竖排院训）+ 离线霞鹜文楷 TTF
├── test/station/             # 88 项业务与并发断言（StationTest）+ Swing 四角色界面回归（GuiTest）
├── web-workbench/            # 共享核心服务的轻量在线 Web 工作台（WebServer.java + v10 前端 + WOFF 字体 + RunWeb.cmd）
├── lib/                      # FlatLaf 3.5.4、H2 2.3.232、MySQL Connector/J 8.4.0 及开源许可
├── docs/
│   ├── 期末考试系统设计总结文档.pdf  # 最新 77 页定稿 PDF 全文（8.64 MB，零 Underfull \vbox，五门审计 PASS）
│   ├── diagrams/             # 全套 45 幅 3+1 语义矢量架构/UML/DFD/ER 及 MATLAB 定量图（SVG + 图号索引.md）
│   └── previews/             # 15 幅精选封面/架构/UML/ER/实测定量图超高清 PNG 预览
├── screenshots/              # 11 幅 Swing 桌面端 2× HiDPI 超高清截屏 + screenshots/web/ 6 幅在线工作台截屏
├── bench_data/               # 五组实测性能原始 CSV / JSON 数据集与 SHA-256 校验清单
├── verification/             # 本地自动化测试与腾讯云 MySQL 8.0 跨网联调核验记录
├── Build.cmd                 # Windows 一键编译桌面端并同步栅格/字体资源（JDK 17+）
├── Test.cmd                  # Windows 一键运行 88 项断言与 Swing 界面回归测试
├── Run.cmd                   # Windows 一键启动桌面端（本地嵌入式 H2 免配置复现模式）
└── Cloud.cmd                 # Windows 一键连接腾讯云 MySQL 8.0 启动脚本
```

---

## 一键复现与运行（需 JDK 17+）

### 1. 克隆仓库

```bash
git clone https://github.com/yangchanglele/campus-express-station-java.git
cd campus-express-station-java
```

### 2. 编译与运行 Swing 桌面端（Windows）

```bat
Build.cmd
Test.cmd
Run.cmd
```

### 3. 编译与运行 Swing 桌面端（macOS / Linux）

```bash
mkdir -p classes/station/assets test-classes
javac --release 17 -encoding UTF-8 -cp "lib/*" -d classes src/station/*.java
cp src/station/assets/* classes/station/assets/
javac --release 17 -encoding UTF-8 -cp "classes:lib/*" -d test-classes test/station/*.java

# 运行 88 项自动化业务/并发断言 + 四角色 Swing 界面回归
java -Dfile.encoding=UTF-8 -Djava.awt.headless=true -cp "test-classes:classes:lib/*" station.StationTest
java -Dfile.encoding=UTF-8 -cp "test-classes:classes:lib/*" station.GuiTest

# 启动桌面端（默认本地持久化 H2 库，首次启动自动建表并初始化 196 条演示台账）
java -Dfile.encoding=UTF-8 -cp "classes:lib/*" station.Main

# 如需连接云端 MySQL 8.0（弹窗或环境变量配置连接，支持 1049 自动建库与 TLS 校验）
java -Dfile.encoding=UTF-8 -cp "classes:lib/*" station.Main --cloud
```

### 4. 启动内置在线 Web 工作台（Windows / Linux / macOS）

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

---

## 预置演示账号

| 角色 | 登录账号 | 初始密码 | 权限范围 |
| :--- | :--- | :--- | :--- |
| 管理员 | `admin` | `Admin123` | 全部站务台账、三联统计、审计日志与基础资料维护 |
| 站员 | `staff` | `Staff123` | 包裹入库上架、双栏核验出库、超时预警、统计与通知 |
| 学生（收件人） | `20250001` | `Student123` | 仅查看本人收件/代取包裹、发起或撤销代取委托 |
| 学生（代取人） | `20250002` | `Student123` | 查看受托代取任务与有效 6 位取件码 |
