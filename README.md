# Campus Express Station（校园快递驿站管理系统）

[![CI](https://github.com/yangchanglele/campus-express-station-java/actions/workflows/ci.yml/badge.svg)](https://github.com/yangchanglele/campus-express-station-java/actions/workflows/ci.yml)
[![Java 17](https://img.shields.io/badge/Java-17%20LTS-0E2F56?style=flat-square)](https://adoptium.net/)
[![Assertions](https://img.shields.io/badge/Assertions-303%20Core%20%2B%2014%20HTTP%20Passing-15803D?style=flat-square)](test/station/StationTest.java)
[![Schema](https://img.shields.io/badge/Schema-v10%20%C2%B7%2018%20Tables%20%C2%B7%209%20Indexes-0E2F56?style=flat-square)](docs/architecture.md)
[![Desktop](https://img.shields.io/badge/Desktop-Swing%20%2B%20FlatLaf-880000?style=flat-square)](#快速开始)
[![Web](https://img.shields.io/badge/Web-JDK%20HttpServer-0E2F56?style=flat-square)](#快速开始)
[![Database](https://img.shields.io/badge/DB-MySQL%208.0%20%2F%20H2-15803D?style=flat-square)](#系统架构与核心设计)
[![License: MIT](https://img.shields.io/badge/License-MIT-334155?style=flat-square)](LICENSE)

基于 **Java 17**、**Swing（FlatLaf）**、**JDK 内置 `HttpServer`** 与 **MySQL 8.0 / 嵌入式 H2** 构建的校园快递驿站全链路包裹管理、安全代取、在线寄件与多渠道支付/通知系统。

项目**零 Spring、零 ORM、零第三方连接池/Web/支付/短信/二维码 SDK**：桌面端与 Web 端共用同一套不可变领域模型（26 个 `record`）、策略接口、纯 JDK 数据库连接池与 JDBC 事务服务（`StationService`），默认使用本地嵌入式 H2 免配置启动，也可一键直连远程 MySQL 8.0。

- **在线 Web 演示**：https://39.107.82.193/express/ （登录页提供四角色一键填入，支持随时重置 196 条演示台账并自动保留收款码）
- **一页功能结构图**：[当前功能结构图（一页 A4 速览 PDF）](docs/feature-map.pdf) · [在线直览](https://39.107.82.193/express/feature-map.pdf)
- **完整系统设计文档**：[PDF 技术报告（62 幅架构/定量/实拍图 · 303+14 项断言实测）](docs/system-design-report.pdf)

### 工程规模与 `v1 → v10` 能力演进一览

| 演进版本 | 核心业务与纯 JDK 工程突破 | 关键数据表 / 策略抽象 | 自动化核验 |
| :---: | :--- | :--- | :---: |
| **`v1`** | 最小负载选位、超期阶梯与封顶计费、撤改自动换码、行锁并发控制与三联统计图表 | `LeastLoadedZone`、`StartedDayFee`、`CappedDayFee`、`station_lock` | `#1–#90` |
| **`v2`** | 纯 JDK `SSLSocket` QQ 邮箱 SMTPS 异步提醒（`wait()/notifyAll()` 管程队列）与邮箱验证码注册/找回密码 | `QqSmtpTransport`、`ExpiryReminderEngine`、`email_reminders` | `#91–#137` |
| **`v3`** | 两阶段安全代取（接单前隐码）、现场拍照二进制魔数防伪 + SHA-256 存证、4 位交接码直签与管理员仲裁 | `delegations`、`delegation_photos` | `#138–#154` |
| **`v4`** | 纯 JDK ISO/IEC 18004 离线二维码编码器、同人多件扫码原子合单核销、破损拍照挂起/拒收退件/72h 滞留清架 | `QrCode`、`parcel_cases`、`parcel_case_photos` | `#155–#184` |
| **`v5`** | 早高峰单事务批量入库（≤50 件）+ 离线二维码货架贴纸、隐私最小化公开代取广场（10 线程行锁抢单）与信用分 | `delegation_pool`、`credit_ledger` | `#185–#210` |
| **`v6`** | 学生在线寄件（开箱验视称重 + 100×150mm 热敏二维码面单）、校园余额钱包、纯 JDK 支付宝沙箱 RSA2 与超期费减免 | `ShippingFeePolicy`、`AlipaySandboxGateway`、`outbound_orders`、`wallet_ledger`、`payment_orders` | `#211–#241` |
| **`v7`** | 纯 JDK 多通道真实手机短信网关（阿里云号码认证 `SendSmsVerifyCode` + 传统 `SendSms` + HTTP/Spug 推送）与 H2 落盘加固 | `SmsConfig`、`SmsTransport`、`MultiChannelSmsGateway`、`sms_logs` | `#242–#261` |
| **`v8`** | 个人支付宝/微信收款码自动核验收银台（`¥0.01` 体验充值、精确到分防撞单、2 秒自动轮询、手机快捷指令 Webhook + iPhone QQ 邮箱 1 秒签名放行） | `PersonalPayConfig`、`StationQrAsset`、`station_qr_assets`、`live_payable_key` | `#262–#271` |
| **`v8 · RBAC`** | 站员最小权限与财务内控隔离：快照裁剪财务流水、隐藏收银入口，将柜台充值/核验/退款、三方网关配置、全站公告、自由短信与纠纷仲裁收归管理员 | `StationService` 最小权限拦截、`WebServer` 配置鉴权、双端 UI 隔离 | `#272–#281` |
| **`v9`** | 安全内控彻底收口（`STAFF` 零余额透出 + 财务审计日志裁剪、消灭 `?token=` 改纯 Header + Blob、CSP、`LoginGuard` 5 次锁）、柜台提效（快递公司识别、`Ctrl+K` 手机尾号 4 位聚合、超期多选批量发短信/发邮件）、性能基建（纯 JDK 连接池、9 组复合索引、30s 过期单清道夫、纯 JDK GZIP、15s `/api/version` 轻同步）与双端模块化拆分 | `CarrierDetector`、`LoginGuard`、`StationEventFilter`、`StationMappers`、`Db` 连接池、`WebJson`/`WebHttp`、`js/core.js`/`js/charts.js` | `#282–#296` |
| **`v10`** | 跨终端改密/停用版本号即时吊销（`users.pw_version`）、演示重置自动保留个人收款码、个人收款自动邮件异步不阻塞、Webhook 429 防爆破频控与规范 403 鉴权、Swing 批量邮件与 `Ctrl+N` 补齐、iPhone 移动端无截断适配、纯 JDK HTTP 端到端集成测试及 `Exp 6` 连接池/索引定量基准实测 | `users.pw_version`、`asyncNotifyExecutor`、`WebServerTest`、`exp6_v10_pool_index.csv` | **`#297–#303` + `W01–W14`** |

---

## 界面预览

| Swing 桌面工作台 | 在线 Web 工作台 |
| :---: | :---: |
| ![桌面工作台](screenshots/workbench.png) | ![Web 工作台](screenshots/web/workbench.png) |

| 三联统计分析（入库趋势 / 滞留榜 / 货区利用率） | 双栏核验出库弹窗 |
| :---: | :---: |
| ![三联统计分析](screenshots/analytics.png) | ![双栏核验出库](screenshots/checkout.png) |

| 超时预警 · 一键 QQ 邮箱提醒与异步线程状态 | 移动端 QQ 邮箱实收取件提醒卡（`smtp.qq.com:465`） |
| :---: | :---: |
| ![QQ 邮箱提醒台账](screenshots/web/mail_overdue.png) | <img src="screenshots/web/mail_received_mobile.png" alt="移动端 QQ 邮箱实收取件提醒卡" width="230"> |

| 两阶段安全代取 · 接单前严格隐码弹窗 | 送达现场照片存证与 4 位交接码签收核验 |
| :---: | :---: |
| ![接受代取委托](screenshots/web/delegation_accept.png) | ![查验凭证并确认收货](screenshots/web/delegation_confirm_proof.png) |

| 离线 ISO/IEC 18004 电子取件二维码 | 同人多件扫码原子打包核销（本人 + 代取） |
| :---: | :---: |
| ![电子取件二维码](screenshots/web/qr_student_voucher.png) | ![多件扫码打包核销](screenshots/web/batch_qr_checkout.png) |

| 早高峰批量入库与离线二维码货架贴纸打印 | 校内公开代取广场（隐私最小化 + 并发抢单） |
| :---: | :---: |
| ![离线二维码货架贴纸](screenshots/web/shelf_labels_qr.png) | ![公开代取广场抢单](screenshots/web/pool_marketplace_claim.png) |

| 学生在线寄件预约与阶梯运费实时核价 | 离线热敏二维码电子面单与校园余额/沙箱支付 |
| :---: | :---: |
| ![学生在线寄件](screenshots/web/outbound_student_create.png) | ![离线热敏面单](screenshots/web/outbound_waybill_qr.png) |

| 学生端站内通知与手机短信发送记录（取件凭证直达） | 管理员端多通道真实手机短信网关配置（阿里云 / Spug） |
| :---: | :---: |
| ![学生端通知与短信记录](screenshots/web/sms_student_inbox.png) | ![多通道手机短信网关配置](screenshots/web/sms_admin_gateway.png) |

更多角色页面（登录页、学生端代取拍照留证、破损件拍照挂起与拒收退件处置、批量入库导入与学生代取信用画像、校园余额钱包扫码充值与管理员收银对账看板、多通道真实手机短信审计与网关配置、QQ 邮箱配置弹窗、货架/费率维护、操作日志与窄屏适配）见 [全功能界面预览](docs/screenshots.md)。

---

## 核心特性

- **双端共享业务内核**：桌面端（Swing）与 Web 端（`com.sun.net.httpserver.HttpServer`）复用同一套 `StationService` 与 SQL 事务逻辑。业务层零 `javax.swing.*` 依赖，界面层零 `java.sql.*` 依赖。
- **角色隔离与最小权限内控**：内置管理员、站员、学生（收件人 / 受托人）精细化权限边界——管理员统筹全站账务、收银核验/柜台充值/已付寄件退款、超期费减免、代取纠纷仲裁、全站公告、学生与站员账号管理（停用/重置口令即刻踢出在线会话）、单事务批量增位及 QQ 邮箱/支付宝/个人收款码/短信网关配置；站员遵循**最小权限与财务内控隔离**原则，服务端快照自动裁剪全站 `payment_orders` 与 `wallet_ledger`、双端工作台彻底隐藏「收银」入口与网关配置，聚焦柜台高频周转（`Ctrl+K` 极速/合单核销、单件/批量入库、同类型原子移库、寄件开箱验视称重与未付拒收、快递揽收、临期催取、按包裹预留手机号模板重发短信及一对一定向通知）；学生享有个人待取/受托/临期/钱包 KPI 看板、大字号电子取件凭证与离线二维码、定向/广场代取及自助资料维护。口令采用 PBKDF2-HMAC-SHA256（60 万轮迭代），服务层通过 `WeakReference` 会话注册表校验调用方，防止伪造领域对象越权。
- **最小负载智能选位**：`LeastLoadedZone` 策略仅在匹配快递类型且已启用的货位中分配，通过 64 位整型交叉相乘比较各货区占用率，避免浮点舍入误差；占用率相同时按货位编号字典序决胜。
- **委托代取与“最后一公里”安全交接闭环**：建立两阶段接单与交接存证状态机（`PENDING_ACCEPT → ACCEPTED → PICKED → DELIVERED → CONFIRMED / DISPUTED → RESOLVED`）——发起委托时须约定交付方式（放至指定地点 / 当面交接）、放置地点、备注及任务内电话隐私授权，**受托人确认接单前服务端严格隐藏 6 位取件码且柜台禁止代取核销**；撤销、改派或退回立即轮换取件码；代取出库后自动生成仅收件人可见的 **4 位当面交接核验码**（支持一步验码直签），放置指定地点须**拍照上传现场照片**（后端魔数校验 + 512 KB 限制 + SHA-256 防篡改存证 + RBAC 鉴权读图）；收件人可在交付前随时更新放置地点、看图确认收货、发起催办或提交异常申诉，站员可查验原图辅助核查，最终由管理员调阅证据链仲裁结案。
- **阶梯计费与扫码合单核销**：`FeePolicy` 通过 `StartedDayFee`（按 24 小时向上取整，带整型溢出保护）与 `CappedDayFee`（封顶天数装饰器）组合扩展；包裹入库时固化当期费率快照；纯 JDK 17 实现零依赖 ISO/IEC 18004 标准二维码编码器（`QrCode.java`，GF(256) Reed-Solomon 纠错 + 8 掩模评分），学生端电子凭证卡离线渲染矢量取件二维码，柜台 `Ctrl+K` 支持 USB 扫码枪、摄像头与学号一键聚合该取件人名下**本人待取件 + 已接单代取件**，在单笔 `station_lock` 写事务内原子打包核销并二次复核合计金额。
- **逆向物流与异常件闭环**：数据库 `v4` 增设 `parcels.disposal` 列与 `parcel_cases` / `parcel_case_photos` 表——支持学生在线申请拒收退回（处理前可撤回）与站员核验退回快递员（自动释放货位与取件码、免除超期费、终止关联代取）；支持站员登记到站破损件并强制上传魔数防伪 + SHA-256 现场照片挂起（挂起期间阻断直接/合单出库，支持学生看图核验后在线转拒收或现场验货解挂）；管理员专属支持对超期满 72 小时的长期滞留僵尸件执行清架归档。
- **早高峰批量入库、离线二维码贴纸与公开代取广场（`v5`）**：支持站员/管理员粘贴或导入多行 CSV/TSV（单事务最多 50 件，按 `LeastLoadedZone` 动态均衡分位，任一行校验失败整批原子回滚），成功后基于纯 JDK `QrCode` 离线生成含 `@media print` 与矢量二维码的纯黑白 A4/热敏货架贴纸（Swing 同步支持 `PrinterJob` 原生打印）；扩展校内「公开代取广场」（`delegation_pool` 表，抢单前严格隐藏学号、姓名、运单号、门牌与 6 位取件码，仅公开宿舍片区与酬谢），并发抢单在 `station_lock` 行锁下严格仅 1 人胜出并自动转入两阶段安全代取；配套 `credit_ledger` 学生代取信用体系（初始 100 分、按时签收 +3、接单反悔 -2、仲裁按责扣分、≥110 分金牌代取、低于 60 分自动限制广场抢单）。
- **学生在线寄件、校园余额钱包与纯 JDK 支付宝官方沙箱直连（`v6`）**：新增与入库计费对称的出站运费策略接口 `ShippingFeePolicy` / `TieredWeightShippingFee`（省内/跨省/偏远阶梯首续重 + 顺丰 +¥6 / EMS +¥2 + 可选保价 +¥2，全整型分精度计算），打通出站寄件全状态机（`CREATED → WEIGHED → PAID → SHIPPED / CANCELLED`），强制柜台违禁品开箱验视后核价，支付成功签发出站运单号 `ZZUS...` 与纯 JDK 离线 100×150mm 热敏二维码面单（`ZZUOUT|V1|...`），未揽收取消自动原路退回校园余额；新增 `users.wallet_cents`、`wallet_ledger` 与 `payment_orders` 不可篡改资金对账账本，实现纯 JDK 17 `PaymentGateway` / `AlipaySandboxGateway`（零第三方支付 SDK，直接使用 `SHA256withRSA` + `HttpClient` 对接 `openapi-sandbox.dl.alipaydev.com/gateway.do` 执行 `alipay.trade.precreate`、`alipay.trade.query` 与 RSA2 异步回调幂等入账；未配密钥时优雅降级为管理员审核二维码），同时在单件与合单核销全面支持校园余额/微信/支付宝/一卡通/现金多渠道登记及管理员专属超期费减免。
- **纯 JDK 多通道真实手机短信网关（`v7`）**：新增 `SmsConfig` / `SmsTransport` / `MultiChannelSmsGateway`（零第三方 SDK）与 `sms_logs` 审计表——支持 **阿里云号码认证短信（`dypnsapi.aliyuncs.com` `SendSmsVerifyCode` 纯 JDK `HMAC-SHA1`，个人免营业执照即可接入验证码服务）**、**阿里云普通 SMS（`dysmsapi` `SendSms`）** 与 **通用 HTTP / Spug Webhook**；已全面移除仿真收件箱，单件与批量入库提交后在写锁外自动触发取件码短信（无手机号或未配网关密钥安全记 `SKIPPED` 不回滚主流程），演示库全部预置账号统一手机号 `13810266176`、全部学生统一邮箱 `yangchangle@stu.zzu.edu.cn`，管理员支持临时指定 11 位实发手机号与自定义短信，站员按最小权限锁定仅向收件学生预留手机号按标准模板重发，学生端严格按 `student_id` 隔离查阅短信发送记录并一键打开取件凭证，密钥仅由环境变量或本机私有文件加载，严禁入库。
- **并发一致性防线**：数据库层通过可空唯一列（`live_slot`、`live_code`）与双向 `CHECK` 约束保证在库唯一性与历史记录留存；写事务在 `READ COMMITTED` 下锁定单行协调锁 `station_lock` 串行化选位与核销，读快照在 `REPEATABLE READ` 下免锁并发读取。
- **非阻塞桌面交互**：Swing 客户端全部数据库读写通过 `SwingWorker` 后台执行并拦截重复点击，同时支持 `< 960px` 窄屏自动切换顶部导航菜单与 RFC-4180 UTF-8 CSV 导出。
- **QQ 邮箱临期异步提醒与验证码认证闭环**：统一由 `1265466664@qq.com` 经纯 JDK `SSLSocket`（`smtp.qq.com:465` 隐式 TLS / `587` STARTTLS）发送 HTML+纯文本双视图到期提醒与 6 位一次性验证码；后台采用 `ExpiryReminderEngine`（有界 64 容量 `synchronized + while + wait()/notifyAll()` 生产者-消费者管程）+ `email_reminders.dedupe_key` 幂等去重，以及 `EmailVerificationService`（学生自助注册与邮箱找回密码，5 分钟 TTL、60 秒冷却、5 次输错销毁、固定 `STUDENT` 角色防提权、重置后立即踢出旧会话），授权码仅从环境变量或本地私有配置读取，不入库不进代码。

---

## 系统架构与核心设计

| 系统整体架构 | Swing 与 Web 双端共享核心及回调解耦 |
| :---: | :---: |
| ![系统整体架构](docs/images/arch_system.png) | ![双端共享核心](docs/images/arch_dual_client.png) |

| 业务层策略模式与装饰器 UML 类图 | 数据库 ER 图（可空唯一列与协调锁） |
| :---: | :---: |
| ![策略模式 UML](docs/images/uml_strategy.png) | ![数据库 ER 图](docs/images/db_er.png) |

<details>
<summary>展开更多架构与交互设计图（领域模型 UML / 表现层 UML / 代取泳道图 / 并发入库时序图）</summary>

| 领域模型 UML 类图（基础 7 类，现已扩展至 26 个不可变 `record`） | 表现层组件与模板方法图表 UML 类图 |
| :---: | :---: |
| ![领域模型 UML](docs/images/uml_domain.png) | ![表现层 UML](docs/images/uml_gui.png) |

| 委托代取与动态换码跨角色泳道图 | 并发入库与排他行锁串行化时序图 |
| :---: | :---: |
| ![代取核验泳道图](docs/images/swimlane_delegation.png) | ![并发入库时序图](docs/images/seq_concurrency.png) |

</details>

完整分层边界、对象建模与数据库不变量说明见 [架构与面向对象设计](docs/architecture.md)。

---

## 性能基准与实测图表

项目在本地 H2 与远程 MySQL 8.0 上完成了 6 组定量基准测试（原始 CSV / JSON 数据位于 [`bench_data/`](bench_data/)，完整实验表格与分析见 [`docs/benchmarks.md`](docs/benchmarks.md)）：

| 1–32 线程并发压测吞吐与尾延迟曲线 | MySQL 8.0 排他行锁竞争甘特追踪 |
| :---: | :---: |
| ![并发压测曲线](docs/images/bench_throughput.png) | ![排他行锁甘特图](docs/images/bench_lock_gantt.png) |

| 60 Hz EDT 界面异步响应实测 | 云地双库延迟拆解与连接复用对比 |
| :---: | :---: |
| ![EDT 异步探针](docs/images/bench_edt_probe.png) | ![云地双库对比](docs/images/bench_cloud_local.png) |

| `Exp 6` 纯 JDK 连接池与 9 组复合索引定量实测加速（`v9/v10`） |
| :---: |
| ![纯 JDK 连接池与 9 组复合索引定量实测](docs/images/bench_v10_pool_index.png) |

<details>
<summary>展开算法对照曲线（最小负载选位均衡 / 超期阶梯封顶计费）</summary>

| 最小负载选位 vs 顺序分配对比 | 超期阶梯计费及封顶装饰器对比曲线 |
| :---: | :---: |
| ![选位负载均衡曲线](docs/images/bench_slot_balance.png) | ![超期计费对比曲线](docs/images/bench_fee_curve.png) |

</details>

- **自动化覆盖**：`StationTest` **303/303** 项核心断言 + `WebServerTest` **14/14** 项本地 `127.0.0.1` 真实 HTTP 端到端集成断言（总计 **317 项断言**，覆盖双线程 `CyclicBarrier` 并发抢位/核销、10 线程公开广场抢单、环回 SMTP/支付宝 RSA2/阿里云 `HMAC-SHA1` 短信网关、个人收款码防撞单 + Webhook + 429 频控 + 重置保留、站员财务隔离、`v9/v10` 跨终端 `pw_version` 吊销、异步自动发信、`LoginGuard` 防爆破、连接池复用与 9 组复合索引全链 `v1 → v10` 迁移），每次推送由 GitHub Actions 自动验证。
- **纯 JDK 连接池与复合索引实测（`Exp 6`）**：在 1–16 线程并发压测下，自研纯 JDK 连接池复用率达 **96.7%–99.4%**，吞吐由短连接的 `2,652.6 ops/s` 跃升至 **17,046.0 ops/s**（**6.43×**），P95 尾延迟由 `11.22 ms` 降至 **1.08 ms**（降低 **10.37×**）；5,196 包裹 + 5,000 日志样本上 9 组复合索引使 6 类高频 SQL 中位耗时加速 **1.31×–3.39×**。
- **并发压测（1–32 线程）**：32 线程纯读快照吞吐达 **2,662.2 ops/s**，纯写事务在单行协调锁串行化下稳定在均值 **2,379.2 ops/s**（18 组 3,734 笔事务 0 错误）；2–32 线程共 **100 轮** 热点抢位与同单并发核销全部唯一胜出、0 双分配。
- **云端行锁交棒**：远程 MySQL 8.0 上 6 条并发写事务交棒间隙为 **0.06–0.09 ms**，冲突核销约 `167.3 ms` 快速回滚让锁，2 条只读快照并发穿透写锁期完成读取。
- **界面异步响应（60 Hz EDT 探针）**：`SwingWorker` 异步化将 EDT 峰值阻塞由同步调用的 **2,081.6 ms** 降至 **3.16 ms**（降幅约 **659 倍**），716 帧采样 100% 落在 `16.67 ms` 帧预算内。
- **云端连接复用**：长连接复用相比短连接消除了建连握手开销，使云端 `login()` / `checkout()` / `load()` 平均耗时分别降低 **37.9%** / **33.6%** / **27.5%**。

---

## 快速开始

环境要求：**JDK 17 及以上**（项目已自带 `lib/` 下的 FlatLaf、H2、MySQL Connector/J，无需 Maven/Gradle 联网拉取依赖）。

```bash
git clone https://github.com/yangchanglele/campus-express-station-java.git
cd campus-express-station-java
```

### 1. 运行 Swing 桌面端（默认本地嵌入式 H2）

首次启动会自动建表并写入 196 条演示台账，数据持久化于本地 `data/` 目录。

**Windows**

```bat
Build.cmd
Run.cmd
```

**macOS / Linux**

```bash
./scripts/build.sh
./scripts/run.sh
```

### 2. 运行自动化测试

包含 `StationTest`（303 项核心业务、三端角色闭环、代取安全交接与拍照留证、离线二维码合单核销、逆向退件/破损挂起/滞留清架、早高峰批量入库与贴纸、公开代取广场 10 线程并发抢单与信用体系、在线寄件/校园钱包/支付宝沙箱 RSA2 环回幂等、个人收款码自动核验与防撞单、多通道手机短信阿里云号码认证 `SendSmsVerifyCode` / `SendSms` / HTTP-Spug 环回、站员最小权限财务内控隔离、异步邮箱提醒与验证码认证，以及 `v9/v10` 登录防爆破/跨终端改密 `pw_version` 吊销/尾号 4 位聚合/批量催取/纯 JDK 连接池与 9 组复合索引断言）、`WebServerTest`（14 项端到端 HTTP 集成断言）与 `GuiTest`（四角色 Swing 界面全链路回归）。

```bat
:: Windows
Test.cmd
```

```bash
# macOS / Linux（无图形界面环境可加 --headless 仅跑核心断言）
./scripts/test.sh
./scripts/test.sh --headless
```

### 3. 启动本地 Web 工作台

启动后浏览器访问 `http://127.0.0.1:18960/`。

```bat
:: Windows
web-workbench\RunWeb.cmd
```

```bash
# macOS / Linux
./scripts/run-web.sh
```

### 4. 连接云端 MySQL 8.0（可选）

使用 `--cloud` 参数启动会弹出连接配置对话框（或直接读取环境变量 `STATION_DB_HOST`、`STATION_DB_PORT`、`STATION_DB_USER`、`STATION_DB_PASSWORD`），默认开启 `VERIFY_IDENTITY` TLS 校验；若目标库 `campus_station_oo` 尚不存在（MySQL 错误码 `1049`），程序会自动创建并初始化表结构。

```bat
:: Windows
Cloud.cmd
```

```bash
# macOS / Linux
./scripts/run.sh --cloud
```

---

## 预置演示账号

| 角色 | 账号 | 密码 | 权限说明 |
| :--- | :--- | :--- | :--- |
| 管理员 | `admin` | `Admin123` | 全站台账、钱包收银/充值/退款、超期费减免、代取纠纷仲裁、全站公告、72h 清架、三方网关配置与基础资料维护 |
| 站员 | `staff` | `Staff123` | 最小权限一线柜台：包裹入出库核销、寄件验视称重与揽收、破损/退件处置、一对一定向通知与预留手机号模板催取（与财务收银隔离） |
| 学生（收件人） | `20250001` | `Student123` | 查看本人待取/历史包裹与取件码，发起、改派或撤销代取委托 |
| 学生（代取人） | `20250002` | `Student123` | 查看受托代取任务及当前有效 6 位取件码 |

---

## 文档导航

| 文档 | 内容 |
| :--- | :--- |
| [架构与面向对象设计](docs/architecture.md) | 分层依赖边界、双端共享核心、领域模型与策略 UML、ER 图与并发控制时序 |
| [性能基准与实证分析](docs/benchmarks.md) | 选位负载均衡、计费封顶曲线、32 线程压测、行锁甘特追踪、EDT 探针与云地延迟拆解 |
| [全功能界面预览](docs/screenshots.md) | 桌面端与 Web 端全角色页面截图与窄屏响应式展示 |
| [当前功能结构图（一页 PDF）](docs/feature-map.pdf) | 一页 A4 横向全功能速览图（涵盖 `v1 → v10` 五大业务支柱、性能安全基建、站员最小权限分工与在线入口） |
| [完整系统设计文档（PDF）](docs/system-design-report.pdf) | 需求建模、核心算法伪代码、一致性论证与实验记录全文 |
| [基准实验原始数据](bench_data/README.md) | 6 组实验的 CSV / JSON 原始记录说明与校验清单 |
| [第三方依赖说明](lib/README.md) | FlatLaf、H2、MySQL Connector/J 与内嵌字体清单及开源许可 |

---

## 目录结构

```text
campus-express-station-java/
├── src/station/                 # 桌面端与共享核心源码（38 个 Java 17 源文件，含纯 JDK 连接池与模块化协作器）
├── test/station/                # StationTest（303 项核心断言）与 GuiTest（Swing 四角色回归）
├── web-workbench/               # 模块化 Web 工作台（WebServer/WebJson/WebHttp + WebServerTest 14 项 HTTP 断言 + js/core.js & charts.js）
├── scripts/                     # macOS / Linux 编译、测试与启动脚本
├── lib/                         # 运行期 JAR 依赖及开源许可说明
├── docs/                        # 架构、性能基准、界面预览文档、图集及系统设计 PDF
├── bench_data/                  # 5 组实测性能原始 CSV / JSON 数据集
├── screenshots/                 # 桌面端与 Web 端界面截图
├── .github/workflows/ci.yml     # GitHub Actions 自动化编译与核心测试工作流
├── Build.cmd / Run.cmd          # Windows 编译与本地 H2 启动脚本
├── Test.cmd / Cloud.cmd         # Windows 自动化测试与云端 MySQL 启动脚本
└── LICENSE                      # MIT License
```

---

## License

本项目基于 [MIT License](LICENSE) 开源。第三方库与内嵌字体的许可信息详见 [lib/README.md](lib/README.md)。
