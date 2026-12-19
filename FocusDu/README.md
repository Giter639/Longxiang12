# FocusDu · 专注有度 —— 客户端工程

![CI](https://github.com/Giter639/Longxiang12/actions/workflows/ci.yml/badge.svg)

> OPPO Android 学习过程反馈与专注管理助手 · 龙翔小分队
> R1 软件工程（骨架/番茄/提醒/报告）｜R2 需求与质量（口径/文案/回归）｜R3 采集与设备（取流/校准/权限）｜R4 人工智能（算法/状态机/答辩）
>
> **当前状态**：R1 全量完成 ✅｜R3 取流、校准、权限与软拦截代码已接入 ✅（待 OPPO 真机验收）｜R4 MediaPipe Face + Pose Full + EfficientDet-Lite0 场景检测已默认接入；X48–X57 已完成状态、提醒与报告升级；X58 接入混合影子基础设施；X59 新增 OPPO 七场景训练数据采集引导；X60 增加历史训练 CSV 一键补发；X61 支持删除单次训练数据；X62 修复删除列表空白；X63 增加主用户身份过滤；X64 优化离场分级宽限；X65 修复上半身在场被误取消；X66 修复返回设置页时滚动位置丢失；X67 将位置锚点降为辅助信息；X68 增加多候选、多帧与会话内模板自适应；X69 进入本轮报告自动生成最新报告，并补齐近7轮历史报告入口与圆环裁切修复；X70 将肩线倾斜与耳朵可见性解耦；X71 增加正中/左前/右前机位模式与侧视单耳镜像估算；X72 修复P06并排按钮因文案换行导致的上下不齐平；X75 Pose 固定使用 Full；X76 修复休息期间息屏/切后台未累计「已离开屏幕」时长；X77 校准期降负载并修复启动/断流时序；X78 校准与调试小窗显示具体缺失 Pose 关键点；X79 校准时限放宽至 15 秒、重校准提示不再覆盖主状态；X80 Pose 新鲜度改按到达时间并支持 800ms 单帧沿用；X81 统一报告休息时长口径（以休息校验为准）并修复息屏后休息结束不自动跳转本轮报告；X82 校准增加第二步「读写姿势」，低头/前倾/肩线判定线随读写姿势下移，写作业不再被判低头；前倾角缺失时按读写俯仰落差估算前倾线（X82 遗留修复）；X82 复测修复前倾误报并新增「趴着」状态；X83 主用户身份识别稳定化：以脸为准、双人竞争、待确认冻结；X84 模型量化评测中心：规则 vs 时序多版本（i20/i40/i61）对比报告与历史趋势｜CI 全绿

## 一句话架构

单 Activity + Fragment 导航；引擎（番茄/提醒/报告/视觉接入）全部是进程级单例，
状态用 StateFlow 汇入 `AppSessionViewModel`（统一状态容器）；数据只有一条路 ——
埋点 `Tracker.log()` → Room → 指标引擎重算 → 报告。**没有第二条数据通路。**

```
CameraXStreamer(R3 已实装) → MediaPipeVisionEngine(FaceLandmarker + Pose Full + EfficientDet-Lite0，R4 已默认绑定) → StateStreamDebouncer(防抖+断流兜底)
        → P07 实时小窗 / StateSpanLogger(持续段埋点) / RiskEventWire(演示接线→R4事件源替换)
        → ReminderEngine(短时只记录/边缘触发/具体原因冷却90s/默认不限次数) → TTS / 通知 / P08 / P06 横幅
MediaPipe 特征 → HybridFeatureWindow(过去3秒) → HybridTemporalModel → HybridShadowEngine(默认关闭/仅日志)
PomodoroEngine(单调时钟+检查点恢复) → 前台服务 → FOCUS→BREAK 自动跳 P09 → 休息校验 RestValidator
        → FINISHED 自动跳 P12 → ReportDashboard(环形图/风险构成/时间线/历史对比) → MetricsCalculator(埋点重算)
        → HistoryComparator(近7次中位, 样本<3降级) → P13 趋势折线图 / P14 对比
```

## 快速开始

0. **★ 工程必须放在纯英文路径**（如 `C:\dev\Longxiang12`）——中文路径下单测会因 AGP 已知 bug 报 ClassNotFoundException
1. Android Studio（Koala+，JDK 17+）打开 `FocusDu/`；
2. `FocusDu/local.properties` 写上你的 `sdk.dir`；
3. 双击仓库根目录 **`启动器.bat`**：自动拉起模拟器/连真机、点亮屏幕、打开 App（已装则秒开）；
4. 构建与测试：`./gradlew :app:assembleDebug :app:testDebugUnitTest`（CI 每次都会自动跑同一套）；
5. UI 文案全部在 `FocusDu/app/src/main/res/values/strings.xml`（R2 唯一入口）。
6. 每个任务从最新 `main` 创建独立分支，完成后 PR 到 `main`；CI 绿、至少 1 人 Approve、手动 Merge 三项缺一不可。

## 模块与任务对照

| 任务ID | 模块 | 位置 | 状态 |
| --- | --- | --- | --- |
| X02 | 单 Activity + 导航 + 统一状态容器 | `MainActivity` / `res/navigation` / `ui/common/AppSessionViewModel` | ✅ |
| T3-01/02 | 三种番茄模式 + 计时恢复（息屏 30min 误差<2s） | `pomodoro/PomodoroEngine` + `PomodoroService` | ✅ 实测 |
| T3-03 | 分级提醒引擎（只记录/边缘/具体原因冷却90s/默认不限次数） | `reminder/ReminderEngine`（P06 横幅触达） | ✅ 实测 |
| T3-04 | 休息页与恢复校验 | `ui/pages/P09RestPage` + `report/RestValidator` | ✅ 实测 |
| X18 | 状态机客户端接入（防抖+断流 3s 兜底） | `vision/StateStreamDebouncer` | ✅ 实测 |
| X11 | CameraX 取流与机型适配 | `vision/CameraStreamer`（`CameraXStreamer` 已绑定） | ✅ R3 已合入 |
| T1-02/03 | 校准采集（5–15s）与质量校验 | `vision/CalibrationSession`（P03 页已接） | ✅ R3 已合入 |
| T1-04 | 个人基线 | `vision/Baseline` + `BaselineCalculator`（MediaPipe 真引擎消费） | ✅ 代码已接入 |
| T7-03 | Room 存储与容量滚动 | `data/db/` + `data/RollingCleaner` | ✅ |
| T6-01/02/03 | 报告七区块卡片 / 指标引擎 / 历史对比 | `report/`（`ReportGenerator.buildSections` + `MetricsCalculator` + `HistoryComparator`） | ✅ |
| X37 | APK UI 复刻、四栏导航、设置整合、自定义专注时长 | `MainActivity` / `HomePage.kt` / `GuardPages.kt` / `PomodoroPreferences` | ✅ |
| X38 | 统一校准页与专注页摄像头预览 | `ui/common/CameraPreviewBox` + `CameraXStreamer`（共用 640×480 取流与 3:4 FIT_CENTER 显示） | ✅ |
| X42 | 极端低头兜底与眼镜反光降级 | `FaceLossHeadDownTracker` + `FaceFeatureMapper` + `DrowsinessDetector` | ✅ 单测通过，待 OPPO 真机标定 |
| X43 | App 内姿态调试小窗 | `PostureDebugHud` + `DebugPreferences` + 设置页开关 | ✅ 模拟器交互验收 |
| X44 | 五栏导航与真实计划任务系统 | `PlanTaskRepository` + `P16PlanPage` + `TaskReminderScheduler` + 首页/专注任务绑定 | ✅ Room v3、提醒与交互实测 |
| X45 | 全局视觉统一、专注氛围与趋势双子页 | `colors` / `P06PomodoroPage` / `FocusAtmospherePreferences` / `P13TrendCenterPage` | ✅ 模拟器交互验收 |
| X46 | 开源视觉升级：Pose Full + EfficientDet-Lite0 | `MediaPipeVisionEngine` / `PosePostureMapper` / `PostureDebugHud` / P03+P06 检测框 | ✅ 构建与 215 个单测通过，待 OPPO arm64 真机验收推理/功耗 |
| X47 | 修复在场标志取反（在位误判「离开」） | `vision/Presence` + `MediaPipeVisionEngine` 接线 + `PresenceTest` | ✅ 220 个单测通过，vivo 真机调试小窗实测在位不再报 AWAY |
| X48 | 侧面机位相对角度归一化 | `AngleNormalizer` + `MediaPipeVisionEngine` + P07/HUD 相对角展示 | ✅ 225 个单测通过，待侧面机位真机验收 |
| X49 | 机位移动检测、声音提醒与重新校准 | `CameraMoveTracker` + `CameraCalibrationStateStore` + `CameraMoveNotifier` + P06/P11 提示 | ✅ 229 个单测通过，待 OPPO 通知声音与传感器真机验收 |
| X50 | 姿态状态拆分：低头 / 前倾 / 肩线倾斜 | `PostureDetector` + `FusionStateMachine` + 多姿态标签 | ✅ 233 个单测通过，待实时窗口真机验收 |
| X51 | 注意力状态重分类与上身前倾代理 | `AttentionStateTracker` + `UpperBodyLeanAnalyzer` + `FusionStateMachine` | ✅ 246 个单测通过，删除离屏并加入正常/看本机/左右走神/未知 |
| X52 | 近距阈值、前倾方向与三维肩线校准 | `DistanceMonitor` + `UpperBodyLeanAnalyzer` + Room v5 | ✅ 249 个单测通过，偏近 1.15/1.10、前倾正值、三维肩轴 |
| X53 | 未知状态原因分类 | `UnknownReason` + `UnknownReasonUi` + StateStream | ✅ 254 个单测通过，显示“未知（原因）” |
| X54 | 开始专注时统一提示机位校准 | 首页任务卡及番茄钟四模式共用 5 秒提示，设置可恢复；点「查看校准建议」暂停，返回后手动继续或开新一轮 | 9 条提醒与计时单测，设备交互待实测 |
| X55 | 修复机位移动误报（点开始就判「手机被移动过」） | `DeviceMotionClassifier` + `CameraFrame.isCameraRelocated` + `CameraMoveTracker` 开始后 5 秒宽限 | ✅ 269 个单测通过，轻点/晃动不算，真转动或拿起才提醒 |
| X56 | 按原因区分的普通话语音提醒 | `ReminderReason` + `ReminderReasonResolver` + `ReminderVoicePlayer` + 静默语音通知渠道 + P11 开关与试听 | ✅ 280 个单测、Debug 构建与 Release lintVital 通过；待 OPPO 真机验证 TTS、后台与勿扰 |
| X57 | 本轮报告可交互数据可视化 | `ReportDashboardData` + 环形图/时间线/对比条 + P12 重构 + 低数据降级 | ✅ 282 个单测、Debug/Release 构建与 Release lintVital 通过；PixelTest 模拟器交互验收 |
| X58 | 规则 + 时序模型混合影子模式 | `HybridFeatureWindow` + `HybridTemporalModel` + `HybridShadowEngine` + `HybridStatePolicy` + P11 开关/导出 | ✅ 289 个单测；默认仅影子日志，不接管界面；待补齐第4人并由 OPPO 真机采集影子样本 |
| X59 | OPPO 七场景训练数据采集模式 | `P17TrainingCapturePage` + 场景清单 + 过程指南 + 自选轮数 + 自动倒计时 + 普通话语音引导 + CSV 分享 | ✅ 292 个单测；Debug/Release 待真机采集验收 |
| X60 | 训练 CSV 补发与 ZIP 打包 | `TrainingCsvArchive` + P17 顶部“已保存的 CSV” + 全部发送 | ✅ 294 个单测；Debug/Release、Release lintVital 通过，待 OPPO 覆盖安装验收旧数据 |
| X61 | 删除单次训练数据 | `TrainingCsvArchive` 文件名解析/安全删除 + P17 完成弹窗删除 + 已保存列表管理 | ✅ 297 个单测；Debug/Release、Release lintVital 通过，待 OPPO 真机验收 |
| X62 | 修复删除 CSV 列表弹窗空白 | P17 自定义可滚动列表（场景/轮数、时间、文件名三行） | ✅ 297 个单测、Debug/Release、Release lintVital；PixelTest 模拟器显示与删除验证通过 |
| X63 | 主用户身份过滤 | MobileFaceNet + OSNet + LiteRT + 统一过滤层 + P03/P17 校准模板 + Room v6 | ✅ 303 个单测、端侧模型仪器测试、Debug/Release 待真机调阈值 |
| X64 | 主用户离场分级宽限 | `PrimaryIdentityGracePolicy` + 主用户人物框匹配 | ✅ 305 个单测；Debug/Release、Release lintVital 通过，待 OPPO 真机验收 |
| X65 | 修复低头/转头误判离开 | 上半身身份作为独立在场证据，不再被人脸身份失败覆盖 | ✅ 305 个单测；Debug/Release、Release lintVital 通过，待 OPPO 真机复测 |
| X66 | 修复返回设置页时滚动位置丢失 | `fragment_page.xml` 根 ScrollView 增加 `page_scroll` id，返回时系统自动恢复滚动位置 | ✅ 305 个单测；PixelTest 模拟器复现修复前后对比通过 |
| X67 | 位置锚点降级为辅助信息 | 身份识别与位置锚点解耦；锚点偏移触发重新校准，不再过滤主用户 | ✅ 306 个单测；Debug/Release、Release lintVital 通过，待 OPPO 真机复测 |
| X68 | 多候选、多帧与自适应模板 | 最多 2 脸/2 人体候选、3 次滑动窗口 2/3 确认、会话内上半身模板 EMA | ✅ 310 个单测；Debug/Release、Release lintVital 通过，待真机验收 |
| X69 | 本轮报告自动生成与历史报告入口 | P12 进入即自动生成/加载最新报告并移除手动按钮；P13 增加近7轮报告入口；修复分布圆环左右裁切 | ✅ 315 个单测；Debug/Release、Release lintVital 通过，待界面验收 |
| X70 | 肩线倾斜独立计算 | 双肩可见且已有肩轴基线即可计算肩线倾斜，不再要求当前帧双耳；前倾逻辑保持不变 | ✅ 320 个单测；Debug/Release、Release lintVital 通过 |
| X71 | 三机位模式与侧视上半身 | P02 三按钮改为正前方/左前方/右前方；侧视使用双眼+单耳镜像估算耳朵中点；校准校验上半身基线；P06/P07 显示当前机位 | ✅ 323 个单测；Debug/Release、Release lintVital 通过 |
| X72 | 修复P06并排按钮不齐平 | `BasePageFragment.addRowButton` 行内按钮固定同高、文字居中、最多两行，并统一左右间距，使「查看实时状态与 AI 判读」与「查看趋势」及三种模式按钮上下对齐 | ✅ 323 个单测；vivo 真机验证两行按钮齐平 |
| X75 | Pose 固定使用 Full | 移除 Pose Lite 加载及低帧率自动回退；Pose Full 加载失败时停用 Pose 并标记 unavailable，其余视觉链路继续运行 | ✅ 337 个单测；Debug/Release、Release lintVital 通过 |
| X76 | 修复休息时离开屏幕计时为0 | `RestValidator` 在视觉 AWAY 之外把「息屏/应用退到后台」也算作离开屏幕（与视觉离开取并集、不重复计时），`MainActivity` onStart/onStop 驱动；休息中实时累计和结算结果同步修正 | ✅ 340 个单测；真机待验 |
| X77 | 校准阶段模型与时序优化 | P03 取流 30→20fps；EfficientDet 校准期 2→1Hz 仅保留人物多人保护，身份 Face+Body 保持 2Hz、Pose Full 保持 4Hz；跳过眨眼/困倦/注意力/离屏/融合/影子特征；增加 1.5s 首帧启动宽限并改按样本到达时间判断断流 | ✅ 342 个单测；Debug/Release、Release lintVital 通过；待 OPPO 真机实测 |
| X78 | Pose 上半身关键点缺失诊断 | `poseDiagnostics` 记录鼻、双眼、双耳、双肩 7 点的置信度与可用性；调试小窗展开顶部显示逐点置信度和缺失点，P03 校准状态实时追加缺失点（含索引） | ✅ 346 个单测；Debug/Release、Release lintVital 通过；待 OPPO 真机实测 |
| X79 | 校准时限放宽与重校准提示调整 | 将 P03 最长有效校准时长从 10 秒调整为 15 秒，保留 150 帧与 5 秒下限，兼容约 12.5fps 设备；同时“机位已移动”不再覆盖已定义姿态或具体未知原因，作为独立提示显示 | ✅ 349 个单测；Debug/Release、Release lintVital 通过；待 OPPO 真机复测 |
| X80 | Pose 到达时间新鲜度与单帧缓存 | 新鲜度改为按 Pose 结果到达时间判断，不再用 Face/Pose 帧时间戳相减；单帧空结果在非校准阶段最多沿用上一帧 800ms，校准/身份采集禁用缓存；诊断拆为暂无新结果、单帧沿用、持续未检出、画面无人四类 | ✅ 356 个单测；Debug/Release、Release lintVital 通过；待 OPPO 真机复测 |
| X81 | 报告休息口径统一与结束自动跳转 | `MetricsCalculator` 存在 `REST_VALIDATED` 时以 RestValidator 结算的离屏时长为准、不再与 BREAK 视觉段重复计数；`ReportGenerator` 读本轮埋点时合并内存镜像，休息校验结果刚记录未落盘也不漏；`MainActivity` 相位导航在后台时延后到 onStart 执行，息屏/重建后停在休息页且本轮已结束会自动进入本轮报告 | ✅ 360 个单测；模拟器息屏场景已验；真机待验 |
| X82 | 两点校准：录读写姿势，写作业不再被判低头 | 真机实测写作业时头比「正对手机」的校准零点低 37°～41°，而低头线只有 20°，整段写作业被判高风险。P03 改为两步：第一步坐正照旧，第二步摆出平时读写姿势再采一次（可跳过、失败可重试、姿势没有明显更低会提示重摆）；`PersonalBaseline.studyPosture` 入库（Room v7），`StudyPostureThresholds` 按它推导低头/前倾/肩线判定线并延伸注意力正常区，引擎按基线重建判定器；没录读写姿势的旧基线沿用原阈值、只在设置页提示重新校准。复测修复：前倾角缺失/偏小时估算下限 30° 且不低于低头线 0.6 倍，写作业不再误报前倾；趴低改为「趴着」状态（在桌证据 + 头部极低/上身前倾 ≥1.2s，不判离开），提醒归 POSTURE、报告单列 | ✅ 397 个单测；Debug/Release 构建；待真机复测 |
| X83 | 主用户身份识别稳定性 | 以脸为准：脸 MISMATCH 时禁止上半身升级；仅脸 UNCERTAIN 且上半身严格匹配+锚点正常时 `body_rescue` 只维持在场。新增 `PrimaryIdentityStateMachine` 三态（无证据/待确认/已锁定）；双人同框需领先 ≥0.10 且连续 3 帧才锁定，否则待确认冻结、3s 后提示「画面里有多人，难区分」；双阈值迟滞（脸 0.50/0.36、半身 0.72/0.50，退 5 帧/1.5s）；人脸短丢 ≤1.2s 保持锁定；模板带版本；HUD 显示候选数/次选相似度/分差 | ✅ 407 个单测；Debug/Release 构建；待真机双人场景验收 |
| X84 | 模型量化评测中心 | 离线 JVM 评测（`:app:modelEvaluation`，不参与生产）：同一 held-out 数据集（按 participant 分组防泄漏）对比规则模型组与时序模型 i20/i40/i61 三版本；输出 Accuracy/Precision/Recall/F1、混淆矩阵、切换 F1、平均检测延迟；`history.json` 追加版本记录、F1 下降 ≥0.02 标红；数据集与报告标注 synthetic/real-device 来源 | ✅ 首版报告：规则宏 F1 0.846；时序 held-out 0.987/0.987/0.994（+0.148 达标）；LOPO 0.716/0.728/0.717（i61 回落，轮数提升不稳定，需真机数据复核） |
| T5-01/T7-01 | 提醒人格、机位引导与首次引导文案 | `res/values/strings.xml` | 🟡 文案已完成，待 X19/X20/X21 UI 接入 |
| T4-03/T4-05 | 限制应用拦截页 + 紧急放行 | `ui/pages/P10GuardInterceptPage` + `guard/` | ✅ 代码已接入，待 OPPO 真机验收 |
| T2-01~10 | 7 类视觉指标 + 六态融合 | `MediaPipeVisionEngine` + `vision/algo/` | ⚠️ 已接入，精度指标待真机验证 |

## 三人接入指南

**R3（采集/设备）——代码已完成，待真机验收**：CameraX、校准、权限、P10 前台检测与软拦截均已接入；剩余重点是 OPPO 真机下的延迟、紧急放行、性能和兼容验证。

**R4（算法）——已接入，待真机标定**：`MediaPipeVisionEngine` 已默认绑定 FaceLandmarker、Pose Full 和 EfficientDet-Lite0。X48 将原始头部角减去个人校准零点，手机可在脸部正面或侧面拍摄；原始角继续落盘，相对角用于判定和解说。Pose 输出肩线、躯干/耳肩/鼻肩几何，目标检测提供人物与手机辅助证据。X77 将 P03 校准改为 20fps 专用模式：EfficientDet 降至 1Hz，跳过非校准判定计算，并用首帧宽限与样本到达时间避免误报断流。真机需验证侧拍精度、检测框镜像、30 分钟温升和耗电。

**R2（需求/质量）**：不动代码。文案只改 `strings.xml`；口径定稿走 `docs/指标口径表.md`（4 个待确认点签字后改 `MetricDefs.kt` 常量并升版本号）。

**AI 协作**：仓库根 `AGENTS.md` / `CLAUDE.md` 定义了 AI 工具的协作工作流与边界。

## 硬规则（破坏一条 = 打回 PR）

1. **全 App 只有一个 Activity**；新页面 = 新 Fragment + nav_graph 一行 + strings 一行。
2. 页面状态只从 `AppSessionViewModel` 取；**禁止**在页面里直连数据库或 new 引擎。
3. 计时只用 `MonotonicClock`，禁止 `System.currentTimeMillis()` 参与任何时长计算。
4. 数据记录只走 `Tracker.log()`；报告只从埋点重算，不允许旁路统计。
5. 文案进 `strings.xml`，禁止代码写死中文（R2 唯一入口）。
6. 口径常量只在 `MetricDefs`；**接口协议（VisionSample/CameraStreamer）变更必须 R1+R4 双方在同一 PR 确认**。

## CI

每次 push / PR 自动：构建 APK + 跑全部 **407 个单测**（息屏恢复、提醒原因/冷却/优先级、报告风险分项/时间线、混合特征窗口/树推理/路由保护、七场景采集计划/轮数/CSV、指标重算、样本降级、断流兜底、校准采集/到达时间时序/15秒时限、Pose 几何与关键点缺失诊断、Pose 到达时间与800ms缓存、场景检测映射、相对角度、机位移动、重校准原因优先级、注意力状态、耳肩前倾、三维肩线、未知原因和语音文案等）。
`main` 分支保护：**CI 绿 + 至少 1 人 Approve + 手动合并**，三者缺一不可（含 ADMIN）。

## 已知边界

- MediaPipe 真引擎已成为默认绑定；X46 新增 Pose Full 与 EfficientDet-Lite0，各项精度、模型 FPS、温升与耗电仍需 OPPO arm64 真机验证；
- X51 的“身体前倾”使用可见耳肩三维向量作为上身代理，不使用桌面场景中通常不可见的髋部；方向正负仍需真机确认；
- 侧面机位通过个人角度零点消除静态偏差，但手机与正常视线夹角建议不超过约 45°；角度过大时单侧脸部遮挡会降低关键点稳定性；
- X49 已同时监听陀螺仪和加速度计；软件只能判断“手机移动过”，不能仅靠传感器知道移动后的绝对机位，因此需要用户重新校准；
- 极端低头在脸部消失且身体仍可见时进入低头疑似；眼部区域强反光时停用眨眼/闭眼特征，仅保留点头与哈欠降级；
- MediaPipe 原生库没有 x86_64 JNI，当前 x86_64 模拟器需回退 Mock 或改用 arm64 真机；
- P10 已接入权限、前台检测与软拦截，待 OPPO 真机验证；P11 人格与主题待文案及选择界面接入；
- X56 使用手机本地中文 TTS；不同 OPPO 系统版本的实际声线由系统语音引擎决定，TTS 不可用时回退默认通知音；
- X58 当前模型只覆盖 3 位可用参与者的 6 类数据，因果留一人平均 F1 为 `0.586`，仅允许影子模式；不可删除现有规则或直接用于提醒；
- 视觉样本按 1 条/秒落盘（`MetricDefs.SAMPLE_PER_SEC`），与 X11 取流 8fps 是两个口径；
- 口径整体 DRAFT_v0.1（`docs/指标口径表.md`），D5 前定稿；冻结前报告数字不得写进对外材料。
