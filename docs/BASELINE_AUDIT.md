# SmartQA 第一阶段基线核查报告（BASELINE AUDIT）

- 版本：1.0
- 日期：2026-12-03（Asia/Shanghai）
- 核查对象：`D:/School/3/up/软工/SmartQA`，分支 `main`，HEAD `a64d1d4`
- 依据文档：`docs/QIAOTE_MODULE_IMPLEMENTATION_PLAN.md`（评审稿 1.0，2026-11-30）
- 核查方式：只读静态源码阅读 + 本机 MySQL 8.0.46 只读元数据查询（经用户明确授权）
- 本阶段边界：未修改任何 Java / Vue / 小程序 / 配置 / SQL / 依赖；未执行迁移；未启动服务；未运行构建或测试；未执行 `git reset` / `checkout` / `clean` / `stash`；唯一新增文件为本报告。

## 标注约定

| 标注 | 含义 |
|---|---|
| **CONFIRMED** | 已用源码行号或实际元数据查询确认 |
| **NOT_VERIFIED** | 静态可读但未运行验证，或缺少运行条件 |
| **BLOCKED** | 缺少必要条件（服务未运行、缺少凭据、需用户授权） |
| **RISK** | 存在潜在缺陷、契约脆弱点或后续开发障碍 |

本报告所有“行号”均指核查时工作区文件的真实行号（含未提交修改）。未提交修改会被后续任何 `checkout` 覆盖，行号可能漂移。

---

## 一、当前项目真实结构

### 1.1 仓库形态

**CONFIRMED**：单 Git 仓库承载三端 + 数据库脚本 + 文档，不是多模块 Maven 或多包 monorepo。

| 目录 | 形态 | 规模 |
|---|---|---|
| `backend/` | Spring Boot 3.5.16 + MyBatis XML + 原生 Neo4j Driver | 81 个 `main` Java 文件、4 个测试文件、16 个 Mapper XML |
| `web/` | Vue 3 + Vite 7 后台管理前端 | 47 个 `src` 文件（含 13 个页面、12 张静态图） |
| `miniprogram/` | 原生微信小程序（无框架） | 11 个页面、38 个图标资源 |
| `database/` | 单文件 `数据库.sql`（2022 年 Navicat 导出） | 11 张表，含 `DROP TABLE IF EXISTS` |
| `docs/` | 交付/安全/结构文档 + 本阶段新增文档 | 19 个 Markdown + `archive/`、`original/` |

**CONFIRMED**：Git 跟踪文件数 = 288（`git ls-files | wc -l`）。

### 1.2 后端包结构（真实类清单）

**CONFIRMED**：`backend/src/main/java/com/example/springboot/` 下共 11 个包、81 个类。

| 包 | 类 |
|---|---|
| （根） | `ExampleApplication` |
| `config` | `AdminInitializer`、`Neo4jConfig`、`PasswordEncoderUtil` |
| `controller`（18） | `AdminManageController`、`CsvController`、`EntityManageController`、`FeedbackManageController`、`HomePageController`、`LogManageController`、`QuestionManageController`、`RelationManageController`、`TemplateManageController`、`WeChatChattingController`、`WeChatCollectibleController`、`WeChatFeedbackController`、`WeChatInformationController`、`WeChatLoginController`、`WeChatManageController`、`WeChatReplyController`、`WebLoginController`、`XunFeiController` |
| `dao`（14） | `AdminManageMapper`、`EntityManageMapper`、`FeedbackManageMapper`、`LogManageMapper`、`QuestionManageMapper`、`RelationManageMapper`、`TemplateManageMapper`、`WeChatChattingMapper`、`WeChatCollectibleMapper`、`WeChatFeedbackMapper`、`WeChatInformationMapper`、`WeChatLoginMapper`、`WeChatManageMapper`、`WeChatReplyMapper` |
| `entity`（11） | `Chatting`、`Entity`、`EntityRelation`、`FeedbackUsers`、`Log`、`Question`、`QuestionTemplate`、`SearchTime`、`UserCollectible`、`WeChatUsers`、`WebUsers` |
| `security`（10） | `AuthContext`、`AuthPrincipal`、`ImportPathGuard`、`JwtAuthenticationFilter`、`JwtService`、`PasswordPolicy`、`RestAccessDeniedHandler`、`RestAuthenticationEntryPoint`、`Roles`、`SecurityConfig`、`TokenRevocationService`（11） |
| `service`（21） | `AdminManageService`、`CsvService`、`EntityManageService`、`FeedbackManageService`、`HomePageService`、`LogManageService`、`Neo4jService`、`PasswordResetService`、`QuestionManageService`、`RelationManageService`、`TemplateManageService`、`UrlService`、`WeChatChattingService`、`WeChatCollectibleService`、`WeChatFeedbackService`、`WeChatInformationService`、`WeChatLoginService`、`WeChatManageService`、`WeChatReplyService`、`WebLoginService` |
| `tools` | `EntityAndRelation`、`HotQuestion`、`Payload` |

**CONFIRMED**：`entity` 包只有 11 个类，与 11 张业务表**并非一一对应**——`entity_relation` 对应 `EntityRelation`，`web_user` 对应 `WebUsers`，`wechat_users` 对应 `WeChatUsers`；不存在 `Session`、`Message`、`Evidence`、`Document` 等新模型类。**新四模块的 DTO/Entity 全部为拟新增，当前零实现。**

### 1.3 静态资源与数据目录

| 路径 | 状态 |
|---|---|
| `backend/src/main/resources/application.yml` | **CONFIRMED** 仅含数据源、MyBatis、导入目录、注释性安全说明；无模型/向量配置 |
| `backend/src/main/resources/hanlp.properties` | **CONFIRMED** 存在 |
| `backend/hanlp-data/` | **RISK** 只有 `README.md`，**无实际词典**。`WeChatReplyService.getFuzzyWords()` 会打印“未找到模糊词文件”并跳过替换（L119-124）；`HanLP.segment()` 依赖 portable 版内置词典，需运行验证 **NOT_VERIFIED** |
| `backend/import-data/` | 空目录（`/import_data` 的 base-dir） |
| `backend/target/` | **CONFIRMED** 存在（`classes`、`maven-archiver` 等），说明历史构建过；本次未触碰 |
| `web/node_modules/` | **CONFIRMED** 已安装 |
| `web/src/api/index.js` | **CONFIRMED** 实质为空（仅 1 个空行），所有页面直接用 `$axios.post('/api/xxx')` |

---

## 二、Git 工作区状态

### 2.1 分支与提交

| 项 | 值 | 标注 |
|---|---|---|
| 当前分支 | `main` | CONFIRMED |
| HEAD | `a64d1d4 fix(security): 收敛 /import_data 文件路径，修复改密后同秒重登令牌被误吊销` | CONFIRMED |
| 远端 | `origin https://github.com/Qiao01107/SmartQA.git` | CONFIRMED |
| 暂存区 | 无内容（`git diff --cached` 为空） | CONFIRMED |
| 工作区 | 6 个已跟踪文件被修改，2 个未跟踪文件 | CONFIRMED |
| 领先/落后远端 | 本机未 fetch，与 `origin/main` 的差异 **NOT_VERIFIED** | NOT_VERIFIED |

### 2.2 未提交修改（全部保留，未做任何还原）

`git diff --stat`：6 files changed, 45 insertions(+), 18 deletions(-)

| 文件 | 变更性质 | 对后续开发的影响 |
|---|---|---|
| `backend/.../controller/WebLoginController.java` | 移除“身份类型为空”的 400 校验；改为先校验账号密码，再比对 `type` 与库中 `adminType`，不一致返回 401 `ROLE_MISMATCH` | **RISK（接口契约）**：登录失败码由 `INVALID_ARGUMENT` / `INVALID_CREDENTIALS` 增加为三种，前端与测试若断言旧行为会失败 |
| `backend/.../service/WebLoginService.java` | `login(String account, String password, char type)` → `login(String account, String password)` | **CONFIRMED 签名已变**。任何新增代码若按方案 D2 假设旧签名会编译失败；`ApiSecurityIntegrationTest` 亦须同步 |
| `docs/API_PERMISSION_MATRIX.md` | 补 `/web_login` 的角色判定说明 | 属文档，无代码影响 |
| `web/src/components/common/Header.vue` | 退出登录改为“先清本地态、再显式带 token 吊销” | 与问答无关，保留 |
| `web/src/components/page/Login.vue` | 增加 `radio` 的注释说明 | 无逻辑变化 |
| `README.md` | 增加指向 `docs/STARTUP_CHECKLIST.md` 的一行 | 无影响 |

### 2.3 未跟踪文件

| 文件 | 说明 |
|---|---|
| `docs/QIAOTE_MODULE_IMPLEMENTATION_PLAN.md` | 实施方案本体，未提交 |
| `docs/STARTUP_CHECKLIST.md` | 启动清单，未提交 |

**CONFIRMED**：实施方案第 660 行所称“Git 状态仅多出本方案文件”在本次核查时不完整——实际未跟踪文件为 **2 个**（另含 `STARTUP_CHECKLIST.md`）。该文件在方案生成前已存在（方案正文已提及），本次未改动。

### 2.4 本次操作声明

**CONFIRMED**：本阶段对 Git 只执行了 `branch --show-current`、`status --porcelain`、`log --oneline`、`remote -v`、`diff --stat`、`diff`（只读）。未执行 `reset`、`checkout`、`clean`、`stash`、`add`、`commit`、`rm`。工作区状态与核查开始时一致。

---

## 三、后端原有问答调用流程

### 3.1 完整调用链（逐行证据）

**入口**：`POST /apart`，`WeChatReplyController.java:28-35`

```
WeChatReplyController#apart(Map)
  L31  String text = map.get("text").toString();      ← 直接取值，无空值保护
  L32  String answer = weChatReplyService.apart(text);
  L33  weChatReplyService.addSearch(text, answer);
  L34  return answer;                                  ← 返回裸 String，非 JSON
```

**编排**：`WeChatReplyService#apart(String)`，`WeChatReplyService.java:82-111`

