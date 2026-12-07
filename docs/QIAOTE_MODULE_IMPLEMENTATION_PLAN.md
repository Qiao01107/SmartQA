# 乔特负责模块开发实施方案

版本：评审稿 1.0  
日期：2026-11-30（Asia/Shanghai）  
状态：待用户确认，未冻结实施，不授权进入编码阶段

本方案覆盖乔特主责的核心问答框架、M1 RAG 与模型适配、M2 会话记忆、M3 图谱证据、M4 可靠性，以及文档检索、后台管理接口和协作边界。用户已确认“以所附文档为主，冲突项保留待确认”。因此主计划采用所附文档的轻量M1–M4；总.docx中的文档管理、检索及四类管理页面仍提供完整设计并列为待确认扩展，不擅自删除，也不默认纳入首版。真实模型接入、向量存储产品及新增解析依赖均保留为评审门禁。

本阶段只进行文档分析、源码核查与方案编写。未改动 Java/Vue/小程序、配置、SQL 或依赖，未连接数据库、启动服务、执行迁移或运行构建测试。数据库实际结构和数据规模尚未核验；“已有实现”仅代表静态源码存在，不代表已通过运行验收。

## 需求来源与版本裁决

| 标识 | 实际来源 | 阅读与适用范围 |
|---|---|---|
| U | 本次用户消息 | 最高任务约束及后续答复：以所附R文档为主、冲突项保留；乔特职责、禁止实现、无真实模型、增量迁移 |
| T | [总.docx](</D:/School/3/up/软工/小组/需求文档/总.docx>) | 全部正文、表格、用例与验收文字；章节 §3.3–3.9、§4–6 与 U 匹配，保留为原请求编号追踪及扩展契约对照，冲突时不覆盖R |
| R | [乔特-丁清超-张睿鑫-需求文档.docx](</D:/School/3/up/软工/小组/乔特-丁清超-张睿鑫-需求文档.docx>) | 全文及附录；四模块位于 §3.5–3.8，用户已确认其为主需求来源；主计划、安全、验收与分工依此设计 |
| V | 其他版本及分工 | 检查了“二次开发整合版”、end.docx 的章节/需求编号差异和分工.docx 的相关条款，未把其视为完整复核或替代 U 的依据 |

在项目及已检查的“软工/小组”目录中未找到“总(3).docx”；找到了 T。T 文件修改时间为 2026-11-02，R 为 2026-11-22，较新的分工.docx 为 2026-11-30。时间只用于版本识别，不能直接证明批准关系。R 将文档上传、批量切片和四个独立管理页面降为非强制，与 U 明确要求规划的范围不同；较新分工又将 M2/M4 分给张睿鑫、M3 分给丁清超，与 U 指定的乔特职责不同。**依用户后续答复，以R为主，T冲突范围保留待确认。四模块仍由乔特负责，符合本次用户明确分工；更晚分工文件不自动覆盖用户指令。**

编号写作 T:FR-CTX-03、R:FR-CTX-03，避免把相同编号当成相同需求。A1及简写T编号来自总.docx；主计划按明确标注的R编号实施。跨版本同名编号不能省略版本前缀作验收依据。原文段落号 p 为 word/document.xml 中从 0 开始的段落序号，不是页码；段落中的自动编号、图形排版不作为实现事实。所有建议新增的类、方法和字段均标为拟新增，不表示源码中已存在。

### 源码证据索引

项目根目录 P = `D:/School/3/up/软工/SmartQA`。下列路径均相对 P；方案中的其他源码路径遵循同一约定。

| 证据 | 已存在文件及类方法 | 静态核查结论 |
|---|---|---|
| S01 | `backend/src/main/java/com/example/springboot/controller/WeChatReplyController.java`，`apart()/hotSearch()` | POST /apart 接受 text，返回字符串，成功结果由 addSearch 写热搜 |
| S02 | `backend/src/main/java/com/example/springboot/service/WeChatReplyService.java`，`apart()/getApart()/fuzzyWords()/countNum()/que()/queOne()/interrogativeQue()/queTwo()/queThree()/addSearch()` | HanLP → 图谱 → FAQ → 加权模板；重复查询、null 分支、模板未过滤问题状态及非法权重风险 |
| S03 | `backend/src/main/java/com/example/springboot/dao/WeChatReplyMapper.java`及`backend/src/main/resources/mapper/WeChatReplyMapper.xml`，`findQue()/findQueTemp()/addSearch()/findSearchTime()` | 问题、模板、热搜全表读；没有 Evidence 或文档检索 |
| S04 | `backend/src/main/java/com/example/springboot/controller/WeChatChattingController.java`，`wechatChatting()/addChatting()/clearHistory()`；对应 Service/Mapper/XML | 身份使用 AuthContext.requireSelf；只按 phone 读写，无会话归属、轮次及查询排序 |
| S05 | `backend/src/main/java/com/example/springboot/entity/Chatting.java`、`Question.java`、`QuestionTemplate.java` | Chatting 仅 phone/speaker/content/speakDate；模板 id 实为 question 外键，不是独立模板主键 |
| S06 | `backend/src/main/java/com/example/springboot/service/Neo4jService.java`，`nextBid()/addEntity()/matchEntity()/addRelation()/allEntity()/allRelation()`；`config/Neo4jConfig.java#neo4jDriver()` | 原生 Driver；节点 bid 关联 MySQL；关系 type 与 name 是不同属性；管理操作部分 Cypher 拼接 |
| S07 | `backend/src/main/java/com/example/springboot/service/EntityManageService.java#addEntity()/changeEntity()`、`RelationManageService.java#addRelation()/changeRelation()` | MySQL/Neo4j 分别写入，无跨库原子事务 |
| S08 | `backend/src/main/java/com/example/springboot/service/QuestionManageService.java#addQuestion()/changeAnswer()`、`TemplateManageService.java#addTemplate()/changeTemplate()` | 有答案自动置 questionStatus=1，无答案置 0；不是独立审核工作流 |
| S09 | `backend/src/main/java/com/example/springboot/service/UrlService.java#getUrl()/getAuthUrl()`、`controller/XunFeiController.java#getUrl()` | 讯飞 iat 语音识别鉴权，不是生成式 LLM |
| S10 | `backend/src/main/java/com/example/springboot/security/SecurityConfig.java#securityFilterChain()`、`AuthContext.java#identity()/requireSelf()` | JWT/角色/默认拒绝；/apart 仅 WECHAT_USER；新增端点须登记 |
| S11 | `database/数据库.sql` | 11 张旧业务表，脚本含 DROP；本次绝不执行原脚本重建；实际数据库待确认 |
| S12 | `miniprogram/pages/home/home.js#sendClick()/send()/doCollect()`、`pages/history/history.js#objectTap()/clean()` | 文本和语音调用 /apart 后另存 customer 消息；语音保存误用 question；历史点开重新问答 |
| S13 | `web/vite.config.js`、`web/src/utils/http.js`、`web/src/main.js`、`web/src/store.js` | /api 代理剥离前缀；Axios 15s、JWT 注入；api/index.js 为空 |
| S14 | `web/src/components/common/GraphView.vue#renderGraph()`、`web/src/utils/graphData.js#loadGraph()/buildGraph()` | 现有图组件可复用；数据来自管理端实体/关系 API，不等于本次问答证据 |
| S15 | `backend/pom.xml`、`web/package.json`、`backend/src/main/resources/application.yml`、`hanlp.properties` | Java21/Boot3.5.16/MyBatis3.0.5/HanLP portable1.7.2/Neo4j Driver5.28.15；没有模型或向量框架、PDF/DOCX 解析依赖 |
| S16 | `backend/src/test/java/com/example/springboot/ExampleApplicationTests.java`及`security/ApiSecurityIntegrationTest.java`、`ImportPathGuardTest.java`、`TokenRevocationServiceTest.java` | 现有测试偏上下文加载和安全；尚无四模块业务测试；真实 HTTP 安全测试条件不足可 skip |

## A 新增需求完整清单

### A1 T 中全部指定功能编号

本表逐条保留需求正文，合并段落以“ / ”标识；没有把验收计划填写为测试结果。标准测试集采用 T §10：8 条标准题、6 条改写题、6 条图谱题、4 组至少两轮追问、4 条无答案/歧义题，以及异常和权限用例。

