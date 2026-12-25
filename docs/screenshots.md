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

[返回项目首页](../README.md)