| 步 | 调用 | 行号 | 实际行为 |
|---|---|---|---|
| 1 | `getApart(text)` | L84 | `HanLP.segment()` → 逐个 `Term.toString()` 后按 `/` 截断 → `fuzzyWords()` 做同义词替换 |
| 2 | 疑问词判定 | L85-90 | 分词结果含 `是不是` 或 `吗` → `z=1` |
| 3 | `countNum(array, len)` | L91 | **无条件先跑一遍 Neo4j 统计**，结果放在 `list` 中 |
| 4 | `que()`/`queOne()`/`interrogativeQue()` 三重 null 探测 | L92-93 | **同一批 Neo4j 查询先执行一遍用于判空** |
| 5 | 全 null → `queTwo(text)` | L94 | 精确 FAQ 全表扫描比对 |
| 6 | 仍 null → `queThree(array)` | L95 | 加权模板匹配，**被调用两次**（判空一次、取值一次） |
| 7 | 都 null → `"抱歉，暂无解答"` | L96 | 唯一兜底字符串 |
| 8 | `z==1` → `interrogativeQue()` | L102-104 | **第二次执行**该查询，返回“是的 / 不是 / null” |
| 9 | `list.get(1)==1` → `queOne()` | L105-106 | **第二次执行**单跳关系查询 |
| 10 | `list.get(1)>1` → `que()` | L107-108 | **第二次执行**链式关系查询 |
| 11 | 其他 → `return null` | L110 | **返回 null，Controller 未判空** |

**执行顺序结论（回答“图谱、FAQ、模板的执行顺序”）**：

**CONFIRMED**：实际顺序是 **Neo4j 图谱（先统计、再三类关系查询）→ 精确 FAQ（question 表全表）→ 加权模板（question_template 全表 + 二次 question 全表）**。图谱永远先执行，FAQ/模板只是图谱全部未命中后的兜底。**不存在“FAQ 优先”或“模板优先”的分支**。

**三类图谱查询的语义**（`WeChatReplyService.java`）：

| 方法 | 行号 | Cypher | 返回 |
|---|---|---|---|
| `countNum` | L156-187 | 对每个 token：`MATCH (a) WHERE a.name=$name`；再对每个 j>i：`match(n)-[r]->(b) where n.name=$name and type(r)=$as` | `[实体命中数, 有关系的token对数, 关系总条数]` |
| `interrogativeQue` | L189-218 | 同上，但若目标节点名也出现在分词里 → `"是的"`；有命中但目标不在分词里 → `"不是"` | String |
| `queOne` | L220-261 | 同上，1/2/3 条关系分别拼“X的Y是A”、“X的Y是A、B等”；>3 条再调 `countNum` 取总数 | String |
| `que` | L263-302 | 沿 `n.name`→`type(r)` 逐跳推进，拼“X的Y的Z是W” | String |

三种查询**都以 `n.name = 分词` 精确相等匹配，不使用 `bid`、不限定 label**。**CONFIRMED**。

**FAQ**：`queTwo`，L304-312 —— `findQue()` 全表读取，内存中 `question.equals(str) && questionStatus.equals("1")` 精确相等；命中返回 `answer`（**可能为 null**）。

**模板**：`queThree`，L314-345 —— `findQueTemp()` 全表读取，`questionTemplate` 按 `#` 拆项、每项按 `_` 拆成“词_权重”，把分词命中项的权重累加，取 `max` 最高者，`max>=0.6` 时再 `findQue()` 全表扫描按 `id` 找答案。

**热搜写入**：`addSearch`，L51-58 —— 仅当 `answer` 不等于 `"抱歉，暂无解答"` 时 `INSERT INTO search_time(id,question,searchTime,reply) VALUES(null, ...)`。**CONFIRMED：热搜是唯一落库行为，且有“是否兜底文案”的字符串比较判据。**

### 3.2 必须保留的原有接口（契约冻结）

**CONFIRMED**：以下 79 个端点全部存在于源码，且全部已在 `SecurityConfig` 登记（`anyRequest().denyAll()` 兜底，漏登记即 403）。

| 分组 | 端点 | 角色 | 是否必须保留 |
|---|---|---|---|
| 问答 | `POST /apart`、`POST /hotSearch` | WECHAT_USER / 共享 | **必须**（小程序首页、历史页直接依赖） |
| 聊天记录 | `POST /wechat_chatting`、`/add_chatting`、`/clearHistory` | WECHAT_USER | **必须**（历史页、首页双写） |
| 收藏 | `POST /collectible`、`/get_collectible`、`/add_collectible`、`/remove_collectible` | WECHAT_USER | **必须** |
| 反馈 | `POST /wechat_feedback`、`/wechat_feedbackView` | WECHAT_USER | **必须** |
| 小程序账号 | `/wechat_login`、`/wechat_register`、`/wechat_information`、`/wechat_change_password`、`/wechat_logout` | 匿名 / WECHAT_USER | **必须** |
| 语音 | `GET /url` | 共享认证 | **必须**（小程序录音鉴权） |
| 管理端登录 | `/web_login`、`/web_logout`、`/forget_password`、`/reset_password`、`/change_password` | 匿名 / ADMIN | **必须** |
| 知识管理 | 实体 8 个、关系 7 个、问题 10 个、模板 6 个 | ADMIN（`/import_data`、超管账号 6 个为 SUPER_ADMIN） | **必须** |
| 其他管理 | 反馈 6 个、日志 3 个、小程序用户 6 个、管理员 7 个 | ADMIN / SUPER_ADMIN | **必须** |

**CONFIRMED**：旧接口返回**裸类型**（`String` / `boolean` / `List<T>`），**不使用** `code/message/data` 信封。方案 F1 所说“具体公共响应类由张睿鑫确认、旧接口不强制套新 Envelope”与源码一致。

### 3.3 重复查询清单（回答“哪些地方存在重复查询”）

| 编号 | 位置 | 重复内容 | 影响 |
|---|---|---|---|
| D-1 | `apart` L92-93 + L102-108 | `que`/`queOne`/`interrogativeQue` 各被调用 **2 次**（先判空再取值） | 每轮问答至少 3 条 Neo4j 查询白跑一次 |
| D-2 | `countNum` L162-178 | 双重循环内**每次 `session.run` 独立发起**；n 个 token 产生 `n + n(n-1)/2` 次往返 | 8 词问题 ≈ 36 次网络往返；**CONFIRMED 这是最主要的性能瓶颈** |
| D-3 | `queOne` L251 | `z>3` 分支再次调用 `countNum(str,num)` | 统计结果其实在 `apart` L91 已有，完全重复 |
| D-4 | `queThree` L318 + L337 | `findQueTemp()` 与 `findQue()` 各一次全表；`queTwo` L305 已读过 `findQue()` | 同一次问答 `question` 表被读 2-3 次 |
| D-5 | `queThree` L95 与 L98 | `queThree(array)` 被连续调用 2 次（判空 + 返回） | 模板全表扫描与权重计算翻倍 |
| D-6 | `similar()` L355-365 | 每次比较内部调用 `getApart` **3 次**；`hotSearch` 的嵌套循环中反复比较 | 热搜计算随 `search_time` 行数平方增长 |
| D-7 | `getCollectible`（`WeChatCollectibleService.java:24-34`） | 每次发送后 `SELECT * FROM user_collectible` 全表，再内存比对 | 小程序每发一条消息就触达一次全表 |

### 3.4 空指针与异常风险（回答“哪些地方可能出现空指针”）

| 编号 | 位置 | 触发条件 | 后果 |
|---|---|---|---|
| N-1 | `WeChatReplyController.java:31` | 请求体缺 `text` 字段或为 `null` | **NPE → 500**。对比 `WeChatChattingController` 已改用 `Payload.text()` 保护，`/apart` 是**唯一漏网**的旧接口 |
| N-2 | `WeChatReplyService.java:110` → `:55` | `z==0` 且 `list.get(1)==0`（无实体或无关系，也无 FAQ/模板命中以外的路径） | `apart` 返回 `null` → `addSearch` 中 `answer.equals(...)` **NPE → 500** |
| N-3 | `WeChatReplyService.java:102-104` → `:55` | 问题含“吗/是不是”（`z=1`），但 `interrogativeQue` 返回 `null` | `apart` 返回 `null` → 同上 NPE |
| N-4 | `queTwo` L304-312 | `question.answer` 为 NULL 的行被命中（DDL 允许 NULL） | 返回 `null` → `addSearch` NPE |
| N-5 | `addSearch` L55 | 参数 `answer` 为 `null` | `answer.equals(...)` NPE |
| N-6 | `queThree` L325 | `questionTemplate` 拆分后缺权重段，或权重非数字 | `Double.parseDouble` 抛 `NumberFormatException` / `ArrayIndexOutOfBoundsException` → 500 |
| N-7 | `getCollectible` L27-28 | `user_collectible.question` 或 `reply` 为 NULL（DDL 允许） | `i.getQuestion().equals(...)` NPE → 收藏判断 500 |
| N-8 | `Neo4jService.allEntity` L157 | 图中存在无 `bid` 的节点（如 `(:__Counter)`） | `record.get("bid").asInt()` 对 Null 抛异常 → 同步中断 |
| N-9 | `Neo4jService.matchEntity` L64 | 实体节点无 `bid` | 同上，`asInt()` 异常 |
| N-10 | `Neo4jService.allEntity` L158 | 节点无 label | `labels(n).get(0)` 越界 |

**已确认的实际缺陷级别**：N-1 / N-2 / N-3 / N-5 均可在**正常用户输入**下触发，不需恶意构造。**CONFIRMED：这是阶段 2 必须优先写失败用例的位置。**

### 3.5 其他已确认的逻辑缺陷

| 编号 | 位置 | 问题 |
|---|---|---|
| F-1 | `queOne` L220-260 | 计数器 `z` 在 `j` 循环外声明，**跨 j 迭代累加未清零**；第二个关系词若命中会得到错误的“有效 N 条”而进入 `z>3` 分支 |
| F-2 | `queThree` L336-342 | 只按 `max>=0.6` 取答案，**完全不过滤 `questionStatus`**，也不判断 `answer` 是否为空 → 会把“停用问题”或“空答案”当作命中 |
| F-3 | `queThree` L325 | 权重未做范围校验（可 >1 或负数），非法数据直接污染排序 |
| F-4 | `apart` L92 | 图谱层**任一异常**直接冒泡，FAQ/模板兜底永不执行 → 违反方案 FR-REL-03“源故障应继续回退” |
| F-5 | `WeChatReplyMapper.xml:11-16` | `INSERT` 与 `DELETE` 均写在 `<select>` 标签内（`addSearch`、`WeChatChattingMapper` 的 `addChatting`/`clearHistory` 同）。能执行，但语义错误，且 `search_time.id` 显式插入 `null` |
| F-6 | `apart` L91 | `countNum` 结果中的 `entity`（`list.get(0)`）**从未被使用**，纯浪费 |
| F-7 | `hotSearch` L392-395 | `HashSet` 去重依赖 `HotQuestion` 未重写 `equals/hashCode`（未验证），去重逻辑实际可能无效；**NOT_VERIFIED**，需运行验证 |

