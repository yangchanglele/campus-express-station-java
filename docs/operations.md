# 运行与配置

[首页与演示账号](../README.md) · [六幅链路图](flows/README.md) · [验证与打包](maintenance.md)

## 第一次在 Windows 上运行

1. 将压缩包完整解压到一个可写的本地文件夹。不要在压缩软件的预览窗口里直接运行。
2. 双击 `Check.cmd`。第一次会初始化本地 H2 数据库。新库显示 196 件包裹，重开时显示的是实际件数。
3. 双击 `Run.cmd`。使用登录页的预置账号体验 Swing，退出时关闭主窗口。浏览器版用 `RunWeb.cmd`，终端提示启动成功后再打开 [本机地址](http://127.0.0.1:18960/)，按 Ctrl+C 停止。
4. 需要验证时运行 `Test.cmd`，期间让测试窗口自行完成操作。只运行后台测试可在命令提示符执行 `Test.cmd --headless`。

| 来源 | 准备工作 | 编译与启动 |
| --- | --- | --- |
| Windows x64 离线包 | 自带裁剪后的 Java 17 运行时、类文件、字体和依赖 | 可直接运行、测试。更改源码后需完整 JDK |
| [GitHub 源码 ZIP](https://github.com/yangchanglele/campus-express-station-java/archive/refs/heads/main.zip) 或 Git 克隆 | 安装 JDK 17，确认 `java -version` 和 `javac -version` 可用 | 运行 `Build.cmd` 或 `bash scripts/build.sh`，更改源码后重新编译 |

[Windows 启动脚本](../scripts/java-env.cmd) 依次检查随包运行时、`JAVA_HOME` 与 `PATH`，只改变当前进程。离线包内置的运行时不含 `javac`，编译器单独查找。首次自检会写入数据文件，请预留磁盘空间。

### 数据保存在何处

| Windows 本地入口 | 教学数据库 | 组件设置目录 |
| --- | --- | --- |
| `Check.cmd`、`Run.cmd` | `data/station.mv.db` | `data/settings/` |
| `RunWeb.cmd` | `web-workbench/data/station.mv.db` | `web-workbench/data/settings/` |

Windows 本地入口会隔离外部 `STATION_*` 和 Java 选项。通过本地管理界面另行保存的设置仍会在本目录内生效。云端入口和直接启动的 Java 进程使用其各自的环境及用户目录。不要把运行后的数据目录、个人配置或真实照片提交到仓库。

在同一目录再次自检不会重置已录入的包裹。备份前退出应用并停止 Web 服务，将对应的完整数据目录复制到私有位置。需要全新演示时，另解压一份原始离线包即可。

## 共用 MySQL 台账

只有要让两端同时读写同一批数据时才需要这一步。不要让两个进程直接打开同一个 H2 文件。先备份目标数据，选择独立的教学实例。程序可能自动创建表、升级结构和写入演示数据。

| 参数 | Swing 云端 | Web 服务 |
| --- | --- | --- |
| 启动入口 | [Cloud.cmd](../Cloud.cmd)，或 `bash scripts/run.sh --cloud` | [WebServer](../web-workbench/src/station/WebServer.java#L123-L163) 直接启动，或 `bash scripts/run-web.sh --cloud` |
| 主机、端口、账号 | `STATION_DB_HOST`、`STATION_DB_PORT`、`STATION_DB_USER` | 同左。若提供 `STATION_DB_URL`，直接使用该 JDBC 地址 |
| 密码变量 | `STATION_DB_PASSWORD`，未提供时显示配置窗口 | `STATION_DB_PASS` |
| 库名 | 固定 `campus_station_oo`，仅在错误码 1049 时尝试建库 | `STATION_DB_NAME`，默认同左，需事先建库 |
| 连接选项 | 默认 `VERIFY_IDENTITY` | 拼接 JDBC 地址时默认为 `PREFERRED`。有可信证书时指定 `STATION_DB_SSL_MODE=VERIFY_IDENTITY`，自定义 URL 需自行指定连接参数 |
| 教学数据 | 新库初始化时写入 | 远程新库需要示例数据时设 `STATION_SEED_DEMO=true`，本地 H2 默认初始化 |

已通过进程环境提供数据库变量时，可在 Windows 项目根目录启动 Web。以下命令不会把数据库口令写入脚本。

```bat
set "STATION_WEB_ROOT=web-workbench\web"
set "STATION_DATA_DIR=web-workbench\data"
set "STATION_HTTP_HOST=127.0.0.1"
set "STATION_HTTP_PORT=18960"
java -Dfile.encoding=UTF-8 -cp "classes;src;lib\*" station.WebServer --cloud
```

如只使用离线包内置 Java，将末行开头的 `java` 换成 `runtime\bin\java.exe`。两端连接同一库后，使用虚构运单在一端入库，在另一端手动刷新。Web 的版本号属于当前服务实例，不能保证检测到其他进程的每次写入。

## 邮箱、短信与账号验证

全新离线包无需联网开通这些通道。需要联调时使用自己控制的隔离库和测试收件人。先核对收件地址与号码，不要直接给示例联系人群发。

| 设置 | 作用 | 实现 |
| --- | --- | --- |
| `STATION_SMTP_HOST`、`STATION_SMTP_PORT`、`STATION_SMTP_USER`、`STATION_SMTP_PASS`、`STATION_SMTP_FROM` | 发信账号、授权码与发件地址。QQ 邮箱默认使用 465 端口 | [MailConfig](../src/station/MailConfig.java) · [SMTP 传输](../src/station/QqSmtpTransport.java#L54-L90) |
| `STATION_SMTP_AUTO`、`STATION_SMTP_INTERVAL_SEC`、`STATION_SMTP_LEAD_HOURS` | 巡检默认关闭。启用后默认每 60 秒检查，提前 2 小时提醒 | [发信队列](../src/station/ExpiryReminderEngine.java) |
| `STATION_SMS_PROVIDER`、`STATION_SMS_SIGN_NAME`、`STATION_SMS_AUTO_ON_RECEIVE` | 选择 `ALIYUN` 或 `HTTP_WEBHOOK`。入库触发默认为 `true`，未配通道凭据时记录跳过。配置有效网关后入库即会尝试发送，联调前可先设为 `false` | [SmsConfig](../src/station/SmsConfig.java) |
| `STATION_SMS_WEBHOOK_URL`、`STATION_SMS_WEBHOOK_TOKEN` | 仅用于自备 HTTP 短信网关 | [通道适配](../src/station/MultiChannelSmsGateway.java) |

- 邮件先排队，再由投递线程发送。队列已满时，入队本身也会等待。单封 30 秒、批量 45 秒的等待从入队完成后算起。超时先查 `email_reminders`，不能把超时直接当成失败。
- 短信在写锁以外逐条调用网关。出现错误时先查 `sms_logs`，无需重新入库。
- 注册验证码与密码找回另走 [EmailVerificationService](../src/station/EmailVerificationService.java)。验证码有效 5 分钟，60 秒后可重发，连续 5 次校验失败后失效。

<a id="recharge"></a>
## 个人码自动充值

[充值链路图](flows/recharge.pdf) 中间一列表示自动确认。两侧分别是浏览器查状态与人工核准。**默认运行包没有真实收款码、转发设备、商户凭据或付款授权。**

1. 管理员在自有测试环境配置个人收款码。收款码图片保存于数据库的 `station_qr_assets`，与回调设置分开。
2. 配置 `STATION_PERSONAL_PAY_TOKEN` 和 `STATION_PERSONAL_PAY_BASE_URL`，默认基地址只指向本机 `http://127.0.0.1:18960`。接入手机转发时须改成自己控制的 Web 服务 HTTPS 地址。公开镜像使用独立演示库，不接收付款回调，不发送外部邮件或短信。有效期 `STATION_PERSONAL_PAY_EXPIRE_MIN` 允许 2 至 30 分钟，默认 5 分钟。请勿在公开演示站配置真实支付信息。
3. 由收款设备向本部署的 `POST /api/pay/personal/callback` 转发收款通知。转发器是外部组件，支持的鉴权及请求字段以[回调处理程序](../web-workbench/src/station/WebServer.java#L1220-L1263)和[配置类](../src/station/PersonalPayConfig.java)为准。只安装桌面程序或刷新收银台不会产生到账通知。
4. 同渠道应付金额被占用时，从申请额起按减 1 分、加 1 分、减 2 分、加 2 分的顺序寻找可用金额，最大偏移 30 分。每笔申请与应付额都在 1 至 200000 分以内。没有可用金额时应稍后再试。
5. 需要站长人工核对时，可配置 `STATION_PERSONAL_PAY_OWNER_EMAIL` 并启用 `STATION_PERSONAL_PAY_AUTO_EMAIL`，同时准备发信通道。站长核准链接签名有效 10 分钟，GET 仅预览，POST 才确认。也可由管理员在台账确认待支付单。

| 现象 | 应核对的内容 |
| --- | --- |
| 收银台一直显示待支付 | 确认通知是否到达本部署，渠道和金额是否能唯一匹配，订单是否已被清理。不要再次转账 |
| 订单已付但页面没变化 | 按单号重查支付状态、钱包流水与余额。查询不会再次入账 |
| 订单过期后才收到通知 | 对照收款平台原始流水人工核对。金额占位可能已被另一笔订单复用，同单条件更新不能排除此类误配 |
| 邮件打开时未入账 | 预览不修改订单。核实实际收款、学生、订单和有效状态后再决定是否确认 |

个人收款通知匹配适用于教学演示。它和[支付宝沙箱](../src/station/AlipaySandboxGateway.java)是两条独立通道。无需真实资金即可运行 [W09、W10](../web-workbench/test/station/WebServerTest.java#L164-L205) 及[服务层余额检查](../test/station/StationTest.java#L1975-L1993)。

## 常见启动问题

| 现象 | 排查办法 |
| --- | --- |
| 找不到 Java 或 JAR | 确认已完整解压。源码版检查 JDK 17，离线版检查 `runtime/bin/java.exe` 和 `lib/` |
| 提示数据库已在使用 | 关闭同一目录下已打开的 Swing 实例，再运行自检。不要删除正在使用的数据文件 |
| 18960 端口被占用 | 先检查是否已有本项目服务。需要不同端口时改用直接启动方式并设置 `STATION_HTTP_PORT` |
| 页面与代码不同步 | 重新编译后重启对应进程，浏览器重新加载页面。先确认打开的是本机地址还是共享演示站 |
| 新增运单在另一端找不到 | 检查当前数据源。默认两份 H2 数据彼此独立，双端共享需使用同一 MySQL 实例和库名 |
