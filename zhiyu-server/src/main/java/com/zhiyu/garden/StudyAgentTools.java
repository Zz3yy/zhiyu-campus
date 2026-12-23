package com.zhiyu.garden;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Tool schemas exposed to the bounded study agent. Each tool is audited locally. */
final class StudyAgentTools {
    private StudyAgentTools() {}

    private static final Map<String, Object> KNOWLEDGE = function("search_knowledge_base", "主动检索已审核的考试压力知识。推荐前至少成功调用一次。可根据不适用、太难或无帮助的反馈改写查询再次检索，每轮最多三次；返回正文、来源与适用边界。没有依据时说明缺口，不编造练习。时间和场景不能放宽用户明确限制。", Map.of(
            "type", "object", "properties", Map.of(
                "query", Map.of("type", "string", "minLength", 1, "maxLength", 300),
                "emotion", Map.of("type", "string", "enum", List.of("anxiety", "procrastination", "frustration", "confusion")),
                "time_limit", Map.of("type", "integer", "minimum", 1, "maximum", 60),
                "scene", Map.of("type", "string", "enum", List.of("dormitory", "library", "classroom", "commute")),
                "cognitive_load", Map.of("type", "string", "enum", List.of("very_low", "low", "medium"))
            ), "required", List.of("query"), "additionalProperties", false));
    private static final Map<String, Object> ACTIVITIES = function("search_activities", "先调用 search_knowledge_base，再调用此工具检索最多三个已审核行动及其依据。遵守当前时间、场景、负荷限制；完成此工具前不得调用 propose_action。", Map.of(
            "type", "object", "properties", Map.of(
                "blocker", Map.of("type", "string", "enum", List.of("FEAR", "URGENT", "OVERWHELMED", "START", "TIRED", "OTHER")),
                "minutes", Map.of("type", "integer", "minimum", 1, "maximum", 3),
                "avoidActivityIds", Map.of("type", "array", "items", Map.of("type", "string"))
            ), "required", List.of("blocker"), "additionalProperties", false));
    private static final Map<String, Object> PROPOSAL = function("propose_action", "只能在 search_activities 成功后调用，且只能提出搜索结果中的一个行动；这是无副作用的提议，不会创建任务。同时提交给用户的短回复 reply、是否需紧急求助 needHelp 和该行动在 sources 中对应的 citationId。", Map.of(
            "type", "object", "properties", Map.of(
                "activityId", Map.of("type", "string"),
                "reason", Map.of("type", "string", "maxLength", 240),
                "reply", Map.of("type", "string", "minLength", 1, "maxLength", 600),
                "needHelp", Map.of("type", "boolean"),
                "citationId", Map.of("type", "string")
            ), "required", List.of("activityId", "reason", "reply", "needHelp", "citationId"), "additionalProperties", false));

    static List<Map<String, Object>> definitions(String phase, boolean garden, boolean feedback) {
        var tools = new ArrayList<Map<String, Object>>();
        if (garden || feedback) {
            var scopes = garden && feedback ? List.of("garden", "feedback", "both")
                : List.of(garden ? "garden" : "feedback");
            tools.add(function("query_garden_state", "仅在需要时读取本轮已授权的花园资料或行动反馈。", Map.of(
                "type", "object", "properties", Map.of("scope", Map.of("type", "string", "enum", scopes)),
                "required", List.of("scope"), "additionalProperties", false)));
        }
        if ("RECOMMEND".equals(phase)) {
            tools.addAll(List.of(KNOWLEDGE, ACTIVITIES, PROPOSAL));
        } else if ("EXPLAIN".equals(phase)) {
            tools.add(KNOWLEDGE);
        }
        // Creating a task belongs exclusively to the user's confirmation endpoint.
        return List.copyOf(tools);
    }

    private static Map<String, Object> function(String name, String description, Map<String, Object> parameters) {
        return Map.of("type", "function", "function", Map.of(
            "name", name, "description", description, "parameters", parameters));
    }
}
