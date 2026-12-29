# 校园快递驿站 · 包裹管理与代取系统

[![CI](https://github.com/yangchanglele/campus-express-station-java/actions/workflows/ci.yml/badge.svg?branch=main)](https://github.com/yangchanglele/campus-express-station-java/actions/workflows/ci.yml)
[系统设计报告 PDF · 109 页](docs/system-design-report.pdf) · [一页功能图](docs/feature-map.pdf) · [六幅链路图](docs/flows/README.md) · [双端界面](docs/screenshots.md) · [运行与配置](docs/operations.md)

[仓库镜像](https://campus-express-station-java.pages.dev/yangchanglele/campus-express-station-java) · [在线演示](https://campus-express-station-java.pages.dev/express/) · [Windows x64 离线包](https://campus-express-station-java.pages.dev/downloads/campus-express-windows-x64.zip) · [SHA-256 校验清单](https://campus-express-station-java.pages.dev/downloads/SHA256SUMS.txt) · [备用镜像](https://campus-express.yangchanglele.workers.dev/yangchanglele/campus-express-station-java)

一件包裹可以由本人领取，也可以交给同学代取。这个项目把**柜台出库**和**收件人签收**分开记录。前者释放货位并结算保管费，后者才结束代取交接。沿着同一张运单，可以看到入库选位、取件码变更、提醒、费用、照片凭证和申诉各自落在哪一步。

Java 17 实现业务层，Swing 和浏览器共用同一套规则。初次启动使用本地 H2，演示库有 196 件包裹和 40 个货位。做双端联调时可改用同一个 MySQL 库。

[![Swing 管理员工作台，左侧按角色展示入口，中央按运单列出货位、滞留、费用和核销操作](screenshots/workbench.png)](docs/screenshots.md)

## 运行一个完整的代取流程

**Windows x64 离线包。** [直接下载 ZIP](https://campus-express-station-java.pages.dev/downloads/campus-express-windows-x64.zip)，解压到可写目录。包内已带 Java 运行时和编译好的程序。先双击 `Check.cmd` 自检，再用 `Run.cmd` 打开 Swing，或用 `RunWeb.cmd` 启动浏览器版，访问[本机工作台](http://127.0.0.1:18960/)。两个客户端默认分别建立 H2 教学库，请在同一端走完一次代取流程。

**在线体验。** [按四个角色试一次代取](https://campus-express-station-java.pages.dev/yangchanglele/campus-express-station-java/guide)。公开演示使用独立的共享教学库，请勿填写真实收件信息。短信、邮件和真实付款回调在公开演示中关闭，接入自己的服务前请阅读[配置说明](docs/operations.md)。

**核对版本。** [下载页](https://campus-express-station-java.pages.dev/yangchanglele/campus-express-station-java/downloads)标明离线包对应的提交，附校验方法。镜像网页可按提交浏览历史，镜像的 Git 克隆只包含已核验的发布快照。需要完整历史请从 GitHub 克隆。也可登录 GitHub，从[主分支的成功构建](https://github.com/yangchanglele/campus-express-station-java/actions/workflows/ci.yml?query=branch%3Amain+event%3Apush)下载保留 14 天的 `campus-express-windows-x64` 构建产物。

**[下载源码 ZIP](https://github.com/yangchanglele/campus-express-station-java/archive/refs/heads/main.zip) 或克隆仓库。** 源码版需要 JDK 17。仓库已含 [JDBC 驱动与界面依赖](lib/README.md)，首次启动可以自动编译。修改 Java 文件后手动重新构建。

```sh
git clone https://github.com/yangchanglele/campus-express-station-java.git
cd campus-express-station-java
```

| 用途 | Windows 命令提示符 | Linux / macOS 终端 |
| --- | --- | --- |
| 编译程序和测试 | `Build.cmd` | `bash scripts/build.sh` |
| 检查本地教学库 | `Check.cmd` | `bash scripts/run.sh --check` |
| 启动 Swing | `Run.cmd` | `bash scripts/run.sh` |
| 启动 Web | `RunWeb.cmd` | `bash scripts/run-web.sh` |
| 业务和 HTTP 回归 | `Test.cmd --headless` | `bash scripts/test.sh --headless` |
| 加测 Swing 窗口 | `Test.cmd` | `bash scripts/test.sh` |

在**同一个客户端**依次登录下面四个账号。两个本地入口默认各有自己的数据文件，演示中途换端会看不到刚录入的运单。

| 顺序 | 演示账号 | 口令 | 操作和预期结果 |
| --- | --- | --- | --- |
| 1 · 管理员 | `admin` | `Admin123` | 入库一件普通件，收件人选 `20250001`，记下运单和货位 |
| 2 · 收件人 | `20250001` | `Student123` | 对该件发起委托，选择 `20250002` 和当面交接 |
| 3 · 受托人 | `20250002` | `Student123` | 先看待接单任务，确认接单后再看六位取件码 |
| 4 · 站员 | `staff` | `Staff123` | 核对运单、取件码及实际取件人，核销后货位释放 |
| 5 · 双方交接 | 两名学生 | 同上 | 收件人查看四位交接码，受托人录入后完成签收 |

这是共享教学演示。请使用虚构数据，勿在公开演示站上传个人照片、配置真实网关或转账。需要自行配置时，先读[运行与配置说明](docs/operations.md)。

## 链路图索引

[整体数据流](#data-flow)　·　[邮件与短信](#notifications)　·　[自动充值](#recharge)　·　[双端界面](#clients)　·　[代取与数据库](#more-diagrams)

报告目录下方的六个图名可以直接点击。按下文顺序，四幅主图分别在正文第 5、81、102、45 页。也可[在线翻阅报告](https://campus-express-station-java.pages.dev/yangchanglele/campus-express-station-java/report)或[逐张查看链路图](https://campus-express-station-java.pages.dev/yangchanglele/campus-express-station-java/diagrams)。下文点图打开矢量 PDF，图后附有可编辑的 SVG。

<a id="data-flow"></a>

## 1　整体架构与数据流

[![Swing 和浏览器分别进入服务层，写事务锁定协调行，查询事务返回角色快照，JDBC 对接 H2 或 MySQL](docs/flows/architecture.png)](docs/flows/architecture.pdf)

**从站员点击入库开始。** Swing 将任务交给后台线程，浏览器则由 `WebServer` 解析请求。两端最终执行 [StationService.receive](src/station/StationService.java#L994-L1025)。服务复核身份、运单、收件人与快件类型，再由 [LeastLoadedZone](src/station/LeastLoadedZone.java) 比较各区占用率。平局时按货位编号选取。

**入库事务。** 写事务锁定 `station_lock` 中的第 1 行，保存货位、取件码和入库时的费率，同时写到站通知和操作日志。出库时释放 `live_slot` 与 `live_code`，历史货位仍可追溯。两个人争最后一个货位，后获锁的一方会重读占用情况。

**界面刷新。** [load](src/station/StationService.java#L439-L608) 在查询事务里按角色组装快照。学生只看到与本人相关的包裹，未接单的受托人看不到取件码，站员拿不到钱包流水和支付明细。查询无需先抢占业务写锁。

[放大 PDF](docs/flows/architecture.pdf) · [编辑 SVG](docs/flows/architecture.svg) · [19 张表与写入约束](docs/flows/storage.pdf) · [模型与并发时序](docs/architecture.md)

<a id="notifications"></a>

## 2　邮件与短信怎样发出

[![邮件由巡检或人工请求进入有界队列，短信于入库提交后或人工催取时逐件调用，两条通道分别记录结果](docs/flows/reminders.png)](docs/flows/reminders.pdf)

| 环节 | 邮件提醒 | 短信提醒 |
| --- | --- | --- |
| 谁发起 | 启用自动巡检后按时检查，或由站务人员单发、批量发送 | 入库触发默认开启，未配网关凭据时跳过。配置后在入库提交后发送，也可手动催取 |
| 在哪等 | [有界队列](src/station/ExpiryReminderEngine.java#L50-L87) 默认容纳 64 项，单个投递线程调用 SMTP。队满时先等空位。入队后，人工单发、批量发送分别最多等 30 秒、45 秒 | [通道选择](src/station/MultiChannelSmsGateway.java) 后逐件同步调用，网关响应慢会延迟返回，业务写锁已经释放 |
| 怎么查 | `email_reminders` 记录结果。自动巡检按包裹和阶段查看已有成功记录，人工仍可重发 | `sms_logs` 记录通道和处理结果。网关失败不会撤销已提交的入库 |

邮件服务器受理不等于收件人已读。若人工等待超时，先查记录再决定是否补发。注册和找回密码由 [EmailVerificationService](src/station/EmailVerificationService.java) 独立处理。

[放大 PDF](docs/flows/reminders.pdf) · [编辑 SVG](docs/flows/reminders.svg) · [巡检与投递](src/station/ExpiryReminderEngine.java#L252-L307) · [入库短信](src/station/StationService.java#L3454-L3491)

<a id="recharge"></a>

## 3　个人收款码如何自动充值

[![学生创建待付单，收款手机转发通知，服务核验交易并匹配订单，同一事务更新支付单、钱包与流水，浏览器查询结果](docs/flows/recharge.png)](docs/flows/recharge.pdf)

**自动入账需要收款设备转发通知。** 站长先配置收款码、通知转发和回调凭据。个人码模式依据转发内容匹配订单，不能替代支付机构出具的交易凭证。默认离线演示可通过测试验证整个流程，无需真实付款。

1. **申请。** `POST /api/wallet/recharge` [创建待付单](src/station/StationService.java#L2521-L2593)。申请额 `amount_cents` 决定钱包增加多少，收银台显示的应付额 `payable_cents` 用于匹配到账通知。同一渠道内，两个学生同时申请 10.00 元，首单可付 10.00 元，次单在 9.99 元空闲时显示 9.99 元。两人按显示金额付款并通过核验后，站方实收 19.99 元，两个钱包各增加 10.00 元。
2. **通知。** 收款设备向 `POST /api/pay/personal/callback` 转发通知。[服务端](src/station/StationService.java#L2828-L2863) 核验令牌或签名，清理过期占位，再按渠道和金额查找有效订单。渠道不明时要求该金额在全部候选中唯一。没有唯一结果就停止自动入账。
3. **结算。** [结算事务](src/station/StationService.java#L3531-L3551) 只允许待付单转为 `PAID`。释放金额占位、增加余额、登记流水、通知和日志一起提交。对同一笔已完成订单重复确认不会再次增加余额。
4. **回显。** [Web 收银台](web-workbench/web/app.js#L6019-L6038) 打开期间每 2 秒查询一次状态。查询可清理过期单，不能确认到账。无法自动核准时由管理员查账，备用邮件链接需先预览再点击确认。

默认锁定金额 5 分钟。金额释放后会被新订单重用，延迟通知可能指向另一笔订单。涉及真实资金时还需要支付机构的交易标识、对账与退款流程。详见[配置边界与异常处理](docs/operations.md#recharge)。

[放大 PDF](docs/flows/recharge.pdf) · [编辑 SVG](docs/flows/recharge.svg) · [金额分配](src/station/StationService.java#L2986-L2997) · [本机回调测试 W09 和 W10](web-workbench/test/station/WebServerTest.java#L164-L205)

<a id="clients"></a>

## 4　Swing 与 Web 界面实现

[![Swing 用 SwingWorker 更新组件，Web 用 fetch 取回快照并渲染，两个客户端共享服务和权限规则](docs/flows/clients.png)](docs/flows/clients.pdf)

**Swing。** [StationFrame](src/station/StationFrame.java#L246-L305) 用 `busy` 阻止重复提交，`SwingWorker` 在后台执行操作。回到事件线程时先核对会话代号 `epoch`。写入成功后重新查询，若查询失败，界面提示刷新，避免再次提交。工作区宽度小于 960 像素时，[侧栏收成菜单](src/station/StationFrame.java#L454-L466)。[表格](src/station/StationTable.java) 负责检索排序，[统计面板](src/station/AnalyticsPanel.java) 以 Java2D 绘制趋势、滞留时长与利用率。

**浏览器。** [app.js](web-workbench/web/app.js#L86-L113) 在页面可见、用户已登录、没有正在处理的操作或打开的对话框时，每 15 秒检查一次服务实例的版本号。版本增加后再取快照，建立索引并调用 [renderShell](web-workbench/web/app.js#L940)。[CSS](web-workbench/web/styles.css) 适配屏幕宽度，[charts.js](web-workbench/web/js/charts.js) 绘制统计图。另一进程直接写入同一 MySQL 库后，可手动刷新核对。

[放大 PDF](docs/flows/clients.pdf) · [编辑 SVG](docs/flows/clients.svg) · [登录、窄窗与移动端截图](docs/screenshots.md) · [前后端接口](web-workbench/src/station/WebServer.java)

<a id="more-diagrams"></a>

## 5　代取、数据约束与验证

<details>
<summary>代取交接状态图 · 何时换码，何时可以申诉</summary>

[![定向委托从待接单到出库，再分为照片和当面交接两条签收路径，异常情况可申诉](docs/flows/delegation.png)](docs/flows/delegation.pdf)

包裹还在驿站时，受托人可以拒绝邀请，也可以接单后退回。收件人可撤回或改派，旧取件码随之失效。包裹出库后，收件人可以直接确认收货。当面交接时，代取人也可输入收件人的四位交接码完成签收。按约定放置则必须提交现场照片。已经提交照片、收件人还没签收时，仍可申诉。

[编辑 SVG](docs/flows/delegation.svg) · [委托与接单](src/station/StationService.java#L1042-L1123) · [照片读取权限](src/station/StationService.java#L1515-L1535)

</details>

<details>
<summary>数据库结构图 · 19 张表如何配合</summary>

[![第 10 版结构中 18 张业务表按职责分组，另有一张事务协调与版本控制表](docs/flows/storage.png)](docs/flows/storage.pdf)

[Bootstrap](src/station/Bootstrap.java) 负责建表、迁移和索引。图按业务职责分组，表之间的关联见[实体关系图](docs/images/db_er.png)。[Db](src/station/Db.java) 最多缓存 16 个空闲连接，这个数字不限制同时工作的连接数。

[编辑 SVG](docs/flows/storage.svg) · [读写事务与权限](docs/architecture.md)

</details>

| 想核对的内容 | 从这里读起 |
| --- | --- |
| 入库、换码、重复核销与钱包余额 | [StationTest · 303 项断言](test/station/StationTest.java) |
| 角色越权、收款码读图、回调及限流 | [WebServerTest · 14 项 HTTP 集成断言](web-workbench/test/station/WebServerTest.java) |
| 真实桌面窗口的四账号操作 | [GuiTest · 入库至交接](test/station/GuiTest.java) |
| 数据库、网络等待和界面响应 | [六项实验与图表](docs/benchmarks.md) · [原始数据和校验值](bench_data/README.md) |
| 重新制图、检查链接和生成运行包 | [维护指南](docs/maintenance.md) · [持续集成](.github/workflows/ci.yml) |

项目代码的许可见 [LICENSE](LICENSE)。随附库、字体及运行时的说明见[第三方组件](lib/README.md)。
