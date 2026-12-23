# classplan · 班级日程云端版云函数

`docs/CLASSPLAN_CLOUD.md` 的服务端实现。阿里云函数计算 FC 3.0，Python 3.10，
HTTP 触发器，**零第三方依赖**（`urllib` + 手写 OSS V1 签名，不需要 oss2，也不需要装层）。

```
classplan/v1/{classHash}/_index.json      全班清单摘要（可丢弃缓存）
classplan/v1/{classHash}/{planId}.json    一份清单正文（原样，服务端不改写）
notice/v1/config.json                     通用通知 + 经典等级考期次配置（2026-12-23 加，见第 6 节）
```

---

## 1. 环境变量

控制台「函数配置 → 环境变量」里逐个加。前五个**必填**，缺任何一个函数启动即失败，
日志里会打印缺哪个（`[classplan] 缺少环境变量 OSS_AK` 这样）。

| 变量 | 必填 | 说明 | 从哪拿 |
|---|---|---|---|
| `OSS_AK` | ✅ | RAM 子账号 `gzucm-pocket-app` 的 AccessKey ID | 阿里云控制台 → RAM 访问控制 → 用户 → 创建 AccessKey |
| `OSS_SK` | ✅ | 同一个 AccessKey 的 Secret | 同上（只在创建时显示一次，丢了只能重建） |
| `OSS_BUCKET` | ✅ | 桶名，现在是 `gzucm-pocket` | OSS 控制台 → Bucket 列表 |
| `OSS_ENDPOINT` | ✅ | `https://oss-cn-guangzhou.aliyuncs.com`（不带 `https://` 也会自动补） | OSS 控制台 → 概览 → 访问域名（**外网 Endpoint**，不要用内网那个） |
| `APP_TOKEN` | ✅ | 与 `qweather-proxy` **同一个**串，App 里 `X-App-Token` 带的就是它 | 自己定的一串随机字符，两端写一样 |
| `RATE_LIMIT_PER_MIN` | ⬜ | 每实例每分钟请求上限，默认 `60` | 不用填 |

> AK/SK 只放函数环境变量。**不要**写进仓库、不要写进 APK、不要写进任何脚本。
> 本地调试的 AK 在 `.secrets/oss.properties`（已 gitignore），
> 用 `export` 临时注入，测完 `unset`。

RAM 权限只需要 `gzucm-pocket` 桶的 `PutObject / GetObject / DeleteObject /
ListObjects / HeadObject`，不要给其它云资源权限。

---

## 2. 触发器与函数配置

| 项 | 值 |
|---|---|
| 函数类型 | **事件函数**（Web 函数也能跑，见下） |
| 运行环境 | Python 3.10 |
| 函数入口 | `index.handler` |
| 触发器类型 | **HTTP 触发器** |
| 请求方法 | `POST, GET, OPTIONS`（至少 POST / GET） |
| 鉴权方式 | **无需鉴权**（自己用 `X-App-Token` 兜一层） |
| 超时 | 15 秒（默认 3 秒不够，重建索引要连发十来个 HEAD） |
| 内存 | 128 MB 足够 |

代码只有 `index.py` 一个文件，直接在控制台「在线编辑」粘贴即可；用 `zip` 上传就
把 `index.py` 放在 zip 根目录。

> **已经打好的包（2026-12-23，含 `/notice` 路由与 `withNotice` 便车）**：
> 桌面 `vibecoding/广中医口袋/classplan-云函数代码.zip`（14898 字节，只含根目录
> `index.py`），以及 `oss://gzucm-pocket/deploy/classplan.zip`（需重新上传替换）。控制台建函数时选「通过 OSS 上传」
> 可以直接指这个路径，省得在本地找文件 —— 前提是给 FC 授予读该桶的权限
> （选 OSS 上传时会引导建角色）。本地也有一份 `serverless/classplan/index.py`，
> 改完代码要重新打包上传。
>
> ⚠️ 更新函数代码**只**需要重新上传 `index.py`（zip 或在线编辑粘贴）。
> 新增的 `/classplan/notice` 路由和 `withNotice` 便车不需要新环境变量、不需要改触发器配置。

