# 知愈校园 · 情绪花园

面向大学生考试压力和复习拖延的非诊断型支持 Web 应用。用花园和植物成长记录用户主动提供的情绪与行动，把“卡住了”转化为一个愿意开始的小步骤。

仓库：<https://github.com/Zz3yy/zhiyu-campus>

[国赛优化执行方案](docs/国赛优化执行方案.md) · 从当前任务继续，查看阶段验收、分工和交接记录。

[复习助手演示路径与自动回归矩阵](docs/Agent回归矩阵.md) · 含切换植物、行动确认、授权和降级的复核步骤。

[检索评测与离线标注](docs/检索评测与离线标注.md) · 在相同的 32 条合成题上比较 BM25、原始混合检索和本地查询扩展，另有 12 条新表述用于主题回归。预标注只用于开发，独立人工评测待完成。

## 团队

三名学生成员来自同一所学校，由指导教师提供专业方向建议并参与安全边界审核。

| 成员 | 角色 / 专业 | 分工 |
| --- | --- | --- |
| 邵云云（GitHub：Zz3yy） | 队长 / 核心开发；软件工程 | 整体架构与进度统筹、Spring Boot 后端业务与 Agent 编排、数据库联调及本地服务部署配置。 |
| 黎婕 | 前端开发；软件工程 | React 前端工程、UI/UX、花园植物场景、树屋交互和 RAG 依据可视化。 |
| 温展颜 | AI 算法开发；人工智能 | RAG 知识库与混合检索策略、Agent 提示词及大模型接入方向探索、独立 FastAPI 扩展服务探索。 |
| 张淑娟 | 指导教师；教授 | 提供专业方向建议，参与心理健康场景安全边界审核。 |

## 核心体验

1. 在树屋用文字描述考试压力或复习卡点。Agent 先澄清需求。图片识别的客户端入口默认关闭，真实视觉模型联调验收前不作为可用能力展示。
2. 推荐一个低门槛行动，展示时长、理由以及本轮实际产生的工具轨迹。确认前可以点“太难了，简单点”或“换一种方法”。快捷调整仅发送对应的请求，保留未发送的草稿。
3. 只有点击“加入任务簿”才创建任务。已选植物时，建议与当时的植物绑定。换植物后可切回原植物或继续聊以获取新建议。
4. 用户反馈完成、跳过、太难或无帮助，后续建议在授权范围内调整。

树屋本地引导默认参考近七天最多 8 条复习行动反馈，可在本页关闭。切换会清空对话和草稿，重新进入树屋后恢复默认。云端使用反馈需另行勾选。说“上次有帮助，再试一次”可以复用符合限制、最近评分为 4 或 5 分的行动。“先不加入”仅在页面略过建议，不发送消息，不记录负面评价。

首页的七天植物栏可直接打开指定日期的成长报告。按播种日和复盘日分别统计感受强度，完成或跳过的行动按浏览器本地日期归入当天。个性化仅使用用户主动提供的信息和行动反馈；不读取课表、私人聊天或设备数据，不做心理诊断。涉及自伤、伤人或紧急危险时暂停普通流程，展示固定求助提示；规则可能漏报或误报，不代表真人值守或危机干预服务。

## AI 架构与实现边界

React 前端通过 Spring Boot 使用方舟兼容的 Function Calling。豆包生成澄清回复并发起工具调用，本地 `StudyAgentPolicy` 规则先确定阶段和候选行动，服务端约束层校验工具执行、授权、参数、目录和风险。现有流程属于规则约束的工具工作流，不能描述为模型自主选择阶段或行动。失败时明确降级为本地引导。推荐阶段要求调用工具；树屋按实际执行进度显示检索命中数、候选数和提议，展开工具记录可区分已执行、未命中与被拒绝的请求。工具提议仍需经过正文和引用校验，只有用户确认才写入任务。

核心方案是“规则规划 + 模型工具调用 + 本地安全约束”：服务端校验工具参数、授权与副作用；创建任务必须经过用户确认。工具边界如下：

| 工具 | 用途与约束 |
| --- | --- |
| `query_garden_state` | 查询用户明确授权范围内的近期花园资料或行动反馈 |
| `search_knowledge_base` | 模型主动检索已审核知识，每轮最多三次；元数据过滤、BM25 + 词面向量融合；不放宽用户限制 |
| `search_activities` | 在知识检索后，按行动策略检索最多三个已审核候选及来源 |
| `propose_action` | 提出候选行动和理由，无创建任务副作用 |
| `create_task` | 模型直接调用被拒绝；仅用户点击后的确认接口可创建任务 |

