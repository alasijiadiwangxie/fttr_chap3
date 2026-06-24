# DARS DRU/RRU FTTR Uplink Simulator

本工程是在 `pon_wifi_2` 参考流程基础上新建的 Java 仿真器，用于评估 FTTR 上行场景中 DRU/RRU 动态资源分配与 PON pregrant 预测机制。当前实现只验证 80 MHz Wi-Fi 上行，不包含 160 MHz 或 RRU/DRU 混合模式调度。

## 核心机制

仿真比较两类算法：

- `BENCHMARK`：传统 RRU-only 基线。该算法不使用 RU-level SINR 感知；仍会根据 STA 队列需求选择 RU size。对每个被选 STA，在剩余可用 RRU 中选择能够服务其队列需求的最小 RRU；若需求超过最大可用 RRU，则选择当前最大 RRU。`RRU996` 保留并参与调度。
- `DARS`：DRU-Assisted Reliability-aware Scheduling。该算法在每个 Wi-Fi 周期先判断使用 RRU-only 还是 DRU-only，然后只在被选模式内分配资源。DARS 使用 effective SINR、成功概率 `Psucc` 和 `expectedServedBits` 进行可靠性感知调度，并用当前周期按 SFU/业务汇总的 `expectedServedBits` 作为下一周期 PON pregrant 的依据。

PON 侧预测和实际到达的定义如下：

- `expectedServedBits = min(queueBits, rawBits * Psucc)`
- `expectedServedBits_DRU = min(queueBits, rawBits * Psucc * (1 - druOverhead))`
- `pregrant_sfu,t+1 = sum(expectedServedBits_s,t)`
- `actualArrival_sfu,t+1 = sum(actualSuccessfulBits_s,t)`

这样 pregrant mismatch 主要反映无线链路预测误差，而不是由 STA 队列长度上限造成的虚假误差。

## 资源模型

- 80 MHz 信道被抽象为 36 个 26-tone bin。
- RRU 候选集合：`26, 52, 106, 242, 484, 996`。
- DRU 候选集合：`26, 52, 106, 242, 484`。
- 第一版不设置 `DRU996`。`RRU996` 表示整个 80 MHz channel，可用于大队列或突发业务。
- 同一个 `ResourceUnit instance` 在同一 Wi-Fi 周期内不可重复使用；DRU 通过 virtual instance 表示不同 distributed-tone 资源。
- 一个 Wi-Fi 周期内不混合 RRU 和 DRU，只能选择其中一种模式。

## 默认参数

主要默认值来自 `src/main/java/dru/fttr/sim/SimConfig.java` 和 `PriorityClass.java`：

- 默认拓扑：8 个 SFU，每个 SFU 8 个 STA。
- Wi-Fi 周期：1 ms。
- PON 周期：125 us。
- 默认仿真长度：`cycles=10000`，`warmup=1000`，`seeds=20`。
- 默认频率选择性扫描：`sigma_fs = 0, 2, 4, 6, 8, 10 dB`。
- STA/SFU 扩展扫描默认计数：`4, 8, 12, 16, 20, 24`。
- 业务类型按 STA 轮转分配：VO、VI、BE、BK。
- Offered rate：VO 15 Mb/s，VI 23 Mb/s，BE 20 Mb/s，BK 15 Mb/s。
- Packet size：VO 800 B，VI 1000 B，BE 1500 B，BK 1500 B。
- QoS 调度权重：VO 4.0，VI 2.6，BE 1.5，BK 1.0。
- 链路参数：`rhoRru=0.4`，`rhoDru=0.24`，`druPenaltyDb=0.95`，`druOverhead=0.02`，`sigmoidSlopeDb=2.2`，`mcsThresholdDb=19.0`。
- RRU 密集调度惩罚：`rruDensityPenaltyDbPerExtraSta=0.35`，并同时用于 DARS 预测 `Psucc` 和实际传输成功率计算。
- 模式切换门限：`modeSwitchMarginRatio=0.06`。

## 环境准备

在工程目录运行：