`handler` 同时兼容两种函数类型：

- **事件函数** → `handler(event, context)`，`event` 里读 `rawPath` / `headers` /
  `body` / `isBase64Encoded` / `requestContext.http`
- **Web 函数** → `handler(environ, start_response)`

所以建错类型也能跑，不用为了「事件 / Web」返工。

> HTTP 触发器的路径是带前缀的：如果创建触发器时填的路径是 `/`，访问
> `<URL>/classplan/index` 就落到本函数；如果填了 `/api`，实际访问是
> `<URL>/api/classplan/index`，代码用的是 `endswith` 匹配，两种都认。

---

## 3. 部署后自检

把 `<URL>` 换成触发器给的公网地址，`<TOKEN>` 换成 `APP_TOKEN`。

**① 存活**

```bash
curl -s "<URL>/healthz"
# {"ok": true, "time": 1732350000}
```

**② token 是否生效**

```bash
curl -s -X POST "<URL>/classplan/index" \
  -H "Content-Type: application/json" \
  -H "X-App-Token: wrong" \
  -d '{"class":"一院23中医(铁涛)5"}'
# {"ok":false,"error":"bad_token","message":"APP_TOKEN 不对"}
```

**③ 列一个空班**（没发过清单的班，应返回空数组而不是报错）

```bash
curl -s -X POST "<URL>/classplan/index" \
  -H "Content-Type: application/json" \
  -H "X-App-Token: <TOKEN>" \
  -d '{"class":"测试班-未发布过"}'
# {"ok":true,"updatedAt":0,"plans":[]}
```

**④ 读写删一条龙**

```bash
# 发布
curl -s -X POST "<URL>/classplan/publish" \
  -H "Content-Type: application/json" -H "X-App-Token: <TOKEN>" \
  -d '{"class":"测试班","uploader":"2023014093",
       "plan":{"key":"张三","maintainer":"2023014093","className":"测试班",
               "updatedAt":1732350000000,
               "tasks":[{"id":"t1","title":"自检条目","updatedAt":1732350000000}]}}'
# {"ok":true,"id":"<6位hex>","updatedAt":1732350000000}

# 读列表 / 读正文（id 用上一步返回的）
curl -s -X POST "<URL>/classplan/index" -H "Content-Type: application/json" \
  -H "X-App-Token: <TOKEN>" -d '{"class":"测试班"}'
curl -s -X POST "<URL>/classplan/get" -H "Content-Type: application/json" \
  -H "X-App-Token: <TOKEN>" -d '{"class":"测试班","id":"<6位hex>"}'

# 删
curl -s -X POST "<URL>/classplan/delete" -H "Content-Type: application/json" \
  -H "X-App-Token: <TOKEN>" -d '{"class":"测试班","id":"<6位hex>","uploader":"2023014093"}'
# {"ok":true}
```

**⑤ 删索引验自愈**（可选，但最能说明「索引只是缓存」）

用 OSS 控制台删掉 `classplan/v1/<测试班hash>/_index.json`，再调一次 ③ 的
`index`，应该仍能列出刚才那份清单（服务端 ListObjects + HEAD 重建并回写）。

---

## 4. 错误码

契约里的（`docs/CLASSPLAN_CLOUD.md` 2.3 / 2.4）：

| HTTP | `error` | 什么时候 |
|---|---|---|
| 403 | `bad_token` | `X-App-Token` 不对或没带 |
| 400 | `bad_class` | `class` 缺失 / 空 / 超过 40 字 |
| 400 | `bad_key` | `plan.key` 缺失 / 空 / 超过 12 字；或 `uploader` 缺失 |
| 400 | `bad_count` | `tasks` 不是 1~50 条；或正文超过 256KB |
| 409 | `quota_user` | 同一 `uploader` 在本班已发 2 份，还要新增 |
| 409 | `quota_class` | 本班已有 8 份，还要新增 |
| 404 | `not_found` | 清单不存在 / `id` 形状不对 / 路径不认识 |
| 403 | `not_owner` | 删别人的清单；或覆盖别人已发的同一 key |

