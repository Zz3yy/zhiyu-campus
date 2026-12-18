package com.zhiyu.garden;

import java.util.*;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import static org.junit.jupiter.api.Assertions.*;

/** Run only against a disposable, empty test database, never the application database. */
@EnabledIfEnvironmentVariable(named="ZHIYU_PGVECTOR_TEST_URL", matches=".+")
class KnowledgePostgresTest {
    @Test void flywayCosineSearchAndRevocationWorkOnPostgres() {
        var dataSource = new DriverManagerDataSource(System.getenv("ZHIYU_PGVECTOR_TEST_URL"), "postgres", "");
        var flyway = Flyway.configure().dataSource(dataSource).load();
        flyway.migrate();
        flyway.validate();
        assertEquals(0, flyway.migrate().migrationsExecuted);
        var jdbc = new JdbcTemplate(dataSource);
        var docs = KnowledgeBase.corpus();
        var reviews = docs.stream().map(d -> new KnowledgeBase.Review(d.id(), d.contentHash(), "合成审核员", "2026-10-01")).toList();
        var kb = new KnowledgeBase(jdbc, docs, reviews);
        var result = kb.search("只打开一份复习资料", Set.of("exam_open"));
        assertEquals("pgvector-hybrid", result.mode());
        assertEquals("MATCHED", result.status());
        assertTrue(result.citations().stream().anyMatch(c -> c.activityId().equals("exam_open")));
        assertEquals(150, jdbc.queryForObject("SELECT count(*) FROM garden_knowledge_documents", Integer.class));
        assertEquals(256, jdbc.queryForObject("SELECT vector_dims(embedding) FROM garden_knowledge_documents LIMIT 1", Integer.class));
        var filters = new KnowledgeBase.Filters(2, "anxiety", "dormitory", "low");
        var filtered = kb.search("间隔重复的基本原理", Set.of(), filters);
        var memory = new KnowledgeBase(null, docs, reviews).search("间隔重复的基本原理", Set.of(), filters);
        assertEquals("MATCHED", filtered.status());
        assertEquals(memory.citations().stream().map(KnowledgeBase.Citation::id).toList(), filtered.citations().stream().map(KnowledgeBase.Citation::id).toList());
        assertTrue(filtered.citations().stream().allMatch(c -> c.metadata().timeMinutes() <= 2 && c.metadata().scenes().contains("dormitory")));
        var commute = new KnowledgeBase.Filters(1, null, "commute", null);
        String question = "坐地铁时能看书吗";
        var expanded = kb.search(question, Set.of(), commute);
        var control = new KnowledgeBase(null, docs, reviews).search(question, Set.of(), commute);
        assertTrue(expanded.citations().stream().anyMatch(c -> c.title().contains("通勤")));
        assertEquals(control.citations().stream().map(KnowledgeBase.Citation::id).toList(),
            expanded.citations().stream().map(KnowledgeBase.Citation::id).toList());
        assertTrue(expanded.citations().stream().allMatch(c -> c.metadata().scenes().contains("commute")
            && c.metadata().timeMinutes() == 1 && c.activityId().isEmpty()));
        var id = expanded.citations().getFirst().id();
        jdbc.update("UPDATE garden_knowledge_documents SET review_status='PENDING' WHERE id=?", id);
        assertTrue(kb.search(question, Set.of(), commute).citations().stream().noneMatch(c -> c.id().equals(id)));
        // SQL filters must constrain database state, independently of in-memory metadata.
        jdbc.update("UPDATE garden_knowledge_documents SET time_minutes=60 WHERE id='kb-spacing-concept'");
        assertTrue(kb.search("间隔重复的基本原理", Set.of(), filters).citations().stream().noneMatch(c -> c.id().equals("kb-spacing-concept")));
        jdbc.update("UPDATE garden_knowledge_documents SET content_hash='different-version' WHERE id='activity-exam_open'");
        assertTrue(kb.search("只打开一份复习资料", Set.of("exam_open")).citations().stream().noneMatch(c -> c.activityId().equals("exam_open")));
        var revoked = new KnowledgeBase(jdbc, docs, List.of());
        assertEquals("NO_APPROVED_CONTENT", revoked.search("复习", Set.of("exam_open")).status());
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM garden_knowledge_documents WHERE review_status='APPROVED'", Integer.class));
    }
}
