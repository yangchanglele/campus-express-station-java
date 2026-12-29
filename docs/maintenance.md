# 文档、插图和运行包的维护

[回到项目](../README.md) · [运行与配置](operations.md) · [链路图册](flows/README.md) · [实验记录](../bench_data/README.md)

所有命令都从仓库根目录执行。日常编译用 JDK 17。文档检查和 Windows 打包只需要 Python 3.10 或更高版本的标准库。制图工具单独安装，不影响程序运行。

## 提交改动前

```sh
python scripts/verify_docs.py
git diff --check
```

[文档检查脚本](../scripts/verify_docs.py) 检查 Markdown 本地目标、文件名大小写、源码行号范围和页面锚点，核对六组链路图、功能图副本、报告文件与 13 份原始实验数据。它只检查外部网址的格式。发布后还要打开仓库首页、公开 PDF 和在线演示，确认能读到对应版本。

[报告检查脚本](../scripts/verify_report.py) 从第 II 页抽取六段摘要，保留标点与数学符号，去掉排版换行和空格后与原稿的 SHA-256 比对。再核查 12 章的顺序、书签、目录、页码、图表和代码编号，逐个核对首页与图册中标出的页码。只调整分页无需改动摘要校验值。遇到不一致时，先比对作者定稿和导出的 PDF，排查误改、缺字或公式抽取差异。公开前还要单独检查封面、页眉页脚、截图及 PDF 属性。

在独立的 Python 3.12 虚拟环境中可按 Linux CI 使用的版本复查。校对只读取 PDF 的文字、书签、链接和页面位置。安装 PyMuPDF 后，检查过程不访问网络。

```sh
python -m pip install PyMuPDF==1.26.7
python scripts/verify_report.py
```

| 改动 | 需要同步核对的地方 |
| --- | --- |
| 服务方法、事务或权限 | [数据流与约束](architecture.md)、[链路图册](flows/README.md)、首页源码行号。跳转到那一行，确认仍是所写的方法 |
| 通知或充值配置 | [运行与配置](operations.md)、提醒图与充值图。使用测试替身或本机回调，不向演示联系人发信、发短信或付款 |
| 功能入口和页面 | [一页功能图](feature-map.pdf)、[截图索引](screenshots.md)、Web 内置的功能图。截图先检查姓名、联系方式、二维码与回调凭据 |
| 实验指标 | [数据字典](../bench_data/README.md)、[图表与口径](benchmarks.md)。保留原始文件的字节与换行，新增批次另存 |
| [系统设计报告](system-design-report.pdf) | 公开封面、PDF 属性、页脚、书签、页内跳转与外链。课程署名版仅放在私有交付目录 |

## 重绘与核对插图

GitHub 首页显示 PNG，点图进入可放大的 PDF。需要改字或移动连线时，可直接用矢量编辑器打开 [SVG 源图](flows/README.md)，字体在 [assets](../src/station/assets)。PDF 已嵌入字体，适合打印。改过一份后要同步输出其余格式，用实际放置宽度复查线条、字号与箭头。

下面的命令供按原脚本生成图纸时使用。绘图和几何检查依赖外部工具包 `paper-figure-craft` 中的 `figure_core.py`、`audit_figure.py` 和配套字体。把 `KIT` 指向该工具包的 `scripts` 目录。仓库附带现成图纸，阅读时无需安装工具包。

```powershell
python -m pip install matplotlib numpy Pillow PyMuPDF fonttools
$KIT = "C:\tools\paper-figure-craft\scripts"
python scripts/draw_flows.py --kit "$KIT" --out build/flows
```

[制图脚本](../scripts/draw_flows.py) 以 168 mm 为图宽，生成六套图、路由坐标、彩色和灰度样张。先看 `*_pdf_preview.png` 与 `*_gray_preview.png`，再按手机宽度打开 `*_readme.png`。重点看邮件与短信有无串线、充值分支的“是 / 否”跟哪条箭头相邻、代取交接的分叉点是否明确。布局检查无法判断业务含义。

```powershell
python scripts/sync_figures.py --flows build/flows
python scripts/verify_docs.py
```

[同步脚本](../scripts/sync_figures.py) 核对 PDF 摘要和审核结果，再复制 PDF、可编辑 SVG 与网页预览，更新[六图检查记录](flows/audit.json)。只用 `--only recharge` 试绘一幅时，请先在单独目录预览，定稿时再完整生成六幅。

### 一页功能图

[功能图脚本](../scripts/build_feature_map.py) 读取仓库内字体，用 PyMuPDF 生成 A4 横版 PDF，同时更新网站副本。检查时将预览文件放进构建目录。

```powershell
python scripts/build_feature_map.py
New-Item -ItemType Directory -Force -Path build/feature | Out-Null
Copy-Item docs/feature-map.pdf build/feature/feature-map.pdf
python "$KIT/audit_figure.py" build/feature/feature-map.pdf --black --placed-width-mm 297 --grayscale-preview --report build/feature/feature-map.audit.json
python scripts/sync_figures.py --feature build/feature/feature-map.audit.json
python scripts/verify_docs.py
```

核对五个可点击区域。此图直接绘制在 PDF 中，没有单独的路径坐标清单，需目视检查分组线和文字间距。

### 第六组实验

```sh
python scripts/draw_benchmarks.py --font src/station/assets/LXGWWenKai-Regular.ttf --out build/benchmarks
```

[脚本](../scripts/draw_benchmarks.py) 直接读取[第六组实验数据](../bench_data/exp6_v10_pool_index.csv)。复核两张延迟图的分位数、查询比较图的对照组以及刻度单位后，将 `fig49_readme.png` 更新到 [bench_v10_pool_index.png](images/bench_v10_pool_index.png)。

## 制作 Windows x64 离线包

在干净的 Windows 检出目录中准备包含 `javac.exe`、`jlink.exe` 和 `jmods` 的完整 64 位 JDK 17，设置 `JAVA_HOME`。执行以下命令。

```powershell
python scripts/verify_docs.py
.\Build.cmd
.\Test.cmd --headless
python scripts/package_windows.py --jdk "$env:JAVA_HOME" --out dist/campus-express-windows-x64.zip
```

[打包脚本](../scripts/package_windows.py) 在临时目录重新编译，生成含 Swing、HTTP 服务和中文字符集的 Java 运行时。它按文件清单收集源码、已编译程序、第三方依赖及许可、报告、图纸、截图和数据，写入离线导览和 `SHA256SUMS.txt`。已存在的 ZIP 不会被覆盖。`--compact` 把独立截图改为在线链接，报告和六套图仍在包内。`--report` 只用于私下提交课程报告，禁止把带署名的文件放进公开构建。

验收时把成品解压到另一个可写目录。依次运行两次 `Check.cmd` 确认新库和重开的包裹数一致，再运行 `Test.cmd`、`Run.cmd` 和 `RunWeb.cmd`。用四个演示账号走完入库、接单、核销、签收。保留原 ZIP，验收后的目录含本地业务数据，不能直接重新压缩分发。

[现有 CI](../.github/workflows/ci.yml) 在 Linux 上用虚拟显示屏执行 Swing 测试，在 Windows 上检查启动脚本和脱离系统 Java 的运行包。主分支推送成功后，[运行记录](https://github.com/yangchanglele/campus-express-station-java/actions/workflows/ci.yml) 的 Artifacts 区提供 `campus-express-windows-x64`，保留 14 天。归档来自未启动过的解压副本。