| 编号及功能 | 需求原文与位置 | 现有情况 | 待开发内容 | 验收标准 |
|---|---|---|---|---|
| FR-RAG-01 问题接收与校验 | 系统应接收用户通过小程序提交的自然语言问题，并检查输入内容的有效性。对于空白或不符合输入约束的问题，应提示用户修改后重新提交（T p0353） | S01/S02 仅 text，未统一校验 | 结构化请求；空白、类型、长度校验 | 空白/超长/错误类型返回400且不查模型；正常文字和语音识别文本可提交 |
| FR-RAG-02 知识检索 | 系统应复用现有知识检索能力，根据用户问题检索MySQL中的问题及问题模板，并在适用情况下查询Neo4j知识图谱，获取相关知识内容（T p0355） | S02/S03 已有图谱/FAQ/模板 | 隔离数据源异常；有效候选、可核验来源；文档检索另见A4 | 8标准题+6改写题记录召回与漏检；候选ID与现库一致 |
| FR-RAG-03 检索证据整合 | 系统应对不同来源的检索结果进行整理，提取与当前问题相关的知识，形成可供回答生成使用的参考内容，并保留证据来源信息（T p0357） | 无统一证据对象 | 去重、相关排序、数量限制、来源ID和内容 | 重复证据合并，未使用候选不冒充依据；无虚构ID |
| FR-RAG-04 大模型回答生成 | 当已有知识不能直接形成完整回答且检索证据充分时，系统应根据用户问题和检索证据调用大模型生成回答 / 生成结果不得将未经检索验证的内容标记为知识库事实。当知识依据不足时，应明确提示无法确定，而不是虚构答案（T p0359） | S09不是LLM；生成未实现 | ModelClient接口、Mock、证据充分性与输出校验 | DIRECT不调用模型；Mock生成/空响应可验证；真实API另记BLOCKED |
| FR-RAG-05 模型服务配置 | 系统应支持通过后端配置大模型服务地址、模型名称及访问凭证。模型调用凭证不得暴露给小程序用户端或Web前端（T p0362） | 仅DB/Neo4j/语音环境配置 | 供应商无关配置与后端密钥保护 | 前端/日志/仓库无真实Key；缺配置可正常本地问答 |
| FR-CTX-01 会话建立 | 系统应支持建立新的问答会话，为会话分配唯一标识，并将其与当前登录用户关联（T p0379） | S04无会话 | 创建session并绑定JWT身份 | session唯一；伪造userId不能创建他人会话；AC-04 |
| FR-CTX-02 上下文关联 | 系统应维护同一会话中必要的历史问题和回答。当用户连续追问时，应结合上下文理解省略表达或指代关系，并使用理解后的问题进行知识检索（T p0381） | S04只存历史，没有记忆 | 有限历史、指代补全、原问题和改写留存 | 4组≥2轮；含代词/省略/歧义澄清；不跨会话 |
| FR-CTX-03 上下文重置 | 系统应支持用户主动开启新会话或清除当前上下文。上下文重置后，新问题不得继续引用已经清除的会话内容（T p0383） | 只有clearHistory物理清除 | 独立reset/close；上下文边界与历史分离 | reset后旧上下文不生效，已存历史仍可查 |
| FR-CTX-04 会话记录管理 | 系统应将短期对话上下文与持久化历史记录进行区分，并支持用户查看本人有权访问的历史问答信息（T p0385） | S04历史无轮次/答案快照 | 稳定排序、轮次配对、保存状态和证据 | 历史按序展示原回答；不重新生成冒充历史；越权403 |
| FR-KG-01 实体识别与匹配 | 系统应根据用户问题识别相关实体名称，并在知识图谱中查找匹配的实体节点（T p0399） | S02按分词name匹配 | 保留实体ID/标签；同名消歧 | 有效节点识别；不存在不造；同名提示澄清 |
| FR-KG-02 关系证据查询 | 系统应根据匹配实体查询相关关系及受限长度的关系路径，提取与用户问题有关的结构化知识（T p0401） | S02有单关系/链式文本结果 | 同查询返回有序三元组及受限路径 | 6图谱题核对方向/关系/节点；限定深度/数量/超时 |
| FR-KG-03 问答证据展示 | 当回答使用了图谱知识时，系统应支持向用户展示相关实体、关系或知识三元组，并标明其知识图谱来源（T p0403） | S14仅后台总图 | 随回答返回图谱Evidence和traceSource | 小程序折叠展开显示实际本次来源；AC-05 |
| FR-KG-04 证据真实性校验 | 系统展示的图谱证据必须来源于实际查询结果。未查询到对应实体或关系时，不得生成虚假的图谱证据（T p0405） | 缺结果级真实来源校验 | 实体/关系来自本次查询，引用白名单 | 缺节点/缺关系无虚构路径；模型伪造引用被拒 |
| FR-REL-01 证据不足处理 | 当检索结果不足以支持可靠回答时，系统应提示知识依据不足或请求用户进一步明确问题，不得虚构知识来源（T p0412） | S02只有兜底字符串 | 区分低证据、歧义、检索故障 | 4无答案题不自由生成事实；故障不标成无知识 |
| FR-REL-02 模型调用异常识别 | 系统应识别大模型接口超时、请求失败、访问受限及服务异常等情况，并形成明确的处理状态（T p0414） | 无LLM异常分类 | 超时/连接/限流/鉴权/空响应/非法JSON与有限重试 | 逐类故障注入，重试有上限；认证类不重试 |
| FR-REL-03 问答故障降级 | 当大模型服务不可用时，系统应尝试使用原有问题匹配、问题模板或知识图谱问答能力返回可靠答案 / 当原有问答机制也无法获得可靠结果时，应向用户返回明确提示，不得将异常处理结果伪装为成功生成的回答（T p0416） | S02未隔离Neo4j故障 | 图谱→FAQ→模板传统回退，避开已失败源 | 可答题返回真实fallback；无可用源明确ERROR |
| FR-REL-04 处理结果标识 | 系统应区分正常生成回答、已有知识直接回答、降级回答、证据不足及系统异常等处理结果，并向前端提供相应状态（T p0419） | S01只返回字符串 | NORMAL/DIRECT/FALLBACK/INSUFFICIENT/ERROR状态及错误码 | 状态组合可穷举；旧apart仍纯字符串 |
| FR-INT-01 统一问答流程 | 系统应统一协调会话处理、知识检索、图谱查询、回答生成和异常处理，并向前端返回一致的问答结果结构（T p0446） | 无四模块编排 | 唯一QaService协调，内部组件不互调成环 | 文本/语音走同入口；每轮检索与保存不重复 |
| FR-INT-02 证据与回答一致性 | 系统返回的证据应与当前请求实际获取和使用的知识对应。系统不得将未使用、未验证或不存在的知识标记为回答依据（T p0448） | 无证据绑定 | 已使用Evidence绑定回答和消息快照 | 不存在/未使用来源不出现；人工核对事实支持 |
| FR-INT-03 原有个人功能兼容 | 新增问答结果应与原有历史记录、问题收藏和意见反馈功能兼容。用户应能够在授权范围内查看、收藏及反馈相关问答内容（T p0450） | S12收藏/反馈/历史均依赖字符串 | 兼容字段和旧接口；新旧历史合并展示 | 长答收藏/取消、反馈、旧历史可读；AC-07 |
| FR-INT-04 知识更新一致性 | 后台管理员新增、修改或删除知识后，系统后续检索应按照规定的数据更新机制使用当前有效知识，不得持续引用已删除或失效的内容（T p0452） | S08知识CRUD存在，未有召回缓存 | 当前有效数据查询；文档版本/启停与切片一致 | 更新/删除后新问答不再引用旧数据；历史标注快照 |
| FR-INT-05 处理状态记录 | 系统应记录必要的问答处理状态，包括使用的回答方式、是否发生降级以及失败类型，以支持结果展示和问题排查（T p0454） | S01只有search_time，管理log不同用途 | qa_event/model_call_log及分段耗时；安全审计 | 可关联request/session和降级原因；无敏感原文日志 |
| FR-BASE-01 原有功能兼容 | 系统新增功能不得影响已有用户认证、传统问答、知识管理、历史记录、收藏和意见反馈等功能的正常使用 / 原有知识数据应能够继续被相关问答服务使用，新增模块不得要求用户重新建立已有知识库（T p0482） | 原业务代码存在，运行未验 | 最小适配；原数据保留；受影响旧功能回归 | AC-07；迁移副本前后旧数据完整；旧接口契约不变 |


### A2 R 的全部四模块编号及版本映射

R 中 FR-INT、FR-BASE 前缀未出现，不表示相应兼容义务取消；T 有这两组编号。本表保留 R 全部23项原文，并指出不能按数字机械迁移的条目。实现和验收合并覆盖两版语义，但不得将不同版本原文互相替换。

| R编号及原文 | T对应及开发验收映射 |
|---|---|
| FR-RAG-01问题接收与输入校验：接收已认证用户的自然语言问题，校验空白、长度、非法结构；失败时返回明确参数提示，不进入模型调用。（R p0359） | T:FR-RAG-01；A1输入校验 |
| FR-RAG-02复用旧知识检索：在原问题库、模板和图谱中检索适用知识；按已有数据规则返回来源ID、类型和内容。（R p0360） | T:FR-RAG-02；有效知识检索 |
| FR-RAG-03证据标准化与排序：将检索结果去重、限制条数，转换为统一Evidence；保留真实来源，不允许模型自行编造ID或关系。（R p0365） | T:FR-RAG-03、FR-INT-02；统一Evidence |
| FR-RAG-04基于证据生成：证据充分且无法直接使用既有标准答案时调用模型，指令限定回答依据，模型输出由后端做结构与空文本校验。（R p0366） | T:FR-RAG-04；Mock与真实生成分开 |
| FR-RAG-05配置与凭据管理：模型地址、模型名称、超时、密钥由后端受控配置；前端不保存真实密钥。（R p0367） | T:FR-RAG-05；配置与密钥 |
| FR-RAG-06结果与来源返回：返回answer、evidence、answerMode、status、conversationId等字段，兼容小程序展示与历史功能。（R p0368） | T:FR-INT-01/02/03；R新增编号，统一响应及来源 |
| FR-CTX-01会话建立：为登录用户新建具有唯一标识的会话；会话归属由JWT中的认证身份确定。（R p0380） | T:FR-CTX-01；会话归属 |
| FR-CTX-02近期上下文读取：只加载同一用户、同一会话中规定轮数或长度内的历史消息。（R p0381） | T:FR-CTX-02、§3.4.3；有限历史 |
| FR-CTX-03连续追问处理：对代词、省略表达结合上文进行上下文补全，再执行知识检索与回答。（R p0382） | T:FR-CTX-02；注意R的03是追问，T的03是重置 |
| FR-CTX-04上下文重置：用户主动创建新会话、关闭或重置上下文后，不继续使用已清除的上下文；历史展示保留规则与上下文重置独立。（R p0387） | T:FR-CTX-03；reset/close不删除历史 |
| FR-CTX-05消息保存与访问控制：保存问答消息、必要来源引用和状态，跨用户或非法会话ID必须拒绝。（R p0388） | T:FR-CTX-04、FR-ACC-03；保存及隔离 |
| FR-CTX-06容量限制：配置最大上下文轮数或字符长度；越界采用可解释的截断策略，首版不要求复杂摘要压缩。（R p0389） | T §3.4.3、§4.1；容量截断边界 |
| FR-KG-01实体识别与匹配：识别问题涉及的实体名称，在当前Neo4j图谱中匹配有效节点。（R p0401） | T:FR-KG-01；实体匹配 |
| FR-KG-02关联关系查询：读取相关一跳关系或经需求确认的有限长度路径，限制查询范围和返回数量。（R p0402） | T:FR-KG-02；有界查询 |
| FR-KG-03统一证据表达：将实体名称、关系类型、目标实体和真实来源信息整理为Evidence类型。（R p0407） | T:FR-KG-03、FR-RAG-03；证据标准化 |
| FR-KG-04答案依据展示：在小程序回答区域提供“知识来源”展开入口；必要时在Web展示已使用的图谱证据。（R p0408） | T:FR-KG-03；注意R的04是展示，T的04是真实性 |
| FR-KG-05证据真实性保护：展示内容必须来自实际查询结果；无结果时显示“暂无图谱依据”，不得由模型自行填充三元组。（R p0409） | T:FR-KG-04；真实性 |
| FR-REL-01模型异常识别：识别超时、连接失败、限流、认证失败、空响应及非法JSON等调用结果。（R p0421） | T:FR-REL-02；注意R的01为模型异常，T的01为低证据 |
| FR-REL-02有限重试：仅针对可重试的暂时故障实施有上限的重试，不对权限错误或明显错误参数重复发请求。（R p0422） | T §2.7/§4.2；可重试故障最多一次且受总预算约束 |
| FR-REL-03传统问答回退：模型不可用时优先使用原问题库、问题模板或Neo4j中能够直接支持结论的答案。（R p0427） | T:FR-REL-03；传统回退 |
| FR-REL-04低证据提示：没有足够证据时提示无法确定、建议澄清或提供相关问题，不生成虚构事实。（R p0428） | T:FR-REL-01；低证据 |
| FR-REL-05结果状态区分：响应应区分NORMAL、DIRECT、FALLBACK、INSUFFICIENT、ERROR等状态，并让前端能显示恰当提示。（R p0429） | T:FR-REL-04；状态区分 |
| FR-REL-06日志和敏感保护：记录必要的失败类型、耗时和降级结果；不得记录密码、密钥、JWT、完整个人会话。（R p0430） | T:FR-INT-05、§4.2/4.3；脱敏日志 |


### A3 权限与非功能需求

