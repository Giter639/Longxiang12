# AGENTS.md —— AI 协作工作流与工程手册（每次开工必读，一站式）

四人小组（R1 软件工程 / R2 需求质量 / R3 采集设备 / R4 算法）协作开发「专注有度」App。
**AI 编码助手必须严格执行以下三步流程，不许跳步：开工读卡 → 按规范干活 → 完工写卡。**
本文件是唯一的完整手册：所有技术约束、接入细节、踩坑记录都内联在此，不要求再读其他文档。

## 第 1 步：开工前，先读任务卡

读仓库根目录 `任务卡.xlsx`：找到自己的 sheet（R1–R4 各一个），只看自己的任务行，
重点三列：**完成情况（L 列）、验收标准（J 列）、依赖/卡点（K 列）**。

- 状态为「阻塞」的任务：先停手，当天在群里说清卡在哪、需要谁，等解除再继续；
- 「依赖/卡点」列写明的前置任务没完成时，不要提前开工；
- 验收标准是量化指标，做完必须自测达标才算完成。

### 任务卡读写方法（python + openpyxl）

```python
import openpyxl
wb = openpyxl.load_workbook("任务卡.xlsx")
ws = wb["一 R1 软件工程"]  # R2/R3/R4 对应「二 R2 机械制造」「三 R3 电子信息」「四 R4 人工智能」
# 表头在第 3 行，数据从第 4 行起：A序号 | B任务ID | C类型 | D任务名称 | E具体要做什么
#                            | F涉及页面 | G时间 | H人天 | I交付物 | J验收标准 | K依赖/卡点 | L完成情况

# 读：打印自己所有任务的状态
for row in ws.iter_rows(min_row=4):
    if row[0].value and row[1].value:
        print(row[1].value, row[3].value, "→", row[11].value)

# 写：按任务 ID 改状态
for row in ws.iter_rows(min_row=4):
    if row[1].value == "T3-03":
        row[11].value = "已完成"
wb.save("任务卡.xlsx")
```

## 第 2 步：干活时，工程约束（内联全文，必须逐条遵守）

### 架构（一句话）

单 Activity + Fragment 导航（`res/navigation/nav_graph.xml`，页面 P01–P14）；
引擎（番茄/提醒/报告/视觉接入）是进程级单例，集中在 `FocusDu/app/src/main/java/com/focusdu/app/AppContainer.kt`；
状态用 StateFlow 汇入 `ui/common/AppSessionViewModel`（统一状态容器）；数据只有一条路：
埋点 `Tracker.log()` → Room → `MetricsCalculator` 重算 → 报告。**没有第二条数据通路。**

### 六条硬规则（破坏一条 = PR 被打回）

1. **全 App 只有一个 Activity**（`MainActivity`）；新页面 = 新 Fragment + nav_graph 一行 + strings 一行。
2. 页面状态只从 `AppSessionViewModel` 取（activityViewModels）；**禁止**在页面里直连数据库或 new 引擎。
3. 计时只用 `core/MonotonicClock`（SystemClock.elapsedRealtime），**禁止** `System.currentTimeMillis()` 参与任何时长计算。
4. 数据记录只走 `Tracker.log()`；报告只从埋点重算（`MetricsCalculator` 是纯函数），不允许旁路统计。
5. 文案进 `res/values/strings.xml`，禁止代码写死中文（R2 唯一入口）。
6. 口径常量只在 `report/MetricDefs.kt`；**口径改动必须 R1+R2 双方在同一 PR 确认**；接口协议（VisionSample/CameraStreamer）变更由 **R4 定稿**（R1 已于 2026-11-22 豁免双签），走正常 PR 流程即可。

### 各角色接入点与细节（只动自己的领域）

**R3（采集/设备）**：
- ✅ 已完成：`vision/CameraStreamer.kt` 内的 `CameraXStreamer`（8fps 取流，已绑定 AppContainer）、`vision/CalibrationSession.kt`（T1-02 校准采集 + T1-03 质量校验，P03 页已接）；
- ✅ 已完成（X23）：`imu/ble/BleImuEngine` BLE 取流（扫描/GATT/断连重连，内部组合 X24 判定层）+ `ImuFrameParser` 帧解析 + P15 设备绑定页，已绑定 AppContainer（无蓝牙自动回退 Mock）；真机验收需烧录 X25 固件（firmware README）；
- ✅ 代码已接入：P10 权限、前台应用检测、悬浮窗软拦截和紧急放行（`guard/`）；真机延迟和紧急功能仍需按任务卡验证；
- 🔲 待真机：X12/X14 性能、兼容与现场验收；
- 机型参数表在 `FocusDu/docs/R3机型适配与验证.md`。

