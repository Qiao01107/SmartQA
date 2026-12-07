# SmartQA M8 前端集成设计修正报告

- 分支：`qt`（仅在 `qt` 上修改，未触碰 `main` / `dev`）
- 基线提交：`a21ef90`（docs(qt): M6-M9 report, API contract and deployment guide (M10)）
- 本次代码提交：`bccee79`（fix(qt): fold intelligent QA into the original home page）
- 本轮范围：**只修正前端集成方式**。`LLM_ENABLED=false`、`LLM_ADAPTER=disabled`，
  未配置任何 API Key，未向阿里云发起任何请求；后端问答优先级、`SecurityConfig` 角色规则、
  Web 管理后台职责均未改动。

---

## 一、原设计问题

上一轮（M8，提交 `a585f33`）把多轮智能问答实现成了**一个与原有问答并列的独立聊天业务**：

| 原实现 | 问题 |
|---|---|
| 新增 `pages/chat/chat` 页面，走 `/qa/session` + `/qa/ask` | 智能问答被做成了「另一个聊天」，而不是原有问答的增强 |
| 在「个人中心」新增「多轮智能问答」入口 | 用户被告知「想用智能问答请去另一个入口」，与产品定位相反 |
| 原有首页仍走 `/apart` + `/add_chatting`，只支持单轮 | 同一产品内两套问答能力并存，用户不知道自己该点哪一个 |
| 历史页点击旧记录时再次调用 `/apart` 生成答案 | 用「重新问一遍」冒充历史回答，既不符合事实，也会产生新记录 |

结论：能力已经做出来了，但**挂错了位置**。修正方向不是重写，而是把能力搬回原有问答页面，
让「对话」页本身就是升级后的智能问答。

---

## 二、实际修改的页面和文件

| 文件 | 修改性质 | 说明 |
|---|---|---|
| `miniprogram/utils/qa.js` | **新增** | 统一问答服务模块：会话增删查、`/qa/ask`、消息装配、状态文案、收藏 |
| `miniprogram/pages/home/home.js` | 重写 | 原有首页接入统一问答：文字/语音/热搜统一发送、多轮上下文、会话管理、证据、提示 |
| `miniprogram/pages/home/home.wxml` | 重写 | 保留原气泡与输入栏结构，新增会话栏、状态行、来源折叠 |
| `miniprogram/pages/home/home.wxss` | 扩充 | 沿用原配色（`#10cfe5` 气泡、`#f1f1f1` 背景），新增会话栏/证据/提示样式；输入栏改回文档流，不再遮挡最后一条消息 |
| `miniprogram/pages/user/user.wxml` | 修改 | 删除「多轮智能问答」独立入口，其余入口（历史/收藏/改密/反馈/意见反馈/退出）保持不变 |
| `miniprogram/pages/user/user.js` | 修改 | 删除 `openChat` 跳转方法 |
| `miniprogram/app.json` | 修改 | 移除 `pages/chat/chat` 页面注册（源码保留，见第三节） |
| `miniprogram/app.js` | 修改 | `globalData` 增加一次性字段 `pendingSessionId`（tabBar 页面无法带参跳转） |
| `miniprogram/pages/history/history.js/.wxml/.wxss` | 重写 | 分区展示「智能问答会话」与「旧版单轮搜索历史」；旧记录不再调用 `/apart` |
| `miniprogram/pages/simplequestion/simplequestion.js/.wxml/.wxss` | 修改 | 旧记录没有回答时如实说明，不再伪造答案；问题参数改为 URL 编码后传递 |
| `miniprogram/pages/chat/chat.js/.wxml` | 修改 | 改为复用 `utils/qa.js`，作为对照/回滚源码保留，不再注册为页面 |

**未修改**：`backend/**`（含 `SecurityConfig`、问答优先级、`/apart`）、`web/**`、`database/**`、`.env`。

### 2.1 为什么 `pages/chat/chat` 保留源码

按「优先迁移或复用，不要直接删除导致代码丢失」的要求，本页**只取消页面注册与所有入口跳转**，
文件仍在仓库中，且已改为调用 `utils/qa.js`——即使将来恢复注册，也不会出现第二套问答逻辑。
文档此处明确：它不是用户可见入口，也不是第二个聊天业务。

---

## 三、复用的组件

没有新建会话组件，而是把 `pages/chat/chat` 中已经验证过的逻辑抽成一个工具模块，两处共用：

| 复用项 | 位置 | 复用方 |
|---|---|---|
| 会话列表 / 创建 / 详情 / 历史 / 重置 / 关闭 | `utils/qa.js` | 首页、历史页、chat 页（保留源码） |
| 统一问答 `/qa/ask`（含 `requestId` 幂等键） | `utils/qa.js#ask` | 首页文字、语音、热搜 |
| 消息视图装配（问题-回答配对、证据、收藏态） | `utils/qa.js#decorateMessages` | 首页、chat 页 |
| 状态文案（DIRECT / GENERATED / 降级 / 证据不足 / 模型失败） | `utils/qa.js#statusText`、`#describeResult` | 首页、chat 页 |
| 收藏列表与收藏切换 | `utils/qa.js#listCollectibles`、`#setCollectible` | 首页 |
| 原有视觉：`leftMsg` / `rightMsg` / `inputRoom` / 头像与机器人图标 | `pages/home/home.wxss` | 首页消息列表 |

