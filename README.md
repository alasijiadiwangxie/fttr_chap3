# SH-DARS 集中式 FTTR 光无线联合可靠调度仿真器

本工程面向学位论文第三章与扩展期刊实验，评估集中式 FTTR 上行架构下的 **160 MHz 子块级 DRU/RRU 混合可靠调度与均值-方差风险感知 PON 微帧预授权机制（SH-DARS）**。工程分包结构对齐第四章代码库规范，保持 Java 17 零外部重型库依赖。

## 1. 模块化目录与分包结构

```text
fttr_chap3/
├── configs/
│   └── shdars-default.properties             # 外部化系统、信道、MAC 与 PON 默认参数配置
├── src/main/java/dru/fttr/shdars/
│   ├── App.java                              # CLI 主入口与多核并行任务调度器
│   ├── config/     (SchemePolicy, SimulationConfig, ConfigLoader)
│   ├── entity/     (AccessCategory, Packet, Sta, Sfu, Mfu)
│   ├── traffic/    (CrnStream, TrafficGenerator)
│   ├── channel/    (IndoorTopology, ChannelTruth, ChannelReport, ObssInterference)
│   ├── phy/        (RuTree80MHz, LpiPowerControl, ArrivalMomentsTable, EesmSinrModel)
│   ├── mac/        (UlTbPpduTiming, AmpduTransceiver)
│   ├── scheduler/  (HungarianMatcher, BlindQueueRruScheduler, SubblockTreeOptimizer, ShDarsScheduler)
│   ├── dba/        (PonMicroframeDba)
│   └── simulator/  (FttrUplinkSimulator, MetricsLedger, ExperimentExporter)
├── src/test/java/dru/fttr/shdars/            # 分包模块化物理不变量与回归测试套件
│   ├── TestSuiteRunner.java
│   ├── channel/ChannelAndTrafficTest.java
│   ├── phy/RuTreeAndEesmTest.java
│   ├── scheduler/SubblockTreeOptimizerTest.java
│   ├── dba/PonMicroframeDbaTest.java
│   └── simulator/EndToEndClosedLoopTest.java
└── scripts/
    ├── assets/publication.mplstyle           # K-Dense 出版级白底无网格绘图样式
    └── plot_shdars.py                        # 无平滑 95% Student-t 置信区间绘图脚本（默认仅输出 PNG）
```

## 2. 五组递进对比与消融方案

- `B1`（`B1_BLIND_RRU_RAW`）：传统 Cd-CRS 基线，按优先级与队列分配标准连续 RRU（不感知子带频选深衰落）并按理论物理调度容量做光侧预授权；
- `B2`（`B2_LINK_AWARE_RRU_MEAN`）：频选感知最优连续 RRU 分配 + 动态可靠 MCS（含 `MCS 0` 防饥饿保底）+ 无偏均值光侧预授权；
- `B3`（`B3_FULL_MODE_DARS`）：前期单信道 DARS 的 160 MHz 扩展版，仅允许 `RRU+RRU` 或 `DRU+DRU` 全频段同构切换 + 无偏均值光侧预授权；
- `B4`（`B4_HYBRID_MEAN`）：启用 160 MHz 子块级混合（`RRU+DRU` / `DRU+RRU`，执行最小 `242-tone` 标准约束）与光侧队列反压，但采用无偏均值预授权；
- `SH_DARS`（完整方案）：160 MHz 子块混合（双向 Tree-DP + 精确 Hungarian 匹配）+ 残余风险惩罚 + 光缓存反压 + **均值-方差置信上界（$\mu + \kappa_a \sigma$）PON 微帧预授权与三阶段闭环清算**。

## 3. 编译、测试与运行命令

```powershell
# 1. 编译与打包
mvn clean test-compile package

# 2. 运行全部五层模块化单元测试
java -cp "target\classes;target\test-classes" dru.fttr.shdars.TestSuiteRunner

# 3. 快速试跑验证（输出至临时目录 output/quick_check，不污染正式 results/）
java -Xmx3g -cp "target\classes" dru.fttr.shdars.App --quick --suite freq --out output\quick_check
.\.venv_plot\Scripts\python.exe scripts\plot_shdars.py --input output\quick_check

# 4. 正式 30 种子多维实验包生成（按 AGENTS.md 归档至 results/YYMMDD-实验名）
java -Xmx4g -jar target\shdars_sim-1.0-SNAPSHOT.jar --suite all --seeds 30 --workers 8 --out results\261130-shdars-full
.\.venv_plot\Scripts\python.exe scripts\plot_shdars.py --input results\261130-shdars-full
```