| 来源及原文摘录 | 开发要求与验收 |
|---|---|
| T FR-ACC-01：“系统应对受保护接口进行身份认证。” | 复用S10；匿名/无效/过期JWT为401，模型服务商401与用户JWT401分开 |
| T FR-ACC-02：“系统应根据经过验证的身份和角色执行权限判断。” | 普通管理员访问超管策略、会话监控、全量日志为403；前端隐藏不能替代检查 |
| T FR-ACC-03：“禁止通过修改请求参数访问其他用户数据” | owner来自AuthContext；sessionId+可信userId双约束；证据及消息详情同样校验 |
| T §4.1：“上下文读写操作的目标响应时间不超过500ms，本地知识检索耗时目标不超过2s” | 固定机器/数据集测量，读取、写入、Neo4j、召回、LLM、总耗时分别计时；记录平均/P95/成功率，不宣称已达标 |
| T §4.1 并发与容量 | 并发指标等基线后冻结；maxTurns与maxChars双上限；仅截断完整旧轮次，当前问题不得静默截断 |
| T §4.2 超时、容错与日志 | 可重试暂时故障至多重试1次，受总预算限制；上下文故障可显式单轮；部分知识源故障不得伪报无知识 |
| T §4.2 “整体系统服务可用率不低于99%”“传统知识库问答链路可用率达到100%” | 文字目标保留，但测量周期、成功定义、依赖故障前提不明确；不能以短测证明长期可用率或绝对100%，列I门禁 |
| T §4.3 密钥、输入与存储 | 后端环境凭据；检索内容与系统指令分离；返回证据白名单；受控上传及备份；默认不记录会话/模型全文 |
| T §4.4 “模块可独立启停”“后台修改配置无需重启服务” | 逻辑模块开关热更新；安全/鉴权/诚实状态不可关；不引入微服务。配置版本快照使单次请求一致；下一请求读取新版本 |
| T §4.4 运行监控 | RAG、上下文、图谱、降级分组件日志；统计接口支撑四卡片及日期过滤；严禁混用热搜次数冒充模型次数 |
| T §4.5 可扩展性 | ModelClient、RetrievalService、DocumentParser、ChunkIndex四个实际扩展边界；首版截断，摘要为待确认能力；不预装全部供应商 |
| T §4.6–4.8 兼容/网络/易用 | Chrome/Edge；微信模拟器与Android/iOS真机分记；超时友好提示；原语音/文字/收藏/反馈保留 |
| R §4.8 数据完整性 | 数据修改前备份；增量迁移；模型文本不得自动写知识库；新旧历史关联和事务一致 |
| U 模型与数据库安排 | 真实API尚未选定；只规划Mock；可设计新表但不执行迁移或新增依赖 |

### A4 无独立 FR 编号但明确提出的需求

以下 PLAN 编号是本方案的追踪标签，不冒充需求原有 FR。不能因 §3 没单独编号就遗漏 §5/6 的功能。

| 标签 | 原文位置及要求 | 现状 | 规划与验收 |
|---|---|---|---|
| PLAN-DOC | T §5.1.1、§6.1、§6.6.1：上传pdf/docx/txt、列表、搜索分页10条、删除、重切片、预览、启停、状态和切片数 | 无RAG文档模块；S15无PDF/DOCX解析器；CsvService.handleCsv不是文档入库 | 文档元数据+文本+版本切片；TXT可用JDK；PDF/DOCX在依赖评审后实现；三格式未全覆盖不得记完整通过；删除/禁用后新检索不引用 |
| PLAN-RAG-CONFIG | T §5.1.1、§6.1.4–6：chunkSize/overlap/topK/开关、保存重置、内部片段检索 | 无 | 校验0≤overlap<chunkSize和topK上界；召回配置下一请求生效；切片参数只作用新版本，旧文档明确标记需重切片 |
| PLAN-CTX-ADMIN | T §5.1.2、§6.2：会话列表、昵称/用户/日期筛选、详情、关闭、全局配置，仅超管 | 无会话结构 | 超管审计访问；普通用户仅本人；分页详情；完整历史不等于默认日志保存全文 |
| PLAN-GRAPH-ADMIN | T §5.1.3、§6.3.2–3：溯源开关、最大关系数、融合策略、问答调试 | S14可复用图组件 | 返回本次图谱/RAG/答案；不执行客户端任意Cypher；调试使用管理员输入，不读取任意用户历史 |
| PLAN-REL-ADMIN | T §5.1.4、§6.4：调用列表、错误、策略、成功率及降级统计 | 管理员log不是模型日志 | 超管改策略及看全量日志；时间分页过滤；禁止Key/令牌/默认全文；上游状态与应用状态区分 |
| PLAN-HOME | T §5.1.5：RAG次数、活跃会话、图谱增强次数、降级次数 | Dashboard仅基础统计 | 新统计API；定义时间区间、单位和DIRECT/MOCK口径，见G |
| PLAN-MINI | T §5.2：原气泡、知识来源折叠、轻提示、历史完整一轮 | S12旧字符串、客户端另存历史 | 丁清超接结构化响应；question+answer+evidence快照，旧历史仍读；语音与文字入口一致 |
| PLAN-MIG | T §2.5、§6.6、§8及U | 原始SQL含重建语句 | 独立前检/扩展/验证脚本；备份恢复演练；禁止覆盖现库 |
| PLAN-DELIVERY | T §7–10及附录，R §7–10 | 已有文档与安全测试，非本次功能成果 | 分支/PR可追溯；需求用例/接口/SQL/部署/测试/演示；PASS/FAIL/BLOCKED/NOT_TESTED；Mock与真实分开 |

### A5 全文检查与用例闭环

T §1明确二次开发与可验证性；§2明确轻量复用、供应商无关、范围禁区；§3全部功能和BR-01–07已映射A1/A3；§4映射A3；§5映射A4/G；§6全部端点和表映射E/F；§7不承诺未经确认日期；§8/9要求源码增量、SQL、接口、UML、部署、截图；§10以运行证据判定；附录九类UML图作为交付设计索引，不当作现成源码类名。R 全文中的旧功能FR-OLD-M01–M08、FR-OLD-W01–W11归入FR-BASE-01回归，四模块23项见A2，附录D安全与故障场景纳入H。

| T用例 | 内容与关联 | 实现/验收落点 |
|---|---|---|
| UC-01 | 认证；FR-ACC | 张睿鑫复用现有JWT；401/403测试 |
| UC-02 | RAG；FR-RAG、FR-REL | QaService、检索、模型适配；AC-01/02/06 |
| UC-03 | 追问；FR-CTX | SessionService；AC-03/04 |
| UC-04 | 证据；FR-KG | GraphEvidenceService；AC-05 |
| UC-05 | 降级；FR-REL | ReliabilityService；AC-06 |
| UC-06 | 会话和历史 | SessionService+旧历史适配；关闭/reset不删除历史 |
| UC-07 | 知识维护 | 原CRUD+文档管理；知识变更后检索一致性 |
| UC-08 | 管理员/权限 | 原业务复用；不接管通用用户管理 |
| UC-09 | 收藏/反馈 | 原接口兼容与长文本；FR-INT-03、AC-07 |

T §3.9实际是“验证与覆盖说明”，未提供逐FR矩阵；本方案A1/A2及H补齐追踪，但不能宣称原文已有详细矩阵。

## B 乔特开发任务及协作边界

| 任务 | 乔特主责 | 其他成员配合与边界 |
|---|---|---|
| 核心框架/技术支持 | 分层编排、核心接口、版本兼容问题定位、分阶段构建方案 | 版本升级只在具体兼容问题必要时评审，不再全面升级现技术栈 |
| M1 | FAQ/模板/文档召回、Evidence、充分性、模型接口/Mock、后续供应商适配 | 丁清超管理页面/联调；张睿鑫审核角色和公共响应；真实API等待U后续安排 |
| 向量技术 | 评估存储/embedding/召回方案；定义ChunkIndex边界和召回评价 | 产品、部署、embedding凭据、额外依赖先确认；词法结果不得称真实向量结果 |
| 文档后端（待确认扩展） | 上传验证、解析编排、切片、版本启停、检索和配置接口 | 丁清超四类页面；解析依赖与文件限制需确认 |
| M2 | 会话状态、上下文窗口、改写、消息事务及历史适配 | 丁清超历史模块和界面；张睿鑫归属校验与安全回归；不替换其认证实现 |
| M3 | Neo4j参数化查询、有界路径、真实证据及调试接口 | 丁清超折叠展示/图组件；张睿鑫管理员调试权限 |
| M4 | 模型/检索/图谱异常、有限重试、证据门禁、fallback和技术日志 | 张睿鑫公共异常/鉴权失败处理；丁清超提示与故障测试 |
| 新表和配置 | 核心数据设计、增量迁移设计、调用配置与开关 | 三人评审共享字段与迁移；本阶段不写或执行SQL |
| 通用业务 | 复用原登录、注册、用户、角色、题库维护 | 张睿鑫继续基础后端；丁清超题库管理、前端与测试；乔特只做核心集成必要调整 |
| 测试/文档 | 核心单测、可复现故障、接口和设计输入 | 丁清超主责测试脚本/报告和全文整合，张睿鑫用例/类图、安全；三人共同验收 |

R §7与附录B支持上述核心/基础/前端分层协作；2026-11-30分工.docx另有“M1乔特、M2/M4张睿鑫、M3丁清超”的新划分。本次U已明确乔特覆盖四模块，故不按文档自动转移任务。若团队最终采用模块分工，本方案中的服务接口仍可直接作为交接边界。

## C 后端架构设计

### C1 分层与调用

延续单Spring Boot、MyBatis XML、统一Neo4j Driver。增加按职责命名的类，不把SQL、文档解析、模型协议和会话事务继续放进WeChatReplyService。

| 层 | 责任 | 禁止承担 |
|---|---|---|
| Controller | HTTP参数/可信身份/角色入口，调用服务，转换公共响应 | SQL、Cypher、模型重试、业务事实拼接 |
| QaService | 取配置快照→输入/会话→上下文→检索→证据门禁→DIRECT/生成/fallback→保存→响应 | 供应商协议、文件解码 |
| RetrievalService | 主线聚合FAQ、模板、图谱，文档切片仅在扩展获准后接入；去重排序及数量控制；保留每源OK/EMPTY/FAILED/DISABLED | 模型自由回答、用户认证 |
| SessionService | 建立/关闭/reset、JWT归属、有限上下文、原问题/改写/问答保存、并发状态 | 复用别的用户/会话历史、把客户端role=assistant当可信回答 |
| GraphEvidenceService | 读现有图谱，实体消歧、有界关系/路径、构建真实三元组 | 修改知识图谱、执行任意用户Cypher |
| ModelClient | 服务商无关generate(ModelRequest)→ModelResult；Mock或后续适配器 | 知识召回、决定用户权限、吞异常冒充成功 |
| ReliabilityService | 失败分类、重试资格/预算、依据检查、选择传统fallback、状态 | 绕开用户401/403、无界递归调用QaService |
| RagDocumentService（待确认扩展） | 文档生命周期、解析/切片/启停/删除、版本切换 | 独立文档平台、批量爬虫、解析建图 |
| QaConfigService | 主线读取受控参数；动态扩展获准后版本化、校验、授权保存/读取 | 把Key放数据库/返回前端 |
| DAO/Mapper | 参数化MySQL查询、分页与事务写入 | 业务回退；Neo4j由专用查询类/服务访问 |
| Entity/DTO/Config | 持久化对象/接口契约/静态部署参数各自分离 | 将数据库密码或模型凭据序列化返回 |

调用方向：

```mermaid
flowchart TD
  C[QaController] --> Q[QaService]
  Q --> S[SessionService]
  Q --> R[RetrievalService]
  R --> F[现有FAQ和模板Mapper]
  R --> G[GraphEvidenceService]
  R -. 扩展确认后 .-> D[RagDocumentService与ChunkIndex]
  Q --> P[ReliabilityService]
  Q --> M[ModelClient]
  M --> K[MockModelClient或后续真实适配器]
  P --> R
  Q --> W[消息和证据事务保存]
  Q --> L[调用事件与分段耗时]
```

P回退复用已经得到的可用检索结果，必要时调用有界传统检索方法；不会回调统一问答入口，不重复触发模型或重复保存。

### C2 统一证据与结果

Evidence拟含 evidenceId、sourceType、sourceId、content、score、retrievalMethod、sourceVersion、retrievedAt；文档另含docId/chunkId和位置；图谱另含subjectId/subject/relationType/relationName/objectId/object及有序path。sourceId由后端从真实记录构造，模型只能引用允许列表。score是召回分数，禁止显示成事实正确概率。模板id现为question外键；首版sourceId用questionId+模板内容指纹区分多模板，保留实际模板快照，不虚构独立模板主键。

