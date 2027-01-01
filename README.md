# DeskClock CN Holiday Fix

一个面向 **LSPosed / Vector (libxposed API 102)** 的极简 Xposed 模块，用于在 **HyperOS 国际版 / 台版（Global / TW ROM）** 自带时钟（`com.android.deskclock`）中无副作用地解锁**中国大陆法定工作日 / 法定节假日（含调休）**闹钟及官方节假日数据更新。

## 原理

HyperOS 国际版 / 台版自带的 `MIUIDeskClockGlobal.apk` 内部仍完整保留了大陆法定节假日模块（`HolidayHelper` / `HolidayInstance` / `HolidayUtil`）、离线节假日数据（`res/raw/holiday.json`）以及小米官方在线更新接口（`https://api.comm.miui.com/holiday/holiday.jsp`），只是在 UI 与初始化入口被 `Util.isInternational()` 和联网授权状态屏蔽。

本模块仅作用于 `com.android.deskclock`，且**不全局篡改 `Util.isInternational()`**（避免触发小爱铃声、天气铃声、早报、国行 CTA 隐私弹窗等副作用），而是精准处理：

1. **解锁重复周期选项**：仅在 `RepeatAlarmController.initRepeatAlarmAdapterData()`、`AlarmRepeatAdapter.setData()` / `setRepeatItemChecked()`、`BedtimeGuideActivity.initData()` 执行期间放行国内重复周期列表（显示“法定工作日（智能跳过节假日）”与“法定节假日（智能跳过工作日）”）。
2. **启动初始化与定时同步**：在 `DeskClockApp.onCreate()` 后补调 `HolidayHelper.init()` 并注册节假日定时更新任务 `JOB_SCHEDULE_UPDATE_HOLIDAY_ID`；若本地内置数据缺少当前年份，则在后台自动向小米官方接口同步一次最新数据。
3. **恢复设置页手动更新入口**：在 `SettingsFragment.onCreatePreferences()` 后恢复“更新节假日信息（`holiday_update`）”选项。
4. **精准放行节假日联网校验**：仅在选择法定工作日/节假日、点击更新节假日、以及执行节假日更新 Job 时放行 `UserNoticeUtil.isNetPermissionAgreed()`。

## 要求

- 支持 **libxposed API 102** 的框架（如 **Vector** 或新版 **LSPosed**）
- Android 10+（HyperOS Global / TW 等版本自带小米时钟 `com.android.deskclock`）

## 使用方法

1. 从 [Releases](https://github.com/ZiYueCommentary/deskclock-holiday-fix/releases) 下载并安装最新的 APK。
2. 在 Vector / LSPosed 中启用 **DeskClock CN Holiday Fix**（作用域自动锁定 `com.android.deskclock`）。
3. 强行停止一次系统「时钟」应用，然后重新打开。
4. 进入 **时钟 → 右上角设置 → 更新节假日信息** 可随时手动同步最新调休表；新建或编辑闹钟时，在 **重复** 中即可选择 **法定工作日 / 法定节假日**。

## 许可证

本项目基于 [MIT License](LICENSE) 开源。