### 3.6 新的 QaService 接入位置（回答“新的 QaService 应该在哪里接入”）

**CONFIRMED 结论**：`QaService` **不应**接在 `WeChatReplyService` 内部，也不应让 `WeChatReplyService.apart` 变成统一入口。理由：

1. `/apart` 的契约是**裸字符串**，且被小程序首页与历史页硬编码消费；把它改成结构化返回会同时打断两个页面。
2. `WeChatReplyService` 目前**混合了四类职责**：分词、Neo4j 查询、SQL 全表匹配、回退拼接。方案 C1 的分层要求与之冲突。

推荐接入点（与方案 C1/D2 一致，此处给出落到现有源码的具体位置）：

```
新增 QaController (/qa/ask, /qa/llm/ask)
  └→ 新增 QaService.ask()
        ├→ SessionService        （新表 qa_session / qa_message）
        ├→ RetrievalService
        │     ├→ 复用 WeChatReplyMapper.findQue / findQueTemp（需新增带 LIMIT/status 的变体）
        │     ├→ 复用 WeChatReplyService.getApart()（public，可直接作为分词器调用）
        │     └→ 新增 GraphEvidenceService（复用 Neo4jConfig 的 Driver bean）
        ├→ ModelClient（Mock）
        ├→ ReliabilityService
        └→ 落库 qa_message / answer_evidence
```

**唯一需要改 `WeChatReplyService` 的地方**：把 `apart` 中的 null 处理、模板状态过滤、异常隔离修好，让它继续作为**传统单轮兜底**稳定运行；`QaService` 通过**新增的传统检索适配方法**（例如 `retrieveLegacy(question)`）拿到“候选 + 来源”，而不是调用 `apart` 拿字符串——因为 `apart` 丢失了来源信息，无法构造 Evidence。

**必须保持的隔离**：`QaService` 不得反向调用 `/apart` 或 `WeChatReplyService.apart` 作为回退（否则无法取得 `sourceId`，也无法区分 EMPTY/FAILED）；`/apart` 也不得双写 `qa_message`。

### 3.7 可复用 / 需调整（逐项判定）

| 资产 | 判定 | 依据 |
|---|---|---|
| `WeChatReplyMapper.findQue()/findQueTemp()` | **可复用，需加变体** | 现为 `SELECT *` 全表（`WeChatReplyMapper.xml:5-10`）；新检索需 `WHERE questionStatus='1' AND ... LIMIT n`，但**不可删除原方法** |
| `WeChatReplyMapper.addSearch()` | **保留语义，不复用为日志** | 它是“热搜”，不是调用记录（`FR-INT-05` 需新表） |
| `WeChatReplyService.getApart()` | **可复用** | `public`，纯分词，无副作用 |
| `WeChatReplyService.apart()` | **需调整** | N-2/N-3/N-5/F-2/F-4 |
| `WeChatReplyService.que/queOne/interrogativeQue/countNum` | **需重写为参数化有界查询** | 现有实现拼接字符串、无深度/条数限制、以 `name` 精确匹配且无 label 约束 |
| `Neo4jConfig.neo4jDriver()` | **直接复用** | 统一 Driver + `destroyMethod="close"`，`Neo4jService` 与新增 `GraphEvidenceService` 可共用 |
| `Neo4jService`（管理 CRUD） | **首版不动** | 但见 3.8 注入风险；新增读路径不得复用其拼接风格 |
| `AuthContext.requireSelf()` | **直接复用** | `AuthContext.java:63-70`，语义正是方案要求的“请求体声明值仅作一致性校验” |
| `Payload.text/intValue` | **直接复用** | 已消除多处 `map.get().toString()`，`/apart` 应改用它 |
| `Chatting` + `WeChatChattingMapper` | **保留为旧历史，需加 `ORDER BY`** | `WeChatChattingMapper.xml:5-8` 无排序，且 `chatting` 无主键（见第五节），**不能宣称能还原原始顺序** |
| `WeChatCollectibleService` / `WeChatFeedbackService` | **需扩宽字段** | 长答案 >255 字符无法存入 `user_collectible.reply`，见第四节 |
| `QuestionManageService.addQuestion/changeAnswer` | **复用** | `questionStatus` 由有无答案派生（L26-35、L78-87），**CONFIRMED 与方案 S08 描述一致**，不是独立审核流 |
| `GraphView.vue` / `graphData.js` | **可复用** | `GraphView.vue:73 renderGraph()`、`graphData.js:7 loadGraph()`、`:16 buildGraph()` 均存在；但数据源是管理端实体/关系 API，**不等于问答证据** |

### 3.8 图谱服务的安全风险

**RISK（CONFIRMED 代码事实）**：`Neo4jService` 中除 `nextBid()` 外，**全部 Cypher 均为字符串拼接**，涉及用户可控的 `label`、`name`：

- L53 `CREATE (n:\`" + label + "\` {name:'" + name + "', bid:" + bid + "})`
- L62 `... WHERE n.name='" + name + "'`
- L101-102 / L109 / L118 / L130 / L138 / L146-147 同类拼接

方案称“部分 Cypher 拼接”，实际是“**除一处外全部拼接**”。目前这些方法只经管理员端点调用（`ADMIN_ENDPOINTS`），但 `name` 含单引号即可闭合字符串。**新增的 `GraphEvidenceService` 必须全部参数化，且不得复用这些方法。**

**RISK**：`bid` 分配靠 `(:__Counter {name:'entity'})` 的 `MERGE ... SET c.value = c.value + 1`（L40-45）。该节点**没有 `bid` 属性**，因此 `allEntity()`（L154）的全量 `MATCH (n)` 会把计数器节点读进来并在 L157 抛异常。**CONFIRMED 代码事实**，是否能实际触发取决于图中是否已存在计数器节点（`nextBid` 一旦被调用就会创建）→ 运行时 **NOT_VERIFIED**。

---

## 四、前端和小程序接口情况

### 4.1 Web 前端

| 项 | 事实 | 标注 |
|---|---|---|
| 框架 | Vue 3.5.44 + Vite 7.3.7 + Element Plus 2.14.7 + vue-router 4.6.4 + vuex 4.1.0 | CONFIRMED |
| 请求封装 | `web/src/utils/http.js`：`axios.create({ timeout: 15000 })`，**不设 `baseURL`** | CONFIRMED |
| 注入方式 | `main.js` 中 `app.config.globalProperties.$axios = http`，全站以 `this.$axios` 调用 | CONFIRMED |
| 令牌注入 | 请求拦截器统一加 `Authorization: Bearer ${store.state.token}` | CONFIRMED |
| 401 处理 | 清登录态 + 提示 + 跳 `/login`（登录接口自身 401 除外） | CONFIRMED |
| 403 处理 | 仅提示，不清登录态 | CONFIRMED |
| 路径规则 | 所有页面写 `/api/xxx`；`vite.config.js:27-34` 把 `/api` 前缀 **rewrite 掉**后转发到 `127.0.0.1:8081` | CONFIRMED |
| 路由 | 13 条业务路由 + `/login`、`/forgetPassword`、`404` 兜底 | CONFIRMED |
| 路由守卫 | 仅做“未登录跳登录 + `meta.roles` 不匹配跳 403”，**明示为体验层，不构成安全边界** | CONFIRMED |
| `web/src/api/index.js` | 空文件 | CONFIRMED |

**关键结论（CONFIRMED）**：方案 F1 所称“`/api` 代理冲突”真实存在。Spring 后端所有端点**不带** `/api` 前缀；`/api` 只存在于浏览器地址与 Vite 代理层。因此新端点必须二选一：

- 后端注册 `/qa/ask`，前端写 `/api/qa/ask`（推荐，与 79 个现有端点一致）；
- 或后端额外映射 `/api/qa/ask` 并在生产反代时**不再剥离**前缀——这会让新旧路径规则分裂，**不建议**。

**RISK**：`vitest` 无、`eslint` 无、无任何前端测试；`npm run build` 会写 `web/dist`（本次按限制未执行）。

### 4.2 小程序

| 项 | 事实 | 标注 |
|---|---|---|
| 请求封装 | `utils/request.js`：包装 `wx.request`，自动加 `Bearer`，401 → 清存储 + `reLaunch('/pages/login/login')`，403 → `showModal` | CONFIRMED |
| **HTTP 状态判断缺陷** | `request.js:62-86`：除 401/403 外，**任何 statusCode 都会走 `success` 回调**；500 时 `res.data` 是错误对象，页面会把它当 `answer` 显示 | **RISK** |
| baseUrl | `utils/config.js`：devtools `http://127.0.0.1:8081`、真机 `http://192.168.1.100:8081`、release `''`（空） | CONFIRMED |
| 前缀规则 | **直连 8081，不剥离 `/api`**，即小程序写 `baseUrl + '/apart'` | CONFIRMED |
| 页面 | 11 个（`load`/`login`/`enroll`/`home`/`logs`/`user`/`history`/`simplequestion`/`collection`/`changepw`/`feedback`） | CONFIRMED |
| tabBar | 仅 `home`（对话）与 `user`（个人中心） | CONFIRMED |

### 4.3 首页问答发送逻辑（`pages/home/home.js`）

**文本路径** `sendClick()` L121-228：

1. `POST /apart` `{text: that.data.question}`（L125）
2. 成功 → `setData({answer: res.data})`（L135-137）——**把裸字符串直接当答案**
3. 嵌套 `POST /get_collectible` `{phone, question, reply}`（L140-145）判断是否已收藏
4. 在回调里 `msgList.push(customer, server)` 两条完整体（L164-175）
5. **并发地**另发 `POST /add_chatting` `{phone, speaker:'customer', content: that.data.question}`（L200-207）——**只存问题，不存回答**

**语音路径** `send()` L1007-1103：

