# 实验数据字典

[读图与限制](../docs/benchmarks.md) · [第 12 章](../docs/system-design-report.pdf) · [SHA-256 清单](manifest_sha256.json)

本目录保留六组历史实验的 13 个原始文件。时间字段后缀 `_ms` 表示毫秒，`_s` 表示秒。对照组名称保留采样时写法。下面的“原始”指逐笔或逐事件记录，第六组提供按测量条件聚合的数据。

| 编号 | 文件 | 统计单位和范围 |
| --- | --- | --- |
| 1 | [汇总](exp1_packet_summary.csv) · [事件](exp1_wire_packets.json) · [文本版](exp1_packet_readable.txt) | 客户端连接与读写事件，按操作汇总收发字节和时间 |
| 2 | [汇总](exp2_stress_summary.csv) · [逐笔记录](exp2_stress_raw.csv) · [热点竞争](exp2_hotspot.csv) | 18 个组合、3,734 条操作，另有 100 轮争抢 |
| 3 | [事务时间戳](exp3_lock_gantt.csv) | 六写两读，记录客户端建连、申请锁、返回、SQL 和事务结束时点 |
| 4 | [探针汇总](exp4_swing_edt_summary.csv) · [时间轨迹](exp4_swing_edt_trace.csv) | 60 Hz 目标投递频率，统计事件线程调度延迟 |
| 5 | [分阶段汇总](exp5_cloud_vs_local_summary.csv) · [逐笔记录](exp5_cloud_vs_local_raw.csv) | 三组环境，每种操作 12 次，按采样顺序记录 |
| 6 | [连接与查询对照](exp6_v10_pool_index.csv) · [规模与摘要](exp6_v10_summary.json) | 连接复用对照与六类查询。新增 9 个辅助索引，其中 8 个为复合索引 |

从仓库根目录执行 `python scripts/verify_docs.py`，逐项核对字节数和摘要。Git 按原字节保存实验文件，以免不同平台的换行转换影响校验。不要直接在电子表格软件中覆盖这些文件。需要二次分析时复制到其他目录。

这些记录可用于复核数值或重绘图表。运行 `Test.cmd` 只执行功能回归，不会连接原实验环境、重新采集基准数据或覆盖这里的文件。