云端模型、花园上下文、近期行动反馈各有独立授权；未授权、未配置或调用失败时回退到本地引导。RAG 使用 JSON 知识库和时间、场景、负荷过滤，结合 BM25 与 pgvector 词面哈希向量检索，再以 RRF 融合排序；哈希向量不是神经语义向量，当前无人工标注查询集下的召回率或排序质量评测。界面展示实际命中、分数和来源，模型可根据反馈再次检索。当前方案面向项目的受限垂直知识库，强调可追溯检索与可控降级。

图片草稿的客户端入口和服务端识别默认都关闭。只配置文字模型不会开放图片识别。真实视觉模型与账号权限尚未联调，详见[恢复演练及图片模拟测试](docs/阶段06工程验证.md)。

独立 FastAPI 服务仍作为后续 AI 能力扩展点，不参与图像或聊天主流程。MCP Server 尚未接入。

知识库含 **150 个中文知识块**（19 条行动、45 条原理说明、43 条案例、43 条模板），涵盖执行意图、灾难化思维、自我关怀、学习科学与大学生备考。审核指纹记录在 `reviews.json`；审核仅表示内容进入本项目受限检索，不代表机构背书或临床效果。来源关系区分理论参考与项目自拟校园应用。2026-12-17 使用隔离花园和两条合成消息完成[真实豆包两轮联调](docs/Agent回归矩阵.md#真实豆包联调)，记录首段文字耗时、工具请求、引用和任务数。详情见[检索与审核设计](docs/轻量RAG与内容审核.md)、[国赛核验与评测边界](docs/国赛核验与评测-2026-12-10.md)。数据库增量迁移至 V4，模式分别标注 pgvector-hybrid / memory-hybrid。用户主动询问相关知识时可进入无任务的 EXPLAIN 阶段。

## 工程结构

```text
zhiyu-web/          React + TypeScript + Vite 前端
zhiyu-server/       Java 21 + Spring Boot，业务与 Agent 工具执行
zhiyu-ai-service/   FastAPI 独立预留服务（可选）
deploy/            PostgreSQL / Redis 的 Docker Compose 配置
scripts/           PowerShell 启动及可选本机环境脚本
docs/              环境、开发、验收与参赛交付文档
```

## 快速启动：本地演示

准备 Git、JDK 21、Maven 3.9+、Node.js 24 和 pnpm 12.11.2，并将命令加入 PATH，设置 `JAVA_HOME` 指向 JDK 21。内存模式无需 Docker 或模型密钥。

```sh
git clone https://github.com/Zz3yy/zhiyu-campus.git
cd zhiyu-campus
```

终端一，在仓库根目录启动内存后端：

```sh
mvn -f zhiyu-server/pom.xml -B spring-boot:run -Dspring-boot.run.profiles=memory
```

终端二，在仓库根目录启动前端：

```sh
pnpm --dir zhiyu-web install --frozen-lockfile
pnpm --dir zhiyu-web dev --host 127.0.0.1
```

打开 <http://127.0.0.1:5173>，阅读说明并同意创建匿名花园，然后进入树屋。后端为 8080；内存模式重启会丢失数据。保持使用同一个主机名，避免 `localhost` 与 `127.0.0.1` 的浏览器凭证不同。

## 数据持久化与豆包

Windows 本机体验可直接打开 [持久化版](http://127.0.0.1:8080/)。先按[本机启动说明](docs/豆包接入.md#本机持久化版)构建前后端，打开 Docker Desktop，然后运行以下命令。脚本会等待 PostgreSQL 和 Redis 就绪，同一个 Java 进程提供网页和 API。数据库端口仅绑定本机。

```powershell
pwsh -NoProfile -File .\scripts\preview-doubao.ps1 -Database
```

### 分开启动开发服务

安装并启动 Docker 后，在根目录运行：

```sh
docker compose -f deploy/docker-compose.yml up -d --wait postgres redis
mvn -f zhiyu-server/pom.xml -B spring-boot:run
```

先停止已有的内存后端，避免占用 8080；如果此前设置过 `SPRING_PROFILES_ACTIVE=memory`，先清除此变量。默认数据库配置与 Compose 一致，Flyway 自动执行迁移。Compose 目前只提供本地开发基础设施，不是完整的生产部署。

Windows PowerShell 中，可通过启动脚本为后端配置豆包：

```powershell
.\scripts\start-doubao.ps1 -StartInfrastructure -RestartProjectBackend
```

模型凭证通过后端进程环境变量注入，避免写入源代码、前端配置或仓库文件；启动脚本使用隐藏输入读取凭证，且不会将其写入项目文件。该脚本不启动前端。其他系统可按[环境配置](docs/environment.md)和[豆包接入](docs/豆包接入.md)设置后端进程环境变量。

进入树屋后单独勾选“使用豆包”；花园资料与近期反馈默认不共享。切换授权会清空本次对话，但不能撤回已经发送给服务商的内容。

## 环境配置

- [环境与运行说明](docs/environment.md)：跨机器工具要求、配置字段、可选 Python 服务及 D 盘环境。
- [后端模型变量示例](zhiyu-server/.env.example)：字段说明；Spring 不会自动加载 `.env`。
- [数据库变量示例](deploy/.env.example)：后端进程变量参考；当前 Compose 使用固定开发值。
- [前端变量示例](zhiyu-web/.env.example)：可复制为 `zhiyu-web/.env.local`，只包含公开 API 地址。

维护者原有 D 盘环境可在每个 PowerShell 终端运行 `. .\scripts\env-d.ps1`。pnpm 安装时可加 `--store-dir D:/Pro/pnpm-store` 复用原缓存；其他机器无需此脚本或 D 盘目录。

## 验证

推送到 main、创建或更新拉取请求时，[GitHub Actions](https://github.com/Zz3yy/zhiyu-campus/actions/workflows/verify.yml) 会执行知识审核、后端打包、数据库升级与备份恢复、冻结锁文件安装、前端构建、离线标注页、核心浏览器回归和独立的图片模拟测试。[工作流](.github/workflows/verify.yml) 使用一次性 pgvector 容器和独立内存花园，不注入模型凭证。具体结果以该提交的运行记录为准。

在仓库根目录运行：

```sh
mvn -f zhiyu-server/pom.xml -B test
pnpm --dir zhiyu-web build
python scripts/knowledge-review.py
```

本地可用 PowerShell 让 Playwright 自动启动并关闭前后端。请先完成依赖安装，确保 18541 和 5174 端口空闲。Windows 使用 Edge，其他平台先运行 `pnpm --dir zhiyu-web exec playwright install chromium`。不设置 `ZHIYU_PGVECTOR_TEST_URL` 时，本地跳过数据库专项。该变量只能指向独立的空测试库。

```powershell
mvn -f zhiyu-server/pom.xml -B package
node zhiyu-web/scripts/check-rag-review.mjs
$env:E2E_MANAGED='1'
try { pnpm --dir zhiyu-web exec playwright test --grep-invert image }
finally { Remove-Item Env:E2E_MANAGED }
```

也可自行启动独立内存后端（8080）和前端（5173）后运行以下命令。图片入口默认关闭，图片模拟测试不用于证明真实供应商已联调。

```sh
pnpm --dir zhiyu-web exec playwright test --grep-invert image
```

本次仓库规范化的验证范围和结果见[验证记录](docs/仓库规范化验收-2026-10-27.md)。Agent 的交互验收步骤与历史结果见[闭环验收](docs/复习Agent闭环验收-2026-10-23.md)。自动测试不代表真实模型质量或临床效果。

## 开发与参赛材料

- [国赛阶段核验与评测边界](docs/国赛核验与评测-2026-12-10.md)
- [历史参赛验收状态](docs/参赛验收状态-2026-10-31.md)
- [环境与运行说明](docs/environment.md)
- [环境变量模板](zhiyu-server/.env.example)、[数据库配置示例](deploy/.env.example)、[前端公开变量示例](zhiyu-web/.env.example)
- [参赛交付清单](docs/仓库与参赛交付清单.md)
- [MIT License](LICENSE)

- [产品构思与开发约定（早期产品设想）](docs/产品构思与开发约定-v1.md)
- [功能模块说明（当前实现）](docs/功能模块文档.docx)
- [知愈校园开发文档](docs/知愈校园开发文档.md)
- [开发、分支和提交约定](docs/开发流程.md)

按日期命名的文档记录历史验收范围。当前实现请参照源码、[回归矩阵](docs/Agent回归矩阵.md)和对应提交的自动化检查。

在线演示：<http://39.107.39.48>。本轮通过 HTTP 核验首页和 `/api/health` 均返回 200；这是一次网络检查，不是端到端业务验收或评审期间可用性保证。当前地址为裸 IP HTTP。旧版 `X-User-Id` 接口默认关闭，不应在公开环境启用 `zhiyu.legacy-api.enabled=true`。