1. `POST /apart` `{text: that.data.voiceResult}`（L1010-1012）
2. 收藏判断同上
3. `POST /add_chatting` 的 `content` 写的是 **`that.data.question`**（L1080），**不是 `voiceResult`** → **CONFIRMED 方案 S12 的判断完全正确**

**收藏** `doCollect()` L580-678：先 `get_collectible`，再按 `msgList[nownum].Collected` 决定 `add_collectible` / `remove_collectible`；**依赖 `msgList` 数组下标与 DOM 的 `data-nownumber` 一致**，任何消息插入都会错位 → RISK。

### 4.4 本次新发现的首页缺陷（方案未记录）

| 编号 | 位置 | 问题 | 标注 |
|---|---|---|---|
| H-1 | `home.js:82-87` 与 `home.js:939-943` | **`onLoad` 定义了两次**，后者覆盖前者。因此 `initData(this)`（L83）**永不执行**，`cusHeadIcon`（L85）也不被赋值 | **CONFIRMED** |
| H-2 | `home.js:869-895` | `onShow` 直接读 `res.data[0..3].question/.reply`，**不判断数组长度**。本机 `search_time` 仅 10 行且经 `isLatestWeek` 过滤后可能不足 4 条 → `res.data[3]` 为 `undefined` → `TypeError` 中断 `onShow` | **CONFIRMED（静态可证）** |
| H-3 | `home.js:1080` | 语音提问存历史时用的是 `question` 而非 `voiceResult` | **CONFIRMED** |
| H-4 | `home.js:21` + `app.js:globalData.msgListd` | `msgList` 是模块级变量，`onHide` 时被重置为全局数组，但 `initData` 从不执行 → 首次进入时 `msgList` 引用`[]`，行为依赖 `onShow` 时序 | RISK |

### 4.5 历史记录页（`pages/history/history.js`）

| 行为 | 事实 | 标注 |
|---|---|---|
| 列表加载 | `onLoad` → `POST /wechat_chatting {phone}`，直接把返回数组塞给 `question` | CONFIRMED |
| 展示内容 | 只有 `content`（问题），**没有回答**——因为 `/add_chatting` 只写 customer 一条 | CONFIRMED |
| 点开一条 | `objectTap()` L38-60 **重新调用 `/apart` 拿答案**，然后 `navigateTo('/pages/simplequestion?question=...&&answer=...')` | **CONFIRMED，且是 FR-CTX-04 的直接冲突点** |
| 翻页/排序 | 无分页、无排序（后端 SQL 也无 `ORDER BY`） | CONFIRMED |
| 清空 | `clean()` → `POST /clearHistory`，**物理删除该用户全部 chatting 行** | CONFIRMED |

**RISK（新发现）**：`objectTap` 把 `answer` 直接拼进 URL 且**未 `encodeURIComponent`**。当前答案最长 34 字符尚可，但一旦答案超过约 1000 字符或含 `&`、`#`、`?`，query 会被截断或参数错位。RAG 长答案必然触发。

### 4.6 收藏与反馈

| 页面 | 调用 | 数据格式 |
|---|---|---|
| `collection.js` | `POST /collectible {phone}` | `List<UserCollectible>`：`{phone, question, reply, collectDate}` |
| `feedback.js` | `POST /wechat_feedbackView {phone}` | `List<FeedbackUsers>`：`{phone, opinion, status, question, feedbackTime, evaluation}` |
| `home.js` | `/get_collectible`、`/add_collectible`、`/remove_collectible` | 均以 `(phone, question, reply)` **文本三元组**为键 |

**CONFIRMED 契约脆弱点**：

- 收藏的唯一键是**字符串完全相等**。`WeChatCollectibleService.getCollectible` 每次 `SELECT * FROM user_collectible` 全表后内存比对（L25-32）。
- `user_collectible.reply` 为 `varchar(255)`，`question` 为 `varchar(60)`（见第五节实测）。**长答案会插入失败（严格模式 1406）或截断**，导致"收藏成功但下次判断为未收藏"的假成功。
- `feedback_users.question` 仅 `varchar(30)` —— 当前问题最长 8 字符；一旦启用 500 字问题，反馈直接失败。

### 4.7 现有问答接口数据格式（冻结快照）

```http
POST /apart          Content-Type: application/json
Authorization: Bearer <JWT with role WECHAT_USER>
{"text": "计算机由什么组成"}

200 OK  Content-Type: text/plain
计算机由硬件系统和软件系统组成
```

**CONFIRMED**：返回值是**裸字符串**，没有 `answer`/`evidence`/`status`/`sessionId` 任何字段。这是新统一接口必须**并存**而非替代的原因。

```http
POST /wechat_chatting
{"phone": "<可选，仅一致性校验>"}

200 OK
[{"phone":"...","speaker":"customer","content":"...","speakDate":"2026-10-27 11:33:23"}]
```

### 4.8 新接口接入后：保留 vs 替代

| 调用点 | 结论 | 理由 |
|---|---|---|
| `home.js sendClick` → `/apart` | **需由 `/qa/ask` 替代** | 否则拿不到 evidence/status/sessionId，FR-KG-03、FR-REL-04 无法实现 |
| `home.js send`（语音）→ `/apart` | **需由 `/qa/ask` 替代**（同一入口，带 `isVoice`） | 方案 FR-INT-01 要求文本/语音同入口 |
| `home.js` → `/add_chatting` | **新流程必须停用** | 服务端在 `/qa/ask` 内写 `qa_message`；继续双写会产生重复历史 |
| `history.js` → `/wechat_chatting` | **保留（旧历史）**，但同时需新增新历史读取并合并 | 旧表不能丢弃；方案 D1 已如此要求 |
| `history.js objectTap` → `/apart` | **必须改为读历史快照** | 现在“点开历史=重新生成答案”，直接违反 FR-CTX-04 与 R:CTX-05 |
| `collection` / `feedback` 四接口 | **保留** | FR-INT-03 明确要求兼容；只需扩宽字段，不改语义 |
| `/hotSearch` | **保留** | 首页 `onShow` 依赖；且它是独立产品功能，不是问答链路 |
| `/url`（讯飞） | **保留不动** | 语音识别前置，与问答编排无关 |

**结论**：`/apart` 本身**保留**（旧版本小程序、历史页回退、外部调用），但**不再是** Web/小程序新版本的主通道。方案 F2 中“`/apart` 保持传统单轮、不得自动双写”与源码现状一致。

---

## 五、数据库现有表结构

### 5.0 核查方式与数据规模警示

**CONFIRMED**：本机 `127.0.0.1:3306` 的 `smartques` 库真实存在，**11 张表与 `database/数据库.sql` 完全一致**（逐字段比对 `SHOW CREATE TABLE` 与脚本，无差异）。

**重要警示（RISK）**：本机库是**开发夹具库，不是生产数据副本**。

| 表 | 本机行数 | AUTO_INCREMENT | 推断 |
|---|---|---|---|
| `question` | **3** | 46 | 曾存在约 45 条，现已清空重建 |
| `entity` | **4** | 7 | 曾累积到 11008（脚本记录），现仅 4 条测试实体 |
| `entity_relation` | **2** | — | 仅 2 条测试关系 |
| `question_template` | **3** | — | 仅 3 条 |
| `chatting` | **0** | — | 空 |
| `user_collectible` | 2 | — | 测试数据 |
| `feedback_users` | 1 | — | 测试数据 |
| `search_time` | 10 | — | 2026-10-26 ~ 2026-10-27 |
| `wechat_users` | 3 | — | 测试账号 |
| `web_user` | 2 | — | 1 超管 + 1 普通管理员（推断） |
| `log` | 94 | — | 登录/操作日志 |

**CONFIRMED 结论**：**不能用本机库推断真实数据规模、数据分布或性能基线。** 所有“性能目标”“召回率”类验收必须在真实规模副本上做（方案 §4.1 已要求，此处确认该要求的必要性）。

样本数据（`entity`）：`Person/张三`、`Title/教授`、`Department/计算机学院`、`Person/无鉴权测试实体`；关系：`张三 -[职称/职称]-> 教授`、`张三 -[所属/所属]-> 计算机学院`。**这是人工夹具，不是真实知识图谱。**

### 5.1 全库 11 张表结构

数据库级参数（**CONFIRMED**）：`version=8.0.46`，`sql_mode=ONLY_FULL_GROUP_BY,STRICT_TRANS_TABLES,NO_ZERO_IN_DATE,NO_ZERO_DATE,ERROR_FOR_DIVISION_BY_ZERO,NO_ENGINE_SUBSTITUTION`，`character_set_server=utf8mb4`，`collation_server=utf8mb4_0900_ai_ci`，`innodb_default_row_format=dynamic`。

> **严格模式已开启**是本报告最重要的环境结论之一：任何超长字符串写入会**报错 1406 而失败**，不会静默截断。

---

#### 表 1 `chatting`（小程序聊天记录）

| 字段 | 类型 | NULL | 说明 |
|---|---|---|---|
| `phone` | varchar(13) utf8mb4_0900_ai_ci | NO | 小程序用户手机号 |
| `speaker` | varchar(10) | NO | 实际取值 `customer` / `server` |
| `content` | varchar(255) | NO | 消息正文 |
| `speakDate` | datetime | NO | 秒级时间戳 |

- **主键：无** — **CONFIRMED**（`SHOW CREATE TABLE` 无 `PRIMARY KEY`）
- 索引：`KEY FK_CHATTING_REFERENCE_WECHAT_U (phone)`
- 外键：`phone → wechat_users.phone`（RESTRICT/RESTRICT）
- 用途：小程序历史消息
- **RISK 三重**：① 无主键 → 同秒同内容记录无法区分，**不可能还原稳定顺序**（方案 D1 的判断已确认）；② `content` 上限 255，**长答案无法入库**；③ 只由客户端 `add_chatting` 写入，**可伪造 `speaker='server'`**

---

#### 表 2 `entity`（图谱实体，MySQL 侧影子表）

| 字段 | 类型 | NULL | 说明 |
|---|---|---|---|
| `id` | int AUTO_INCREMENT | NO | 与 Neo4j 节点 `bid` 对齐 |
| `label` | varchar(20) | NO | 实体类别 |
| `name` | varchar(255) | NO | 实体名 |

