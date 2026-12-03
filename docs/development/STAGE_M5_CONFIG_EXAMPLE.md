# SmartQA 模型接入配置示例（M5：阿里云百炼 / OpenAI 兼容）

> 本文件只给**形状**，不含任何真实地址、模型名与密钥。
> 真实值由部署者在本机环境变量或本地 `.env` 中填写，**不要提交进仓库，不要发到聊天里**。

---

## 一、三种运行姿态（默认是第一种）

| 姿态 | 用途 | 配置 |
|---|---|---|
| **关闭（默认）** | 只用本地知识库，需要生成时返回 `LLM_DISABLED` | `LLM_ENABLED=false` |
| **Mock** | 联调编排链路，结果标 `MOCK` | `LLM_ENABLED=true`、`LLM_ADAPTER=mock` |
| **真实（阿里云）** | 真实模型生成，结果标 `REAL` | `LLM_ENABLED=true`、`LLM_ADAPTER=aliyun` + 三项凭据 |

> 真实模式下**三项缺任意一项都会 fail-closed 到 disabled**：
> 不会发请求、不会启用 `REAL`、也不会悄悄退回 Mock。

---

## 二、变量清单

| 变量 | 必填 | 示例形状 | 说明 |
|---|---|---|---|
| `LLM_ENABLED` | 是 | `true` | 总开关，默认 `false` |
| `LLM_ADAPTER` | 是 | `aliyun` \| `mock` \| `disabled` | 适配器选择 |
| `LLM_PROTOCOL` | 否 | `openai-compatible` | 目前只实现该协议；`dashscope-native` 未实现会被拒绝 |
| `LLM_BASE_URL` | 是 | `https://<host>/compatible-mode/v1` | 只写服务地址，**不要**带 `/chat/completions`（会自动补） |
| `LLM_MODEL` | 是 | `<你已开通的模型名>` | 代码中不写死 |
| `LLM_API_KEY` | 是 | `<你的 key>` | 只从环境变量注入 |
| `LLM_CONNECT_TIMEOUT_MS` | 否 | `3000` | 建连超时，范围 500–10000 |
| `LLM_READ_TIMEOUT_MS` | 否 | `15000` | 读取超时，范围 1000–60000 |
| `LLM_CALL_BUDGET_MS` | 否 | `20000` | 单轮问答内模型调用总预算（含重试），范围 1000–120000 |
| `LLM_MAX_RETRIES` | 否 | `1` | 临时故障重试次数，硬上限 1 |

Endpoint 推导规则（三种写法都能用）：

```
https://host/v1                      → https://host/v1/chat/completions
https://host/v1/                     → https://host/v1/chat/completions
https://host/v1/chat/completions     → 原样使用
其他协议（如 ftp://）                 → 启动即拒绝
```

---

## 三、填法示例

### 3.1 Windows PowerShell（当前会话生效）

```powershell
$env:LLM_ENABLED="true"
$env:LLM_ADAPTER="aliyun"
$env:LLM_PROTOCOL="openai-compatible"
$env:LLM_BASE_URL="https://<host>/compatible-mode/v1"
$env:LLM_MODEL="<model-name>"
$env:LLM_API_KEY="<your-key>"      # 只在本机设置，不要写进脚本提交
java -jar backend/target/springboot-0.0.1-SNAPSHOT.jar
```

### 3.2 Linux / macOS / Git Bash

```bash
export LLM_ENABLED=true
export LLM_ADAPTER=aliyun
export LLM_PROTOCOL=openai-compatible
export LLM_BASE_URL="https://<host>/compatible-mode/v1"
export LLM_MODEL="<model-name>"
export LLM_API_KEY="<your-key>"
java -jar backend/target/springboot-0.0.1-SNAPSHOT.jar
```

### 3.3 本地 `.env`（不改代码，只在本机）

```dotenv
LLM_ENABLED=true
LLM_ADAPTER=aliyun
LLM_PROTOCOL=openai-compatible
LLM_BASE_URL=https://<host>/compatible-mode/v1
LLM_MODEL=<model-name>
LLM_API_KEY=<your-key>
```

