# 用户身份与信任网：设计

多个用户各自使用 mobile-agent。每个用户有昵称与不会重复的 id；用户之间可以互相认识、确认对方就是那个人，并给对方信赖度，所有信赖关系汇成一张信任网。决策与理由见 `../decisions/user-identity.md`。

判据：

- 两人当面扫码后，各自的联系人里出现对方，标为「已核验」。
- 收到任何带签名的东西（名片、声明、日后的消息与分享），能判断它是否出自某个 id。
- 用户导出密钥文件备份；在另一台设备上导入，就是同一个 id。
- 我给 A 信赖、A 给 B 信赖，我能看到对 B 的推导信任以及推导路径。
- 全程不需要任何服务器或域名。

## 1. 三种名字

```mermaid
flowchart LR
    KEY["身份密钥对<br/>P-256 · 和 SSH 密钥一样"] -->|SPKI 的 SHA-256| ID["id<br/>SHA256:3fK9…<br/>全局唯一 · 自证明"]
    NICK["昵称<br/>用户自取 · 可重复"] -.写在名片里.-> CARD["名片<br/>id + 公钥 + 昵称<br/>由私钥签名"]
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
- 两个联系人昵称相同时，列表在昵称后附短 id。

## 2. 身份密钥

身份就是一对 P-256 密钥，和 SSH 密钥一样：公钥写进名片给别人，私钥只在用户手里；id 是公钥的指纹（同 `ssh-keygen -l` 的思路）。

```mermaid
flowchart LR
    PRIV["私钥<br/>只在本人设备上 · 加密保存"] -->|签名| CARD["名片 · 声明 · 消息"]
    PRIV -->|算出| PUB["公钥<br/>写进名片"]
    PUB -->|SHA-256| ID["id"]
    PRIV -->|HKDF| ENC["加密密钥对<br/>公钥写进名片 encKey"]
    PRIV <-->|导出 / 导入| FILE["密钥文件<br/>PEM · 可设口令"]
```

### 2.1 密钥与签名

- 创建身份即随机生成 P-256 私钥。
- 签名：ECDSA-SHA256（RFC 6979 确定性 k，低 S），签名对象为去掉 `sig` 后的 RFC 8785 规范 JSON（只允许整数），`sig` 为 base64 DER；二进制值（公钥 SPKI DER）为标准 base64。名片、声明、消息一律如此。
- 其它用途的密钥由私钥派生，密钥文件一份就够：`HKDF-SHA256(私钥 32 字节, info)` 取 32 字节作 P-256 私钥标量（不在 `[1, n)` 时 `info` 加 `/1`、`/2` 重试）。

| `info` | 得到 |
|---|---|
| `mobile-agent/enc/vN` | 加密密钥对，公钥写入名片 `encKey`、版本写 `encVer` |
| `mobile-agent/self/vN` | 自同步密钥（256 位，不作标量），见 `relay.md` §7.1 |

### 2.2 保存

- 私钥在本机用 Keystore AES-256-GCM 密钥加密保存，该密钥要求 30 秒内确认过屏幕锁或强生物识别；手机没有屏幕锁时不绑定，界面明示风险。移除屏幕锁会让 Android 清除该密钥，只能导入密钥文件恢复。
- 本人身份（私钥密文与名片）放在私有 SharedPreferences，不在 filesDir 下。

### 2.3 密钥文件

和 `~/.ssh/id_ecdsa` 一样，是备份，也是在别的设备上用同一个身份的方式：

- 导出：PEM。设口令时为 PKCS#8 PBES2（`ENCRYPTED PRIVATE KEY`：PBKDF2-HMAC-SHA256、AES-256-CBC），不设为 PKCS#8（`PRIVATE KEY`）。openssl 可直接读。经系统「另存为」由用户选位置。
- 导入：上述两种，另认 SEC1（`EC PRIVATE KEY`，`ssh-keygen -m PEM` 与 `openssl ecparam -genkey` 的输出），只收 P-256。OpenSSH 新格式请用户先 `ssh-keygen -p -m PEM` 转换。
- 多台设备：各自导入同一个密钥文件即可，都是同一个 id，可同时使用。

### 2.4 丢失与泄露

- 设备丢了、私钥可能泄露：这个 id 不再可信，只能换新身份。用新身份签一条「迁移声明」指向旧 id，由联系人人工确认（见 §13）。
- 轮换加密密钥：`enc` 版本 +1，发新名片；旧加密私钥保留一段时间以解在途密文。

## 3. 名片

名片是一个用户对外的自我介绍，由私钥签名：

```json
{
  "v": 1,
  "type": "card",
  "id": "SHA256:3fK9…",
  "key": "<base64 身份 SPKI DER>",
  "nickname": "wing",
  "encKey": "<base64 SPKI DER>",
  "encVer": 1,
  "at": "2026-12-19T10:00:00.000Z",
  "sig": "<身份密钥签名>"
}
```

- 校验：`key` 的指纹等于 `id`，`sig` 能被 `key` 验过。两项都过才收下。
- 改昵称、轮换加密密钥都发新名片，`at` 更新者为准。
- `encKey` 供经中继发来的密文使用，见 `relay.md` §4。
- 名片可经二维码、分享单（文件 / 文本）、局域网或 device-link 传递；内容自证明，传递途径不必可信。二维码装不下时只放 `id` 与取名片的途径，扫后再取全文并核对 `id`。

## 4. 认识与核验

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
| 已核验 · 账户证明 | 对方的公开账户（如 GitHub）发布了与名片一致的签名证明，见 §5；弱于下两种 |
| 已核验 · 指纹比对 | 远程收到后，通过电话 / 其它可信渠道逐字核对 id |
| 已核验 · 当面 | 当面扫码 |
| 经担保 | 自己未核验，但我信赖的人签过对他的核验声明 |

## 5. 账户证明

用户可把自己的 id 与一个公开账户（第一期只做 GitHub）绑定：在只有账户主人能写的地方发布一条由身份密钥签名的证明。账户名由此成为指向这把密钥的可读名字，像公开的电话簿条目；身份仍是密钥，账户只是别名。

```mermaid
flowchart LR
    IK["身份密钥"] -->|签名：id 属于 github:wing| PROOF["证明 + 名片"]
    PROOF -->|账户主人发布| GIST["github:wing 的公开 gist"]
    OTHER["任何人"] -->|按用户名查| GIST
    GIST -->|验签 · 核对 gist 主人 · 核对 id| OK["github:wing → SHA256:3fK9…"]