一处刻意的性能取舍：收藏状态改为**一次 `/collectible` 拉全量再本地比对**，
不再对每条消息调用 `/get_collectible`（50 条历史会打出 50 个请求）。

---

## 四、新旧接口调用区别

### 4.1 调用链对比

| 环节 | 改造前（原首页） | 改造后（原首页） |
|---|---|---|
| 文字提问 | `POST /apart {text}` | `POST /qa/ask {question, sessionId, requestId, isVoice:false}` |
| 语音提问 | 识别后 `POST /apart {text}` | 识别后 `POST /qa/ask {..., isVoice:true}`（与文字同一函数） |
| 热搜问题 | 直接展示预置答案 + 写 chatting | 走统一问答，作为一次真实提问 |
| 聊天记录落库 | 前端 `POST /add_chatting` | **不再调用**，由 `/qa/ask` 在服务端一次写入 `qa_message` |
| 会话 | 无 | `GET /qa/session`、`POST /qa/session`、`GET /qa/session/{id}`、`GET .../messages`、`POST .../reset`、`POST .../close` |
| 收藏 | 每条消息一次 `/get_collectible` + 收藏/取消 | 一次 `POST /collectible` 取全量 + `add/remove_collectible` |
| 身份 | JWT（`Authorization: Bearer`） | 不变，仍由 `utils/request.js` 统一附带 |

### 4.2 请求体

```json
{
  "question": "他属于哪个学院",
  "sessionId": "8f0c…（无会话时前端先 POST /qa/session 自动创建）",
  "requestId": "mp-1765…-384912",
  "isVoice": false
}
```

- `requestId` 每次提交生成一次，**重复点击不会生成重复问答**：前端用 `sending` 闸门拦截并发点击，
  后端用 `requestId` 唯一索引兜底，重复到达只回放同一份结果。
- 没有有效会话时自动创建并把 `sessionId` 记入页面状态，后续轮次复用。

### 4.3 兼容性

- 旧 `/apart` 接口**保留**，后端业务顺序与响应结构（`text/plain` 裸字符串）均未改动；
  只是小程序新版首页不再调用它。回归测试 `legacyApartContractUnchanged` 仍通过。
- `/qa/ask` 与 `/qa/llm/ask` 仍是同一 `ConversationService#ask`，未新增分支。

---

## 五、用户操作流程

1. 登录后进入 tabBar「对话」页——这就是唯一的问答入口。
2. 首次提问（键盘回车 / 按住说话 / 点热搜问题）时，若没有会话，前端自动创建并保存 `sessionId`。
3. 提问后：右侧气泡为问题，左侧气泡为回答；回答下方显示状态（知识库直接回答 / 基于证据生成 / 已降级 / 证据不足）。
4. 点「查看来源（N）」展开真实 Evidence（来源类型、证据 ID、正文、来源标识），再点收起。
5. 继续追问即多轮：会话栏显示「第 N 轮 · 进行中 · 上下文代次」，发生指代消解时问题下方提示「已结合上下文理解为：…」。
6. 会话栏操作：
   - **切换**：picker 选择历史会话，消息与上下文随之切换；
   - **新建**：创建新会话，上下文从零开始；
   - **重置上下文**：历史消息保留，后续提问不再引用旧对话；
   - **关闭**：该会话不能再提问，历史仍可查看。
7. 收藏：回答右侧图标点击即收藏/取消，图标与提示同步变化。
8. 个人中心 →「问题搜索历史」：上半部分是智能问答会话（点按回到「对话」页并定位该会话），
   下半部分是旧版单轮搜索历史（只展示问题原文，明确提示当时的回答未落库）。
9. 登录失效（401）：统一请求封装清理本地令牌并跳转登录页；无权限（403）弹出「无权访问」。

---

## 六、测试结果

### 6.1 后端（真实 MySQL + Neo4j，模型关闭）

| 命令 | 结果 |
|---|---|
| `mvn test` | **PASS**：`Tests run: 278, Failures: 0, Errors: 0, Skipped: 11` |
| `mvn package` | **PASS**：`BUILD SUCCESS`，产物 `backend/target/springboot-0.0.1-SNAPSHOT.jar` |

> 说明：首次直接运行 `mvn test` 时出现 37 个 `ApplicationContext` 加载错误，根因是本机 shell 未注入
> `NEO4J_PASSWORD`（`Neo4jConfig` 在缺失口令时按设计拒绝启动），与本次前端改动无关。
> 启动 `smartqa-neo4j` 容器并从 `.env` 注入环境变量后，278 项全部通过。
> 过程中未打印、未提交任何口令。