- **主键：`id`**
- 索引：仅主键
- 外键：被 `entity_relation` 双向引用
- **CONFIRMED 异常**：表级字符集为 **`utf32` / `utf32_general_ci`**，而同库其余 10 张表为 `utf8mb4_0900_ai_ci`。列级已显式指定 `utf8mb4`，故数据本身正常，但**表默认字符集不一致**是历史遗留
- **RISK**：`id` 由应用从 Neo4j `bid` 反推（`Neo4jService.addEntity` → `entityManageMapper.addEntity(bid, ...)`），**MySQL 自增与 Neo4j 计数器是两套独立序列**，现已出现 `AUTO_INCREMENT=7` 而 `max(id)=4` 的偏移。跨库一致性完全依赖应用层顺序写入，无事务保障

---

#### 表 3 `entity_relation`（图谱关系，MySQL 侧影子表）

| 字段 | 类型 | NULL | 说明 |
|---|---|---|---|
| `startEntity` | int | NO | 起点 `entity.id` |
| `endEntity` | int | NO | 终点 `entity.id` |
| `label` | varchar(30) | YES | 关系类别（与 Neo4j 的 `type(r)` 对应） |
| `relation` | varchar(30) | NO | 关系名（与 Neo4j 的 `r.name` 对应） |

- **主键：无**（两列 FK，无复合主键）
- 索引：`startEntity`、`endEntity` 各一
- 外键：两列分别 → `entity.id`（RESTRICT）
- **CONFIRMED**：`label` 与 `relation` 是**两个独立字段**，与 Neo4j 中“关系 type”和“关系属性 name”一一对应。样本数据中两者取值恰好相同（`职称/职称`、`所属/所属`），**但结构上是两个概念**
- **RISK**：无唯一约束 → 同一对实体可重复插入同一关系（`RelationManageService.addRelation` 先 `matchRelation` 再 `addRelation`，非原子，并发下可重复）

---

#### 表 4 `feedback_users`（意见反馈）

| 字段 | 类型 | NULL | 说明 |
|---|---|---|---|
| `phone` | varchar(13) | NO | 用户 |
| `opinion` | varchar(40) | **NO** | 反馈内容（**仅 40 字符**） |
| `status` | varchar(1) | NO | `0` 未处理 / `1` 已处理 |
| `question` | varchar(30) | **NO** | 被反馈的问题（**仅 30 字符**） |
| `feedbackTime` | datetime | NO | 提交时间 |
| `evaluation` | varchar(200) | YES | 管理员回复 |

- **主键：无**
- 索引：`phone`
- 外键：`phone → wechat_users.phone`
- **CONFIRMED 与方案一致**：`question` 只有 `varchar(30)`，`opinion` 只有 `varchar(40)`。方案 E1 只提议扩 `question → 500`，**但 `opinion` 40 字符同样是硬约束**，一旦要求用户写完整反馈就会 1406 失败。**这是方案未覆盖的点**
- 唯一性：`WeChatFeedbackService.feedback` 以 `(phone, question)` 内存判重，**无数据库唯一约束**

---

#### 表 5 `log`（后台操作日志）

| 字段 | 类型 | NULL |
|---|---|---|
| `account` | varchar(20) | NO |
| `name` | varchar(20) | NO |
| `operation` | varchar(20) | YES |
| `operationTime` | datetime | YES |
| `usedInterface` | varchar(35) | YES |
| `operationStatus` | varchar(5) | YES |

- **主键：无**
- 索引：`account`
- 外键：`account → web_user.account`
- 用途：管理端操作审计。**CONFIRMED 与问答调用日志无关**，不能替代 `model_call_event` / `qa_request_event`

---

#### 表 6 `question`（标准问题库 / FAQ）

| 字段 | 类型 | NULL | 说明 |
|---|---|---|---|
| `id` | int AUTO_INCREMENT | NO | 主键 |
| `question` | varchar(60) | NO | 标准问法（**60 字符上限**） |
| `answer` | varchar(60) | YES | 标准答案（**60 字符上限**） |
| `questionStatus` | varchar(1) | NO | `1` 有效 / `0` 无答案或停用 |

- **主键：`id`**
- 索引：仅主键（**`question` 无索引**）
- 外键：被 `question_template.id` 引用
- **CONFIRMED 实测**：3 行全部 `questionStatus='1'`，`answer` 非空，最长问题 8 字符、最长答案 34 字符
- **RISK（关键）**：`answer` 上限 **60 字符**。当前 RAG 生成的答案动辄数百字，**绝不能存回 `question.answer`**；`questionStatus` 由"答案是否为空"派生（`QuestionManageService:26-35`），若把模型答案写入此表会同时污染 FAQ 与状态机。方案 E1 说"首版不改语义"是正确的，本报告补充：**也不应扩容此表来存生成答案**

---

#### 表 7 `question_template`（问题模板 / 加权问法）

| 字段 | 类型 | NULL | 说明 |
|---|---|---|---|
| `id` | int | **YES** | **不是主键**，是指向 `question.id` 的外键 |
| `questionTemplate` | varchar(100) | YES | 形如 `计算机_0.4#组成_0.3#什么_0.1` |
| `preciseQuestion` | varchar(60) | YES | 对应标准问法（`question.question` 的冗余副本） |

- **主键：无**
- 索引：`id`
- 外键：`id → question.id`（RESTRICT/RESTRICT）
- **CONFIRMED 与方案的差异点**：`QuestionTemplate` 实体的 `getId()` 返回的**是 question 的外键**，不是模板自身主键。同一 `question` 可挂**多条**模板（无唯一约束）
- **CONFIRMED 实测格式**：`计算机_0.4#组成_0.3#什么_0.1`。权重为 `double`，`#` 分隔项、`_` 分隔词与权重
- 用途：`queThree` 的加权匹配数据源

**`question` 与 `question_template` 的实际关联（明确回答）**：

> **CONFIRMED**：`question_template.id` 是**指向 `question.id` 的外键**，不是独立模板主键。表上**没有主键、没有唯一约束**，一个 `question` 可对应多条模板。`preciseQuestion` 是 `question.question` 的**冗余文本副本**，两者无数据库一致性约束——`QuestionManageService.changeQuestion` 只校验"是否存在模板引用"（L64-70 按文本比对），`insistChangeQuestion` 则同时更新两处（L72-76）。这导致：**改问题名必须走 `insist` 分支，否则会被"外键约束"误报拦住**（实际是文本冗余导致的业务校验，不是真外键错误）。

方案 C2 所说"模板 id 实为 question 外键，不是独立模板主键"——**完全确认**。方案据此设计的"首版 sourceId 用 `questionId + 模板内容指纹`"是必要且正确的规避。

---

#### 表 8 `search_time`（热搜记录）

| 字段 | 类型 | NULL | 说明 |
|---|---|---|---|
| `id` | int | YES | **无主键**，插入时显式 `null` |
| `question` | varchar(100) | NO | 用户原始问题 |
| `reply` | varchar(255) | NO | 当时返回的答案 |
| `searchTime` | datetime | NO | 时间 |

- **主键：无**
- 索引：`FK_SEARCH_T_REFERENCE_QUESTION(question)`、`问题的id(id)`
- 外键：**无**（索引名带 `FK_` 但**没有外键约束**）
- **CONFIRMED 实测**：10 行，`2026-10-26 22:07:33` ~ `2026-10-27 11:33:23`
- **CONFIRMED 命名误导**：索引 `FK_SEARCH_T_REFERENCE_QUESTION` 与 `问题的id` 都只是普通 BTREE 索引，**SQL 中不存在任何 `CONSTRAINT`**。方案 E1 把它当作可扩容对象是对的
- **RISK**：`addSearch` 显式插入 `id=null`，在严格模式下若列定义为 `NOT NULL` 会失败——当前列允许 NULL，故可用；但**该列无自增、无唯一性**，不能用作任何关联键
- 索引长度校验：`varchar(100)` × utf8mb4 = 400 字节 < InnoDB 3072 字节上限，**CONFIRMED 安全**；若按方案扩到 500 字符则为 2000 字节，**仍在限内**

---

#### 表 9 `user_collectible`（用户收藏）

| 字段 | 类型 | NULL | 说明 |
|---|---|---|---|
| `phone` | varchar(13) | YES | 用户 |
| `question` | varchar(60) | YES | 收藏的问题（**60 字符**） |
| `reply` | varchar(255) | YES | 收藏的答案（**255 字符**） |
| `collectDate` | datetime | YES | 收藏时间 |

- **主键：无**
- 索引：`phone`
- 外键：`phone → wechat_users.phone`
- **CONFIRMED 与方案一致**：`question` = 60、`reply` = 255。方案 E1 提议 `500 / TEXT` 是必要修改
- **RISK（本报告补充）**：`phone`/`question`/`reply` **全部允许 NULL**，而 `WeChatCollectibleService.getCollectible` 直接 `i.getQuestion().equals(...)`（L28）→ 存在 NULL 行时 **NPE**
- 唯一性：无约束，同一用户可重复收藏同一条

---

#### 表 10 `web_user`（后台管理员）

| 字段 | 类型 | NULL |
|---|---|---|
| `name` | varchar(20) | NO |
| `account` | varchar(20) | NO |
| `phone` | varchar(13) | NO |
| `head` | varchar(100) | YES |
| `email` | varchar(20) | YES |
| `registerTime` | datetime | NO |
| `adminType` | char(1) | NO |
| `password` | varchar(100) | NO |

- **主键：`account`**
- 外键：被 `log.account` 引用
- `adminType`：`1` 超管 / `0` 普通管理员（由 `Roles.fromAdminType` 映射，**CONFIRMED** 见 `WebLoginController:83`）
- **CONFIRMED**：`account` 上限 20 字符 → 方案 E2 中 `model_call_event.operator_account varchar(20)` 与 `rag_document.uploaded_by varchar(20)` 的长度**选对了**

---

#### 表 11 `wechat_users`（小程序用户）

| 字段 | 类型 | NULL | 说明 |
|---|---|---|---|
| `weChatName` | varchar(20) | NO | 昵称 |
| **`phone`** | **varchar(13) utf8mb4_0900_ai_ci** | **NO** | **主键**，即业务用户标识 |
| `userStatus` | varchar(1) | NO | `1` 正常 / `0` 禁用 |
| `registerTime` | datetime | NO | 注册时间 |
| `profilePicture` | varchar(255) | YES | 头像 |
| `password` | varchar(100) | NO | BCrypt 哈希 |
| `cause` | varchar(60) | YES | 禁用原因 |

