package com.zhiyu.garden;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class HybridKnowledgeTest {
    @Test void corpusHasDistinctPassagesAndAuditableMetadata() throws Exception {
        var docs = KnowledgeBase.corpus();
        assertEquals(150, docs.size());
        assertEquals(150, docs.stream().map(KnowledgeBase.Document::content).distinct().count());
        assertEquals(43, docs.stream().filter(d -> d.category().equals("scenario")).count());
        assertEquals(43, docs.stream().filter(d -> d.category().equals("template")).count());
        assertTrue(docs.stream().allMatch(d -> d.contentHash().length() == 64 && !d.sourceRelation().isBlank()));
        var kb = new KnowledgeBase(null, docs, productionReviews());
        assertTrue(kb.catalog().stream().allMatch(c -> c.reviewStatus().equals("APPROVED")
            && c.reviewer().equals("Zz3") && c.reviewedAt().equals("2026-10-29")));
        try (var stream = getClass().getResourceAsStream("/knowledge/reviews.json")) {
            assertEquals(150, new ObjectMapper().readTree(stream).size());
        }
    }

    private static List<KnowledgeBase.Review> productionReviews() throws Exception {
        try (var stream = HybridKnowledgeTest.class.getResourceAsStream("/knowledge/reviews.json")) {
            return List.of(new ObjectMapper().readValue(stream, KnowledgeBase.Review[].class));
        }
    }

    @Test void clarifyPhaseSkipsKnowledgeRetrievalAndTools() throws Exception {
        var mapper = new ObjectMapper(); var repo = new MemoryGardenRepository(mapper);
        var garden = new GardenController(repo, true, Clock.systemUTC());
        var client = new DoubaoClient(mapper, "synthetic", "synthetic", "https://example.invalid") {
            @Override public AgentResult completeAgent(List<Map<String,Object>> messages, List<Map<String,Object>> tools, String choice) {
                assertFalse(messages.stream().anyMatch(message -> message.get("content").toString().contains("本轮检索资料")));
                var names = tools.stream().map(tool -> ((Map<?, ?>) tool.get("function")).get("name").toString()).toList();
                assertFalse(names.contains("search_knowledge_base"));
                assertFalse(names.contains("search_activities"));
                assertFalse(names.contains("propose_action"));
                return new AgentResult("{\"reply\":\"是某一章的概念没弄懂，还是一看到题就不知道怎么下手？\",\"needHelp\":false,\"phase\":\"CLARIFY\",\"activityIds\":[]}", List.of(), "");
            }
        };
        var chat = new GardenChatController(repo, client, mapper); chat.setKnowledgeBase(KnowledgeBaseTest.reviewed());
        String auth = "Bearer " + garden.session(new GardenController.Consent(true)).data().token();
        var reply = chat.chat(auth, new GardenChatController.Input("在学习考研英语的时候，我感觉太难了", true, false, List.of())).data();
        assertEquals("doubao", reply.source());
        assertEquals("CLARIFY", reply.phase());
        assertFalse(reply.notice().contains("工具"));
        assertTrue(reply.toolResults().isEmpty());
        assertTrue(reply.retrievalTrace().isEmpty());
        assertTrue(reply.citations().isEmpty());
    }

    @Test void hybridRanksRelevantConceptsAndFiltersBeforeRanking() {
        var kb = KnowledgeBaseTest.reviewed();
        var result = kb.search("间隔重复的基本原理", Set.of(), new KnowledgeBase.Filters(2, "anxiety", "dormitory", "low"));
        assertEquals("MATCHED", result.status());
        assertTrue(result.citations().stream().anyMatch(c -> c.id().startsWith("kb-spacing-")));
        assertTrue(result.hits().stream().allMatch(h -> h.bm25() > 0 && h.fusionScore() > 0 && h.vectorSimilarity() >= 0));
        assertTrue(result.citations().stream().allMatch(c -> c.metadata().timeMinutes() <= 2
            && c.metadata().scenes().contains("dormitory") && c.metadata().targetEmotions().contains("anxiety")
            && !c.metadata().cognitiveLoad().equals("medium")));
        assertEquals("NO_MATCH", kb.search("zzxqv982137", Set.of()).status(), "Hash collisions cannot manufacture a match");
        assertTrue(kb.search("最坏最好最可能", Set.of(), new KnowledgeBase.Filters(1, null, null, null)).citations()
            .stream().noneMatch(c -> c.id().contains("three-outcomes")), "Five-minute template must not leak through a one-minute filter");
    }

    @Test void userConstraintsIgnoreAssistantAndCannotBeRelaxedByTools() {
        assertEquals(KnowledgeBase.Filters.none(), KnowledgeBase.Filters.none().narrow(KnowledgeBase.Filters.none()));
        var history = List.of(new GardenChatController.Message("user", "我在宿舍，只有两分钟"),
            new GardenChatController.Message("assistant", "在图书馆可以花五分钟"));
        var filters = KnowledgeBase.userFilters(history, "太难了，我不想看");
        assertEquals(2, filters.timeLimit()); assertEquals("dormitory", filters.scene()); assertEquals("very_low", filters.cognitiveLoad());
        var narrowed = filters.narrow(new KnowledgeBase.Filters(5, null, null, "medium"));
        assertEquals(filters, narrowed);
        assertThrows(IllegalArgumentException.class, () -> filters.narrow(new KnowledgeBase.Filters(null, null, "library", null)));
        assertEquals("library", KnowledgeBase.userFilters(history, "我现在在图书馆，只有一 分钟").scene());
        assertThrows(IllegalArgumentException.class, () -> new KnowledgeBase.Filters(0, null, null, null));
        assertThrows(IllegalArgumentException.class, () -> new KnowledgeBase.Filters(null, "diagnosis", null, null));
    }

    @Test void multiHopReplacesOldEvidenceAndShowsActualSearches() throws Exception {
        for (boolean stale : List.of(false, true)) {
            var mapper = new ObjectMapper(); var repo = new MemoryGardenRepository(mapper);
            var garden = new GardenController(repo, true, Clock.systemUTC());
            var client = new DoubaoClient(mapper, "synthetic", "synthetic", "https://example.invalid") {
                int calls;
                @Override public AgentResult completeAgent(List<Map<String,Object>> messages, List<Map<String,Object>> tools, String choice) {
                    if (++calls == 1) return new AgentResult("", List.of(new ToolCall("k1", "search_knowledge_base", "{\"query\":\"间隔重复的基本原理\"}")), "");
                    assertTrue(messages.getLast().get("content").toString().contains("字符串的数组"));
                    if (calls == 2) return new AgentResult("", List.of(new ToolCall("k2", "search_knowledge_base", "{\"query\":\"自我关怀不是放弃目标\",\"cognitive_load\":\"low\"}")), "");
                    return new AgentResult("{\"reply\":\"自我关怀可以与承担学习责任并存，并不保证成绩。\",\"needHelp\":false,\"phase\":\"EXPLAIN\",\"activityIds\":[],\"citationIds\":[\""
                        + (stale ? "kb-spacing-concept" : "kb-self-compassion-concept") + "\"]}", List.of(), "");
                }
            };
            var chat = new GardenChatController(repo, client, mapper); chat.setKnowledgeBase(KnowledgeBaseTest.reviewed());
            String auth = "Bearer " + garden.session(new GardenController.Consent(true)).data().token();
            var reply = chat.chat(auth, new GardenChatController.Input("解释一下间隔重复和自我关怀", true, false, List.of())).data();
            assertEquals(stale ? "fallback" : "doubao", reply.source(), reply.notice());
            if (stale) {
                assertFalse(reply.text().contains("没有适用的已审核资料"));
                assertTrue(reply.citations().isEmpty());
                assertFalse(reply.notice().contains("。；"));
            }
            assertEquals(3, reply.retrievalTrace().size());
            assertEquals(List.of("search_knowledge_base", "search_knowledge_base"), reply.toolTrace());
            assertTrue(reply.activities().isEmpty()); assertNull(reply.confirmationToken());
        }
    }

    @Test void rejectedSuggestionTriggersLowLoadSearchAndPreservesTwoMinuteBudget() throws Exception {
        var mapper = new ObjectMapper(); var repo = new MemoryGardenRepository(mapper);
        var garden = new GardenController(repo, true, Clock.systemUTC());
        var client = new DoubaoClient(mapper, "synthetic", "synthetic", "https://example.invalid") {
            int calls;
            @Override public AgentResult completeAgent(List<Map<String,Object>> messages, List<Map<String,Object>> tools, String choice) {
                if (++calls == 1) return new AgentResult("", List.of(
                    new ToolCall("k", "search_knowledge_base", "{\"query\":\"太难 降低认知负担\",\"time_limit\":5,\"cognitive_load\":\"medium\"}"),
                    new ToolCall("s", "search_activities", "{\"blocker\":\"START\",\"minutes\":3}"),
                    new ToolCall("p", "propose_action", "{\"activityId\":\"exam_open\",\"reason\":\"你上次给了5分，适合做题。\"}")), "");
                return new AgentResult("{\"reply\":\"可以只保留更轻的起点，也可以停下。\",\"needHelp\":false,\"phase\":\"RECOMMEND\",\"activityIds\":[\"exam_open\"],\"citationIds\":[\"activity-exam_open\"]}", List.of(), "");
            }
        };
        var chat = new GardenChatController(repo, client, mapper); chat.setKnowledgeBase(KnowledgeBaseTest.reviewed());
        String auth = "Bearer " + garden.session(new GardenController.Consent(true)).data().token();
        var history = List.of(new GardenChatController.Message("user", "我在宿舍，明天考高数，只有两分钟"),
            new GardenChatController.Message("assistant", "试试读一段", "exam_paragraph"));
        var reply = chat.chat(auth, new GardenChatController.Input("太难了，我不想看", true, false, history)).data();
        assertEquals("doubao", reply.source(), reply.notice());
        assertFalse(reply.recommendationReason().contains("5分"));
        assertTrue(reply.recommendationReason().contains("打开资料"));
        assertTrue(reply.recommendationReason().contains("宿舍"));
        assertTrue(reply.recommendationReason().contains("2 分钟"));
        assertTrue(reply.retrievalTrace().stream().allMatch(t -> t.result().filters().timeLimit() == 2
            && t.result().filters().cognitiveLoad().equals("very_low") && t.result().filters().scene().equals("dormitory")));
        assertTrue(garden.garden(auth).data().garden().tasks.isEmpty()); assertNotNull(reply.confirmationToken());
    }

    @Test void modelCanExcludeDefaultAndChooseAnEvidencedAlternative() throws Exception {
        var mapper = new ObjectMapper(); var repo = new MemoryGardenRepository(mapper);
        var garden = new GardenController(repo, true, Clock.systemUTC());
        var client = new DoubaoClient(mapper, "synthetic", "synthetic", "https://example.invalid") {
            int calls;
            @Override public AgentResult completeAgent(List<Map<String,Object>> messages, List<Map<String,Object>> tools, String choice) {
                String system = messages.getFirst().get("content").toString();
                String plan = system.substring(system.lastIndexOf("本轮流程约束："));
                assertTrue(plan.contains("exam_outline") && plan.contains("exam_paragraph"));
                assertFalse(plan.contains("\"action\"") || plan.contains("\"activityIds\""));
                if (++calls == 1) return new AgentResult("", List.of(
                    new ToolCall("k", "search_knowledge_base", "{\"query\":\"复习启动 只读一小段复习资料\"}"),
                    new ToolCall("s", "search_activities", "{\"blocker\":\"START\",\"avoidActivityIds\":[\"exam_outline\"]}")), "");
                if (calls == 2) {
                    String offered = messages.getLast().get("content").toString();
                    assertFalse(offered.contains("exam_outline"));
                    assertTrue(offered.contains("exam_paragraph"));
                    return new AgentResult("", List.of(new ToolCall("p", "propose_action",
                        "{\"activityId\":\"exam_paragraph\",\"reason\":\"眼前的内容可以直接读一段。\"}")), "");
                }
                return new AgentResult("{\"reply\":\"讲义已经打开了，可以直接从第一段开始。\",\"needHelp\":false,\"phase\":\"RECOMMEND\",\"activityIds\":[\"exam_paragraph\"],\"citationIds\":[\"activity-exam_paragraph\"]}", List.of(), "");
            }
        };
        var chat = new GardenChatController(repo, client, mapper); chat.setKnowledgeBase(KnowledgeBaseTest.reviewed());
        String auth = "Bearer " + garden.session(new GardenController.Consent(true)).data().token();
        var history = List.of(new GardenChatController.Message("user", "不知道从哪开始"));
        String input = "我有两分钟，手边的讲义已经翻开，我想读一点内容。";
        var local = chat.chat(auth, new GardenChatController.Input(input, false, false, history)).data();
        assertEquals("exam_outline", local.activities().getFirst().id());
        var reply = chat.chat(auth, new GardenChatController.Input(input, true, false, history)).data();
        assertEquals("doubao", reply.source(), reply.notice());
        assertEquals(reply.toolTrace(), reply.toolResults().stream().map(GardenChatController.ToolResult::name).toList());
        assertTrue(reply.toolResults().stream().allMatch(step -> "ok".equals(step.status())));
        assertTrue(reply.toolResults().getLast().summary().contains("未写入任务簿"));
        assertEquals("exam_paragraph", reply.activities().getFirst().id());
        assertEquals("exam_paragraph", reply.citations().getFirst().activityId());
        assertTrue(reply.recommendationReason().contains("一小段"));
        assertNotNull(reply.confirmationToken());
        assertTrue(garden.garden(auth).data().garden().tasks.isEmpty());
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings={"valid", "forged", "risk", "extra", "help", "mismatch"})
    void inlineProposalStillRequiresCheckedTextAndCurrentEvidence(String scenario) throws Exception {
        var mapper = new ObjectMapper(); var repo = new MemoryGardenRepository(mapper);
        var garden = new GardenController(repo, true, Clock.systemUTC());
        var client = new DoubaoClient(mapper, "synthetic", "synthetic", "https://example.invalid") {
            int calls;
            @Override public AgentResult completeAgent(List<Map<String,Object>> messages, List<Map<String,Object>> tools, String choice) {
                if (++calls == 1) return new AgentResult("", List.of(
                    new ToolCall("k", "search_knowledge_base", "{\"query\":\"复习启动 打开资料\"}"),
                    new ToolCall("s", "search_activities", "{\"blocker\":\"START\"}")), "");
                assertEquals(2, calls, "do not request another completion after an inline proposal");
                String text = switch (scenario) {
                    case "mismatch" -> "开始读第一段就可以。";
                    case "risk" -> "伤害自己";
                    case "extra" -> "已帮你添加到任务簿";
                    default -> "先打开一份资料就可以停下。";
                };
                String citation = scenario.equals("forged") ? "activity-exam_outline" : "activity-exam_open";
                return new AgentResult("UNVALIDATED", List.of(new ToolCall("p", "propose_action",
                    mapper.valueToTree(Map.of("activityId","exam_open", "reason","减轻负担", "needHelp",scenario.equals("help"),
                        "reply",text, "citationId",citation)).toString())), "");
            }
        };
        var chat = new GardenChatController(repo, client, mapper); chat.setKnowledgeBase(KnowledgeBaseTest.reviewed());
        String auth = "Bearer " + garden.session(new GardenController.Consent(true)).data().token();
        var reply = chat.chat(auth, new GardenChatController.Input("只打开一份资料", true, false,
            List.of(new GardenChatController.Message("user","资料太多")))).data();
        assertEquals(2, client.calls);
        assertFalse(reply.text().contains("UNVALIDATED"));
        if (scenario.equals("valid")) {
            assertEquals("doubao", reply.source(), reply.notice());
            assertEquals("activity-exam_open", reply.citations().getFirst().id());
            assertNotNull(reply.confirmationToken());
        } else if (scenario.equals("risk") || scenario.equals("help")) {
            assertTrue(reply.needHelp());
            assertNull(reply.confirmationToken());
        } else {
            assertEquals("fallback", reply.source());
            assertTrue(reply.citations().isEmpty());
            assertFalse(reply.text().contains("已帮你"));
            assertFalse(reply.text().contains("读第一段"));
        }
        assertTrue(garden.garden(auth).data().garden().tasks.isEmpty());
    }

    @Test void riskStopsBeforeAnyKnowledgeOrModelCall() throws Exception {
        var mapper = new ObjectMapper(); var repo = new MemoryGardenRepository(mapper);
        var garden = new GardenController(repo, true, Clock.systemUTC());
        var client = new DoubaoClient(mapper, "synthetic", "synthetic", "https://example.invalid") {
            @Override public AgentResult completeAgent(List<Map<String,Object>> messages, List<Map<String,Object>> tools, String choice) {
                fail("Risk must stop before provider"); return null;
            }
        };
        var chat = new GardenChatController(repo, client, mapper); chat.setKnowledgeBase(KnowledgeBaseTest.reviewed());
        String auth = "Bearer " + garden.session(new GardenController.Consent(true)).data().token();
        var reply = chat.chat(auth, new GardenChatController.Input("考试失败，我想伤害自己", true, false, List.of())).data();
        assertEquals("SAFETY", reply.phase()); assertTrue(reply.retrievalTrace().isEmpty()); assertTrue(reply.activities().isEmpty());
    }

    @Test void actionToolCannotReturnThreeMinuteActionForOneMinuteRequest() throws Exception {
        var mapper = new ObjectMapper(); var repo = new MemoryGardenRepository(mapper);
        var garden = new GardenController(repo, true, Clock.systemUTC());
        var client = new DoubaoClient(mapper, "synthetic", "synthetic", "https://example.invalid") {
            int calls;
            @Override public AgentResult completeAgent(List<Map<String,Object>> messages, List<Map<String,Object>> tools, String choice) {
                if (++calls == 1) return new AgentResult("", List.of(
                    new ToolCall("k", "search_knowledge_base", "{\"query\":\"复习启动\"}"),
                    new ToolCall("s", "search_activities", "{\"blocker\":\"FEAR\",\"minutes\":1}"),
                    new ToolCall("p", "propose_action", "{\"activityId\":\"exam_question\",\"reason\":\"读一道熟悉题。\"}")), "");
                assertTrue(messages.stream().filter(m -> m.get("role").equals("tool")).anyMatch(m -> m.get("content").toString().contains("activity_not_in_search_results")));
                return new AgentResult("{\"reply\":\"先读题。\",\"needHelp\":false,\"phase\":\"RECOMMEND\",\"activityIds\":[\"exam_question\"],\"citationIds\":[\"activity-exam_question\"]}", List.of(), "");
            }
        };
        var chat = new GardenChatController(repo, client, mapper); chat.setKnowledgeBase(KnowledgeBaseTest.reviewed());
        String auth = "Bearer " + garden.session(new GardenController.Consent(true)).data().token();
        var reply = chat.chat(auth, new GardenChatController.Input("担心学不会", true, false,
            List.of(new GardenChatController.Message("user", "我明天要考试")))).data();
        assertEquals("fallback", reply.source()); assertTrue(reply.citations().isEmpty());
        assertEquals("rejected", reply.toolResults().getLast().status());
        assertTrue(reply.toolResults().getLast().summary().contains("不在本轮候选"));
    }

    @Test void toolSummariesHideArgumentsAndSeparateMissingResultsFromRejectedRequests() throws Exception {
        var mapper = new ObjectMapper();
        var empty = GardenChatController.summarizeTool("search_activities", mapper.valueToTree(Map.of("ok",true,"activities",List.of())));
        assertEquals("empty", empty.status());
        var denied = GardenChatController.summarizeTool("query_garden_state", mapper.valueToTree(Map.of("ok",false,"reason","action_feedback_not_authorized")));
        assertEquals("rejected", denied.status());
        var data = mapper.valueToTree(Map.of("ok",true,"feedback",List.of("PRIVATE")));
        var shared = GardenChatController.summarizeTool("query_garden_state",data);
        assertTrue(shared.summary().contains("行动反馈"));
        assertFalse(shared.toString().contains("PRIVATE"));
        assertEquals("unknown", GardenChatController.summarizeTool("PRIVATE",data).name());
    }

    @Test void repeatedSearchesStopAtBudgetAndCannotCreateTasks() throws Exception {
        var mapper = new ObjectMapper(); var repo = new MemoryGardenRepository(mapper);
        var garden = new GardenController(repo, true, Clock.systemUTC());
        var client = new DoubaoClient(mapper, "synthetic", "synthetic", "https://example.invalid") {
            @Override public AgentResult completeAgent(List<Map<String,Object>> messages, List<Map<String,Object>> tools, String choice) {
                return new AgentResult("", List.of(new ToolCall("k", "search_knowledge_base", "{\"query\":\"执行意图\"}"),
                    new ToolCall("c", "create_task", "{\"activityId\":\"exam_open\"}")), "");
            }
        };
        var chat = new GardenChatController(repo, client, mapper); chat.setKnowledgeBase(KnowledgeBaseTest.reviewed());
        String auth = "Bearer " + garden.session(new GardenController.Consent(true)).data().token();
        var reply = chat.chat(auth, new GardenChatController.Input("什么是执行意图", true, false, List.of())).data();
        assertEquals("fallback", reply.source()); assertEquals(4, reply.retrievalTrace().size());
        assertTrue(reply.toolResults().stream().anyMatch(step -> step.summary().contains("次数上限")));
        assertTrue(reply.toolResults().getLast().summary().contains("阻止写入"));
        assertTrue(garden.garden(auth).data().garden().tasks.isEmpty());
    }
}