> 仓库根的 `.gitignore` 已忽略 `.env`、`application-local.yml`、`secrets/`、`*.secret`。
> **千万不要**把 `.env` 加入暂存区（`git status` 里出现 `.env` 就说明有风险）。

### 3.4 只用 Mock 联调（不需要任何凭据）

```dotnetenv
LLM_ENABLED=true
LLM_ADAPTER=mock
```

此时 `/qa/ask` 的 `modelMode` 恒为 `MOCK`，`message` 会明确写「非真实大模型输出」。

---

## 四、启动后如何确认装配正确

启动日志里应出现（不含密钥正文）：

```
[模型] 已装配阿里云真实适配器：AliyunDashScopeModelClient{provider=aliyun-dashscope,
       protocol=openai-compatible, model=<model>, endpoint=https://<host>/.../chat/completions,
       apiKey=<configured>}
```

如果出现下面任一情况，说明**没有进入真实模式**：

| 日志 | 含义 |
|---|---|
| `阿里云适配器配置不完整，缺少 LLM_API_KEY` | 环境变量没传进进程 |
| `协议 dashscope-native 尚未实现` | 协议选错，改回 `openai-compatible` 或等实现 |
| `未支持的适配器类型` | `LLM_ADAPTER` 拼写错误 |
| `LLM 未启用（llm.enabled=false）` | 总开关没开 |

---

## 五、冒烟检查

```bash
# 需要一个小程序用户令牌（见部署文档 5.3）
curl -s -X POST http://127.0.0.1:8081/qa/ask \
  -H "Authorization: Bearer $SMARTQA_WECHAT_TOKEN" \
  -H "Content-Type: application/json" \
  -d '{"question":"什么是软件工程"}' | jq '{status, modelMode, resultType, errorCode}'
```

判读：

| 返回 | 含义 |
|---|---|
| `status=SUCCESS` + `modelMode=REAL` | 真实链路打通 |
| `status=SUCCESS` + `modelMode=MOCK` | 还配在 Mock 上，检查 `LLM_ADAPTER` |
| `status=ERROR` + `errorCode=LLM_CALL_FAILED` | 真实调用失败（看后端日志的错误分类） |
| `status=SUCCESS` + `resultType=FALLBACK` + `degraded=true` | 调用失败但已用知识库原文回退（设计内降级，**不是** Mock） |
| `errorCode=LLM_OUTPUT_REJECTED` | 模型输出没通过真实性校验（引用伪造/未使用引用/篇幅异常） |

---

## 六、常见失败与处理

| 现象 | 错误分类 | 处理 |
|---|---|---|
| 401 / 403 | `AUTH_FAILED` | Key 无效、无权限或被禁用；**不会重试** |
| 429 | `RATE_LIMITED` | 配额/并发限制；系统最多重试 1 次 |
| 5xx | `UPSTREAM_SERVER_ERROR` | 上游故障；可重试 1 次，仍失败则降级 |
| 4xx 参数错误 | `INVALID_STRUCTURE` | 模型名或路径不对（如 `LLM_MODEL` 未开通、BASE_URL 少了版本段） |
| 连接/读取超时 | `TIMEOUT` | 调大 `LLM_READ_TIMEOUT_MS`/`LLM_CALL_BUDGET_MS`，或检查网络与代理 |
| 200 但空内容 | `EMPTY_RESPONSE` | 上游返回空；当失败处理，不当作「短回答」 |

---

## 七、安全清单（部署前逐条确认）

- [ ] `LLM_API_KEY` 只存在于本机环境变量或本地 `.env`，未进入 Git 历史；
- [ ] `git grep -n "<key 前 6 位>"` 无结果；
- [ ] 后端日志里搜不到 key（适配器出站文本统一过脱敏）；
- [ ] 审计表 `model_call_event` 只记状态/耗时/错误分类，不含提示词与回答全文；
- [ ] 真实模式下 `modelMode` 为 `REAL`，Mock 模式下为 `MOCK`，两者未混用。
