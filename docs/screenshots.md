# 全功能界面预览

桌面端（Swing + FlatLaf）与在线 Web 端（JDK `HttpServer` + 原生前端）共享同一套业务服务、数据口径与高对比度视觉规范。

---

## 1. 登录与主工作台（双端对照）

| Swing 桌面端登录页 | 在线 Web 端登录页 |
| :---: | :---: |
| ![Swing 登录页](../screenshots/login.png) | ![Web 登录页](../screenshots/web/login.png) |

| Swing 桌面端包裹台账 | 在线 Web 端包裹台账 |
| :---: | :---: |
| ![Swing 包裹台账](../screenshots/workbench.png) | ![Web 包裹台账](../screenshots/web/workbench.png) |

---

## 2. 核验出库、超时预警与数据统计

| 双栏核验出库窗（桌面端） | 双栏核验出库窗（Web 端） |
| :---: | :---: |
| ![Swing 核验出库](../screenshots/checkout.png) | ![Web 核验出库](../screenshots/web/checkout.png) |

| 超时预警台账（桌面端） | 超时预警台账（Web 端） |
| :---: | :---: |
| ![Swing 超时预警](../screenshots/overdue.png) | ![Web 超时预警](../screenshots/web/overdue.png) |

| 三联统计分析图（桌面端） | 三联统计分析图（Web 端） |
| :---: | :---: |
| ![Swing 数据统计](../screenshots/analytics.png) | ![Web 数据统计](../screenshots/web/analytics.png) |

---

## 3. 学生端隔离视图与代取任务

学生账号仅可查看本人收件及受托代取的包裹记录，且无法访问站务管理页面或他人手机号。

| 学生端「我的包裹」（桌面端） | 学生端「代取任务」（桌面端） |
| :---: | :---: |
| ![Swing 学生包裹](../screenshots/student_parcels.png) | ![Swing 代取任务](../screenshots/delegate.png) |

| 学生端代取任务视图（Web 端） | 窄屏响应式布局（`< 960px` 折叠顶部导航） |
| :---: | :---: |
| ![Web 学生端](../screenshots/web/student_delegate.png) | ![Swing 窄屏布局](../screenshots/narrow.png) |

---

## 4. 基础资料维护与审计日志

| 货架管理台账 | 快件类型与超期收费标准 |
| :---: | :---: |
| ![Swing 货架管理](../screenshots/slots.png) | ![Swing 类型费率](../screenshots/kinds.png) |

| 全链路操作日志（支持 CSV 导出） |
| :---: |
| ![Swing 操作日志](../screenshots/events.png) |

---

## 5. QQ 邮箱到期异步提醒、学生验证码注册与移动端实收实景

统一经纯 JDK `SSLSocket`（`smtp.qq.com:465` 隐式 TLS / `587` STARTTLS）由 `1265466664@qq.com` 支撑三大业务场景：临期/超时包裹双视图 HTML 提醒卡（`ExpiryReminderEngine` 有界 64 容量 `wait()/notifyAll()` 管程队列，公网实测往返 `1547 ms`）、登录页「新同学自助注册」6 位邮箱验证码核验与「学生账号找回密码」（`EmailVerificationService` 防刷冷却与输错 5 次销毁）。

| 新同学自助注册模态窗（QQ 邮箱 6 位验证码核验） | 学生账号找回密码模态窗（重置后踢出旧会话） |
| :---: | :---: |
| ![新同学自助注册](../screenshots/web/auth_register.png) | ![学生账号找回密码](../screenshots/web/auth_reset.png) |

| 超时预警页 · 一键提醒与已配置通道状态栏 | QQ 邮箱提醒通道配置与测试弹窗 |
| :---: | :---: |
| ![QQ 邮箱预警页](../screenshots/web/mail_overdue.png) | ![QQ 邮箱配置弹窗](../screenshots/web/mail_config.png) |

| 移动端 QQ 邮箱实收取件提醒卡（运单 `ZZU2026122501` · 货位 `B-06` · 取件码 `321284`） |
| :---: |
| <img src="../screenshots/web/mail_received_mobile.png" alt="移动端 QQ 邮箱实收取件提醒卡" width="280"> |

---

## 6. 三端角色业务闭环与体验优化（学生 / 站员 / 管理员）

