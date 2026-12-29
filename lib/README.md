# 第三方组件与字体

[返回项目](../README.md) · [构建与打包说明](../docs/maintenance.md)

编译与运行均使用 `lib/*`。仓库直接保存以下三个 JAR，无需在首次启动时下载依赖。

| 组件 | 在本项目中的用途 | 随附文件 |
| --- | --- | --- |
| [FlatLaf 3.5.4](https://github.com/JFormDesigner/FlatLaf) | Swing 外观 | [许可文本](flatlaf-3.5.4-LICENSE.txt) |
| [H2 2.3.232](https://github.com/h2database/h2database/tree/version-2.3.232) | 本地教学库与内存回归测试 | [许可文本](h2-2.3.232-LICENSE.txt) |
| [MySQL Connector/J 8.4.0](https://github.com/mysql/mysql-connector-j) | 远程 MySQL 数据库连接 | [许可文本](mysql-connector-j-8.4.0-LICENSE.txt) |
| [霞鹜文楷 1.330](https://github.com/lxgw/LxgwWenKai) | [桌面字体](../src/station/assets/LXGWWenKai-Regular.ttf) 与 [Web 子集](../web-workbench/web/fonts/LXGWWenKai-Regular-core.woff) | [SIL OFL 1.1](LXGWWenKai-OFL.txt) |

Windows 离线包另含 `jlink` 生成的 Java 17 运行时，相关声明位于运行包的 `runtime/legal/` 和运行时根目录。源码仓库不含这份运行时。校徽、院徽和校园图案用于原课程项目展示，复用时请核对各自来源。