图谱节点优先使用bid；存量bid是否齐全待检查。Neo4j关系没有现成业务主键，首版可记录实际关系elementId、端点bid和关系属性作当前实例定位，明确elementId不是跨备份永久ID。缺bid的证据不得造一个MySQL ID。先审计再确定存量修复脚本，不能执行原allEntity全量同步替代迁移。

结果规范优先R §6：status=SUCCESS/INSUFFICIENT/ERROR，answerMode=GENERATED/DIRECT/FALLBACK；T的五种语义用resultType=NORMAL/DIRECT/FALLBACK/INSUFFICIENT/ERROR映射。这是拟议兼容解决方案，需冻结一个规范而非同一字段混用两套枚举。evidence为规范字段；traceSource只由它映射，不维护第二套来源。traceEnable=false可以隐藏用户可视解释，仍保留后端证据核验与审计。

### C3 模型接口与Mock

U明确不接真实阿里云API，不填模型名、URL或Key。拟新增ModelClient接口和MockModelClient；Mock仅在显式测试模式可选，固定成功内容来自测试输入的真实Evidence，另可模拟超时、429、服务端错误、鉴权失败、空响应与非法结构，不编造知识来源。Mock响应和日志必须有modelMode=MOCK；普通运行默认真实模型关闭，使用传统答案或明确LLM_DISABLED，不悄悄使用Mock冒充生产模型。

后续AliyunModelClient等名称也只在确定协议后再定，不提前创建供应商类。统一接口屏蔽协议差异；仅同一协议的服务端点可靠配置切换，不承诺任意供应商仅改URL即兼容。

配置设计（只是字段规范，不是现有配置文件改动）：

| 配置 | 来源与生效 | 规则 |
|---|---|---|
| LLM_ENABLED | 环境开关作为允许上限；后台非敏感运行开关可再关闭 | 默认false；后台不能突破部署禁用 |
| LLM_ADAPTER | 后端部署配置，占位“<待确认协议>” | 当前只设计mock/disabled；真实协议未定 |
| LLM_BASE_URL | 环境变量“<待确认服务地址>” | 不虚构地址；受控HTTPS端点及主机校验，防止配置触发任意网络访问 |
| LLM_MODEL | 环境变量“<待确认模型名称>” | 未确定不填写产品名 |
| LLM_API_KEY | 环境变量“<通过环境变量提供>” | 只存在后端，不在DB/GET配置/前端回显；日志禁止输出 |
| connectTimeoutMs/readTimeoutMs/callBudgetMs | 部署默认+后台受控超时策略 | 正整数、上下界校验；每次请求开始固定快照 |
| maxRetries | 运行策略 | 默认至多1次暂时故障重试；上游401/403与坏参数不重试；重试+等待不能突破总预算 |
| rag/dialog/graphTrace/fallback开关 | qa_module_config | 保存提交后下一新请求生效，不靠重启；已有请求固定旧版本 |

环境变量本身不会自动热刷新。若确认T动态后台扩展，热更新先覆盖模块开关、窗口、topK、超时和降级链；密钥轮换需重启或另行确认受控密钥刷新机制。后端现有@Value并不提供动态配置能力。

### C4 文档与向量矛盾的最小实现

明确功能：文档上传/管理/启停/预览/重切片、参数、片段召回、知识来源、统计。可扩展要求：可换向量库/解析器、摘要压缩、多种解释格式。技术选型：向量产品、embedding模型、PDF/DOCX解析库、部署方式均未选。

若确认文档扩展，建议首个实现用现有MySQL持久化文档与切片，HanLP/词法相关性召回接统一RetrievalService，有限候选评分后TopK；FAQ和模板、Neo4j仍工作。ChunkIndex提供upsert/remove/retrieve边界，首个实现命名MySqlLexicalChunkIndex，明确它不是向量检索。TXT可用JDK处理；DOCX/PDF仍需评审最小解析依赖（是否本地已有传递依赖不能当作已批准直接使用），不安装任何组件。

这保留文档检索功能且不建设独立向量平台，但属于对T §6.6“向量数据存储于向量数据库”的拟议澄清。若验收要求实际语义向量召回，则该项在选定embedding与存储前为BLOCKED，不能用词法/Mock冒充完成。可进一步评估现有Neo4j能力或轻量组件，但本方案不选择具体产品、不宣称MySQL有现成向量能力、不引入大型平台。需用户明确“首版词法片段召回是否接受”和“真实向量是否硬性交付”。

文档按单文件受控入库；启用仅在解析与新版本切片完整成功后生效。失败保留旧活动版本并记录状态；禁用/逻辑删除在下一检索立即排除；重切片以新generation构建，切换活动版本的事务提交后旧切片不再参与。切片参数变更不会谎称已处理旧文档。若后续外部向量索引接入，需有幂等删除、版本过滤与重试记录，数据库事务不能保证外部索引原子性。

### C5 会话和故障状态规则

会话ACTIVE/CLOSED，reset通过context_start_seq前移，历史不删除；close拒绝向旧会话继续提问并提示创建新会话（409），历史仍允许本人读取。多轮关闭时仍可保存历史，但本次按单轮、不读上下文。超过maxTurns/maxChars从最旧完整轮次开始裁剪；明确问题优先，指代不唯一请求澄清。

requestId标识一轮。短事务为会话领取pending_request_id、预留turn_seq并写用户消息，释放DB事务后才检索/调用模型；完成时第二短事务写assistant+evidence、结束pending。相同requestId重放完整结果；处理中返回409；同会话另一个并发请求返回409，跨会话不阻塞。reset/close与完成写入须检查session version/context边界，关闭后的在途请求可以保存已发生历史但不能重新激活上下文。进程中断遗留pending按有期限规则标记失败，客户端可用同requestId查询，避免静默永远锁住。具体期限、客户端重发规则需联调冻结。

用户JWT401/权限403直接退出，不进入模型降级。检索源EMPTY与FAILED分别记录；全部失败为503，不称“知识库无答案”。模型失败有标准本地答案则FALLBACK，否则明确不可回答/上游不可用。fallback关掉只禁止自动选替代答案，仍必须超时、结构检查、脱敏和明确错误。图谱解释关闭不自动关闭原传统图谱问答；RAG关闭不阻断传统链路；未用模型的直接命中为DIRECT而非FALLBACK。

若上下文读取故障但身份/归属已确认，按单轮继续并返回CONTEXT_UNAVAILABLE提示；若归属无法确认，拒绝会话操作，不能以降级绕过。若历史持久化失败，返回明确PERSISTENCE_FAILED和未保存状态，不能声称完整成功保存；可保留安全的临时答案显示，重试只补保存、不得再次无界调用模型。


## D 文件修改清单

本节为未来实施清单，本轮未创建这些源码。J = `backend/src/main/java/com/example/springboot/`，X = `backend/src/main/resources/mapper/`，Test = `backend/src/test/java/com/example/springboot/`。J/X/Test 后的每个文件名构成完整仓库相对路径。现有文件以S索引定位；所有“拟新增”类/方法均是设计名称，不能当作当前实现。

### D1 需要修改的现有文件

| 文件 | 已存在类方法及最小修改 | 对应需求/责任 |
|---|---|---|
| J/controller/WeChatReplyController.java | apart()保留text→字符串；适配传统编排；不对旧客户自动双写历史 | RAG、REL、INT、BASE；乔特 |
| J/service/WeChatReplyService.java | apart/que/queOne/interrogativeQue/queTwo/queThree/addSearch；修null、非法模板和故障阻断；逐步返回可核验检索材料；旧公开方法保留适配 | T:RAG02/03、REL03；R:RAG02/03、REL03 |
| J/dao/WeChatReplyMapper.java | findQue/findQueTemp保留；拟加有效FAQ精确/候选查询，带LIMIT | RAG02、INT04 |
| X/WeChatReplyMapper.xml | 同步参数化SQL；新增查询不把DML继续写成select | 同上；不全仓重排XML |
| J/controller/WeChatChattingController.java | wechatChatting/clearHistory适配新旧历史；addChatting保留旧调用但不作为可信assistant输入 | R:CTX05、T:INT03 |
| J/service/WeChatChattingService.java | wechatChatting/clearHistory聚合旧记录和新消息、清除语义联动；不伪配旧问答 | R:CTX04/05、BASE |
| J/dao/WeChatChattingMapper.java | 原方法保留；补稳定旧历史查询/分页必要支持 | CTX/INT03，丁清超联调 |
| X/WeChatChattingMapper.xml | 当前WHERE phone无ORDER BY；旧同秒记录无稳定ID，不能假称可还原原顺序 | 同上，新增记录以新表顺序为准 |
| J/service/WeChatCollectibleService.java | getCollectible/addCollectible/removeCollectible验证长文本兼容；仅必要时带可选messageId，不改旧匹配语义 | INT03，张睿鑫审核归属 |
| J/security/SecurityConfig.java | securityFilterChain登记新方法/路由角色；不放开internal；具体改动由张睿鑫协作审核 | FR-ACC、R:CTX05 |
| backend/src/main/resources/application.yml | 后续仅添加供应商无关静态字段占位；现有DB配置不动 | R:RAG05；U模型安排 |
| .env.example | 后续加空/占位模型变量说明；不填虚构端点、模型和Key | R:RAG05 |
| docs/API_PERMISSION_MATRIX.md | 后续协作添加新API角色与内部服务边界，合并当前未提交修改，不覆盖 | FR-ACC |
| docs/TEAM_SETUP_GUIDE.md、README.md | 后续补Mock/真实测试分离和迁移操作说明；此阶段不编辑 | R §8–10，BASE |

`Chatting.java`首选不变，新消息建独立表和DTO；只有旧历史兼容接口经确认需要新增可空字段时才扩展，不把speaker原值批量改成user/assistant。收藏Mapper/XML若SQL仍按原字段存取且仅DDL扩宽，则无需为“看起来完整”无端改动。Neo4jService管理CRUD首版不改造；新增图谱读取通过GraphEvidenceService复用Driver，若存量bid问题确实阻断再单独评审修复。

### D2 主计划拟新增文件