契约之外的两个**运维码**（契约没写，但线上必须有，否则只能回 200 或裸 500）：

| HTTP | `error` | 说明 |
|---|---|---|
| 429 | `rate_limited` | 单实例每分钟超过 60 次 |
| 500/502 | `server_error` | OSS 不通 / 正文损坏 / 未捕获异常。细节只进日志 |

响应体永远是 `{"ok":false,"error":"<码>","message":"<中文人话>"}`，`message`
可以直接显示给同学。

---

## 5. 设计要点与已知边界

- **索引可丢**：`_index.json` 读不到、解析失败、结构不对，一律 ListObjects +
  逐个 HEAD 重建再回写。单条对象坏了只跳过它，不影响整班。索引写失败只打日志，
  不会把一次成功的发布变成 500。
- **元数据是重建的数据源**：`x-oss-meta-maintainer / -key / -count / -updatedat`。
  学委名字是中文，HTTP 头只能放 ASCII，所以 key / maintainer 写入前 `quote`、
  读出时 `unquote`。元数据缺失的对象会退回读正文，老数据也能重建。
- **`updatedAt` 取正文里的值**（学委本地改的时间），正文没带才用服务器时间；
  这个值只写进索引和元数据，**不改正文**。
- **配额按 `maintainer` 统计**：云端版 `uploader` 就是学号，元数据里记的也是它。
  更新自己那份不占新额度。
- **并发**：发布是「读索引 → 写对象 → 写索引」，没有事务；两个请求同时新增时
  理论上有几毫秒的窗口能突破配额（比如同时变成 3 份）。一个班一般一个学委，
  为此上分布式锁不值得。
- **限流是进程内的**：FC 会扩容、会回收，挡不住分布式刷，只防「一个班同时
  打开把 OSS QPS 打满」。跟 `qweather-proxy` 一个性质，别当安全边界。
- **鉴权模型**：`uploader` / `class` 都是客户端上报的，服务端验不了真伪。
  这是「可追溯 + 有配额」，不是身份认证。详见契约第 3 节。
- **不要给 `classplan/` 前缀开公共读**：桶保持「阻止公共访问」，读写全走本函数。

---

## 6. 通知下发 `/classplan/notice`（2026-12-23 加）

同一个 `classplan` 函数新增的一条路由：把「通用通知（弹窗 / 横幅）+ 经典等级考期次」
整份配置从 OSS 下发给 App，不用发版就能改文案、换期次。**和班级日程共用
`X-App-Token`、限流、错误码规范**，不新增环境变量，也不动 `qweather-proxy`。

### 6.1 路由与响应

| 项 | 值 |
|---|---|
| 路径 | `/classplan/notice`（`GET` / `POST` 都行，和现有路由一样按 `endswith` 匹配，带前缀 `/api` 也认） |
| 鉴权 | `X-App-Token`，不对 → `403 bad_token` |
| 限流 | 和其余路由共用 `rate_ok`（单实例每分钟 `RATE_LIMIT_PER_MIN`） |
| 数据源 | OSS 对象 `notice/v1/config.json`（见 6.3） |

响应：

```jsonc
// 200：正常 / 对象不存在 / 空文件（后两种返回「空配置」，不是错误）
{"ok": true, "config": { "schema": 1, "revision": 12, "notices": [ ... ], "exams": [ ... ] }}

// 200 空配置（对象还没上传 / 是空文件）
{"ok": true, "config": {"schema": 1, "revision": 0, "notices": [], "exams": []}}

// 502：OSS 不通 / 对象超过 256KB / 不是合法 JSON / 根不是对象
{"ok": false, "error": "server_error", "message": "通知配置暂时读不到，请稍后重试"}
```

> **为什么读失败不返回空配置**：客户端会把一次成功的配置缓存一整天。要是
> OSS 抖一下就把「空配置」当成成功落库，真正的通知和考级期次会被冲掉一整天。
> 所以「对象不存在 / 空文件」= 空配置（ok），「读不到 / 坏了」= 502（客户端不缓存、下次再试）。

