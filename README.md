# GoldenAAPS

基于开源项目 [AndroidAPS (v3.4.2.3)](https://github.com/nightscout/AndroidAPS) 的深度定制与增强版本，重点针对 **Medtronic 712 / 715 泵 + RileyLink / OrangeLink** 稳定性、中文界面体验以及与开源单机 [闭环助手（LoopBridge）](https://github.com/bangbang2333/LoopBridge) 的本机配合进行了专项优化。

> 本仓库保留上游 `3.4.2.3` 完整提交历史，所有定制改动均透明可查（可执行 `git diff 3.4.2.3..main` 逐行审阅），遵循上游 **GNU AGPL-3.0** 开源协议。

---

## 主要增强与定制内容

- **Medtronic 712 / 715 & RileyLink / OrangeLink 稳定性加固**
  - 缩短大剂量下发延迟，强化大剂量发送保护、状态恢复与历史对账机制；
  - 对未送达大剂量进行更快失败判定与清晰的重试提醒分类，减少长时间卡队列；
  - 优化 RileyLink / OrangeLink 蓝牙连接策略、电池周期读取与唤醒锁管理。
- **闭环与队列可靠性改进**
  - 增加 SMB 间隔保护与队列状态反馈，隔离投递异常通知，保持治疗时间线反馈一致；
  - 去重闭环助手（LoopBridge）兼容广播，避免重复读数干扰。
- **中文界面与日常体验优化**
  - 美敦力泵页面采用**金色泵外观与流光闪烁动画**；
  - 完善多处简体中文翻译与美敦力历史记录中文格式化展示；
  - 修复缺失 Git 元数据时可能导致的启动崩溃；
  - 默认跳过新手目标（Objectives）锁定步骤，方便有经验的闭环用户直接配置使用（`skipObjectives = true`）；
  - 保留官方 `AAPS` 应用图标，应用名称为 `GoldenAAPS`，采用独立包名 `info.nightscout.goldenaaps`（可与原版 AndroidAPS 并存安装，不会覆盖原有 AAPS 与数据），且所有广播 Action 名称保持原版完全一致。

---

## 如何在 GitHub 上直接打包下载 APK（无需安装开发工具）

本仓库**不直接提供成品 APK 下载**，请 Fork 到你自己的 GitHub 账号下自行编译：

1. 点击本页面右上角的 **Fork**，把仓库复刻到你自己的 GitHub 账号下。
2. 打开你自己 Fork 后的仓库，点击顶部菜单 **Actions**（若提示启用 Workflows，点击绿色按钮启用）。
3. 在左侧选择 **Build GoldenAAPS APK**，点击右侧 **Run workflow** 开始云端编译（首次约需 5～10 分钟）。
4. 构建完成后，点进运行记录，在底部 **Artifacts** 下载 `GoldenAAPS-APK`，解压后即可安装到 Android 手机。

> **覆盖升级小提示**：如未配置签名 Secrets，云端会自动生成临时签名以便直接安装；如希望以后每次同步更新都能**直接覆盖安装并保留数据**，可在自己 Fork 仓库的 **Settings → Secrets and variables → Actions** 中添加以下 4 个 Secrets：
> - `RELEASE_STORE_BASE64`（`.jks` 文件的 Base64 文本）
> - `RELEASE_STORE_PASSWORD`
> - `RELEASE_KEY_ALIAS`
> - `RELEASE_KEY_PASSWORD`

---

## 本地编译（开发者）

环境要求：JDK 17+（推荐 JDK 21）与 Android SDK。

```bash
# 编译 fullDebug 包
./gradlew :app:assembleFullDebug

# 编译 fullRelease 包（配合 RELEASE_STORE_* 环境变量可自动签名）
./gradlew :app:assembleFullRelease
```

---

## 免责声明与开源协议

- **非医疗器械声明**：本软件仅供个人学习、研究与 DIY 闭环技术交流，**不属于医疗器械，不提供任何医疗建议、诊断或治疗保证**。胰岛素输注具有高度风险，请务必充分理解闭环原理并在专业医疗指导下谨慎使用，自行构建与使用的全部风险由使用者本人承担。
- **开源协议**：本项目作为 [AndroidAPS](https://github.com/nightscout/AndroidAPS) 的衍生作品，继续完整遵循 **GNU Affero General Public License v3.0 (AGPL-3.0)** 开源协议，详见 [LICENSE.txt](LICENSE.txt)。
