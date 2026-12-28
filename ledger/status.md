# 状态账目

## 当前形态

Android 本地客户端，起步版本与 agent-specs 的协议层及会话历史语义对齐，源码位于 `app/src/main`。使用 JDK 17 + Android SDK 35 完成一次 assembleDebug。

Kotlin 实现消息链上的会话、分组、模型调用与工具执行、provider 注册表、OpenAI 兼容流式调用、工具与权限门控；Room 版本 20，会话侧表为 `sessions` / `workspaces` / `messages` / `compaction_anchors` / `calls` / `routes`，另有 `ideas` / `records` / `todos` / `voice_records`，DAO 按领域拆为 `ChatDao` / `IdeasDao` / `RecordDao` / `TodoDao` / `VoiceDao`。RPC 命令经 `RpcRegistry` 按领域登记（`rpc/commands/`），`control.catalog` 列出它们；错误带 `code`（`rpc/RpcError.kt`，与 agent 同表）。`chat.send` 只认 agent 的参数名加 `search`、`uiCommands` 两个扩展，H5 先查 catalog 再发扩展参数。可把会话交给已配对电脑上的 agent 运行（`remote/`：Keystore 密钥、双向 TLS 固定主机指纹、扫码或手动配对；H5 侧栏设备 chip 浏览电脑会话、composer strip 设备 chip 显示会话归属设备与待发设备），已用临时 agent 经 USB 端口转发在真机上端到端验证。`AgentCore` 沿会话尾巴的 `prev_message_id` 回放历史，调用方只提交本轮输入，重生成时省略 `messages`；`session.discard` 标废弃旧尾巴，`session.branch` 从复用用户消息分出新尾巴，旧回复留库不入列表，契约见 `docs/conversation/message-chain.md`；assistant 的工具调用落 `calls` 表、思考正文落 `messages.thought` 并经 `session.trajectory` / `message.list` 回传，工具循环中的后续模型请求另起 step；`chat.send` 返回 assistant 消息对象并附 `tail_message_id` / `last_user_message_id`。

自绘 H5 经 WebView 呈现，只渲染并提交本轮输入；新会话先经 `session.create` 取得 `id`（自动选择的经 `routed` 事件），重开会话经 `session.trajectory` 一次取回整个会话。运行时与渲染端传输可替换：默认经 JS Bridge 直连、无 HTTP 与前台服务，按需可开启 HttpAdapter 对外提供运行时；远端命令面与本地一致。审批采用 challenge，provider 配置经独立命令读写，文件面板保留读取与导入。

与 agent 的对齐以 agent-specs 为准：两端共有的命令（`chat.send`、`session.*`、`agent.*`、`config.*` 等）与事件（`token`、`reasoning`、`tool_call`、`tool_result`、`turn-end` 等）用 agent 的名字与形状；本端对外的全部命令、事件与工具列在 agent-specs `fixtures/v1/impl/mobile-agent.json`。

自证身份已实现（`trust/`，设计见 `ledger/plans/user-identity-trust.md`）：一对 P-256 密钥即身份；创建 / 导入密钥文件 / 导出密钥文件（可设口令）/ 改昵称 / 移除，名片二维码；已在真机（无屏幕锁）上走通，导出的文件 openssl 可读且指纹与 id 一致，名片签名经 openssl 独立验过。互认名片已实现（`ContactStore`，Room 库版本 13）：扫码 / 粘贴收名片、备注名、核验（当面 / 逐组核对 id）、移除；真机上用电脑生成的测试名片走通粘贴、篡改名片被拒、核验与移除，扫码已验证能打开相机与取消，实际扫一张名片尚未在真机做。账户背书（GitHub 账户证明）已实现（`GithubProof`，手动发布）：真机上对真实 GitHub 走通按用户名查找（无证明时的提示）、签出证明、gist 链接校验的错误路径；完整的发布→校验→他人查到，需要用户在自己的账户下建一个 gist 才能走通，尚未做。一键发布（OAuth 设备流）需要先注册 OAuth App，未做。信赖传递已实现（`TrustStore`、`TrustGraph`、表 `attestations`）：联系人页签发信赖（四档）与本地备注，核验时自动签 verify 声明，推导与路径解释；真机上签出的 rely 与 verify 声明经电脑独立验签通过。多跳推导要等声明互换带来别人的声明才会在真机上出现，目前由单测覆盖（含计划 §7 的算例）。声明互换已实现（`Bundle`、`Exchange`）：声明包经系统分享发出、粘贴收下，按对象设分享范围；真机上贴入电脑生成的 Alice 声明包后，Bob 显示「推导：较可信（0.80）因为：你 → Alice → Bob」与「经担保：Alice」，系统分享面板能打开。顺带修复：身份写入改为同步 `commit()`（之前 `apply()` 在进程被杀时会丢失移除）。信任提示第一部分已实现：智能体只读工具 `contact_list` / `contact_trust`（需用户在智能体编辑里勾选，不给出信赖备注）；分享智能体时的信任提醒待分享功能本身。

匿名信箱的私密队列与远程互换首版已实现（`trust/Envelope`、`RelayClient`、`RelayLink`，表 `relay_queues` / `relay_routes` / `relay_seen`，库版本仍为 13）：设置 › 中继填一个中继地址；联系人页「发送连接邀请」（加密给对方、由我签名的文本，可经任何聊天软件发）；对方贴入后双向连通；联系人列表「经中继同步」取件、解密、验签、去重并收下对方的名片与声明，再把我的名片与分享的声明发给已连通的联系人（内容没变不重发）。真机端到端验证：电脑上跑 network-relay，经 `adb reverse` 连通；对端用独立的 Python 实现扮演 Alice，它打开了手机做的邀请并验过签名，经中继回投地址与声明包；手机同步后 Bob 显示「较可信 0.80，Alice → Bob，经担保：Alice」；手机把分享的信赖声明投回，Python 解密验签通过；中继存储里查不到任何昵称明文；删联系人时中继上的队列一并删除。尚未做：发件箱与重试、打开应用时与周期自动取件、多中继、介绍信箱、自同步。

