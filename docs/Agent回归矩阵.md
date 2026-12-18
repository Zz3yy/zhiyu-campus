# 复习助手的行为与回归证据

2026-12-17 · JDK 21 · 合成输入。自动化回归采用模拟供应商，另有两轮真实豆包联调。表中列出关键断言，每行可能覆盖多个测试，同一测试也可能覆盖多条行为。通过数按测试运行器统计。

## 一条可以现场演示的路径

在本地花园种两株植物，进入树屋。输入“复习资料太多”，再发“不知道从哪里开始”。第一轮澄清，第二轮给出一张行动卡。切换植物后，旧卡片不再提供加入按钮。选“切回原来的植物”后，仍需点击“加入任务簿”。也可以保持新选择，继续对话获取新建议。在任务簿选“太难”，回到树屋提出同样的困难，观察行动是否降低了难度。

本地引导可以展示上述流程。向评委说明工具调用时，只展示当次返回的真实轨迹，或明确标为模拟的测试结果。规则确定阶段和候选行动，工具调用结果由服务端校验。卡片本身不证明模型调用过工具。

## 真实豆包联调

2026-12-17，在后端提交 `12ff7c3` 上使用方舟豆包服务，模型与接入点标识未记录。单独创建一个内存花园，启用云端对话，关闭花园上下文和行动反馈授权。调用 `POST /api/garden/chat/stream`，第二轮携带首轮合成消息和真实回复。每次收到完整结果后读取任务数量。结束时清理该测试花园。

| 输入 | 返回来源与阶段 | 首个 delta | complete | 工具请求顺序 | 引用与副作用 |
|---|---|---:|---:|---|---|
| 考试快到了，复习资料太多，我有点慌。 | doubao / CLARIFY | 34.18 秒 | 34.29 秒 | query_garden_state | 无引用，无建议，任务数 0 |
| 在图书馆准备高数，有课本和错题本。我不知道从哪里开始，只有两分钟。 | doubao / RECOMMEND | 18.94 秒 | 19.11 秒 | search_knowledge_base → search_activities → propose_action | 引用 activity-exam_outline，建议打开资料、只看复习目录，任务数 0 |

首轮记录了资料查询请求。两项资料授权均关闭，根据服务端 `queryGardenState` 校验，不会返回花园内容或反馈。轨迹只记录请求名，不能单凭出现工具名断言读取成功。第二轮初始检索、模型请求检索与行动检索三次状态均为 MATCHED。两轮均未降级，未点击确认。

计时从本机客户端发起请求开始，以单调时钟测量。服务端先校验完整回复，再分段发送文字，所以首个 delta 包括模型往返、工具处理与校验时间。样本只有一次两轮对话，不能据此推算通常延迟或模型质量。未核对费用、真实用户效果或人工检索相关性。

## 树屋等待时间对照

2026-12-18，Windows、JDK 21、内存花园、回环地址。旧版是 `27dc2e7`，新版按授权和阶段提供工具，移除了每 16 个字符之间的 24 毫秒暂停。两版仍在校验完整回复之后发送正文。

使用[本机模拟程序](../scripts/measure-chat.py)顺序启动两个版本。每种场景各预热一次，随后各测 5 次。每列分别取中位数，单位为毫秒。从客户端提交消息开始计时，首段指首个 `delta`，完成指收到 `complete`。所有样本都检查正文拼接一致、没有自动创建任务、响应来源和阶段符合预期。

| 场景 | 旧版到新版的请求次数 | 旧版首段 | 新版首段 | 旧版完成 | 新版完成 |
|---|---|---:|---:|---:|---:|
| 澄清，未授权资料读取 | 2 → 1 | 534.5 | 276.7 | 560.1 | 277.8 |
| 推荐，逐次请求三个工具 | 4 → 4 | 1054.6 | 1072.1 | 1081.3 | 1079.8 |
| 超时后本地引导 | 1 → 1 | 1025.4 | 1021.7 | 1050.0 | 1022.2 |

模拟端每次正常请求等待 250 毫秒。澄清时，若收到花园查询工具定义就尝试查询一次，复现此前联调观察到的路径。新版本没有提供该工具，少一次往返。如果模型自己就会跳过查询，这部分节省不会出现。推荐端按顺序分别请求知识检索、行动检索、行动提议，再生成带引用的答复。该路径首段未提速。超时场景使用 1000 毫秒测试超时和 1500 毫秒模拟等待，验证只发一次请求。生产默认超时没变。

新版推荐场景的服务端中位数为总计 1055 毫秒，其中模型往返累计 1030 毫秒、初次和工具内检索合计 14 毫秒、其余工具处理 1 毫秒。模拟端的固定等待主导了这个结果。服务端计时从进入流式控制器到提交完成事件，包含排队，不能与客户端读到事件的时间直接相减推算网络耗时。子项分别取中位数，另有认证、规划、序列化等工作。整数毫秒显示 0 时可能是不足一毫秒。

测试不读取真实花园、不请求方舟，不代表真实豆包的耗时或质量。新版本尚未重新联调真实供应商。上文两轮数据属于旧版，不能用于计算本次优化的线上提速比例。

### 如何重跑

在仓库根目录用 JDK 21 和 Python 3 运行。若需对照，在旧版构建后将 JAR 另存到构建目录以外，使用同一份新脚本加 `--jar <旧版文件路径>` 测量。脚本启动临时 Java 服务和本机模拟端，均由系统分配端口，只在本机回环地址通信。每次测完删除合成花园，结束时关闭独立服务。