```

### 5.1 证明

```json
{
  "v": 1,
  "type": "proof",
  "id": "SHA256:3fK9…",
  "service": "github",
  "account": "wing",
  "accountId": 1234567,
  "at": "2026-12-20T10:00:00.000Z",
  "sig": "<身份密钥签名>"
}
```

- 双向绑定：发布位置证明「账户主人认领这把密钥」，`sig` 证明「密钥主人认领这个账户」。缺了签名，别人可把我的公钥挂到他的账户下，让人误以为我的 id 属于他的账户。
- `accountId` 是 GitHub 的数字用户 id，账户改名后仍能对上；校验以 `accountId` 为准，`account` 只作显示。

### 5.2 发布

- 载体：账户下的一个公开 gist，文件名固定 `mobile-agent-proof.json`，内容为 `{proof, card}`（名片随附，查到即可收为联系人）。
- 手动发布（已实现）：用户填 GitHub 用户名，应用查得数字 id 后签出证明文本；用户自己建公开 gist 后贴回链接，应用校验通过才记下。
- 一键发布（未做）：GitHub OAuth 设备流（device flow，无需后端与 client secret），只申请 `gist` 权限；发布完成即丢弃令牌，不存储、不用于其它任何事。需要先在 GitHub 注册一个开启 device flow 的 OAuth App，把其 client id 写进应用。
- 不以 GitHub 上的 SSH 签名密钥作证明：添加时不要求证明持有私钥，也无法附带对账户的签名，只能单向。

### 5.3 查找与校验

- 按用户名加联系人：`GET /users/{account}/gists` 找到该文件，再取全文。无需登录（匿名限额足够手动操作）；只在用户发起时联网，GitHub 会看到查询方 IP。
- 校验：gist 主人的数字 id 等于 `accountId` → `proof.sig` 能被名片 `key` 验过 → 名片 `key` 的指纹等于 `proof.id`。都过才显示「github:wing」并标「已核验 · 账户证明」。
- 收为联系人后记下 gist URL 与 `accountId`。打开联系人详情或手动刷新时重新校验：
  - 一致：保持。
  - 消失：标「证明已撤回」，降回原核验状态。
  - id 变了：不替换已存的 id，提示「github:wing 现在指向另一把密钥」，由用户决定；与固定主机指纹同一规则，防账户被盗后静默换钥。

### 5.4 撤回与边界

- 撤回：删除 gist 即可；本地记录一并删除。
- 账户被盗者可以发布假证明，所以账户证明只是身份线索：它影响核验标记，不产生信赖，不参与信任计算的边，不放行任何操作；当面核验与指纹比对仍更强。
- 隐私：证明把 id 与真实账户公开关联，默认不发布，逐个账户由用户决定。
- 智能体只读：可查询联系人的账户证明，不能发布或撤回。
- 之后可加的载体（同一 `proof` 格式，换 `service`）：个人网站 `/.well-known/mobile-agent-proof.json`、DNS TXT、Mastodon 等。

## 6. 声明

信任网由签名声明构成。两种类型，结构相同：

```json
{
  "v": 1,
  "type": "rely",
  "from": "SHA256:我",
  "to": "SHA256:对方",
  "level": 2,
  "scope": "*",
  "at": "2026-12-19T10:05:00.000Z",
  "sig": "<from 的身份密钥签名，格式见 §2.1>"
}
```

- `type: "verify"`：我确认 `to` 这把钥匙属于这个人（`level` 1；撤回为 0）。U2 起，联系人标为已核验（当面或比对 id）时自动签 `level: 1`，取消核验时签 `level: 0`。
- `type: "rely"`：我信赖 `to`。`level`：`-1` 不信任、`0` 未表态（即撤回）、`1` 有限信赖、`2` 完全信赖。
- `scope`：信赖的领域，第一期只用 `*`；之后可加 `agents`（他分享的智能体）、`skills` 等。
- 同一 `from → to`、同一 `type` 与 `scope`，`at` 最新者生效，本地只存这一条；撤回即签一条 `level: 0`。
- 备注（如「大学同学，做事靠谱」）只存本地，不进签名对象：签进去就无法在分享时去掉而不破坏签名。
- 暂不设 `expires`；需要时以新版本加入。
- 分享范围按对象设定（我对某人的 rely 与 verify 一起）：仅自己（默认）或分享给联系人（进我的声明包，U3 已实现）；「公开」与「只给指定联系人」等有了发布与点对点通道再加。

## 7. 信任计算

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

## 8. 交换与传播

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
- 声明包（U3 已实现）：`{"v":1,"type":"bundle","card":{…},"statements":[…]}`，以文本经系统分享发出，对方在「粘贴名片」框贴入即可（自动识别名片或声明包）。包本身不签名：名片与每条声明各自已签，分享因此不需要私钥。收下时名片按「未核验」收为联系人（已是联系人则按名片规则更新），只收名片主人自己签的、验签通过且比本地新的声明，其余跳过并计数。
- 第一期不转发：声明包只带发出者自己的声明。别人转来的第三方声明（C 对 D 的）留待以后；届时同样验签入库并标出转来者，推导时只按签名者算。
- 移除联系人时一并忘掉其声明；移除本人身份时一并删掉我签过的声明。
- 相隔两地的联系人经中继互换，见 `relay.md`；「公开」范围的声明如何发布未定，中继只做点对点转交。

## 9. 用在哪里

信任只影响提示与默认值，不单独放行危险工具。

```mermaid
flowchart LR
    T["推导信任"] --> U1["导入别人分享的智能体 / 技能<br/>按信任显示提醒强度"]
    T --> U2["收到别人的名片或声明<br/>显示核验与信任状态"]
    T --> U3["用户间 agent 消息（后期 · agent M8）<br/>按信任给 PermissionGate 默认 allow / ask / deny"]
    T --> U4["智能体可读的上下文<br/>如「这条分享来自较可信的 C」"]