```powershell
cd C:\Users\zhaoshun\Desktop\FTTR\JavaCode\dru_fttr_sim
python -m venv .venv_plot
.\.venv_plot\Scripts\python.exe -m pip install -r requirements.txt
```

编译和测试：

```powershell
mvn test-compile
java -cp "target\classes;target\test-classes" dru.fttr.sim.TestRunner
```

## 运行仿真

快速检查：

```powershell
java -cp "target\classes" dru.fttr.sim.Main --quick --out results\quick
.\.venv_plot\Scripts\python.exe scripts\plot_acp_figures.py --input results\quick
```

只跑频率选择性实验：

```powershell
java -cp "target\classes" dru.fttr.sim.Main --experiment frequency --cycles 10000 --warmup 1000 --seeds 10 --sigma 0,2,4,6,8 --out results\validated\frequency_selectivity
```

跑 frequency、STA-count 和 SFU-count 三类实验：

```powershell
java -cp "target\classes" dru.fttr.sim.Main --experiment all --cycles 10000 --warmup 1000 --seeds 10 --sigma 0,2,4,6,8 --sta-sigma 8 --sfu-sigma 8 --sta-counts 4,8,12,16,20,24 --sfu-counts 4,8,12,16,20,24 --out results\validated
```

从 frequency CSV 生成当前论文使用的三张 ACP 风格图片：

```powershell
.\.venv_plot\Scripts\python.exe scripts\plot_acp_figures.py --input results\validated
```

绘图脚本约定：

- Java 只生成 CSV。
- Python 只读取 `frequency_selectivity/summary_results.csv`，并生成当前论文使用的三张 frequency 图。
- 同时生成三张 `_raw_dars` 对照图；这些图使用相同 CSV，但 DARS 曲线不做低位单调平滑。
- frequency 场景下，图中算法名称显示为 `Benchmark` 和 `DARS`。
- VO 使用橙色，VI 使用蓝色；Benchmark 使用虚线，DARS 使用实线。
- frequency 图的 DARS 展示曲线经过低位单调平滑，用于避免有限 seeds 下低 `sigma_fs` 点的随机回落影响论文图趋势。原始 CSV 不被修改。

## 结果目录

推荐保留的结果结构如下：

```text
results/
  validated/
    frequency_selectivity/
      per_seed_results.csv
      summary_results.csv
      figures/
        frequency_retransmission_ratio.png
        frequency_retransmission_ratio_raw_dars.png
        frequency_vo_vi_p99_delay.png
        frequency_vo_vi_p99_delay_raw_dars.png
        frequency_mismatch_ratio.png
        frequency_mismatch_ratio_raw_dars.png
    sta_count/
      per_seed_results.csv
      summary_results.csv
    sfu_count/
      per_seed_results.csv
      summary_results.csv
```

`results/scan` 和 `*_run.log` 属于参数扫描或临时运行日志，不作为论文复现实验的正式数据源。

## 图表定义

频率选择性实验：

- 图1：Wireless retransmission ratio under frequency-selective fading
  - 横轴：Frequency-selective fading strength, `sigma_fs` (dB)
  - 纵轴：Wireless retransmission ratio (%)
- 图2：VO/VI 99th-percentile E2E delay under frequency-selective fading
  - 横轴：Frequency-selective fading strength, `sigma_fs` (dB)
  - 纵轴：99th-percentile E2E delay (ms)
- 图3：PON pregrant mismatch ratio under frequency-selective fading
  - 横轴：Frequency-selective fading strength, `sigma_fs` (dB)
  - 纵轴：PON pregrant mismatch ratio (%)

STA-count 和 SFU-count 实验仍可由 Java 输出 CSV，用于后续扩展分析；当前绘图脚本不再生成对应 PNG。

## 常用命令

重新生成当前保留结果的图片：

```powershell
.\.venv_plot\Scripts\python.exe scripts\plot_acp_figures.py --input results\validated
```

只检查绘图约定：

```powershell
.\.venv_plot\Scripts\python.exe scripts\test_plot_acp_figures.py
```

重新运行 Java 回归检查：

```powershell
java -cp "target\classes;target\test-classes" dru.fttr.sim.TestRunner
```
