# 规划账目

## 长期方向

本仓库是 agent 生态唯一的移动客户端，一个 Android 应用承担三个角色：

- **本地运行时**：在设备上运行 agent 语义的子集，云端只提供模型 API。
- **远程控制面**：连到已配对电脑上的 agent，看会话、发消息、中断、处理审批与提问；即 agent 路线图的 M7.6。
- **device-link 设备端**：agent 的 `phone_*` 工具经它操作手机。

不另建 Flutter 或其它跨端客户端。跨实现契约由 agent-specs 维护，本仓库按约定实现、不共用代码。

```mermaid
flowchart LR
    subgraph PHONE["手机 · mobile-agent"]
        H5["H5 界面"]
        LOCAL["本地运行时<br/>core 子集"]
        RC["远程控制面<br/>M7.6"]
        DL["device-link 设备端"]
        H5 --> LOCAL
        H5 --> RC
    end
    subgraph PC["电脑 · agent"]
        AG["agent 运行时"]
        PT["phone_* 工具"]
    end
    SPECS["agent-specs<br/>v1 事实约定 / v2 建议目标"]
    CLOUD["云端模型 API"]

    LOCAL -->|HTTPS| CLOUD
    RC -->|双向 TLS · v2 配对认证| AG
    PT -->|device-link| DL
    SPECS -.约定.-> PHONE
    SPECS -.约定.-> PC
```

## 里程碑

- **P1 最小可用**（已完成）：本地对话、文件读写、工具与权限门控、会话历史。
- **P1+ 本端能力**（已完成，持续增补）：agent profile 与路由、记忆、web 搜索、笔记 / 记录 / 语音、UI 助手、device-link、SSH。
- **R 远程控制**（对应 agent M7.6，进行中）：已有配对（扫码 / 手动）、双向 TLS 固定指纹、会话交给电脑运行。待做：局域网真机扫码联调；远程审批与提问；断线重连与会话接续；多服务器地址簿（待 agent-specs v2 定义）；后台通知。
- **H 契约加固**：读 agent-specs 共享向量的契约测试（历史回放、工具调用配对、事件帧、实现清单核对）；真机验证 Bridge 模式、对外服务模式与多轮历史恢复。
- **A 跟随 agent 主线**：agent 主线中落在手机上有意义的能力，以 agent 的名字与形状做子集。优先：M1 session-save（重启后恢复在途审批 / 提问）、M2 skill-system、M3 schedule。不跟随：MCP stdio、编码类 role、team / colony 及之后的服务端里程碑。
- **E 本端增强**：应用管家第二阶段（provider 列表与默认模型切换，不读 Key；笔记 / 记录批量整理；导出与备份）；路由到已有会话（路由器同时看到最近会话，明显属于某个会话时续写，不确定时仍新建；配套「改投」把误投的一轮移到别的会话，提示词更保守）。
- **U 用户身份与信任网**：用户有昵称与自证明的 id（身份公钥指纹），身份即一对密钥（SSH 密钥模型），导出密钥文件备份，在别的设备上导入即同一 id；当面扫码互认并核验；可在 GitHub 等公开账户发布签名的账户证明，按用户名查到对方 id；签发信赖声明，从自己出发推导对他人的信任并给出路径；声明默认私密、逐条分享；无服务器。分期 U0 身份 → U1 联系人 → U1P 账户证明 → U2 信赖 → U3 互换 → U4 用途。设计见 `plans/user-identity-trust.md`。
- **N 网络中继**：只做存储转发的中继，任何人可运行，用户自选一个或多个、随时更换，id 不变。中继读不到内容（端到端加密、内层身份签名）、认不出用户（按联系人分开的随机队列）、不做任何判断，不是中心；也可托管用户愿意公开的签名资料（公开槽）。参考中继在独立仓库 network-relay。分期 N0 协议与参考中继 → N1 联系人队列 → N2 远程交换名片与声明 → N3 多中继与实时 → N4 公开槽与介绍信箱 / N5 推送到联系人；N4 之后 N6 公开群组（任何人可读、群主授权的成员可发）；N6 之后 N7 交流页与私聊（底栏「交流」：群组与私聊的会话列表，默认群组置顶，私聊经已有的私密队列）；N7 之后 N8 机器人（机器人是普通身份，名片带「机器人」标记；中继内的 relay-local-bot 与别处运行的 relay-api-bot 共用一个 Go SDK，中继不提供明文机器人接口），N4 与 N8 之后 N9 私聊机器人（经介绍信箱）。设计见 `plans/relay.md`。现状：N0 参考中继的队列 / 投递 / 取件 / 删除已在 network-relay 实现（WebSocket 订阅已做，限流未做，协议尚未写入 agent-specs）；N1、N2 首版已实现，经连接邀请建队列、手动同步；公开槽（公开资料）、N6 公开群组与 N7 交流页和私聊首版已实现，N3 的实时推送（前台 WebSocket）与后台周期取和通知首版已实现，N8 机器人首版已实现，多中继与发件箱、介绍信箱、N9 私聊机器人未做（见 `status.md`）。
- **S 数据推送**：用户把一种数据推送到自选的 URL。推送目标 = 数据类型 + URL（或经 N 送达某个联系人）+ 触发方式；位置按 GeoJSON `Point`（含精度与时间），笔记 / 记录 / 转写按其 JSON。只走 HTTPS，可带自定义请求头，U 落地后可用身份密钥签名；失败进发件箱重试。只有用户能建、改推送目标（确认键 `data-ui-protected`），智能体至多触发已有目标且需审批。分期 S0 手动推送位置 → S1 更多数据类型 → S2 定时与位移触发（显式开启前台服务与后台定位）→ S3 签名推送。
- **P2 端侧模型兜底**：1–3B 模型、grammar 约束工具调用、云端优先切换、模型加载 / 卸载与内存压力管理。
- **F 分发通道**：F-Droid 作为发布通道，版本单一来源、干净检出离线构建、商店元数据随版本同步；应用内预留消费 F-Droid 仓库的接口位（仓库源受保护、索引验签、系统安装器逐次确认），独立于 agent RPC 与远程控制面。

