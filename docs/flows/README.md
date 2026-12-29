# 六幅链路图

[回到首页](../../README.md) · [系统设计报告](../system-design-report.pdf) · [一页功能图](../feature-map.pdf) · [接口与数据约束](../architecture.md)

读图时沿黑色箭头向下看。并行的列代表不同处理路径，分叉处的文字给出条件。浅色填充用于分组，节点标题和连线在黑白打印时仍保留含义。

表中页码按报告右下角的印刷页码标注。封面、目录、摘要各占一页，按文件顺序跳转时要再加 3。例如，正文第 5 页是文件的第 8 页。报告目录下方也可直接点选这六张图。

| 业务问题 | 图纸 | 可继续核对的源码 |
| --- | --- | --- |
| 两个客户端怎样共用一套业务规则 | 第 5 页 · [架构 PNG](architecture.png) · [PDF](architecture.pdf) · [SVG](architecture.svg) | [服务](../../src/station/StationService.java) · [数据访问](../../src/station/Db.java) |
| 为什么短信失败后仍能查到入库记录 | 第 81 页 · [邮件与短信 PNG](reminders.png) · [PDF](reminders.pdf) · [SVG](reminders.svg) | [发信队列](../../src/station/ExpiryReminderEngine.java) · [短信网关](../../src/station/MultiChannelSmsGateway.java) |
| 学生付款后由谁增加余额 | 第 102 页 · [自动充值 PNG](recharge.png) · [PDF](recharge.pdf) · [SVG](recharge.svg) | [回调入口](../../web-workbench/src/station/WebServer.java#L1220-L1263) · [结算事务](../../src/station/StationService.java#L3531-L3551) |
| 为什么提交成功后仍要刷新页面 | 第 45 页 · [双端界面 PNG](clients.png) · [PDF](clients.pdf) · [SVG](clients.svg) | [Swing 调度](../../src/station/StationFrame.java#L246-L305) · [Web 版本检查](../../web-workbench/web/app.js#L86-L113) |
| 哪个动作释放货位，哪个动作结束交接 | 第 89 页 · [代取交接 PNG](delegation.png) · [PDF](delegation.pdf) · [SVG](delegation.svg) | [接单与退回](../../src/station/StationService.java#L1104-L1158) · [申诉](../../src/station/StationService.java#L1431-L1443) |
| 哪些字段只在业务进行期间占用 | 第 25 页 · [数据约束 PNG](storage.png) · [PDF](storage.pdf) · [SVG](storage.svg) | [建表与升级](../../src/station/Bootstrap.java) · [数据映射](../../src/station/StationMappers.java) |

## 读图时容易漏掉的条件

- **架构和界面**。桌面端直连服务，Web 端通过 HTTP。默认本地库分开，只有显式配置同一数据源才共用台账。版本轮询只比较当前 Web 实例的计数。
- **提醒**。自动扫描要检查成功记录，手动催取可以重发。入队也可能因队列满而等待。SMTP 或短信网关的响应只代表上游处理结果。
- **充值**。中列才是自动核验。左列查询进度，右列供站长人工核对。邮件链接的有效期和订单的有效期分别判断。金额匹配无法识别所有跨订单延迟通知。
- **代取**。出库前，受托人接单前后都能退回，收件人也可撤回或改派。图中绕过“提交送达凭证”的线，表示收件人拿到包裹后可以直接签收。若已上传照片但找不到包裹，仍可在签收前申诉。
- **存储**。按职责排列的表组之间没有箭头，关联方向请看[实体关系图](../images/db_er.png)。

## 选用文件

PNG 适合网页快速阅读。报告使用嵌入字体的矢量 PDF，放大或打印时优先使用。SVG 保留文字与图形对象，修改前安装仓库中的[霞鹜文楷](../../src/station/assets/LXGWWenKai-Regular.ttf)，避免字体替换改变字宽。可查看[六张图的字号、路由与字体检查记录](audit.json)。重绘脚本、所需工具与检查办法见[维护指南](../maintenance.md)。
