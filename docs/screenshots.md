# 双端界面操作索引

[返回首页](../README.md) · [实现方案图](flows/clients.pdf) · [运行方式](operations.md)

以下界面取自课程项目各阶段的运行记录。部分图片仅展示当前对话框，地址、账号资料和通道设置中的联系方式已做遮盖。不同批次的时间、数据量、演示余额和页面名称可能不同。点击下表中的操作名称查看原图。

## 桌面值班

[![Swing 包裹台账](../screenshots/workbench.png)](../screenshots/workbench.png)

| 在哪一步 | 查看什么 |
| --- | --- |
| 进入工作台 | [校园背景与登录卡](../screenshots/login.png) · [窄窗的导航入口](../screenshots/narrow.png) |
| 查找、核验和结算 | [包裹台账](../screenshots/workbench.png) · [核销弹窗](../screenshots/checkout.png) · [超时预警](../screenshots/overdue.png) |
| 学生交接 | [本人包裹](../screenshots/student_parcels.png) · [代取任务](../screenshots/delegate.png) |
| 资料维护 | [货位占用](../screenshots/slots.png) · [快件类型与费率](../screenshots/kinds.png) |
| 事后复核 | [操作日志](../screenshots/events.png) · [入库趋势、滞留榜和利用率](../screenshots/analytics.png) |

工作区宽度小于 960 像素时，左侧导航切换为顶栏菜单。F5 刷新，Ctrl+F 聚焦检索框，站员和管理员可用 Ctrl+N 入库、Ctrl+K 快速核销。

## Web 站务与权限

[![浏览器站务台账与右上角的当前角色](../screenshots/web/workbench.png)](../screenshots/web/workbench.png)

| 操作 | 图片 |
| --- | --- |
| 身份验证 | [登录](../screenshots/web/login.png) · [学生注册](../screenshots/web/auth_register.png) · [找回密码](../screenshots/web/auth_reset.png) |
| 身份切换 | [管理员账号维护](../screenshots/web/role_admin_accounts.png) · [站员台账](../screenshots/web/rbac_staff_workbench.png) · [站员无权改短信配置](../screenshots/web/rbac_staff_sms_locked.png) |
| 入库与柜台 | [批量录入](../screenshots/web/batch_receive_intake.png) · [货架贴纸](../screenshots/web/shelf_labels_qr.png) · [核销](../screenshots/web/checkout.png) · [快捷查件](../screenshots/web/role_quick_checkout.png) |
| 凭证与合单 | [学生凭证](../screenshots/web/role_student_voucher.png) · [二维码](../screenshots/web/qr_student_voucher.png) · [合单核销](../screenshots/web/batch_qr_checkout.png) · [尾号查件](../screenshots/web/v9_phone_tail4_bundle.png) |
| 异常处理 | [破损凭证与处置](../screenshots/web/case_damage_resolve.png) · [拒收与退回](../screenshots/web/case_return_confirm.png) |
| 运营查看 | [预警](../screenshots/web/overdue.png) · [统计](../screenshots/web/analytics.png) · [批量选择](../screenshots/web/v9_overdue_batch_select.png) |

## 从邀请到交接

| 角色 | 如何看图 |
| --- | --- |
| 收件人 | [选择代取方式和地点](../screenshots/web/delegation_create.png)，邀请发出后可以撤回或改派 |
| 受托人 | [查看代取任务](../screenshots/web/student_delegate.png)，[主动接单](../screenshots/web/delegation_accept.png)后才能读取当前取件码 |
| 出库后 | 放到指定地点时，[上传送达照片](../screenshots/web/delegation_deliver_photo.png)，收件人[核对凭证并确认](../screenshots/web/delegation_confirm_proof.png) |
| 公开代取 | [广场接单](../screenshots/web/pool_marketplace_claim.png) · [信用记录](../screenshots/web/credit_portrait_leaderboard.png) |

## 邮件、短信和通知

[预警列表](../screenshots/web/mail_overdue.png) · [发信设置](../screenshots/web/mail_config.png) · [历史邮件样例](../screenshots/web/mail_received_mobile.png) · [短信通道](../screenshots/web/sms_admin_gateway.png) · [学生通知与发送记录](../screenshots/web/sms_student_inbox.png) · [定向通知](../screenshots/web/rbac_staff_directed_notice.png)

历史邮件样例用于说明正文包含哪些字段。当前环境是否启用发信，以及上游服务是否受理，需要分别检查配置和发送记录。

## 寄件、收款与手机端

[寄件申请](../screenshots/web/outbound_student_create.png) · [出站面单](../screenshots/web/outbound_waybill_qr.png) · [充值申请](../screenshots/web/wallet_recharge_qr.png) · [柜台账务](../screenshots/web/finance_counter_payments.png)

| [个人码收银台测试画面](../screenshots/web/personal_pay_cashier.png) | [模拟通知后的回显](../screenshots/web/personal_pay_success.png) |
| --- | --- |
| ![测试订单与系统核验码](../screenshots/web/personal_pay_cashier.png) | ![该测试订单的余额结果](../screenshots/web/personal_pay_success.png) |

图中没有配置站长收款码，展示的是系统订单核验码。请勿据图付款。个人码到账条件见[自动充值说明](operations.md#recharge)。

| [手机端包裹页](../screenshots/web/v10_mobile_student.png) | [手机端钱包](../screenshots/web/v10_mobile_wallet.png) |
| --- | --- |
| ![手机端学生包裹列表](../screenshots/web/v10_mobile_student.png) | ![手机端钱包与入账记录](../screenshots/web/v10_mobile_wallet.png) |
