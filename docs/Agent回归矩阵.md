# 复习助手的行为与回归证据

2026-12-17 · JDK 21 · 内存花园 · 合成输入与模拟供应商。表中列出关键断言，每行可能覆盖多个测试，同一测试也可能覆盖多条行为。通过数按测试运行器统计。

## 一条可以现场演示的路径

在本地花园种两株植物，进入树屋。输入“复习资料太多”，再发“不知道从哪里开始”。第一轮澄清，第二轮给出一张行动卡。切换植物后，旧卡片不再提供加入按钮。选“切回原来的植物”后，仍需点击“加入任务簿”。也可以保持新选择，继续对话获取新建议。在任务簿选“太难”，回到树屋提出同样的困难，观察行动是否降低了难度。

本地引导可以展示上述流程。向评委说明工具调用时，只展示当次返回的真实轨迹，或明确标为模拟的测试结果。规则确定阶段和候选行动，工具调用结果由服务端校验。卡片本身不证明模型调用过工具。

## 关键场景

测试类位于 [后端测试目录](../zhiyu-server/src/test/java/com/zhiyu/garden/)。可按方法名定位断言。

| 场景 | 可检查的结果 | 测试类及方法 |
|---|---|---|
| 当前消息、历史或授权笔记触发风险规则 | 固定求助路径，无普通行动，供应商调用次数为零 | StudyAgentIntegrationTest.ruleSafetyAndHistorySafetyStopBeforeProviderAndSharedNotesAlsoGate |
| 未允许云端，或只允许部分信息 | 不调用供应商，或只提供允许的范围 | StudyAgentIntegrationTest.noCloudConsentNeverCallsProviderEvenIfOtherFlagsAreTrue、StudyAgentToolIntegrationTest.queryToolReturnsOnlyTheSeparatelyAuthorizedScope |
| 澄清时过早推荐 | 保留澄清阶段，无行动卡 | StudyAgentIntegrationTest.prematureRecommendationIsNotAllowedInClarification、HybridKnowledgeTest.clarifyPhaseSkipsKnowledgeRetrievalAndTools |
| 用户限定时间、地点或负荷 | 助手历史不覆盖用户条件，工具不能放宽条件 | HybridKnowledgeTest.userConstraintsIgnoreAssistantAndCannotBeRelaxedByTools、actionToolCannotReturnThreeMinuteActionForOneMinuteRequest |
| 第二次检索替换了证据 | 保留三次检索记录，引用旧证据时降级 | HybridKnowledgeTest.multiHopReplacesOldEvidenceAndShowsActualSearches |
| 模拟模型调用搜索和提议工具 | 按序返回两步轨迹，任务簿仍为空 | StudyAgentToolIntegrationTest.modelUsesSearchAndProposalToolsBeforeReturningAUserConfirmableAction |
| 重复搜索并尝试直接创建任务 | 达到预算后降级，无任务写入 | HybridKnowledgeTest.repeatedSearchesStopAtBudgetAndCannotCreateTasks |
| 用户换植物或取消关联 | 两次不匹配的确认都不写任务，原关联仍能确认 | StudyAgentToolIntegrationTest.confirmationTokenBindsTheSelectedPlant |
| 重复确认或到达有效期 | 重复点击只产生一项任务，满 600 秒时拒绝未使用的确认 | StudyAgentToolIntegrationTest.taskCreationIsASeparateConfirmationToolAndIsIdempotent、expiredConfirmationDoesNotCreateATaskAtTheTenMinuteBoundary |
| 供应商返回异常 | 401、429 时保留阶段并说明降级 | StudyAgentIntegrationTest.failuresKeepThePhaseAndNeverClaimCloudSuccess |
| 收到“太难”或“没有帮助” | 降低行动难度或避开已拒绝的行动 | StudyAgentPolicyTest.difficultActionsStepDownAndTheSmallestActionDoesNotLoop、unhelpfulActionsAndLowScoresAreNotRepeated |
| 加入前请求更简单的建议 | 当前规则计划和工具候选都受难度限制，没有更轻的步骤时回到澄清 | StudyAgentPolicyTest.easierRequestConstrainsBothRecommendationAndSearchBeforeAnyTaskExists |
| 先降低难度，再请求换方法 | 在当前对话保留的历史里继续遵守难度上限和最新时间限制，没有合适行动时回到澄清 | StudyAgentPolicyTest.anotherMethodKeepsTheEasierRequestAndTimeLimitAcrossTurns |
| 反馈发生变化 | 同一行动取最近一次反馈，明确要求再试时可复用符合约束的行动。未授权云端使用反馈时，不在推荐理由中带出上次的反馈 | StudyAgentPolicyTest.latestFeedbackLimitsToolsAndNamesOnlyTheCatalogAction、StudyAgentIntegrationTest.feedbackRequiresSeparateConsentAndIsOwnerScopedAndMinimal |

## 复核

手机端的隐私与求助入口并排放在页头。用例 [garden.spec.ts](../zhiyu-web/tests/garden.spec.ts) 通过键盘分别打开两个入口，模拟豆包配置状态请求失败，并在本地引导下继续输入。390×844 和 360×640 视口检查了页面宽度。浏览器模拟无法覆盖真实设备软键盘或读屏器。

在仓库根目录运行，依赖已缓存时可加 `-o`。不接入生产库或真实模型。

```powershell
Remove-Item Env:ZHIYU_PGVECTOR_TEST_URL,Env:ARK_API_KEY,Env:ARK_MODEL -ErrorAction SilentlyContinue
mvn -f zhiyu-server/pom.xml -B package
pnpm --dir zhiyu-web build
```

浏览器验证使用三个独立终端，均从仓库根目录启动。使用本机 Edge 和 [默认 Playwright 配置](../zhiyu-web/playwright.config.ts)。

```powershell
# 终端 1
Remove-Item Env:ARK_API_KEY,Env:ARK_MODEL -ErrorAction SilentlyContinue
java -jar zhiyu-server/target/zhiyu-server-0.1.0-SNAPSHOT.jar --spring.profiles.active=memory --server.address=127.0.0.1 --server.port=18541

# 终端 2
$env:VITE_API_BASE_URL='http://127.0.0.1:18541'
$env:VITE_ENABLE_IMAGE_INPUT='false'
pnpm --dir zhiyu-web dev --host 127.0.0.1 --port 5174 --strictPort

# 终端 3
$env:E2E_API_BASE_URL='http://127.0.0.1:18541'
$env:E2E_BASE_URL='http://127.0.0.1:5174'
pnpm --dir zhiyu-web test:e2e -- --grep-invert image
```

加入多轮偏好回归后，本地后端打包共 85 项，84 项通过，0 失败，1 项 PostgreSQL 专项因缺少隔离库跳过。前端类型检查与生产构建通过。统计是工程验证结果，不能据此推断真实模型表现、风险识别率或实际用户获益。

Edge 非图片回归 11 项全部通过。新增 360×640 用例先模拟断网，再请求降低难度，验证未发送的草稿保留且不随快捷请求发出。降到最小步骤后再次请求调整，任务数仍为零。[树屋复习用例](../zhiyu-web/tests/study-agent.spec.ts)用两株同类植物验证了切回、重新获取建议和两次独立确认后的任务归属。[普通练习用例](../zhiyu-web/tests/treehouse-growth.spec.ts)使用模拟回复，确认呼吸练习仍可分别加入不同植物。真实供应商、图片和真机未测。