围绕校园驿站真实业务场景，对三类角色进行了双端一致的功能补全与体验升级：学生端新增大字号可复制「电子取件凭证卡」、个人 KPI 指标栏、自助资料维护及受托人「退回委托（自动换码）」；站员端新增 `Ctrl+K`「取件码极速核销」、高峰连录模式、出库学号一键快填、同类型原子「移库换位」与一对一定向通知；管理员端统一「账号管理（学生+站员）」、「批量增位」、全站群发公告并收紧财务收银、纠纷仲裁与三方网关配置权限。

| 站员/管理员 · `Ctrl+K` 取件码极速核销 | 管理员 · 学生与站员统一账号管理 |
| :---: | :---: |
| ![取件码极速核销](../screenshots/web/role_quick_checkout.png) | ![账号管理](../screenshots/web/role_admin_accounts.png) |

| 学生端 · 个人 KPI 看板与电子取件凭证卡 |
| :---: |
| ![学生电子取件凭证卡](../screenshots/web/role_student_voucher.png) |

---

## 7. 两阶段安全代取与“最后一公里”交接留证闭环

围绕校园代取场景中“选错学号误泄码”“代取后去向不明”“丢件破损难定责”三类真实痛点，系统在 `revision=3` 表结构下落地完整状态机（`PENDING_ACCEPT → ACCEPTED → PICKED → DELIVERED → CONFIRMED / DISPUTED → RESOLVED`）：发起委托须明确交付方式、放置地点与电话隐私授权；受托人接单前服务端严格隐藏 6 位取件码且禁止柜台核销；代取出库后自动签发仅收件人可见的 4 位当面交接码，放至指定地点则强制上传现场照片（后端魔数校验 + 512 KB 上限 + SHA-256 防篡改存证 + 四方 RBAC 隔离读图），收件人可看图确认收货或发起异常申诉交由驿站仲裁结案。

| 收件人 · 发起代取委托（约定地点、交付方式与电话授权） | 受托人 · 代取任务隐码与接单确认弹窗 |
| :---: | :---: |
| ![发起代取委托](../screenshots/web/delegation_create.png) | ![接受代取委托](../screenshots/web/delegation_accept.png) |

| 受托人 · 提交送达凭证（现场拍照留证 / 4 位交接码） | 收件人 · 查验现场照片存证与确认收货 / 异常申诉 |
| :---: | :---: |
| ![提交送达凭证](../screenshots/web/delegation_deliver_photo.png) | ![查验凭证并确认收货](../screenshots/web/delegation_confirm_proof.png) |

---

## 8. 离线取件二维码、同人多件原子打包核销与逆向异常件闭环

基于纯 JDK 17 零依赖 ISO/IEC 18004 标准二维码编码器（`QrCode.java`）与 `revision=4` 逆向/异常件工单表（`parcel_cases` / `parcel_case_photos`），打通高峰扫码合单与逆向退件/破损处置闭环：学生凭证卡离线输出标准黑白矢量 QR 码，柜台 `Ctrl+K` 扫码一扫即可自动聚合本人待取件与已接单代取件并在单笔排他事务内打包核销；站员发现破损件强制拍照挂起拦截出库，学生可在线看图转拒收或由站方验货解挂，管理员专属支持对超期满 72 小时的长期滞留件清架释位。

| 学生端 · 离线 ISO/IEC 18004 电子取件二维码凭证卡 | 站员端 · 扫码自动聚合多件（本人 + 代取）原子打包核销 |
| :---: | :---: |
| ![离线电子取件二维码](../screenshots/web/qr_student_voucher.png) | ![同人多件原子打包核销](../screenshots/web/batch_qr_checkout.png) |

| 站员端 · 破损异常件现场照片存证与解挂/退回处置 | 站员端 · 核验学生在线拒收退件并释放货位 |
| :---: | :---: |
| ![破损异常件处置](../screenshots/web/case_damage_resolve.png) | ![核验学生拒收退件](../screenshots/web/case_return_confirm.png) |

---

## 9. 早高峰批量入库、离线二维码货架贴纸与校内公开代取广场（`v5`）

针对早高峰快递车集中卸货与非熟人顺路代取两类高频校园需求，系统在 `revision=5` 下落地单事务多行批量入库（支持 CSV/TSV/空格分隔与中文类型映射，按 `LeastLoadedZone` 动态均衡分位，任一行错误整批回滚）、零外链 ISO/IEC 18004 离线二维码货架贴纸打印，以及隐私最小化校内公开代取广场（抢单前行锁防超卖、信用分 `< 60` 拦截抢单，抢单胜出自动转入两阶段拍照/验码交接闭环，并按履约结果动态记录不可篡改信用流水）。

