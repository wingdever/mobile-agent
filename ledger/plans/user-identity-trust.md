# 用户身份与信任网：设计

多个用户各自使用 mobile-agent。每个用户有昵称与不会重复的 id；用户之间可以互相认识、确认对方就是那个人，并给对方信赖度，所有信赖关系汇成一张信任网。决策与理由见 `../decisions/user-identity.md`。

判据：

- 两人当面扫码后，各自的联系人里出现对方，标为「已核验」。
- 收到任何带签名的东西（名片、声明、日后的消息与分享），能判断它是否出自某个 id。
- 我给 A 信赖、A 给 B 信赖，我能看到对 B 的推导信任以及推导路径。
- 全程不需要任何服务器。

## 1. 三种名字

```mermaid
flowchart LR
    KEY["身份密钥对<br/>Keystore · P-256 · 不可导出"] -->|SPKI 的 SHA-256| ID["id<br/>SHA256:3fK9…<br/>全局唯一 · 自证明"]
    NICK["昵称<br/>用户自取 · 可重复"] -.写在名片里.-> CARD["名片<br/>id + 公钥 + 昵称<br/>由身份密钥签名"]
    ID --> CARD
    CARD -->|别人收下| CONTACT["联系人"]
    PET["备注名<br/>我给对方起 · 只存本地"] -.-> CONTACT
```

| 名字 | 谁定 | 唯一 | 可验证 | 用途 |
|---|---|---|---|---|
| id（用户名） | 由公钥算出 | 是 | 是 | 一切引用、签名与声明的主体 |
| 昵称 | 本人 | 否 | 随名片签名 | 默认显示名 |
| 备注名 | 我 | 只在我这 | 不需要 | 我这边优先显示 |

- id 文本：`SHA256:` + base64（无填充），与 agent-specs v2 `remote/auth.md` 指纹同算法。界面短显示取前 8 位分组（`3fK9 x2Qa`），核验时显示全长或二维码。
- 身份密钥与远程配对密钥是 Keystore 中的两个别名：前者代表人，后者代表这台客户端连电脑。
- 两个联系人昵称相同时，列表在昵称后附短 id。

## 2. 名片

名片是一个用户对外的自我介绍，由本人身份密钥签名：

```json
{
  "v": 1,
  "type": "card",
  "id": "SHA256:3fK9…",
  "key": "<base64 SPKI DER>",
  "nickname": "wing",
  "encKey": "<base64 SPKI DER，可选，N1 起>",
  "at": "2026-12-19T10:00:00.000Z",
  "sig": "<base64 ECDSA-SHA256 签名>"
}
```

- 校验：`key` 的指纹等于 `id`，`sig` 能被 `key` 验过（签名对象为去掉 `sig` 后按键排序的 JSON）。两项都过才收下。
- 改昵称即发新名片，`at` 更新者为准。
- `encKey` 是独立的 P-256 加密公钥，供经中继发来的密文使用，见 `relay.md` §4。
- 名片可经二维码、分享单（文件 / 文本）、局域网或 device-link 传递；内容自证明，传递途径不必可信。

## 3. 认识与核验

```mermaid
sequenceDiagram
    participant A as A 的手机
    participant B as B 的手机
    Note over A,B: 当面
    A->>A: 显示我的名片二维码
    B->>A: 扫码
    B->>B: 校验签名与 id，收为联系人，标「已核验 · 当面」
    B->>B: 显示我的名片二维码
    A->>B: 扫码
    A->>A: 收为联系人，标「已核验 · 当面」
    Note over A,B: 可选：顺手签发核验声明，并互换愿意分享的声明
```

核验状态只描述「这把钥匙是不是这个人」：

| 状态 | 来源 |
|---|---|
| 未核验 | 经分享单、他人转发等方式收到名片 |
| 已核验 · 指纹比对 | 远程收到后，通过电话 / 其它可信渠道逐字核对 id |
| 已核验 · 当面 | 当面扫码 |
| 经担保 | 自己未核验，但我信赖的人签过对他的核验声明 |

