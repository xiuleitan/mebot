# mebot

[English](README.en.md)

![Android 8.0+](https://img.shields.io/badge/Android-8.0%2B-3DDC84)
![Kotlin](https://img.shields.io/badge/Kotlin-Jetpack%20Compose-2563EB)
![Room](https://img.shields.io/badge/Room-Local%20Storage-16A34A)
![probe-vps](https://img.shields.io/badge/probe--vps-Legacy-2563EB)

mebot 是 Android 个人工具应用。首页汇总待办、日程和需要关注的事项。日程、闪念、订阅、经期和档案等核心记录保存在手机上。仓库也提供独立的历史服务源码 [probe-vps](probe-vps/README.md)。

## 版本记录

### 0.21.28

首页输入文字后，点击绿色箭头会将正文和附件直接交给日程。手动选择 `@闪念` 等标签仍可改发对应 Bot。首页的系统返回键可以打开或收起侧栏。

此版本整合了 0.21.27 的交易模块下线。Room 44 兼容旧版本数据，保留本地交易历史。

### 0.21.26

交易页支持在普通合约与只读带单账户之间切换，显示周开仓次数与人民币盈亏。仓位达到 0.8R 时可收到移动止损提示。离开交易页达到设定时间后，重新打开会返回首页，默认间隔为 2 小时。

本版一并带来「晨光」桌面图标、价格轴倒置、挂单与止盈止损标线，以及持仓时长显示。

### 0.21.24

首页现在点橙色 `bot?` 才会判断目标 Bot，确认标签后点绿色箭头发送。交易复盘可记录开仓和平仓理由，图表加入蓝色色带划线，到价提醒支持震动开关。Room 41→42 迁移保留已有仓位和计划。

## 功能

- **首页、日程和闪念**　查看今天的事项，固定或轮换闪念，保存草稿与附件。日程支持手动编辑，并在授权后由系统日历发送准点和提前提醒。
- **经期与订阅**　在手机上管理经期记录、周期统计、订阅账单和扣费历史。相关提醒可在首页查看。
- **档案**　整理本地文字、图片和文件。支持文字查找，可按需配置模型提取与语义检索。
- **外观**　切换主题、应用图标和触觉反馈。

## 环境与构建

安装 Android SDK 36，用 Android Studio 打开仓库根目录，或为 Gradle 提供 JDK 17 及 Android SDK。设备需要 Android 8.0（API 26）或更高版本。

```sh
./gradlew :app:assembleDebug
```

调试 APK 生成在 `app/build/outputs/apk/debug/app-debug.apk`。可用 Android Studio 运行，或使用 Android SDK 中的 `adb` 安装到已授权调试的设备。

## 配置

| 功能 | 配置方式 |
| --- | --- |
| 模型与语义检索 | 在 App 的「设置 → 模型与 API」填写所需模型接口和密钥。 |
| Android SDK 路径 | 在 Android Studio 中配置，或参考 [local.properties.example](local.properties.example)。 |

## 开发与验证

```sh
./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
python3 -B -m unittest discover -s probe-vps -p 'test_*.py'
```

Room 的历史结构保存在 `app/schemas/`。更新结构时应添加保留用户数据的迁移。工程设计和实现约定见 [开发约束](AGENTS.md) 与 [设计文档](docs/design/home-ui.md)。

## 隐私与安全

核心业务记录及附件保存在本机。启用在线模型功能时，相应功能按需连接配置的模型服务。Android 配置、私钥、访问令牌、数据库、日志及构建产物由 Git 忽略。公开仓库提供源码及占位配置，可使用自己的服务和凭据运行。

## 许可证

项目主要面向个人、非商业使用。应用源码采用 [MIT 许可证](LICENSE)，`probe-vps` 保留其 [MIT 许可证及上游署名](probe-vps/LICENSE)。