| 拟新增文件 | 拟议类方法及作用 | 对应需求 |
|---|---|---|
| J/controller/QaController.java | ask()；唯一新问答HTTP入口 | R:RAG06、R:REL05、T:INT01 |
| J/controller/ConversationController.java | create/history/reset/close；本人会话资源 | R:CTX01–06 |
| J/service/QaService.java | ask()；统一业务编排，不含协议解析 | INT01、R四模块 |
| J/service/RetrievalService.java | retrieve()；聚合旧知识、状态和证据排序 | R:RAG02/03 |
| J/service/GraphEvidenceService.java | retrieve()/resolveEntities()；参数化且有限图谱查询 | R:KG01/02/03/05 |
| J/service/SessionService.java | create/readContext/saveTurn/reset/close；短事务与会话边界 | R:CTX01–06 |
| J/service/ReliabilityService.java | classifyFailure/selectFallback/checkEvidence；超时预算、有限重试策略 | R:REL01–06 |
| J/service/QaConfigService.java | snapshot()；读取受控运行参数；主计划先静态配置，动态保存等扩展冻结 | R:RAG05/CTX06；T §4.4待确认 |
| J/model/ModelClient.java | generate(ModelRequest)接口，供应商无关 | R:RAG04/05，U |
| J/model/MockModelClient.java | 显式测试用、可控成功/故障、标注MOCK | U、R §10 |
| J/config/ModelProperties.java | 部署参数，不对外序列化Key | R:RAG05 |
| J/dto/QaRequest.java | sessionId/question/isVoice/requestId；userId仅一致性校验 | R:RAG01、R:CTX05 |
| J/dto/QaResponse.java | answer/evidence/answerMode/status/conversationId及降级、安全错误码 | R:RAG06/REL05 |
| J/dto/Evidence.java | 统一FAQ/模板/图谱证据，可嵌套三元组 | R:RAG03、R:KG03 |
| J/dto/RetrievalResult.java | 候选、直接答案、分源OK/EMPTY/FAILED及耗时 | R:RAG02、R:REL04 |
| J/model/ModelRequest.java | 系统指令/问题/有限上下文/证据分离 | R:RAG04/05 |
| J/model/ModelResult.java | 文本、允许引用、模型模式与供应商错误分类 | R:REL01/02 |
| J/dto/ConversationRequest.java | 会话操作与分页参数；不信任owner | R:CTX01/04/05 |
| J/dto/ConversationMessageView.java | 原文、回答、顺序、状态、历史证据快照 | R:CTX05、INT03 |
| J/entity/QaSession.java | E中会话行 | R:CTX |
| J/entity/QaMessage.java | E中独立消息行 | R:CTX05 |
| J/entity/AnswerEvidence.java | 回答证据快照持久化 | R:RAG06、KG05 |
| J/entity/ModelCallEvent.java | 最小调用日志，非全文对话仓库 | R:REL06 |
| J/dao/QaSessionMapper.java | 本人会话查询/版本检查/状态更新 | R:CTX |
| J/dao/QaMessageMapper.java | 顺序消息、最近完整轮次和幂等 | R:CTX |
| J/dao/AnswerEvidenceMapper.java | 消息证据批量存取 | R:RAG06、KG05 |
| J/dao/ModelCallEventMapper.java | 脱敏调用事件存取 | R:REL06 |
| X/QaSessionMapper.xml | 与同名DAO逐项一致 | 同上 |
| X/QaMessageMapper.xml | 与同名DAO逐项一致 | 同上 |
| X/AnswerEvidenceMapper.xml | 与同名DAO逐项一致 | 同上 |
| X/ModelCallEventMapper.xml | 与同名DAO逐项一致 | 同上 |
| Test/service/QaServiceTest.java | DIRECT/生成/低证据/降级/保存分支 | RAG/REL/INT |
| Test/service/RetrievalServiceTest.java | 有效知识、模板、来源、源故障区分 | RAG/INT |
| Test/service/SessionServiceTest.java | 归属、窗口/reset/close/并发与幂等 | CTX |
| Test/service/GraphEvidenceServiceTest.java | 真实结果映射、方向/限制/伪造引用 | KG |
| Test/model/MockModelClientTest.java | Mock契约与故障不被标真实API | U |
| Test/integration/QaFlowIntegrationTest.java | MySQL/Neo4j/权限/旧接口与迁移副本 | R §10 |
| database/migrations/001_qa_core_up.sql | 未来增量创建会话/消息/证据/最小事件；本轮不创建 | CTX/REL |
| database/migrations/001_qa_core_precheck.sql | 未来只读前检、索引与数据分布 | U数据库约束 |
| docs/QA_MIGRATION_GUIDE.md | 未来备份、执行/验证、应用回退、保留扩展表数据 | U数据库约束 |

公共响应类/全局异常处理器不假称已存在，也不由乔特重复实现；名称由张睿鑫确认。新增DTO先适配其接口，不擅自创建第二套全局Result/ExceptionHandler。

### D3 待确认扩展文件和前端协作文件

下列仅在确认T扩展纳入首版后创建；当前保留设计，不默认实施。

| 拟新增文件 | 用途及对应T要求 |
|---|---|
| J/controller/RagDocumentController.java | upload/list/delete/preview/rechunk/status；PLAN-DOC |
| J/controller/QaAdminController.java | 图谱debug、超管会话详情/关闭、统计；PLAN-CTX-ADMIN/GRAPH-ADMIN/HOME |
| J/controller/QaConfigController.java | 各模块config读写和超管降级策略；T §4.4、§6 |
| J/controller/ModelLogController.java | 超管脱敏技术日志分页；PLAN-REL-ADMIN |
| J/service/RagDocumentService.java | 解析编排与文档版本/启停；PLAN-DOC |
| J/retrieval/DocumentParser.java | 解析契约；每种类型独立明确支持状态 |
| J/retrieval/TxtDocumentParser.java | JDK UTF-8文本解析；不假称PDF/DOCX已支持 |
| J/retrieval/PdfDocumentParser.java | PDF解析，依赖批准后实现 |
| J/retrieval/DocxDocumentParser.java | DOCX解析，依赖批准后实现 |
| J/retrieval/ChunkIndex.java | 分片upsert/remove/retrieve扩展契约，非具体向量产品 |
| J/retrieval/MySqlLexicalChunkIndex.java | 首版词法候选召回；需批准替代T向量存储表述 |
| J/entity/RagDocument.java | 文档主表 |
| J/entity/RagChunk.java | 版本切片 |
| J/entity/QaModuleConfig.java | 非敏感运行配置 |
| J/entity/QaRequestEvent.java | 支持不调用LLM的DIRECT/RAG/图谱统计 |
| J/dao/RagDocumentMapper.java、X/RagDocumentMapper.xml | 文档生命周期SQL，各一文件 |
| J/dao/RagChunkMapper.java、X/RagChunkMapper.xml | 当前有效版本切片SQL，各一文件 |
| J/dao/QaModuleConfigMapper.java、X/QaModuleConfigMapper.xml | 版本化非敏感配置SQL，各一文件 |
| J/dao/QaRequestEventMapper.java、X/QaRequestEventMapper.xml | 日期/类型统计SQL，各一文件 |
| J/dto/RagDocumentRequest.java、J/dto/RagDocumentView.java | 上传参数/安全预览分页对象，各一文件 |
| J/dto/QaModuleConfigRequest.java、J/dto/ModelLogView.java | 配置入参与脱敏日志对象，各一文件 |
| database/migrations/002_qa_document_admin_up.sql | 未来扩展DDL；仅评审后生成 |

下列由丁清超主责，乔特提供数据契约，不擅自改动：`web/src/components/page/Dashboard.vue`、`web/src/router/index.js`、`web/src/components/common/Sidebar.vue`；拟新增`RagManage.vue`、`ConversationManage.vue`、`GraphQaDebug.vue`、`ModelReliability.vue`四页面；`miniprogram/pages/home/home.js/home.wxml/home.wxss`、`pages/history/history.js/history.wxml`、`pages/simplequestion/simplequestion.js/simplequestion.wxml`、`utils/request.js`。GraphView.vue先复用而非重写。

### D4 不得擅改范围

本轮除本方案外所有文件均不可改。后续也不因本任务重写登录/注册、JwtService、密码策略、用户/管理员管理、基础题库CRUD、短信、语音、全局路由/请求封装；必要共享修改先明确协作。不得改真实.env、数据库密码、现有数据库.sql含义，不重初始化数据库，不删除旧接口、旧表和旧数据，不全仓格式化，不先改pom/package锁文件。当前已有未提交的README、WebLoginController、WebLoginService、API_PERMISSION_MATRIX、Header.vue、Login.vue及STARTUP_CHECKLIST.md全部保留，不能用覆盖写“恢复干净”。


## E 数据库设计和迁移方案

### E1 复用决策

依据S11，实际库尚未连接检查。既有11表：chatting、entity、entity_relation、feedback_users、log、question、question_template、search_time、user_collectible、web_user、wechat_users。用户主键是wechat_users.phone，系统不存在已确认的数值userId；本方案API userId对应可信phone，管理员account不能混入同一外键。字段“user_id”只是映射名，不擅自改变用户身份体系。

FAQ/模板、实体/关系、用户/权限与收藏/反馈直接复用。chatting无主键、无session、无轮次，旧speaker为customer/server，且客户端可自行提交。把它直接作为可信上下文会混淆新旧消息和来源，因此**保留chatting作为旧历史，新建qa_session、qa_message**；不是再建一套用户管理。新会话消息只在新表存一次，旧历史接口通过服务适配合并展示，不再同步双写chatting。已有旧记录不自动推断会话，不用重新调用模型补造旧答案。

R §6.8允许不足时再新增conversation/message；T §6.6的会话表等价映射到qa_message，并以qa_session补足归属、关闭和重置状态。R的conversationId与T的sessionId统一同一UUID值，接口可提供兼容别名，不建两类会话。

旧表必要扩展（需实际长度与索引检查后生成迁移）：

| 表字段 | 当前脚本 | 建议变化及原因 |
|---|---|---|
| user_collectible.question/reply | VARCHAR(60)/VARCHAR(255) | question→VARCHAR(500)、reply→TEXT，兼容拟定最大500字问题和长答案；保留旧文本去重语义 |
| feedback_users.question | VARCHAR(30) | →VARCHAR(500)，反馈完整问题；opinion是否扩展由基础模块负责人确认 |
| search_time.question/reply | VARCHAR(100)/VARCHAR(255) | →VARCHAR(500)/TEXT，仍是热搜记录，不能替代调用日志；现有question索引按实际字符集检查，500×4字节在常见3072上限内，不能假设所有实例配置相同 |
| question/question_template | 原字段和关联 | 首版不改语义；FAQ可加(question,questionStatus)普通索引，前检存在后才新增；不为生成回答覆盖FAQ |
| chatting | 4字段，无主键 | 保持原状；若未来独立治理，不并入本轮强制迁移 |
| log/web_user/wechat_users/entity/entity_relation | 原结构 | 不重建、不改账号标识；图谱bid问题用独立审计/修复计划 |

500字为本方案建议上限，不是需求原文数值；需同前端和验收冻结。实体/模型输出另设长度预算，禁止静默截断已返回给用户的答案再保存。

### E2 主计划新表

所有新表建议InnoDB/utf8mb4；外键关联旧phone时长度、字符集、排序规则必须与实际库精确相同。时间建议DATETIME(3)，时区契约统一Asia/Shanghai并以ISO8601带偏移返回。ID对前端按字符串序列化，避免BIGINT精度问题。

| 表 | 字段类型与主键 | 外键、索引和约束 |
|---|---|---|
| qa_session | session_id CHAR(36) PK；user_id VARCHAR(13) NOT NULL；status VARCHAR(16)；context_start_seq BIGINT默认0；last_turn_seq BIGINT默认0；pending_request_id CHAR(36) NULL；pending_since DATETIME(3) NULL；version BIGINT；create_time/update_time/closed_time DATETIME(3) | FK user_id→wechat_users.phone，ON DELETE RESTRICT；UNIQUE(session_id,user_id)；INDEX(user_id,update_time,session_id)；ACTIVE/CLOSED；pending期限校验在服务处理 |
| qa_message | id BIGINT AUTO_INCREMENT PK；session_id CHAR(36)、user_id VARCHAR(13) NOT NULL；request_id CHAR(36)；turn_seq BIGINT；role VARCHAR(16)；content MEDIUMTEXT；resolved_question TEXT NULL；status/answer_mode VARCHAR(24) NULL；model_mode VARCHAR(16) NULL；create_time DATETIME(3) | 复合FK(session_id,user_id)→qa_session；UNIQUE(session_id,request_id,role)和UNIQUE(session_id,turn_seq,role)；INDEX(session_id,turn_seq,id)；role限定user/assistant；序列先turn_seq后角色 |
| answer_evidence | id BIGINT AUTO_INCREMENT PK；message_id BIGINT NOT NULL；evidence_key VARCHAR(128)；source_type VARCHAR(32)；source_id VARCHAR(255)；snapshot JSON；retrieved_at DATETIME(3) | FK message_id→qa_message.id，RESTRICT；UNIQUE(message_id,evidence_key)；仅assistant绑定；snapshot含实际使用内容/图谱路径/版本，非任意查询所有候选 |
| model_call_event | event_id BIGINT AUTO_INCREMENT PK；request_id CHAR(36)；user_id VARCHAR(13) NULL；session_id CHAR(36) NULL；operator_account VARCHAR(20) NULL；model_mode VARCHAR(16)；call_status VARCHAR(24)；error_type VARCHAR(48) NULL；safe_error_msg VARCHAR(255) NULL；attempts INT；duration_ms BIGINT；is_degrade TINYINT；degrade_chain VARCHAR(128) NULL；call_time DATETIME(3) | FK user_id→wechat_users；FK operator_account→web_user；session存在时以(session_id,user_id)复合FK关联qa_session，调试事件session_id为空；INDEX(call_time,event_id)、(user_id,call_time)、(session_id,call_time)、(is_degrade,call_time)；不默认存问题/模型全文；用户删除/历史清除保留与匿名化规则待确认 |