**R4（算法）**：
- ✅ 已完成：`vision/MediaPipeVisionEngine`（FaceLandmarker + Pose Full + EfficientDet-Lite0 LIVE_STREAM + NV21 解码 + 判定层调度）、
  `vision/FaceFeatureMapper` / `vision/PosePostureMapper`（脸部与身体特征纯映射，单测锚定角度与关键点缺失）、模型资产 `assets/face_landmarker.task`、`assets/pose_landmarker_full.task`、`assets/efficientdet_lite0.tflite`、
  判定层 `vision/algo/`（基线/距离/姿态/久坐/光照/离屏/眨眼/困倦/分级/六态融合）；
- **MediaPipeVisionEngine 已是默认绑定**；`AppContainer` 保留一行切换 Mock 的注释入口；
- 真机联调时：验证 `setBaseline` 注入、真机标定 `FaceFeatureMapper` 的 PITCH/YAW/FORWARD 符号常量，并补齐精度报告；
- ✅ 身体姿态增强（X46/X75/X77）：Pose 固定使用 Full，移除 Lite 与自动回退；Full 加载失败时停用 Pose 并标记 unavailable；输出肩线、躯干/耳肩/鼻肩几何；EfficientDet-Lite0 在专注期提供人物/手机等场景辅助证据，P03 校准期降至 1Hz 且只保留人物多人保护；校准期取流 20fps、身份 Face+Body 2Hz，并跳过眨眼/困倦/注意力/离屏/融合/影子特征等非校准计算；校准断流按样本到达时间判断并带 1.5s 首帧宽限；
- ✅ 侧面机位（X48）：原始头部 pitch/yaw 保留落盘，判定使用 `AngleNormalizer` 减去个人校准零点的相对角；无基线时回退原始角；
- ✅ 机位移动提醒（X49）：专注期同时监听陀螺仪/加速度计，移动后稳定 2s 发出一次声音通知与 App 内重校准提示；重新校准后清除；
- ✅ 姿态状态拆分（X50）：低头、身体前倾、肩线倾斜分别输出主状态，`postureEvents` 保留全部同时存在的姿态标签；提醒仍统一归 `POSTURE`；
- ✅ 注意力重分类（X51）：删除实时 `OFF_SCREEN`，新增正常、看本机、左右走神和未知；上身前倾使用 P03 耳肩三维向量与身体前向轴，不依赖髋部；
- ✅ 近距与肩线校准（X52）：偏近进入/退出改为 1.15/1.10；前倾角改为前向正、后仰负；肩线使用三维肩轴相对个人正常肩线角，Room v5；
- ✅ 两点校准（X82）：真机实测写作业时头比「正对手机」的校准零点低 37°～41°，而低头线只有 20°。P03 改两步：第一步坐正照旧，第二步摆出平时读写姿势再采一次（可跳过）；`PersonalBaseline.studyPosture` 入库（Room v7），`vision/algo/StudyPostureThresholds.zones()` 按读写姿势推导低头/前倾/肩线判定线并延伸注意力正常区，引擎在 `setBaseline` 时重建判定器；**没录读写姿势的基线沿用旧阈值**。若第二步没采到前倾角（`forwardDeg` 为空）或采到明显偏小值，前倾线按读写俯仰落差估算（`max(30°, 落差×0.6)`），且不低于低头线的 0.6 倍，避免写作业被误判身体前倾；趴低时新增「趴着」状态（有在桌证据且头部极低/上身前倾持续 1.2s，不判离开）；调阈值先改余量常量并同步 `StudyPostureThresholdsTest`；
- ✅ 主用户身份识别（X83）：身份过滤以脸为准，脸 MISMATCH 时禁止上半身升级；仅脸 UNCERTAIN 且上半身严格匹配 + 锚点正常时允许 `body_rescue` 只维持在场、不赋予主用户数据权限。新增 `vision/identity/PrimaryIdentityStateMachine`（无证据/待确认/已锁定），双人同框需分差 ≥0.10 且连续 3 帧才锁定，否则待确认冻结、3s 后提示「画面里有多人，难区分」；双阈值迟滞（脸 0.50/0.36、半身 0.72/0.50，退出连续 5 帧或 1.5s）；人脸短暂丢失 ≤1.2s 保持锁定；模板带版本号，旧模板按 v0 语义兼容；调试小窗显示候选数、次选相似度与分差。
- ✅ 模型量化评测（X84）：离线评测中心 `./gradlew :app:modelEvaluation --args="--datasets docs/评测/datasets --manifest docs/评测/models/manifest.json --out docs/评测 --commit=<sha>"`，同一 held-out 数据集对比规则模型与时序模型 i20/i40/i61；输出 `docs/评测/模型评测报告.md` + `history.json`（当前 vs 上一版本、F1 下降 ≥0.02 标红）；数据集必须标注 `synthetic` / `real-device` 来源，禁止伪造。
- ✅ 未知原因（X53）：`UNKNOWN` 保持唯一主状态，实时窗口按“未知（原因）”显示未校准、机位移动、脸部遮挡、在场确认、状态未定义、信号弱、相机不可用和检测中断；
- ✅ 按原因语音提醒（X56）：具体原因单独持续计时与 90s 冷却，默认不限全局次数；接入注意力、光照、久坐、离开和机位移动，本地普通话 TTS + 通知/振动，TTS 不可用回退默认通知音；
- ✅ 本轮报告可视化（X57）：P12 改为交互式环形图、风险前五类+其他、专注时间线、提醒/休息指标、近 7 轮对比和折叠 AI；低可信度只显示数据不足，不伪造图表；
- ✅ 混合模型影子模式（X58）：MediaPipe 输出 19 维原始特征，过去 3 秒统计接便携树模型；P11 默认关闭，只写 CSV 日志，不改变 UI/提醒；`HybridStatePolicy` 已预留第三阶段路由与连续多帧保护；
- ✅ 七场景训练数据采集（X59）：P17 进入先弹全过程指南；按正面/左右约30°/低高机位/背光弱光/换场景的清单采集，参与者自选 1～10 轮（默认2轮），自动用普通话语音提示 8 个动作阶段（语音不可用回退提示音），逐场景保存特征 CSV 并提供“发送到电脑”；
- ✅ 已完成（X24/X26）：`imu/ImuStateClassifier`（IMU 规则状态机，五态判定）+ `imu/VisionImuArbiter`（视觉×IMU 主备切换仲裁）——
  双源经仲裁输出单一状态流喂 StateStreamDebouncer，埋点/提醒无双计；视觉断流/遮挡时 IMU 兜底（规则与参数见 docs/接口协议IMU-v0.md 第 6/8 节）；