```

- 第一期的实际用途：联系人与核验状态、信赖声明与推导视图。
- 智能体可只读查询（U4 已实现：`contact_list`、`contact_trust`，权限 allow，内置智能体都不带、由用户勾选），不能签发或改动声明；签发是用户本人在界面上的动作，确认键为 `data-ui-protected`。用户写的信赖备注不给智能体。
- 导入别人分享的智能体 / 技能时按信任显示提醒：应用目前没有分享智能体的功能，等它做出来（分享内容由作者身份签名）再接上。

## 10. 实现落点

```mermaid
erDiagram
    identity ||--o{ attestations : "签发 (from=我)"
    contacts ||--o{ attestations : "作为 from 或 to"
    identity ||--o{ proofs : "我发布的"
    contacts ||--o{ proofs : "对方的（已校验）"
    identity {
        string id PK "SHA256:…"
        string key "身份 SPKI base64"
        string keyBlob "Keystore 加密的私钥"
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
        string cardAt "名片的 at，取较新者"
        long addedAt
        long updatedAt
    }
    proofs {
        string ownerId PK "用户 id"
        string service PK "github"
        long accountId PK
        string account "显示用"
        string url "gist URL"
        string json "证明原文"
        string state "valid / withdrawn / changed"
        long checkedAt
    }
    attestations {
        string type PK "verify / rely"
        string fromId PK
        string toId PK
        string scope PK
        int level
        string at "只留最新一条"
        string json "原文含签名"
        string note "我的备注，只在本地"
        string via "转来者 id，本人为空"
        long receivedAt
    }
```

- 存储：本人身份（私钥密文与名片）在私有 SharedPreferences `identity`，与 SSH 设置同样不在 filesDir 下（U0 已实现，见 `arch.md` §5.2）；联系人、证明与声明用 Room 新增 `contacts` / `proofs` / `attestations`，DAO `TrustDao`；私钥以要求屏幕锁确认的 Keystore AES 密钥加密保存（§2.2）。U1P 先把他人的 GitHub 证明放在 `contacts` 行上（`proofAccount`/`proofAccountId`/`proofUrl`/`proofState`/`proofCheckedAt`，每人一个），本人的证明在 prefs `proofs`；`proofs` 表等到支持多种载体时再建。
- 核心：`trust/` 包，`IdentityKeys`（密钥、签名与校验、派生）、`KeyFile`（PEM 导入导出）、`Signed`（名片与签名对象）、`IdentityStore`（本机保存）、`Attestations`（验签、合并、生效规则）、`TrustGraph`（第 7 节计算，纯 Kotlin，可单测）、`Proofs`（证明签名与校验、GitHub 设备流与 gist 读写）。
- 会签名、导出私钥或改动身份的操作只在 JS bridge 上（U0：`identityState`/`identityCreate`/`identityImport`/`identityRename`/`identityExport`/`identityRemove`），不进 RPC，HTTP 对外服务与 device-link 碰不到；只读查询日后可进 RPC。
- RPC（本端扩展，登记到 agent-specs `fixtures/v1/impl/mobile-agent.json`，标 `extension`）：`identity.get`、`identity.card`、`proof.list`、`proof.publish`、`proof.withdraw`、`proof.check`、`contact.list`、`contact.add`（收名片，或按 `github:<用户名>` 查证明取名片）、`contact.update`（备注名、核验）、`contact.remove`、`trust.set`、`trust.list`、`trust.explain`、`trust.export` / `trust.import`（互换包）。
- 界面：没有身份时给「创建身份」与「已有身份」（导入密钥文件：选择文件或粘贴、口令、昵称）；有身份时为名片二维码、昵称、短 id 与完整 id、导出密钥文件（口令）、移除（U0 已实现，见 `docs/ui.md`）；「我的」页顶部显示昵称与短 id，点开即身份页；会签名、导出或移除的控件为 `data-ui-protected`，随后按需弹系统确认（屏幕锁 / 生物识别）；身份卡下「账户证明」（已发布的账户与状态、「绑定 GitHub」、撤回）；「我的」页「联系人」（U1 已实现：扫码、粘贴名片、备注名、核验、移除，见 `docs/ui.md`；U1P 再加「按 GitHub 用户名」）；联系人详情显示核验状态与账户证明（「github:wing · 已校验 / 已撤回 / 密钥已变」）、我的信赖、推导信任与路径、他分享给我的声明。
- 约定：agent 也消费时，名片、声明与 id 写入 agent-specs v2 `docs/v2/identity/`。

## 11. 分期

```mermaid
flowchart LR
    U0["U0 身份<br/>密钥对 · 密钥文件 · id · 昵称 · 名片二维码"] --> U1["U1 联系人<br/>扫码 / 分享收名片 · 核验 · 备注名"]
    U1 --> U1P["U1P 账户证明<br/>GitHub 发布 · 按用户名加联系人"]
    U1P --> U2["U2 信赖<br/>签发声明 · 信任计算 · 路径解释"]
    U2 --> U3["U3 互换<br/>声明分享范围 · 互换包 · 第三方声明入库"]
    U3 --> U4["U4 用途<br/>分享智能体 / 技能的信任提示 · 智能体只读查询"]
    U2 -.远程.-> L1["经中继互换<br/>relay.md"]
    U0 -.经中继.-> L2["同一身份多设备的自同步<br/>relay.md §7.1"]
    U4 -.后期.-> L4["丢失恢复<br/>联系人担保"]
    U4 -.后期.-> L3["用户间 agent 消息<br/>agent M8"]
```

## 12. 不做

- 中心注册表、全局用户名、全局信誉分。
- 实名认证。
- 区块链或任何需要共识的公开账本。
- 凭信任自动放行工具调用。

## 13. 未决

- 私钥泄露或密钥文件与设备全部丢失后的迁移：新 id 由旧 id 签迁移声明（旧私钥还在时），或由若干联系人担保（旧私钥已失），门槛几人、如何防冒领。
- 要求确认屏幕锁的超时（现为 30 秒）是否可调。
- 账户证明的定期重新校验：只在打开时校验，还是后台周期检查（联网频率与隐私）。
- 证明格式是否兼容既有做法（如 Keyoxide 的声明格式），以便第三方工具也能校验。
- `scope` 的取值集与是否允许自定义。
- 推导参数（衰减 0.8、跳数 3、档位阈值）是否开放给用户调整。
- 声明过期（`expires`）的默认值与到期提醒。
