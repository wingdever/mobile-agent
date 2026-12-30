# RemoteClient 跨网连接规格

> 适用前提：电脑具备独立联网能力。当前个人电脑只经手机热点联网，手机离开即离线，本规格的跨网实时控制暂不成立；同网/热点内直连不受影响，跨网需等到公网常驻节点或电脑独立联网落地。
> 范围：手机与已配对电脑 agent 的跨网可达。配对、双向 TLS、主机指纹固定与 `/api/call` + SSE 事件形状沿用 `agent-specs/docs/v2/remote/auth.md`；常驻双向事件流不在本文范围。
> 当前实现见 `arch.md` §5.1、`ledger/plans/remote-agent.md`、`app/src/main/java/com/wing/mobileagent/remote/`。

## 1 思路

统一前提为 **L4 TCP 字节透传**：手机与电脑上的 agent 直接完成双向 TLS，隧道只搬运 TCP 字节，不解密、不缓存、不改写 HTTP 或 SSE。手机侧只认一个可达的 `host:port`，不感知背后是哪种隧道服务。

```text
手机 RemoteClient ──TLS──> 公网入口 ──TCP 字节──> 隧道客户端 ──> agent 127.0.0.1:18766
   └── 出示 Keystore 客户端证书，固定主机指纹
```

隧道部署形态可替换，当前支持两种：自建公网服务器上的 frp / rathole TCP 透传；Cloudflare Tunnel 的 TCP ingress 配合手机侧 WARP 或 `cloudflared access tcp`。HTTP/HTTPS ingress 与 Zero Trust 的 L7 反代会终止 TLS，使主机指纹固定与 `authorized_keys` 失效，不采用。

## 2 分层与数据流

### 2.1 手机

`RemoteClient.client()` 按 `RemoteHost` 是否带 `tunnel` 配置 OkHttp 的 TCP 连接目标（直连或经公网入口）；OkHttp 在该连接上发起 TLS 握手，行为与局域网直连一致：出示 Keystore 客户端证书，`PinningTrustManager` 比对配对时记下的主机指纹，不符报 `host_changed`，连不上报 `offline`（`RemoteClient.kt:42-84`）。

`post()` 的请求体、`text/event-stream` 逐帧解析、取消方式与错误码均不变（`RemoteClient.kt:122-169`）。

### 2.2 隧道

隧道只透传原始 TCP 字节，不解析 TLS、HTTP 或 SSE。隧道空闲超时须大于一轮 SSE 的最长等待（含电脑上等待用户允许的 120 秒配对窗口）；手机侧 `readTimeout(0)` 保持不变。

公网入口与一台 agent 的 `127.0.0.1:18766` 一一对应；多台电脑需各自入口或额外端口映射。

### 2.3 电脑（agent）

保留现有局域网 HTTPS 监听（`core/transports/remote.js`），另起隧道客户端主动出站连公网入口，把收到的字节转发到本机 `127.0.0.1:18766`。`serveApiCall`、`remote.identify`、`authorized_keys` 与 `remote.pair` 均不改动：agent 看到的仍是手机证书指纹与同一套 `/api/call`。

## 3 地址与配对

`RemoteHost` 增加可选字段 `tunnel`（公网 `host:port`）；`url` 保留局域网地址。有 `tunnel` 时经隧道连接，隧道不可达时回退到 `url` 直连（同一局域网内仍可直连）。

配对二维码扩展可选 `tunnel` 字段：

```json
{ "v": 1, "url": "https://192.168.1.5:18766", "tunnel": "example.com:7443", "host": "SHA256:…", "code": "482913" }
```

`host` 仍是主机指纹，扫码即得，不经隧道服务端分发公钥。手动输入时填入公网入口地址，指纹核对与 `remote.pair {name}` 等待电脑上允许的流程不变。

agent 的 `remote.status` 与 `remote.pairing.start` 返回隧道入口地址与在线状态；二维码优先填入隧道入口，没有隧道时填入局域网地址。

## 4 连接生命周期与断线

- 隧道断开时，手机终止该电脑的在途 SSE 并报 `offline`，不重放已发出的 mutation；H5 显示 `runtime-banner`，恢复后由 `session.trajectory` 刷新在途轮次。
- 隧道客户端在电脑上自动重连，采用有界随机退避；重连后仍指向本机 HTTPS 监听，配对与 `authorized_keys` 不变。
- 停止生成经 `remoteCancel` 关闭对应 HTTP call，隧道连接保持复用。
- 电脑重启且隧道入口恢复后，手机按原有配对记录重连，无需重新配对。

## 5 部署形态

### 5.1 frp / rathole

用户在公网服务器上运行服务端，电脑上跑客户端，把 `127.0.0.1:18766` 暴露为 TCP 端口。手机直连该公网 `host:port`，无需安装额外应用或登录外部账号。

### 5.2 Cloudflare Tunnel TCP

电脑上配置 `cloudflared` 的 ingress 为 `service: tcp://localhost:18766`。手机侧需安装 WARP 或 `cloudflared access tcp`，在本地开一个代理端口，`RemoteClient` 连接该本地端口；TLS 握手仍由手机与 agent 直接完成。Cloudflare 账号与客户端软件属外部依赖。

## 6 安全边界与限制

- 隧道服务端可见公网地址、连接时间、流量大小与字节时序；不可见 TLS 明文、双方证书、`/api/call` 参数与结果。
- `host_changed` 由手机固定指纹判定，隧道服务端无法替换主机身份；客户端证书仍由 agent 的 `authorized_keys` 校验。
- 隧道仅透传字节，带宽与延迟取决于公网路径；大附件上传沿用现有 `importFile` 路径与限制。
- 多客户端同时连接同一台电脑的行为与局域网直连一致；每个 `chat.send` 的事件帧仍只发给发起该调用的连接。

## 7 改动清单

| 位置 | 内容 |
|---|---|
| `RemoteHosts.kt` | `RemoteHost` 增加 `tunnel` 字段；`remoteState()` 与配对结果带回该字段 |
| `RemoteClient.kt` | 按 `tunnel` 选择 TCP 连接路径；隧道不可达时回退局域网 `url` |
| `AgentBridge` | `remotePair` 与 `remoteState` 传递隧道地址；二维码解析读 `tunnel` |
| `remote.js` | 扫码与手动输入支持公网入口；`runtime-banner` 文案覆盖隧道断线 |
| `i18n.js` | 新增可见文案补英文 |
| agent `core/remote/index.js` | `remote.status` 与 `remote.pairing.start` 返回隧道入口与状态 |
| agent `core/transports/remote.js` | 隧道客户端配置与出站连接 |
| `agent-specs/docs/v2/remote/auth.md` | 二维码可选 `tunnel` 字段与 L4 透传前提 |

## 8 验收要点

- 手机与电脑不在同一局域网，经隧道扫码配对，发消息、收流式回复、重开历史、确认工具审批、停止生成均可用。
- 主机指纹不符时拒绝连接并提示 `host_changed`；隧道服务端只能看到 TLS 密文。
- 隧道断开后提示离线，恢复后刷新在途轮次且不重发消息；无需重新配对。
- frp / rathole 与 Cloudflare Tunnel TCP 两种部署均可连通；局域网直连不受影响。