- **主键：`phone`**（**CONFIRMED**，非代理主键，无自增 id）
- **CONFIRMED 实测**：`phone` 类型 `varchar(13)`、字符集 `utf8mb4`、排序规则 `utf8mb4_0900_ai_ci`、`NOT NULL`。3 行数据
- **CONFIRMED**：系统**不存在数值 userId**。方案 E2 中 `qa_session.user_id VARCHAR(13)`、`qa_message.user_id VARCHAR(13)`、`qa_request_event.user_id VARCHAR(13)` 的长度与字符集**与本表精确匹配**，可直接建外键

### 5.2 表关系总图

```
wechat_users(phone,PK) ─┬─< chatting(phone)                  [FK RESTRICT]
                        ├─< feedback_users(phone)            [FK RESTRICT]
                        └─< user_collectible(phone)          [FK RESTRICT]

web_user(account,PK) ────< log(account)                      [FK RESTRICT]

question(id,PK) ─────────< question_template(id)             [FK RESTRICT, 一对多]

entity(id,PK) ───────────< entity_relation(startEntity)      [FK RESTRICT]
             └───────────< entity_relation(endEntity)        [FK RESTRICT]

search_time ── 独立，无任何外键（索引名带 FK_ 但无约束）
```

**CONFIRMED**：当前 11 张表之间**只有上述 6 条真实外键**。`entity`/`entity_relation` 与 `question`/`search_time` 之间**没有任何数据库关联**；图谱与 FAQ 在存储层完全解耦，只在 `WeChatReplyService` 的 Java 代码中按“先图谱后 FAQ”的顺序拼在一起。

### 5.3 方案新表设计的可行性校验（基于实测类型）

| 方案字段 | 目标 | 校验结果 |
|---|---|---|
| `qa_session.user_id VARCHAR(13)` FK → `wechat_users.phone` | 方案 E2 | **CONFIRMED 可行**：长度、字符集、排序规则完全一致 |
| `model_call_event.operator_account VARCHAR(20)` FK → `web_user.account` | 方案 E2 | **CONFIRMED 可行** |
| `model_call_event.user_id VARCHAR(13)` FK → `wechat_users` | 方案 E2 | **CONFIRMED 可行** |
| `qa_message.content MEDIUMTEXT` | 方案 E2 | **CONFIRMED 必要**：`chatting.content` 仅 255，无法承载 RAG 答案 |
| `answer_evidence.snapshot JSON` | 方案 E2 | **CONFIRMED 可行**：MySQL 8.0.46 原生支持 JSON |
| 给 `entity` 建外键 | 方案未提 | **CONFIRMED 应避免**：`entity` 表级为 `utf32`，跨字符集外键会失败 |
| `search_time.question → VARCHAR(500)` | 方案 E1 | **CONFIRMED 可行**：2000 字节 < 3072 索引上限 |
| `user_collectible.reply → TEXT` | 方案 E1 | **CONFIRMED 可行**，但 `getCollectible` 的 `equals` 语义需同步评估 |

### 5.4 Neo4j 数据结构和使用情况

**BLOCKED**：Neo4j **当前未运行**——`127.0.0.1:7687`（Bolt）与 `7474`（HTTP）均未监听；Docker daemon 未启动（`npipe:////./pipe/dockerDesktopLinuxEngine` 不存在）；`C:\Program Files` 下无 Neo4j 安装。因此以下三项**无法核实**：

1. 存量节点的 `bid` 覆盖率（是否有节点缺 `bid`）
2. `bid` 是否重复、`(:__Counter {name:'entity'})` 的 `value` 与 `max(bid)` 是否一致
3. 实际节点数、关系数、label 分布

**CONFIRMED（静态代码层面的事实）**：

| 项 | 事实 | 位置 |
|---|---|---|
| 节点属性 | 仅 `name` 与 `bid` 两个业务属性（外加 label） | `Neo4jService.java:53` |
| `bid` 生成 | `MERGE (c:__Counter {name:'entity'})` 上 `ON CREATE SET 1 / ON MATCH SET +1` | L40-45 |
| `bid` 使用范围 | **仅 `Neo4jService` 内部使用**；全仓 `grep bid` 命中 22 处，全部在该文件 | CONFIRMED |
| 关系属性 | `type(r)` = 关系类别；`r.name` = 关系名。**是两个不同属性** | L110 |
| 关系无业务主键 | 无 `rid` 类属性，删除/修改靠 `(startBid, endBid, label, name)` 四元组定位 | L118-141 |
| 查询方式 | **全部按 `name` 字符串精确匹配**，不涉及 `bid`；`WeChatReplyService` 的四类查询均如此 | L162-294 |
| 标签约束 | 查询时**不限定 label**，`MATCH (a) WHERE a.name=$name` 可跨类别命中同名节点 | L163 |

**CONFIRMED 关键结论（回答“Neo4j 节点 bid 的使用情况 / 关系属性和查询方式”）**：

> `bid` 目前**只服务于管理端 CRUD 与 MySQL 影子表同步**，**问答链路完全不使用 `bid`**。问答只用 `name` + `type(r)`。因此：
> - 方案 C2 所说"图谱节点优先使用 `bid`"是**新增能力**，不是沿用现有做法；
> - 若存量节点缺 `bid`，**当前问答仍能工作**（因为不读 `bid`），但**新的 `GraphEvidenceService` 会立刻失效**——这是方案 I3“存量 bid 未知”风险的准确落点；
> - `allEntity()` 一旦执行就会因 `__Counter` 节点缺 `bid` 而抛异常（见 3.8），**不能作为补齐 `bid` 的手段**，方案“不允许全量同步替代迁移”的判断正确。

**Neo4j 版本 NOT_VERIFIED**：`docker-compose.yml` 声明 `neo4j:5.26.0`，`pom.xml` 注释写“兼容 5.26 LTS”，驱动 `5.28.15`。三者逻辑一致，但**运行实例版本未确认**。

---

## 六、开发环境及依赖情况

### 6.1 工具链实测

| 组件 | 实测值 | 标注 |
|---|---|---|
| Java | `21.0.11` LTS（Oracle JDK，`D:\CodeTools\Java\jdk-21.0.11`） | CONFIRMED |
| `javac` | `21.0.11` | CONFIRMED |
| Maven（系统） | `3.9.16`（`D:\CodeTools\Apache\apache-maven-3.9.16`） | CONFIRMED |
| Maven Wrapper | `3.8.3`（`backend/.mvn/wrapper/maven-wrapper.properties`） | **RISK** |
| Node.js | `v22.22.2` | CONFIRMED |
| npm | `10.9.7` | CONFIRMED |
| Git | `2.55.0.windows.3` | CONFIRMED |
| MySQL | `8.0.46`，严格模式开启 | CONFIRMED |
| Neo4j | 未运行 | **BLOCKED** |

**RISK（工具链不一致）**：`mvn -v` 是 3.9.16，而 `./mvnw` 会下载并使用 **3.8.3**。两者对 `Spring Boot 3.5.16` 均可用，但“我本地能编译”与“CI 用 wrapper 能编译”可能产生差异。方案 I2-7 已提示“Maven wrapper 与团队文档版本可能不同”，**本报告确认该差异真实存在（3.8.3 vs 3.9.16）**。

### 6.2 后端依赖清单（`backend/pom.xml`）

| 依赖 | 版本 | 来源 | 用途 |
|---|---|---|---|
| `spring-boot-starter-parent` | **3.5.16** | 显式 | 父 POM，统一 BOM |
| `spring-boot-starter-web` | BOM | — | MVC |
| `spring-boot-starter-jdbc` | BOM | — | 数据源 |
| `spring-boot-starter-security` | BOM | — | 鉴权 |
| `spring-security-crypto` | BOM | 显式 | BCrypt |
| `mybatis-spring-boot-starter` | **3.0.5** | 显式 | ORM |
| `mysql-connector-j` | BOM | runtime | MySQL 驱动 |
| `neo4j-java-driver` | **5.28.15** | 显式 | 原生 Bolt |
| `hanlp` | **portable-1.7.2** | 显式 | 中文分词 |
| `jjwt-api/impl/jackson` | **0.12.6** | 显式 | JWT |
| `okhttp` | 4.9.1 | 显式 | HTTP |
| `httpclient` / `httpcore` | 4.5.11 / 4.4.13 | 显式 | HTTP（讯飞） |
| `zhenzisms` | 2.0.2 | 显式 | 短信 |
| `spring-boot-devtools` | BOM | runtime | 热重载 |
| `spring-boot-starter-test` | BOM | test | 测试 |

**CONFIRMED 依赖缺口**（回答“是否存在大模型、向量检索、PDF/DOCX 解析相关依赖”）：

| 能力 | 现状 | 结论 |
|---|---|---|
| 大模型 SDK（OpenAI/通义/文心/Spring AI/LangChain4j） | **无** | CONFIRMED 不存在 |
| 向量检索（Milvus/Qdrant/pgvector/Redis Stack/Elasticsearch） | **无** | CONFIRMED 不存在 |
| Embedding 模型 | **无** | CONFIRMED 不存在 |
| PDF 解析（PDFBox / iText / Tika） | **无** | CONFIRMED 不存在 |
| DOCX 解析（Apache POI / docx4j） | **无** | CONFIRMED 不存在 |
| 通用文档解析（Apache Tika） | **无** | CONFIRMED 不存在 |
| 连接池（HikariCP） | 有（`starter-jdbc` 传递） | CONFIRMED |

**结论**：方案 S15 “没有模型或向量框架、PDF/DOCX 解析依赖”**完全确认**。因此：

- M1 的 `ModelClient` + `MockModelClient` 必须**零新增依赖**（用 JDK `HttpClient` 或已有 OkHttp 即可）；
- 文档解析若要支持 PDF/DOCX，**必须新增依赖并走评审门禁**（方案 C4 的判断正确）；
- 词法召回可用现有 HanLP + MySQL 实现，**不需要任何新依赖**（方案 C4 的 `MySqlLexicalChunkIndex` 方案在本环境下是唯一零依赖路径）。

### 6.3 前端依赖实测