```mermaid
flowchart LR
    subgraph P1["P1 最小可用 ✓"]
        direction TB
        p1a["本地对话"]
        p1b["文件读写"]
        p1c["工具与权限门控"]
        p1d["会话历史"]
    end
    subgraph P1X["P1+ 本端能力 ✓"]
        direction TB
        p1xa["agent profile 与路由"]
        p1xb["记忆"]
        p1xc["web 搜索"]
        p1xd["笔记 / 记录 / 语音"]
        p1xe["UI 助手"]
        p1xf["device-link"]
        p1xg["SSH"]
    end
    subgraph H["H 契约加固"]
        direction TB
        ha["契约测试 · 共享向量"]
        hb["实现清单核对"]
        hc["真机验证"]
    end
    subgraph R["R 远程控制 · M7.6"]
        direction TB
        ra["配对 / 双向 TLS ✓"]
        rb["会话交给电脑运行 ✓"]
        rc["局域网真机联调"]
        rd["远程审批与提问"]
        re["断线重连"]
        rf["多服务器地址簿"]
        rg["后台通知"]
    end
    subgraph A["A 跟随 agent 主线"]
        direction TB
        aa["session-save"]
        ab["skill-system"]
        ac["schedule"]
    end
    subgraph P2["P2 端侧模型兜底"]
        direction TB
        p2a["1–3B 模型选型与量化"]
        p2b["grammar 约束工具调用"]
        p2c["云端优先切换"]
        p2d["加载 / 卸载与内存压力"]
    end
    subgraph U["U 用户身份与信任网"]
        direction TB
        u0["U0 身份 · 密钥文件 · id · 昵称 ✓"]
        u1["U1 联系人 · 核验 ✓"]
        u1p["U1P 账户证明 ✓"]
        u2["U2 信赖 · 信任计算 ✓"]
        u3["U3 声明互换 ✓"]
        u4["U4 用途（部分）"]
    end
    subgraph N["N 网络中继"]
        direction TB
        n0["N0 协议与参考中继"]
        n1["N1 联系人队列 · 加密"]
        n2["N2 远程交换"]
        n3["N3 多中继 · 实时"]
        n4["N4 公开槽与介绍信箱 / N5 推送到联系人"]
        n6["N6 公开群组"]
        n7["N7 交流页与私聊"]
        n8["N8 机器人 / N9 私聊机器人"]
    end
    subgraph S["S 数据推送"]
        direction TB
        s0["S0 手动推送位置"]
        s1["S1 更多数据类型"]
        s2["S2 定时 / 位移触发"]
        s3["S3 签名推送"]
    end
    subgraph E["E 本端增强"]
        direction TB
        ea["应用管家第二阶段"]
        eb["路由到已有会话 + 改投"]
    end
    subgraph F["F 分发通道"]
        direction TB
        fa["版本单一来源 · 离线干净构建"]
        fb["商店元数据随版本"]
        fc["应用内仓库接口位（未实现）"]
    end

    P1 --> P1X --> H
    P1X --> R
    H --> A
    R --> A
    P1X -.不阻塞.-> P2
    P1X -.不阻塞.-> E
    P1X -.不阻塞.-> U
    P1X -.不阻塞.-> S
    P1X -.不阻塞.-> F
    U -.签名.-> s3
    U -.身份与加密密钥.-> N
    N -.送达联系人.-> S
    A -.schedule.-> s2
```

