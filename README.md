# Codex Remote · Android SSH

Android 原生 Codex 工作台。通过 SSH 连接 Linux 上的 `codex app-server`，不依赖 Tailscale、Windows 客户端或 HTTP Bridge。

## 使用

1. Linux 已运行 SSH 服务，账号可以使用密码登录，并且 `bash -ic 'codex --version'` 能正常执行。
2. 在 Linux 账号下完成 Codex 登录或供应商配置。会话从该账号默认 `CODEX_HOME` 读取，工作目录从会话记录发现。
3. 安装 APK，填写 IP / 主机名、端口（默认 22）、用户名、密码。
4. 首次连接时核对 SSH 主机指纹，确认后再次点击连接。
5. 连接后选择远程项目目录：可浏览文件夹、返回上级或直接输入绝对路径。
6. 点击“选择此目录并读取会话”，查看该目录及子目录的会话；新任务在所选目录运行。顶部“换目录”可重新选择。

密码仅保存在当前界面内存中，连接成功后清空，不写入磁盘。设备记住地址、端口、用户名和已确认的主机公钥。所有业务消息通过 SSH 标准输入输出传输，不需要公开其他端口。

## 当前边界

- 当前为前台连接；退出进程或网络中断后需要重新输入密码连接。
- 每 5 秒刷新会话和当前对话。最多加载 2000 个会话；历史通过 `thread/read` 获取。
- 目录浏览使用 SFTP，服务器需启用 SFTP 子系统。远端需要安装支持 app-server 协议的 Codex CLI。
- 新消息不自动重试，避免网络故障时重复提交。交互式授权请求会明确拒绝，不会自动批准。
- 当前 SSH 版本暂不提供运行中任务的插话与停止按钮。
- `bridge/` 和旧配对相关源码保留供迁移参考，安卓主入口不再调用它们。

## 构建

需要 JDK 17 或 21、Android SDK Platform 36 和 Build Tools。配置 `ANDROID_HOME` 或 `android/local.properties` 的 `sdk.dir`。

```sh
bash android/gradlew -p android assembleDebug testDebugUnitTest
```

输出：`android/app/build/outputs/apk/debug/app-debug.apk`。调试签名用于本地安装测试，正式发布应配置独立签名密钥。

## 目录与会话位置

手机调用的是 **SSH 登录的电脑、对应账号下的 Codex**。项目工作目录与 Codex 数据目录是两个概念：选择项目目录只是筛选会话并指定新任务的工作目录，不会把该目录当成 `CODEX_HOME`。Codex 通常从登录账号的 `~/.codex` 读取配置与会话；自定义 `CODEX_HOME` 以远端启动环境为准。

服务器地址应填写电脑的可达地址，而不是手机地址。不同网段之间需要已有路由或 VPN 连通；本应用本身不提供穿透或中继。

## Release 构建与签名

```sh
bash android/gradlew -p android assembleRelease testDebugUnitTest
```

默认输出未签名文件 `android/app/build/outputs/apk/release/app-release-unsigned.apk`，不能直接安装。使用 Android SDK 的 `zipalign` 对齐后，再用 `apksigner sign` 和自己的发布密钥签名；用 `apksigner verify --verbose` 验证。请将密钥及密码保存在仓库外，并备份，同一应用的后续更新必须沿用相同签名。

Debug 与 Release 签名不同，不能直接互相覆盖；卸载会清除本地配置。仓库不包含发布私钥、密码或服务器登录信息。

## 验证状态与已知限制

当前版本：**1.1.3-ssh**。

- 163 项本地单元测试通过；Release 构建、签名及对齐校验通过。
- 已验证 Linux 上 Codex 0.172.0 的会话列表、历史读取；本机独立测试会话成功发送消息并收到回复。
- 已修复 SSH 主机密钥回调空值错误，以及 Bash 启动输出干扰 JSON 协议的问题。
- 尚未完成安卓真机全流程自动化验证。个别手机报告的 SFTP “No such file” 尚未完整复现，不能视为已解决。
- 前台轮询并非流式展示；最多读取 2000 个会话。当前不支持运行中插话、停止、后台保活与自动重连。

## 项目结构

- `android/`：Kotlin、Jetpack Compose 安卓客户端。
- `android/app/src/main/java/dev/codexremote/app/ssh/`：SSH、SFTP 和 Codex app-server 调用。
- `android/app/src/test/`：单元测试。
- `bridge/`、`protocol/`：原项目兼容源码与协议资料，当前安卓 SSH 主入口不依赖 Bridge。

## 来源与许可证

本项目基于 [moyi888/codex-remote-android](https://github.com/moyi888/codex-remote-android) 修改，保留原项目许可证，详见 [LICENSE](LICENSE)。当前修改聚焦 Android SSH 直连；旧版英文说明及部分工作流仍可能描述原有 Bridge 方案，以本 README 为准。