## 4. 声明

信任网由签名声明构成。两种类型，结构相同：

```json
{
  "v": 1,
  "type": "rely",
  "from": "SHA256:我",
  "to": "SHA256:对方",
  "level": 2,
  "scope": "*",
  "note": "大学同学，做事靠谱",
  "at": "2026-12-19T10:05:00.000Z",
  "expires": null,
  "sig": "<from 的身份密钥签名>"
}
```

- `type: "verify"`：我确认 `to` 这把钥匙属于这个人（`level` 固定 1，`note` 写核验方式）。
- `type: "rely"`：我信赖 `to`。`level`：`-1` 不信任、`0` 未表态（即撤回）、`1` 有限信赖、`2` 完全信赖。
- `scope`：信赖的领域，第一期只用 `*`；之后可加 `agents`（他分享的智能体）、`skills` 等。
- 同一 `from → to`、同一 `type` 与 `scope`，`at` 最新者生效；撤回即签一条 `level: 0`。
- `note` 只在分享时可选是否带上。
- 分享范围逐条设定：仅自己（默认）、分享给指定联系人、公开（任何拿到的人可见）。

## 5. 信任计算

每个用户只从自己出发计算，图由「我签的声明」与「我收到并验过的别人的声明」组成。

规则：

1. 我对 X 的直接 `rely` 声明就是结论，`-1` 一票否决，不再推导。
2. 否则沿 `rely` 边推导：只经过我（直接或推导）信赖度 ≥ 1 的人，路径最长 3 跳。
3. 边权：完全 = 1.0，有限 = 0.5；路径值 = 各边权乘积 × 0.8^(跳数−1)；取所有路径的最大值。
4. 推导值档位：≥ 0.6 较可信、≥ 0.3 有些可信、其余为未知。路径中有人对 X 签 `-1` 时，在结果旁提示「有人不信任」，不参与求值。
5. 结果同时给出最强路径，界面显示「因为：你 → A（完全）→ B（有限）」。

```mermaid
flowchart LR
    ME(("我"))
    A["A"]
    B["B"]
    C["C"]
    D["D"]
    S1["假号 S1"]
    S2["假号 S2"]
    ME -->|完全 1.0| A
    ME -->|有限 0.5| B
    A -->|完全 1.0| C
    B -->|完全 1.0| C
    C -->|有限 0.5| D
    S1 -->|完全| S2
    S2 -->|完全| S1
    S1 -->|完全| D
```

> 推导：C = max(1.0×1.0, 0.5×1.0) × 0.8 = 0.8（较可信，经 A）；D = 0.8 × 0.5 × 0.8 = 0.32（有些可信，经 A、C）。S1、S2 互相担保再多，也没有从「我」出发的路径，对我始终未知。

## 6. 交换与传播

不设服务器。声明随联系人之间的接触传播：

```mermaid
flowchart TB
    subgraph CH["传递途径"]
        QR["当面二维码"]
        SH["分享单<br/>文件 / 文本"]
        LAN["局域网互换"]
        DLK["device-link<br/>同步到自己的电脑 agent"]
        RELAY["中继<br/>远程互换 · 见 relay.md"]
    end
    OUT["我的名片 + 我愿分享的声明"] --> CH
    CH --> IN["对方收到"]
    IN --> VER{"验签<br/>id 与 key 一致？"}
    VER -->|是| STORE["存入联系人 / 声明表<br/>记录来源"]
    VER -->|否| DROP["丢弃并提示"]
```

- 一次「互换」= 双方各自发出名片与对方可见的声明集，按 `at` 合并。
- 收到的第三方声明（C 对 D 的）同样验签后入库，标出是谁转来的；推导时只按签名者算，不按转发者算。
- 相隔两地的联系人经中继互换，见 `relay.md`；「公开」范围的声明如何发布未定，中继只做点对点转交。

## 7. 用在哪里

信任只影响提示与默认值，不单独放行危险工具。

