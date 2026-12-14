# FTTR 第三章上行仿真

[第三章初稿（SH-DARS）](第三章初稿_SH-DARS.md) · [正式实验与结论](results/261212-sh-dars-study/实验报告.md) · [分层验收与复现](results/261212-sh-dars-study/csv/分层验收与复现.md) · [第四层补充译码](results/261212-sh-dars/csv/holdout_复核记录.md)

## 当前研究入口

默认运行 `--suite study`。终端按长期无干扰每流 SNR、1,458 B 参考包和 10% 参考 PER 上限选档一次，同时设置固定 MCS 8 的对照。两个分组共 44 个场景条目。频选和随机局部干扰单独扫描，固定掩码用于比较子块差异，另保留光侧容量和单子块对照。每一条曲线只在同一选档口径内比较。

| 方案 | 无线分配 | 下一周期首帧预算 |
|---|---|---|
| `BENCHMARK` | 仅 RRU，按完整包需求与业务优先权匹配 | 计划量 |
| `RRU_AWARE` | 仅 RRU，按预计成功量与业务优先权匹配 | 预计成功量 |
| `DARS` | 只选全 R 或全 D | 预计成功量 |
| `SH_DARS_RAW` | 可选 RR、DD、RD、DR | 计划量 |
| `SH_DARS` | 与 SH_DARS_RAW 共用一次空口发送 | 预计成功量 |

[场景配置](configs/shdars-default.properties)默认使用 RBIR。[静态资源](src/main/resources/phy)里的两张表都要随 JAR 打包。`phy.mcsMarginDb` 仅旧模型读取。校准、选档、重传和预测的单位分别是逐音调功率比、每流长期 SNR、MPDU 尝试次数和分业务类别的整包量。

### 构建、试跑与核对

在仓库根目录执行以下 PowerShell 命令。使用 JDK 17 或以上版本和 Maven。测试由独立入口执行。系统实验不需要再次编译 C++，生成图像需要现有的 Python、Matplotlib 和 `fttr_plot` 技能。

```powershell
mvn package
java -cp "target/classes;target/test-classes" dru.fttr.shdars.TestSuiteRunner
$jar = "target/shdars_sim-1.0-SNAPSHOT.jar"
$out = ".codex-tmp/study-" + [guid]::NewGuid().ToString("N")
java -jar $jar --suite study --quick --out $out
python -X utf8 -B tools/check_study.py $out
python -X utf8 -B tools/plot_study.py $out
```

正式运行去掉 `--quick`，另设 `--out results/YYMMDD-实验名`。默认 6,000 周期、前 1,000 周期预热、30 个配对种子。相同场景和种子先计算处理方案减基线，之后对差值构造 95% Student t 区间。空数值表示指标无定义。工作区原有规则忽略普通 CSV，分享实验时请将整个实验目录一起打包。

- [第四层初次验收](results/261212-sh-dars/前四层实现与校验报告.md)与[修改方案](results/261212-sh-dars/MCS选档与干扰参数修改方案.md)记录开发时的判断。文中默认 EESM、未接入调度等描述对应修改前版本。
- [选档覆盖](results/261212-sh-dars/csv/mcs_workpoints.csv)为 30 个拓扑的两套初始化结果。[调度器](src/main/java/dru/fttr/shdars/scheduler/ShDarsScheduler.java)只读取[调度时可用的成功率](src/main/java/dru/fttr/shdars/phy/RuForecast.java)，实际译码在分配之后进行。
- `pon_budget_mismatch` 比较各房间裁剪前的整包请求与实际到达。`pon_sfu_grant_mismatch` 用首帧实际授权替代请求。`pon_pregrant_mismatch` 进一步保留业务类别的差异。三项不可互换。

---

## 历史六组合实验

[旧版第三章初稿](第三章初稿.md) · [主实验分析](results/261212-dru-controlled/实验报告.md) · [高负载压力对照](results/261212-dru-pregrant/实验报告.md)

### 研究问题与对照

1. 单个 20 MHz 段随机受扰时，分布式 RU 能否减小一次传输的受扰比例波动，进而降低译码失败率和重传占比？
2. 已知本轮计划包数与各 STA 过去的译码结果，能否更准确地预测 SFU 实际新到数据量、减少光侧空授权？少申请和容量裁剪各导致多少延后？

| 无线映射 | 收到上报后分配 | 按计划量预留 | 按预计到达量预留 |
| --- | --- | --- | --- |
| 连续 RU242 | RRU_REPORT | RRU_PLAN | RRU_PREDICT |
| 交织 RU242 | DRU_REPORT | DRU_PLAN | DRU_PREDICT |

按列比较 RU，按行比较授权。一次仿真只生成两条无线轨迹，每条交给三个独立的光缓存。跨种子统计先在相同种子内相减，再计算均值与 95% Student t 区间。列名为 `mean_delta` 时取 treatment 减 base。

