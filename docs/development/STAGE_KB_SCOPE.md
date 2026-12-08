# 知识问答库范围调整：只答通用知识，不答人员身份查询

> 分支 `qt` ｜ 状态：已实现并验证 ｜ 关联阶段：M2–M4（问答链路）、M6（多轮）、M8（前端集成）

## 一、原设计问题

前几轮把「张三的职称是什么」当作知识库能力的演示问题，并在图谱夹具里登记了
`(张三)-[职称]->(教授)`、`(张三)-[所属]->(计算机学院)`。这带来两个真实风险：

1. **身份不可确认**：姓名不是唯一标识，重名时系统无法确认问的是哪一个人，
   给出的「教授」可能属于另一个张三——这是**确定的错误**，而不是「不确定」。
2. **诱导编造**：一旦把人员属性当作可答知识，模型生成分支就可能顺着上下文
   补出职称、职务、联系方式等未经核实的信息。

因此需要把知识库的范围收敛为**通用知识问答**，人员身份类问题明确拒答。

## 二、调整后的范围

| 类型 | 示例 | 处理 |
|---|---|---|
| 概念 / 定义 | 软件工程的定义是什么 | 正常回答（FAQ / 模板直答） |
| 原理 / 术语 | 计算机由什么组成 | 正常回答 |
| 领域概念关系 | 计算机学院开设了什么专业 | 图谱三元组直答 |
| **具体个人身份/属性** | 张三的职称是什么、他的工号是多少 | **拒答**，说明无法确认身份 |
| 无可靠依据 | 计算机学院的院长是谁 | 证据不足，明确说明查不到 |

原则：**有可靠依据才回答；身份不明确、依据不足时明确说「无法确认」，不猜测、不补全。**

## 三、实现位置

| 文件 | 改动 |
|---|---|
| `dto/RetrievalResult.java` | 新增 `identityMentions`：记录问题中出现的人员姓名，只存姓名，不存属性 |
| `service/GraphEvidenceService.java` | 新增 `findPersonMentions(terms)`：按 `name` 精确匹配 `:Person` 节点，命中即返回姓名 |
| `service/RetrievalService.java` | 分词归一化后先做人员探测，图谱故障时按「未命中」降级，不影响 FAQ/模板 |
| `service/QaService.java` | 在 `DIRECT` 判定**之前**拦截：返回 `200 + INSUFFICIENT + IDENTITY_UNCONFIRMED`，证据与来源置空 |
| `service/QaService.java` | `SYSTEM_INSTRUCTION` 增加第 5 条：禁止推断/编造人员身份、职称、职务、所属机构 |
| `test/.../QaChainBranchRegressionTest.java` | 新增用例 9：人员问题即使图谱有属性也拒答，且不回传个人证据 |
| `database/it-graph-fixture.cypher` | 补充概念关系 `(软件工程)-[所属]->(计算机学院)`；注明 Person 节点仅用于护栏验证 |

### 为什么拦在编排层而不是检索层

检索层仍会返回图谱三元组（它是通用能力，也服务于 `/apart` 旧链路）；
但**编排层**决定「这份证据能不能用来回答这个问题」。人员问题在拿到证据后、
进入 `DIRECT` 之前被拦下，既不改动检索契约，也不会把个人属性透给前端。

### 为什么响应里不带证据

即使拒答，如果把 `(张三)-[职称]->(教授)` 放进 `evidence`，前端仍可能把它当事实展示。
因此拒答响应的 `evidence` 与 `sources` 均为空数组。

## 四、行为对照

| 输入 | 调整前 | 调整后 |
|---|---|---|
| 张三的职称是什么 | `SUCCESS / DIRECT`，答「教授」 | `INSUFFICIENT / IDENTITY_UNCONFIRMED`，答「无法确认是哪一位」 |
| 软件工程的定义是什么 | `SUCCESS / DIRECT` | 不变 |
| 计算机学院开设了什么专业 | `SUCCESS / DIRECT` | 不变 |
| 计算机学院的院长是谁 | `INSUFFICIENT` | 不变（证据不足） |

前端无需改动：`utils/qa.js` 的 `describeResult` 本来就优先展示服务端 `message`，
拒答文案会直接显示在提示条与气泡里。

## 五、测试结果

```
mvn test  →  Tests run: 279, Failures: 0, Errors: 0, Skipped: 9  BUILD SUCCESS
```

- 新增 1 个用例（人员身份拒答），原 278 项全部保持通过；
- `MultiTurnContextIntegrationTest`、`SessionConversationIntegrationTest`、
  `QaHttpIntegrationTest` 的夹具由「张三」改为通用知识问答
  （计算机由什么组成 → 它由哪些部分组成；计算机学院开设了什么专业）。
  原因：拒答轮次按设计不进入上下文窗口，继续用人员问题做夹具只会得到空窗口；
- `ModelConfigurationTest` 增加环境隔离：本机 `.env` 开启真实模型后，
  「默认关闭」「缺凭据」用例不再被环境变量污染成假失败；
- 旧 `/apart` 契约测试保持原样（含张三问题），验证旧链路未被本次范围调整影响。

### 真实接口验证（后端 8081）

```
张三的职称是什么        → INSUFFICIENT / IDENTITY_UNCONFIRMED，evidence=0
软件工程的定义是什么    → SUCCESS / DIRECT
计算机学院开设了什么专业 → SUCCESS / DIRECT，答「计算机学院的开设是软件工程」
计算机学院的院长是谁    → INSUFFICIENT / INSUFFICIENT_EVIDENCE
```

## 六、数据说明

- `database/it-graph-fixture.cypher` 与 `database/dev-test-graph.cypher` 中的
  `:Person` 节点（张三、李四）**只用于验证拒答护栏**，不属于可回答知识；
- 本次新增的是概念关系 `(软件工程)-[所属]->(计算机学院)`，用于通用知识问答与多轮测试；
- 未新增、未修改任何真实人员信息。

## 七、提交

| 提交 | 内容 |
|---|---|
| 本次提交 | `feat(qt): restrict knowledge base to general knowledge, refuse person lookups` |
