package com.zhiyu.garden;

import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class StudyQueryTest {
    @Test void requiresBothCuesAndNeverTruncatesToMakeRoomForExpansion() {
        assertEquals("", StudyQuery.expand(null));
        for (var text : List.of("我正在坐地铁", "今天最多只有两分钟", "只剩一门课，先复习哪章",
                "同学约我吃饭", "想去图书馆", "间隔重复", "考试资料太多", "zzxqv982137")) {
            assertEquals(text, StudyQuery.expand(text));
        }
        String full = "地铁看书" + "字".repeat(996);
        assertEquals(full, StudyQuery.expand(full + "不会进入排名"));
        assertEquals(full.substring(0, 999), StudyQuery.expand(full.substring(0, 999)));
        assertEquals("通勤复习时快要考试了 通勤 碎片时间 安全", StudyQuery.expand("通勤复习时快要考试了"));
    }

    @Test void expansionCannotChangeTheUserLimitsOrActivityAllowlist() {
        var kb = KnowledgeBaseTest.reviewed();
        String query = "复习任务太难了，想省力一些";
        assertNotEquals(query, StudyQuery.expand(query));
        var filters = new KnowledgeBase.Filters(1, null, "library", "very_low");
        var result = kb.search(query, Set.of(), filters);
        assertEquals("MATCHED", result.status());
        assertEquals(filters, result.filters());
        for (var hit : result.hits()) {
            var doc = hit.citation();
            assertEquals("APPROVED", doc.reviewStatus());
            assertTrue(doc.activityId().isEmpty());
            assertTrue(doc.metadata().scenes().contains("library"));
            assertEquals(1, doc.metadata().timeMinutes());
            assertEquals("very_low", doc.metadata().cognitiveLoad());
            assertTrue(hit.bm25() > 0);
        }
        assertTrue(kb.searchActions(query, Set.of(), filters).hits().isEmpty());
    }

    @Test void generatedSearchWordsNeverBecomeContentOrOverrideReview() {
        var docs = KnowledgeBase.corpus();
        var blocked = new KnowledgeBase(null, docs, List.of());
        String query = "公交车上能看书吗";
        assertNotEquals(query, StudyQuery.expand(query));
        assertEquals("NO_APPROVED_CONTENT", blocked.search(query, Set.of()).status());
        var hits = KnowledgeBaseTest.reviewed().search(query, Set.of()).hits();
        assertFalse(hits.isEmpty());
        for (var hit : hits) {
            var original = docs.stream().filter(d -> d.id().equals(hit.citation().id())).findFirst().orElseThrow();
            assertEquals(original.content(), hit.citation().content());
        }
    }
}
