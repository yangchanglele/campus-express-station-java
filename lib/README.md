# Third-Party Dependencies & Assets

This project deliberately keeps runtime dependencies minimal and self-contained. All JARs in `lib/` are loaded directly via the standard Java classpath (JDK 17+ required).

| Component | Version | Purpose | License |
| :--- | :--- | :--- | :--- |
| [FlatLaf](https://github.com/JFormDesigner/FlatLaf) | 3.5.4 | Modern Swing Look and Feel | Apache-2.0 (`flatlaf-3.5.4-LICENSE.txt`) |
| [H2 Database Engine](https://h2database.com/) | 2.3.232 | Zero-config embedded database (MySQL compatibility mode) & in-memory testing | MPL-2.0 / EPL-1.0 |
| [MySQL Connector/J](https://github.com/mysql/mysql-connector-j) | 8.4.0 | JDBC driver for MySQL 8.0 | GPL-2.0 with FOSS Exception (`mysql-connector-j-8.4.0-LICENSE.txt`) |
| [LXGW WenKai](https://github.com/lxgw/LxgwWenKai) | — | Bundled Chinese typography (`src/station/assets/*.ttf`, `web-workbench/web/fonts/*.woff`) | SIL Open Font License 1.1 |