主计划4张表足以满足R的会话、消息、证据和最小技术事件。R将后两者列为可选，但本方案为真实证据回放和M4可验证性建议实施。T的model_call_log字段名可在API中映射，不要求为命名再创建重复日志表。事件中的user_id是受限隐私信息，只向授权角色显示，不输出至普通运行日志。

历史展示证据为“当时回答快照”，不是当前有效事实。新问答必须重新检索现行知识；历史页面清晰标注时间和快照，不能因知识删除而伪称历史从未使用该记录。用户主动清除历史时，明确清理qa_message及answer_evidence、相关会话上下文；技术事件按脱敏和留存策略独立处理，不使用级联误删审计。

### E3 待确认文档和后台扩展表

| 表 | 字段设计 | 关联与索引 |
|---|---|---|
| rag_document | doc_id BIGINT PK；doc_name VARCHAR(255)；doc_desc VARCHAR(1000) NULL；media_type VARCHAR(64)；content_hash CHAR(64)；storage_key VARCHAR(255) NULL；origin_content MEDIUMTEXT；status TINYINT（沿T的0禁用/1启用）；process_status VARCHAR(24)；active_generation INT；chunk_count INT；uploaded_by VARCHAR(20)；create_time/update_time/deleted_at DATETIME(3) | FK uploaded_by→web_user.account；INDEX(status,deleted_at,create_time,doc_id)；name模糊contains不能承诺B树索引加速；hash为普通索引、非未经需求确认的去重拒绝约束 |
| rag_chunk | chunk_id BIGINT PK；doc_id BIGINT；generation INT；chunk_no INT；content TEXT；start_offset/end_offset INT；page_no INT NULL；content_hash CHAR(64)；create_time DATETIME(3) | FK doc_id→rag_document，RESTRICT；UNIQUE(doc_id,generation,chunk_no)；INDEX(doc_id,generation)；检索必须关联启用、未删除、active_generation的文档 |
| qa_module_config | module_key VARCHAR(32) PK；config_json JSON；version BIGINT；updated_by VARCHAR(20)；update_time DATETIME(3) | FK updated_by→web_user；乐观版本检查409；只存非敏感参数，不存Key/DB密码/JWT secret |
| qa_request_event | id BIGINT PK；request_id CHAR(36) UNIQUE；session_id CHAR(36) NULL；user_id VARCHAR(13) NULL；actor_type VARCHAR(16)；status/answer_mode VARCHAR(24)；rag_used/graph_used/degraded TINYINT；retrieved_count/doc_hit_count INT；context_read_ms/context_write_ms/retrieval_ms/graph_ms/llm_ms/total_ms BIGINT；config_version BIGINT；created_at DATETIME(3) | 可空FK与角色分离；INDEX(created_at,id)、(session_id,created_at)、(status,created_at)；不含完整问题/回答，用于DIRECT也可统计，不混淆模型调用次数 |

文档逻辑删除立即退出检索；切片物理清理与原文件清理由评审确定，必须保留已存历史证据快照。若选择真正向量索引，其向量、维度、embedding模型版本、docId/chunkId/generation关联及删除策略在选型后补充，不提前编造数据库表或把向量存储状态写成已实现。

### E4 增量迁移流程

本阶段只设计，不生成可执行SQL或连接现库。未来脚本拆分前检、扩展、验证；每脚本记录版本和checksum，先查information_schema与已有迁移记录，不假设MySQL支持任意ADD COLUMN IF NOT EXISTS语法，也不能只用CREATE IF NOT EXISTS掩盖结构不匹配。

1. 前检：SHOW CREATE TABLE/索引/字符集/版本；计数、最大字符长度、空值、孤儿外键、模板重复/非法权重；Neo4j业务bid缺失、重复及计数器与MySQL ID对应。只在明确授权的后续阶段执行。
2. 备份：保留MySQL结构+数据的一致性备份及可恢复位置；记录行数和校验摘要；Neo4j按实际部署支持方式备份/导出并验证恢复。备份文件不提交Git，口令不进命令日志。
3. 演练：恢复到隔离副本，执行增量脚本和迁移验证，再做旧接口和新表业务回归。新建表不回填虚构历史会话，旧11表行数与关键内容必须保持。
4. 发布：确认维护窗口、存储和DDL锁影响；先扩展schema、再部署兼容应用、最后启用模块。MySQL DDL存在隐式提交，不能承诺一次事务整体回滚。
5. 验证：外键/索引、既有行数与内容、旧登录/知识/历史/收藏/反馈、权限隔离、新消息顺序和新表幂等写入。
6. 回退：先关闭新模块并回退兼容应用；保留新表和新增历史，不默认DROP或缩字段。若需恢复旧备份，必须先导出备份后新数据并有恢复合并方案；字段缩短必须先验证无超长值。优先前向修复，不清库替代回滚。
7. 说明：提供前提、命令模板、实际执行版本/耗时、结果、恢复演练和失败处理记录；未执行一律NOT_TESTED。

## F API 接口设计

### F1 路径和统一契约

以R为主：首版规范问答入口R §6.4的`POST /api/qa/ask`；T要求的`POST /api/qa/llm/ask`保留透明别名设计，映射同一个QaService，不维护两套业务。R使用conversationId，T使用sessionId：外部可兼容接收两个名字，二者同时提供且不同返回400，响应两者值相同；内部统一session_id。question为主字段，旧/apart继续text。

**现有/api代理冲突**：S13剥离/api，Spring现有旧接口不带/api。建议新后端Controller也不带/api，规范“外部/API网关URL”带/api。Web通过Vite访问/api/qa/ask→后端/qa/ask；小程序当前baseUrl直连8081，新增调用baseUrl+'/qa/ask'（T别名为'/qa/llm/ask'）；旧'/apart'不变。正式反代采用同一剥离规则。需在接口文档列外部URL与直连URL，不把两者混为一谈，不设置全局context-path破坏旧接口。若团队要求后端也接受字面/api，可增有限映射别名并测试，不能无规划同时映射所有路由。

R建议code/message/data，T为code/msg/data。主契约采用R的message；如T前端尚需msg可兼容提供相同值且标记别名。具体公共响应类和异常序列化由张睿鑫确认，旧接口不强制套新Envelope。

角色：W=ROLE_WECHAT_USER，A=ROLE_ADMIN（超管也有），S=ROLE_SUPER_ADMIN，I=服务内部Java调用，无公网映射。普通用户userId参数可不传；传则与AuthContext.requireSelf一致性校验，不能决定owner。所有session/message/evidence读取先验证归属；管理员后台监控使用独立S端点，不能通过普通用户history加userId参数绕权。

主请求设计：

```json
{
  "conversationId": "<本人会话ID>",
  "question": "<当前问题>",
  "isVoice": false,
  "requestId": "<客户端为本轮生成的唯一ID>"
}
```

响应结构字段定义（占位符不是实际业务结果）：

```json
{
  "code": 200,
  "message": "<安全提示>",
  "data": {
    "conversationId": "<会话ID>",
    "sessionId": "<兼容别名，与conversationId相同>",
    "requestId": "<本轮ID>",
    "answerId": "<消息ID字符串>",
    "answer": "<实际回答或明确提示>",
    "answerMode": "<DIRECT|GENERATED|FALLBACK，未产出答案时可为空>",
    "status": "<SUCCESS|INSUFFICIENT|ERROR>",
    "resultType": "<NORMAL|DIRECT|FALLBACK|INSUFFICIENT|ERROR>",
    "evidence": [],
    "traceEnable": true,
    "traceSource": [],
    "degradeStatus": false,
    "degradeType": "<实际回退链路或空>",
    "degradeReason": "<安全原因或空>",
    "errorCode": "<稳定错误码或空>",
    "modelMode": "<DISABLED|NOT_CALLED|MOCK|REAL>",
    "historySaved": true
  }
}
```

按R §6.6/6.7，status冻结建议SUCCESS/INSUFFICIENT/ERROR；T所需5类结果放resultType，answerMode区分DIRECT/GENERATED/FALLBACK。R FR-REL-05正文自身也混列5类状态，与其§6分字段示例有差异，统一按这里解释，待确认。traceSource由evidence投影；不使用图谱时无三元组；status=INSUFFICIENT不能answerMode=GENERATED冒充生成成功。真正mock调用modelMode=MOCK，模型关闭则为DISABLED；模型已配置但直接知识回答未调用模型则为NOT_CALLED，不能把DIRECT统计成模型成功。

### F2 R主计划API与T兼容

表中URL为外部约定；后端直连按F1去/api。除已存在/apart等外，均为拟新增。

| URL | 方法 | 参数/返回data | 权限与异常 |
|---|---|---|---|
| /api/conversation | POST | 可空客户端userId一致性声明；返回conversationId、status、createdAt | W；400/401/403 |
| /api/conversation/{id}/messages | GET | cursor/limit（建议默认20、上限100）；返回有序消息、问答状态、evidence快照及nextCursor | W本人；401/403/404 |
| /api/conversation/{id}/reset | POST | requestId可选；返回contextStartSeq/状态；历史保留 | W本人；403/404/409 |
| /api/conversation/{id}/close | POST | R“关闭”在表中与reset合并描述，这里拟补显式close；返回CLOSED | W本人；重复关闭幂等；403/404 |
| /api/qa/ask | POST | 上述统一请求/响应；先创建会话后提问 | W本人；400/401/403/404/409/503 |
| /api/qa/llm/ask | POST | T §6.3.1别名，同一服务；userId仅校验 | W本人，同上 |
| /api/dialog/session/create | POST | T旧草案别名→conversation创建；返回sessionId | W，同上 |
| /api/dialog/session/history | GET | T sessionId/userId→本人历史服务 | W，禁止读他人；新增分页可选 |
| /api/dialog/session/close | POST | T sessionId→同关闭服务 | W本人 |
| /api/dialog/session/reset | POST | T原清单缺reset，补足FR-CTX-03；只重置上下文 | W本人 |
| /api/answers/{answerId}/evidence | GET | R §6.5可选；默认随问答/历史返回即可，无需首版单独端点 | W本人；如创建需403/404 |
| /apart | POST | 现有text→纯字符串；保持传统单轮、成功热搜语义 | W，旧调用兼容；不得自动双写新旧历史 |
| /wechat_chatting、/add_chatting、/clearHistory | POST | 保留现有字段；clearHistory为用户明确清历史，不能被reset替代；新版不再另发add_chatting | W本人；旧形状兼容 |
| /get_collectible、/add_collectible、/remove_collectible、/wechat_feedback | POST | 原有问答文本接口保留；长内容兼容；可选关联messageId须核验本人 | W本人；不改变原归属规则 |

### F3 T全接口及界面补充设计

下列完整保留，但根据用户后续答复**待确认扩展**。内部接口只提供Java服务契约，不因文档写了路径就对外暴露。T未写方法的get/save/list补为GET/POST，属于本方案建议，需接口评审确认。