- 算法事件源（PostureDetector.activeEvent / SittingMonitor.sedentaryEvent）就绪后，用事件流替换 `reminder/RiskEventWire.kt`（当前是骨架演示接线）。

**R2（需求/质量）**：
- 文案只改 `res/values/strings.xml`（三套人格文案 T5-01、引导 T7-01 都在此）；
- 口径定稿走 `FocusDu/docs/指标口径表.md`（4 个待确认点签字后改 `MetricDefs.kt` 常量并升版本号）；
- 不写代码；发现代码问题开 Issue 或在群里说，不要自己改。

### 测试要求（CI 是硬闸门）

- 改任何代码后必须本地跑：`cd FocusDu && ./gradlew :app:testDebugUnitTest`，当前 **407 个测试全绿**才算完成；
- 测试是验收锚点：`PomodoroEngineTest`（息屏恢复<2s）、`ReminderEngineTest`（冷却/上限）、`MetricsCalculatorTest`（口径重算）、`RestValidatorTest`、`ReportAdvisorTest`、`CalibrationSessionTest` 等——改引擎行为必须同步更新/新增测试；
- CI（`.github/workflows/ci.yml`）在每个 PR 上跑同一套；分支保护要求 **CI 绿 + 至少 1 人 Approve + 手动合并**，三者缺一不可（对 ADMIN 同样生效）。

### 环境注意事项

- **签名口径（X06 补充，2026-11-28）**：发版/给队友的 APK 一律 **release 签名**（CN=FocusDu Longxiang）；debug 密钥每台机器不同，debug 包覆盖别人安装会报「签名不一致」。CI 从 Actions secrets（`ANDROID_KEYSTORE_B64` 等 4 个）取签名材料，本机材料在 `FocusDu/keystore/`（不入库）；**debug 包只本机调试用，勿发队友**。