公开槽与公开群组首版已实现（`trust/PublicDoc`、`PublicProfile`、`Groups`；表 `public_slots` / `public_follows` / `relay_groups` / `group_posts` / `group_members`，库版本 14，迁移 13→14 只建表）。设置 › 中继 › 公开资料：开启后把名片与分享的声明写进我中继上的公开槽，经中继同步时内容变了才重写；别人贴入地址即收下名片与声明，`seq` 防回滚。我 › 群组：新建（可开放）、按地址只读加入、中继默认群组（`/v1/info` 的 `defaultGroup`）、发帖、经私密队列申请发帖与群主发放发件密钥、移除（中继上撤销密钥并写进 `banned`）、开放与关闭（开放用单独的发件密钥，关闭时撤销）。验证：单元测试 `PublicRelayTest` 用仿中继覆盖公开资料、成员 / 只读 / 移除、开放群组与伪造帖；设 `RELAY_LIVE` 时同样流程对真 network-relay 跑通（本机 127.0.0.1）。尚未做：真机界面上的端到端、介绍信箱、群主多设备同步（群主密钥只在建群的那台手机上）、群组的周期自动刷新。

交流与私聊首版已实现：侧栏底边栏与「我的」页进入「交流」，群组与私聊混排、默认群组置顶、未读角标；会话页为气泡与底部输入框，私聊经已有的私密队列（内层类型 `chat`，`trust/DirectChat`，表 `direct_messages`，库版本 15，迁移 14→15 只建表）。验证：单元测试 `PublicRelayTest.directChatGoesOnlyToTheContactAndCountsUnread`（未连通时拒发、送达与未读、重复投递只算一次、中继存储里查不到明文）；界面在无头 Chromium 中以假 bridge 截图核对列表、私聊与只读群组三种画面。尚未做：真机上的端到端、已读回执。

机器人首版已实现（`plans/relay.md` §6.4）：名片的 `bot` 标记与校验，帖子、会话、联系人与群主旁的「机器人」标签（帖子表加列 `authorBot`，库版本 16），设置 › 中继列出中继自带的机器人并可加为联系人。机器人本身在 network-relay：Go SDK、中继进程内的欢迎机器人（`-bot welcome`，可当默认群组的群主）、在别处运行的 `relay-bot`。验证：`BotFromGoTest` 用 Go 签出的名片、帖子与群组文档校验两边规范 JSON 与签名逐字节一致；`PublicRelayTest.relayWelcomeBotAnswersAPhone` 设 `RELAY_LIVE` 时对开了 `-bot welcome` 的真实中继跑通（读默认群组、机器人回答 `/help`、按地址加机器人）。尚未做：私聊机器人（要等介绍信箱）、真机上看标签。

实时与通知首版已实现（`plans/relay.md` §7.3）：应用在前台时 `trust/RelayWatch` 每个中继一条 WebSocket（中继 `/v1/watch`），推送后只取那一个队列，页面就地刷新会话或在状态栏提示；不在前台时 `notify/TalkJobService` 约 15 分钟取一次，只收不发（`RelayLink.receive`，不签名，锁屏可跑），`notify/TalkNotifier` 每个会话一条系统通知，点开进入会话；铃铛打开通知设置（`notify/NotifySettings`），群组页可静音。验证：`PublicRelayTest.watchPushesInRealTime` 设 `RELAY_LIVE` 时对真实中继跑通（私聊与群帖各在数秒内经推送到达）；全部单元测试通过。尚未做：真机上看系统通知与点开跳转、多中继发件箱。

- 功能开关（设置 › 应用 › 功能）：人与群、电脑、SSH、文件、ADB、对外服务可分别关掉；关掉即隐藏并停止（中继连接与后台取件、device-link、对外服务），数据不动；默认看是否已在用。侧栏顶部「智能体 | 人与群」切换，人与群一侧直接列出群组与私聊。

## 未决问题

- 目录树授权持久化与批量导出。
- 在设备上验证 Bridge 模式对话、对外服务模式与多轮历史恢复；以及改用 agent 名字后的事件（`tool_call`/`tool_result`/`system-prompt`）与命令（`session.delete/update/restore`、`agent.upsert`）。
- 契约测试覆盖历史回放、工具调用配对与 bare 透传。
- 远程控制的局域网真机扫码联调、远程审批与断线重连。
- 端侧兜底模型的选型、量化、上下文长度与最低内存门槛。
- 身份：有屏幕锁的手机上的确认流程（BiometricPrompt / 锁屏确认页）尚未真机验证。
- 中继：公网 https 中继（非 adb reverse）上的真机互通，两台真手机之间互连，均尚未做。
- 点 `strip-device-chip` 选取设备后 Android WebView 弹出软键盘：logcat 显示 `focusout BUTTON.runtime-option > null` 后约 300ms 焦点落到 `input-textarea`，视口缩小 326px；选 `strip-agent-btn` 无此现象，侧栏 `sidebar-device-chip` 不在输入区旁，需核对是否同样出现。待从 WebView 原生输入连接与焦点恢复机制排查。