| T URL/操作 | 方法 | 请求与返回data | 权限/备注 |
|---|---|---|---|
| /api/rag/doc/upload | POST multipart | file、docDesc；返回docId/docName/chunkCount/processStatus | A；未批准解析格式422，过大413，类型415，内容无法解析422 |
| /api/rag/doc/list | GET | pageNum=1/pageSize=10/docName；返回items,total,pageNum,pageSize | A；size上限建议100 |
| /api/rag/doc/delete | POST | docId；逻辑退出检索，返回deleted和索引清理状态 | A；404/409；向量接入后不能只删元数据 |
| /api/rag/config/get | GET | 返回chunkSize/overlap/topK/enabled/version，无Key | A |
| /api/rag/config/save | POST | 完整非敏感配置+version；返回新version、requiresRechunk | A；400/409；next-request生效 |
| /api/rag/internal/retrieve | I，拟Java方法 | query、topK→content/docId/chunkId/score；已有FAQ/KG可有不同sourceType | 无HTTP开放；外部访问默认拒绝 |
| /api/dialog/session/saveMsg | I，拟Java方法 | sessionId、可信owner、role、content、requestId/turnSeq；批量事务保存一轮 | 不让客户端伪造assistant；不开放HTTP |
| /api/dialog/config/get | GET | maxTurns/maxChars/compression/enabled/version | S，符合T页面仅超管 |
| /api/dialog/config/save | POST | 同上；仅TRUNCATE首版；SUMMARY未批准则422 | S；400/409 |
| /api/dialog/session/list | GET | pageNum/pageSize/userId/nickname/startTime/endTime/status | S；返回元数据，不夹带全文 |
| /api/admin/dialog/session/detail | GET | sessionId→有序完整历史分页 | S；T有UI无路径，本方案补；审计访问 |
| /api/admin/dialog/session/close | POST | sessionId→CLOSED | S；T有UI无路径，本方案补；审计 |
| /api/qa/graph/debug | POST | question，无任意用户会话；返回图谱结果/RAG证据/答案/trace及安全查询模板 | A；原始Cypher仅受控模板、参数脱敏，默认不返敏感值；400/503 |
| /api/qa/graphconfig/get | GET | enabled/maxRelations/maxPathLength/fusionStrategy/version | A |
| /api/qa/graphconfig/save | POST | 同上；策略白名单，有界深度 | A；400/409 |
| /api/model/degrade/config/get | GET | timeouts/maxRetries/enabled/chain/retrievalFailurePolicy/version | S；A只读是否允许待确认，首选S |
| /api/model/degrade/config/save | POST | 同上，不接受任意代码/URL；不允许无证据自由生成 | S；400/409 |
| /api/model/log/list | GET | pageNum/pageSize/startTime/endTime/userId/status/isDegrade | S；仅脱敏记录，无Key/完整会话 |
| /api/rag/doc/preview | GET | docId、offset/limit→受限文本预览/版本 | A；补T预览UI缺失API，不暴露服务器路径 |
| /api/rag/doc/rechunk | POST | docId+version→新generation/processStatus | A；补T重切片UI缺失API；409 |
| /api/rag/doc/status | POST | docId/status/version→新状态 | A；补T启停UI缺失API；409 |
| /api/rag/statistics | GET | startTime/endTime→调用/命中文档/未召回次数 | A；补T统计面板缺失API |
| /api/qa/statistics | GET | 区间→RAG、活跃会话、图谱、降级、模型成功率 | A安全聚合；无个人明细；补首页四卡片与监控 |
| 各config重置 | POST同save | 页面先恢复约定默认值，再由save授权提交 | 不增加未经需求需要的独立reset后端 |

### F4 状态与安全规则

| HTTP/错误码建议 | 情况 |
|---|---|
| 200，status=SUCCESS | DIRECT、真实GENERATED、带真实依据FALLBACK；Mock显式标注，不宣称真实生成 |
| 200，status=INSUFFICIENT，INSUFFICIENT_EVIDENCE/AMBIGUOUS_CONTEXT | 检索成功但知识不足/需要澄清；保留正常用户交互 |
| 400 INVALID_ARGUMENT | 错误类型、过长、双会话别名不一致；身份声明与token不一致按403 |
| 401 UNAUTHENTICATED | 用户凭据失效，立即拒绝，不进入降级 |
| 403 FORBIDDEN/RESOURCE_FORBIDDEN | 角色不足或跨用户；不能转单轮继续访问资源 |
| 404 RESOURCE_NOT_FOUND | 资源不存在；跨用户按403，不返回其具体内容 |
| 409 SESSION_CLOSED/TURN_IN_PROGRESS/CONFIG_CONFLICT | 已关闭、并发轮次、乐观配置版本冲突 |
| 413/415/422 | 文件过大/不支持类型/不可解析或未实现策略；绝不假装上传成功 |
| 503 KNOWLEDGE_SOURCE_UNAVAILABLE/MODEL_UNAVAILABLE/CONTEXT_UNAVAILABLE/PERSISTENCE_FAILED | 依赖不可用且无法完成；是否仍提供安全临时答案由historySaved标识，前端不能当正常持久化成功 |
| 500 INTERNAL_ERROR | 未预期内部错误；安全文案，不返堆栈/SQL/内部路径 |

模型服务商401/403表示后端模型配置故障，映射MODEL_AUTH_FAILED并可本地fallback，不返回成用户JWT过期。429/5xx可按策略短重试；最终fallback成功为200，失败为503并带稳定错误码。未知异常交公共异常层；不在每Controller复制不同错误包装。


## G 前后端协作清单

| 前端工作（丁清超主责） | 乔特提供 | 联调要求/张睿鑫配合 |
|---|---|---|
| 小程序聊天气泡、文字/语音发送 | /qa/ask及T别名、Evidence、状态/模式、会话和requestId | 两输入共用一次发送逻辑；禁重复点击；后端已保存不再发add_chatting；错误HTTP不能直接显示成answer |
| 新建/重置/关闭对话 | 创建/历史/reset/close与归属校验 | reset保留历史，close不继续读上下文；客户端携带正确会话，401清登录，403不串账号 |
| 知识来源折叠 | answer绑定FAQ/模板/图谱Evidence；待确认文档来源 | 展示真实sourceId/时间/三元组，空图谱明确提示；不把后台全图当本次证据 |
| 降级轻提示 | answerMode=FALLBACK、degradeReason/resultType | 使用浅色文案，不强制弹窗；DIRECT不误写故障；MOCK必须显著区分 |
| 历史完整一轮与旧历史 | 服务端原回答快照、消息顺序、证据；旧history适配 | 新历史不得重调/apart；旧只有问题的记录标“原记录未保存答案”，主动重新提问另起操作 |
| 收藏/反馈 | 保留旧API及必要字段扩宽 | 长问题/答案完整保存；messageId归属检查；语音提问使用实际voiceResult |
| RAG管理页面（待确认） | F3文档生命周期/预览/配置/统计 | 上传状态失败可见；三格式支持真实情况展示；切片参数修改提示重切片；删除确认 |
| 会话管理页面（待确认） | 超管元数据列表、受审计详情/关闭、配置 | 仅S；前后端两层检查；普通管理员不可看用户全文 |
| 图谱解释配置/调试（待确认） | 有界测试问题检索结果/安全查询模板/来源 | A/S调试不借用别人会话；原始SQL/Cypher敏感值不回显 |
| 可靠性监控页面（待确认） | 日志列表、成功率、策略与统计 | 普通管理员不改降级；S看脱敏全量；分页/筛选，不默认会话全文 |
| 首页四卡片（待确认） | 日期范围聚合统计 | 保留原Dashboard基础卡；空库为0而非报错；确定统计口径 |

统计建议口径：RAG调用=统一链路实际执行增强检索的请求数，按requestId去重；文档命中=存在有效doc候选的请求数，不等于成功生成；未召回=文档检索成功且doc候选为0，不含检索失败；活跃会话=指定区间内至少一轮有效提问的ACTIVE会话数；图谱增强调用=实际执行图谱增强检索的请求数，命中率另记；降级次数=每请求实际采取fallback的次数，重试不重复计数。模型成功率分MOCK/REAL统计，以“逻辑调用最终成功/实际尝试的逻辑调用”为口径，DIRECT/关闭模型不进分母；物理attempt数另记录。以上为待评审定义，不声称需求已有数值口径。

公共协作：张睿鑫提供公共响应、全局异常与新增权限表审核；丁清超维护接口文档和前端字段映射；乔特提供接口行为、Evidence和数据库设计。先确认sessionId/conversationId、status/answerMode、分页、时间格式和长文本上限，再各自开发。这里只列协作文件与契约，没有替其他成员编写前端。

## H 分阶段实施与测试门禁

本轮没有执行以下命令、业务测试或数据库前检。阶段均是未来计划，不提供虚构工期、覆盖率或通过率。每项记录需求版本、FR/AC、代码版本、测试环境/数据、模型模式、预期、实际、证据和缺陷。

| 阶段 | 乔特工作及协作 | 测试方法 | 完成标准 |
|---|---|---|---|
| 1 原问答基线与接口 | 对照当前分支、11表实际结构、Neo4j bid、传统问答顺序、两端URL；与张睿鑫确认权限 | 后续获准启动后，8标准/6改写/6图谱题、空输入、模板非法/无答案、传统未命中；原安全测试和旧收藏/反馈；记录实际库计数和索引 | 基线可复现；已知缺陷可定位；未执行/外部依赖明确；旧接口和环境契约冻结 |
| 2 统一流程与证据 | QaService、DTO、传统适配、状态、真实来源；基本异常门禁先具备 | 先针对现存null/无效模板写失败用例；固定检索结果测试DIRECT/INSUFFICIENT/源失败；鉴权绕过测试；旧/apart字符串回归 | 一入口、无虚构来源、无双写；分源EMPTY/FAILED可区分；AC-R01/R03、T:INT01/02通过 |
| 3 RAG与模型适配 | RetrievalService、ModelClient、Mock、证据门禁、配置占位；评估召回 | 8标准、6改写、4无证据；精确/模板/图谱来源核对；Mock成功/空/坏结构/超时/429；候选排序与数量边界 | Mock链路可演示且标MOCK；真实API=BLOCKED（未选型/无凭据）；无凭据仍有本地答案；不得称真实生成通过 |
| 3E 文档和实际向量扩展（待确认） | 若批准：文档/切片/生命周期/TopK/配置；真实vector须另完成embedding与索引适配 | TXT/PDF/DOCX各正常/损坏/超大；overlap边界、页码/偏移、删除/禁用/重切片故障；人工标注片段召回，记录Recall@K和漏检，不要求未冻结阈值 | 受支持格式真实解析；活跃版本一致；词法≠向量；未批依赖/未实现格式单独BLOCKED；不能用成功Mock上传替代 |
| 4 多轮与状态 | session/message/evidence迁移副本，窗口、补全、reset/close、幂等和保存 | 4组≥2轮追问；同题两会话、两用户交叉；超窗口完整截断；关闭/重置在途请求；同requestId重放、并发、进程中断pending恢复；上下文和保存失败 | AC-C01/C02；无跨用户/会话；历史快照完整；reset不删历史；迁移旧数据保留；不锁事务等待模型 |
| 5 图谱证据接口 | 参数化查询、有界路径、实际三元组；同丁清超对接展示 | 6关系题，方向/同名/不存在/多分支；修改测试关系后新答变化；Neo4j故障；模型伪造sourceId；测试数据仅独立库 | AC-K01/K02；有界、真实、证据与答绑定；用户能展开来源；不重建图谱或越权调试 |
| 6 可靠性与降级 | 完善所有源故障、有限重试、预算、脱敏事件和策略；基础保护此前已随各阶段加入 | 至少6类模型故障；上游401/403不重试，用户JWT401/403不进入服务；各源独立/组合故障；fallback开关；超时总预算；日志注入凭据检查 | AC-F01/F02；成功/低证据/错误可区分，进程不崩；回退内容真实；无密钥/全文泄露；不宣称所有故障都能回答 |
| 7 双端集成与回归 | 前端由丁清超；认证/公共异常张睿鑫；共同迁移/部署/验收 | 微信模拟器完整提问→证据→追问→历史→收藏/反馈；Web已有CRUD权限；T扩展页面若批准逐页验收；Chrome/Edge；固定数据性能平均/P95；真机/语音/短信另记 | R §10及T AC-01–10中适用项有真实记录；旧功能不回退；文档与实际一致；真实API、真机等阻塞保留 |

