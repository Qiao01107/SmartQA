# SmartQA 启动清单（每次启动逐项勾选）

> 用途：每次在本机启动 SmartQA 时按顺序执行，勾完即可确认环境完整、服务可用。
> 适用环境：Windows 10/11 + JDK 21 + Maven 3.9 + Node 20+ + Docker Desktop + MySQL 8。
> 所有命令默认在项目根目录 `D:\School\3\up\软工\SmartQA` 执行（除特别标注）。
> 端口约定：MySQL `3306`、Neo4j `7474/7687`、后端 `8081`、Web `8080`。

---

## 启动顺序总览

| 步骤 | 组件 | 端口 | 启动方式 | 完成标志 |
| --- | --- | --- | --- | --- |
| 1 | Docker Desktop | - | 桌面程序 | `docker version` 能取到 Server 版本 |
| 2 | Neo4j 5.26 | 7474 / 7687 | Docker 容器 | `http://127.0.0.1:7474` 返回 200 |
| 3 | MySQL 8 | 3306 | Windows 服务 `MySQL80` | 服务状态 `Running` |
| 4 | 环境变量 | - | `.env` | 必需键齐全，`JWT_SECRET` ≥32 字符 |
| 5 | 后端 Spring Boot | 8081 | `start-backend.bat` | `/get_web_user` 未认证返回 401 |
| 6 | Web 管理端 | 8080 | `npm run dev` | 登录页可打开且能登录 |
| 7 | 小程序（可选） | - | 微信开发者工具 | Storage 中出现 `smartqa_token` |

---

## 步骤 1：启动 Docker Desktop

**目的**：Neo4j 运行在容器里，容器引擎没起来，后端连不上图数据库，`/apart` 问答会 500。

- [ ] 确认 Docker 引擎已就绪

```powershell
docker version --format '{{.Server.Version}}'
```

预期输出一个版本号（如 `29.2.1`）。若报 `failed to connect to the docker API at npipe://...` 说明引擎未启动，继续下一步。

- [ ] 启动 Docker Desktop 并等待引擎就绪

```powershell
Start-Process "C:\Program Files\Docker\Docker\Docker Desktop.exe"
```

首次启动需要 1~3 分钟（要拉起 WSL 后端）。轮询等待：

```powershell
for ($i=0; $i -lt 40; $i++) {
  $v = docker version --format '{{.Server.Version}}' 2>$null
  if ($LASTEXITCODE -eq 0 -and $v) { "ENGINE OK: $v"; break }
  Start-Sleep -Seconds 5
}
```

- [ ] 确认 Docker 托盘图标为运行状态（鲸鱼图标稳定、不再显示 starting）

> 提示：若用命令行 `Start-Process` 拉起后进程很快消失，说明当前终端会话被回收，直接在开始菜单打开 Docker Desktop 更稳妥。

---

## 步骤 2：启动 Neo4j 容器

**目的**：知识图谱（实体/关系）存放于 Neo4j，问答链路、实体增删改都依赖它。

- [ ] 查看容器是否存在及其状态

```powershell
docker ps -a --filter name=smartqa-neo4j --format "{{.Names}} | {{.Status}} | {{.Ports}}"
```

- [ ] 启动容器

```powershell
# 容器已存在（状态 Exited）
docker start smartqa-neo4j

# 容器不存在时，用项目编排文件首次创建（会创建数据卷）
docker compose up -d
```

- [ ] 验证 Neo4j HTTP 端口

```powershell
curl.exe -s --noproxy "*" -o NUL -w "%{http_code}`n" http://127.0.0.1:7474
```

预期 `200`。

- [ ] 验证 Bolt 端口（后端实际使用 7687）

```powershell
docker exec smartqa-neo4j cypher-shell -u neo4j -p "你的Neo4j密码" "RETURN 1 AS ok;"
```

预期返回一行 `ok`。Bolt 不通时后端启动日志会出现 `ServiceUnavailable`。

> 安全提醒：只执行 `docker start` / `docker stop`，**不要** `docker rm -v` 或删除数据卷 `smartqa-neo4j-data-5`，否则图谱数据全部丢失。

---

## 步骤 3：确认 MySQL 服务

**目的**：业务数据（管理员、问题、模板、反馈、日志、小程序用户）全部在 MySQL 的 `smartques` 库。

- [ ] 检查服务状态

```powershell
Get-Service MySQL80 | Select-Object Name, Status, StartType
```

预期 `Status = Running`（本机 `MySQL80` 为 Automatic，开机自启，通常无需手动启动）。

- [ ] 服务未运行时启动（需要管理员权限的 PowerShell）

```powershell
Start-Service MySQL80
```

- [ ] 验证端口与库存在

```powershell
Get-NetTCPConnection -State Listen -LocalPort 3306 -ErrorAction SilentlyContinue |
  Select-Object LocalPort, OwningProcess