```mermaid
flowchart LR
    T["推导信任"] --> U1["导入别人分享的智能体 / 技能<br/>按信任显示提醒强度"]
    T --> U2["收到别人的名片或声明<br/>显示核验与信任状态"]
    T --> U3["用户间 agent 消息（后期 · agent M8）<br/>按信任给 PermissionGate 默认 allow / ask / deny"]
    T --> U4["智能体可读的上下文<br/>如「这条分享来自较可信的 C」"]
```

- 第一期的实际用途：联系人与核验状态、信赖声明与推导视图。
- 智能体可只读查询（`trust_explain` 之类的工具，读取 allow），不能签发或改动声明；签发是用户本人在界面上的动作，确认键为 `data-ui-protected`。

## 8. 实现落点

```mermaid
erDiagram
    identity ||--o{ attestations : "签发 (from=我)"
    contacts ||--o{ attestations : "作为 from 或 to"
    identity {
        string id PK "SHA256:…"
        string keyAlias "Keystore 别名"
        string nickname
        string cardJson "当前名片"
    }
    contacts {
        string id PK
        string key "SPKI base64"
        string nickname "名片中的"
        string petname "我起的"
        string verified "none / fingerprint / inperson"
        string cardJson
        long addedAt
    }
    attestations {
        string hash PK "声明内容哈希"
        string type "verify / rely"
        string fromId
        string toId
        int level
        string scope
        string json "原文含签名"
        string share "self / contacts / public"
        string via "转来者 id，可空"
        long at
    }
```

- 存储：Room 新增 `identity` / `contacts` / `attestations` 三表，DAO `TrustDao`；身份私钥只在 Keystore。
- 核心：`trust/` 包，`Identity`（密钥、名片签名）、`Attestations`（验签、合并、生效规则）、`TrustGraph`（第 5 节计算，纯 Kotlin，可单测）。
- RPC（本端扩展，登记到 agent-specs `fixtures/v1/impl/mobile-agent.json`，标 `extension`）：`identity.get`、`identity.update`（昵称）、`identity.card`、`contact.list`、`contact.add`（收名片）、`contact.update`（备注名、核验）、`contact.remove`、`trust.set`、`trust.list`、`trust.explain`、`trust.export` / `trust.import`（互换包）。
- 界面：「我的」页顶部身份卡（昵称、短 id、二维码）；侧栏「联系人」页；联系人详情显示核验状态、我的信赖、推导信任与路径、他分享给我的声明。
- 约定：agent 也消费时，名片、声明与 id 写入 agent-specs v2 `docs/v2/identity/`。

## 9. 分期

```mermaid
flowchart LR
    U0["U0 身份<br/>密钥 · id · 昵称 · 名片二维码"] --> U1["U1 联系人<br/>扫码 / 分享收名片 · 核验 · 备注名"]
    U1 --> U2["U2 信赖<br/>签发声明 · 信任计算 · 路径解释"]
    U2 --> U3["U3 互换<br/>声明分享范围 · 互换包 · 第三方声明入库"]
    U3 --> U4["U4 用途<br/>分享智能体 / 技能的信任提示 · 智能体只读查询"]
    U2 -.远程.-> L1["经中继互换<br/>relay.md"]
    U4 -.后期.-> L2["多设备 · 丢失恢复"]
    U4 -.后期.-> L3["用户间 agent 消息<br/>agent M8"]
```

## 10. 不做

- 中心注册表、全局用户名、全局信誉分。
- 实名认证。
- 区块链或任何需要共识的公开账本。
- 凭信任自动放行工具调用。

## 11. 未决

- 丢失手机后的恢复：由若干联系人签「替换声明」担保新 id，门槛几人、如何防冒领。
- 多设备：身份密钥签设备声明，还是可导出的身份密钥加备份。
- `scope` 的取值集与是否允许自定义。
- 推导参数（衰减 0.8、跳数 3、档位阈值）是否开放给用户调整。
- 声明过期（`expires`）的默认值与到期提醒。
