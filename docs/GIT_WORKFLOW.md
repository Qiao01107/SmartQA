# SmartQA Git 工作规范

> 适用范围：SmartQA 项目全部二次开发（下称「乔特二次开发」，即 QIAOTE 模块改造）。
> 生效日期：2026-12-03。本文件为流程约定，不是建议——违反即视为交付不合格。

---

## 一、分支职责

项目采用三分支模型，职责严格分离，不允许跨层直接提交。

| 分支 | 角色 | 允许的操作 | 禁止的操作 |
| --- | --- | --- | --- |
| `main` | 原始稳定主分支，代表已验收的线上基线 | 仅在最终验收通过后接收来自 `dev` 的合并 | 直接开发提交、直接推送、历史改写 |
| `dev` | 开发集成分支，聚合已通过验收的阶段成果 | 接收经用户验收的 `qt` 合并 | 直接功能开发、跳过验收接收合并 |
| `qt` | 实际开发分支，所有编码、测试、文档工作在此发生 | 常规提交、推送 `origin/qt` | 直接合并到 `main` |

分支流向单向，不可逆：

```
qt  --(用户验收)-->  dev  --(全部验收)-->  main
```

反向操作（`main` → `dev` → `qt` 的功能回灌）只有在用户明确指示时才允许，且必须用 `git merge` 保留历史，不得用 `reset` 强拉。

### 各分支当前基线

三个分支在初始化时指向同一提交，`qt` 为当前工作分支：

- `main` / `origin/main`：`a64d1d4`
- `dev` / `origin/dev`：`a64d1d4`
- `qt` / `origin/qt`：`4893597`（基线保护提交）

---

## 二、开发分支约定

**所有乔特二次开发必须在 `qt` 分支完成。** 包括但不限于：后端 Java 代码、Vue 前端、微信小程序、数据库脚本、配置调整、开发文档。

动手前先确认当前分支：

```bash
git branch --show-current   # 必须输出 qt
```

若不在 `qt`，先切回再开始，不允许在 `main` 或 `dev` 上留下任何开发痕迹。

---

## 三、阶段化提交

### 3.1 一阶段一提交

每个开发阶段必须**独立成一个提交**，不允许把多个阶段的代码混在同一个提交里。阶段划分以开发任务书为准（如「第一阶段：基线核查」「第二阶段：QaService 接入」）。

混提的判定标准：一个提交里出现两个及以上互不相关的功能点、或跨越两个阶段任务书的范围。

### 3.2 每阶段完成后的固定动作

阶段完成后按顺序执行，缺一不可：

1. 检查代码差异（`git status`、`git diff`）
2. 执行对应测试
3. 检查是否有编译错误
4. 仅暂存本阶段相关文件（逐路径 `git add`，禁止 `git add .`）
5. 创建独立提交（提交信息遵循第六节格式）
6. 推送 `origin/qt`（`git push origin qt`）
7. 输出开发报告

第 7 项的开发报告必须包含：提交 ID、修改文件清单、测试结果、GitHub 推送结果、遗留问题。

### 3.3 每阶段必须提供开发报告

开发报告是验收依据，不是可选项。报告至少说明：

- 本阶段做了什么、对应任务书哪几条
- 改了哪些文件、为什么改
- 测试怎么跑的、结果如何（通过/失败/跳过及原因）
- 有哪些未完成项或风险
- 需要用户确认的决策点

### 3.4 每阶段必须执行对应测试

不允许「先提交、后补测试」。若本阶段确实无法执行某类测试（如依赖 Neo4j 未启动、真实数据缺失），必须在报告中标注 **BLOCKED** 及原因，不得静默跳过。

---

## 四、合并规范

### 4.1 未经验收不得合并到 dev

`qt` 上的阶段成果推送后，由用户在 GitHub 或本地检查确认。**未获得用户明确的验收回复，不得将 `qt` 合并到 `dev`。**

「我觉得没问题」不构成验收；只有用户明确说「验收通过 / 可以合并」才算。

### 4.2 最终验收通过后才能合并到 main

只有当全部阶段在 `dev` 上验收完毕，用户明确指示后，才允许 `dev` → `main`。

### 4.3 禁止未经确认修改 main

任何直接向 `main` 的提交、推送、合并都视为严重违规。`main` 的每一次变动都必须有对应的用户授权记录。

### 4.4 合并方式

优先使用 **Merge Commit**（`git merge --no-ff`），保留完整的阶段历史，便于回溯每个阶段引入了什么。

禁止 `squash`（会丢失阶段粒度）与 `rebase`（会改写已有提交历史）。

---

## 五、破坏性操作禁令

以下操作在**任何分支**上均禁止，除非用户在当次对话中明确授权并说明原因：

| 操作 | 风险 |
| --- | --- |
| `git push --force` / `--force-with-lease` | 覆盖远程历史，他人提交丢失 |
| `git reset --hard` | 丢弃工作区与暂存区修改 |
| `git reset`（任何形式，用于丢弃提交） | 历史丢失 |
| `git clean -fd` / `-fdx` | 删除未跟踪文件，无法恢复 |
| `git stash` | 藏匿用户修改，易遗忘导致丢失 |
| `git checkout -- <file>` / `git restore <file>` | 覆盖用户未提交修改 |
| `git rebase` | 改写提交历史 |
| `git commit --amend`（已推送的提交） | 与远程历史分叉 |
| 删除远程分支 | 影响协作者 |