- **仓库必须克隆到纯英文路径**：中文路径下单元测试会因 AGP 已知 bug 报 ClassNotFoundException（APK 打包不受影响）；
- `FocusDu/local.properties` 每台机器自己配 `sdk.dir`（已 gitignore）；
- 双击根目录 `启动器.bat` 一键构建、拉起 `PixelTest`/真机、安装最新 APK 并打开 App；它是 ASCII 批处理入口，实际逻辑在 `FocusDu/tools/launch_focusdu.ps1`；
- `settings.gradle.kts` 有 `isCi` 切换：CI 环境直连官方源（runner 访问阿里云会超时），本地走阿里云镜像优先——改动仓库顺序要同时验证两种环境；
- 首次跑测试前确认 JDK 17+（`java -version`）。

## 第 3 步：完工后，立即更新任务卡

把对应任务的「完成情况」列改为：**未开始 / 进行中 / 已完成 / 阻塞**（只允许这四个值），
连同代码一起提交 PR；PR 模板的「验收标准」一栏必须引用任务卡里的量化指标。
**不写卡 = 这条任务等于没做。**

## 提交规范（现实流程，务必照做）

- **一任务一分支一 PR**：从最新 `main` 切 `git checkout -b <类型>/<任务ID>-<短名>`（如 `feature/X11-camera-capture`、`docs/update-readme`）；
- commit 格式：`<任务ID>: <做了什么>`；
- **PR 提交到 `main`**（不要开到 dev——dev 分支已弃用日常流程）；
- PR 必须过三关：CI 绿 → 至少 1 人 Approve → 手动点 Merge；
- 大改动拆成小 PR；纯文档改动也走 PR（CI 只跑构建测试，很快）。

## 踩坑记录（真实发生过，AI 不要重踩）

1. **workflow 文件必须存在于默认分支（main）才会被触发**——只在 feature 分支加 yml 永远不跑；引导进 main 时需临时解分支保护，推完立即恢复；
2. GitHub runner（美国）访问 `maven.aliyun.com` 会超时，Gradle 遇网络错误**不会** failover 到后续仓库——所以 settings.gradle.kts 必须保留 `isCi` 切换；
3. Kotlin DSL 的 `pluginManagement {}` 块独立求值，块外声明的变量在块内不可见（isCi 要在块内声明）；
4. 中文路径 + AGP：APK 能打、单测类加载报 ClassNotFoundException；
5. Windows 批处理：含中文的 `.bat` 必须 **GBK 编码 + CRLF 换行**（UTF-8 会把注释解析成命令）；
6. Git Bash 的路径转换（MSYS）会破坏 adb 参数和 `git show 分支:路径` 的冒号语法——脚本里设 `MSYS_NO_PATHCONV=1`；
7. Kotlin DSL `pluginManagement` 独立求值（同 3）；Room/依赖卡住先 `./gradlew clean` 再怀疑代码——**增量编译可能给出旧字节码**。

## 文档地图

| 文档 | 用途 |
| --- | --- |
| `任务卡.xlsx`（仓库根） | 45 条任务、四人分工、每日进度的唯一权威 |
| `FocusDu/README.md` | 架构图、任务对照表、状态总览（人类看的入口） |
| `FocusDu/docs/协作规范.md` | 分支模型、PR/Review 清单、发版节奏 |
| `FocusDu/docs/接口协议v0.md` | 算法↔客户端协议（R4 对接依据） |
| `FocusDu/docs/接口协议IMU-v0.md` | IMU↔客户端协议（X22/X25 定稿，X23 对接依据；BLE 帧表以固件 README 为准） |
| `FocusDu/docs/页面清单.md` | P01–P14 页面状态镜像 |
| `FocusDu/docs/指标口径表.md` | 指标口径 DRAFT_v0.1（4 个待确认点，D5 定稿） |
| `FocusDu/docs/R3机型适配与验证.md` | 机型参数与采集验证记录 |
| `FocusDu/docs/X46开源视觉模型升级.md` | Pose Full、EfficientDet、P03 校准期模型/时序调度与真机验收清单 |
| `FocusDu/docs/X48侧面机位相对角度归一化.md` | 个人角度零点、侧拍判定、边界与真机验收 |
| `FocusDu/docs/X49机位移动声音重校准提醒.md` | 传感器移动检测、声音通知、App 内重校准与真机验收 |
| `FocusDu/docs/X50姿态状态拆分.md` | 低头/前倾/肩线倾斜独立状态、多标签与兼容说明 |
| `FocusDu/docs/X51注意力状态与上身前倾.md` | 正常/看本机/左右走神/未知与耳肩三维前倾算法 |
| `FocusDu/docs/X52近距与三维肩线校准.md` | 1.15/1.10 近距阈值、前倾符号和三维肩轴 |
| `FocusDu/docs/X53未知状态原因.md` | UNKNOWN 原因、显示格式与优先级 |