```powershell
mvn -B -ntp -f zhiyu-server/pom.xml package
python scripts/measure-chat.py
```

自动回归用 `ChatTimingTest` 的可控时钟检查阶段时间和嵌套检索去重，用 `GardenHttpTest` 验证事件顺序。授权范围、工具定义和意外工具请求由 `StudyAgentIntegrationTest` 与 `StudyAgentToolIntegrationTest` 覆盖。CI 不对上述本机毫秒数设通过门槛。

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

本地 Maven 使用独立 Docker 容器（pgvector/pgvector:pg16）和一次性空库运行，85 项全部通过，0 失败，0 跳过。包含 Flyway 迁移、向量检索与撤销审核后的行为。测试结束即停止并清理容器。未访问生产库。前端类型检查与生产构建通过。统计是工程验证结果，不能据此推断真实模型表现、风险识别率或实际用户获益。

Edge 非图片回归 13 项全部通过。[七天报告用例](../zhiyu-web/tests/journal.spec.ts)覆盖跨周复盘和行动的本地日期归属。模拟云端慢响应时，等待超过 10 秒后显示提示，同一条消息只发送一次。花园和反馈都未授权时，工具请求列表会说明未提供数据。新增 360×640 用例先模拟断网，再请求降低难度，验证未发送的草稿保留且不随快捷请求发出。降到最小步骤后再次请求调整，任务数仍为零。[树屋复习用例](../zhiyu-web/tests/study-agent.spec.ts)用两株同类植物验证了切回、重新获取建议和两次独立确认后的任务归属。[普通练习用例](../zhiyu-web/tests/treehouse-growth.spec.ts)使用模拟回复，确认呼吸练习仍可分别加入不同植物。未测试真实图片模型或移动真机。

## 阶段 03 的推荐理由与记忆边界

沿用任务簿和已有删除功能，未新增聊天存储、画像表或跨会话偏好。按完成时间倒序取近七天最多 8 条目录行动，再按行动取最新结果。云端只在反馈授权打开时使用。单独勾选花园上下文不会启用反馈。本地请求可用 `ignoreLocalFeedback=true` 排除历史任务反馈，旧客户端保持原有本地行为。

| 合成情境 | 预期与测试 |
|---|---|
| 上次行动与刚展示的卡片不同 | “刚才”指上张建议卡，“上次”找最近完成的行动。指定“有帮助”只匹配最新评分至少 4/5 的行动，无匹配或与限制冲突时先澄清。见 StudyAgentPolicyTest.lastHelpfulActionIsDistinctFromTheCardJustShown 和 newerLowScoreBlocksOlderSuccessEvenWhenAnotherActionWasRatedLast |
| 太难，再换方法 | 在传入的最近 12 条对话内保留降低难度的要求，候选用尽回到澄清。见 shortDifficultyRequestStaysBindingWhenChangingMethods |
| 模拟工具另选候选并编造评分 | 以最终行动、服务端约束和可用反馈生成卡片理由，模型的自由文本理由不展示。回复正文仍由模型生成，不能保证每句话都准确。见 HybridKnowledgeTest.rejectedSuggestionTriggersLowLoadSearchAndPreservesTwoMinuteBudget |
| 撤销授权并再次询问 | 同一问题在关闭反馈后，模拟云端收到的请求与无记录时一致。没有建议时不发确认令牌。见 StudyAgentIntegrationTest.repeatUsesOnlyConsentedRatingsAndRevocationRestoresTheEmptyBaseline |
| 暂不采纳 | 浏览器仅移除本卡确认入口与本页令牌，草稿保留，不发送新请求。切换本地反馈清空历史和草稿，任务数不变。见 study-agent.spec.ts。已有令牌仍按服务端原有效期和归属规则校验 |

## 阶段 04 的键盘与布局复核

2026-12-18 在 Windows 上运行托管 Edge，使用内存花园和合成内容。运行方式见 [README](../README.md#验证)。截图仅在本机归档。浏览器测试不覆盖手机软键盘、实体设备与读屏器，也不代表用户试用结果。

| 场景 | 操作与核对 |
|---|---|
| [键盘主流程](../zhiyu-web/tests/keyboard.spec.ts) | 在 360×640、390×844 和 1366×900 开启减少动态效果。Tab、Shift+Tab、空格、回车与 Escape 完成同意、播种、树屋两轮输入、确认行动、完成并评分、从花园按日期进入报告、打开与关闭隐私窗口。检验控件焦点、轮廓、中点与下缘命中，以及输入框完整可见 |
| 花园与七天报告 | 从首页日期跳转时，选中日自动聚焦。左右键切换，Home 与 End 到两端。核对反馈仍属于当天，关闭隐私窗口后焦点回到触发按钮 |
| [跨周复盘](../zhiyu-web/tests/journal.spec.ts) | 使用固定日期的模拟快照。360、390 和桌面宽度检查上周播种、本周复盘，跳过和完成按各自的本地日期显示 |
| [慢回复与断网](../zhiyu-web/tests/study-agent.spec.ts) | 模拟云端等待超过 10 秒后提示无需重复发送，核对只发出一次。中断一次换方法请求后，草稿保持且不会随下一次快捷调整发出。两种状态在 360、390 与桌面宽度检查页面溢出并截图 |

初测 360 像素宽的首页日期下缘被导航遮住，树屋最后一个快捷选项被截断，选择日期后焦点未到达报告。第一次修复后，视口相交检查仍可能漏掉被导航盖住的输入框。现同时用浏览器命中检查验证下缘，并为固定导航和焦点轮廓留出滚动距离。