mysql -uroot -p -e "SELECT SCHEMA_NAME FROM information_schema.SCHEMATA WHERE SCHEMA_NAME='smartques';"
```

预期 3306 有监听，且能查到 `smartques` 库。

---

## 步骤 4：环境配置检查（`.env`）

**目的**：数据库连接串、JWT 签名密钥都从 `.env` 读取，缺项会导致启动失败或令牌频繁失效。`.env` 已被 `.gitignore` 排除，**禁止提交**。

- [ ] `.env` 文件存在

```powershell
Test-Path .env
```

不存在则从模板复制：`Copy-Item .env.example .env`，然后填写真实值。

- [ ] 必需键齐全（只打印键名，不打印值）

```powershell
Select-String -Path .env -Pattern '^(DB_USER|DB_PASSWORD|NEO4J_URI|NEO4J_USER|NEO4J_PASSWORD|JWT_SECRET)=' |
  ForEach-Object { ($_.Line -split '=')[0] }
```

预期看到 6 个键：`DB_USER`、`DB_PASSWORD`、`NEO4J_URI`、`NEO4J_USER`、`NEO4J_PASSWORD`、`JWT_SECRET`。

- [ ] `JWT_SECRET` 长度 ≥ 32 字符

```powershell
$m = Select-String -Path .env -Pattern '^JWT_SECRET=(.*)$'
"长度 = " + $m.Matches[0].Groups[1].Value.Length
```

不足 32 字符时后端会拒绝启动（`IllegalStateException`）。生成新密钥：

```powershell
python -c "import secrets;print(secrets.token_urlsafe(48))"
```

> 注意：**换 JWT_SECRET 等于让所有已签发令牌立即失效**。若只是想重启，别去改它，否则浏览器和小程序都要重新登录。

- [ ] `.env` 中 Neo4j 密码与容器初始化密码一致

`docker-compose.yml` 里的 `NEO4J_AUTH` 仅在建卷首次生效；之后改 `.env` 不会改容器密码，两边不一致时后端启动会连不上。

- [ ] 端口未被占用（避免 8081 / 8080 冲突）

```powershell
Get-NetTCPConnection -State Listen -LocalPort 8080,8081 -ErrorAction SilentlyContinue |
  Select-Object LocalPort, OwningProcess
```

预期无输出（或输出的是上一次残留的本项目进程，需先停掉，见步骤 8）。

---

## 步骤 5：启动后端（:8081）

**目的**：为 Web 管理端与小程序提供全部 REST 接口，并执行 JWT 鉴权。

- [ ] 代码有改动时先打包（无改动可跳过）

```powershell
cd backend
mvn -o package -DskipTests
cd ..
```

产物：`backend\target\springboot-0.0.1-SNAPSHOT.jar`（约 48 MB）。首次或依赖缺失时去掉 `-o` 让 Maven 联网下载。

- [ ] 启动后端（推荐脚本方式）

```powershell
.\start-backend.bat
```

脚本会自动：加载根目录 `.env` 变量 → 清空宿主注入的 `SERVER__PORT` → 以 8081 端口运行 jar。

- [ ] 等待启动完成，检查日志关键行

需要看到：`HikariPool-1 - Start completed`、`Started SpringbootApplication`。若首启且 `web_user` 为空，还应看到初始管理员创建日志；若显示密码策略不满足而跳过，属 fail-closed 正常行为。

- [ ] 健康检查：未认证访问管理接口应返回 401

```powershell
curl.exe -s --noproxy "*" -o NUL -w "%{http_code}`n" -X POST http://127.0.0.1:8081/get_web_user -H "Content-Type: application/json" -d "{}"
```

预期 `401`。返回 401 说明服务已起且安全链生效；返回 000 表示服务没起来；返回 403 说明路径未登记。

- [ ] 确认端口 8081 处于监听

```powershell
Get-NetTCPConnection -State Listen -LocalPort 8081 | Select-Object LocalAddress, LocalPort
```

---

## 步骤 6：启动 Web 管理端（:8080）

**目的**：Vue 3 + Vite 管理后台，通过 `/api` 代理访问后端 8081。

- [ ] 首次或依赖变更后安装依赖

```powershell
cd web
npm install
```

- [ ] 启动开发服务器

```powershell
npm run dev
```

预期输出 `Local: http://127.0.0.1:8080/`。