| 包 | `package.json` 声明 | `node_modules` 实际 | 标注 |
|---|---|---|---|
| vue | `^3.5.44` | **3.5.44** | CONFIRMED |
| vite | `^7.3.7` | **7.3.7** | CONFIRMED |
| axios | `^1.7.9` | **1.20.0** | CONFIRMED（实际高于声明） |
| element-plus | `^2.14.7` | 2.14.7 | CONFIRMED |
| vue-router | `^4.6.4` | 4.6.4 | CONFIRMED |
| vis-network | `^9.1.13` | 9.1.13 | CONFIRMED |
| vuex | `^4.1.0` | 已安装 | CONFIRMED |
| `package-lock.json` | 76,743 字节，2026-10-26 | — | CONFIRMED |

**CONFIRMED**：无 `@vue/cli`、无 webpack、无 TypeScript、无 ESLint 配置、无前端测试框架。前端是纯 JS + Vite。

### 6.4 环境变量与配置（未读取任何凭据值）

| 变量 | 用途 | 状态 |
|---|---|---|
| `DB_USER` / `DB_PASSWORD` | MySQL | `.env` 已配置（值未读取） |
| `NEO4J_URI` / `NEO4J_USER` / `NEO4J_PASSWORD` | Neo4j | `.env` 指向 `bolt://127.0.0.1:7687`（本地） |
| `JWT_SECRET` / `JWT_TTL_MINUTES` | 令牌 | `.env` 已配置 |
| `INIT_ADMIN_*` / `INIT_SHIEJ_*` / `INIT_XOTPR_*` | 首次管理员 | 已配置 |
| `HANLP_ROOT` / `HANLP_FUZZY_WORDS` | 分词 | **被注释掉** |
| `ZHENZI_SMS_*` | 短信 | **被注释掉** → 忘记密码 fail-closed |
| `SMARTQA_IMPORT_DIR` / `SMARTQA_IMPORT_MAX_BYTES` | CSV 导入 | 走 `application.yml` 默认 |
| `CORS_ALLOWED_ORIGINS` | 跨域 | 走默认 `8080` |

**CONFIRMED**：`application.yml` 中**不存在**任何大模型地址、模型名、Key 字段。方案 C3 的配置设计全部是**待新增**，与现状无冲突。

**CONFIRMED**：`.gitignore` 第 38 行排除 `.env`、第 7/8 行排除 `target/`、`dist/`、第 15 行排除 `node_modules/`。`.env` 不会被误提交。

### 6.5 服务运行状态

| 服务 | 端口 | 状态 |
|---|---|---|
| MySQL | 3306 | **运行中**（PID 9504，`0.0.0.0` 监听） |
| MySQL X Protocol | 33060 | 运行中 |
| Neo4j Bolt | 7687 | **未监听** → BLOCKED |
| Neo4j HTTP | 7474 | 未监听 |
| 后端 Spring Boot | 8081 | **未监听** |
| Vite dev server | 8080 | 未监听 |

**CONFIRMED**：本阶段**未启动**任何服务，上表是 `netstat` 只读探测结果。

---

## 七、实施方案中已确认的判断

以下逐条核对方案原文，**全部 CONFIRMED**：

| 编号 | 方案判断 | 核查结果 |
|---|---|---|
| S01 | `WeChatReplyController.apart()/hotSearch()`；POST /apart 接受 text，返回字符串，成功结果由 addSearch 写热搜 | **完全确认**（`WeChatReplyController.java:22-35`） |
| S02 | 调用顺序 HanLP → 图谱 → FAQ → 加权模板 | **确认**，且实际图谱内部还有"先统计再三条探测"的更细顺序（见 3.1） |
| S02 | 存在重复查询、null 分支、模板未过滤状态 | **确认**，并新增定位到 7 条重复查询（D-1~D-7）与 10 条 NPE 路径（N-1~N-10） |
| S03 | 问题、模板、热搜全表读；无 Evidence 或文档检索 | **确认**（`WeChatReplyMapper.xml:5-16`，三条 `SELECT *`） |
| S04 | 身份使用 `AuthContext.requireSelf`；只按 phone 读写，无会话归属、轮次及查询排序 | **确认**（Controller L31/38/47；XML 无 `ORDER BY`） |
| S05 | `Chatting` 仅 phone/speaker/content/speakDate；模板 id 实为 question 外键 | **确认**（实体 4 字段；`question_template.id` FK → `question.id`） |
| S06 | 原生 Driver；节点 bid 关联 MySQL；关系 type 与 name 是不同属性 | **确认** |
| S06 | "管理操作**部分** Cypher 拼接" | **实际更严重**：除 `nextBid()` 外**全部**拼接（见 3.8） |
| S07 | MySQL/Neo4j 分别写入，无跨库原子事务 | **确认**（`EntityManageService.addEntity` L28-37 先 Neo4j 后 MySQL） |
| S08 | 有答案自动置 1，无答案置 0；不是独立审核工作流 | **确认**（`QuestionManageService.java:26-35`、`:78-87`） |
| S09 | 讯飞 iat 语音识别鉴权，不是生成式 LLM | **确认**（`UrlService` 仅 `getUrl()`，`HOST_URL=https://iat-api.xfyun.cn/v2/iat`） |
| S10 | JWT/角色/默认拒绝；/apart 仅 WECHAT_USER；新增端点须登记 | **确认**（`SecurityConfig.java:95` 含 `/apart`；L137 `anyRequest().denyAll()`） |
| S11 | 11 张旧业务表，脚本含 DROP | **确认**（实测 11 表全部存在且与脚本一致） |
| S12 | 文本和语音调用 /apart 后另存 customer 消息；语音保存误用 question；历史点开重新问答 | **三条全部确认**（`home.js:1080`、`history.js:43-58`） |
| S13 | /api 代理剥离前缀；Axios 15s、JWT 注入；api/index.js 为空 | **全部确认** |
| S14 | 现有图组件可复用；数据来自管理端 API，不等于问答证据 | **确认**（`GraphView.vue:73`、`graphData.js:7/16`） |
| S15 | Java21/Boot3.5.16/MyBatis3.0.5/HanLP portable1.7.2/Neo4j Driver5.28.15；无模型、向量、PDF/DOCX 依赖 | **全部确认** |
| S16 | 测试偏上下文加载和安全；无四模块业务测试；真实 HTTP 测试条件不足可 skip | **确认**（`ApiSecurityIntegrationTest` 有 5 处 `assumeTrue` 跳过） |
| E1 | 用户主键是 `wechat_users.phone`，不存在数值 userId | **确认** |
| E1 | `chatting` 无主键、无 session、无轮次 | **确认**（实测无 `PRIMARY KEY`） |
| E1 | `user_collectible` 60/255、`feedback_users.question` 30 | **确认** |
| I2-8 | 现有安全测试需真实服务，skip 不是 PASS | **确认** |

---

## 八、与实际源码不一致或方案未覆盖的判断

### 8.1 与方案描述不完全一致

| 编号 | 方案原文 | 实际情况 | 影响 |
|---|---|---|---|
| X-1 | S06："管理操作**部分** Cypher 拼接" | 除 `nextBid()` 外 **全部**拼接（11 处），含 `CREATE`/`MATCH`/`DELETE`/`SET` | 安全风险被低估；`GraphEvidenceService` 必须完全参数化 |
| X-2 | S06 方法列表只列 `nextBid/addEntity/matchEntity/addRelation/allEntity/allRelation` | 实际还有 `countInDegree`、`countOutDegree`、`countRelation`、`deleteEntity`、`updateEntity`、`matchRelation`、`deleteRelation`、`updateRelation`、`deleteAllRelation`（共 15 个方法） | 改造评估不完整 |
| X-3 | S09：`UrlService#getUrl()/getAuthUrl()` | `getAuthUrl()` 是 **`private`**（L52），不是对外方法 | 影响面评估：只有 `getUrl()` 可复用 |
| X-4 | S02 方法列表 | 另有 `getFuzzyWords()`、`isLatestWeek()`、`similar()`、`hotSearch()` 未列入 | 无实质错误，但改造清单不完整 |
| X-5 | S11："实际数据库待确认" | **现已确认**：本机 `smartques` 11 表结构与脚本一致，MySQL 8.0.46，严格模式 | 阶段 1 目标之一已达成 |
| X-6 | 方案 §660："生成方案前后 SHA-256 清单摘要相同…Git 状态仅多出本方案文件" | 当前未跟踪文件为 **2 个**（+ `STARTUP_CHECKLIST.md`） | 仅记录偏差，不影响结论 |
| X-7 | E1 只提议扩 `feedback_users.question → 500` | **`opinion varchar(40)` 也是硬约束**，同样需要扩 | 若不扩，长反馈文本直接 1406 失败 |

### 8.2 方案未记录、本次新发现的问题

| 编号 | 问题 | 位置 | 严重度 |
|---|---|---|---|
| NEW-1 | `/apart` 控制器 `map.get("text").toString()` 缺空值保护，缺字段即 500 | `WeChatReplyController.java:31` | **高** |
| NEW-2 | 首页 `onLoad` 重复定义，`initData()` 永不执行 | `home.js:82` vs `:939` | **中** |
| NEW-3 | 首页 `onShow` 读 `res.data[0..3]` 不判长度，热搜不足 4 条即 `TypeError` | `home.js:880-893` | **中** |
| NEW-4 | 历史页把答案裸拼进 URL，未 `encodeURIComponent` | `history.js:56` | **中**（长答案必炸） |
| NEW-5 | `question.answer` 上限 60 字符，绝不能作为生成答案的存储位 | DDL 实测 | **高**（架构约束） |
| NEW-6 | `entity` 表级字符集为 `utf32`，与全库不一致 | DDL 实测 | **中**（禁止建跨表外键） |
| NEW-7 | `search_time` 的索引名带 `FK_` 但**无外键约束**，`id` 列无自增无主键 | DDL 实测 | **低**（命名误导） |
| NEW-8 | `queOne` 的计数器 `z` 跨 `j` 循环不清零，命中数会算错 | `WeChatReplyService.java:223-255` | **中** |
| NEW-9 | `getCollectible` 每次发送后全表扫描 `user_collectible` | `WeChatCollectibleService.java:25` | **中**（性能） |
| NEW-10 | `request.js` 除 401/403 外所有状态码都进 `success`，500 会被当答案渲染 | `miniprogram/utils/request.js:62-86` | **高**（错误冒充答案） |
| NEW-11 | `allEntity()` 会读到 `(:__Counter)` 并在 `asInt()` 抛异常 | `Neo4jService.java:154-157` | **中** |
| NEW-12 | 本机库是夹具库（3 问题 / 4 实体 / 0 聊天），不能作性能与召回基线 | 实测 | **高**（验收前提） |
| NEW-13 | `./mvnw` = Maven 3.8.3，系统 `mvn` = 3.9.16 | wrapper 配置 | **低** |
| NEW-14 | `backend/hanlp-data/` 只有 README，无模糊词文件，`fuzzyWords` 静默跳过 | 目录实测 | **中**（同义词替换实际未生效） |
| NEW-15 | `chatting.content` varchar(255)、`user_collectible.reply` varchar(255)，长答案在严格模式下直接插入失败 | DDL 实测 | **高**（FR-INT-03 阻塞点） |