### 历史实验复现

需要 JDK 17 或更高版本、Maven 和已有的 Python/Matplotlib 环境。在仓库根目录用 PowerShell 执行。项目保留独立测试入口，Maven 打包后须运行 `TestSuiteRunner` 才会执行各层断言。

```powershell
mvn package
java -cp "target/classes;target/test-classes" dru.fttr.shdars.TestSuiteRunner

$jar = "target/shdars_sim-1.0-SNAPSHOT.jar"
$quick = ".codex-tmp/ru-" + [guid]::NewGuid().ToString("N")
java -jar $jar --config configs/shdars-legacy.properties --quick --suite all --out $quick
python -B tools/plot_shdars.py --input $quick
```

正式实验使用如下配置。重跑生成新实验时请为 `$out` 选独立的北京时间日期与实验名。下例会在结果目录已存在时停止，避免覆盖已归档的实验。

```powershell
$date = [DateTimeOffset]::UtcNow.ToOffset([TimeSpan]::FromHours(8)).ToString("yyMMdd")
$out = "results/$date-dru-reproduction"
if (Test-Path -LiteralPath $out) { throw "Choose a new experiment name" }
java -Xmx4g -jar $jar --config configs/shdars-legacy.properties --suite all --seeds 30 --workers 8 --out $out
python -B tools/plot_shdars.py --input $out
```

- 历史对照使用 [shdars-legacy.properties](configs/shdars-legacy.properties)。打包时默认配置嵌入 JAR，运行时 `--config` 按键覆盖。省略该选项则优先读取工作目录下的默认文件。旧版混合模式、风险系数等键会报错，避免配置被静默忽略。
- 压力实验用 [shdars-stress.properties](configs/shdars-stress.properties) 覆盖负载系数为 0.75，另选输出目录。零负载关闭全部业务，正负载只缩放 VI、BE、BK。
- `--quick` 采用 1200 个周期、200 个预热周期和 5 个种子。`--cycles` 和 `--warmup` 可单独覆盖。种子从 1 开始。
- 绘图入口使用 [publication.mplstyle](assets/publication.mplstyle) 及本机 `fttr_plot` 技能。技能路径默认是 `~/.codex/skills/fttr_plot`，支持 `--skill-dir`。

| `--suite` | 变量 | 固定条件 |
| --- | --- | --- |
| `base` | 不扫描，按配置运行一个点 | 只导出数据 |
| `interference` | 每段受扰概率 0 到 0.5，步长 0.1 | 衰减与光速率不变 |
| `strength` | 单段 SINR 降幅 0 到 12 dB，步长 2 dB | 使用配置中的映射，默认 EESM |
| `cesm` | 与上一行相同 | 强制容量等效映射，供敏感性检验 |
| `capacity` | 光上行速率 2.5、5、7.5、10 Gb/s | 同一无线输入 |
| `all` | 上述四组扫描，合计 24 个场景条目 | 公共点用于交叉校验，不合并充当额外种子 |

### 历史代码与统计

- [场景](src/main/java/dru/fttr/shdars/config/ConfigLoader.java) 与 [方案](src/main/java/dru/fttr/shdars/config/SchemePolicy.java) 分开配置。保留原包名、JAR 名和绘图入口。历史 CSV 与当前 study 实验不可直接拼接。
- [轮转](src/main/java/dru/fttr/shdars/scheduler/BlindQueueRruScheduler.java) 固定终端与槽位次序。[链路](src/main/java/dru/fttr/shdars/phy/EesmSinrModel.java) 用同一长期 SNR 选档，[收发](src/main/java/dru/fttr/shdars/mac/AmpduTransceiver.java) 先预测再更新历史。[仿真主循环](src/main/java/dru/fttr/shdars/simulator/FttrUplinkSimulator.java) 将同一批次分给三个 [光侧分配器](src/main/java/dru/fttr/shdars/dba/PonMicroframeDba.java)。旧的变粒度树优化、CSI 估计与二阶积分保留为独立参考及测试，主路径仅复用资源树与成功率函数。
- [统计账本](src/main/java/dru/fttr/shdars/simulator/MetricsLedger.java) 分别按无线尝试时间、光帧起点、业务包生成时间统计。时延仅覆盖跟踪期内已交付的包，违约率包含未按时交付的全部生成包。能量只计 STA 发射射频能量。
- 每个实验的 `csv/` 内有逐种子明细、均值与配对区间、场景快照、运行耗时、复现记录和图清单。未定义值以空单元格表示。图见 `figure/`。优先核对 `wireless_failure_ratio`、`wireless_retrans_ratio`、`forecast_rmse_packets`、`pon_overgrant_waste_ratio`、`pon_underrequest_ratio`、`pon_clip_spill_ratio` 与 `optical_avg_us`。