- [ ] 验证代理连通（不打开浏览器也能判断）

```powershell
curl.exe -s --noproxy "*" -o NUL -w "%{http_code}`n" -X POST http://127.0.0.1:8080/api/get_web_user -H "Content-Type: application/json" -d "{}"
```

预期 `401`（说明 8080 → 8081 代理正常）。若为 `502` 或 `404`，通常是后端没起。

- [ ] 浏览器打开 `http://127.0.0.1:8080`，用管理员账号登录成功

> 生产构建用 `npm run build`，产物在 `web\dist\`；`vite.config.js` 中 `emptyOutDir: false`，旧产物不会自动清理，需要干净产物时手动删 `dist` 再构建。

---

## 步骤 7：微信小程序（可选）

**目的**：验证小程序端问答、历史、收藏、个人信息等业务。

- [ ] 微信开发者工具 → 导入项目 → 目录选择 `miniprogram/`
- [ ] 详情 → 本地设置 → 勾选「不校验合法域名、web-view（业务域名）、TLS 版本以及 HTTPS 证书」

不勾选会直接拦掉 `http://127.0.0.1:8081` 的请求。

- [ ] 确认基地址：`miniprogram/utils/config.js`
  - 开发者工具使用 `DEVTOOLS_BASE_URL = 'http://127.0.0.1:8081'`
  - 真机调试需把 `DEVICE_BASE_URL` 改为电脑局域网 IP，并放行防火墙 8081
- [ ] 登录成功后检查 Storage：存在 `smartqa_token`（三段式 JWT）与 `smartqa_user`（不含 password）
- [ ] 图谱问答可返回结果（示例数据下「张三的职称是什么」应回答「教授」）

---

## 步骤 8：冒烟验证（每次启动后建议执行）

**目的**：一次跑通「登录 → 鉴权 → 业务 → 图谱问答」，确认不是只有端口起来了。

> 关于 `--noproxy "*"`：若本机设置了 `HTTP_PROXY`/`HTTPS_PROXY`（部分开发工具、代理软件会自动注入），`curl` 会把 `127.0.0.1` 的请求也发给代理，导致明明没启动服务却返回 `502`。加此参数可强制直连本地端口，不影响其他请求。
> 想一劳永逸可设置环境变量：`$env:NO_PROXY = "127.0.0.1,localhost"`。

- [ ] 登录拿到令牌

```powershell
$r = curl.exe -s --noproxy "*" -X POST http://127.0.0.1:8081/web_login -H "Content-Type: application/json" -d '{"account":"你的管理员账号","password":"你的密码","type":"1"}' | ConvertFrom-Json
$r.success; $r.role; $r.token.Length
```

预期 `True` / `1` / 200 以上。

- [ ] 带令牌访问业务接口