服务端只做**结构**上的轻量校验：根必须是对象；`notices` / `exams` 必须是数组，
数组里的非对象条目直接丢掉；各最多保留 50 条；超过 256KB 拒收；
`schema` / `revision` 非整数时回落到 `1` / `0`；其余字段（含未知字段）原样保留。
**条目内部的字段校验（时间窗、`placement`、action 白名单、版本 / 学段）在客户端做** ——
那边有单测，也能随 App 版本收紧，老客户端遇到不认识的写法会自己忽略。

### 6.2 配置 Schema

完整示例见同目录 [`notice.example.json`](notice.example.json)。字段说明：

```jsonc
{
  "schema": 1,                    // 配置版本，客户端当前只认 1（缺省按 1）
  "revision": 12,                 // 配置修订号，给人看的；缺省 0
  "notices": [                    // 通用通知，缺省 []
    {
      "id": "winter-checkin-2027", // 必填。只允许字母、数字、. _ -，最长 64
      "revision": 1,              // 必填。同 id 改了内容就把 revision +1，用户才会重新被提醒
      "title": "标题（单行，弹窗用）", // title / body 至少一项非空
      "body": "正文纯文本（可含换行）",
      "placement": "dialog",      // 只允许 "dialog"（居中弹窗）/ "banner"（今日页顶部滚动横幅）；其它值整条忽略
      "severity": "info",         // "info"（默认）/ "warn"（仅影响配色）
      "startAt": "2026-12-30T09:00:00+08:00",  // 生效起（含）。带时区偏移的 ISO-8601 或 epoch 毫秒
      "endAt": "2027-01-05T21:00:00+08:00",    // 失效止（不含）。必须晚于 startAt，否则整条忽略
      "priority": 50,             // 同时多条时取最大；缺省 0；同 priority 按 id 升序
      "dismissible": true,        // 缺省 true。false 时忽略配置里的 DISMISS 动作（不能「不再提醒」）
      "minVersionCode": 0,        // 0 / 缺省 = 不限；按 App 的 VERSION_CODE 比
      "maxVersionCode": 0,
      "audience": { "campus": ["UNDERGRAD", "GRADUATE"] }, // 缺省 / 空 / 全是认不出的值 = 不限学段
      "actions": [                // 缺省 []。不合规的 action 整条丢弃
        { "label": "去查看", "type": "OPEN_PAGE", "target": "grades" },
        { "label": "不再提醒", "type": "DISMISS" }
      ]
    }
  ],
  "exams": [                      // 经典等级考期次，缺省 []。与 App 内置列表合并（同 id 远端覆盖本地，新 id 追加）
    {
      "id": "2026H2",             // 必填
      "periodName": "2026年下半年", // 必填
      "opensAt": "2026-12-22T16:00:00+08:00",  // 必填，含
      "closesAt": "2027-01-04T10:00:00+08:00", // 必填，不含；必须晚于 opensAt
      "queryUrl": "https://zyjdbm.oumakspt.com:9200/examfrontM1/score/initializeCX.htm",
                                  // 必填，且必须是 http/https + 白名单域名
      "queryWindowText": "12月22日 16:00 — 1月4日 10:00", // 可缺省，缺省按时间自动拼
      "closingNote": "通过分数 ≥60 分。……", // 可缺省
      "desktopMode": true         // 缺省 true
    }
  ]
}
```

**`actions[].type` 白名单**（不认识的 type 整条丢弃）：

| type | target | 行为 |
|---|---|---|
| `OPEN_URL` | 完整 URL | `http/https`，且 host 必须在白名单：`gzucm.edu.cn` 及其子域、`tcmtest.org.cn` 及其子域、`oumakspt.com` 及其子域（与内置浏览器同一套 `isAllowedServiceHost`）。不合规整条丢弃 |
| `OPEN_PAGE` | `grades` / `level` / `power` / `today` | 跳 App 内对应页面（`level` = 工作台 → 成绩页的考级 Tab）。其它值整条丢弃 |
| `DISMISS` | 忽略 | 「不再提醒」：记下 `id:revision`，同一条不再弹；`revision` 变了会重新提醒 |