| 站员端 · 早高峰批量入库上架（CSV 导入与单事务原子校验） | 站员端 · 离线 ISO/IEC 18004 二维码货架贴纸预览与打印 |
| :---: | :---: |
| ![早高峰批量入库](../screenshots/web/batch_receive_intake.png) | ![离线二维码货架贴纸](../screenshots/web/shelf_labels_qr.png) |

| 学生端 · 校内公开代取广场（隐私最小化 + 行锁并发抢单） | 学生端 · 代取信用画像（112 分金牌代取与审计流水） |
| :---: | :---: |
| ![公开代取广场抢单](../screenshots/web/pool_marketplace_claim.png) | ![学生代取信用画像](../screenshots/web/credit_portrait_leaderboard.png) |

---

## 10. 学生在线寄件、校园余额钱包与支付宝官方沙箱收银（`v6`）

围绕校园出站寄件与多渠道财务对账，系统在 `revision=6` 下落地对称阶梯运费策略（`ShippingFeePolicy`）、强制违禁品开箱验视与实称核价、纯 JDK 离线 100×150mm 热敏二维码电子面单、校园余额钱包（支持取件超期费扣款、寄件秒付、取消未揽收自动退款与不可篡改流水）、纯 JDK 17 支付宝官方沙箱 RSA2 网关（`precreate` / `query` / 异步回调幂等入账，未配密钥自动降级柜台审核二维码），以及管理员专属超期费减免与四联财务对账看板。

| 学生端 · 在线寄件预约下单与阶梯运费实时核价 | 管理员/学生端 · 离线 ISO/IEC 18004 二维码热敏寄件面单 |
| :---: | :---: |
| ![学生在线寄件](../screenshots/web/outbound_student_create.png) | ![离线热敏二维码面单](../screenshots/web/outbound_waybill_qr.png) |

| 学生端 · 校园余额钱包与扫码充值核验凭证弹窗 | 管理员端 · 钱包收银对账看板与支付宝沙箱配置入口 |
| :---: | :---: |
| ![校园钱包扫码充值](../screenshots/web/wallet_recharge_qr.png) | ![钱包收银对账看板](../screenshots/web/finance_counter_payments.png) |

---

## 11. 多通道真实手机短信网关与审计台账（`v7`）

在 `revision=7` 下新增 `sms_logs` 审计表与纯 JDK 零第三方 SDK 多通道真实短信网关（`SmsConfig` / `SmsTransport` / `MultiChannelSmsGateway`）：支持 **阿里云号码认证短信（`dypnsapi.aliyuncs.com` `SendSmsVerifyCode` 纯 JDK `HMAC-SHA1`）**、**阿里云普通 SMS（`dysmsapi`）** 与 **通用 HTTP / Spug Webhook**（未配网关凭据安全记录 `SKIPPED`，无伪造仿真收件箱）。演示库统一手机号 `13810266176` 与学生邮箱 `yangchangle@stu.zzu.edu.cn`；单件与批量入库可按配置在写锁外自动向收件人手机号发送取件码短信，学生端按学号严格隔离查阅短信发送记录并一键打开取件凭证，站员按最小权限仅限向收件人预留手机号按模板重发，管理员支持覆盖实测号码与自定义发送。

| 学生端 · 通知与手机短信发送记录（绑定 `13810266176` / `yangchangle@stu.zzu.edu.cn`） | 管理员端 · 短信审计台账与多通道网关配置弹窗（阿里云 / Spug） |
| :---: | :---: |
| ![学生端通知与短信记录](../screenshots/web/sms_student_inbox.png) | ![多通道短信网关配置](../screenshots/web/sms_admin_gateway.png) |

---

## 12. 个人支付宝 / 微信收款码收银台与自动回调秒到账（`v8`）