```powershell
curl.exe -s --noproxy "*" -o NUL -w "%{http_code}`n" -X POST http://127.0.0.1:8081/count_entity -H "Content-Type: application/json" -H "Authorization: Bearer $($r.token)" -d "{}"
```

预期 `200`。

- [ ] 图谱问答链路

```powershell
curl.exe -s --noproxy "*" -X POST http://127.0.0.1:8081/apart -H "Content-Type: application/json" -H "Authorization: Bearer $($r.token)" -d '{"text":"张三的职称是什么"}'
```

预期返回 `张三的职称是教授` 之类的中文答案；返回 500 多为 Neo4j 未连接（回到步骤 1、2）。

- [ ] 退出登录后令牌立即失效

```powershell
curl.exe -s --noproxy "*" -o NUL -w "%{http_code}`n" -X POST http://127.0.0.1:8081/web_logout -H "Content-Type: application/json" -H "Authorization: Bearer $($r.token)" -d "{}"
curl.exe -s --noproxy "*" -o NUL -w "%{http_code}`n" -X POST http://127.0.0.1:8081/count_entity -H "Content-Type: application/json" -H "Authorization: Bearer $($r.token)" -d "{}"
```

预期第一次 `200`、第二次 `401`。

---

## 停止顺序

| 顺序 | 组件 | 操作 | 说明 |
| --- | --- | --- | --- |
| 1 | Web | 终端 `Ctrl + C` | 先停前端，避免请求打到已停的后端 |
| 2 | 后端 | 终端 `Ctrl + C`（或关掉 bat 窗口） | 释放 8081 |
| 3 | Neo4j | `docker stop smartqa-neo4j` | **不要**加 `-v` |
| 4 | MySQL | 保持运行即可 | 系统服务，一般不用停 |

---

## 常见故障速查

| 现象 | 最可能原因 | 处理 |
| --- | --- | --- |
| `docker version` 报 npipe 连接失败 | Docker 引擎未启动 | 打开 Docker Desktop 等引擎就绪 |
| 后端启动报 `Access denied for user` | `.env` 的 `DB_USER`/`DB_PASSWORD` 不对 | 核对 MySQL 账号密码 |
| 后端报 `ServiceUnavailable` / Neo4j 连接失败 | 容器没起，或 `.env` 与容器密码不一致 | `docker start smartqa-neo4j`，核对密码 |
| 后端启动即退出，报密钥长度不足 | `JWT_SECRET` < 32 字符 | 生成新密钥写入 `.env` |
| `/apart` 返回 500 | Neo4j 未连接 | 回到步骤 2 |
| 前端接口全 404 / 502 | 后端未启动，代理目标空 | 先起后端 8081 |
| 后端明明没启动，`curl` 却返回 502 | 本机 `HTTP_PROXY` 劫持了 localhost 请求 | 命令加 `--noproxy "*"`，或设 `NO_PROXY=127.0.0.1,localhost` |
| 重启后所有请求 401 | `JWT_SECRET` 每次启动重新生成（未配置） | 在 `.env` 中固定 `JWT_SECRET` |
| 小程序请求全部失败 | 未勾选「不校验合法域名」，或真机用了 127.0.0.1 | 勾选设置项；真机改局域网 IP |
| 登录提示「该账号是普通管理员，请选择「普通管理员」后登录」 | 登录页身份单选与账号实际角色不符（默认选中「超级管理员」） | 按提示切换单选后重试；这不是密码错误 |
| 改密码后同一秒重登被拒 | 历史缺陷，已修复（令牌吊销切点按秒对齐） | 确认运行的是最新 jar |
| 「忘记密码」提示服务不可用 | 未配置榛子云短信 `ZHENZI_SMS_*` | 属 fail-closed，配置后可用 |

---

## 附录：一键按序启动（PowerShell，可选）

用于赶时间时跳过逐项确认，执行后仍建议完成步骤 8 的冒烟验证。

```powershell
cd D:\School\3\up\软工\SmartQA

# 1) Docker 引擎
Start-Process "C:\Program Files\Docker\Docker\Docker Desktop.exe"
for ($i=0; $i -lt 40; $i++) {
  $v = docker version --format '{{.Server.Version}}' 2>$null
  if ($LASTEXITCODE -eq 0 -and $v) { break }
  Start-Sleep -Seconds 5
}

# 2) Neo4j
docker start smartqa-neo4j

# 3) MySQL
Start-Service MySQL80 -ErrorAction SilentlyContinue

# 4) 后端（新窗口）
Start-Process -FilePath "cmd.exe" -ArgumentList "/c start-backend.bat"

# 5) 前端（新窗口）
Start-Process -FilePath "cmd.exe" -ArgumentList "/c cd /d web && npm run dev"
```

---

## 相关文档

- `README.md` 第五节「启动指南」：完整环境准备与数据导入
- `docs/TEAM_SETUP_GUIDE.md`：团队协作与 `.env` 配置细则
- `docs/SECURITY_FIX_REPORT.md`：鉴权设计与 401/403 语义
- `docs/FINAL_DELIVERY_REPORT.md`：交付状态、小程序人工验收清单（M1–M14）
