<div align="center">

<img src="app/src/main/res/mipmap-xxxhdpi/ic_launcher_round.png" width="104" height="104" alt="余量 Yuliang 图标" />

# 余量 · Yuliang

**一款纯离线、注重隐私与“可自由支配余量”的原生 Android 个人记账与现金流守护应用**

<p>
  <img src="https://img.shields.io/badge/Android-8.0%2B%20(API%2026)-3DDC84?style=flat-square&logo=android&logoColor=white" alt="Android 8.0+" />
  <img src="https://img.shields.io/badge/Kotlin-2.1.20-7F52FF?style=flat-square&logo=kotlin&logoColor=white" alt="Kotlin 2.1.20" />
  <img src="https://img.shields.io/badge/Jetpack%20Compose-Material%203-4285F4?style=flat-square&logo=jetpackcompose&logoColor=white" alt="Jetpack Compose" />
  <img src="https://img.shields.io/badge/Room-2.7.1-0F9D58?style=flat-square&logo=sqlite&logoColor=white" alt="Room 2.7.1" />
  <img src="https://img.shields.io/badge/Privacy-100%25%20Offline%20%7C%20No%20INTERNET-10B981?style=flat-square" alt="100% Offline" />
  <a href="LICENSE"><img src="https://img.shields.io/badge/License-Non--Commercial-F59E0B?style=flat-square" alt="Non-Commercial License" /></a>
</p>

<p>
  <a href="https://github.com/25672libra/-/releases/latest/download/yuliang-android.apk"><img src="https://img.shields.io/badge/下载最新版_APK-yuliang--android.apk-10B981?style=for-the-badge&logo=android&logoColor=white" alt="直接下载最新版 APK" /></a>
</p>

<p>
  <a href="#直接下载安装">下载 APK</a> •
  <a href="#为什么做余量">设计理念</a> •
  <a href="#界面预览">界面预览</a> •
  <a href="#核心功能">核心功能</a> •
  <a href="#隐私与权限边界">隐私与权限</a> •
  <a href="#技术架构">技术架构</a> •
  <a href="#快速构建">快速构建</a>
</p>

</div>

---

## 为什么做「余量」

传统记账应用擅长告诉你 **“过去花了多少钱”**，但日常消费时最常困扰我们的往往是另外三个问题：

1. **今天还能花多少？** —— 不仅看剩余金额，还要对比周期已过时间，一眼看清消费节奏是否过快。
2. **扣掉必付账单后，手里真正能安心花的钱是多少？** —— 把房租、订阅、分期与专款预留提前锁出，避免把“待付资金”当成“可支配余额”。
3. **现在买下这笔大额消费，未来 30～90 天哪一天会见底？** —— 买前先做本地沙盒测算，提前看见潜在赤字并提供调整建议。

**余量（Yuliang）** 采用纯本地架构（永久不申请 `INTERNET` 权限），将**预算节奏、承诺后余量、现金流预测、资产报告**与**本地三通道自动记账**整合在同一款轻量原生 Android 应用中。

---

## 界面预览

> 以下展示仓库内 `design/` 目录下的核心界面明/暗双主题视觉稿（完整设计规范与 Token 详见 [design/README.md](design/README.md)）。

### 浅色模式 · Light Mode

| 余量首页 | 账本与快速记账 | 现金流预测与买前模拟 | 自动记账悬浮确认卡 |
| :---: | :---: | :---: | :---: |
| <img src="design/_1/screen.png" width="200" alt="余量首页-浅色" /> | <img src="design/_2/screen.png" width="200" alt="快速记账-浅色" /> | <img src="design/_3/screen.png" width="200" alt="现金流预测-浅色" /> | <img src="design/_4/screen.png" width="200" alt="悬浮确认卡-浅色" /> |

<details>
<summary><strong>点击展开：暗黑模式 · Dark Mode（4 张）</strong></summary>

<br />

| 余量首页 | 账本与快速记账 | 现金流预测与买前模拟 | 自动记账悬浮确认卡 |
| :---: | :---: | :---: | :---: |
| <img src="design/dark_mode_1/screen.png" width="200" alt="余量首页-暗黑" /> | <img src="design/dark_mode_2/screen.png" width="200" alt="快速记账-暗黑" /> | <img src="design/dark_mode_3/screen.png" width="200" alt="现金流预测-暗黑" /> | <img src="design/dark_mode_4/screen.png" width="200" alt="悬浮确认卡-暗黑" /> |

</details>

---

## 核心功能