---

## 九、需要用户确认的问题

以下按"是否阻塞下一阶段"排序。

### 9.1 阻塞阶段 2 启动

| # | 问题 | 需要你决定 |
|---|---|---|
| Q-1 | **Neo4j 未运行**（7687/7474 未监听，Docker daemon 未启动）。存量 `bid` 覆盖率、`__Counter` 一致性、节点/关系规模全部 **BLOCKED** | 是否授权我在后续阶段执行 `docker compose up -d`（启动服务）并向本地实例发只读 Cypher？**本阶段按限制未启动任何服务** |
| Q-2 | 本机库是夹具库（3 条问题、4 个实体、0 条聊天），**不是真实数据副本** | 阶段 3 的召回评估（8 标准题 / 6 改写题 / 6 图谱题）在哪个库上做？是否有真实规模副本可导入？ |
| Q-3 | 阶段 2 修复 `WeChatReplyService` 的 NPE 后，必须写失败用例 | 是否授权后续执行 `mvn test`（会写 `target/`）？ |
| Q-4 | `user_collectible.reply` / `chatting.content` 均为 255，长答案收藏与历史必失败 | 是否同意把这两列扩宽（`TEXT`）作为独立增量迁移，并在**你的备份窗口**内执行？ |

### 9.2 影响接口契约（方案已列，需冻结）

| # | 问题 | 建议默认值 |
|---|---|---|
| Q-5 | 会话归属：`userId` 用 `wechat_users.phone`，不给小程序用户建数值 id | 建议采纳（已确认无现成 userId） |
| Q-6 | 状态枚举：`status`(3 值) + `answerMode`(3 值) + `resultType`(5 值) 三字段并存 | 建议采纳方案 F1 的映射 |
| Q-7 | 是否保留 T 的 `/api/dialog/session/*`、`/api/qa/llm/ask` 别名 | 建议**首版不实现别名**，只做 R 的 `/conversation` + `/qa/ask`，减少双份契约 |
| Q-8 | 问题长度上限 | 建议 **500** 字符（需同步 `user_collectible.question` 扩宽） |
| Q-9 | `maxTurns` / `maxChars` 具体值 | 建议 6 轮 / 4000 字符，阶段 4 用实测调整 |
| Q-10 | 是否纳入文档上传/切片（PLAN-DOC）与四个管理页面 | 建议**首版不做**，仅保留设计 |
| Q-11 | 向量检索是否硬性交付 | 建议**首版词法召回**（零新依赖），真实向量列 BLOCKED |

### 9.3 需要知情的现状偏差

| # | 事项 |
|---|---|
| Q-12 | 未提交修改中 `WebLoginService.login` **签名已变**（去掉 `char type`）。后续任何代码/测试若按旧签名编写会编译失败。是否需要我把这条写入团队同步说明？ |
| Q-13 | `backend/hanlp-data/` 缺模糊词文件，`fuzzyWords` 实际是空操作（只打日志）。这是否是预期？ |
| Q-14 | `miniprogram/utils/request.js` 会把 500 响应当成功处理（NEW-10）。修它属于前端改动，本阶段禁止；是否列入阶段 7 联调清单？ |

---

## 十、下一阶段开发建议

按依赖顺序，**不提供工期，只给顺序与门禁**。

### 建议 1：先修可复现缺陷，再谈新模块

**理由**：N-1/N-2/N-3/N-5 可在正常输入下 500，且都在 `QaService` 要复用的同一批方法里。若不先修，新链路的“传统回退”分支会带着同样的崩溃。

**做法**：
1. 为 `/apart` 补 `Payload.text()`（复用已有工具，`tools/Payload.java`）；
2. `apart()` 在 4 个返回点统一收敛为 `Optional` 或空串，禁止返回 `null`；
3. `addSearch` 加 `answer == null || answer.isEmpty()` 判断；
4. `queThree` 加 `questionStatus` 过滤 + `answer` 非空判断 + 权重 `try/catch`；
5. **先写失败用例再改**（方案 H 阶段 2 已要求）。

**门禁**：这 5 项修复不得改变 `/apart` 的返回类型与成功语义。

### 建议 2：把"分词"从 `WeChatReplyService` 抽出来，但不移动旧方法

新增 `TokenizerService`（薄封装 `HanLP.segment` + `fuzzyWords`），`WeChatReplyService.getApart()` 改为委托调用。这样 `RetrievalService` 与 `GraphEvidenceService` 都能用分词，而旧方法签名与行为不变。

**理由**：`getApart` 是 `public` 且被 `similar()`、`apart()` 内部反复调用；直接复制一份会产生两套同义词表。

### 建议 3：新检索用"新查询方法"，不改旧 SQL

- 在 `WeChatReplyMapper` **新增** `findActiveQuestions(limit)`、`findQuestionByExact(text)`、`findTemplatesWithQuestion(limit)`；
- 旧 `findQue()` / `findQueTemp()` **保留不动**（`queTwo`/`queThree` 仍用）；
- 新 SQL 一律带 `WHERE questionStatus='1'` 与 `LIMIT`。

**理由**：旧方法被 `queTwo`/`queThree` 共用，改成带 `LIMIT` 会改变旧问答行为。

### 建议 4：`GraphEvidenceService` 必须从零写参数化查询，不复用 `Neo4jService`

**具体要求**：
- 全部 `session.run(cypher, parameters(...))`，禁止字符串拼接；
- 默认 `MATCH (n) WHERE n.bid = $bid` 走 `bid`，**但必须有 `name` 兜底路径**（因为存量 `bid` 覆盖未知）；
- 一跳关系上限、路径深度上限、超时全部走配置；
- 返回结构中显式标注"该证据来自 `bid` 还是 `name` 匹配"，供审计。

**理由**：3.8 已确认 `Neo4jService` 全部拼接；方案 D1 也要求"新增图谱读取通过 `GraphEvidenceService` 复用 Driver"。**该服务必须能在 `bid` 缺失时降级而非崩溃**（对应 Q-1 的 BLOCKED 状态）。

### 建议 5：会话与消息表**不要**在 `chatting` 上扩展

**理由**：`chatting` 无主键、无轮次、`content` 255、客户端可伪造 `speaker`。在其上加列只会把不可信数据混进可信上下文。

**做法**：严格按方案 E2 建 `qa_session` / `qa_message` / `answer_evidence` / `model_call_event` 四张新表；历史展示层做**读时合并**（旧 `chatting` + 新 `qa_message`），**不做双写**。

**关键约束（本次核查新增）**：
- `qa_session.user_id` 用 `VARCHAR(13) utf8mb4_0900_ai_ci`（已校验与 `wechat_users.phone` 精确匹配）；
- `qa_message.content` 必须 `MEDIUMTEXT`；
- **不要**给新表建指向 `entity` 的外键（该表是 `utf32`）。

### 建议 6：小程序侧先修"错误当答案"，再接新接口

`request.js` 的 500 走 `success`（NEW-10）会让新接口的 `ERROR` 状态**完全失去意义**——前端拿到错误对象照样渲染成气泡。**必须在前端接入 `/qa/ask` 之前修掉**，否则阶段 7 的双端联调无法验证 `resultType=ERROR`。

同批应修：`home.js` 重复 `onLoad`（NEW-2）、`onShow` 数组越界（NEW-3）、`history.js` URL 未编码（NEW-4）。

### 建议 7：数据库前检脚本先写只读版

即便表结构已确认，仍需前检：
- `entity.id` 与 Neo4j `bid` 的对应关系（需 Neo4j 可连）；
- `question_template` 是否存在 `questionTemplate` 权重非法行（当前 3 行都合法，但真实库未知）；
- `chatting` / `user_collectible` / `feedback_users` 中是否存在超长值（决定扩列是否安全）；
- `search_time` 增长速率（决定热搜查询是否需索引优化）。

**格式**：纯 `SELECT`，输出到报告，**不写库**。

### 建议 8：`answer` 与 `Evidence` 的持久化位置要提前定死

`question.answer` 只有 60 字符，`user_collectible.reply` 只有 255。生成答案的唯一合法落点是：
- 运行时：`qa_message.content`（MEDIUMTEXT）
- 收藏时：`user_collectible.reply`（**需扩为 TEXT**）
- 证据：`answer_evidence.snapshot`（JSON）

**禁止**把模型输出写回 `question.answer`，否则会同时污染 FAQ 与 `questionStatus` 状态机（方案 E1 已提，本次以列宽实测佐证其必要性）。

---

## 附：本次核查的只读操作清单

**源码/文件**：`Read` / `Grep` / `find` / `cat`（只读）；`git branch`、`git status`、`git log`、`git remote -v`、`git diff`（只读）。

**环境**：`java -version`、`javac -version`、`mvn -v`、`node -v`、`npm -v`、`git --version`、`netstat -ano | grep LISTENING`、`docker ps`（失败，daemon 未启动）、`node -p require(...)`（读 `node_modules` 版本）。

**MySQL**（经用户明确授权，全部只读）：`SELECT VERSION()`、`SHOW DATABASES`、`SHOW CREATE TABLE`×11、`information_schema.TABLES/COLUMNS`、`COUNT(*)`×11、`MAX(CHAR_LENGTH(...))`、`SUM(col IS NULL)`、`MIN/MAX(searchTime)`。**未执行任何 INSERT / UPDATE / DELETE / ALTER / DROP / 迁移；未输出任何密码或凭据。**

**未执行**：`mvn test`、`mvn package`、`npm run build`、`npm run dev`、启动 Spring Boot、启动 Vite、启动 Neo4j、任何 Git 写操作。

**唯一写入**：本文件 `docs/BASELINE_AUDIT.md`。

---

**核查结束，等待确认。未开始第二阶段开发。**