> 实线 = 先后顺序；虚线 = 并行、互不阻塞。✓ = 已完成。

## 远程控制（R）

判据沿用 agent M7.6：不打开桌面端，手机能安全连到自己的 agent，完成看会话、发消息、中断 / 继续、处理审批与提问；断线重连后会话不丢，多服务器可切换。

```mermaid
flowchart LR
    ra["配对<br/>扫码 / 手动 ✓"] --> rb["双向 TLS<br/>固定主机指纹 ✓"] --> rc["会话交给电脑运行 ✓"]
    rc --> rd["局域网真机扫码联调"]
    rd --> re["远程审批与提问"]
    re --> rf["断线重连<br/>会话接续"]
    rf --> rg["后台通知"]
    rd --> rh["多服务器地址簿"]
    SPEC["agent-specs v2<br/>地址簿约定（待写）"] -.前置.-> rh
    M1["agent M1 session-save"] -.前置.-> rf
```

## 用户身份与信任网（U）

判据：两人当面扫码后互为「已核验」联系人；任何带签名的东西能判断是否出自某个 id；扫码加入的多台设备同一 id、同时可用；我信赖 A、A 信赖 B 时，我能看到对 B 的推导信任与路径；全程不需要服务器。

```mermaid
flowchart LR
    u0["U0 身份 ✓<br/>密钥对 · 密钥文件 · id · 昵称 · 名片二维码"] --> u1["U1 联系人 ✓<br/>收名片 · 核验 · 备注名"]
    u1 --> u1p["U1P 账户证明 ✓<br/>GitHub · 按用户名查找"]
    u1p --> u2["U2 信赖 ✓<br/>签发声明 · 信任计算 · 路径"]
    u2 --> u3["U3 互换 ✓<br/>分享范围 · 声明包（转发第三方声明后做）"]
    u3 --> u4["U4 用途（部分）<br/>智能体只读查询 ✓ · 分享智能体 / 技能的信任提示（待分享功能）"]
    u2 -.远程.-> NR["N 中继<br/>远程互换"]
    u4 -.后期.-> l1["丢失恢复"]
    u4 -.后期.-> l2["用户间 agent 消息"]
    M8["agent M8 身份与信任"] -.对齐.-> l2
    SPEC["agent-specs v2 identity<br/>agent 也消费时写入"] -.-> u3
```

## 网络中继（N）

判据：相隔两地的联系人互发名片更新、声明或推送数据，对方上线后收到并验签；中继运营者拿到全部存储也读不出内容、认不出用户、拼不出联系人关系；换中继 id 不变；任何人一条命令即可运行中继。

```mermaid
flowchart LR
    A(["A 的手机"])
    B(["B 的手机"])
    C(["C 的手机"])
    R1["中继 R1<br/>A 自己的 VPS"]
    R2["中继 R2<br/>朋友家的电脑"]
    R3["中继 R3<br/>公共中继"]
    A -->|密文| R1 -->|取件| B
    A -->|密文| R2 -->|取件| B
    C -->|密文| R3 -->|取件| A
    B -->|密文| R3
```

> 中继之间不互连、互不知晓；每个用户自选收件中继，发件人每个都投一份，接收方去重。