### 1. 余量首页与双环预算节奏
- **双环节奏仪表盘**：基于 Compose `Canvas` 原生绘制，外环展示本周期剩余预算比例（随安全/偏紧/超支自动切换玉绿、琥珀、陶土红），内环展示周期时间进度，实时核算相对时间进度的节余或超支差值。
- **承诺后余量拆分**：透明展示 `真实总余额`、`专款预留` 与 `30 天待付`，算出真正可安心支配的自由余量。
- **今日支出与待确认条**：首页直达当日流水与自动记账待确认队列。

### 2. 多账户账本与单手快速记账
- **高效记账抽屉**：支持支出 / 收入 / 转账分段切换、内置自定义数字小键盘与跨行实时金额保存按钮，支持 `AA 均摊`、`待报销`、`不计入预算` 等快捷属性标签。
- **同名流水一键同步归类**：修改或记录同收支方向、同商户/备注的流水分类时自动识别历史同名记录，默认仅同步「同原分类」防误覆盖，并支持展开明细逐笔勾选剔除后在单事务中原子更新。
- **多账户安全管理**：完整管理微信、支付宝、银行卡、境外卡、现金等账户，提供引用与流水校验的**账户安全删除**机制。
- **境外卡与汇兑损耗统计**：新增**境外卡**账户类型，适配虚拟卡及跨境换汇充值场景；涉及境外卡的转账自动展开「转出金额 / 实际到账」双金额输入，实时核算**汇兑损耗**（或汇兑收益）与损耗率，并在单事务中生成关联汇兑流水——默认**不计入日常预算、仅计入统计分析**，支持编辑自动还原与整组删除联动。
- **多维筛选与搜索**：按时间、账户、分类与关键字快速检索历史流水。

### 3. 资产报告与收支分析（「资产」Tab）
- **多视角净资产曲线**：支持在 `总资产 / 账户类型 / 单账户` 之间切换，提供 `7天 / 30天 / 90天 / 自定义` 时间窗口，原生 Canvas 折线图支持触摸滑动查看逐日详情气泡。
- **收支分析双视图**：内置**月历盈亏热力网格**与**双向柱状图**切换，直观洞察每日收支波动与周期涨跌幅。
- **纯本地长图分享**：通过原生画布渲染报告长图，结合 `FileProvider` 直接调用系统分享，不经任何云端服务器。

### 4. 30/90 天现金流预测、买前模拟与专款计划（「预测」Tab）
- **双曲线保守现金流预测**：结合已承诺固定支出、预期收入与日常预算节奏，绘制未来 30 / 90 天自由余量走势，自动标注**触底最低点**与**发薪 / 大额收入浮标**。
- **买前沙盒模拟**：输入计划消费金额与日期，即时对比模拟前后的最低余量变化；若击穿 `¥0` 警戒线，自动计算缺口日期并给出**延后购买日或每日缩减额度建议**。
- **固定账单、专款预留与原生定时提醒**：管理房租、订阅、周期账单与专款容器，使用零外部依赖的系统 `JobScheduler` 按时推送到期提醒。

### 5. 三通道本地自动记账与实时刹车守护
- **三通道融合捕获**（全部默认关闭、按需开启）：
  - **通知栏监听**：本地解析主流支付平台及多家银行交易通知；
  - **可选无障碍补全**：识别支付完成页及微信好友私聊转账金额；
  - **可选新到动账短信监听**：仅处理新到达的银行动账短信广播。
- **防重与智能学习**：180 秒跨通道融合防重、同槽位重推窗口防误杀、商户规则自动学习、退款自动配对与跨源对账。
- **原生悬浮确认卡 + 实时刹车警示条**：消费后弹出轻量 Compose 悬浮卡（支持 60 秒倒计时），在按钮上方实时提示本笔入账后的**本日剩余额度与 30 天承诺余量影响**；同时内置分品牌保活引导与监听服务存活自愈检测。

### 6. 账单导入与本地无损备份
- **主流账单直导**：支持微信 / 支付宝 CSV 与 XLSX 账单本地解析（内置 XML 解析 XXE 防护），亦支持从系统文件管理器或其他应用直接“分享到余量”触发导入。
- **SAF 本地备份与迁移**：通过 Android Storage Access Framework 导出/恢复全量本地 JSON 备份，并兼容旧版（v1 / v2）备份格式无损迁移。