关键用例（均为既有测试，未新增、未放宽）：

- `directAnswerKeepsLegacyContract`：`/qa/ask` 无 `sessionId` 时保持旧契约（`DIRECT`、不带会话字段）。
- `multiTurnSessionFlow`：创建 → 追问（`rewriteApplied=true`）→ 历史 4 条 → 重置（`contextEpoch=2`）→ 重置后追问 `INSUFFICIENT` → 历史 6 条。
- `sessionOwnershipIsEnforced`：他人会话 403，不存在会话 404。
- `legacyApartContractUnchanged`：`/apart` 响应仍为裸字符串。
- `SessionConcurrencyIntegrationTest`：并发重复 `requestId` 只落一轮。

### 6.2 Web 管理后台

| 命令 | 结果 |
|---|---|
| `npm run build` | **PASS**：`✓ built in 23.13s`，无告警阻断 |

Web 端本轮未改动（管理后台职责不变）。

### 6.3 小程序静态验证（可自动化的部分）

| 检查 | 结果 |
|---|---|
| `node --check` 全部改动脚本（`utils/qa.js`、`home.js`、`chat.js`、`history.js`、`simplequestion.js`、`user.js`、`app.js`） | 通过 |
| `app.json` JSON 合法性 | 通过，`pages/chat/chat` 已移除 |
| 事件绑定一致性（WXML `bind*` ↔ JS 方法） | `home` 16 个、`history` 3 个、`user` 5 个，**无缺失** |
| WXML 标签闭合 | 5 个改动页面全部 OK |
| 共享模块逻辑（桩环境断言） | 通过：消息配对、改写标记归属用户消息、已收藏标记、证据透传、状态文案、`requestId` 唯一 |
| 旧接口残留扫描 | `miniprogram` 内已无 `/apart`、`/add_chatting` 调用（仅注释说明） |

### 6.4 未执行 / BLOCKED

| 项目 | 状态 | 原因 |
|---|---|---|
| 微信开发者工具真机/模拟器 UI 验收 | **BLOCKED** | 当前环境无法启动微信开发者工具，未做视觉与交互实机验收 |
| 真实阿里云模型调用 | 按计划不执行 | `LLM_ENABLED=false`、`LLM_ADAPTER=disabled`，无 Key |

**不宣称已完成视觉验收。** 上述 6.3 只能证明代码层一致性，不能替代肉眼验收。

---

## 七、人工验收项目

需在微信开发者工具中按下列清单逐项确认（当前均未执行，状态 BLOCKED）：

### 7.1 入口与导航
- [ ] 个人中心不再出现「多轮智能问答」，其余入口（历史/收藏/改密/反馈/意见反馈/退出）均可用。
- [ ] 「对话」tab 是唯一问答入口，页面无空白页、无 404 跳转。
- [ ] 历史页点「智能问答会话」能回到「对话」tab 并定位到该会话（而不是第一条）。

### 7.2 提问主链路
- [ ] 文字提问正常返回回答，气泡样式与改造前一致（右青色/左白色）。
- [ ] 语音提问（按住说话 → 点击发送）正常，识别结果与回答均正确，`isVoice` 生效。
- [ ] 连续追问可用，代词消解生效时显示「已结合上下文理解为：…」。
- [ ] 重复快速点击发送/连续回车，只产生一轮问答（`qa_message` 不重复）。
- [ ] 新建会话后上下文重置（追问不再引用上一会话内容）。
- [ ] 切换会话后消息与上下文不串（快速来回切换验证）。

### 7.3 展示与提示
- [ ] 回答下「查看来源（N）」展开的是真实 Evidence，收起/展开正常。
- [ ] 模型关闭时仍能直接回答（FAQ/模板/图谱），状态显示「知识库直接回答」。
- [ ] 无证据时显示「证据不足，已拒答」及提示条。
- [ ] 降级场景提示「模型生成暂不可用，已回退为知识库原文」。
- [ ] 历史消息刷新后仍带证据与状态。

### 7.4 兼容与安全
- [ ] 收藏图标点击后状态与提示正确，重新进入会话仍显示已收藏。
- [ ] 「对回答不满意」反馈流程正常。
- [ ] 令牌过期（401）自动回登录页；越权（403）弹出无权访问。
- [ ] 旧版 `/apart` 仍可被旧客户端调用（可用 curl 或旧版页面验证）。

---

## 八、Git Commit ID

| 提交 | 内容 |
|---|---|
| `bccee79` | `fix(qt): fold intelligent QA into the original home page (M8 integration fix)` —— 全部小程序改动 |
| 本文档提交 | `docs(qt): M8 UI integration fix report`（哈希见 `git log -1 -- docs/development/STAGE_M8_UI_INTEGRATION_FIX.md`） |

仅 `qt` 分支改动，已推送 `origin/qt`；`main`、`dev` 未触碰。
