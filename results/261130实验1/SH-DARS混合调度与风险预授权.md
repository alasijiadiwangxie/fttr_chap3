# SH-DARS 混合调度与风险预授权

本包归档已有的系统级仿真结果。五个场景各使用 30 个配对种子，仿真 6000 周期，预热 1000 周期。表格保留原始数值。

- 10 Gb/s 混合终端场景中，B4 相比 B3 的 VI 截止期违约率降低 0.86 个百分点，95% 配对置信区间为降低 0.57–1.15 个百分点。
- 同一场景，SH-DARS 相比 B4 的 VI 溢出率降低 0.026 个百分点，空转率增加 0.036 个百分点。
- 2.5 Gb/s 满负载场景，SH-DARS 的 VI 溢出率增加 0.076 个百分点，空转率增加 0.235 个百分点。
- 平坦信道的六 STA 核查中，启发式在 26 个算例选择混合模式，其中 24 个用精确解时同构模式持平或更好。

[配置快照](csv/config_snapshot.json) · [逐种子数据](csv/per_seed_results.csv) · [配对区间](csv/paired_ci95_results.csv) · [混合调度图](figure/hybrid_scheduling.png) · [风险预授权图](figure/risk_pregrant.png)

## 复现

在项目根目录执行以下命令。将复算写入目标目录前，可先在临时目录验证。绘图命令直接读取本包的配置和 CSV。

```powershell
mvn clean package
java -Xmx3g -jar target/shdars_sim-1.0-SNAPSHOT.jar --workers 6 --out 'results/261130实验1'
python scripts/plot_shdars.py --input 'results/261130实验1'
```