后续验证命令建议：在backend目录运行`mvn test`与`mvn package`；需已正确导入环境变量，ExampleApplicationTests会加载Spring上下文；ApiSecurityIntegrationTest需已启动后端和环境测试账号，其skip不能当PASS。在web目录运行`npm run build`；这会生成构建产物，所以本阶段不运行。不得用-DskipTests打包结果代替测试通过。

主测试记录分四类：单元/Mock、MySQL+Neo4j集成、真实模型API、双端E2E。Mock不能计入真实调用成功率；真实模型目前标BLOCKED，非“已通过”；尚未执行的单元/集成测试均NOT_TESTED。AC-09构建通过也不能替代AC-01/03/05业务验收。

性能目标以R §4.1为主：本地检索参考≤2s，上下文读写参考≤500ms；固定机器、知识量、窗口长度、并发和冷热状态后再冻结阈值，单独记录LLM网络时间。T的99%/100%作为待确认质量目标，不虚构长期可用率结论。

## I 风险与待确认决策

### I1 需求矛盾和拟议裁决

| 编号 | 冲突来源/事实 | 本方案处理 | 是否阻塞 |
|---|---|---|---|
| DEC-01 版本优先级 | T章节/接口与初始消息吻合；R较新且缩小范围 | 用户已答复“以所附文档为主，冲突项保留待确认”；因此R为主、T完整追踪并将扩展保留 | 版本优先已明确，具体扩展仍待确认 |
| DEC-02 分工 | R §7乔特核心全链；更晚分工.docx将M2/M4与M3转他人 | 服从本次U，乔特覆盖四模块，前端/基础用户/文档测试协作不接管 | 不阻塞规划；团队任务派发前确认 |
| DEC-03 向量技术 | T §2.5不强制、§2.7不建独立平台，对比§4.6/6.6称新增向量库且不在MySQL存向量 | R明确首版轻量，不默认向量库；保留ChunkIndex扩展与T全文功能设计；若要真实向量，须另批embedding/存储 | 不阻塞R主线；阻塞真实向量扩展 |
| DEC-04 文档管理 | T §5.1/6.1要求三格式、切片/管理，R §2.9/5.5降为可选 | 保留PLAN-DOC、E3、F3和阶段3E，不默认删需求或实施；首版是否纳入由用户决定 | 扩展范围/解析依赖待确认 |
| DEC-05 后台四页面和卡片 | T明确强制，R强调非四独立页面首版交付 | 主线用小程序与原图组件；T四页面/统计完整列G，待确认由丁清超实现 | 不阻塞R；前端排期待确认 |
| DEC-06 日志全文 | T §6.4/6.6字段含请求问题、llm_response，对比T §4.2/4.3和R默认不存全文 | 采用R最小model_call_event；T接口不返回全文，只安全摘要；如课程强制全文须明示授权、脱敏/期限和访问审计 | 隐私方案优先，全文功能不默认开启 |
| DEC-07 无证据生成 | T §4.2允许RAG故障直接调用模型，和T FR-RAG04/REL01、R证据优先冲突 | 以R和真实性规则为主：无依据不生成确定事实；源故障可用其他真实来源或明确错误 | 已给安全裁决，不启用无依据策略 |
| DEC-08 状态枚举 | R FR-REL05混列5类，R §6要求status3类+answerMode3类；T5类 | 主字段按R §6，另resultType映射T五类；不可同字段混用 | API冻结时确认 |
| DEC-09 会话接口/字段 | R conversationId+/conversation，T sessionId+/dialog；T无reset且close描述接近reset | 同一内部session_id，主接口按R，T别名受控；close与reset分开，均保留历史 | API联调前确认别名保留范围 |
| DEC-10 内部接口 | T给internal/retrieve、saveMsg URL但标内部 | 只Java调用，不暴露HTTP；客户端无权伪造assistant消息 | 安全边界已明确 |
| DEC-11 管理员看会话 | T用户只本人、后台超管可全文，R最小隐私 | 普通用户history严格本人；如批准监控，单独S端点+审计，默认不赋普通管理员 | 后台扩展权限待确认 |
| DEC-12 调试Cypher | T debug返回原始Cypher，R不返不必要原始语句/内部地址 | 主线不必新后台；扩展仅安全模板/脱敏参数，不接受任意Cypher | 调试展示深度待确认 |
| DEC-13 动态配置 | T §4.4无需重启，R主要受控后端配置 | 主线静态配置可满足R；T热开关设计保留DB版本快照，凭据热轮换不自动承诺 | 动态后台扩展待确认 |
| DEC-14 摘要压缩 | T页面有LLM摘要，R容量规则说首版不要求复杂摘要 | 首版TRUNCATE；SUMMARY返回未支持，不用假选项装已实现 | 不阻塞主线 |
| DEC-15 溯源关闭 | 关闭解释可能被误解为不核验来源 | 只影响展示/图谱增强开关，模型仍需真实知识；传统图谱保留 | 已明确 |
| DEC-16 故障降级关闭 | 开关可能被误用为关闭全部可靠性保护 | 只关自动回退，不关超时、认证、脱敏、错误提示或证据门禁 | 已明确 |
| DEC-17 可用率 | T99%/100%无时间窗，与数据源全部故障不可能总有答案 | 以R固定环境实测与故障边界验收；可用率目标需测量定义 | 阻塞数值承诺，不阻塞实现 |
| DEC-18 知识删除与历史 | 新答应当前有效，历史需复现当时答案 | 新检索排除已删/停用；历史证据标快照与时间；不能反用快照做现行知识 | 已给设计，留存时间待确认 |
| DEC-19 /api重复或缺失 | Vite剥离/api，小程序直连不剥离 | F1固定外部/后端URL映射，主R路径与T别名同服务 | 跨端联调前冻结 |
| DEC-20 文档启停字段 | T文档status仅0/1却还要解析状态/删除/重切片 | 保留status含义，新增process_status/deleted_at/generation，不挪用旧含义 | 扩展DDL确认时冻结 |

### I2 当前源码风险

1. S02：apart在图谱前置异常时不继续FAQ；返回null后addSearch可能NPE；图谱/FAQ/模板重复执行；queThree未过滤status/空答且非法权重可抛错。先复现再最小修复。
2. S02/S03：全表FAQ/模板/热搜与反复HanLP比较，数据增长会放大耗时；不预设无实测的吞吐量，优先SQL精确查询和有限候选。
3. S06/S07：图谱按name无消歧，部分管理Cypher拼接；双库分别提交；allEntity可能读到__Counter缺bid；开发图谱数据缺bid。需要前检，不允许全量同步或重建修复代替审计。
4. S12：历史当前重问会改变答案；语音save使用question而非voiceResult；客户端另存问题，没有可信完整轮次；新统一接口必须避免双写。
5. S11：答案和问题长度短；旧chatting无主键，同秒历史不能宣称严格重建原顺序；新旧接口保持兼容字段形状与历史可读。
6. S10/S13：新路径不登记必403，管理员角色与用户身份独立；小程序request对某些非200仍进success，前端必须检查HTTP/业务状态；不能将错误对象直接收藏为答案。
7. S15：Java/Boot/Driver已升级，当前无需为新功能广泛升级依赖；Maven wrapper与团队文档版本可能不同，需要阶段1记录真实工具链。没有PDF/DOCX/向量依赖，不能假称原项目已具备。
8. S16：现有安全测试需真实服务和账号，skip不是PASS；contextLoads需环境和DB；本轮不得运行会写target/dist的检查。新增业务测试尚未创建，更不存在通过结果。

### I3 待用户确认清单及解除条件

| 项目 | 当前状态 | 确认内容/解除条件 |
|---|---|---|
| 真实模型API | BLOCKED，仅阻塞真实联调 | 后续提供实际API协议、服务地址/模型名、配额和安全配置方式；Key仅本地环境，不在本方案填写。当前可按接口+Mock继续规划 |
| 向量检索 | 非R首版强制，扩展待确认 | 是否把真正语义向量召回列首版硬交付；若是，批准embedding与存储产品/部署/依赖/维度版本，不能仅有模型聊天API就假设有embedding |
| 文档上传/切片 | T与R冲突，保留设计 | 是否纳首版；单文件大小/页数/数量、UTF-8规则、PDF扫描件/OCR是否排除、解析库许可与安全；没批准就不安装依赖 |
| 四类管理页面/统计/热配置 | T扩展待确认 | 丁清超页面范围、张睿鑫权限审核，是否首版必须完成；读模型配置不回Key；敏感配置和会话详情限S |
| 数据库实际状态 | 未连接、未前检、未迁移 | 后续获准检查测试副本；提供版本/表结构/数据量/备份与维护窗口，确认最大字段长度和旧索引 |
| 会话身份与历史 | 方案建议映射phone | 是否接受现有phone作userId；窗口N/maxChars、最大问题500字、关闭行为、留存和清除策略、pending期限 |
| 状态/路径契约 | R为主已确认，细节待冻结 | status/answerMode/resultType规范、T别名是否需要、external/直连URL、分页时间格式、前端requestId |
| 图谱标识与路径 | 存量bid未知 | 独立审计结果；首版一跳+原有受限链式回归，最大深度由测试冻结，不扩成复杂推理 |
| 团队分工文件 | U优先，版本有冲突 | 团队是否要更新分工.docx；本方案不自动转移M2/M3/M4任务，也不接管前端和通用用户模块 |

## 文档核验记录

本方案保存后的静态检查：A–I九部分齐全；T指定六组共23条FR均列入A1，R四模块共23条原文均列入A2；T文中所有/api路径均在F保留或明确为内部契约。此检查是文档覆盖检查，不是功能测试结果。

原有288个受跟踪文件及既存未跟踪STARTUP_CHECKLIST.md所组成的集合（总计289文件），生成方案前后SHA-256内容清单摘要相同：`BE81BE923171514BFDE67EEFD787FA85A198900D5EBE3265D4A9BA51B72E519D`。Git状态仅多出本方案文件，已有未提交修改保持。

需求原文件SHA-256：

- T 总.docx：`77BED7B088B3379C39EE0526842A7BDC6305538F9FE40B448673EFBDD8849CA1`
- R 所附需求文档：`8CD91E30CFF4DC843F2DE06AD6780AC98537DE7F46B7F56A16A3CB656E63CF82`

## 本阶段交付与停止条件

交付物仅为本文件。主需求以用户已确认的所附R文档为准；T的23条指定FR、R的23条四模块FR、权限、用例、非功能、接口和数据库要求均可追踪；冲突项保留，不伪称冻结完成。

数据库、模型、依赖和全部代码均未实施。计划获确认后，才能按阶段1开始后续实际基线验证；本阶段到此停止，等待用户确认，不进入代码修改。

