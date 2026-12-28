# Benchmark Datasets

本目录保存系统性能评估的 6 组原始实测数据与完整性校验清单，对应图表与分析见 [`docs/benchmarks.md`](../docs/benchmarks.md)。

| 文件 | 实验 | 说明 |
| :--- | :--- | :--- |
| `exp1_packet_summary.csv` | Exp 1 | 云端 MySQL 8.0 协议抓包按操作汇总（TCP 建连、RTT 次数、收发包数与字节数、SQL 条数） |
| `exp1_wire_packets.json` | Exp 1 | 抓包事件完整 JSON 记录（含协议帧类型与时间戳，已匿名化） |
| `exp1_packet_readable.txt` | Exp 1 | `exp1_wire_packets.json` 的可读文本视图 |
| `exp2_stress_summary.csv` | Exp 2 | 1–32 线程 `READ_ONLY` / `MIXED_70_30` / `WRITE_ONLY` 吞吐与分位延迟汇总 |
| `exp2_stress_raw.csv` | Exp 2 | 全部 3,734 笔并发压测事务的逐笔耗时与结果明细 |
| `exp2_hotspot.csv` | Exp 2 | 2–32 线程共 100 轮热点竞争（抢最后空位与同单并发核销）唯一胜出与死锁统计 |
| `exp3_lock_gantt.csv` | Exp 3 | 云端 MySQL 8.0 上 6 写 2 读并发事务的建连、等锁、获锁与提交/回滚时间轴 |
| `exp4_swing_edt_summary.csv` | Exp 4 | 60 Hz EDT 探针对比同步阻塞与 `SwingWorker` 异步模式的延迟与流畅帧占比 |
| `exp4_swing_edt_trace.csv` | Exp 4 | 60 Hz EDT 探针逐帧采样轨迹 |
| `exp5_cloud_vs_local_summary.csv` | Exp 5 | 本地 H2、云端短连接、云端连接复用三组模式的分阶段延迟汇总 |
| `exp5_cloud_vs_local_raw.csv` | Exp 5 | 三组模式各操作 12 次重复采样的逐笔记录 |
| `exp6_v10_pool_index.csv` | Exp 6 | `v10` 纯 JDK 连接池 vs 短连接（1–16 线程）及 5,000 行级样本 9 组复合索引查询耗时实测明细 |
| `exp6_v10_summary.json` | Exp 6 | Exp 6 连接池复用率、P50/P95 尾延迟与 6 类核心 SQL 索引加速比汇总 JSON |
| `manifest_sha256.json` | 校验 | 上述 13 份数据文件的字节数与 SHA-256 摘要 |