### 7. 纯离线 AI 财务分析导出（支持 ChatGPT / Claude / Gemini / DeepSeek 等主流 AI）
- **五大维度全景打包**：纯本地将承诺后余量、预算节奏、区间收支结构与近 6 期趋势、固定账单/专款目标及 30/90 天现金流预测整理为 Markdown 报告，并同步生成带 UTF-8 BOM 与防公式注入转义的完整区间 `.csv` 流水明细。
- **内置提问视角与隐私脱敏**：提供「全面财务体检 / 省钱与消费诊断 / 现金流与消费评估 / 纯数据」4 套视角，支持一键隐藏真实账户名、交易对方与备注，发送前可全文预览核对。
- **全端离线交接（零新增权限）**：保持永久不申请 `INTERNET` 权限，支持 Android 系统分享直达 ChatGPT、Claude、Gemini、DeepSeek、豆包、Kimi 等主流 AI 应用（超长自动切换 `.md` 文件分享）、一键复制全文、多文件分享 `.md + .csv`，以及通过 SAF 保存本地文件供电脑/网页端上传；入口位于「我的 → 导出给 AI 分析」与「资产」Tab 顶部左侧星标按钮。

---

## 隐私与权限边界

> **核心承诺：永久不申请 `INTERNET`（联网）权限，永久不申请 `READ_SMS`（读取历史短信）权限。**
> 所有账本数据、自动记账解析、预测运算与图表渲染 100% 在设备本地完成，零遥测、零云端上传。

| 权限 / 系统能力 | 默认状态 | 用途说明 |
| :--- | :---: | :--- |
| `INTERNET` | **永久禁止** | 源码与清单文件均不声明联网权限，物理隔绝数据外泄 |
| `READ_SMS` | **永久禁止** | 绝不读取你的历史短信收件箱 |
| `POST_NOTIFICATIONS` | 按需授予 | 展示自动记账回落横幅与固定账单到期提醒 |
| `SYSTEM_ALERT_WINDOW` | 按需开启 | 消费触发时弹出原生轻量悬浮确认卡（未开启时自动回落通知横幅） |
| `RECEIVE_SMS` | 按需开启 | 仅接收用户开启后新到达的银行动账短信广播，在本地提取金额与账户 |
| 通知监听 / 无障碍服务 | 默认关闭 | 仅在用户主动启用自动记账对应通道后，于本地解析支付通知或支付结果页 |

---

## 技术架构

### 技术栈

| 维度 | 选型与版本 |
| :--- | :--- |
| **开发语言** | Kotlin `2.1.20`（JVM Target 17） |
| **构建工具** | Android Gradle Plugin `8.13.0` · Gradle Version Catalogs |
| **UI 框架** | Jetpack Compose（BOM `2025.05.00`）· Material 3 · Navigation Compose `2.8.9` |
| **数据持久层** | Room `2.7.1`（KSP `2.1.20-2.0.1`）· DataStore Preferences `1.1.4` |
| **异步与序列化** | Kotlinx Coroutines `1.10.2` · Kotlinx Serialization JSON `1.8.1` |
| **测试框架** | JUnit `4.13.2` · Coroutines Test · Room Testing · Robolectric `4.14.1` |
| **系统兼容** | `minSdk 26` (Android 8.0) · `targetSdk 35` · `compileSdk 36` |

### 模块与目录结构

工程采用 **Clean-Room 双模块分层架构**，将全部财务算法与 Android 平台完全解耦：

```text
yuliang-android/
├── core-domain/                          # 纯 JVM Kotlin 领域核心（零 Android 依赖，可独立单测）
│   └── src/main/kotlin/app/yuliang/core/
│       ├── money/                        # 全整数分（Long）金额模型，杜绝浮点精度误差
│       ├── budget/                       # 双环预算节奏与额度引擎
│       ├── ledger/                       # 余额重算与账户口径
│       ├── forecast/                     # 30/90 天现金流预测与买前沙盒模拟引擎
│       ├── planning/                     # 固定账单、专款预留与到期提醒筛选引擎
│       ├── stats/                        # 多维度统计与类币安资产报告引擎（AssetReportEngine）
│       ├── capture/                      # 三通道解析、180s 融合防重、商户学习与刹车建议引擎
│       ├── importer/                     # 微信/支付宝 CSV & XLSX 账单解析与智能分类
│       ├── export/                       # 纯本地 AI 财务分析打包引擎（Markdown 财务全景、提示词模板与 RFC-4180 CSV）
│       └── migration/                    # 本地 JSON 备份编解码与历史版本无损迁移
├── app/                                  # 原生 Android Jetpack Compose 客户端
│   ├── schemas/                          # Room 数据库 Schema 快照（版本演进可追溯）
│   └── src/main/kotlin/app/yuliang/android/
│       ├── data/                         # Room 数据库、DAO、DataStore、Repository（幂等指令 + 乐观锁）
│       ├── capture/                      # 通知监听、无障碍、动账短信接收、悬浮确认卡与保活引导
│       ├── reminder/                     # 基于原生 JobScheduler 的固定账单周期提醒
│       └── ui/
│           ├── theme/                    # 统一 Light/Dark Design Token（色彩、等宽数字排版、间距）
│           ├── components/               # 双环卡、快速记账抽屉、图标注册表与共用卡片
│           ├── home/                     # 「余量」首页
│           ├── ledger/                   # 「账本」流水页
│           ├── assets/                   # 「资产」资产报告页与本地长图分享
│           ├── forecast/ & planning/     # 「预测」现金流预测、买前模拟、计划与统计
│           ├── accounts/ & imports/      # 账户管理与账单导入
│           ├── export/                   # 「导出给 AI 分析」页面与系统分享、剪贴板、SAF 交接工具
│           └── capture/ & settings/      # 自动记账配置、待确认队列与「我的」设置页
└── design/                               # 4 大核心界面 × 明/暗双主题视觉稿与设计规范
```