**展示口径**（客户端）：`dialog` 同一时刻只弹优先级最高的一条，`banner` 同理只显示一条；
`dialog` 点遮罩 / 返回只关本次（同一次运行内不再弹，重启还会弹），点 `DISMISS` 才永久记下；
考级提醒（成绩页弹窗 + 考级 Tab 横幅）仍走 `ClassicExam` 自己的逻辑，和通用通知互不影响。

### 6.3 如何发布（改通知不用发版）

1. 本地改好一份 JSON（可从 `notice.example.json` 复制），用 JSON 校验工具确认合法。
2. OSS 控制台 → Bucket `gzucm-pocket` → 文件列表 → `notice/v1/`（没有就新建目录）
   → 上传 `config.json`，**覆盖**已有对象。`Content-Type` 选 `application/json` 即可
   （带不带 utf-8 BOM 都能读）。
3. 建议每改一次把顶层 `revision` +1；某一条通知改了文字就把该条的 `revision` +1，
   用户才会再次看到弹窗。只是撤下通知：把对应条目从 `notices` 里删掉、顶层 `revision` +1 再覆盖。
4. 验证：用 6.5 的 curl 看返回；App 端每天最多拉一次（或在班级日程同步时便车带回），
   当天已经拉过的话要等第二天（或清 App 数据）才会看到新配置。

> 桶保持「阻止公共访问」，`notice/` 前缀**不要**开公共读 —— 只通过本函数下发。
> `notice/v1/config.json` 里只放要公开展示的文案，别写任何密钥或内部信息。

### 6.4 便车：`POST /classplan/index` 带 `withNotice`

云函数按调用次数计费，所以 App 在例行同步班级日程（`/classplan/index`）时
**同一次请求**就把通知配置捎回来，当天已经同步过班级日程就不必再单独调 `/notice`。

```bash
# 请求体（或 query：`?class=...&withNotice=1`）加一个 withNotice
{"class": "一院23中医(铁涛)5", "withNotice": true}

# 响应顶层多一个 notice 字段（就是 /notice 里的那个 config 对象）
{"ok": true, "updatedAt": 0, "plans": [], "notice": {"schema": 1, "revision": 1, "notices": [], "exams": []}}
```

- `withNotice` 认 `true` / `1` / `"1"` / `"true"`（大小写不敏感）；不带或为假时**完全不读 OSS**，响应和以前一字不差。
- 便车读通知失败（对象坏了 / OSS 不通 / 抛异常）时**只是省略 `notice` 字段**，
  主业务响应照常 200 —— 便车只能是顺路，不能拖累班级日程。
- 客户端拿到 `notice` 后与单独调 `/notice` 一样落库，并把「最近成功拉取时间」记为当前，
  当天就不再单独拉 `/notice`。`plan/get`、`publish`、`delete` 不带这个参数。

### 6.5 自检 curl

```bash
# ① 正常（对象不存在也应返回 200 + 空配置）
curl -s "<URL>/classplan/notice" -H "X-App-Token: <TOKEN>"
# {"ok":true,"config":{"schema":1,"revision":0,"notices":[],"exams":[]}}

# ② token 不对 → 403
curl -s "<URL>/classplan/notice" -H "X-App-Token: wrong"
# {"ok":false,"error":"bad_token","message":"APP_TOKEN 不对"}

# ③ 便车：响应里应多出 notice，plans / updatedAt 照旧
curl -s -X POST "<URL>/classplan/index" \
  -H "Content-Type: application/json" -H "X-App-Token: <TOKEN>" \
  -d '{"class":"测试班-未发布过","withNotice":true}'
# {"ok":true,"updatedAt":0,"plans":[],"notice":{...}}

# ④ 不带 withNotice：没有 notice 字段
curl -s -X POST "<URL>/classplan/index" \
  -H "Content-Type: application/json" -H "X-App-Token: <TOKEN>" \
  -d '{"class":"测试班-未发布过"}'
# {"ok":true,"updatedAt":0,"plans":[]}
```