围绕个人免营业执照场景下的真实收款与类商业级丝滑充值体验，系统在 `revision=8` 下新增 `station_qr_assets` 收款码资产表与 `payment_orders(live_payable_key)` 第 6 处可空唯一列：管理员上传本人真实支付宝 / 微信收款码图片（魔数校验 + 1 MB 上限 + SHA-256 防篡改），支持 `¥0.01`（1 分钱实测）起充；并发下单在 5 分钟窗口内自动按分微调实付金额杜绝撞单，学生收银台每 2 秒静默轮询状态；站长 iPhone 可通过快捷指令 Webhook（`X-Callback-Token` / `HMAC-SHA256` 智能解析中文到账通知）或 QQ 邮箱 10 分钟一次性签名直链一键放行，学生端收银弹窗 2 秒内自动切换为绿卡「支付成功！校园余额已自动到账」。

| 学生端 · 在线收银台（精确到分防撞单 + 5:00 倒计时 + 2 秒自动轮询） | 回调触发后 · 2 秒自动切换支付成功回执（实时入账 + 流水号） |
| :---: | :---: |
| ![个人收款码在线收银台](../screenshots/web/personal_pay_cashier.png) | ![自动核验秒到账回执](../screenshots/web/personal_pay_success.png) |

---

## 13. 站员最小权限与财务内控隔离（`v8 · RBAC`）

严格落地“业务履约与财务收银职责分离”原则：站员（`STAFF`）登录后服务端快照自动裁剪全站 `payment_orders` 与 `wallet_ledger`，Swing/Web 侧栏彻底隐藏「收银」页与「待审收银」KPI，同时阻断三方网关配置读取、柜台充值/核验收款/取消支付单、自定义短信与手填陌生号码、全站群发公告、代取纠纷最终仲裁及已支付寄件单退款；站员一线柜台入出库、寄件验视称重、揽收、一对一定向通知及向预留手机号按模板重发短信全链路畅通无阻。

| 站员端 · 最小权限工作台（侧栏与 KPI 彻底隔离收银财务） | 站员端 · 短信重发锁定预留手机号（禁止手填陌生号码） |
| :---: | :---: |
| ![站员最小权限工作台](../screenshots/web/rbac_staff_workbench.png) | ![站员锁定预留手机号重发短信](../screenshots/web/rbac_staff_sms_locked.png) |

| 站员端 · 一对一定向站内通知（全站群发公告严格收归管理员） |
| :---: |
| ![站员定向站内通知](../screenshots/web/rbac_staff_directed_notice.png) |

---

## 14. 柜台提效、快递公司识别、手机尾号聚合与超期批量催取（`v9`）

在 `revision=9` 全面收口安全内控与性能基建（纯 JDK 连接池、9 组高频复合索引、纯 JDK GZIP、`Content-Security-Policy`、`LoginGuard` 登录防爆破、`STAFF` 零余额透出与审计脱敏、15 秒 `/api/version` 轻量自动同步及双端模块化拆分）的同时，围绕一线柜台高频取件与催取场景落地三项提效能力：自动识别快递公司并在台账与合单中显示品牌胶囊、`Ctrl+K` 直接输入 4 位手机尾号一键聚合本人件 + 已接单代取件（重尾号防歧义引导），以及超时预警页多选复选框批量发短信 / 批量发邮件催取。

| 站员端 · 超时预警多选勾选批量发短信 / 批量发邮件（含快递品牌胶囊） | 站员端 · `Ctrl+K` 扫码/学号/唯一尾号一键聚合多件包裹（零余额透出） |
| :---: | :---: |
| ![超期预警多选批量催取](../screenshots/web/v9_overdue_batch_select.png) | ![手机尾号 4 位聚合合单核销](../screenshots/web/v9_phone_tail4_bundle.png) |

---

## 15. iPhone 移动端无截断响应式适配（`v10` · `390×844` 2× 实测）

针对 iPhone 及小屏移动设备（`≤ 640px`）完成专项响应式打磨：取消表格右侧操作列吸顶以彻底杜绝遮挡左侧运单号与快递胶囊、优化学生钱包卡片纵向堆叠、收银台弹窗全宽自适应与底部安全区留白，并在真实 Let's Encrypt HTTPS 与严格 CSP 下实测零控制台报错、零水平溢出。

| iPhone 移动端 · 学生「我的包裹」（运单与快递胶囊完整清晰） | iPhone 移动端 · 校园钱包卡片与流水明细（全宽无溢出） |
| :---: | :---: |
| <img src="../screenshots/web/v10_mobile_student.png" alt="iPhone 学生端包裹台账" width="270"> | <img src="../screenshots/web/v10_mobile_wallet.png" alt="iPhone 学生端校园钱包" width="270"> |

---

[返回项目首页](../README.md)