**工程关键设计亮点**：
- **金额全整数分存储**：核心领域与数据库全部使用 `Long`（分）表达金额，界面统一启用等宽数字（`tnum`），杜绝浮点舍入误差与数值跳动。
- **财务写操作一致可控**：所有账务写入经由统一的 `CommandReceipt` 幂等校验与 `revision` 乐观锁保护，保障并发写入和跨源记账时的数据一致性。
- **零硬编码 Design Token**：全应用遵循明/暗双主题语义 Token，深色模式通过三层深海蓝灰明度差与微亮描边建立克制的视觉层次。

---

## 直接下载安装

- 👉 **[直接下载最新版 APK（yuliang-android.apk）](https://github.com/25672libra/-/releases/latest/download/yuliang-android.apk)**（永久直链，自动指向最新 Release）
- 📦 **[查看全部发布版本与更新日志](https://github.com/25672libra/-/releases/latest)**

> **安装提示**
> - 支持 **Android 8.0（API 26）及以上**机型；首次侧载请在系统弹窗中开启“允许来自此来源的应用”。
> - 应用采用**纯离线架构**（`AndroidManifest.xml` 永久不声明 `INTERNET` 权限），不会上传任何个人账本数据。
> - 同签名新版 APK 可直接覆盖安装升级，完整保留手机端已有账本、计划与专款数据。

---

## 快速构建

### 环境要求
- **JDK**：JDK 17 或 JDK 21（Gradle 构建配置已启用 Kotlin JVM Toolchain 21 / Java 17 字节码目标）
- **Android Studio**：建议最新版（支持 AGP `8.13.0` 与 `compileSdk 36`）
- **Android 设备 / 模拟器**：Android 8.0（API 26）及以上

### 克隆与编译

```bash
# 1. 克隆仓库
git clone https://github.com/25672libra/-.git yuliang-android
cd yuliang-android

# 2. 编译 Debug APK
./gradlew :app:assembleDebug

# 3. 运行核心领域单测、App 单元测试与 Lint 检查
./gradlew :core-domain:test :app:testDebugUnitTest :app:lintDebug
```

Windows PowerShell 下将 `./gradlew` 替换为 `.\gradlew.bat` 即可；编译完成后，Debug 安装包位于：

```text
app/build/outputs/apk/debug/app-debug.apk
```

---

## 项目进度

- [x] **Phase 1**：双模块架构、Room 账本底座、快速记账抽屉、账单导入（CSV/XLSX）与 SAF 本地备份迁移
- [x] **Phase 2**：固定账单计划、专款预留、30/90 天现金流预测、买前沙盒模拟与收支统计
- [x] **Phase 3**：通知监听 + 可选无障碍 + 可选新到动账短信三通道融合自动记账、悬浮确认卡与分品牌保活自愈
- [x] **Phase 4**：悬浮卡实时余量刹车警示条、原生 `JobScheduler` 固定账单定时提醒与全局微动效打磨
- [x] **Phase 5**：底部「资产」Tab（多视角净资产曲线、月历/柱状图收支分析、本地长图分享）与账户安全删除
- [x] **AI 分析交接**：纯离线「导出给 AI 分析（支持 ChatGPT / Claude / Gemini / DeepSeek 等主流 AI）」全景打包、隐私脱敏与系统分享 / 复制 / SAF 文件导出
- [x] **境外卡与汇兑损耗**：新增境外卡账户类型、转出/实收双金额转账、默认不计入预算但计入分析的汇兑损耗/收益统计，以及编辑与删除原子联动
- [ ] **持续演进**：整体 UI 美术质感进一步升级、更多国产 ROM 机型真机保活适配与实机预览图补充

---

## 开源协议

本项目采用 [非商业开源许可协议（Non-Commercial License）](LICENSE)：你可以自由地用于**个人学习、研究与非商业使用、修改和分发**（需保留原始版权与协议声明），**严禁任何形式的商业用途**。如需商业授权，请联系作者另行获取书面许可。

---

<div align="center">

如果这个项目对你有启发，欢迎点个 **Star** 支持！

</div>