```mermaid
flowchart LR
    n0["N0 协议与参考中继<br/>队列 · 投递 · 取件 · 删件"] --> n1["N1 联系人队列<br/>扫码时互建 · 加密 · 验签"]
    n1 --> n2["N2 远程交换<br/>名片与声明"]
    n2 --> n3["N3 可靠与实时<br/>多中继 · 发件箱 · WebSocket"]
    n3 --> n4["N4 公开槽与介绍信箱"]
    n4 --> n6["N6 公开群组"]
    n6 --> n7["N7 交流页与私聊"]
    n7 --> n8["N8 机器人<br/>名片标记 · SDK · 本地欢迎机器人"]
    n4 --> n9["N9 私聊机器人"]
    n8 --> n9
    n3 --> n5["N5 推送到联系人"]
    U1["U1 联系人"] -.前置.-> n1
    SPEC["agent-specs v2 relay"] -.约定.-> n0
    M8["agent M8 传输与寻址"] -.对齐.-> n3
```

## 数据推送（S）

判据：用户选一种数据和一个 URL，点一下即推送成功，对方收到固定格式的 JSON；断网时进发件箱，联网后补发；智能体不能新建或改动推送目标。

```mermaid
flowchart LR
    subgraph SRC["数据类型"]
        LOC["位置<br/>GeoJSON Point"]
        NOTE["笔记 / 记录"]
        TR["语音转写"]
    end
    subgraph TRIG["触发"]
        MAN["手动"]
        SCH["定时<br/>随 A schedule"]
        MOV["位移超过 N 米<br/>需前台服务"]
        AGT["智能体触发已有目标<br/>需审批"]
    end
    FRIEND["联系人<br/>经 N 中继加密送达"]
    SINK["推送目标<br/>类型 + URL + 请求头<br/>仅用户可建 · protected"]
    SIGN["身份签名<br/>随 U"]
    OUT["发件箱<br/>失败重试"]
    URL["自选 URL<br/>HTTPS"]

    SRC --> SINK
    TRIG --> SINK
    SINK --> SIGN --> OUT -->|POST JSON| URL
    OUT -->|密文| FRIEND
```

## 与 agent 主线的对应（A）

以 agent 的名字与形状做子集；只跟随在手机上有意义的条目。

```mermaid
flowchart LR
    subgraph AG["agent 主线"]
        direction TB
        m1["M1 session-save"]
        m2a["M2 skill-system"]
        m2b["M2 memory"]
        m3a["M3 schedule"]
        m3b["M3 mcp (stdio)"]
        m3c["M3 channels"]
        m4["M4 agent-role"]
        m6["M6–M7 · M9–M11<br/>team / colony / 服务端"]
        m8["M8 身份与信任"]
        m76["M7.6 remote-control"]
    end
    subgraph MA["mobile-agent"]
        direction TB
        x1["重启恢复在途审批 / 提问"]
        x2["技能加载与选择"]
        x3["记忆 ✓"]
        x4["定时任务"]
        x5["R 远程控制"]
        x7["U 用户身份与信任网"]
        x6["不跟随"]
    end
    m1 --> x1
    m2a --> x2
    m2b --> x3
    m3a --> x4
    m76 --> x5
    m8 -.身份层先行.-> x7
    m3b -.-> x6
    m3c -.-> x6
    m4 -.编码类.-> x6
    m6 -.-> x6
```

## 分发通道（F）

判据：同一个 git tag 在 GitHub Actions 与 F-Droid 两条通道构建出相同的版本号；F-Droid 从干净检出离线构建通过，商店元数据、变更日志与截图随版本同步。

应用内预留消费 F-Droid 仓库的接口位：仓库源由用户配置且受保护，索引先验仓库签名、APK 再与索引哈希比对，安装经系统 PackageInstaller 由用户逐次确认；该模块独立于 agent RPC、device-link 与远程控制面，由功能开关控制。

```mermaid
flowchart LR
    VER["版本单一来源<br/>app/build.gradle.kts"] --> TAG["git tag v&lt;versionName&gt;"]
    TAG --> GHA["GitHub Actions<br/>签名上传 Release"]
    TAG --> FD["F-Droid<br/>离线构建 · 自身签名"]
    META["fastlane 元数据<br/>com.wing.mobileagent.yml"] --> FD
    API["应用内仓库接口位<br/>仓库源 · 索引验签 · 系统安装器"] -.不接入.-> RPC["agent RPC / device-link"]
```

## 顺序

H 与 R 先行；A 随 agent 落地一项跟一项；U、N、S、E、F 与 P2 不阻塞其它里程碑；N1 用到 U1 的联系人，S2 用到 A 的 schedule，S3 用到 U 的身份，S 推送到联系人用到 N；F 在每次发版时随版本同步元数据。