需要「回到干净状态」时，正确做法是**新建提交**修正，而不是抹掉历史。

---

## 六、提交信息规范

格式：`<type>(qt): <简述>`

| 前缀 | 用途 | 示例 |
| --- | --- | --- |
| `feat(qt):` | 完成某阶段功能 | `feat(qt): 接入 QaService 统一问答入口` |
| `fix(qt):` | 修复某项问题 | `fix(qt): 修复 /apart 空文本导致的空指针` |
| `test(qt):` | 增加某项测试 | `test(qt): 增加 QaService 编排顺序单测` |
| `docs(qt):` | 更新开发文档 | `docs(qt): add git workflow guidelines` |
| `chore(qt):` | 工程杂务（依赖、脚本、基线保护） | `chore(qt): preserve existing baseline changes` |

要求：

- 简述用中文，动宾结构，不超过 50 字，句末不加句号
- 一个提交只表达一件事；需要展开说明时在正文补充动机与影响面
- 不允许 `update`、`修改`、`fix bug` 这类无信息量的描述

---

## 七、禁止提交的内容

以下文件/内容**永远不得进入版本库**：

| 类别 | 具体项 |
| --- | --- |
| 环境与凭据 | `.env`、`.env.local`、`.env.*.local`、任何含密码/密钥/Token 的文件 |
| 明文敏感信息 | 数据库密码、`JWT_SECRET`、`NEO4J_PASSWORD`、`LLM_API_KEY`、短信与微信 AppSecret、私钥 |
| 构建产物 | `target/`、`dist/`、`*.class`、`*.jar`（自构建产物） |
| 依赖目录 | `node_modules/`、`vendor/` |
| 导入数据 | `import-data/`、`hanlp-data/` 等大体积数据目录 |
| 临时文件 | `*.log`、`*.tmp`、IDE 本地配置、系统缩略文件 |

`.gitignore` 已覆盖上述主要项。但**忽略规则不是免责理由**——提交前仍须自查，防止 `git add -f` 或规则疏漏导致泄露。

---

## 八、每次提交前的强制检查

提交前逐项确认，四项全过才允许 `git commit`：

```bash
# 1) 分支正确
git branch --show-current          # 必须是 qt

# 2) 看清改了什么（不只看文件名，要看内容）
git status
git diff

# 3) 暂存区只包含本阶段文件（逐路径 add，禁止 git add .）
git add -- <file1> <file2>
git diff --cached --name-status    # 核对清单与预期完全一致

# 4) 暂存区无空白错误、无敏感信息
git diff --cached --check
git diff --cached | grep -nEi "password|secret|api[_-]?key|token|BEGIN .*PRIVATE KEY"
```

第 4 步的敏感信息扫描若命中，必须先判断是「键名/说明文字」还是「真实值」。**真实值一律撤销暂存并清理**，不得以「只是测试环境」为由放行。

提交后立即推送并核对：

```bash
git push origin qt
git log --oneline -1
git status                         # 应为 clean
```

---

## 九、阶段提交检查清单

复制到每阶段报告中使用：

```
[ ] 当前分支为 qt
[ ] git status 显示只有本阶段文件
[ ] 已逐个 diff review，无调试残留（print/console.log/TODO 临时标记）
[ ] 已执行本阶段对应测试，结果：______
[ ] 编译通过（后端 mvn -q compile / 前端 build）
[ ] 逐路径 git add，未使用 git add .
[ ] git diff --cached --name-status 与预期清单一致
[ ] git diff --cached --check 无新增问题
[ ] 敏感信息扫描通过，无 .env / 密码 / 密钥 / Token
[ ] 提交信息符合 feat|fix|test|docs|chore(qt): 格式
[ ] 已推送 origin/qt，git status 为 clean
[ ] 开发报告已输出（提交 ID / 文件 / 测试 / 推送结果 / 遗留问题）
[ ] 未合并到 dev 或 main
```

---

## 十、异常处理

| 场景 | 正确处理 |
| --- | --- |
| 提交信息写错（未推送） | 允许 `git commit --amend` 修正 |
| 提交信息写错（已推送） | 新建 `docs(qt):` 提交说明更正，不改历史 |
| 误提交敏感文件（未推送） | `git restore --staged <file>` 撤销暂存，清理后重新提交 |
| 误提交敏感文件（已推送） | 立即告知用户，评估凭据轮换；历史清理需用户单独授权 |
| 发现落后于远程 | `git fetch` 后 `git merge`（禁止 `reset` 强拉） |
| 出现未预期冲突 | 停止操作，报告冲突文件清单，等用户决定 |
| 工作区有他人未提交修改 | 原样保留，不 stash、不 checkout、不 clean |

---

## 附：分支速查

```bash
# 查看三分支位置
git branch -vv
git log --oneline --graph --all -10

# 创建阶段分支的替代方案（本项目管理用 trunk 模式，通常不需要）
# git switch -c feat/xxx qt

# 阶段验收后的合并（需用户确认）
git switch dev && git merge --no-ff qt
git switch main && git merge --no-ff dev
```
